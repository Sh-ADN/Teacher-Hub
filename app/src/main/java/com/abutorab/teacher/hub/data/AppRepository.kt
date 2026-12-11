package com.abutorab.teacher.hub.data

import androidx.room.withTransaction
import com.abutorab.teacher.hub.domain.RollChangeResult
import com.abutorab.teacher.hub.domain.planRollChange
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class AppRepository(
    private val dao: AppDao,
    private val database: TeacherDatabase? = null
) {
    val allSubjects: Flow<List<SubjectEntity>> = dao.getAllSubjects()
    val allStudentsGlobal: Flow<List<StudentEntity>> = dao.getAllStudentsGlobal()
    val allMarksGlobal: Flow<List<MarkEntity>> = dao.getAllMarksGlobal()

    fun getStudentsByYear(year: Int): Flow<List<StudentEntity>> {
        return dao.getStudentsByYear(year)
    }

    fun getMarksForSubject(subjectId: String, year: Int, term: String): Flow<List<MarkEntity>> {
        return dao.getMarksForSubject(subjectId, year, term)
    }

    fun getAllMarks(year: Int, term: String): Flow<List<MarkEntity>> {
        return dao.getAllMarks(year, term)
    }

    suspend fun createInitialDataIfEmpty() {
        if (dao.getSubjectCount() == 0) {
            // Replaced by ensurePredefinedSubjectsExist
        }
    }

    private fun isFiftyMarkSubject(id: String, title: String): Boolean {
        return id == "154" ||
            title.contains("ICT", true) ||
            title.contains("Information", true) ||
            id == "102" ||
            (title.contains("Bangla", true) && title.contains("2nd", true)) ||
            (title.contains("বাংলা", true) && title.contains("২য়", true)) ||
            id == "108" ||
            (title.contains("English", true) && title.contains("2nd", true))
    }

    suspend fun ensurePredefinedSubjectsExist() {
        val existingSubjects = dao.getAllSubjectsOnce()
        val existingIds = existingSubjects.map { it.id }.toSet()
        val deletedSubjectIds = dao.getDeletedRecordKeysByType(TombstoneUtils.TYPE_SUBJECT).toSet()
        val newSubjects = mutableListOf<SubjectEntity>()

        com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS.forEach { predefined ->
            if (predefined.id !in existingIds && predefined.id !in deletedSubjectIds) {
                val isFifty = isFiftyMarkSubject(predefined.id, predefined.title)
                val maxWritten = if (isFifty) 50 else 100
                val passMarks = if (isFifty) 17 else 33

                newSubjects.add(
                    SubjectEntity(
                        id = predefined.id,
                        title = predefined.title,
                        maxMarks = maxWritten,
                        passMarks = passMarks,
                        hasMcq = false,
                        maxMcq = 0,
                        hasWritten = true,
                        maxWritten = maxWritten,
                        hasPractical = false,
                        maxPractical = 0,
                        updatedAt = 0L
                    )
                )
            }
        }

        if (newSubjects.isNotEmpty()) {
            dao.insertSubjects(newSubjects)
        }
    }

    suspend fun setAllSubjectsFullWritten(): List<SubjectEntity> {
        val existingSubjects = dao.getAllSubjectsOnce()
        val now = System.currentTimeMillis()
        val updated = existingSubjects.map { subj ->
            val isFifty = isFiftyMarkSubject(subj.id, subj.title)
            val targetMax = if (isFifty) 50 else 100
            val targetPass = if (isFifty) 17 else 33
            subj.copy(
                maxMarks = targetMax,
                passMarks = targetPass,
                hasMcq = false,
                maxMcq = 0,
                hasWritten = true,
                maxWritten = targetMax,
                hasPractical = false,
                maxPractical = 0,
                updatedAt = now
            )
        }
        if (updated.isNotEmpty()) {
            dao.insertSubjectsReplace(updated)
        }
        return updated
    }

    suspend fun insertSubject(subject: SubjectEntity) {
        val toSave = if (subject.updatedAt == 0L) subject.copy(updatedAt = System.currentTimeMillis()) else subject
        dao.insertSubject(toSave)
    }

    suspend fun updateSubject(subject: SubjectEntity) {
        val toSave = if (subject.updatedAt == 0L) subject.copy(updatedAt = System.currentTimeMillis()) else subject
        dao.updateSubject(toSave)
    }

    suspend fun deleteSubject(subject: SubjectEntity, deletedAt: Long = System.currentTimeMillis()) {
        runInTransaction {
            val subjectMarks = dao.getAllMarksForSubject(subject.id)
            dao.deleteAllMarksForSubject(subject.id)
            dao.deleteSubject(subject)
            val tombstones = buildList {
                add(DeletedRecordEntity(key = TombstoneUtils.subjectKey(subject.id), type = TombstoneUtils.TYPE_SUBJECT, deletedAt = deletedAt))
                subjectMarks.forEach { m ->
                    add(
                        DeletedRecordEntity(
                            key = TombstoneUtils.markKey(m.year, m.term, m.rollNumber, m.subjectId),
                            type = TombstoneUtils.TYPE_MARK,
                            deletedAt = deletedAt
                        )
                    )
                }
            }
            dao.insertDeletedRecords(tombstones)
        }
    }

    suspend fun insertStudent(student: StudentEntity) {
        val toSave = if (student.updatedAt == 0L) student.copy(updatedAt = System.currentTimeMillis()) else student
        dao.insertStudent(toSave)
    }

    suspend fun updateStudent(student: StudentEntity) {
        val toSave = if (student.updatedAt == 0L) student.copy(updatedAt = System.currentTimeMillis()) else student
        dao.updateStudent(toSave)
    }

    suspend fun deleteStudent(student: StudentEntity, deletedAt: Long = System.currentTimeMillis()) {
        runInTransaction {
            val studentMarks = dao.getMarksForStudent(student.year, student.rollNumber)
            dao.deleteStudent(student)
            val tombstones = buildList {
                add(
                    DeletedRecordEntity(
                        key = TombstoneUtils.studentKey(student.year, student.rollNumber),
                        type = TombstoneUtils.TYPE_STUDENT,
                        deletedAt = deletedAt
                    )
                )
                studentMarks.forEach { m ->
                    add(
                        DeletedRecordEntity(
                            key = TombstoneUtils.markKey(m.year, m.term, m.rollNumber, m.subjectId),
                            type = TombstoneUtils.TYPE_MARK,
                            deletedAt = deletedAt
                        )
                    )
                }
            }
            dao.insertDeletedRecords(tombstones)
        }
    }

    suspend fun insertMark(mark: MarkEntity) {
        val toSave = if (mark.updatedAt == 0L) mark.copy(updatedAt = System.currentTimeMillis()) else mark
        dao.insertMark(toSave)
    }

    suspend fun insertMarks(marks: List<MarkEntity>) {
        val now = System.currentTimeMillis()
        val toSave = marks.map { if (it.updatedAt == 0L) it.copy(updatedAt = now) else it }
        dao.insertMarks(toSave)
    }

    suspend fun updateMark(mark: MarkEntity) {
        val toSave = if (mark.updatedAt == 0L) mark.copy(updatedAt = System.currentTimeMillis()) else mark
        dao.insertMark(toSave)
    }

    suspend fun deleteMark(mark: MarkEntity, deletedAt: Long = System.currentTimeMillis()) {
        deleteMarks(listOf(mark), deletedAt)
    }

    suspend fun deleteMarks(marks: List<MarkEntity>, deletedAt: Long = System.currentTimeMillis()) {
        if (marks.isEmpty()) return
        runInTransaction {
            dao.deleteMarks(marks)
            val tombstones = marks.map { m ->
                DeletedRecordEntity(
                    key = TombstoneUtils.markKey(m.year, m.term, m.rollNumber, m.subjectId),
                    type = TombstoneUtils.TYPE_MARK,
                    deletedAt = deletedAt
                )
            }
            dao.insertDeletedRecords(tombstones)
        }
    }

    suspend fun insertStudents(students: List<StudentEntity>) {
        val now = System.currentTimeMillis()
        val toSave = students.map { if (it.updatedAt == 0L) it.copy(updatedAt = now) else it }
        dao.insertStudents(toSave)
    }

    suspend fun saveMark(
        rollNumber: Int,
        subjectId: String,
        mcq: Int?,
        written: Int?,
        practical: Int?,
        year: Int,
        term: String,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val mark = MarkEntity(
            rollNumber = rollNumber,
            subjectId = subjectId,
            year = year,
            term = term,
            mcq = mcq,
            written = written,
            practical = practical,
            updatedAt = updatedAt
        )
        dao.insertMark(mark)
    }

    suspend fun getStudentCountGlobal(): Int {
        return dao.getStudentCountGlobal()
    }

    private suspend fun clearEntitiesOnly() {
        dao.deleteAllMarksGlobal()
        dao.deleteAllStudentsGlobal()
        dao.deleteAllSubjects()
    }

    suspend fun clearAllDataGlobal() {
        runInTransaction {
            clearEntitiesOnly()
            dao.deleteAllDeletedRecords()
        }
    }

    suspend fun saveAllData(subjects: List<SubjectEntity>, students: List<StudentEntity>, marks: List<MarkEntity>) {
        if (subjects.isNotEmpty()) dao.insertSubjectsReplace(subjects)
        if (students.isNotEmpty()) dao.insertStudentsReplace(students)
        if (marks.isNotEmpty()) dao.insertMarks(marks)
    }

    suspend fun replaceAllData(subjects: List<SubjectEntity>, students: List<StudentEntity>, marks: List<MarkEntity>) {
        runInTransaction {
            clearEntitiesOnly()
            saveAllData(subjects, students, marks)
            ensurePredefinedSubjectsExist()
        }
    }

    suspend fun getAllDeletedRecordsOnce(): List<DeletedRecordEntity> {
        return dao.getAllDeletedRecordsOnce()
    }

    suspend fun replaceDeletedRecords(records: List<DeletedRecordEntity>) {
        runInTransaction {
            dao.deleteAllDeletedRecords()
            if (records.isNotEmpty()) {
                dao.insertDeletedRecords(records)
            }
        }
    }

    suspend fun deleteSubjectAndTransferMarks(
        subject: SubjectEntity,
        newSubjectId: String?,
        deletedAt: Long = System.currentTimeMillis()
    ) {
        runInTransaction {
            val marks = dao.getAllMarksForSubject(subject.id)
            if (newSubjectId != null) {
                val updatedMarks = marks.map { it.copy(subjectId = newSubjectId, updatedAt = deletedAt) }
                dao.insertMarks(updatedMarks)
            }
            dao.deleteAllMarksForSubject(subject.id)
            dao.deleteSubject(subject)
            val tombstones = buildList {
                add(
                    DeletedRecordEntity(
                        key = TombstoneUtils.subjectKey(subject.id),
                        type = TombstoneUtils.TYPE_SUBJECT,
                        deletedAt = deletedAt
                    )
                )
                marks.forEach { m ->
                    add(
                        DeletedRecordEntity(
                            key = TombstoneUtils.markKey(m.year, m.term, m.rollNumber, m.subjectId),
                            type = TombstoneUtils.TYPE_MARK,
                            deletedAt = deletedAt
                        )
                    )
                }
            }
            dao.insertDeletedRecords(tombstones)
        }
    }

    suspend fun changeRoll(
        oldRoll: Int,
        newRoll: Int,
        year: Int,
        now: Long = System.currentTimeMillis(),
        newName: String? = null
    ): RollChangeResult {
        var outcome: RollChangeResult = RollChangeResult.NoOp
        runInTransaction {
            val studentsInYear = dao.getStudentsByYear(year).first()
            val marksForOld = dao.getMarksForStudent(year, oldRoll)
            val planResult = planRollChange(
                oldRoll = oldRoll,
                newRoll = newRoll,
                year = year,
                students = studentsInYear,
                marks = marksForOld,
                now = now,
                newName = newName
            )
            outcome = planResult
            if (planResult is RollChangeResult.Plan) {
                dao.insertStudent(planResult.newStudent)
                if (planResult.newMarks.isNotEmpty()) {
                    dao.insertMarks(planResult.newMarks)
                }
                dao.insertDeletedRecords(planResult.tombstones)
                dao.deleteStudent(planResult.oldStudent)
            }
        }
        return outcome
    }

    private suspend inline fun runInTransaction(crossinline block: suspend () -> Unit) {
        if (database != null) {
            database.withTransaction { block() }
        } else {
            block()
        }
    }
}
