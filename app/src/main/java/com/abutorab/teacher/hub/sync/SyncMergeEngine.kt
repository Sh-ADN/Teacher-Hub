package com.abutorab.teacher.hub.sync

import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TombstoneUtils

private const val CLOCK_SUSPICIOUS_THRESHOLD_MS = 24L * 60L * 60L * 1000L

fun isClockSuspicious(now: Long, newestTimeSeen: Long): Boolean {
    if (newestTimeSeen <= 0L) return false
    return (newestTimeSeen - now) > CLOCK_SUSPICIOUS_THRESHOLD_MS
}

fun findNewestTimestamp(
    students: Iterable<StudentEntity> = emptyList(),
    subjects: Iterable<SubjectEntity> = emptyList(),
    marks: Iterable<MarkEntity> = emptyList(),
    tombstones: Iterable<DeletedRecordEntity> = emptyList()
): Long {
    var newest = 0L
    students.forEach { if (it.updatedAt > newest) newest = it.updatedAt }
    subjects.forEach { if (it.updatedAt > newest) newest = it.updatedAt }
    marks.forEach { if (it.updatedAt > newest) newest = it.updatedAt }
    tombstones.forEach { if (it.deletedAt > newest) newest = it.deletedAt }
    return newest
}

data class SyncMergeResult(
    val mergedStudents: List<StudentEntity>,
    val mergedSubjects: List<SubjectEntity>,
    val mergedMarks: List<MarkEntity>,
    val mergedTombstones: List<DeletedRecordEntity>,
    val cloudStudentIdsToDelete: List<String>,
    val cloudSubjectIdsToDelete: List<String>,
    val cloudMarkIdsToDelete: List<String>,
    val cloudTombstoneKeysToDelete: List<String>,
    val newestTimeSeen: Long = 0L,
    val mergedNewestTimeSeen: Long = 0L
)

data class IncrementalMergeResult(
    val mergedStudents: List<StudentEntity>,
    val mergedSubjects: List<SubjectEntity>,
    val mergedMarks: List<MarkEntity>,
    val mergedTombstones: List<DeletedRecordEntity>,
    val studentsToPush: List<StudentEntity>,
    val subjectsToPush: List<SubjectEntity>,
    val marksToPush: List<MarkEntity>,
    val tombstonesToPush: List<DeletedRecordEntity>,
    val cloudStudentIdsToDelete: List<String>,
    val cloudSubjectIdsToDelete: List<String>,
    val cloudMarkIdsToDelete: List<String>,
    val cloudTombstoneKeysToDelete: List<String>,
    val newestTimeSeen: Long = 0L
)

object SyncMergeEngine {
    private const val PUSH_WINDOW_OVERLAP_MS = 300_000L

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
        val newestTimeSeen = maxOf(
            findNewestTimestamp(
                students = cloudStudentsById.values,
                subjects = cloudSubjectsById.values,
                marks = cloudMarksById.values,
                tombstones = cloudTombstonesByKey.values
            ),
            findNewestTimestamp(
                students = localStudents,
                subjects = localSubjects,
                marks = localMarks,
                tombstones = localTombstones
            )
        )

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
            val missingOrDeletedStudent = (mark.rollNumber to mark.year) !in validStudentKeys ||
                (studentTombstone != null &&
                    studentTombstone.type == TombstoneUtils.TYPE_STUDENT &&
                    studentTombstone.deletedAt > mark.updatedAt &&
                    (mark.rollNumber to mark.year) !in validStudentKeys)
            val killedBySubject = mark.subjectId in killedSubjectIds ||
                (subjectTombstone != null &&
                    subjectTombstone.type == TombstoneUtils.TYPE_SUBJECT &&
                    subjectTombstone.deletedAt > mark.updatedAt &&
                    mark.subjectId !in survivingSubjectById)

            if (killedByMarkTombstone || missingOrDeletedStudent || killedBySubject) {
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

        // Only delete cloud documents explicitly killed by a tombstone
        val cloudStudentIdsToDelete = cloudStudentsById.entries.mapNotNull { (docId, student) ->
            val tKey = TombstoneUtils.studentKey(student.year, student.rollNumber)
            val tombstone = mergedTombstonesMap[tKey] ?: mergedTombstonesMap[docId]
            val killedByTombstone = tKey !in survivingStudentByDocId &&
                tombstone != null &&
                tombstone.type == TombstoneUtils.TYPE_STUDENT &&
                tombstone.deletedAt > student.updatedAt
            if (killedByTombstone) docId else null
        }
        val cloudSubjectIdsToDelete = cloudSubjectsById.entries.mapNotNull { (docId, subject) ->
            val tKey = TombstoneUtils.subjectKey(subject.id)
            val tombstone = mergedTombstonesMap[tKey] ?: mergedTombstonesMap[docId]
            val killedByTombstone = subject.id !in survivingSubjectById &&
                tombstone != null &&
                tombstone.type == TombstoneUtils.TYPE_SUBJECT &&
                tombstone.deletedAt > subject.updatedAt
            if (killedByTombstone) docId else null
        }
        val cloudMarkIdsToDelete = cloudMarksById.entries.mapNotNull { (docId, mark) ->
            val markKey = TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId)
            val markTombstone = mergedTombstonesMap[markKey] ?: mergedTombstonesMap[docId]
            val studentTombstone = mergedTombstonesMap[TombstoneUtils.studentKey(mark.year, mark.rollNumber)]
            val subjectTombstone = mergedTombstonesMap[TombstoneUtils.subjectKey(mark.subjectId)]

            val killedByMarkTombstone = markKey !in survivingMarkByDocId &&
                markTombstone != null &&
                markTombstone.type == TombstoneUtils.TYPE_MARK &&
                markTombstone.deletedAt > mark.updatedAt
            val killedByStudentTombstone = (mark.rollNumber to mark.year) !in validStudentKeys &&
                studentTombstone != null &&
                studentTombstone.type == TombstoneUtils.TYPE_STUDENT
            val killedBySubjectTombstone = mark.subjectId !in survivingSubjectById &&
                subjectTombstone != null &&
                subjectTombstone.type == TombstoneUtils.TYPE_SUBJECT

            if (killedByMarkTombstone || killedByStudentTombstone || killedBySubjectTombstone) {
                docId
            } else {
                null
            }
        }
        val cloudTombstoneKeysToDelete = cloudTombstonesByKey.keys.filter { it !in effectiveTombstoneKeys }
        val mergedNewestTimeSeen = findNewestTimestamp(
            students = mergedStudents,
            subjects = mergedSubjects,
            marks = mergedMarks,
            tombstones = effectiveTombstones
        )

