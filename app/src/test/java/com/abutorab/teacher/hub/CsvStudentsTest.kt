package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.domain.ParsedStudentRow
import com.abutorab.teacher.hub.domain.buildAvailableYears
import com.abutorab.teacher.hub.domain.formatCsvImportMessage
import com.abutorab.teacher.hub.domain.parseStudentCsv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvStudentsTest {

    @Test
    fun removesUtf8BomAndSkipsHeader() {
        val csv = "\uFEFFRoll,Name\r\n1,Rahim Uddin\r\n2,Karim Mia\r\n"

        val result = parseStudentCsv(csv)

        assertEquals(
            listOf(
                ParsedStudentRow(1, "Rahim Uddin"),
                ParsedStudentRow(2, "Karim Mia")
            ),
            result.rows
        )
        assertTrue(result.skipped.isEmpty())
        assertEquals(0, result.duplicateCount)
    }

    @Test
    fun semicolonFileAutoDetectedWithCrlf() {
        val csv = "Roll;Student Name\r\n10;Ayesha Begum\r\n11;Nusrat Jahan"

        val result = parseStudentCsv(csv)

        assertEquals(
            listOf(
                ParsedStudentRow(10, "Ayesha Begum"),
                ParsedStudentRow(11, "Nusrat Jahan")
            ),
            result.rows
        )
        assertTrue(result.skipped.isEmpty())
    }

    @Test
    fun quotedNameWithCommaAndDoubledQuotes() {
        val csv = "Roll,Name\n1,\"Rahman, Md. Karim\"\n2,\"Md. \"\"Rana\"\" Ali\""

        val result = parseStudentCsv(csv)

        assertEquals(
            listOf(
                ParsedStudentRow(1, "Rahman, Md. Karim"),
                ParsedStudentRow(2, "Md. \"Rana\" Ali")
            ),
            result.rows
        )
        assertTrue(result.skipped.isEmpty())
    }

    @Test
    fun bengaliDigitRollAcceptedAndTrimmed() {
        val csv = "রোল\tনাম\n ০৫ \tসাদিয়া আক্তার\n১২\tতানভীর হাসান"

        val result = parseStudentCsv(csv)

        assertEquals(
            listOf(
                ParsedStudentRow(5, "সাদিয়া আক্তার"),
                ParsedStudentRow(12, "তানভীর হাসান")
            ),
            result.rows
        )
        assertTrue(result.skipped.isEmpty())
    }

    @Test
    fun nonNumericRollAndInvalidRowsReportedWithLineNumbers() {
        val csv = listOf(
            "Roll,Name",        // line 1: header skipped
            "1,Amina",          // line 2: valid
            "abc,Bad Roll",     // line 3: non-numeric roll
            "0,Zero Roll",      // line 4: roll <= 0
            "4,   "             // line 5: empty name
        ).joinToString("\n")

        val result = parseStudentCsv(csv)

        assertEquals(listOf(ParsedStudentRow(1, "Amina")), result.rows)
        assertEquals(3, result.skipped.size)
        assertEquals(3, result.skipped[0].lineNumber)
        assertEquals("roll is not a number", result.skipped[0].reason)
        assertEquals(4, result.skipped[1].lineNumber)
        assertEquals(5, result.skipped[2].lineNumber)
    }

    @Test
    fun duplicateRollKeepsLastOneAndCountsDuplicates() {
        val csv = """
            Roll,Name
            1,Old Name
            2,Second Student
            1,Updated Last Name
        """.trimIndent()

        val result = parseStudentCsv(csv)

        assertEquals(1, result.duplicateCount)
        assertEquals(
            listOf(
                ParsedStudentRow(1, "Updated Last Name"),
                ParsedStudentRow(2, "Second Student")
            ),
            result.rows
        )
    }

    @Test
    fun emptyFileReturnsNothing() {
        val emptyResult = parseStudentCsv("")
        assertTrue(emptyResult.rows.isEmpty())
        assertTrue(emptyResult.skipped.isEmpty())
        assertEquals(0, emptyResult.duplicateCount)

        val bomOnlyResult = parseStudentCsv("\uFEFF  \r\n \n")
        assertTrue(bomOnlyResult.rows.isEmpty())
        assertTrue(bomOnlyResult.skipped.isEmpty())
        assertEquals(0, bomOnlyResult.duplicateCount)
    }

    @Test
    fun formatImportSummaryCapsAtTenSkippedLines() {
        val lines = mutableListOf("Roll,Name", "1,Valid Student")
        for (i in 1..12) {
            lines.add("bad$i,Student $i")
        }
        val parsed = parseStudentCsv(lines.joinToString("\n"))
        val summary = formatCsvImportMessage(parsed)

        assertTrue(summary.startsWith("Imported 1 student. Skipped 12: line 3 (roll is not a number)"))
        assertTrue(summary.endsWith("and 2 more."))
    }

    @Test
    fun buildAvailableYearsCovers2020ToCurrentPlusThreeAndExistingStudentYears() {
        val years = buildAvailableYears(
            currentYear = 2027,
            studentYears = listOf(2018, 2025, 2033)
        )

        assertEquals(
            listOf(2018, 2020, 2021, 2022, 2023, 2024, 2025, 2026, 2027, 2028, 2029, 2030, 2033),
            years
        )
    }
}
