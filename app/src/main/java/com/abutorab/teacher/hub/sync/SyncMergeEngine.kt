package com.abutorab.teacher.hub.sync

import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TombstoneUtils

data class SyncMergeResult(
    val mergedStudents: List<StudentEntity>,
    val mergedSubjects: List<SubjectEntity>,
    val mergedMarks: List<MarkEntity>,
    val mergedTombstones: List<DeletedRecordEntity>,
    val cloudStudentIdsToDelete: List<String>,
    val cloudSubjectIdsToDelete: List<String>,
    val cloudMarkIdsToDelete: List<String>,
    val cloudTombstoneKeysToDelete: List<String>
)

object SyncMergeEngine {
    fun merge(
        cloudStudentsById: Map<String, StudentEntity>,
        cloudSubjectsById: Map<String, SubjectEntity>,
        cloudMarksById: Map<String, MarkEntity>,
        cloudTombstonesByKey: Map<String, DeletedRecordEntity>,
        localStudents: List<StudentEntity>,
        localSubjects: List<SubjectEntity>,
        localMarks: List<MarkEntity>,
        localTombstones: List<DeletedRecordEntity>
    ): SyncMergeResult {
        // 1. Merge tombstones by key: larger deletedAt wins (tie: keep local)
        val mergedTombstonesMap = linkedMapOf<String, DeletedRecordEntity>()
        cloudTombstonesByKey.values.forEach { cloud ->
            mergedTombstonesMap[cloud.key] = cloud
        }
        localTombstones.forEach { local ->
            val existing = mergedTombstonesMap[local.key]
            if (existing == null || local.deletedAt >= existing.deletedAt) {
                mergedTombstonesMap[local.key] = local
            }
        }

        // 2. Merge Students by (rollNumber, year): larger updatedAt wins (tie: keep local)
        val candidateStudentsMap = linkedMapOf<Pair<Int, Int>, StudentEntity>()
        cloudStudentsById.values.forEach { cloud ->
            val key = cloud.rollNumber to cloud.year
            val existing = candidateStudentsMap[key]
            if (existing == null || cloud.updatedAt > existing.updatedAt) {
                candidateStudentsMap[key] = cloud
            }
        }
        localStudents.forEach { local ->
            val key = local.rollNumber to local.year
            val existing = candidateStudentsMap[key]
            if (existing == null || local.updatedAt >= existing.updatedAt) {
                candidateStudentsMap[key] = local
            }
        }

        val survivingStudentByDocId = linkedMapOf<String, StudentEntity>()
        val mergedStudents = candidateStudentsMap.values.filter { student ->
            val tKey = TombstoneUtils.studentKey(student.year, student.rollNumber)
            val tombstone = mergedTombstonesMap[tKey]
            val isDeleted = tombstone != null &&
                tombstone.type == TombstoneUtils.TYPE_STUDENT &&
                tombstone.deletedAt > student.updatedAt
            if (!isDeleted) {
                survivingStudentByDocId[tKey] = student
            }
            !isDeleted
        }

        // 3. Merge Subjects by id: larger updatedAt wins (tie: keep local)
        val candidateSubjectsMap = linkedMapOf<String, SubjectEntity>()
        cloudSubjectsById.values.forEach { cloud ->
            val existing = candidateSubjectsMap[cloud.id]
            if (existing == null || cloud.updatedAt > existing.updatedAt) {
                candidateSubjectsMap[cloud.id] = cloud
            }
        }
        localSubjects.forEach { local ->
            val existing = candidateSubjectsMap[local.id]
            if (existing == null || local.updatedAt >= existing.updatedAt) {
                candidateSubjectsMap[local.id] = local
            }
        }

        val survivingSubjectById = linkedMapOf<String, SubjectEntity>()
        val killedSubjectIds = mutableSetOf<String>()
        val mergedSubjects = candidateSubjectsMap.values.filter { subject ->
            val tKey = TombstoneUtils.subjectKey(subject.id)
            val tombstone = mergedTombstonesMap[tKey]
            val isDeleted = tombstone != null &&
                tombstone.type == TombstoneUtils.TYPE_SUBJECT &&
                tombstone.deletedAt > subject.updatedAt
            if (isDeleted) {
                killedSubjectIds.add(subject.id)
            } else {
                survivingSubjectById[subject.id] = subject
            }
            !isDeleted
        }

        // 4. Merge Marks by (year, term, rollNumber, subjectId): larger updatedAt wins (tie: keep local)
        val validStudentKeys = mergedStudents.map { it.rollNumber to it.year }.toSet()
        val candidateMarksMap = linkedMapOf<String, MarkEntity>()
        cloudMarksById.values.forEach { cloud ->
            val key = TombstoneUtils.markKey(cloud.year, cloud.term, cloud.rollNumber, cloud.subjectId)
            val existing = candidateMarksMap[key]
            if (existing == null || cloud.updatedAt > existing.updatedAt) {
                candidateMarksMap[key] = cloud
            }
        }
        localMarks.forEach { local ->
            val key = TombstoneUtils.markKey(local.year, local.term, local.rollNumber, local.subjectId)
            val existing = candidateMarksMap[key]
            if (existing == null || local.updatedAt >= existing.updatedAt) {
                candidateMarksMap[key] = local
            }
        }

        val survivingMarkByDocId = linkedMapOf<String, MarkEntity>()
        val mergedMarks = candidateMarksMap.entries.mapNotNull { (docId, mark) ->
            val markTombstone = mergedTombstonesMap[docId]
            val subjectTombstone = mergedTombstonesMap[TombstoneUtils.subjectKey(mark.subjectId)]
            val studentTombstone = mergedTombstonesMap[TombstoneUtils.studentKey(mark.year, mark.rollNumber)]

            val killedByMarkTombstone = markTombstone != null &&
                markTombstone.type == TombstoneUtils.TYPE_MARK &&
                markTombstone.deletedAt > mark.updatedAt
            val killedByStudent = (mark.rollNumber to mark.year) !in validStudentKeys ||
                (studentTombstone != null &&
                    studentTombstone.type == TombstoneUtils.TYPE_STUDENT &&
                    studentTombstone.deletedAt > mark.updatedAt &&
                    (mark.rollNumber to mark.year) !in validStudentKeys)
            val killedBySubject = mark.subjectId in killedSubjectIds ||
                (subjectTombstone != null &&
                    subjectTombstone.type == TombstoneUtils.TYPE_SUBJECT &&
                    subjectTombstone.deletedAt > mark.updatedAt &&
                    mark.subjectId !in survivingSubjectById)

            if (killedByMarkTombstone || killedByStudent || killedBySubject) {
                null
            } else {
                survivingMarkByDocId[docId] = mark
                mark
            }
        }

        // 5. Keep tombstones unless a surviving record has updatedAt >= tombstone.deletedAt
        val effectiveTombstones = mergedTombstonesMap.values.filter { tombstone ->
            when (tombstone.type) {
                TombstoneUtils.TYPE_STUDENT -> {
                    val survivor = survivingStudentByDocId[tombstone.key]
                    survivor == null || tombstone.deletedAt > survivor.updatedAt
                }
                TombstoneUtils.TYPE_SUBJECT -> {
                    val survivor = survivingSubjectById[tombstone.key]
                    survivor == null || tombstone.deletedAt > survivor.updatedAt
                }
                TombstoneUtils.TYPE_MARK -> {
                    val survivor = survivingMarkByDocId[tombstone.key]
                    survivor == null || tombstone.deletedAt > survivor.updatedAt
                }
                else -> true
            }
        }
        val effectiveTombstoneKeys = effectiveTombstones.map { it.key }.toSet()

        val cloudStudentIdsToDelete = cloudStudentsById.keys.filter { it !in survivingStudentByDocId }
        val cloudSubjectIdsToDelete = cloudSubjectsById.keys.filter { it !in survivingSubjectById }
        val cloudMarkIdsToDelete = cloudMarksById.keys.filter { it !in survivingMarkByDocId }
        val cloudTombstoneKeysToDelete = cloudTombstonesByKey.keys.filter { it !in effectiveTombstoneKeys }

        return SyncMergeResult(
            mergedStudents = mergedStudents,
            mergedSubjects = mergedSubjects,
            mergedMarks = mergedMarks,
            mergedTombstones = effectiveTombstones,
            cloudStudentIdsToDelete = cloudStudentIdsToDelete,
            cloudSubjectIdsToDelete = cloudSubjectIdsToDelete,
            cloudMarkIdsToDelete = cloudMarkIdsToDelete,
            cloudTombstoneKeysToDelete = cloudTombstoneKeysToDelete
        )
    }
}
