package com.abutorab.teacher.hub.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

@Entity(tableName = "subjects")
data class SubjectEntity(
    @PrimaryKey var id: String = "",
    var title: String = "",
    var maxMarks: Int = 0,
    var passMarks: Int = 0,
    var hasMcq: Boolean = false,
    var maxMcq: Int = 0,
    var hasWritten: Boolean = true,
    var maxWritten: Int = 100,
    var hasPractical: Boolean = false,
    var maxPractical: Int = 0,
    @ColumnInfo(defaultValue = "0")
    var updatedAt: Long = 0L
)

@Entity(primaryKeys = ["rollNumber", "year"], tableName = "students")
data class StudentEntity(
    var rollNumber: Int = 0,
    var name: String = "",
    var year: Int = 0,
    @ColumnInfo(defaultValue = "0")
    var updatedAt: Long = 0L
)

@Entity(
    tableName = "marks",
    primaryKeys = ["rollNumber", "subjectId", "year", "term"],
    foreignKeys = [
        ForeignKey(
            entity = StudentEntity::class,
            parentColumns = ["rollNumber", "year"],
            childColumns = ["rollNumber", "year"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class MarkEntity(
    var rollNumber: Int = 0,
    var subjectId: String = "",
    var mcq: Int? = null,
    var written: Int? = null,
    var practical: Int? = null,
    var year: Int = 0,
    var term: String = "",
    @ColumnInfo(defaultValue = "0")
    var updatedAt: Long = 0L
)

@Entity(tableName = "deleted_records")
data class DeletedRecordEntity(
    @PrimaryKey
    var key: String = "",
    var type: String = "",
    var deletedAt: Long = 0L
)

object TombstoneUtils {
    const val TYPE_STUDENT = "student"
    const val TYPE_SUBJECT = "subject"
    const val TYPE_MARK = "mark"

    fun studentKey(year: Int, rollNumber: Int): String = "${year}_${rollNumber}"
    fun subjectKey(subjectId: String): String = subjectId
    fun markKey(year: Int, term: String, rollNumber: Int, subjectId: String): String =
        "${year}_${term}_${rollNumber}_${subjectId}"
}
