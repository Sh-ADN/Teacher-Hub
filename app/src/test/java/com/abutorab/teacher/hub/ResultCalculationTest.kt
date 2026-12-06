package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.domain.calculateGrade
import org.junit.Assert.assertEquals
import org.junit.Test

class ResultCalculationTest {

    @Test
    fun testCalculateGradeEdges() {
        // 80+ is A+ (5.0)
        assertEquals("A+", calculateGrade(80, 100).letter)
        assertEquals(5.0, calculateGrade(80, 100).point, 0.01)

        // 79 is A (4.0)
        assertEquals("A", calculateGrade(79, 100).letter)
        assertEquals(4.0, calculateGrade(79, 100).point, 0.01)

        // 33 is D (1.0)
        assertEquals("D", calculateGrade(33, 100).letter)
        assertEquals(1.0, calculateGrade(33, 100).point, 0.01)

        // 32 is F (0.0)
        assertEquals("F", calculateGrade(32, 100).letter)
        assertEquals(0.0, calculateGrade(32, 100).point, 0.01)

        // 0 is F (0.0)
        assertEquals("F", calculateGrade(0, 100).letter)
        assertEquals(0.0, calculateGrade(0, 100).point, 0.01)

        // outOf = 0 returns F (0.0), no division by zero / Infinity
        assertEquals("F", calculateGrade(50, 0).letter)
        assertEquals(0.0, calculateGrade(50, 0).point, 0.01)

        // passMarks constraint: total 40 out of 100, but passMarks = 50 -> returns F
        assertEquals("F", calculateGrade(40, 100, 50).letter)
        assertEquals(0.0, calculateGrade(40, 100, 50).point, 0.01)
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
}
