package com.abutorab.teacher.hub.sync

import android.util.Log
import com.abutorab.teacher.hub.data.AppRepository
import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TombstoneUtils
import com.abutorab.teacher.hub.domain.RollChangeResult
import com.google.firebase.firestore.DocumentSnapshot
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
    data class Synced(
        val timestamp: Long,
        val changeCount: Int? = null,
        val parseFailureCount: Int = 0
    ) : SyncStatus()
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

data class IncrementalSyncOutcome(
    val changeCount: Int,
    val newPullCursor: Long,
    val syncStartTime: Long,
    val newestTimeSeen: Long,
    val parseFailureCount: Int = 0
)

class SyncManager(private val repository: AppRepository) {
    private val firestore = FirebaseFirestore.getInstance()

    @Volatile
    var lastSyncNewestTimeSeen: Long = 0L
        private set

    @Volatile
    var lastFullSyncMergedNewestTime: Long = 0L
        private set

    @Volatile
    var lastSyncParseFailures: Int = 0
        private set

    companion object {
        private const val TAG = "SyncManager"
        private const val SINGLE_PUSH_TIMEOUT_MS = 20_000L
        private const val FULL_SYNC_TIMEOUT_MS = 30_000L
        private const val CURSOR_OVERLAP_MS = 300_000L
    }

    private fun <T> parseCloudDoc(
        doc: DocumentSnapshot,
        clazz: Class<T>,
        onFailure: () -> Unit
    ): T? {
        return try {
            val parsed = doc.toObject(clazz)
            if (parsed == null) {
                onFailure()
                Log.e(TAG, "Parse cloud ${clazz.simpleName} failed: NullDocument")
            }
            parsed
        } catch (e: Exception) {
            onFailure()
            Log.e(TAG, "Parse cloud ${clazz.simpleName} failed: ${e.javaClass.simpleName}")
            null
        }
    }

    suspend fun hasLocalData(): Boolean {
        return repository.getStudentCountGlobal() > 0 || repository.allMarksGlobal.first().isNotEmpty()
    }

    suspend fun getLocalNewestTimestamp(): Long {
        return findNewestTimestamp(
            students = repository.allStudentsGlobal.first(),
            subjects = repository.allSubjects.first(),
            marks = repository.allMarksGlobal.first(),
            tombstones = repository.getAllDeletedRecordsOnce()
        )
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

            var parseFailureCount = 0
            val cloudStudentsById = mutableMapOf<String, StudentEntity>()
            cloudStudentsSnap.documents.forEach { doc ->
                parseCloudDoc(doc, StudentEntity::class.java) { parseFailureCount++ }?.let {
                    cloudStudentsById[doc.id] = it
                }
            }
            val cloudSubjectsById = mutableMapOf<String, SubjectEntity>()
            cloudSubjectsSnap.documents.forEach { doc ->
                parseCloudDoc(doc, SubjectEntity::class.java) { parseFailureCount++ }?.let {
                    cloudSubjectsById[doc.id] = it
                }
            }
            val cloudMarksById = mutableMapOf<String, MarkEntity>()
            cloudMarksSnap.documents.forEach { doc ->
                parseCloudDoc(doc, MarkEntity::class.java) { parseFailureCount++ }?.let {
                    cloudMarksById[doc.id] = it
                }
            }
            val cloudTombstonesByKey = mutableMapOf<String, DeletedRecordEntity>()
            cloudTombstonesSnap.documents.forEach { doc ->
                parseCloudDoc(doc, DeletedRecordEntity::class.java) { parseFailureCount++ }?.let { parsed ->
                    val normalized = if (parsed.key.isBlank()) parsed.copy(key = doc.id) else parsed
                    cloudTombstonesByKey[normalized.key] = normalized
                }
            }
            lastSyncParseFailures = parseFailureCount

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
            lastSyncNewestTimeSeen = merged.newestTimeSeen
            lastFullSyncMergedNewestTime = merged.mergedNewestTimeSeen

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
            Log.e(TAG, "Full sync failed: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    suspend fun incrementalSync(
        uid: String,
        pullCursor: Long = 0L,
        lastPushTime: Long = 0L
    ): Result<IncrementalSyncOutcome> {
        return try {
            val syncStartTime = System.currentTimeMillis()
            val pullThreshold = pullCursor - CURSOR_OVERLAP_MS
            val userDocRef = firestore.collection("users").document(uid)

            // 1. Pull only cloud records updated/deleted since pullCursor - 5 minutes
            val cloudStudentsSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("students")
                    .whereGreaterThan("updatedAt", pullThreshold)
                    .get()
                    .await()
            }
            val cloudSubjectsSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("subjects")
                    .whereGreaterThan("updatedAt", pullThreshold)
                    .get()
                    .await()
            }
            val cloudMarksSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("marks")
                    .whereGreaterThan("updatedAt", pullThreshold)
                    .get()
                    .await()
            }
            val cloudTombstonesSnap = withTimeout(FULL_SYNC_TIMEOUT_MS) {
                userDocRef.collection("tombstones")
                    .whereGreaterThan("deletedAt", pullThreshold)
                    .get()
                    .await()
            }

