package com.abutorab.teacher.hub.sync

import com.abutorab.teacher.hub.data.AppRepository
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

sealed class SyncStatus {
    data object Idle : SyncStatus()
    data object Syncing : SyncStatus()
    data class Synced(val timestamp: Long) : SyncStatus()
    data class Error(val message: String) : SyncStatus()
}

private sealed interface SyncAction {
    data class SetAction(val ref: com.google.firebase.firestore.DocumentReference, val data: Any) : SyncAction
    data class DeleteAction(val ref: com.google.firebase.firestore.DocumentReference) : SyncAction
}

class SyncManager(private val repository: AppRepository) {
    private val firestore = FirebaseFirestore.getInstance()

    suspend fun hasCloudData(uid: String): Result<Boolean> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            val sTask = userDocRef.collection("students").limit(1).get()
            val mTask = userDocRef.collection("marks").limit(1).get()
            val subTask = userDocRef.collection("subjects").limit(1).get()

            val sSnap = sTask.await()
            val mSnap = mTask.await()
            val subSnap = subTask.await()

            val hasAny = !sSnap.isEmpty || !mSnap.isEmpty || !subSnap.isEmpty
            Result.success(hasAny)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun hasLocalData(): Boolean {
        return repository.getStudentCountGlobal() > 0
    }

