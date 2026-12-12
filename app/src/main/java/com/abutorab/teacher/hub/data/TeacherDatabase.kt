package com.abutorab.teacher.hub.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

const val DB_VERSION = 6

@Dao
interface TeacherDao {
    @Query("SELECT * FROM students ORDER BY rollNumber ASC")
    fun getAllStudents(): Flow<List<StudentEntity>>

    @Query("SELECT * FROM students ORDER BY rollNumber ASC")
    fun getAllStudentsGlobal(): Flow<List<StudentEntity>>

    @Query("SELECT * FROM students WHERE year = :year ORDER BY rollNumber ASC")
    fun getStudentsByYear(year: Int): Flow<List<StudentEntity>>

    @Upsert
    suspend fun insertStudent(student: StudentEntity)

    @Upsert
    suspend fun insertStudents(students: List<StudentEntity>)

    @Upsert
    suspend fun insertStudentsReplace(students: List<StudentEntity>)

    @Update
    suspend fun updateStudent(student: StudentEntity)

    @Delete
    suspend fun deleteStudent(student: StudentEntity)

    @Query("SELECT * FROM subjects ORDER BY title ASC")
    fun getAllSubjects(): Flow<List<SubjectEntity>>

    @Query("SELECT * FROM subjects ORDER BY title ASC")
    suspend fun getAllSubjectsOnce(): List<SubjectEntity>

    @Query("SELECT COUNT(*) FROM subjects")
    suspend fun getSubjectCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubject(subject: SubjectEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubjects(subjects: List<SubjectEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubjectsReplace(subjects: List<SubjectEntity>)

    @Update
    suspend fun updateSubject(subject: SubjectEntity)

    @Delete
    suspend fun deleteSubject(subject: SubjectEntity)

    @Query("UPDATE marks SET subjectId = :newSubjectId WHERE subjectId = :oldSubjectId")
    suspend fun transferSubjectMarks(oldSubjectId: String, newSubjectId: String)

    @Query("DELETE FROM marks WHERE subjectId = :subjectId")
    suspend fun deleteMarksForSubject(subjectId: String)

    @Query("DELETE FROM marks WHERE subjectId = :subjectId")
    suspend fun deleteAllMarksForSubject(subjectId: String)

    @Query("SELECT * FROM marks WHERE subjectId = :subjectId")
    suspend fun getAllMarksForSubject(subjectId: String): List<MarkEntity>

    @Query("SELECT * FROM marks WHERE year = :year AND rollNumber = :rollNumber")
    suspend fun getMarksForStudent(year: Int, rollNumber: Int): List<MarkEntity>

    @Query("DELETE FROM subjects")
    suspend fun clearSubjects()

    @Query("DELETE FROM subjects")
    suspend fun deleteAllSubjects()

    @Query("SELECT * FROM marks WHERE year = :year AND term = :term")
    fun getMarksForTerm(year: Int, term: String): Flow<List<MarkEntity>>

    @Query("SELECT * FROM marks WHERE year = :year AND term = :term")
    fun getAllMarks(year: Int, term: String): Flow<List<MarkEntity>>

    @Query("SELECT * FROM marks WHERE subjectId = :subjectId AND year = :year AND term = :term")
    fun getMarksForSubject(subjectId: String, year: Int, term: String): Flow<List<MarkEntity>>

    @Query("SELECT * FROM marks")
    fun getAllMarksGlobal(): Flow<List<MarkEntity>>

    @Query("SELECT COUNT(*) FROM students")
    suspend fun getStudentCount(): Int

    @Query("SELECT COUNT(*) FROM students")
    suspend fun getStudentCountGlobal(): Int

    @Query("DELETE FROM students")
    suspend fun clearStudents()

    @Query("DELETE FROM students")
    suspend fun deleteAllStudentsGlobal()

    @Query("DELETE FROM marks")
    suspend fun clearMarks()

    @Query("DELETE FROM marks")
    suspend fun deleteAllMarksGlobal()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMark(mark: MarkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMarks(marks: List<MarkEntity>)

    @Delete
    suspend fun deleteMark(mark: MarkEntity)

    @Delete
    suspend fun deleteMarks(marks: List<MarkEntity>)

    @Query("SELECT * FROM deleted_records")
    suspend fun getAllDeletedRecordsOnce(): List<DeletedRecordEntity>

    @Query("SELECT `key` FROM deleted_records WHERE type = :type")
    suspend fun getDeletedRecordKeysByType(type: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeletedRecord(record: DeletedRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDeletedRecords(records: List<DeletedRecordEntity>)

    @Query("DELETE FROM deleted_records")
    suspend fun deleteAllDeletedRecords()
}

typealias AppDao = TeacherDao

@Database(
    entities = [
        StudentEntity::class,
        SubjectEntity::class,
        MarkEntity::class,
        DeletedRecordEntity::class
    ],
    version = DB_VERSION,
    exportSchema = false
)
abstract class TeacherDatabase : RoomDatabase() {
    abstract fun teacherDao(): TeacherDao

    companion object {
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE students ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE subjects ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE marks ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `deleted_records` (`key` TEXT NOT NULL, `type` TEXT NOT NULL, `deletedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))"
                )
            }
        }

        @Volatile
        private var INSTANCE: TeacherDatabase? = null

        fun getDatabase(context: Context): TeacherDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    TeacherDatabase::class.java,
                    "teacherhub_database"
                )
                    .addMigrations(MIGRATION_5_6)
                    // NOTE: NEVER add .fallbackToDestructiveMigration() here.
                    // Any future schema change MUST increment version and add a Migration(version, nextVersion) object
                    // to prevent erasing user data on existing installed devices.
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
