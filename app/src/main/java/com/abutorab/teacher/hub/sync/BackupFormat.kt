package com.abutorab.teacher.hub.sync

import com.abutorab.teacher.hub.data.DB_VERSION
import com.abutorab.teacher.hub.data.DeletedRecordEntity
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import org.json.JSONArray
import org.json.JSONObject

data class TeacherBackup(
    val format: String,
    val formatVersion: Int,
    val dbVersion: Int,
    val exportedAt: Long,
    val subjects: List<SubjectEntity>,
    val students: List<StudentEntity>,
    val marks: List<MarkEntity>,
    val tombstones: List<DeletedRecordEntity>
)

object BackupFormat {
    const val FORMAT_NAME = "teacherhub-backup"
    const val CURRENT_FORMAT_VERSION = 1
    const val CURRENT_DB_VERSION = DB_VERSION

    fun exportToJson(
        subjects: List<SubjectEntity>,
        students: List<StudentEntity>,
        marks: List<MarkEntity>,
        tombstones: List<DeletedRecordEntity>,
        exportedAt: Long = System.currentTimeMillis()
    ): String {
        val root = JSONObject().apply {
            put("format", FORMAT_NAME)
            put("formatVersion", CURRENT_FORMAT_VERSION)
            put("dbVersion", CURRENT_DB_VERSION)
            put("exportedAt", exportedAt)
            put("subjects", JSONArray().apply {
                subjects.forEach { subject ->
                    put(
                        JSONObject().apply {
                            put("id", subject.id)
                            put("title", subject.title)
                            put("maxMarks", subject.maxMarks)
                            put("passMarks", subject.passMarks)
                            put("hasMcq", subject.hasMcq)
                            put("maxMcq", subject.maxMcq)
                            put("hasWritten", subject.hasWritten)
                            put("maxWritten", subject.maxWritten)
                            put("hasPractical", subject.hasPractical)
                            put("maxPractical", subject.maxPractical)
                            put("updatedAt", subject.updatedAt)
                        }
                    )
                }
            })
            put("students", JSONArray().apply {
                students.forEach { student ->
                    put(
                        JSONObject().apply {
                            put("rollNumber", student.rollNumber)
                            put("name", student.name)
                            put("year", student.year)
                            put("updatedAt", student.updatedAt)
                        }
                    )
                }
            })
            put("marks", JSONArray().apply {
                marks.forEach { mark ->
                    put(
                        JSONObject().apply {
                            put("rollNumber", mark.rollNumber)
                            put("subjectId", mark.subjectId)
                            put("mcq", mark.mcq ?: JSONObject.NULL)
                            put("written", mark.written ?: JSONObject.NULL)
                            put("practical", mark.practical ?: JSONObject.NULL)
                            put("year", mark.year)
                            put("term", mark.term)
                            put("updatedAt", mark.updatedAt)
                        }
                    )
                }
            })
            put("tombstones", JSONArray().apply {
                tombstones.forEach { tombstone ->
                    put(
                        JSONObject().apply {
                            put("key", tombstone.key)
                            put("type", tombstone.type)
                            put("deletedAt", tombstone.deletedAt)
                        }
                    )
                }
            })
        }
        return root.toString(2)
    }

    fun parseBackupJson(json: String): Result<TeacherBackup> {
        return try {
            val root = JSONObject(json)
            val format = root.optString("format", "")
            if (format != FORMAT_NAME) {
                return Result.failure(IllegalArgumentException("Not a valid TeacherHub backup file."))
            }
            if (!root.has("formatVersion")) {
                return Result.failure(IllegalArgumentException("Backup file is missing formatVersion."))
            }
            val formatVersion = root.getInt("formatVersion")
            if (formatVersion > CURRENT_FORMAT_VERSION || formatVersion < 1) {
                return Result.failure(
                    IllegalArgumentException("Unsupported backup version ($formatVersion). Please update the app.")
                )
            }

            val dbVersion = root.optInt("dbVersion", CURRENT_DB_VERSION)
            val exportedAt = root.optLong("exportedAt", 0L)

            val subjectsArray = root.getJSONArray("subjects")
            val subjects = buildList(subjectsArray.length()) {
                for (i in 0 until subjectsArray.length()) {
                    val obj = subjectsArray.getJSONObject(i)
                    add(
                        SubjectEntity(
                            id = obj.getString("id"),
                            title = obj.getString("title"),
                            maxMarks = obj.getInt("maxMarks"),
                            passMarks = obj.getInt("passMarks"),
                            hasMcq = obj.getBoolean("hasMcq"),
                            maxMcq = obj.getInt("maxMcq"),
                            hasWritten = obj.getBoolean("hasWritten"),
                            maxWritten = obj.getInt("maxWritten"),
                            hasPractical = obj.getBoolean("hasPractical"),
                            maxPractical = obj.getInt("maxPractical"),
                            updatedAt = obj.optLong("updatedAt", 0L)
                        )
                    )
                }
            }

            val studentsArray = root.getJSONArray("students")
            val students = buildList(studentsArray.length()) {
                for (i in 0 until studentsArray.length()) {
                    val obj = studentsArray.getJSONObject(i)
                    add(
                        StudentEntity(
                            rollNumber = obj.getInt("rollNumber"),
                            name = obj.getString("name"),
                            year = obj.getInt("year"),
                            updatedAt = obj.optLong("updatedAt", 0L)
                        )
                    )
                }
            }

            val marksArray = root.getJSONArray("marks")
            val marks = buildList(marksArray.length()) {
                for (i in 0 until marksArray.length()) {
                    val obj = marksArray.getJSONObject(i)
                    add(
                        MarkEntity(
                            rollNumber = obj.getInt("rollNumber"),
                            subjectId = obj.getString("subjectId"),
                            mcq = if (obj.has("mcq") && !obj.isNull("mcq")) obj.getInt("mcq") else null,
                            written = if (obj.has("written") && !obj.isNull("written")) obj.getInt("written") else null,
                            practical = if (obj.has("practical") && !obj.isNull("practical")) obj.getInt("practical") else null,
                            year = obj.getInt("year"),
                            term = obj.getString("term"),
                            updatedAt = obj.optLong("updatedAt", 0L)
                        )
                    )
                }
            }

            val tombstonesArray = root.optJSONArray("tombstones")
            val tombstones = buildList(tombstonesArray?.length() ?: 0) {
                if (tombstonesArray != null) {
                    for (i in 0 until tombstonesArray.length()) {
                        val obj = tombstonesArray.getJSONObject(i)
                        add(
                            DeletedRecordEntity(
                                key = obj.getString("key"),
                                type = obj.getString("type"),
                                deletedAt = obj.optLong("deletedAt", 0L)
                            )
                        )
                    }
                }
            }

            Result.success(
                TeacherBackup(
                    format = format,
                    formatVersion = formatVersion,
                    dbVersion = dbVersion,
                    exportedAt = exportedAt,
                    subjects = subjects,
                    students = students,
                    marks = marks,
                    tombstones = tombstones
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid or corrupted backup file: ${e.message ?: e::class.java.simpleName}"))
        }
    }
}
