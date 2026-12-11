package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.assignMeritPositions
import com.abutorab.teacher.hub.domain.buildTabulation
import com.abutorab.teacher.hub.domain.calculateGrade
import com.abutorab.teacher.hub.domain.calculateTruncatedGpa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultEngineTest {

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
        hasMcq = false,
        maxMcq = 0,
        hasWritten = true,
        maxWritten = maxMarks,
        hasPractical = false,
        maxPractical = 0
    )

    private fun student(roll: Int, name: String = "Student $roll", year: Int = 2026) =
        StudentEntity(rollNumber = roll, name = name, year = year)

    private fun mark(
        roll: Int,
        subjectId: String,
        written: Int?,
        term: String = "ARDHOBARSHIK",
        year: Int = 2026
    ) = MarkEntity(
        rollNumber = roll,
        subjectId = subjectId,
        year = year,
        term = term,
        mcq = null,
        written = written,
        practical = null
    )

    @Test
    fun bangla1st32And2nd40PassesAsOneCombinedSubjectWithGradeC() {
        val bangla1 = subject("101", "Bangla 1st Paper", maxMarks = 100, passMarks = 33)
        val bangla2 = subject("102", "Bangla 2nd Paper", maxMarks = 50, passMarks = 17)
        val subjects = listOf(bangla1, bangla2)
        val students = listOf(student(1))
        val marks = listOf(
            mark(1, "101", 32),
            mark(1, "102", 40)
        )

        val rows = buildTabulation(
            subjects = subjects,
            students = students,
            marks = marks,
            term = "ARDHOBARSHIK"
        )

        assertEquals(1, rows.size)
        val row = rows.single()
        // Combined = 72 / 150 (48.0%) >= 50 combined passMarks -> C (2.0), 0 fails
        assertEquals(72.0, row.totalMarks, 0.001)
        assertEquals(0, row.failedSubjectCount)
        assertEquals(2.0, row.finalGpa, 0.001)
        assertEquals("C", row.finalGrade)
        assertEquals("C", calculateGrade(72.0, 150, 50).letter)
    }

    @Test
    fun enteredZeroFailsStudentWithZeroGpaAndGradeF() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val students = listOf(student(1))
        val marks = listOf(
            mark(1, "109", 0),
            mark(1, "127", 85)
        )

        val row = buildTabulation(
            subjects = listOf(math, science),
            students = students,
            marks = marks,
            term = "ARDHOBARSHIK"
        ).single()

        assertTrue(row.results["109"]!!.isEntered)
        assertEquals(85.0, row.totalMarks, 0.001)
        assertEquals(1, row.failedSubjectCount)
        assertEquals(0.0, row.finalGpa, 0.001)
        assertEquals("F", row.finalGrade)
    }

    @Test
    fun blankExpectedSubjectMarksStudentIncompleteWithNoGpaGradeOrRank() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val religion = subject("111", "Religion") // blank for everyone -> not expected
        val students = listOf(student(1, "Missing Science"), student(2, "Complete"))
        val marks = listOf(
            mark(1, "109", 80),
            mark(1, "127", null), // blank entry
            mark(2, "109", 70),
            mark(2, "127", 75)
        )

        val rowsByRoll = buildTabulation(
            subjects = listOf(math, science, religion),
            students = students,
            marks = marks,
            term = "ARDHOBARSHIK"
        ).associateBy { it.student.rollNumber }

        val incompleteRow = rowsByRoll[1]!!
        assertTrue(incompleteRow.results["109"]!!.isEntered)
        assertFalse(incompleteRow.results["127"]!!.isEntered)
        assertFalse(incompleteRow.results["111"]!!.isEntered)
        assertTrue(incompleteRow.isIncomplete)
        assertEquals(1, incompleteRow.enteredSubjectCount)
        assertEquals(2, incompleteRow.expectedSubjectCount)
        assertEquals("Incomplete (1 of 2)", incompleteRow.incompleteLabel)
        assertEquals(80.0, incompleteRow.totalMarks, 0.001)
        assertEquals(0.0, incompleteRow.finalGpa, 0.001)
        assertEquals("-", incompleteRow.finalGrade)
        assertEquals(0, incompleteRow.meritPosition)

        val completeRow = rowsByRoll[2]!!
        assertFalse(completeRow.isIncomplete)
        assertEquals(2, completeRow.enteredSubjectCount)
        assertEquals(2, completeRow.expectedSubjectCount)
        assertEquals(1, completeRow.meritPosition)
    }

    @Test
    fun ids102_108_154Are50MarksWithPass17() {
        val bangla2 = subject("102", "Bangla 2nd Paper", maxMarks = 50, passMarks = 17)
        val english2 = subject("108", "English 2nd Paper", maxMarks = 50, passMarks = 17)
        val ict = subject("154", "Information and Communication Technology", maxMarks = 50, passMarks = 17)
        val subjects = listOf(bangla2, english2, ict)

        val passStudent = student(1, "Pass at 17")
        val fail102Student = student(2, "Fail 102 at 16")
        val fail108Student = student(3, "Fail 108 at 16")
        val fail154Student = student(4, "Fail 154 at 16")

        val marks = listOf(
            mark(1, "102", 17),
            mark(1, "108", 17),
            mark(1, "154", 17),
            mark(2, "102", 16),
            mark(2, "108", 40),
            mark(2, "154", 40),
            mark(3, "102", 40),
            mark(3, "108", 16),
            mark(3, "154", 40),
            mark(4, "102", 40),
            mark(4, "108", 40),
            mark(4, "154", 16)
        )

        val rowsByRoll = buildTabulation(
            subjects = subjects,
            students = listOf(passStudent, fail102Student, fail108Student, fail154Student),
            marks = marks,
            term = "ARDHOBARSHIK"
        ).associateBy { it.student.rollNumber }

        // Roll 1 passes all three 50-mark subjects at 17 (D, 1.0)
        assertEquals(0, rowsByRoll[1]!!.failedSubjectCount)
        assertEquals(1.0, rowsByRoll[1]!!.finalGpa, 0.001)
        assertEquals("D", rowsByRoll[1]!!.finalGrade)

        // Rolls 2, 3, 4 each fail at 16
        assertEquals(1, rowsByRoll[2]!!.failedSubjectCount)
        assertEquals("F", rowsByRoll[2]!!.finalGrade)
        assertEquals(1, rowsByRoll[3]!!.failedSubjectCount)
        assertEquals("F", rowsByRoll[3]!!.finalGrade)
        assertEquals(1, rowsByRoll[4]!!.failedSubjectCount)
        assertEquals("F", rowsByRoll[4]!!.finalGrade)
    }

    @Test
    fun oneFailedSubjectGivesZeroGpaAndOneFDisplay() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val bgs = subject("150", "Bangladesh and Global Studies")
        val subjects = listOf(math, science, bgs)
        val marks = listOf(
            mark(1, "109", 90),
            mark(1, "127", 88),
            mark(1, "150", 32)
        )

        val row = buildTabulation(
            subjects = subjects,
            students = listOf(student(1)),
            marks = marks,
            term = "ARDHOBARSHIK"
        ).single()

        assertEquals(1, row.failedSubjectCount)
        assertEquals(0.0, row.finalGpa, 0.001)
        assertEquals("F", row.finalGrade)
        val displayBadge = if (row.failedSubjectCount > 0) "${row.failedSubjectCount}F" else row.finalGrade
        assertEquals("1F", displayBadge)
    }

    @Test
    fun somonnitoOf79And80Gives79Point5AndGradeA() {
        val math = subject("109", "Mathematics")
        val ardhoMarks = listOf(mark(1, "109", 79, term = "ARDHOBARSHIK"))
        val barshikMarks = listOf(mark(1, "109", 80, term = "BARSHIK"))

        val row = buildTabulation(
            subjects = listOf(math),
            students = listOf(student(1)),
            marks = emptyList(),
            ardhoMarks = ardhoMarks,
            barshikMarks = barshikMarks,
            term = "SOMONNITO",
            ardhoPercent = 50
        ).single()

        val mathResult = row.results["109"]!!
        assertEquals(79.5, mathResult.total, 0.001)
        assertEquals("A", mathResult.grade.letter)
        assertEquals(79.5, row.totalMarks, 0.001)
        assertEquals(4.0, row.finalGpa, 0.001)
        assertEquals("A", row.finalGrade)
    }

    @Test
    fun truncatedGpa34Point5Over7SubjectsGives4Point92AndBuildTabulationTruncates7Subjects() {
        assertEquals(4.92, calculateTruncatedGpa(34.5, 7), 0.0001)

        // End-to-end 7 effective subjects in buildTabulation:
        // 6 subjects at 5.0 (80 marks) + 1 subject at 3.5 (65 marks) = 33.5 points over 7 subjects -> 4.78 (truncated, not 4.79)
        val subjects = listOf(
            subject("101", "Bangla 1st Paper", maxMarks = 100, passMarks = 33),
            subject("102", "Bangla 2nd Paper", maxMarks = 50, passMarks = 17),
            subject("107", "English 1st Paper", maxMarks = 100, passMarks = 33),
            subject("108", "English 2nd Paper", maxMarks = 50, passMarks = 17),
            subject("109", "Mathematics"),
            subject("111", "Religion"),
            subject("150", "Bangladesh and Global Studies"),
            subject("127", "Science"),
            subject("154", "Information and Communication Technology", maxMarks = 50, passMarks = 17)
        )
        val marks = listOf(
            mark(1, "101", 80),
            mark(1, "102", 40), // Bangla combined: 120/150 (80%) -> 5.0
            mark(1, "107", 80),
            mark(1, "108", 40), // English combined: 120/150 (80%) -> 5.0
            mark(1, "109", 80), // 5.0
            mark(1, "111", 80), // 5.0
            mark(1, "150", 80), // 5.0
            mark(1, "127", 65), // 3.5
            mark(1, "154", 40)  // 5.0
        )

        val row = buildTabulation(
            subjects = subjects,
            students = listOf(student(1)),
            marks = marks,
            term = "ARDHOBARSHIK"
        ).single()

        assertEquals(4.78, row.finalGpa, 0.0001)
        assertEquals("A", row.finalGrade)
    }

    @Test
    fun equalTotalsRankLowerRollFirst() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val subjects = listOf(math, science)

        val students = listOf(student(9, "Roll 9"), student(4, "Roll 4"))
        val marks = listOf(
            mark(9, "109", 75),
            mark(9, "127", 75), // total 150
            mark(4, "109", 80),
            mark(4, "127", 70)  // total 150
        )

        val rows = buildTabulation(
            subjects = subjects,
            students = students,
            marks = marks,
            term = "ARDHOBARSHIK"
        )

        // Returned sorted by roll number for the grid, with merit positions assigned by tie-break
        assertEquals(listOf(4, 9), rows.map { it.student.rollNumber })
        assertEquals(listOf(1, 2), rows.map { it.meritPosition })
    }

    @Test
    fun fewerFailedSubjectsRanksAboveMoreFailedSubjectsEvenWithLowerTotal() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val bgs = subject("150", "Bangladesh and Global Studies")
        val subjects = listOf(math, science, bgs)

        val students = listOf(
            student(1, "Two Fails High Total"),
            student(2, "One Fail Lower Total"),
            student(3, "Zero Fails Lowest Total")
        )
        val marks = listOf(
            // Roll 1: 100 + 30(F) + 30(F) = 160, 2 fails
            mark(1, "109", 100),
            mark(1, "127", 30),
            mark(1, "150", 30),
            // Roll 2: 60 + 60 + 20(F) = 140, 1 fail
            mark(2, "109", 60),
            mark(2, "127", 60),
            mark(2, "150", 20),
            // Roll 3: 40 + 40 + 40 = 120, 0 fails
            mark(3, "109", 40),
            mark(3, "127", 40),
            mark(3, "150", 40)
        )

        val rowsByRoll = buildTabulation(
            subjects = subjects,
            students = students,
            marks = marks,
            term = "ARDHOBARSHIK"
        ).associateBy { it.student.rollNumber }

        assertEquals(1, rowsByRoll[3]!!.meritPosition)
        assertEquals(2, rowsByRoll[2]!!.meritPosition)
        assertEquals(3, rowsByRoll[1]!!.meritPosition)
    }

    @Test
    fun studentWithNoMarksGetsPositionZeroAndIsLast() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val subjects = listOf(math, science)

        val students = listOf(
            student(1, "No Marks"),
            student(2, "Failed Student"),
            student(3, "Passed Student")
        )
        val marks = listOf(
            mark(2, "109", 20),
            mark(2, "127", 20),
            mark(3, "109", 50),
            mark(3, "127", 50)
        )

        val tabulation = buildTabulation(
            subjects = subjects,
            students = students,
            marks = marks,
            term = "ARDHOBARSHIK"
        )
        val byRoll = tabulation.associateBy { it.student.rollNumber }

        assertEquals("-", byRoll[1]!!.finalGrade)
        assertEquals(0, byRoll[1]!!.meritPosition)
        assertEquals(2, byRoll[2]!!.meritPosition)
        assertEquals(1, byRoll[3]!!.meritPosition)

        val meritOrder = assignMeritPositions(tabulation)
        assertEquals(listOf(3, 2, 1), meritOrder.map { it.student.rollNumber })
        assertEquals(listOf(1, 2, 0), meritOrder.map { it.meritPosition })
    }

    @Test
    fun combinedPairIsExpectedIfEitherPaperHasMarkAndCompletesWhenMissingMarkEntered() {
        val bangla1 = subject("101", "Bangla 1st Paper", maxMarks = 100, passMarks = 33)
        val bangla2 = subject("102", "Bangla 2nd Paper", maxMarks = 50, passMarks = 17)
        val subjects = listOf(bangla1, bangla2)
        val students = listOf(student(1))

        // Only Bangla 1st has a mark -> combined pair makes both 101 and 102 expected -> Incomplete (1 of 2)
        val initial = buildTabulation(
            subjects = subjects,
            students = students,
            marks = listOf(mark(1, "101", 65)),
            term = "ARDHOBARSHIK"
        ).single()

        assertTrue(initial.isIncomplete)
        assertEquals("Incomplete (1 of 2)", initial.incompleteLabel)
        assertEquals(65.0, initial.totalMarks, 0.001)
        assertEquals(0.0, initial.finalGpa, 0.001)
        assertEquals("-", initial.finalGrade)
        assertEquals(0, initial.meritPosition)

        // Entering the missing Bangla 2nd paper immediately makes the student complete and ranked
        val completed = buildTabulation(
            subjects = subjects,
            students = students,
            marks = listOf(mark(1, "101", 65), mark(1, "102", 40)),
            term = "ARDHOBARSHIK"
        ).single()

        assertFalse(completed.isIncomplete)
        assertEquals(105.0, completed.totalMarks, 0.001)
        assertEquals(4.0, completed.finalGpa, 0.001)
        assertEquals("A", completed.finalGrade)
        assertEquals(1, completed.meritPosition)
    }

    @Test
    fun somonnitoExpectedAndIncompleteRulesCheckEitherTerm() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val ict = subject("154", "Information and Communication Technology", maxMarks = 50, passMarks = 17)
        val subjects = listOf(math, science, ict)

        val students = listOf(student(1, "Only Ardho in Science"), student(2, "Missing Science in Both"))
        val ardhoMarks = listOf(
            mark(1, "109", 80, term = "ARDHOBARSHIK"),
            mark(1, "127", 70, term = "ARDHOBARSHIK"),
            mark(2, "109", 90, term = "ARDHOBARSHIK")
        )
        val barshikMarks = listOf(
            mark(1, "109", 80, term = "BARSHIK"),
            mark(2, "109", 90, term = "BARSHIK")
        )

        val byRoll = buildTabulation(
            subjects = subjects,
            students = students,
            marks = emptyList(),
            ardhoMarks = ardhoMarks,
            barshikMarks = barshikMarks,
            term = "SOMONNITO",
            ardhoPercent = 50
        ).associateBy { it.student.rollNumber }

        // ICT has no mark in either term -> expectedCount = 2 (math, science)
        // Roll 1 has science in Ardho only -> counts as entered in Somonnito -> complete (2 of 2)
        assertFalse(byRoll[1]!!.isIncomplete)
        assertEquals(2, byRoll[1]!!.expectedSubjectCount)
        assertEquals(1, byRoll[1]!!.meritPosition)

        // Roll 2 has math in both terms, science in neither -> Incomplete (1 of 2)
        assertTrue(byRoll[2]!!.isIncomplete)
        assertEquals("Incomplete (1 of 2)", byRoll[2]!!.incompleteLabel)
        assertEquals(90.0, byRoll[2]!!.totalMarks, 0.001)
        assertEquals(0.0, byRoll[2]!!.finalGpa, 0.001)
        assertEquals("-", byRoll[2]!!.finalGrade)
        assertEquals(0, byRoll[2]!!.meritPosition)
    }

    @Test
    fun enteredZeroCountsAsEnteredAndIncompleteStudentsAreExcludedFromMeritPositions() {
        val math = subject("109", "Mathematics")
        val science = subject("127", "Science")
        val bgs = subject("150", "Bangladesh and Global Studies")
        val subjects = listOf(math, science, bgs)

        val students = listOf(
            student(1, "Complete Passed"),
            student(2, "Incomplete High Partial"),
            student(3, "Complete Failed With Zero"),
            student(4, "No Marks At All")
        )
        val marks = listOf(
            // Roll 1: complete passed, total 180
            mark(1, "109", 60),
            mark(1, "127", 60),
            mark(1, "150", 60),
            // Roll 2: incomplete (2 of 3), high partial total 195
            mark(2, "109", 98),
            mark(2, "127", 97),
            // Roll 3: complete with an entered 0 -> failed, total 170
            mark(3, "109", 0),
            mark(3, "127", 85),
            mark(3, "150", 85)
            // Roll 4: no marks
        )

        val byRoll = buildTabulation(
            subjects = subjects,
            students = students,
            marks = marks,
            term = "ARDHOBARSHIK"
        ).associateBy { it.student.rollNumber }

        // Roll 1: rank 1
        assertFalse(byRoll[1]!!.isIncomplete)
        assertEquals(1, byRoll[1]!!.meritPosition)

        // Roll 2: incomplete -> position 0, no GPA/grade, total kept
        assertTrue(byRoll[2]!!.isIncomplete)
        assertEquals("Incomplete (2 of 3)", byRoll[2]!!.incompleteLabel)
        assertEquals(195.0, byRoll[2]!!.totalMarks, 0.001)
        assertEquals(0.0, byRoll[2]!!.finalGpa, 0.001)
        assertEquals("-", byRoll[2]!!.finalGrade)
        assertEquals(0, byRoll[2]!!.meritPosition)

        // Roll 3: entered 0 counts as entered -> complete failed, rank 2
        assertFalse(byRoll[3]!!.isIncomplete)
        assertEquals(3, byRoll[3]!!.enteredSubjectCount)
        assertEquals(1, byRoll[3]!!.failedSubjectCount)
        assertEquals("F", byRoll[3]!!.finalGrade)
        assertEquals(2, byRoll[3]!!.meritPosition)

        // Roll 4: no marks -> stays "-", not incomplete, position 0
        assertFalse(byRoll[4]!!.isIncomplete)
        assertEquals("-", byRoll[4]!!.finalGrade)
        assertEquals(0, byRoll[4]!!.meritPosition)
    }
}
