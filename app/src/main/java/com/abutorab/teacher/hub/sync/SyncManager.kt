package com.abutorab.teacher.hub.sync

import com.abutorab.teacher.hub.data.AppRepository
import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TombstoneUtils
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed class SyncStatus {
    data object Idle : SyncStatus()
    data object Syncing : SyncStatus()
    data class Synced(val timestamp: Long, val changeCount: Int? = null) : SyncStatus()
    data class Offline(val message: String = "Offline - will upload later") : SyncStatus()
    data class Error(val message: String) : SyncStatus()
}

fun isOfflineOrTimeout(throwable: Throwable): Boolean {
    if (throwable is TimeoutCancellationException) return true
    var current: Throwable? = throwable
    while (current != null) {
        if (current is FirebaseFirestoreException &&
            current.code == FirebaseFirestoreException.Code.UNAVAILABLE
        ) {
            return true
        }
        if (current is UnknownHostException ||
            current is ConnectException ||
            current is SocketTimeoutException
        ) {
            return true
        }
        current = current.cause
    }
    return false
}

private sealed interface SyncAction {
    data class SetAction(val ref: com.google.firebase.firestore.DocumentReference, val data: Any) : SyncAction
    data class DeleteAction(val ref: com.google.firebase.firestore.DocumentReference) : SyncAction
}

class SyncManager(private val repository: AppRepository) {
    private val firestore = FirebaseFirestore.getInstance()

    companion object {
        private const val SINGLE_PUSH_TIMEOUT_MS = 20_000L
        private const val FULL_SYNC_TIMEOUT_MS = 30_000L
    }

    suspend fun hasCloudData(uid: String): Result<Boolean> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            val sTask = userDocRef.collection("students").limit(1).get()
            val mTask = userDocRef.collection("marks").limit(1).get()
            val subTask = userDocRef.collection("subjects").limit(1).get()

