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

    suspend fun pushAllToCloud(uid: String): Result<Unit> {
        return try {
            val userDocRef = firestore.collection("users").document(uid)

            val students = repository.allStudentsGlobal.first()
            val subjects = repository.allSubjects.first()
            val marks = repository.allMarksGlobal.first()

            val writeActions = mutableListOf<Pair<com.google.firebase.firestore.DocumentReference, Any>>()

            students.forEach { student ->
                val ref = userDocRef.collection("students").document("${student.year}_${student.rollNumber}")
                writeActions.add(ref to student)
            }

            subjects.forEach { subject ->
                val ref = userDocRef.collection("subjects").document(subject.id)
                writeActions.add(ref to subject)
            }

            marks.forEach { mark ->
                val ref = userDocRef.collection("marks").document("${mark.year}_${mark.term}_${mark.rollNumber}_${mark.subjectId}")
                writeActions.add(ref to mark)
            }

            for (chunk in writeActions.chunked(400)) {
                val batch = firestore.batch()
                for ((ref, data) in chunk) {
                    batch.set(ref, data)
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
