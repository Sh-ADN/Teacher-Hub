package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.buildTabulation
import com.abutorab.teacher.hub.pdf.MarksheetPdf
import com.abutorab.teacher.hub.pdf.buildMarksheetRows
import com.abutorab.teacher.hub.pdf.formatMarksheetMark
import com.abutorab.teacher.hub.pdf.formatMarksheetTotalMark
import com.abutorab.teacher.hub.pdf.isMarksheetComponentFailed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarksheetPdfLayoutTest {

    private fun subject(
        id: String,
        title: String,
        maxMarks: Int = 100,
        passMarks: Int = 33
    ) = SubjectEntity(
        id = id,
        title = title,
        maxMarks = maxMarks,
        passMarks = passMarks,
        hasMcq = true,
        maxMcq = 30,
        hasWritten = true,
        maxWritten = maxMarks - 30,
        hasPractical = false,
        maxPractical = 0
    )

    @Test
    fun sharedRowBuilderMatchesScreenOrderAndIncludesFixedPlaceholders() {
        val subjectsShuffled = listOf(
            subject("154", "Information and Communication Technology", maxMarks = 50, passMarks = 17),
            subject("999", "Extra Drawing", maxMarks = 50, passMarks = 17),
            subject("127", "Science"),
            subject("150", "Bangladesh and Global Studies"),
            subject("111", "Religion"),
            subject("109", "Mathematics"),
            subject("108", "English 2nd Paper", maxMarks = 50, passMarks = 17),
            subject("107", "English 1st Paper"),
            subject("102", "Bangla 2nd Paper", maxMarks = 50, passMarks = 17),
            subject("101", "Bangla 1st Paper")
        )
        val student = StudentEntity(rollNumber = 1, name = "Amina", year = 2026)
        val marks = listOf(
            MarkEntity(rollNumber = 1, subjectId = "101", year = 2026, term = "BARSHIK", mcq = 25, written = 55),
            MarkEntity(rollNumber = 1, subjectId = "109", year = 2026, term = "BARSHIK", mcq = 28, written = 62)
        )

        val row = buildTabulation(
            subjects = subjectsShuffled,
            students = listOf(student),
            marks = marks,
            term = "BARSHIK"
        ).single()

        val built = buildMarksheetRows(subjectsShuffled, row)

        assertEquals(
            listOf(
                "বাংলা ১ম পত্র",
                "বাংলা ২য় পত্র",
                "ইংরেজি ১ম পত্র",
                "ইংরেজি ২য় পত্র",
                "গণিত",
                "ধর্ম ও নৈতিক শিক্ষা",
                "বাংলাদেশ ও বিশ্বপরিচয়",
                "শরীর চর্চা ও চারুকারু",
                "বিজ্ঞান",
                "তথ্য ও যোগাযোগ প্রযুক্তি",
                "কম্পিউটার",
                "কর্ম ও জীবন মুখী শিক্ষা",
                "Extra Drawing"
            ),
            built.map { it.displayName }
        )

        // Placeholder rows must have null subject and null subjectResult
        val placeholders = built.filter { it.subject == null }
        assertEquals(3, placeholders.size)
        placeholders.forEach { assertNull(it.subjectResult) }

        // Real subjects carry their corresponding SubjectResult from TabulationRow
        assertEquals(80.0, built.first { it.subject?.id == "101" }.subjectResult!!.total, 0.001)
        assertEquals(90.0, built.first { it.subject?.id == "109" }.subjectResult!!.total, 0.001)
        assertFalse(built.first { it.subject?.id == "127" }.subjectResult!!.isEntered)
        assertEquals("80", formatMarksheetTotalMark(built.first { it.subject?.id == "101" }.subjectResult))
        assertEquals("-", formatMarksheetMark(null))
        assertEquals("05", formatMarksheetMark(5))
        assertTrue(isMarksheetComponentFailed(mark = 9, max = 30, componentCount = 2, subjectFailed = false))
        assertFalse(isMarksheetComponentFailed(mark = 10, max = 30, componentCount = 2, subjectFailed = false))
    }

    @Test
    fun oneStudentGivesOnePage() {
        val pages = MarksheetPdf.paginateStudents(1)
        assertEquals(listOf(0), pages)
        assertEquals(1, pages.size)
    }

    @Test
    fun nStudentsGiveNPages() {
        val fivePages = MarksheetPdf.paginateStudents(5)
        assertEquals(listOf(0, 1, 2, 3, 4), fivePages)

        val hundredPages = MarksheetPdf.paginateStudents(100)
        assertEquals((0 until 100).toList(), hundredPages)
        assertEquals(100, hundredPages.size)

        assertTrue(MarksheetPdf.paginateStudents(0).isEmpty())
    }
}
