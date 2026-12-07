package com.abutorab.teacher.hub.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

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

    suspend fun ensurePredefinedSubjectsExist() {
        val existingSubjects = dao.getAllSubjectsOnce()
        val existingIds = existingSubjects.map { it.id }.toSet()
        val newSubjects = mutableListOf<SubjectEntity>()

        com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS.forEach { predefined ->
            if (predefined.id !in existingIds) {
                val isIct = predefined.id == "154" ||
                    predefined.title.contains("Information", true) ||
                    predefined.title.contains("ICT", true)
                val maxWritten = if (isIct) 50 else 100
                val passMarks = if (isIct) 17 else 33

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
                        maxPractical = 0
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
        val updated = existingSubjects.map { subj ->
            val isIct = subj.id == "154" ||
                subj.title.contains("ICT", true) ||
                subj.title.contains("Information", true)
            val targetMax = when {
                isIct && subj.maxMarks == 50 -> 50
                subj.maxMarks > 0 -> subj.maxMarks
                isIct -> 50
                else -> 100
            }
            val targetPass = when {
                targetMax == 50 -> 17
                targetMax == 100 -> 33
                else -> ((targetMax * 33 + 99) / 100).coerceIn(1, (targetMax - 1).coerceAtLeast(1))
            }
            subj.copy(
                maxMarks = targetMax,
                passMarks = targetPass,
                hasMcq = false,
                maxMcq = 0,
                hasWritten = true,
                maxWritten = targetMax,
                hasPractical = false,
                maxPractical = 0
            )
        }
        if (updated.isNotEmpty()) {
            dao.insertSubjectsReplace(updated)
        }
        return updated
    }

    suspend fun insertSubject(subject: SubjectEntity) {
        dao.insertSubject(subject)
    }

    suspend fun updateSubject(subject: SubjectEntity) {
        dao.updateSubject(subject)
    }

    suspend fun deleteSubject(subject: SubjectEntity) {
        dao.deleteSubject(subject)
    }

    suspend fun insertStudent(student: StudentEntity) {
        dao.insertStudent(student)
    }

    suspend fun updateStudent(student: StudentEntity) {
        dao.updateStudent(student)
    }

    suspend fun deleteStudent(student: StudentEntity) {
        dao.deleteStudent(student)
    }

    suspend fun insertMark(mark: MarkEntity) {
        dao.insertMark(mark)
    }

    suspend fun insertMarks(marks: List<MarkEntity>) {
        dao.insertMarks(marks)
    }

    suspend fun updateMark(mark: MarkEntity) {
        dao.insertMark(mark)
    }

    suspend fun deleteMarks(marks: List<MarkEntity>) {
    }

    suspend fun insertStudents(students: List<StudentEntity>) {
        dao.insertStudents(students)
    }

    suspend fun saveMark(rollNumber: Int, subjectId: String, mcq: Int?, written: Int?, practical: Int?, year: Int, term: String) {
        val mark = MarkEntity(
            rollNumber = rollNumber,
            subjectId = subjectId,
            year = year,
            term = term,
            mcq = mcq,
            written = written,
            practical = practical
        )
        dao.insertMark(mark)
    }

    suspend fun getStudentCountGlobal(): Int {
        return dao.getStudentCountGlobal()
    }

    suspend fun clearAllDataGlobal() {
        dao.deleteAllMarksGlobal()
        dao.deleteAllStudentsGlobal()
        dao.deleteAllSubjects()
    }

    suspend fun saveAllData(subjects: List<SubjectEntity>, students: List<StudentEntity>, marks: List<MarkEntity>) {
        if (subjects.isNotEmpty()) dao.insertSubjectsReplace(subjects)
        if (students.isNotEmpty()) dao.insertStudentsReplace(students)
        if (marks.isNotEmpty()) dao.insertMarks(marks)
    }

    suspend fun replaceAllData(subjects: List<SubjectEntity>, students: List<StudentEntity>, marks: List<MarkEntity>) {
        if (database != null) {
            database.withTransaction {
                clearAllDataGlobal()
                saveAllData(subjects, students, marks)
                ensurePredefinedSubjectsExist()
            }
        } else {
            clearAllDataGlobal()
            saveAllData(subjects, students, marks)
            ensurePredefinedSubjectsExist()
        }
    }

    suspend fun deleteSubjectAndTransferMarks(subject: SubjectEntity, newSubjectId: String?) {
        if (newSubjectId != null) {
            val marks = dao.getAllMarksForSubject(subject.id)
            val updatedMarks = marks.map { it.copy(subjectId = newSubjectId) }
            dao.insertMarks(updatedMarks)
        }
        dao.deleteAllMarksForSubject(subject.id)
        dao.deleteSubject(subject)
    }
}
