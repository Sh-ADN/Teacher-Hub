package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.data.DB_VERSION
import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TombstoneUtils
import com.abutorab.teacher.hub.sync.BackupFormat
import com.abutorab.teacher.hub.sync.SyncMergeEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupFormatTest {

    @Test
    fun currentDbVersionMatchesDatabaseVersion() {
        assertEquals(DB_VERSION, BackupFormat.CURRENT_DB_VERSION)
    }

    @Test
    fun exportThenParseProducesIdenticalLists() {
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
                maxPractical = 0,
                updatedAt = 123_456L
            )
        )
        val students = listOf(
            StudentEntity(rollNumber = 1, name = "Rahim", year = 2026, updatedAt = 234_567L),
            StudentEntity(rollNumber = 2, name = "Karim", year = 2026, updatedAt = 345_678L)
        )
        val marks = listOf(
            MarkEntity(rollNumber = 1, subjectId = "101", mcq = 24, written = 55, practical = null, year = 2026, term = "ARDHOBARSHIK", updatedAt = 456_789L),
            MarkEntity(rollNumber = 2, subjectId = "101", mcq = null, written = 0, practical = null, year = 2026, term = "BARSHIK", updatedAt = 567_890L)
        )
        val tombstones = listOf(
            DeletedRecordEntity(key = "2026_99", type = TombstoneUtils.TYPE_STUDENT, deletedAt = 678_901L)
        )
        val exportedAt = 1_700_000_000_000L

        val json = BackupFormat.exportToJson(subjects, students, marks, tombstones, exportedAt)
        val parsedResult = BackupFormat.parseBackupJson(json)

        assertTrue(parsedResult.isSuccess)
        val parsed = parsedResult.getOrThrow()
        assertEquals(BackupFormat.FORMAT_NAME, parsed.format)
        assertEquals(BackupFormat.CURRENT_FORMAT_VERSION, parsed.formatVersion)
        assertEquals(BackupFormat.CURRENT_DB_VERSION, parsed.dbVersion)
        assertEquals(exportedAt, parsed.exportedAt)
        assertEquals(subjects, parsed.subjects)
        assertEquals(students, parsed.students)
        assertEquals(marks, parsed.marks)
        assertEquals(tombstones, parsed.tombstones)
    }

    @Test
    fun fileWithWrongFormatNameIsRejected() {
        val json = BackupFormat.exportToJson(emptyList(), emptyList(), emptyList(), emptyList(), 1_000L)
        val tampered = JSONObject(json).apply { put("format", "other-backup-format") }.toString()

        val result = BackupFormat.parseBackupJson(tampered)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("valid TeacherHub backup", ignoreCase = true) == true)
    }

    @Test
    fun formatVersion2IsRejected() {
        val json = BackupFormat.exportToJson(emptyList(), emptyList(), emptyList(), emptyList(), 1_000L)
        val newerVersion = JSONObject(json).apply { put("formatVersion", 2) }.toString()

        val result = BackupFormat.parseBackupJson(newerVersion)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("version", ignoreCase = true) == true)
    }

    @Test
    fun restoreOfOlderBackupDoesNotOverwriteNewerLocalDataAndDeletesNothingUnmentioned() {
        val backupStudent = StudentEntity(rollNumber = 1, name = "Old Backup Name", year = 2026, updatedAt = 100_000L)
        val backupSubject = SubjectEntity(
            id = "101",
            title = "Bangla 1st Paper",
            maxMarks = 100,
            passMarks = 33,
            hasMcq = false,
            maxMcq = 0,
            hasWritten = true,
            maxWritten = 100,
            hasPractical = false,
            maxPractical = 0,
            updatedAt = 100_000L
        )
        val backupMark = MarkEntity(rollNumber = 1, subjectId = "101", written = 50, year = 2026, term = "ARDHOBARSHIK", updatedAt = 100_000L)
        val backupJson = BackupFormat.exportToJson(
            subjects = listOf(backupSubject),
            students = listOf(backupStudent),
            marks = listOf(backupMark),
            tombstones = emptyList(),
            exportedAt = 150_000L
        )

        val backup = BackupFormat.parseBackupJson(backupJson).getOrThrow()

        val newerLocalStudent = StudentEntity(rollNumber = 1, name = "Newer Local Name", year = 2026, updatedAt = 500_000L)
        val extraLocalStudent = StudentEntity(rollNumber = 2, name = "Added Later", year = 2026, updatedAt = 600_000L)
        val newerLocalMark = MarkEntity(rollNumber = 1, subjectId = "101", written = 82, year = 2026, term = "ARDHOBARSHIK", updatedAt = 500_000L)

        val merged = SyncMergeEngine.merge(
            cloudStudentsById = backup.students.associateBy { TombstoneUtils.studentKey(it.year, it.rollNumber) },
            cloudSubjectsById = backup.subjects.associateBy { TombstoneUtils.subjectKey(it.id) },
            cloudMarksById = backup.marks.associateBy { TombstoneUtils.markKey(it.year, it.term, it.rollNumber, it.subjectId) },
            cloudTombstonesByKey = backup.tombstones.associateBy { it.key },
            localStudents = listOf(newerLocalStudent, extraLocalStudent),
            localSubjects = listOf(backupSubject),
            localMarks = listOf(newerLocalMark),
            localTombstones = emptyList()
        )

        assertEquals(listOf(newerLocalStudent, extraLocalStudent), merged.mergedStudents)
        assertEquals(listOf(newerLocalMark), merged.mergedMarks)
    }
}
