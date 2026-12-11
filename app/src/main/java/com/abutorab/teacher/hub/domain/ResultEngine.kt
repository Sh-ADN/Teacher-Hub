package com.abutorab.teacher.hub.domain

import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity

fun buildTabulation(
    subjects: List<SubjectEntity>,
    students: List<StudentEntity>,
    marks: List<MarkEntity>,
    ardhoMarks: List<MarkEntity> = emptyList(),
    barshikMarks: List<MarkEntity> = emptyList(),
    term: String = "ARDHOBARSHIK",
    ardhoPercent: Int = 50
): List<TabulationRow> {
    val ardhoMap = ardhoMarks.associateBy { Pair(it.rollNumber, it.subjectId) }
    val barshikMap = barshikMarks.associateBy { Pair(it.rollNumber, it.subjectId) }
    val termMarksMap = marks.associateBy { Pair(it.rollNumber, it.subjectId) }

    val isSomonnito = term == "SOMONNITO"

    val bangla1Subj = subjects.find { it.title.contains("bangla", true) && it.title.contains("1st", true) }
    val bangla2Subj = subjects.find { it.title.contains("bangla", true) && it.title.contains("2nd", true) }
    val english1Subj = subjects.find { it.title.contains("english", true) && it.title.contains("1st", true) }
    val english2Subj = subjects.find { it.title.contains("english", true) && it.title.contains("2nd", true) }

    val studentResultsByRoll = students.associate { student ->
        // Build full results map ensuring every subject exists (even if missing/null)
        val results = subjects.associate { subj ->
            val key = Pair(student.rollNumber, subj.id)
            val sr = if (isSomonnito) {
                val ardho = ardhoMap[key]
                val barshik = barshikMap[key]
                val exact = CalculationUtils.getSomonnitoExactTotal(ardho, barshik, ardhoPercent, subj)
                if (exact != null) {
                    SubjectResult(subj, null, null, null, exactTotal = exact)
                } else {
                    SubjectResult(subj, null, null, null, exactTotal = null)
                }
            } else {
                val mark = termMarksMap[key]
                SubjectResult(subj, mark?.mcq, mark?.written, mark?.practical)
            }
            subj.id to sr
        }
        student.rollNumber to results
    }

    val expectedSubjectIds = subjects
        .filter { subj ->
            studentResultsByRoll.values.any { results -> results[subj.id]?.isEntered == true }
        }
        .map { it.id }
        .toMutableSet()

    if (bangla1Subj != null && bangla2Subj != null) {
        if (bangla1Subj.id in expectedSubjectIds || bangla2Subj.id in expectedSubjectIds) {
            expectedSubjectIds.add(bangla1Subj.id)
            expectedSubjectIds.add(bangla2Subj.id)
        }
    }
    if (english1Subj != null && english2Subj != null) {
        if (english1Subj.id in expectedSubjectIds || english2Subj.id in expectedSubjectIds) {
            expectedSubjectIds.add(english1Subj.id)
            expectedSubjectIds.add(english2Subj.id)
        }
    }

    val expectedCount = expectedSubjectIds.size

    val tabulationRows = students.map { student ->
        val results = studentResultsByRoll[student.rollNumber] ?: emptyMap()

        var totalMarks = 0.0
        var totalPoints = 0.0
        var failedSubjectCount = 0
        var normalSubjectCount = 0

        val bangla1 = bangla1Subj?.let { results[it.id] }
        val bangla2 = bangla2Subj?.let { results[it.id] }
        val english1 = english1Subj?.let { results[it.id] }
        val english2 = english2Subj?.let { results[it.id] }

        val combinedSubjects = setOfNotNull(bangla1?.subject?.id, bangla2?.subject?.id, english1?.subject?.id, english2?.subject?.id)

        fun processCombined(paper1: SubjectResult?, paper2: SubjectResult?) {
            val p1Inputted = paper1?.isEntered == true
            val p2Inputted = paper2?.isEntered == true

            if (paper1 != null && paper2 != null) {
                if (p1Inputted && p2Inputted) {
                    val total = paper1.total + paper2.total
                    totalMarks += total

                    val combinedGrade = calculateGrade(
                        total,
                        paper1.subject.maxMarks + paper2.subject.maxMarks,
                        paper1.subject.passMarks + paper2.subject.passMarks
                    )

                    if (combinedGrade.point == 0.0) {
                        failedSubjectCount++
                    }

                    totalPoints += combinedGrade.point
                    normalSubjectCount++
                } else if (p1Inputted) {
                    totalMarks += paper1.total
                    val grade = calculateGrade(paper1.total, paper1.subject.maxMarks, paper1.subject.passMarks)
                    if (grade.point == 0.0) failedSubjectCount++
                    totalPoints += grade.point
                    normalSubjectCount++
                } else if (p2Inputted) {
                    totalMarks += paper2.total
                    val grade = calculateGrade(paper2.total, paper2.subject.maxMarks, paper2.subject.passMarks)
                    if (grade.point == 0.0) failedSubjectCount++
                    totalPoints += grade.point
                    normalSubjectCount++
                }
            } else if (paper1 != null && p1Inputted) {
                totalMarks += paper1.total
                val grade = calculateGrade(paper1.total, paper1.subject.maxMarks, paper1.subject.passMarks)
                if (grade.point == 0.0) failedSubjectCount++
                totalPoints += grade.point
                normalSubjectCount++
            } else if (paper2 != null && p2Inputted) {
                totalMarks += paper2.total
                val grade = calculateGrade(paper2.total, paper2.subject.maxMarks, paper2.subject.passMarks)
                if (grade.point == 0.0) failedSubjectCount++
                totalPoints += grade.point
                normalSubjectCount++
            }
        }

        processCombined(bangla1, bangla2)
        processCombined(english1, english2)

        results.values.forEach { result ->
            if (!combinedSubjects.contains(result.subject.id)) {
                if (result.isEntered) {
                    totalMarks += result.total

                    val grade = calculateGrade(result.total, result.subject.maxMarks, result.subject.passMarks)
                    if (grade.point == 0.0) {
                        failedSubjectCount++
                    }

                    totalPoints += grade.point
                    normalSubjectCount++
                }
            }
        }

        val enteredCount = expectedSubjectIds.count { id -> results[id]?.isEntered == true }
        val isIncomplete = expectedCount > 0 && enteredCount in 1 until expectedCount

        var finalGpa = 0.0
        var finalGrade = if (normalSubjectCount == 0 || isIncomplete) "-" else "F"
        val finalFailedCount = if (isIncomplete) 0 else failedSubjectCount

        if (!isIncomplete && failedSubjectCount == 0 && normalSubjectCount > 0) {
            finalGpa = calculateTruncatedGpa(totalPoints, normalSubjectCount)

            finalGrade = when {
                finalGpa >= 5.0 -> "A+"
                finalGpa >= 4.0 -> "A"
                finalGpa >= 3.5 -> "A-"
                finalGpa >= 3.0 -> "B"
                finalGpa >= 2.0 -> "C"
                finalGpa >= 1.0 -> "D"
                else -> "F"
            }
        }

        TabulationRow(
            student = student,
            results = results,
            totalMarks = totalMarks,
            finalGpa = finalGpa,
            finalGrade = finalGrade,
            failedSubjectCount = finalFailedCount,
            isIncomplete = isIncomplete,
            enteredSubjectCount = enteredCount,
            expectedSubjectCount = expectedCount
        )
    }

    // Calculate merit position
    return assignMeritPositions(tabulationRows).sortedBy { it.student.rollNumber } // Return sorted by roll number for the grid
}
