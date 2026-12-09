package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.SubjectResult
import com.abutorab.teacher.hub.domain.TabulationRow
import com.abutorab.teacher.hub.domain.assignMeritPositions
import com.abutorab.teacher.hub.domain.calculateGrade
import com.abutorab.teacher.hub.domain.calculateTruncatedGpa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultCalculationTest {

    @Test
    fun testCalculateGradeEdges() {
        // 80+ is A+ (5.0)
        assertEquals("A+", calculateGrade(80.0, 100).letter)
        assertEquals(5.0, calculateGrade(80.0, 100).point, 0.01)

        // 79 is A (4.0)
        assertEquals("A", calculateGrade(79.0, 100).letter)
        assertEquals(4.0, calculateGrade(79.0, 100).point, 0.01)

        // 33 is D (1.0)
        assertEquals("D", calculateGrade(33.0, 100).letter)
        assertEquals(1.0, calculateGrade(33.0, 100).point, 0.01)

        // 32 is F (0.0)
        assertEquals("F", calculateGrade(32.0, 100).letter)
        assertEquals(0.0, calculateGrade(32.0, 100).point, 0.01)

        // 0 is F (0.0)
        assertEquals("F", calculateGrade(0.0, 100).letter)
        assertEquals(0.0, calculateGrade(0.0, 100).point, 0.01)

        // outOf = 0 returns F (0.0), no division by zero / Infinity
        assertEquals("F", calculateGrade(50.0, 0).letter)
        assertEquals(0.0, calculateGrade(50.0, 0).point, 0.01)

        // passMarks constraint: total 40 out of 100, but passMarks = 50 -> returns F
        assertEquals("F", calculateGrade(40.0, 100, 50).letter)
        assertEquals(0.0, calculateGrade(40.0, 100, 50).point, 0.01)
    }

    @Test
    fun testSomonnitoCalculation() {
        val ardhoMarks = listOf(
            MarkEntity(rollNumber = 1, subjectId = "101", year = 2026, term = "ARDHOBARSHIK", written = 60)
        )
        val barshikMarks = listOf(
            MarkEntity(rollNumber = 1, subjectId = "101", year = 2026, term = "BARSHIK", written = 80)
        )

        // 50% ardho (60) + 50% barshik (80) = 30 + 40 = 70
        val somonnito = CalculationUtils.getSomonnitoMarks(
            year = 2026,
            rollNumber = 1,
            subjectId = "101",
            ardhoPercent = 50,
            ardhoMarks = ardhoMarks,
            barshikMarks = barshikMarks
        )

        assertEquals(70, somonnito?.written)
        assertEquals("SOMONNITO", somonnito?.term)
    }

    @Test
    fun testExactSomonnitoCalculation() {
        val ardhoMarks = listOf(
            MarkEntity(rollNumber = 1, subjectId = "101", year = 2026, term = "ARDHOBARSHIK", written = 63)
        )
        val barshikMarks = listOf(
            MarkEntity(rollNumber = 1, subjectId = "101", year = 2026, term = "BARSHIK", written = 64)
        )

        // (63 + 64) / 2 = 63.5
        val exactTotal = CalculationUtils.getSomonnitoExactTotal(
            ardho = ardhoMarks[0],
            barshik = barshikMarks[0],
            ardhoPercent = 50
        )
        assertEquals(63.5, exactTotal!!, 0.001)
        assertEquals("63.5", CalculationUtils.formatMark(exactTotal))

        val grade = calculateGrade(63.5, 100, 33)
        assertEquals("A-", grade.letter)
        assertEquals(3.5, grade.point, 0.01)
    }

    @Test
    fun testDoubleGradeBoundaries() {
        assertEquals("A", calculateGrade(79.9, 100).letter)
        assertEquals(4.0, calculateGrade(79.9, 100).point, 0.01)

        assertEquals("A+", calculateGrade(80.0, 100).letter)
        assertEquals(5.0, calculateGrade(80.0, 100).point, 0.01)

        assertEquals("F", calculateGrade(32.5, 100, passMarks = 33).letter)
        assertEquals("D", calculateGrade(33.0, 100, passMarks = 33).letter)
    }

    @Test
    fun testDisabledMcqComponentExcludedFromTotalAndSomonnito() {
        val fullWrittenSubject = SubjectEntity(
            id = "101",
            title = "Bangla 1st Paper",
            maxMarks = 100,
            passMarks = 33,
            hasMcq = false,
            maxMcq = 0,
            hasWritten = true,
            maxWritten = 100,
            hasPractical = false,
            maxPractical = 0
        )

        val result = SubjectResult(
            subject = fullWrittenSubject,
            mcq = 25,
            written = 55,
            practical = null
        )

        assertNull(result.activeMcq)
        assertEquals(55, result.activeWritten)
        assertEquals(55.0, result.total, 0.001)
        assertTrue(result.isEntered)

        val onlyDisabledEntered = SubjectResult(
            subject = fullWrittenSubject,
            mcq = 25,
            written = null,
            practical = null
        )
        assertFalse(onlyDisabledEntered.isEntered)
        assertEquals(0.0, onlyDisabledEntered.total, 0.001)

        val ardho = MarkEntity(rollNumber = 1, subjectId = "101", year = 2026, term = "ARDHOBARSHIK", mcq = 25, written = 55)
        val barshik = MarkEntity(rollNumber = 1, subjectId = "101", year = 2026, term = "BARSHIK", mcq = 20, written = 65)
        val somonnitoExact = CalculationUtils.getSomonnitoExactTotal(ardho, barshik, ardhoPercent = 50, subject = fullWrittenSubject)
        assertEquals(60.0, somonnitoExact!!, 0.001)
    }

    @Test
    fun testSchoolMeritRankingOrder() {
        val unevaluated = TabulationRow(
            student = StudentEntity(rollNumber = 1, name = "Unevaluated", year = 2026),
            results = emptyMap(),
            totalMarks = 0.0,
            finalGpa = 0.0,
            finalGrade = "-",
            failedSubjectCount = 0
        )
        val failedHighTotal = TabulationRow(
            student = StudentEntity(rollNumber = 2, name = "Failed High", year = 2026),
            results = emptyMap(),
            totalMarks = 500.0,
            finalGpa = 0.0,
            finalGrade = "F",
            failedSubjectCount = 1
        )
        val passedLowerTotal = TabulationRow(
            student = StudentEntity(rollNumber = 3, name = "Passed Lower", year = 2026),
            results = emptyMap(),
            totalMarks = 350.0,
            finalGpa = 3.0,
            finalGrade = "B",
            failedSubjectCount = 0
        )
        val passedTieRoll5 = TabulationRow(
            student = StudentEntity(rollNumber = 5, name = "Tie Roll 5", year = 2026),
            results = emptyMap(),
            totalMarks = 420.0,
            finalGpa = 3.5,
            finalGrade = "A-",
            failedSubjectCount = 0
        )
        val passedTieRoll4HigherGpaIgnored = TabulationRow(
            student = StudentEntity(rollNumber = 4, name = "Tie Roll 4", year = 2026),
            results = emptyMap(),
            totalMarks = 420.0,
            finalGpa = 3.2,
            finalGrade = "B",
            failedSubjectCount = 0
        )

        val ranked = assignMeritPositions(
            listOf(unevaluated, failedHighTotal, passedLowerTotal, passedTieRoll5, passedTieRoll4HigherGpaIgnored)
        )

        assertEquals(listOf(4, 5, 3, 2, 1), ranked.map { it.student.rollNumber })
        assertEquals(listOf(1, 2, 3, 4, 0), ranked.map { it.meritPosition })
    }

    @Test
    fun testGetActiveTotalIgnoresDisabledComponents() {
        val fullWrittenSubject = SubjectEntity(
            id = "101",
            title = "Bangla 1st",
            maxMarks = 100,
            passMarks = 33,
            hasMcq = false,
            maxMcq = 0,
            hasWritten = true,
            maxWritten = 100,
            hasPractical = false,
            maxPractical = 0
        )

        val markWithStaleComponents = MarkEntity(
            rollNumber = 1,
            subjectId = "101",
            year = 2026,
            term = "ARDHOBARSHIK",
            mcq = 25,
            written = 65,
            practical = 15
        )

        // Only written (65) should be counted; mcq (25) and practical (15) are ignored
        assertEquals(65, CalculationUtils.getActiveTotal(markWithStaleComponents, fullWrittenSubject))
        // Null mark returns 0
        assertEquals(0, CalculationUtils.getActiveTotal(null, fullWrittenSubject))

        val mcqWrittenSubject = SubjectEntity(
            id = "102",
            title = "Science",
            maxMarks = 100,
            passMarks = 33,
            hasMcq = true,
            maxMcq = 30,
            hasWritten = true,
            maxWritten = 70,
            hasPractical = false,
            maxPractical = 0
        )
        // mcq (25) + written (65) = 90; practical (15) ignored
        assertEquals(90, CalculationUtils.getActiveTotal(markWithStaleComponents, mcqWrittenSubject))

        // Verify that Somonnito 50/50 equation numerator equals 2x exact total even with stale component data
        val barshikWithStale = MarkEntity(
            rollNumber = 1,
            subjectId = "101",
            year = 2026,
            term = "BARSHIK",
            mcq = 30,
            written = 75,
            practical = 10
        )
        val ardhoTotal = CalculationUtils.getActiveTotal(markWithStaleComponents, fullWrittenSubject)
        val barshikTotal = CalculationUtils.getActiveTotal(barshikWithStale, fullWrittenSubject)
        val exactTotal = CalculationUtils.getSomonnitoExactTotal(
            markWithStaleComponents,
            barshikWithStale,
            ardhoPercent = 50,
            subject = fullWrittenSubject
        )!!

        assertEquals(65, ardhoTotal)
        assertEquals(75, barshikTotal)
        assertEquals(70.0, exactTotal, 0.001)
        assertEquals(ardhoTotal + barshikTotal, (exactTotal * 2).toInt())
    }

    @Test
    fun testFiftyMarkSubjectGrading() {
        // Out of 50, passMarks = 17:
        // 40/50 is 80% -> A+
        assertEquals("A+", calculateGrade(40.0, 50, passMarks = 17).letter)
        assertEquals(5.0, calculateGrade(40.0, 50, passMarks = 17).point, 0.01)

        // 17/50 is 34% -> D
        assertEquals("D", calculateGrade(17.0, 50, passMarks = 17).letter)
        assertEquals(1.0, calculateGrade(17.0, 50, passMarks = 17).point, 0.01)

        // 16.5/50 < 17 -> F
        assertEquals("F", calculateGrade(16.5, 50, passMarks = 17).letter)
        assertEquals(0.0, calculateGrade(16.5, 50, passMarks = 17).point, 0.01)
    }

    @Test
    fun testCombinedBanglaGrading() {
        val combinedMax = 100 + 50
        val combinedPass = 33 + 17

        // 65 + 40 = 105 / 150 -> 70% -> A (4.0)
        val passGrade = calculateGrade(65.0 + 40.0, combinedMax, passMarks = combinedPass)
        assertEquals("A", passGrade.letter)
        assertEquals(4.0, passGrade.point, 0.01)

        // 32 + 17 = 49 / 150 < 50 passMarks -> F (0.0)
        val failGrade = calculateGrade(32.0 + 17.0, combinedMax, passMarks = combinedPass)
        assertEquals("F", failGrade.letter)
        assertEquals(0.0, failGrade.point, 0.01)

        // 33 + 17 = 50 / 150 == 50 passMarks (33.33%) -> D (1.0)
        val boundaryPass = calculateGrade(33.0 + 17.0, combinedMax, passMarks = combinedPass)
        assertEquals("D", boundaryPass.letter)
        assertEquals(1.0, boundaryPass.point, 0.01)
    }

    @Test
    fun testTruncatedGpaCalculations() {
        // (a) 34.5 points over 7 subjects = 4.92 (not 4.93)
        assertEquals(4.92, calculateTruncatedGpa(34.5, 7), 0.0001)

        // (b) 34 points over 7 subjects = 4.85 (not 4.86)
        assertEquals(4.85, calculateTruncatedGpa(34.0, 7), 0.0001)

        // (c) 23 points over 20 subjects = 1.15 exactly
        assertEquals(1.15, calculateTruncatedGpa(23.0, 20), 0.0001)
    }

    @Test
    fun testPassedLowerTotalRanksAboveFailedHigherTotal() {
        val passedLower = TabulationRow(
            student = StudentEntity(rollNumber = 8, name = "Passed Lower", year = 2026),
            results = emptyMap(),
            totalMarks = 350.0,
            finalGpa = 3.0,
            finalGrade = "B",
            failedSubjectCount = 0
        )
        val failedHigher = TabulationRow(
            student = StudentEntity(rollNumber = 2, name = "Failed Higher", year = 2026),
            results = emptyMap(),
            totalMarks = 500.0,
            finalGpa = 0.0,
            finalGrade = "F",
            failedSubjectCount = 1
        )

        val ranked = assignMeritPositions(listOf(failedHigher, passedLower))
        assertEquals(listOf(8, 2), ranked.map { it.student.rollNumber })
        assertEquals(listOf(1, 2), ranked.map { it.meritPosition })
    }

    @Test
    fun testFewerFailsRanksAboveMoreFailsDespiteLowerTotal() {
        val oneFailLower = TabulationRow(
            student = StudentEntity(rollNumber = 6, name = "One Fail", year = 2026),
            results = emptyMap(),
            totalMarks = 380.0,
            finalGpa = 0.0,
            finalGrade = "F",
            failedSubjectCount = 1
        )
        val twoFailsHigher = TabulationRow(
            student = StudentEntity(rollNumber = 1, name = "Two Fails", year = 2026),
            results = emptyMap(),
            totalMarks = 450.0,
            finalGpa = 0.0,
            finalGrade = "F",
            failedSubjectCount = 2
        )

        val ranked = assignMeritPositions(listOf(twoFailsHigher, oneFailLower))
        assertEquals(listOf(6, 1), ranked.map { it.student.rollNumber })
        assertEquals(listOf(1, 2), ranked.map { it.meritPosition })
    }

    @Test
    fun testSameFailsHigherTotalFirst() {
        val oneFailLower = TabulationRow(
            student = StudentEntity(rollNumber = 3, name = "One Fail Lower", year = 2026),
            results = emptyMap(),
            totalMarks = 390.0,
            finalGpa = 0.0,
            finalGrade = "F",
            failedSubjectCount = 1
        )
        val oneFailHigher = TabulationRow(
            student = StudentEntity(rollNumber = 9, name = "One Fail Higher", year = 2026),
            results = emptyMap(),
            totalMarks = 430.0,
            finalGpa = 0.0,
            finalGrade = "F",
            failedSubjectCount = 1
        )

        val ranked = assignMeritPositions(listOf(oneFailLower, oneFailHigher))
        assertEquals(listOf(9, 3), ranked.map { it.student.rollNumber })
        assertEquals(listOf(1, 2), ranked.map { it.meritPosition })
    }

    @Test
    fun testSameFailsAndSameTotalRoll5AboveRoll7() {
        val roll7 = TabulationRow(
            student = StudentEntity(rollNumber = 7, name = "Roll 7", year = 2026),
            results = emptyMap(),
            totalMarks = 450.0,
            finalGpa = 4.0,
            finalGrade = "A",
            failedSubjectCount = 0
        )
        val roll5 = TabulationRow(
            student = StudentEntity(rollNumber = 5, name = "Roll 5", year = 2026),
            results = emptyMap(),
            totalMarks = 450.0,
            finalGpa = 3.5,
            finalGrade = "A-",
            failedSubjectCount = 0
        )

        val ranked = assignMeritPositions(listOf(roll7, roll5))
        assertEquals(listOf(5, 7), ranked.map { it.student.rollNumber })
        assertEquals(listOf(1, 2), ranked.map { it.meritPosition })
    }

    @Test
    fun testNoMarksStudentGetsPositionZeroAndIsLast() {
        val noMarks = TabulationRow(
            student = StudentEntity(rollNumber = 1, name = "No Marks", year = 2026),
            results = emptyMap(),
            totalMarks = 0.0,
            finalGpa = 0.0,
            finalGrade = "-",
            failedSubjectCount = 0
        )
        val failedStudent = TabulationRow(
            student = StudentEntity(rollNumber = 2, name = "Failed", year = 2026),
            results = emptyMap(),
            totalMarks = 120.0,
            finalGpa = 0.0,
            finalGrade = "F",
            failedSubjectCount = 3
        )

        val ranked = assignMeritPositions(listOf(noMarks, failedStudent))
        assertEquals(listOf(2, 1), ranked.map { it.student.rollNumber })
        assertEquals(listOf(1, 0), ranked.map { it.meritPosition })
    }
}