        return SyncMergeResult(
            mergedStudents = mergedStudents,
            mergedSubjects = mergedSubjects,
            mergedMarks = mergedMarks,
            mergedTombstones = effectiveTombstones,
            cloudStudentIdsToDelete = cloudStudentIdsToDelete,
            cloudSubjectIdsToDelete = cloudSubjectIdsToDelete,
            cloudMarkIdsToDelete = cloudMarkIdsToDelete,
            cloudTombstoneKeysToDelete = cloudTombstoneKeysToDelete,
            newestTimeSeen = newestTimeSeen,
            mergedNewestTimeSeen = mergedNewestTimeSeen
        )
    }

    fun mergeIncremental(
        pulledCloudStudentsById: Map<String, StudentEntity>,
        pulledCloudSubjectsById: Map<String, SubjectEntity>,
        pulledCloudMarksById: Map<String, MarkEntity>,
        pulledCloudTombstonesByKey: Map<String, DeletedRecordEntity>,
        localStudents: List<StudentEntity>,
        localSubjects: List<SubjectEntity>,
        localMarks: List<MarkEntity>,
        localTombstones: List<DeletedRecordEntity>,
        lastPushTime: Long
    ): IncrementalMergeResult {
        val merged = merge(
            cloudStudentsById = pulledCloudStudentsById,
            cloudSubjectsById = pulledCloudSubjectsById,
            cloudMarksById = pulledCloudMarksById,
            cloudTombstonesByKey = pulledCloudTombstonesByKey,
            localStudents = localStudents,
            localSubjects = localSubjects,
            localMarks = localMarks,
            localTombstones = localTombstones
        )

        val pushThreshold = lastPushTime - PUSH_WINDOW_OVERLAP_MS

        val studentsToPush = merged.mergedStudents.filter { student ->
            if (student.updatedAt < pushThreshold) {
                false
            } else {
                val docId = TombstoneUtils.studentKey(student.year, student.rollNumber)
                val cloudCopy = pulledCloudStudentsById[docId]
                cloudCopy == null || cloudCopy != student
            }
        }

        val subjectsToPush = merged.mergedSubjects.filter { subject ->
            if (subject.updatedAt < pushThreshold) {
                false
            } else {
                val docId = TombstoneUtils.subjectKey(subject.id)
                val cloudCopy = pulledCloudSubjectsById[docId]
                cloudCopy == null || cloudCopy != subject
            }
        }

        val marksToPush = merged.mergedMarks.filter { mark ->
            if (mark.updatedAt < pushThreshold) {
                false
            } else {
                val docId = TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId)
                val cloudCopy = pulledCloudMarksById[docId]
                cloudCopy == null || cloudCopy != mark
            }
        }

        val tombstonesToPush = merged.mergedTombstones.filter { tombstone ->
            if (tombstone.deletedAt < pushThreshold) {
                false
            } else {
                val cloudCopy = pulledCloudTombstonesByKey[tombstone.key]
                cloudCopy == null || cloudCopy != tombstone
            }
        }

        return IncrementalMergeResult(
            mergedStudents = merged.mergedStudents,
            mergedSubjects = merged.mergedSubjects,
            mergedMarks = merged.mergedMarks,
            mergedTombstones = merged.mergedTombstones,
            studentsToPush = studentsToPush,
            subjectsToPush = subjectsToPush,
            marksToPush = marksToPush,
            tombstonesToPush = tombstonesToPush,
            cloudStudentIdsToDelete = merged.cloudStudentIdsToDelete,
            cloudSubjectIdsToDelete = merged.cloudSubjectIdsToDelete,
            cloudMarkIdsToDelete = merged.cloudMarkIdsToDelete,
            cloudTombstoneKeysToDelete = merged.cloudTombstoneKeysToDelete,
            newestTimeSeen = merged.newestTimeSeen
        )
    }
}