            var parseFailureCount = 0
            val pulledStudentsById = mutableMapOf<String, StudentEntity>()
            cloudStudentsSnap.documents.forEach { doc ->
                parseCloudDoc(doc, StudentEntity::class.java) { parseFailureCount++ }?.let {
                    pulledStudentsById[doc.id] = it
                }
            }
            val pulledSubjectsById = mutableMapOf<String, SubjectEntity>()
            cloudSubjectsSnap.documents.forEach { doc ->
                parseCloudDoc(doc, SubjectEntity::class.java) { parseFailureCount++ }?.let {
                    pulledSubjectsById[doc.id] = it
                }
            }
            val pulledMarksById = mutableMapOf<String, MarkEntity>()
            cloudMarksSnap.documents.forEach { doc ->
                parseCloudDoc(doc, MarkEntity::class.java) { parseFailureCount++ }?.let {
                    pulledMarksById[doc.id] = it
                }
            }
            val pulledTombstonesByKey = mutableMapOf<String, DeletedRecordEntity>()
            cloudTombstonesSnap.documents.forEach { doc ->
                parseCloudDoc(doc, DeletedRecordEntity::class.java) { parseFailureCount++ }?.let { parsed ->
                    val normalized = if (parsed.key.isBlank()) parsed.copy(key = doc.id) else parsed
                    pulledTombstonesByKey[normalized.key] = normalized
                }
            }
            lastSyncParseFailures = parseFailureCount

            val pulledNewestTimeSeen = findNewestTimestamp(
                students = pulledStudentsById.values,
                subjects = pulledSubjectsById.values,
                marks = pulledMarksById.values,
                tombstones = pulledTombstonesByKey.values
            )

            // 2. Fetch local records and tombstones
            val localStudents = repository.allStudentsGlobal.first()
            val localSubjects = repository.allSubjects.first()
            val localMarks = repository.allMarksGlobal.first()
            val localTombstones = repository.getAllDeletedRecordsOnce()

            // 3. Merge pulled changes with local state and select dirty local changes to push
            val merged = SyncMergeEngine.mergeIncremental(
                pulledCloudStudentsById = pulledStudentsById,
                pulledCloudSubjectsById = pulledSubjectsById,
                pulledCloudMarksById = pulledMarksById,
                pulledCloudTombstonesByKey = pulledTombstonesByKey,
                localStudents = localStudents,
                localSubjects = localSubjects,
                localMarks = localMarks,
                localTombstones = localTombstones,
                lastPushTime = lastPushTime
            )
            lastSyncNewestTimeSeen = merged.newestTimeSeen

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

            // 5. Push only dirty local documents missing/different from pulled cloud copies, and tombstone-killed deletes
            val actions = mutableListOf<SyncAction>()
            merged.studentsToPush.forEach { student ->
                val docId = TombstoneUtils.studentKey(student.year, student.rollNumber)
                actions.add(SyncAction.SetAction(userDocRef.collection("students").document(docId), student))
            }
            merged.subjectsToPush.forEach { subject ->
                val docId = TombstoneUtils.subjectKey(subject.id)
                actions.add(SyncAction.SetAction(userDocRef.collection("subjects").document(docId), subject))
            }
            merged.marksToPush.forEach { mark ->
                val docId = TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId)
                actions.add(SyncAction.SetAction(userDocRef.collection("marks").document(docId), mark))
            }
            merged.tombstonesToPush.forEach { tombstone ->
                actions.add(SyncAction.SetAction(userDocRef.collection("tombstones").document(tombstone.key), tombstone))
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

            Result.success(
                IncrementalSyncOutcome(
                    changeCount = actions.size + localDiffCount,
                    newPullCursor = maxOf(pullCursor, pulledNewestTimeSeen),
                    syncStartTime = syncStartTime,
                    newestTimeSeen = merged.newestTimeSeen,
                    parseFailureCount = parseFailureCount
                )
            )
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Incremental sync failed: ${e.javaClass.simpleName}")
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
            Log.e(TAG, "Delete student and marks failed: ${e.javaClass.simpleName}")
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
            Log.e(TAG, "Sync subject deletion or transfer failed: ${e.javaClass.simpleName}")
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
            Log.e(TAG, "Push single change failed: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    suspend fun pushSubjectsOnly(uid: String, subjects: List<SubjectEntity>): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            for (chunk in subjects.chunked(400)) {
                val batch = firestore.batch()
                for (subject in chunk) {
                    val docRef = userDocRef.collection("subjects").document(TombstoneUtils.subjectKey(subject.id))
                    batch.set(docRef, subject)
                }
                withTimeout(SINGLE_PUSH_TIMEOUT_MS) { batch.commit().await() }
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Push subjects failed: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    suspend fun pushStudentsOnly(uid: String, students: List<StudentEntity>): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            for (chunk in students.chunked(400)) {
                val batch = firestore.batch()
                for (student in chunk) {
                    val docRef = userDocRef.collection("students").document(
                        TombstoneUtils.studentKey(student.year, student.rollNumber)
                    )
                    batch.set(docRef, student)
                }
                withTimeout(SINGLE_PUSH_TIMEOUT_MS) { batch.commit().await() }
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Push students failed: ${e.javaClass.simpleName}")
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

    suspend fun syncRollChange(uid: String, plan: RollChangeResult.Plan): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            val actions = mutableListOf<SyncAction>()

            val newStudentKey = TombstoneUtils.studentKey(plan.newStudent.year, plan.newStudent.rollNumber)
            actions.add(SyncAction.SetAction(userDocRef.collection("students").document(newStudentKey), plan.newStudent))

            plan.newMarks.forEach { mark ->
                val markKey = TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId)
                actions.add(SyncAction.SetAction(userDocRef.collection("marks").document(markKey), mark))
            }

            actions.add(SyncAction.DeleteAction(userDocRef.collection("students").document(plan.oldStudentKey)))
            plan.oldMarkKeys.forEach { oldMarkKey ->
                actions.add(SyncAction.DeleteAction(userDocRef.collection("marks").document(oldMarkKey)))
            }

            plan.tombstones.forEach { tombstone ->
                actions.add(SyncAction.SetAction(userDocRef.collection("tombstones").document(tombstone.key), tombstone))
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
            Log.e(TAG, "Sync roll change failed: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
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
            Log.e(TAG, "Delete single document failed: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }
}
