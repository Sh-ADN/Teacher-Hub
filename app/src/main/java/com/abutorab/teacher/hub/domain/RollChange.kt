package com.abutorab.teacher.hub.domain

import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.TombstoneUtils

sealed interface RollChangeResult {
    data object NoOp : RollChangeResult
    data class Error(val message: String) : RollChangeResult
    data class Plan(
        val oldStudent: StudentEntity,
        val newStudent: StudentEntity,
        val newMarks: List<MarkEntity>,
        val oldStudentKey: String,
        val oldMarkKeys: List<String>,
        val tombstones: List<DeletedRecordEntity>
    ) : RollChangeResult
}

fun planRollChange(
    oldRoll: Int,
    newRoll: Int,
    year: Int,
    students: List<StudentEntity>,
    marks: List<MarkEntity>,
    now: Long,
    newName: String? = null
): RollChangeResult {
    if (newRoll <= 0) {
        return RollChangeResult.Error("Roll number must be greater than 0")
    }
    if (oldRoll == newRoll) {
        return RollChangeResult.NoOp
    }

    val oldStudent = students.find { it.year == year && it.rollNumber == oldRoll }
        ?: return RollChangeResult.Error("Student with roll $oldRoll not found in $year")

    if (students.any { it.year == year && it.rollNumber == newRoll }) {
        return RollChangeResult.Error("Roll $newRoll already exists in $year")
    }

    val resolvedName = newName?.takeIf { it.isNotBlank() } ?: oldStudent.name
    val newStudent = oldStudent.copy(
        rollNumber = newRoll,
        name = resolvedName,
        updatedAt = now
    )

    val oldMarks = marks.filter { it.year == year && it.rollNumber == oldRoll }
    val newMarks = oldMarks.map { mark ->
        mark.copy(rollNumber = newRoll, updatedAt = now)
    }

    val oldStudentKey = TombstoneUtils.studentKey(year, oldRoll)
    val oldMarkKeys = oldMarks.map { mark ->
        TombstoneUtils.markKey(mark.year, mark.term, mark.rollNumber, mark.subjectId)
    }

    val tombstones = buildList {
        add(
            DeletedRecordEntity(
                key = oldStudentKey,
                type = TombstoneUtils.TYPE_STUDENT,
                deletedAt = now
            )
        )
        oldMarkKeys.forEach { markKey ->
            add(
                DeletedRecordEntity(
                    key = markKey,
                    type = TombstoneUtils.TYPE_MARK,
                    deletedAt = now
                )
            )
        }
    }

    return RollChangeResult.Plan(
        oldStudent = oldStudent,
        newStudent = newStudent,
        newMarks = newMarks,
        oldStudentKey = oldStudentKey,
        oldMarkKeys = oldMarkKeys,
        tombstones = tombstones
    )
}
