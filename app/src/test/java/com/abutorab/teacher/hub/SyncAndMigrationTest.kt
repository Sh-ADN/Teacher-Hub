package com.abutorab.teacher.hub

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.abutorab.teacher.hub.data.AppRepository
import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TeacherDatabase
import com.abutorab.teacher.hub.data.TombstoneUtils
import com.abutorab.teacher.hub.sync.SyncMergeEngine
import com.abutorab.teacher.hub.sync.isClockSuspicious
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncAndMigrationTest {

    @Test
    fun migration5To6PreservesRowsAndAddsUpdatedAtAndDeletedRecords() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_5_to_6_test.db"
        context.deleteDatabase(dbName)

        // Create a version-5 database manually using exact v5 schema
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `subjects` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `maxMarks` INTEGER NOT NULL, `passMarks` INTEGER NOT NULL, `hasMcq` INTEGER NOT NULL, `maxMcq` INTEGER NOT NULL, `hasWritten` INTEGER NOT NULL, `maxWritten` INTEGER NOT NULL, `hasPractical` INTEGER NOT NULL, `maxPractical` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `students` (`rollNumber` INTEGER NOT NULL, `name` TEXT NOT NULL, `year` INTEGER NOT NULL, PRIMARY KEY(`rollNumber`, `year`))"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `marks` (`rollNumber` INTEGER NOT NULL, `subjectId` TEXT NOT NULL, `mcq` INTEGER, `written` INTEGER, `practical` INTEGER, `year` INTEGER NOT NULL, `term` TEXT NOT NULL, PRIMARY KEY(`rollNumber`, `subjectId`, `year`, `term`), FOREIGN KEY(`rollNumber`, `year`) REFERENCES `students`(`rollNumber`, `year`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val v5Db = helper.writableDatabase
            v5Db.execSQL(
                "INSERT INTO subjects VALUES ('101', 'Bangla 1st Paper', 100, 33, 0, 0, 1, 100, 0, 0)"
            )
            v5Db.execSQL(
                "INSERT INTO students VALUES (1, 'Rahim', 2026)"
            )
            v5Db.execSQL(
                "INSERT INTO marks VALUES (1, '101', NULL, 75, NULL, 2026, 'ARDHOBARSHIK')"
            )
        }

        // Open with Room at version 6 using MIGRATION_5_6 (validates schema strictly)
        val roomDb = Room.databaseBuilder(context, TeacherDatabase::class.java, dbName)
            .addMigrations(TeacherDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()

        try {
            val dao = roomDb.teacherDao()
            val repo = AppRepository(dao, roomDb)

            val subjects = dao.getAllSubjectsOnce()
            val students = dao.getAllStudentsGlobal().first()
            val marks = dao.getAllMarksGlobal().first()

            assertEquals(1, subjects.size)
            assertEquals("Bangla 1st Paper", subjects[0].title)
            assertEquals(0L, subjects[0].updatedAt)

            assertEquals(1, students.size)
            assertEquals("Rahim", students[0].name)
            assertEquals(0L, students[0].updatedAt)

            assertEquals(1, marks.size)
            assertEquals(75, marks[0].written)
            assertEquals(0L, marks[0].updatedAt)

            // Verify tombstones work locally on delete
            val deleteTime = 123456789L
            repo.deleteStudent(students[0], deleteTime)
            val tombstones = repo.getAllDeletedRecordsOnce()
            assertTrue(tombstones.any { it.key == "2026_1" && it.type == TombstoneUtils.TYPE_STUDENT && it.deletedAt == deleteTime })
            assertTrue(tombstones.any { it.key == "2026_ARDHOBARSHIK_1_101" && it.type == TombstoneUtils.TYPE_MARK && it.deletedAt == deleteTime })

            // Verify deleting a predefined subject writes tombstone and ensurePredefinedSubjectsExist skips it
            val ict = SubjectEntity(
                id = "154",
                title = "ICT",
                maxMarks = 50,
                passMarks = 17,
                hasMcq = false,
                maxMcq = 0,
                hasWritten = true,
                maxWritten = 50,
                hasPractical = false,
                maxPractical = 0,
                updatedAt = 500L
            )
            repo.insertSubject(ict)
            repo.deleteSubject(ict, 999L)
            repo.ensurePredefinedSubjectsExist()
            val remainingIds = dao.getAllSubjectsOnce().map { it.id }.toSet()
            assertFalse("154" in remainingIds)
        } finally {
            roomDb.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun mergeNewerUpdatedAtWinsAndTiesKeepLocal() {
        val localStudents = listOf(
            StudentEntity(rollNumber = 1, name = "Local Newer", year = 2026, updatedAt = 300L),
            StudentEntity(rollNumber = 2, name = "Local Older", year = 2026, updatedAt = 100L),
            StudentEntity(rollNumber = 3, name = "Local Tie", year = 2026, updatedAt = 0L)
        )
        val cloudStudents = mapOf(
            "2026_1" to StudentEntity(rollNumber = 1, name = "Cloud Older", year = 2026, updatedAt = 200L),
            "2026_2" to StudentEntity(rollNumber = 2, name = "Cloud Newer", year = 2026, updatedAt = 250L),
            "2026_3" to StudentEntity(rollNumber = 3, name = "Cloud Tie", year = 2026, updatedAt = 0L)
        )

        val result = SyncMergeEngine.merge(
            cloudStudentsById = cloudStudents,
            cloudSubjectsById = emptyMap(),
            cloudMarksById = emptyMap(),
            cloudTombstonesByKey = emptyMap(),
            localStudents = localStudents,
            localSubjects = emptyList(),
            localMarks = emptyList(),
            localTombstones = emptyList()
        )

        val byRoll = result.mergedStudents.associateBy { it.rollNumber }
        assertEquals("Local Newer", byRoll[1]?.name)
        assertEquals("Cloud Newer", byRoll[2]?.name)
        assertEquals("Local Tie", byRoll[3]?.name)
    }

    @Test
    fun mergeTombstonesDeleteOlderRecordsAndAreIgnoredByNewerRecords() {
        val localStudents = listOf(
            StudentEntity(rollNumber = 1, name = "Deleted Student", year = 2026, updatedAt = 200L),
            StudentEntity(rollNumber = 2, name = "Recreated Student", year = 2026, updatedAt = 500L)
        )
        val cloudStudents = mapOf(
            "2026_1" to StudentEntity(rollNumber = 1, name = "Deleted Student Cloud", year = 2026, updatedAt = 150L),
            "2026_3" to StudentEntity(rollNumber = 3, name = "Old Version Student", year = 2026, updatedAt = 0L)
        )
        val cloudMarks = mapOf(
            "2026_ARDHOBARSHIK_1_101" to MarkEntity(
                rollNumber = 1,
                subjectId = "101",
                written = 70,
                year = 2026,
                term = "ARDHOBARSHIK",
                updatedAt = 200L
            )
        )
        val localTombstones = listOf(
            DeletedRecordEntity(key = "2026_2", type = TombstoneUtils.TYPE_STUDENT, deletedAt = 400L),
            DeletedRecordEntity(key = "2026_3", type = TombstoneUtils.TYPE_STUDENT, deletedAt = 100L)
        )
        val cloudTombstones = mapOf(
            "2026_1" to DeletedRecordEntity(key = "2026_1", type = TombstoneUtils.TYPE_STUDENT, deletedAt = 300L),
            "2026_2" to DeletedRecordEntity(key = "2026_2", type = TombstoneUtils.TYPE_STUDENT, deletedAt = 400L)
        )

        val result = SyncMergeEngine.merge(
            cloudStudentsById = cloudStudents,
            cloudSubjectsById = emptyMap(),
            cloudMarksById = cloudMarks,
            cloudTombstonesByKey = cloudTombstones,
            localStudents = localStudents,
            localSubjects = emptyList(),
            localMarks = emptyList(),
            localTombstones = localTombstones
        )

        // Student 1 and 3 deleted by tombstones; Student 2 survives because updatedAt (500) >= deletedAt (400)
        assertEquals(listOf(2), result.mergedStudents.map { it.rollNumber })
        // Marks for deleted Student 1 are removed locally and queued for cloud deletion
        assertTrue(result.mergedMarks.isEmpty())
        assertEquals(setOf("2026_1", "2026_3"), result.cloudStudentIdsToDelete.toSet())
        assertEquals(listOf("2026_ARDHOBARSHIK_1_101"), result.cloudMarkIdsToDelete)
        // Ignored/superseded tombstone for recreated Student 2 is pruned
        assertTrue(result.mergedTombstones.none { it.key == "2026_2" })
        assertEquals(listOf("2026_2"), result.cloudTombstoneKeysToDelete)
    }

    @Test
    fun orphanCloudMarkIsExcludedLocallyAndNotDeletedFromCloud() {
        val orphanMark = MarkEntity(
            rollNumber = 99,
            subjectId = "101",
            written = 65,
            year = 2026,
            term = "ARDHOBARSHIK",
            updatedAt = 250L
        )

        val result = SyncMergeEngine.merge(
            cloudStudentsById = emptyMap(),
            cloudSubjectsById = mapOf(
                "101" to SubjectEntity(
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
                    updatedAt = 100L
                )
            ),
            cloudMarksById = mapOf("2026_ARDHOBARSHIK_99_101" to orphanMark),
            cloudTombstonesByKey = emptyMap(),
            localStudents = emptyList(),
            localSubjects = emptyList(),
            localMarks = emptyList(),
            localTombstones = emptyList()
        )

        // Not shown locally (no student record), and NOT deleted from cloud (no tombstone)
        assertTrue(result.mergedMarks.isEmpty())
        assertTrue(result.cloudMarkIdsToDelete.isEmpty())
    }

    @Test
    fun tombstonedMarkIsDeletedLocallyAndFromCloud() {
        val student = StudentEntity(rollNumber = 1, name = "Rahim", year = 2026, updatedAt = 200L)
        val subject = SubjectEntity(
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
            updatedAt = 200L
        )
        val cloudMark = MarkEntity(
            rollNumber = 1,
            subjectId = "101",
            written = 70,
            year = 2026,
            term = "ARDHOBARSHIK",
            updatedAt = 100L
        )
        val markKey = "2026_ARDHOBARSHIK_1_101"
        val tombstone = DeletedRecordEntity(
            key = markKey,
            type = TombstoneUtils.TYPE_MARK,
            deletedAt = 300L
        )

        val result = SyncMergeEngine.merge(
            cloudStudentsById = mapOf("2026_1" to student),
            cloudSubjectsById = mapOf("101" to subject),
            cloudMarksById = mapOf(markKey to cloudMark),
            cloudTombstonesByKey = mapOf(markKey to tombstone),
            localStudents = listOf(student),
            localSubjects = listOf(subject),
            localMarks = emptyList(),
            localTombstones = emptyList()
        )

        assertTrue(result.mergedMarks.isEmpty())
        assertEquals(listOf(markKey), result.cloudMarkIdsToDelete)
        assertTrue(result.cloudStudentIdsToDelete.isEmpty())
        assertTrue(result.cloudSubjectIdsToDelete.isEmpty())
    }

    @Test
    fun isClockSuspiciousReturnsTrueWhenTwoDaysBehind() {
        val newestSeen = 1_700_000_000_000L
        val twoDaysBehind = newestSeen - (2L * 24L * 60L * 60L * 1000L)

        assertTrue(isClockSuspicious(now = twoDaysBehind, newestTimeSeen = newestSeen))
    }

    @Test
    fun isClockSuspiciousReturnsFalseForOneHourBehindAndFutureClock() {
        val newestSeen = 1_700_000_000_000L
        val oneHourBehind = newestSeen - (60L * 60L * 1000L)
        val twoDaysAhead = newestSeen + (2L * 24L * 60L * 60L * 1000L)

        assertFalse(isClockSuspicious(now = oneHourBehind, newestTimeSeen = newestSeen))
        assertFalse(isClockSuspicious(now = newestSeen, newestTimeSeen = newestSeen))
        assertFalse(isClockSuspicious(now = twoDaysAhead, newestTimeSeen = newestSeen))
        assertFalse(isClockSuspicious(now = 1_000L, newestTimeSeen = 0L))
    }

    @Test
    fun incrementalMergeAppliesNewerCloudChange() {
        val localStudent = StudentEntity(rollNumber = 1, name = "Old Local", year = 2026, updatedAt = 1_000_000L)
        val cloudStudent = StudentEntity(rollNumber = 1, name = "Newer Cloud", year = 2026, updatedAt = 2_000_000L)

        val result = SyncMergeEngine.mergeIncremental(
            pulledCloudStudentsById = mapOf("2026_1" to cloudStudent),
            pulledCloudSubjectsById = emptyMap(),
            pulledCloudMarksById = emptyMap(),
            pulledCloudTombstonesByKey = emptyMap(),
            localStudents = listOf(localStudent),
            localSubjects = emptyList(),
            localMarks = emptyList(),
            localTombstones = emptyList(),
            lastPushTime = 1_500_000L
        )

        assertEquals(listOf(cloudStudent), result.mergedStudents)
        assertTrue(result.studentsToPush.isEmpty())
    }

    @Test
    fun incrementalMergeSelectsDirtyLocalChangeMissingFromCloudForPush() {
        val lastPushTime = 1_000_000L
        val dirtyLocal = StudentEntity(rollNumber = 1, name = "Edited Locally", year = 2026, updatedAt = 900_000L)
        val oldUntouchedLocal = StudentEntity(rollNumber = 2, name = "Old Local", year = 2026, updatedAt = 500_000L)

        val result = SyncMergeEngine.mergeIncremental(
            pulledCloudStudentsById = emptyMap(),
            pulledCloudSubjectsById = emptyMap(),
            pulledCloudMarksById = emptyMap(),
            pulledCloudTombstonesByKey = emptyMap(),
            localStudents = listOf(dirtyLocal, oldUntouchedLocal),
            localSubjects = emptyList(),
            localMarks = emptyList(),
            localTombstones = emptyList(),
            lastPushTime = lastPushTime
        )

        assertEquals(listOf(dirtyLocal), result.studentsToPush)
        assertEquals(2, result.mergedStudents.size)
    }

    @Test
    fun incrementalMergeDoesNotPushIdenticalDocument() {
        val lastPushTime = 1_000_000L
        val student = StudentEntity(rollNumber = 1, name = "Same", year = 2026, updatedAt = 950_000L)

        val result = SyncMergeEngine.mergeIncremental(
            pulledCloudStudentsById = mapOf("2026_1" to student.copy()),
            pulledCloudSubjectsById = emptyMap(),
            pulledCloudMarksById = emptyMap(),
            pulledCloudTombstonesByKey = emptyMap(),
            localStudents = listOf(student),
            localSubjects = emptyList(),
            localMarks = emptyList(),
            localTombstones = emptyList(),
            lastPushTime = lastPushTime
        )

        assertTrue(result.studentsToPush.isEmpty())
    }

    @Test
    fun incrementalMergeAppliesPulledTombstoneToRemoveLocalRecord() {
        val localStudent = StudentEntity(rollNumber = 1, name = "Rahim", year = 2026, updatedAt = 200_000L)
        val localMark = MarkEntity(rollNumber = 1, subjectId = "101", written = 80, year = 2026, term = "ARDHOBARSHIK", updatedAt = 200_000L)
        val pulledTombstone = DeletedRecordEntity(key = "2026_1", type = TombstoneUtils.TYPE_STUDENT, deletedAt = 500_000L)

        val result = SyncMergeEngine.mergeIncremental(
            pulledCloudStudentsById = emptyMap(),
            pulledCloudSubjectsById = emptyMap(),
            pulledCloudMarksById = emptyMap(),
            pulledCloudTombstonesByKey = mapOf("2026_1" to pulledTombstone),
            localStudents = listOf(localStudent),
            localSubjects = emptyList(),
            localMarks = listOf(localMark),
            localTombstones = emptyList(),
            lastPushTime = 400_000L
        )

        assertTrue(result.mergedStudents.isEmpty())
        assertTrue(result.mergedMarks.isEmpty())
        assertEquals(listOf(pulledTombstone), result.mergedTombstones)
    }

    @Test
    fun incrementalMergeDoesNotLetOlderCloudCopyOverwriteNewerLocal() {
        val lastPushTime = 1_000_000L
        val newerLocal = StudentEntity(rollNumber = 1, name = "Newer Local", year = 2026, updatedAt = 950_000L)
        val olderCloud = StudentEntity(rollNumber = 1, name = "Older Cloud", year = 2026, updatedAt = 800_000L)

        val result = SyncMergeEngine.mergeIncremental(
            pulledCloudStudentsById = mapOf("2026_1" to olderCloud),
            pulledCloudSubjectsById = emptyMap(),
            pulledCloudMarksById = emptyMap(),
            pulledCloudTombstonesByKey = emptyMap(),
            localStudents = listOf(newerLocal),
            localSubjects = emptyList(),
            localMarks = emptyList(),
            localTombstones = emptyList(),
            lastPushTime = lastPushTime
        )

        assertEquals(listOf(newerLocal), result.mergedStudents)
        assertEquals(listOf(newerLocal), result.studentsToPush)
    }

    @Test
    fun incrementalMergeDeletesNothingWhenAbsentFromPulledSet() {
        val localStudent = StudentEntity(rollNumber = 1, name = "Rahim", year = 2026, updatedAt = 100L)
        val localSubject = SubjectEntity(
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
            updatedAt = 100L
        )
        val localMark = MarkEntity(rollNumber = 1, subjectId = "101", written = 75, year = 2026, term = "ARDHOBARSHIK", updatedAt = 100L)

        val result = SyncMergeEngine.mergeIncremental(
            pulledCloudStudentsById = emptyMap(),
            pulledCloudSubjectsById = emptyMap(),
            pulledCloudMarksById = emptyMap(),
            pulledCloudTombstonesByKey = emptyMap(),
            localStudents = listOf(localStudent),
            localSubjects = listOf(localSubject),
            localMarks = listOf(localMark),
            localTombstones = emptyList(),
            lastPushTime = 1_000_000L
        )

        assertEquals(listOf(localStudent), result.mergedStudents)
        assertEquals(listOf(localSubject), result.mergedSubjects)
        assertEquals(listOf(localMark), result.mergedMarks)
        assertTrue(result.cloudStudentIdsToDelete.isEmpty())
        assertTrue(result.cloudSubjectIdsToDelete.isEmpty())
        assertTrue(result.cloudMarkIdsToDelete.isEmpty())
        assertTrue(result.cloudTombstoneKeysToDelete.isEmpty())
    }
}