            val sSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) { sTask.await() }
            val mSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) { mTask.await() }
            val subSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) { subTask.await() }

            val hasAny = !sSnap.isEmpty || !mSnap.isEmpty || !subSnap.isEmpty
            Result.success(hasAny)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun hasLocalData(): Boolean {
        return repository.getStudentCountGlobal() > 0 || repository.allMarksGlobal.first().isNotEmpty()
    }

    suspend fun autoMergeWithCloud(uid: String): Result<Int> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)

            // 1. Fetch current cloud snapshots including tombstones
            val cloudStudentsSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("students").get().await()
            }
            val cloudSubjectsSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("subjects").get().await()
            }
            val cloudMarksSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("marks").get().await()
            }
            val cloudTombstonesSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("tombstones").get().await()
            }

            val cloudStudentsById = mutableMapOf<String, StudentEntity>()
            cloudStudentsSnap.documents.forEach { doc ->
                doc.toObject(StudentEntity::class.java)?.let { cloudStudentsById[doc.id] = it }
            }
            val cloudSubjectsById = mutableMapOf<String, SubjectEntity>()
            cloudSubjectsSnap.documents.forEach { doc ->
                doc.toObject(SubjectEntity::class.java)?.let { cloudSubjectsById[doc.id] = it }
            }
            val cloudMarksById = mutableMapOf<String, MarkEntity>()
            cloudMarksSnap.documents.forEach { doc ->
                doc.toObject(MarkEntity::class.java)?.let { cloudMarksById[doc.id] = it }
            }
            val cloudTombstonesByKey = mutableMapOf<String, DeletedRecordEntity>()
            cloudTombstonesSnap.documents.forEach { doc ->
                doc.toObject(DeletedRecordEntity::class.java)?.let { parsed ->
                    val normalized = if (parsed.key.isBlank()) parsed.copy(key = doc.id) else parsed
                    cloudTombstonesByKey[normalized.key] = normalized
                }
            }

            // 2. Fetch current local data and local tombstones
            val localStudents = repository.allStudentsGlobal.first()
            val localSubjects = repository.allSubjects.first()
            val localMarks = repository.allMarksGlobal.first()
            val localTombstones = repository.getAllDeletedRecordsOnce()

            // 3. Merge by updatedAt (larger wins; tie: keep local) and resolve tombstones
            val merged = SyncMergeEngine.merge(
                cloudStudentsById = cloudStudentsById,
                cloudSubjectsById = cloudSubjectsById,
                cloudMarksById = cloudMarksById,
                cloudTombstonesByKey = cloudTombstonesByKey,
                localStudents = localStudents,
                localSubjects = localSubjects,
                localMarks = localMarks,
                localTombstones = localTombstones
            )

            val localStudentsSet = localStudents.toSet()
            val localSubjectsSet = localSubjects.toSet()
            val localMarksSet = localMarks.toSet()
            val localTombstonesSet = localTombstones.toSet()

            val mergedStudentsSet = merged.mergedStudents.toSet()
            val mergedSubjectsSet = merged.mergedSubjects.toSet()
            val mergedMarksSet = merged.mergedMarks.toSet()
            val mergedTombstonesSet = merged.mergedTombstones.toSet()

            val mergedStudentKeys = merged.mergedStudents.map { it.rollNumber to it.year }.toSet()
            val mergedSubjectIds = merged.mergedSubjects.map { it.id }.toSet()
            val mergedMarkKeys = merged.mergedMarks.map {
                TombstoneUtils.markKey(it.year, it.term, it.rollNumber, it.subjectId)
            }.toSet()

            val localDeletedCount =
                localStudents.count { (it.rollNumber to it.year) !in mergedStudentKeys } +
                    localSubjects.count { it.id !in mergedSubjectIds } +
                    localMarks.count {
                        TombstoneUtils.markKey(it.year, it.term, it.rollNumber, it.subjectId) !in mergedMarkKeys
                    }

            val localAddedOrUpdatedCount =
                (mergedStudentsSet - localStudentsSet).size +
                    (mergedSubjectsSet - localSubjectsSet).size +
                    (mergedMarksSet - localMarksSet).size

            val localDiffCount = localAddedOrUpdatedCount + localDeletedCount

            val localDataChanged =
                mergedStudentsSet != localStudentsSet ||
                    mergedSubjectsSet != localSubjectsSet ||
                    mergedMarksSet != localMarksSet
            val tombstonesChanged = mergedTombstonesSet != localTombstonesSet

            // 4. Update local Room database only if merged state differs from local data
            if (tombstonesChanged) {
                repository.replaceDeletedRecords(merged.mergedTombstones)
            }
            if (localDataChanged) {
                repository.replaceAllData(merged.mergedSubjects, merged.mergedStudents, merged.mergedMarks)
            }

            // 5. Push only missing or changed documents, and delete cloud docs killed by tombstones
            val actions = mutableListOf<SyncAction>()
            merged.mergedStudents.forEach { student ->
                val docId = TombstoneUtils.studentKey(student.year, student.rollNumber)
                val cloudCopy = cloudStudentsById[docId]
                if (cloudCopy == null || cloudCopy != student) {
                    val ref = userDocRef.collection("students").document(docId)
                    actions.add(SyncAction.SetAction(ref, student))
                }
            }
            merged.mergedSubjects.forEach { subject ->
                val docId = TombstoneUtils.subjectKey(subject.id)
                val cloudCopy = cloudSubjectsById[docId]
                if (cloudCopy == null || cloudCopy != subject) {
                    val ref = userDocRef.collection("subjects").document(docId)
                    actions.add(SyncAction.SetAction(ref, subject))
                }
            }
            merged.mergedMarks.forEach { mark ->
                val docId = TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId)
                val cloudCopy = cloudMarksById[docId]
                if (cloudCopy == null || cloudCopy != mark) {
                    val ref = userDocRef.collection("marks").document(docId)
                    actions.add(SyncAction.SetAction(ref, mark))
                }
            }
            merged.mergedTombstones.forEach { tombstone ->
                val cloudCopy = cloudTombstonesByKey[tombstone.key]
                if (cloudCopy == null || cloudCopy != tombstone) {
                    val ref = userDocRef.collection("tombstones").document(tombstone.key)
                    actions.add(SyncAction.SetAction(ref, tombstone))
                }
            }

            merged.cloudStudentIdsToDelete.forEach { docId ->
                actions.add(SyncAction.DeleteAction(userDocRef.collection("students").document(docId)))
            }
            merged.cloudSubjectIdsToDelete.forEach { docId ->
                actions.add(SyncAction.DeleteAction(userDocRef.collection("subjects").document(docId)))
            }
            merged.cloudMarkIdsToDelete.forEach { docId ->
                actions.add(SyncAction.DeleteAction(userDocRef.collection("marks").document(docId)))
            }
            merged.cloudTombstoneKeysToDelete.forEach { key ->
                actions.add(SyncAction.DeleteAction(userDocRef.collection("tombstones").document(key)))
            }

            for (chunk in actions.chunked(400)) {
                val batch = firestore.batch()
                for (action in chunk) {
                    when (action) {
                        is SyncAction.SetAction -> batch.set(action.ref, action.data)
                        is SyncAction.DeleteAction -> batch.delete(action.ref)
                    }
                }
                withTimeout(FULL_SYNC_TIMEOUT_MS) { batch.commit().await() }
            }

            Result.success(actions.size + localDiffCount)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun pushAllToCloud(uid: String, deleteMissingFromCloud: Boolean = false): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)

            val students = repository.allStudentsGlobal.first()
            val subjects = repository.allSubjects.first()
            val marks = repository.allMarksGlobal.first()
            val tombstones = repository.getAllDeletedRecordsOnce()

            val actions = mutableListOf<SyncAction>()

            students.forEach { student ->
                val ref = userDocRef.collection("students").document(TombstoneUtils.studentKey(student.year, student.rollNumber))
                actions.add(SyncAction.SetAction(ref, student))
            }

            subjects.forEach { subject ->
                val ref = userDocRef.collection("subjects").document(TombstoneUtils.subjectKey(subject.id))
                actions.add(SyncAction.SetAction(ref, subject))
            }

            marks.forEach { mark ->
                val ref = userDocRef.collection("marks").document(TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId))
                actions.add(SyncAction.SetAction(ref, mark))
            }

            tombstones.forEach { tombstone ->
                val ref = userDocRef.collection("tombstones").document(tombstone.key)
                actions.add(SyncAction.SetAction(ref, tombstone))
            }

            if (deleteMissingFromCloud) {
                val localStudentIds = students.map { TombstoneUtils.studentKey(it.year, it.rollNumber) }.toSet()
                val localSubjectIds = subjects.map { TombstoneUtils.subjectKey(it.id) }.toSet()
                val localMarkIds = marks.map { TombstoneUtils.markKey(it.year, it.term, it.rollNumber, it.subjectId) }.toSet()

                val cloudStudentsSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                    userDocRef.collection("students").get().await()
                }
                val cloudSubjectsSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                    userDocRef.collection("subjects").get().await()
                }
                val cloudMarksSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                    userDocRef.collection("marks").get().await()
                }

                cloudStudentsSnap.documents.forEach { doc ->
                    if (doc.id !in localStudentIds) {
                        actions.add(SyncAction.DeleteAction(doc.reference))
                    }
                }
                cloudSubjectsSnap.documents.forEach { doc ->
                    if (doc.id !in localSubjectIds) {
                        actions.add(SyncAction.DeleteAction(doc.reference))
                    }
                }
                cloudMarksSnap.documents.forEach { doc ->
                    if (doc.id !in localMarkIds) {
                        actions.add(SyncAction.DeleteAction(doc.reference))
                    }
                }
            }

            for (chunk in actions.chunked(400)) {
                val batch = firestore.batch()
                for (action in chunk) {
                    when (action) {
                        is SyncAction.SetAction -> batch.set(action.ref, action.data)
                        is SyncAction.DeleteAction -> batch.delete(action.ref)
                    }
                }
                withTimeout(FULL_SYNC_TIMEOUT_MS) { batch.commit().await() }
            }

            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun pushSubjectsOnly(uid: String, subjects: List<SubjectEntity>): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            for (chunk in subjects.chunked(400)) {
                val batch = firestore.batch()
                for (subject in chunk) {
                    val ref = userDocRef.collection("subjects").document(subject.id)
                    batch.set(ref, subject)
                }
                withTimeout(SINGLE_PUSH_TIMEOUT_MS) { batch.commit().await() }
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun pushStudentsOnly(uid: String, students: List<StudentEntity>): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            for (chunk in students.chunked(400)) {
                val batch = firestore.batch()
                for (student in chunk) {
                    val ref = userDocRef.collection("students").document(TombstoneUtils.studentKey(student.year, student.rollNumber))
                    batch.set(ref, student)
                }
                withTimeout(SINGLE_PUSH_TIMEOUT_MS) { batch.commit().await() }
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun pullAllFromCloud(uid: String): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)

            val studentsSnapshot = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("students").get().await()
            }
            val subjectsSnapshot = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("subjects").get().await()
            }
            val marksSnapshot = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("marks").get().await()
            }

            val students = studentsSnapshot.documents.mapNotNull { it.toObject(StudentEntity::class.java) }
            val subjects = subjectsSnapshot.documents.mapNotNull { it.toObject(SubjectEntity::class.java) }
            val marks = marksSnapshot.documents.mapNotNull { it.toObject(MarkEntity::class.java) }

            val studentKeys = students.map { it.rollNumber to it.year }.toSet()
            val filteredMarks = marks.filter { (it.rollNumber to it.year) in studentKeys }

            if (students.isNotEmpty() || subjects.isNotEmpty() || filteredMarks.isNotEmpty()) {
                repository.replaceAllData(subjects, students, filteredMarks)
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun deleteStudentAndMarks(
        uid: String,
        year: Int,
        rollNumber: Int,
        deletedAt: Long = System.currentTimeMillis()
    ): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            val studentKey = TombstoneUtils.studentKey(year, rollNumber)
            val actions = mutableListOf<SyncAction>()

            actions.add(SyncAction.DeleteAction(userDocRef.collection("students").document(studentKey)))
            actions.add(
                SyncAction.SetAction(
                    userDocRef.collection("tombstones").document(studentKey),
                    DeletedRecordEntity(key = studentKey, type = TombstoneUtils.TYPE_STUDENT, deletedAt = deletedAt)
                )
            )

            val marksSnapshot = withTimeout(SINGLE_PUSH_TIMEOUT_MS) {
                userDocRef.collection("marks")
                    .whereEqualTo("year", year)
                    .whereEqualTo("rollNumber", rollNumber)
                    .get()
                    .await()
            }

            marksSnapshot.documents.forEach { doc ->
                actions.add(SyncAction.DeleteAction(doc.reference))
                actions.add(
                    SyncAction.SetAction(
                        userDocRef.collection("tombstones").document(doc.id),
                        DeletedRecordEntity(key = doc.id, type = TombstoneUtils.TYPE_MARK, deletedAt = deletedAt)
                    )
                )
            }

            for (chunk in actions.chunked(400)) {
                val batch = firestore.batch()
                for (action in chunk) {
                    when (action) {
                        is SyncAction.SetAction -> batch.set(action.ref, action.data)
                        is SyncAction.DeleteAction -> batch.delete(action.ref)
                    }
                }
                withTimeout(SINGLE_PUSH_TIMEOUT_MS) { batch.commit().await() }
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun syncSubjectDeletionOrTransfer(
        uid: String,
        oldSubjectId: String,
        replaceWithId: String?,
        deletedAt: Long = System.currentTimeMillis()
    ): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            val subjectKey = TombstoneUtils.subjectKey(oldSubjectId)
            val actions = mutableListOf<SyncAction>()

            actions.add(SyncAction.DeleteAction(userDocRef.collection("subjects").document(subjectKey)))
            actions.add(
                SyncAction.SetAction(
                    userDocRef.collection("tombstones").document(subjectKey),
                    DeletedRecordEntity(key = subjectKey, type = TombstoneUtils.TYPE_SUBJECT, deletedAt = deletedAt)
                )
            )

            val marksSnapshot = withTimeout(SINGLE_PUSH_TIMEOUT_MS) {
                userDocRef.collection("marks").whereEqualTo("subjectId", oldSubjectId).get().await()
            }
            marksSnapshot.documents.forEach { doc ->
                actions.add(SyncAction.DeleteAction(doc.reference))
                actions.add(
                    SyncAction.SetAction(
                        userDocRef.collection("tombstones").document(doc.id),
                        DeletedRecordEntity(key = doc.id, type = TombstoneUtils.TYPE_MARK, deletedAt = deletedAt)
                    )
                )
            }

            if (replaceWithId != null) {
                val allMarks = repository.allMarksGlobal.first()
                val transferredMarks = allMarks.filter { it.subjectId == replaceWithId }
                transferredMarks.forEach { mark ->
                    val ref = userDocRef.collection("marks").document(
                        TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId)
                    )
                    actions.add(SyncAction.SetAction(ref, mark))
                }
            }

            for (chunk in actions.chunked(400)) {
                val batch = firestore.batch()
                for (action in chunk) {
                    when (action) {
                        is SyncAction.SetAction -> batch.set(action.ref, action.data)
                        is SyncAction.DeleteAction -> batch.delete(action.ref)
                    }
                }
                withTimeout(SINGLE_PUSH_TIMEOUT_MS) { batch.commit().await() }
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun pushSingleChange(uid: String, collection: String, id: String, data: Any): Result<Unit> {
        return try {
            withTimeout(SINGLE_PUSH_TIMEOUT_MS) {
                firestore.collection("users").document(uid).collection(collection).document(id).set(data).await()
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun deleteMark(
        uid: String,
        mark: MarkEntity,
        deletedAt: Long = System.currentTimeMillis()
    ): Result<Unit> {
        return deleteSingleDocument(
            uid = uid,
            collection = "marks",
            id = TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId),
            deletedAt = deletedAt
        )
    }

    suspend fun deleteSingleDocument(
        uid: String,
        collection: String,
        id: String,
        deletedAt: Long = System.currentTimeMillis()
    ): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            val batch = firestore.batch()
            batch.delete(userDocRef.collection(collection).document(id))
            val tombstoneType = when (collection) {
                "students" -> TombstoneUtils.TYPE_STUDENT
                "subjects" -> TombstoneUtils.TYPE_SUBJECT
                "marks" -> TombstoneUtils.TYPE_MARK
                else -> null
            }
            if (tombstoneType != null) {
                batch.set(
                    userDocRef.collection("tombstones").document(id),
                    DeletedRecordEntity(key = id, type = tombstoneType, deletedAt = deletedAt)
                )
            }
            withTimeout(SINGLE_PUSH_TIMEOUT_MS) {
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }
}
