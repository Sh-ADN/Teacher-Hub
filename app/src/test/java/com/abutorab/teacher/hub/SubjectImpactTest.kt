package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.describeFullWrittenImpact
import com.abutorab.teacher.hub.domain.describeImpact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubjectImpactTest {

    private fun mark(
        roll: Int,
        year: Int,
        term: String = "ARDHOBARSHIK",
        subjectId: String = "101",
        mcq: Int? = null,
        written: Int? = null,
        practical: Int? = null
    ) = MarkEntity(
        rollNumber = roll,
        subjectId = subjectId,
        year = year,
        term = term,
        mcq = mcq,
        written = written,
        practical = practical
    )

    @Test
    fun countsDistinctStudentsAndYearsCorrectlyAcrossTermsAndSubjects() {
        val marks = listOf(
            // Roll 1 in 2025 has marks in both terms -> 1 distinct (roll, year)
            mark(roll = 1, year = 2025, term = "ARDHOBARSHIK", subjectId = "101", written = 60),
            mark(roll = 1, year = 2025, term = "BARSHIK", subjectId = "101", written = 70),
            // Roll 1 in 2026 -> different (roll, year)
            mark(roll = 1, year = 2026, term = "ARDHOBARSHIK", subjectId = "101", written = 65),
            // Roll 2 in 2026 -> third distinct (roll, year)
            mark(roll = 2, year = 2026, term = "BARSHIK", subjectId = "101", mcq = 20, written = 50),
            // Different subject -> ignored
            mark(roll = 3, year = 2024, term = "ARDHOBARSHIK", subjectId = "107", mcq = 25, written = 55)
        )

        val impact = describeImpact(
            marks = marks,
            subjectId = "101",
            hidesMcq = false,
            hidesPractical = false
        )

        assertEquals(3, impact.studentCount)
        assertEquals(2, impact.yearCount)
        assertEquals(0, impact.hiddenMcqCount)
        assertEquals(0, impact.hiddenPracticalCount)
    }

    @Test
    fun countsHiddenMcqOnlyWhenMcqIsSwitchedOff() {
        val marks = listOf(
            mark(roll = 1, year = 2026, term = "ARDHOBARSHIK", subjectId = "101", mcq = 22, written = 50),
            mark(roll = 1, year = 2026, term = "BARSHIK", subjectId = "101", mcq = 25, written = 55),
            mark(roll = 2, year = 2026, term = "ARDHOBARSHIK", subjectId = "101", mcq = null, written = 70),
            mark(roll = 3, year = 2026, term = "ARDHOBARSHIK", subjectId = "101", mcq = 18, written = 40, practical = 20)
        )

        val hiddenWhenOff = describeImpact(
            marks = marks,
            subjectId = "101",
            hidesMcq = true,
            hidesPractical = false
        )
        assertEquals(3, hiddenWhenOff.hiddenMcqCount)
        assertEquals(0, hiddenWhenOff.hiddenPracticalCount)

        val notHiddenWhenKeptOn = describeImpact(
            marks = marks,
            subjectId = "101",
            hidesMcq = false,
            hidesPractical = false
        )
        assertEquals(0, notHiddenWhenKeptOn.hiddenMcqCount)
        assertEquals(0, notHiddenWhenKeptOn.hiddenPracticalCount)
    }

    @Test
    fun returnsZeroHiddenWhenNothingIsHidden() {
        val marks = listOf(
            mark(roll = 1, year = 2026, subjectId = "154", mcq = null, written = 40, practical = null),
            mark(roll = 2, year = 2026, subjectId = "154", mcq = null, written = 35, practical = null)
        )

        val impact = describeImpact(
            marks = marks,
            subjectId = "154",
            hidesMcq = true,
            hidesPractical = true
        )

        assertEquals(2, impact.studentCount)
        assertEquals(1, impact.yearCount)
        assertEquals(0, impact.hiddenMcqCount)
        assertEquals(0, impact.hiddenPracticalCount)
    }

    @Test
    fun fullWrittenImpactCountsChangedSubjectsAndTotalHiddenMarks() {
        val subjects = listOf(
            SubjectEntity(
                id = "101",
                title = "Bangla 1st Paper",
                maxMarks = 100,
                passMarks = 33,
                hasMcq = true,
                maxMcq = 30,
                hasWritten = true,
                maxWritten = 70,
                hasPractical = false,
                maxPractical = 0
            ),
            SubjectEntity(
                id = "102",
                title = "Bangla 2nd Paper",
                maxMarks = 50,
                passMarks = 17,
                hasMcq = false,
                maxMcq = 0,
                hasWritten = true,
                maxWritten = 50,
                hasPractical = false,
                maxPractical = 0
            ),
            SubjectEntity(
                id = "154",
                title = "ICT",
                maxMarks = 50,
                passMarks = 17,
                hasMcq = true,
                maxMcq = 25,
                hasWritten = false,
                maxWritten = 0,
                hasPractical = true,
                maxPractical = 25
            )
        )
        val marks = listOf(
            mark(roll = 1, year = 2026, subjectId = "101", mcq = 25, written = 60),
            mark(roll = 1, year = 2026, subjectId = "154", mcq = 20, practical = 22)
        )

        val summary = describeFullWrittenImpact(subjects, marks)

        assertEquals(2, summary.changedSubjectCount)
        assertEquals(3, summary.totalHiddenMarks)
    }

    @Test
    fun isFiftyMarkSubjectMatchesIdsAndTitles() {
        assertTrue(CalculationUtils.isFiftyMarkSubject("102", "Custom"))
        assertTrue(CalculationUtils.isFiftyMarkSubject("108", "Custom"))
        assertTrue(CalculationUtils.isFiftyMarkSubject("154", "Custom"))
        assertTrue(CalculationUtils.isFiftyMarkSubject("999", "Information and Communication Technology"))
        assertTrue(CalculationUtils.isFiftyMarkSubject("999", "ICT"))
        assertTrue(CalculationUtils.isFiftyMarkSubject("999", "Bangla 2nd Paper"))
        assertTrue(CalculationUtils.isFiftyMarkSubject("999", "বাংলা ২য় পত্র"))
        assertTrue(CalculationUtils.isFiftyMarkSubject("999", "English 2nd Paper"))
        assertFalse(CalculationUtils.isFiftyMarkSubject("101", "Bangla 1st Paper"))
        assertFalse(CalculationUtils.isFiftyMarkSubject("107", "English 1st Paper"))
    }
}
