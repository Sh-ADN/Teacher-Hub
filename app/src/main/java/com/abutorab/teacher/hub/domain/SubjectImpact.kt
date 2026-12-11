package com.abutorab.teacher.hub.domain

import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.SubjectEntity

data class SubjectImpact(
    val studentCount: Int,
    val yearCount: Int,
    val hiddenMcqCount: Int,
    val hiddenPracticalCount: Int
)

data class FullWrittenImpact(
    val changedSubjectCount: Int,
    val totalHiddenMarks: Int
)

fun describeImpact(
    marks: List<MarkEntity>,
    subjectId: String,
    hidesMcq: Boolean,
    hidesPractical: Boolean
): SubjectImpact {
    val subjectMarks = marks.filter { mark ->
        mark.subjectId == subjectId &&
            (mark.mcq != null || mark.written != null || mark.practical != null)
    }
    val studentCount = subjectMarks.map { it.rollNumber to it.year }.distinct().size
    val yearCount = subjectMarks.map { it.year }.distinct().size
    val hiddenMcqCount = if (hidesMcq) subjectMarks.count { it.mcq != null } else 0
    val hiddenPracticalCount = if (hidesPractical) subjectMarks.count { it.practical != null } else 0

    return SubjectImpact(
        studentCount = studentCount,
        yearCount = yearCount,
        hiddenMcqCount = hiddenMcqCount,
        hiddenPracticalCount = hiddenPracticalCount
    )
}

fun describeFullWrittenImpact(
    subjects: List<SubjectEntity>,
    marks: List<MarkEntity>
): FullWrittenImpact {
    var changedSubjectCount = 0
    var totalHiddenMarks = 0

    subjects.forEach { subject ->
        val isFifty = subject.id == "154" ||
            subject.title.contains("ICT", true) ||
            subject.title.contains("Information", true) ||
            subject.id == "102" ||
            (subject.title.contains("Bangla", true) && subject.title.contains("2nd", true)) ||
            (subject.title.contains("বাংলা", true) && subject.title.contains("২য়", true)) ||
            subject.id == "108" ||
            (subject.title.contains("English", true) && subject.title.contains("2nd", true))

        val targetMax = if (isFifty) 50 else 100
        val targetPass = if (isFifty) 17 else 33

        val willChange = subject.maxMarks != targetMax ||
            subject.passMarks != targetPass ||
            subject.hasMcq ||
            subject.maxMcq != 0 ||
            !subject.hasWritten ||
            subject.maxWritten != targetMax ||
            subject.hasPractical ||
            subject.maxPractical != 0

        if (willChange) {
            changedSubjectCount++
        }

        val impact = describeImpact(
            marks = marks,
            subjectId = subject.id,
            hidesMcq = subject.hasMcq,
            hidesPractical = subject.hasPractical
        )
        totalHiddenMarks += impact.hiddenMcqCount + impact.hiddenPracticalCount
    }

    return FullWrittenImpact(
        changedSubjectCount = changedSubjectCount,
        totalHiddenMarks = totalHiddenMarks
    )
}
