package com.abutorab.teacher.hub.domain

import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity

data class SubjectResult(
    val subject: SubjectEntity,
    val mcq: Int?,
    val written: Int?,
    val practical: Int?,
    val exactTotal: Double? = null
) {
    val subjectId: String get() = subject.id
    val total: Double get() = exactTotal ?: ((mcq ?: 0) + (written ?: 0) + (practical ?: 0)).toDouble()
    val grade: Grade get() = calculateGrade(total, subject.maxMarks, subject.passMarks)
    val isEntered: Boolean get() = mcq != null || written != null || practical != null || exactTotal != null
}

data class StudentWithMark(
    val student: StudentEntity,
    val mark: MarkEntity?
)

typealias StudentMarkRow = StudentWithMark

data class SubjectMark(
    val subject: SubjectEntity,
    val mark: MarkEntity?
)

data class MarksheetData(
    val student: StudentEntity,
    val subjectMarks: List<SubjectMark>,
    val totalMcq: Int,
    val totalWritten: Int,
    val totalPractical: Int,
    val grandTotal: Double,
    val gpa: Double,
    val grade: String
)

data class TabulationRow(
    val student: StudentEntity,
    val results: Map<String, SubjectResult>, // Key is SubjectEntity.id
    val totalMarks: Double,
    val finalGpa: Double,
    val finalGrade: String,
    val failedSubjectCount: Int = 0,
    val meritPosition: Int = 0
) {
    val gpa: Double get() = finalGpa
    val grade: String get() = finalGrade
    val subjectMarksMap: Map<String, MarkEntity?>
        get() = results.mapValues { (_, res) ->
            if (res.isEntered) {
                MarkEntity(
                    rollNumber = student.rollNumber,
                    subjectId = res.subject.id,
                    mcq = res.mcq,
                    written = res.written ?: res.exactTotal?.toInt(),
                    practical = res.practical
                )
            } else {
                null
            }
        }
}
