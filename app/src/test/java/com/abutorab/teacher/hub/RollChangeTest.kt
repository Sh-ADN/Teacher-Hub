package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.TombstoneUtils
import com.abutorab.teacher.hub.domain.RollChangeResult
import com.abutorab.teacher.hub.domain.planRollChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RollChangeTest {

    @Test
    fun marksKeepTheirValuesAndGetNewerUpdatedAt() {
        val students = listOf(
            StudentEntity(rollNumber = 5, name = "Karim", year = 2026, updatedAt = 1_000L),
            StudentEntity(rollNumber = 6, name = "Other", year = 2026, updatedAt = 1_000L)
        )
        val marks = listOf(
            MarkEntity(rollNumber = 5, subjectId = "101", mcq = 22, written = 54, practical = null, year = 2026, term = "ARDHOBARSHIK", updatedAt = 2_000L),
            MarkEntity(rollNumber = 5, subjectId = "154", mcq = 20, written = 15, practical = 10, year = 2026, term = "BARSHIK", updatedAt = 3_000L),
            MarkEntity(rollNumber = 5, subjectId = "101", mcq = 18, written = 40, practical = null, year = 2025, term = "BARSHIK", updatedAt = 1_500L),
            MarkEntity(rollNumber = 6, subjectId = "101", mcq = 25, written = 60, practical = null, year = 2026, term = "ARDHOBARSHIK", updatedAt = 2_500L)
        )

        val now = 99_000L
        val result = planRollChange(
            oldRoll = 5,
            newRoll = 12,
            year = 2026,
            students = students,
            marks = marks,
            now = now
        )

        assertTrue(result is RollChangeResult.Plan)
        val plan = result as RollChangeResult.Plan

        assertEquals(12, plan.newStudent.rollNumber)
        assertEquals("Karim", plan.newStudent.name)
        assertEquals(2026, plan.newStudent.year)
        assertEquals(now, plan.newStudent.updatedAt)

        assertEquals(2, plan.newMarks.size)
        val m1 = plan.newMarks.first { it.subjectId == "101" }
        assertEquals(12, m1.rollNumber)
        assertEquals(22, m1.mcq)
        assertEquals(54, m1.written)
        assertEquals(null, m1.practical)
        assertEquals("ARDHOBARSHIK", m1.term)
        assertEquals(now, m1.updatedAt)

        val m2 = plan.newMarks.first { it.subjectId == "154" }
        assertEquals(12, m2.rollNumber)
        assertEquals(20, m2.mcq)
        assertEquals(15, m2.written)
        assertEquals(10, m2.practical)
        assertEquals("BARSHIK", m2.term)
        assertEquals(now, m2.updatedAt)
    }

    @Test
    fun oldStudentAndMarkKeysAreAllTombstoned() {
        val students = listOf(
            StudentEntity(rollNumber = 5, name = "Karim", year = 2026, updatedAt = 1_000L)
        )
        val marks = listOf(
            MarkEntity(rollNumber = 5, subjectId = "101", written = 65, year = 2026, term = "ARDHOBARSHIK", updatedAt = 2_000L),
            MarkEntity(rollNumber = 5, subjectId = "107", written = 72, year = 2026, term = "BARSHIK", updatedAt = 2_500L)
        )

        val now = 50_000L
        val plan = planRollChange(
            oldRoll = 5,
            newRoll = 9,
            year = 2026,
            students = students,
            marks = marks,
            now = now
        ) as RollChangeResult.Plan

        assertEquals("2026_5", plan.oldStudentKey)
        assertEquals(listOf("2026_ARDHOBARSHIK_5_101", "2026_BARSHIK_5_107"), plan.oldMarkKeys)

        val tombstoneByKey = plan.tombstones.associateBy { it.key }
        assertEquals(3, tombstoneByKey.size)
        assertEquals(TombstoneUtils.TYPE_STUDENT, tombstoneByKey["2026_5"]?.type)
        assertEquals(now, tombstoneByKey["2026_5"]?.deletedAt)
        assertEquals(TombstoneUtils.TYPE_MARK, tombstoneByKey["2026_ARDHOBARSHIK_5_101"]?.type)
        assertEquals(now, tombstoneByKey["2026_ARDHOBARSHIK_5_101"]?.deletedAt)
        assertEquals(TombstoneUtils.TYPE_MARK, tombstoneByKey["2026_BARSHIK_5_107"]?.type)
        assertEquals(now, tombstoneByKey["2026_BARSHIK_5_107"]?.deletedAt)
    }

    @Test
    fun duplicateNewRollInSameYearReturnsError() {
        val students = listOf(
            StudentEntity(rollNumber = 5, name = "Karim", year = 2026, updatedAt = 1_000L),
            StudentEntity(rollNumber = 8, name = "Rahim", year = 2026, updatedAt = 1_000L)
        )

        val result = planRollChange(
            oldRoll = 5,
            newRoll = 8,
            year = 2026,
            students = students,
            marks = emptyList(),
            now = 10_000L
        )

        assertTrue(result is RollChangeResult.Error)
        assertEquals("Roll 8 already exists in 2026", (result as RollChangeResult.Error).message)
    }

    @Test
    fun sameRollInDifferentYearDoesNotBlockRollChange() {
        val students = listOf(
            StudentEntity(rollNumber = 5, name = "Karim", year = 2026, updatedAt = 1_000L),
            StudentEntity(rollNumber = 8, name = "Past Student", year = 2025, updatedAt = 1_000L)
        )

        val result = planRollChange(
            oldRoll = 5,
            newRoll = 8,
            year = 2026,
            students = students,
            marks = emptyList(),
            now = 10_000L
        )

        assertTrue(result is RollChangeResult.Plan)
    }

    @Test
    fun nonPositiveNewRollReturnsError() {
        val students = listOf(
            StudentEntity(rollNumber = 5, name = "Karim", year = 2026, updatedAt = 1_000L)
        )

        assertTrue(planRollChange(5, 0, 2026, students, emptyList(), 10_000L) is RollChangeResult.Error)
        assertTrue(planRollChange(5, -2, 2026, students, emptyList(), 10_000L) is RollChangeResult.Error)
    }

    @Test
    fun changeOfRollToSameRollIsNoOp() {
        val students = listOf(
            StudentEntity(rollNumber = 5, name = "Karim", year = 2026, updatedAt = 1_000L)
        )

        val result = planRollChange(
            oldRoll = 5,
            newRoll = 5,
            year = 2026,
            students = students,
            marks = emptyList(),
            now = 10_000L
        )

        assertEquals(RollChangeResult.NoOp, result)
    }
}