    suspend fun autoMergeWithCloud(uid: String): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)

            // 1. Fetch current cloud snapshots
            val cloudStudentsSnap = userDocRef.collection("students").get().await()
            val cloudSubjectsSnap = userDocRef.collection("subjects").get().await()
            val cloudMarksSnap = userDocRef.collection("marks").get().await()

            val cloudStudents = cloudStudentsSnap.documents.mapNotNull { it.toObject(StudentEntity::class.java) }
            val cloudSubjects = cloudSubjectsSnap.documents.mapNotNull { it.toObject(SubjectEntity::class.java) }
            val cloudMarks = cloudMarksSnap.documents.mapNotNull { it.toObject(MarkEntity::class.java) }

            // 2. Fetch current local data
            val localStudents = repository.allStudentsGlobal.first()
            val localSubjects = repository.allSubjects.first()
            val localMarks = repository.allMarksGlobal.first()

            // 3. Merge Students: union keyed by (rollNumber, year). Local takes precedence.
            val mergedStudentsMap = linkedMapOf<Pair<Int, Int>, StudentEntity>()
            cloudStudents.forEach { s -> mergedStudentsMap[s.rollNumber to s.year] = s }
            localStudents.forEach { s -> mergedStudentsMap[s.rollNumber to s.year] = s }
            val mergedStudents = mergedStudentsMap.values.toList()

            // 4. Merge Subjects: union keyed by id. Local takes precedence.
            val mergedSubjectsMap = linkedMapOf<String, SubjectEntity>()
            cloudSubjects.forEach { s -> mergedSubjectsMap[s.id] = s }
            localSubjects.forEach { s -> mergedSubjectsMap[s.id] = s }
            val mergedSubjects = mergedSubjectsMap.values.toList()

            // 5. Merge Marks: union keyed by (rollNumber, subjectId, year, term). Local takes precedence.
            val validStudentKeys = mergedStudents.map { it.rollNumber to it.year }.toSet()
            val mergedMarksMap = linkedMapOf<String, MarkEntity>()
            cloudMarks.filter { (it.rollNumber to it.year) in validStudentKeys }.forEach { m ->
                val key = "${m.year}_${m.term}_${m.rollNumber}_${m.subjectId}"
                mergedMarksMap[key] = m
            }
            localMarks.filter { (it.rollNumber to it.year) in validStudentKeys }.forEach { m ->
                val key = "${m.year}_${m.term}_${m.rollNumber}_${m.subjectId}"
                mergedMarksMap[key] = m
            }
            val mergedMarks = mergedMarksMap.values.toList()

            // 6. Update local Room database with the merged state
            if (mergedStudents.isNotEmpty() || mergedSubjects.isNotEmpty() || mergedMarks.isNotEmpty()) {
                repository.replaceAllData(mergedSubjects, mergedStudents, mergedMarks)
            }

            // 7. Push merged union state to Firestore (safe set operations)
            val actions = mutableListOf<SyncAction>()
            mergedStudents.forEach { student ->
                val ref = userDocRef.collection("students").document("${student.year}_${student.rollNumber}")
                actions.add(SyncAction.SetAction(ref, student))
            }
            mergedSubjects.forEach { subject ->
                val ref = userDocRef.collection("subjects").document(subject.id)
                actions.add(SyncAction.SetAction(ref, subject))
            }
            mergedMarks.forEach { mark ->
                val ref = userDocRef.collection("marks").document("${mark.year}_${mark.term}_${mark.rollNumber}_${mark.subjectId}")
                actions.add(SyncAction.SetAction(ref, mark))
            }

            for (chunk in actions.chunked(400)) {
                val batch = firestore.batch()
                for (action in chunk) {
                    when (action) {
                        is SyncAction.SetAction -> batch.set(action.ref, action.data)
                        is SyncAction.DeleteAction -> batch.delete(action.ref)
                    }
                }
                batch.commit().await()
            }

            Result.success(Unit)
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

            val actions = mutableListOf<SyncAction>()

            students.forEach { student ->
                val ref = userDocRef.collection("students").document("${student.year}_${student.rollNumber}")
                actions.add(SyncAction.SetAction(ref, student))
            }

            subjects.forEach { subject ->
                val ref = userDocRef.collection("subjects").document(subject.id)
                actions.add(SyncAction.SetAction(ref, subject))
            }

            marks.forEach { mark ->
                val ref = userDocRef.collection("marks").document("${mark.year}_${mark.term}_${mark.rollNumber}_${mark.subjectId}")
                actions.add(SyncAction.SetAction(ref, mark))
            }

            if (deleteMissingFromCloud) {
                val localStudentIds = students.map { "${it.year}_${it.rollNumber}" }.toSet()
                val localSubjectIds = subjects.map { it.id }.toSet()
                val localMarkIds = marks.map { "${it.year}_${it.term}_${it.rollNumber}_${it.subjectId}" }.toSet()

                val cloudStudentsSnap = userDocRef.collection("students").get().await()
                val cloudSubjectsSnap = userDocRef.collection("subjects").get().await()
                val cloudMarksSnap = userDocRef.collection("marks").get().await()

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
                batch.commit().await()
            }

            Result.success(Unit)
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
                batch.commit().await()
            }
            Result.success(Unit)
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
                    val ref = userDocRef.collection("students").document("${student.year}_${student.rollNumber}")
                    batch.set(ref, student)
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun pullAllFromCloud(uid: String): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)

            val studentsSnapshot = userDocRef.collection("students").get().await()
            val subjectsSnapshot = userDocRef.collection("subjects").get().await()
            val marksSnapshot = userDocRef.collection("marks").get().await()

            val students = studentsSnapshot.documents.mapNotNull { it.toObject(StudentEntity::class.java) }
            val subjects = subjectsSnapshot.documents.mapNotNull { it.toObject(SubjectEntity::class.java) }
            val marks = marksSnapshot.documents.mapNotNull { it.toObject(MarkEntity::class.java) }

            val studentKeys = students.map { it.rollNumber to it.year }.toSet()
            val filteredMarks = marks.filter { (it.rollNumber to it.year) in studentKeys }

            if (students.isNotEmpty() || subjects.isNotEmpty() || filteredMarks.isNotEmpty()) {
                repository.replaceAllData(subjects, students, filteredMarks)
            }
            Result.success(Unit)
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun deleteStudentAndMarks(uid: String, year: Int, rollNumber: Int): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            userDocRef.collection("students").document("${year}_${rollNumber}").delete().await()

            val marksSnapshot = userDocRef.collection("marks")
                .whereEqualTo("year", year)
                .whereEqualTo("rollNumber", rollNumber)
                .get()
                .await()

            val markDocs = marksSnapshot.documents
            for (chunk in markDocs.chunked(400)) {
                val batch = firestore.batch()
                for (doc in chunk) {
                    batch.delete(doc.reference)
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun syncSubjectDeletionOrTransfer(uid: String, oldSubjectId: String, replaceWithId: String?): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)
            userDocRef.collection("subjects").document(oldSubjectId).delete().await()

            val marksSnapshot = userDocRef.collection("marks").whereEqualTo("subjectId", oldSubjectId).get().await()
            for (chunk in marksSnapshot.documents.chunked(400)) {
                val batch = firestore.batch()
                for (doc in chunk) {
                    batch.delete(doc.reference)
                }
                batch.commit().await()
            }

            if (replaceWithId != null) {
                val allMarks = repository.allMarksGlobal.first()
                val transferredMarks = allMarks.filter { it.subjectId == replaceWithId }
                for (chunk in transferredMarks.chunked(400)) {
                    val batch = firestore.batch()
                    for (mark in chunk) {
                        val ref = userDocRef.collection("marks").document("${mark.year}_${mark.term}_${mark.rollNumber}_${mark.subjectId}")
                        batch.set(ref, mark)
                    }
                    batch.commit().await()
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun pushSingleChange(uid: String, collection: String, id: String, data: Any): Result<Unit> {
        return try {
            firestore.collection("users").document(uid).collection(collection).document(id).set(data).await()
            Result.success(Unit)
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }

    suspend fun deleteSingleDocument(uid: String, collection: String, id: String): Result<Unit> {
        return try {
            firestore.collection("users").document(uid).collection(collection).document(id).delete().await()
            Result.success(Unit)
        } catch (e: Exception) {
            e.printStackTrace()
            Result.failure(e)
        }
    }
}
