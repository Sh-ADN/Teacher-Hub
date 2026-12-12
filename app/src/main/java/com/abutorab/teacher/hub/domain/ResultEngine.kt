package com.abutorab.teacher.hub.domain

import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity

private fun subjectIdsWithEnteredMarks(
    subjects: List<SubjectEntity>,
    resultsByRoll: Collection<Map<String, SubjectResult>>
): Set<String> = subjects
    .filter { subj ->
        resultsByRoll.any { results -> results[subj.id]?.isEntered == true }
    }
    .map { it.id }
    .toSet()

fun subjectsWithoutMarks(
    subjects: List<SubjectEntity>,
    results: List<TabulationRow>
): List<SubjectEntity> {
    val withMarks = subjectIdsWithEnteredMarks(subjects, results.map { it.results })
    return subjects.filter { it.id !in withMarks }
}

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

    val rawResultsByRoll = students.associate { student ->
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

    val hasMarksForSubject: Set<String> = subjectIdsWithEnteredMarks(subjects, rawResultsByRoll.values)

    val studentResultsByRoll = rawResultsByRoll.mapValues { (_, rawResults) ->
        rawResults.mapValues { (subjId, sr) ->
            if (subjId in hasMarksForSubject && !sr.isEntered) {
                if (isSomonnito) {
                    SubjectResult(sr.subject, null, null, null, exactTotal = 0.0)
                } else {
                    SubjectResult(
                        subject = sr.subject,
                        mcq = if (sr.subject.hasMcq) 0 else null,
                        written = if (sr.subject.hasWritten) 0 else null,
                        practical = if (sr.subject.hasPractical) 0 else null
                    )
                }
            } else {
                sr
            }
        }
    }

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

        var finalGpa = 0.0
        var finalGrade = if (normalSubjectCount == 0 || totalMarks == 0.0) "-" else "F"

        if (totalMarks > 0.0 && failedSubjectCount == 0 && normalSubjectCount > 0) {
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
            failedSubjectCount = failedSubjectCount
        )
    }

    // Calculate merit position
    return assignMeritPositions(tabulationRows).sortedBy { it.student.rollNumber } // Return sorted by roll number for the grid
}
