package com.abutorab.teacher.hub.domain

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.abutorab.teacher.hub.auth.AuthManager
import com.abutorab.teacher.hub.data.AppRepository
import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TeacherDatabase
import com.abutorab.teacher.hub.sync.SyncManager
import com.abutorab.teacher.hub.sync.SyncStatus
import com.abutorab.teacher.hub.util.ThemePreference
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlin.math.round

class TeacherViewModel(
    application: Application,
    private val repository: AppRepository
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application,
        AppRepository(
            TeacherDatabase.getDatabase(application).teacherDao(),
            TeacherDatabase.getDatabase(application)
        )
    )

    private val sharedPrefs = application.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private val userPrefs = application.getSharedPreferences("teacher_hub_prefs", Context.MODE_PRIVATE)
    val authManager = AuthManager()

    private val _ardhoPercent = MutableStateFlow(sharedPrefs.getInt("somonnito_ardho_percent", 50))
    val ardhoPercent = _ardhoPercent.asStateFlow()

    fun notifySettingsChanged() {
        _ardhoPercent.value = sharedPrefs.getInt("somonnito_ardho_percent", 50)
    }

    val syncManager = SyncManager(repository)

    private val _syncStatus = MutableStateFlow<SyncStatus>(
        run {
            val lastSync = userPrefs.getLong("last_synced_at", 0L)
            if (lastSync > 0) SyncStatus.Synced(lastSync) else SyncStatus.Idle
        }
    )
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private fun updateSyncStatus(status: SyncStatus) {
        _syncStatus.value = status
        if (status is SyncStatus.Synced) {
            userPrefs.edit().putLong("last_synced_at", status.timestamp).apply()
        }
    }

    private val themePreference = ThemePreference.getInstance(application)
    val themeState = themePreference.themeFlow
    val themeMode: StateFlow<String> = themePreference.themeFlow

    fun toggleTheme(isCurrentlyDark: Boolean) {
        val newTheme = if (isCurrentlyDark) "light" else "dark"
        themePreference.setTheme(newTheme)
    }

    fun setThemeMode(mode: String) {
        themePreference.setTheme(mode)
    }

    // --- AUTH & PROFILE ---
    private val _isLoggedIn = MutableStateFlow(userPrefs.getBoolean("is_logged_in", false) || authManager.getCurrentUser() != null)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()

    private val _teacherName = MutableStateFlow(userPrefs.getString("teacher_name", authManager.getCurrentUser()?.displayName ?: "Abu Torab High School Teacher") ?: "Abu Torab High School Teacher")
    val teacherName: StateFlow<String> = _teacherName.asStateFlow()

    private val _schoolName = MutableStateFlow(userPrefs.getString("school_name", "Abu Torab High School") ?: "Abu Torab High School")
    val schoolName: StateFlow<String> = _schoolName.asStateFlow()

    private val _userEmail = MutableStateFlow(userPrefs.getString("user_email", authManager.getCurrentUser()?.email ?: "teacher@abutorab.edu.bd") ?: "teacher@abutorab.edu.bd")
    val userEmail: StateFlow<String> = _userEmail.asStateFlow()

    private val _showSyncConflictDialog = MutableStateFlow(false)
    val showSyncConflictDialog: StateFlow<Boolean> = _showSyncConflictDialog.asStateFlow()

    private val _showDifferentAccountDialog = MutableStateFlow<String?>(null)
    val showDifferentAccountDialog: StateFlow<String?> = _showDifferentAccountDialog.asStateFlow()

    fun signInWithGoogle(context: Context) {
        viewModelScope.launch {
            updateSyncStatus(SyncStatus.Syncing)
            val result = authManager.signInWithGoogle(context)
            result.onSuccess { user ->
                val email = user.email ?: ""
                val name = user.displayName ?: "Senior Teacher"
                val uid = user.uid

                val lastUid = userPrefs.getString("last_signed_in_uid", null)
                val isDifferentAccount = lastUid != null && lastUid != uid
                val hasLocal = syncManager.hasLocalData()

                if (isDifferentAccount && hasLocal) {
                    updateSyncStatus(SyncStatus.Idle)
                    _showDifferentAccountDialog.value = email
                    return@launch
                }

                if (isDifferentAccount) {
                    repository.clearAllDataGlobal()
                    repository.ensurePredefinedSubjectsExist()
                    _geminiApiKey.value = ""
                    userPrefs.edit()
                        .remove("gemini_api_key")
                        .remove("last_synced_at")
                        .apply()
                }

                userPrefs.edit()
                    .putBoolean("is_logged_in", true)
                    .putString("user_email", email)
                    .putString("teacher_name", name)
                    .putString("last_signed_in_uid", uid)
                    .apply()
                _isLoggedIn.value = true
                _userEmail.value = email
                _teacherName.value = name

                val cloudRes = syncManager.hasCloudData(uid)
                cloudRes.fold(
                    onSuccess = { hasCloud ->
                        when {
                            !hasCloud && hasLocal -> {
                                syncManager.pushAllToCloud(uid).fold(
                                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Push failed")) }
                                )
                            }
                            hasCloud && !hasLocal -> {
                                syncManager.pullAllFromCloud(uid).fold(
                                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Pull failed")) }
                                )
                            }
                            hasCloud && hasLocal -> {
                                updateSyncStatus(SyncStatus.Idle)
                                _showSyncConflictDialog.value = true
                            }
                            else -> {
                                updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis()))
                            }
                        }
                    },
                    onFailure = { e ->
                        updateSyncStatus(SyncStatus.Error(e.message ?: "Cloud check failed"))
                    }
                )
            }.onFailure { e ->
                updateSyncStatus(SyncStatus.Error(e.message ?: "Sign-in failed"))
                android.widget.Toast.makeText(context, "Sign-in failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    fun confirmSwitchAccountAndClearLocal() {
        val user = authManager.getCurrentUser() ?: run {
            _showDifferentAccountDialog.value = null
            return
        }
        viewModelScope.launch {
            updateSyncStatus(SyncStatus.Syncing)
            repository.clearAllDataGlobal()
            repository.ensurePredefinedSubjectsExist()
            _geminiApiKey.value = ""

            val email = user.email ?: ""
            val name = user.displayName ?: "Senior Teacher"
            val uid = user.uid

            userPrefs.edit()
                .putBoolean("is_logged_in", true)
                .putString("user_email", email)
                .putString("teacher_name", name)
                .putString("last_signed_in_uid", uid)
                .remove("gemini_api_key")
                .remove("last_synced_at")
                .apply()

            _isLoggedIn.value = true
            _userEmail.value = email
            _teacherName.value = name

            syncManager.pullAllFromCloud(uid).fold(
                onSuccess = {
                    updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis()))
                },
                onFailure = { e ->
                    updateSyncStatus(SyncStatus.Error(e.message ?: "Cloud pull failed"))
                }
            )
            _showDifferentAccountDialog.value = null
        }
    }

    fun cancelSwitchAccount(context: Context) {
        viewModelScope.launch {
            authManager.signOut(context)
            userPrefs.edit().putBoolean("is_logged_in", false).apply()
            _isLoggedIn.value = false
            updateSyncStatus(SyncStatus.Idle)
            _showDifferentAccountDialog.value = null
        }
    }

    fun triggerManualSync() {
        val user = authManager.getCurrentUser() ?: return
        viewModelScope.launch {
            updateSyncStatus(SyncStatus.Syncing)
            val uid = user.uid
            val cloudRes = syncManager.hasCloudData(uid)
            cloudRes.fold(
                onSuccess = { hasCloud ->
                    val hasLocal = syncManager.hasLocalData()
                    when {
                        !hasCloud && hasLocal -> {
                            syncManager.pushAllToCloud(uid).fold(
                                onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                                onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Push failed")) }
                            )
                        }
                        hasCloud && !hasLocal -> {
                            syncManager.pullAllFromCloud(uid).fold(
                                onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                                onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Pull failed")) }
                            )
                        }
                        hasCloud && hasLocal -> {
                            updateSyncStatus(SyncStatus.Idle)
                            _showSyncConflictDialog.value = true
                        }
                        else -> {
                            updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis()))
                        }
                    }
                },
                onFailure = { e ->
                    updateSyncStatus(SyncStatus.Error(e.message ?: "Sync check failed"))
                }
            )
        }
    }

    fun resolveSyncConflict(keepLocal: Boolean) {
        val user = authManager.getCurrentUser()
        if (user != null) {
            viewModelScope.launch {
                updateSyncStatus(SyncStatus.Syncing)
                val uid = user.uid
                val res = if (keepLocal) {
                    syncManager.pushAllToCloud(uid, deleteMissingFromCloud = true)
                } else {
                    syncManager.pullAllFromCloud(uid)
                }
                res.fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Conflict resolution failed")) }
                )
                _showSyncConflictDialog.value = false
            }
        } else {
            _showSyncConflictDialog.value = false
        }
    }

    fun dismissSyncConflict() {
        _showSyncConflictDialog.value = false
    }

    fun signOut(context: Context? = null, clearDeviceData: Boolean = false) {
        viewModelScope.launch {
            val currentUid = authManager.getCurrentUser()?.uid ?: userPrefs.getString("last_signed_in_uid", null)
            if (context != null) {
                authManager.signOut(context)
            }
            if (clearDeviceData) {
                repository.clearAllDataGlobal()
                repository.ensurePredefinedSubjectsExist()
                _geminiApiKey.value = ""
                _teacherName.value = "Abu Torab High School Teacher"
                _schoolName.value = "Abu Torab High School"
                _userEmail.value = "teacher@abutorab.edu.bd"
                userPrefs.edit()
                    .putBoolean("is_logged_in", false)
                    .remove("last_synced_at")
                    .remove("last_signed_in_uid")
                    .remove("gemini_api_key")
                    .putString("teacher_name", "Abu Torab High School Teacher")
                    .putString("school_name", "Abu Torab High School")
                    .putString("user_email", "teacher@abutorab.edu.bd")
                    .apply()
            } else {
                val editor = userPrefs.edit().putBoolean("is_logged_in", false)
                if (currentUid != null) {
                    editor.putString("last_signed_in_uid", currentUid)
                }
                editor.apply()
            }
            _isLoggedIn.value = false
            updateSyncStatus(SyncStatus.Idle)
        }
    }

    fun updateTeacherProfile(name: String, school: String) {
        userPrefs.edit()
            .putString("teacher_name", name)
            .putString("school_name", school)
            .apply()
        _teacherName.value = name
        _schoolName.value = school
    }

    private val _geminiApiKey = MutableStateFlow(userPrefs.getString("gemini_api_key", "") ?: "")
    val geminiApiKey: StateFlow<String> = _geminiApiKey.asStateFlow()

    fun saveGeminiApiKey(key: String) {
        userPrefs.edit().putString("gemini_api_key", key).apply()
        _geminiApiKey.value = key
    }

    // --- GLOBAL SCOPE STATE ---
    private val _selectedYearInt = MutableStateFlow(2026)
    val selectedYear: StateFlow<String> = _selectedYearInt.map { it.toString() }.stateIn(viewModelScope, SharingStarted.Lazily, "2026")
    val selectedYearInt: StateFlow<Int> = _selectedYearInt.asStateFlow()

    private val _selectedTerm = MutableStateFlow("ARDHOBARSHIK")
    val selectedTerm: StateFlow<String> = _selectedTerm.asStateFlow()

    fun selectYear(year: String) {
        _selectedYearInt.value = year.toIntOrNull() ?: 2026
    }

    fun selectYear(year: Int) {
        _selectedYearInt.value = year
    }

    fun selectTerm(term: String) {
        _selectedTerm.value = term
    }

    fun setYearAndTerm(year: Int, term: String) {
        _selectedYearInt.value = year
        _selectedTerm.value = term
    }

    // Global
    val allSubjects = repository.allSubjects.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val allStudents = _selectedYearInt.flatMapLatest { year ->
        repository.getStudentsByYear(year)
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val ardhoMarks = _selectedYearInt.flatMapLatest { year ->
        repository.getAllMarks(year, "ARDHOBARSHIK")
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val barshikMarks = _selectedYearInt.flatMapLatest { year ->
        repository.getAllMarks(year, "BARSHIK")
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val allMarks = combine(_selectedYearInt, _selectedTerm, _ardhoPercent, ardhoMarks, barshikMarks) { year, term, ardhoPct, ardhoList, barshikList ->
        Triple(Triple(year, term, ardhoPct), ardhoList, barshikList)
    }.flatMapLatest { (triple, ardhoList, barshikList) ->
        val (year, term, ardhoPct) = triple
        if (term == "SOMONNITO") {
            combine(allStudents, allSubjects) { students, subjectsList ->
                val combinedMarks = mutableListOf<MarkEntity>()
                for (student in students) {
                    for (subj in subjectsList) {
                        val computed = CalculationUtils.getSomonnitoMarks(
                            year = year,
                            rollNumber = student.rollNumber,
                            subjectId = subj.id,
                            ardhoPercent = ardhoPct,
                            ardhoMarks = ardhoList,
                            barshikMarks = barshikList,
                            subject = subj
                        )
                        if (computed != null) {
                            combinedMarks.add(computed)
                        }
                    }
                }
                combinedMarks
            }
        } else if (term == "ARDHOBARSHIK") {
            flowOf(ardhoList)
        } else {
            flowOf(barshikList)
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    init {
        viewModelScope.launch {
            repository.createInitialDataIfEmpty()
            repository.ensurePredefinedSubjectsExist()

            val currentUser = authManager.getCurrentUser()
            if (currentUser != null) {
                val uid = currentUser.uid
                val lastUid = userPrefs.getString("last_signed_in_uid", null)
                val isDifferent = lastUid != null && lastUid != uid
                val hasLocal = syncManager.hasLocalData()

                if (isDifferent && hasLocal) {
                    _showDifferentAccountDialog.value = currentUser.email ?: ""
                    updateSyncStatus(SyncStatus.Idle)
                } else {
                    if (isDifferent) {
                        repository.clearAllDataGlobal()
                        repository.ensurePredefinedSubjectsExist()
                        _geminiApiKey.value = ""
                        userPrefs.edit()
                            .remove("gemini_api_key")
                            .remove("last_synced_at")
                            .apply()
                    }
                    userPrefs.edit().putString("last_signed_in_uid", uid).apply()
                    updateSyncStatus(SyncStatus.Syncing)
                    val cloudRes = syncManager.hasCloudData(uid)
                    cloudRes.fold(
                        onSuccess = { hasCloud ->
                            when {
                                !hasCloud && hasLocal -> {
                                syncManager.pushAllToCloud(uid).fold(
                                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Startup push failed")) }
                                )
                            }
                            hasCloud && !hasLocal -> {
                                syncManager.pullAllFromCloud(uid).fold(
                                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Startup pull failed")) }
                                )
                            }
                            hasCloud && hasLocal -> {
                                val lastSync = userPrefs.getLong("last_synced_at", 0L)
                                if (lastSync > 0) {
                                    updateSyncStatus(SyncStatus.Synced(lastSync))
                                } else {
                                    updateSyncStatus(SyncStatus.Idle)
                                }
                            }
                            else -> {
                                updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis()))
                            }
                        }
                    },
                    onFailure = { e ->
                        updateSyncStatus(SyncStatus.Error(e.message ?: "Cloud check failed"))
                    }
                )
                }
            }
        }
    }

    // --- STUDENTS DIRECTORY ---
    private val _studentSearchQuery = MutableStateFlow("")
    val studentSearchQuery = _studentSearchQuery.asStateFlow()

    val filteredStudents = combine(allStudents, _studentSearchQuery) { students, query ->
        if (query.isBlank()) {
            students
        } else {
            students.filter {
                it.name.contains(query, ignoreCase = true) ||
                it.rollNumber.toString().contains(query)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun onStudentSearchChanged(query: String) {
        _studentSearchQuery.value = query
    }

    fun addStudent(rollNumber: Int, name: String) {
        viewModelScope.launch {
            val student = StudentEntity(rollNumber = rollNumber, name = name, year = _selectedYearInt.value)
            repository.insertStudent(student)
            authManager.getCurrentUser()?.uid?.let { uid ->
                syncManager.pushSingleChange(uid, "students", "${student.year}_${student.rollNumber}", student).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync student")) }
                )
            }
        }
    }

    fun importStudentsFromCsv(csvData: String) {
        viewModelScope.launch {
            val lines = csvData.lines()
            val studentsToImport = mutableListOf<StudentEntity>()
            val currentYear = _selectedYearInt.value
            for (line in lines) {
                if (line.isBlank()) continue
                val parts = line.split(",")
                if (parts.size >= 2) {
                    val roll = parts[0].trim().toIntOrNull()
                    val name = parts[1].trim()
                    if (roll != null && name.isNotBlank()) {
                        studentsToImport.add(StudentEntity(rollNumber = roll, name = name, year = currentYear))
                    }
                }
            }
            if (studentsToImport.isNotEmpty()) {
                repository.insertStudents(studentsToImport)
                authManager.getCurrentUser()?.uid?.let { uid ->
                    updateSyncStatus(SyncStatus.Syncing)
                    syncManager.pushStudentsOnly(uid, studentsToImport).fold(
                        onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                        onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "CSV import sync failed")) }
                    )
                }
            }
        }
    }

    fun updateStudent(student: StudentEntity) {
        viewModelScope.launch {
            repository.updateStudent(student)
            authManager.getCurrentUser()?.uid?.let { uid ->
                syncManager.pushSingleChange(uid, "students", "${student.year}_${student.rollNumber}", student).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync student update")) }
                )
            }
        }
    }

    fun deleteStudent(student: StudentEntity) {
        viewModelScope.launch {
            repository.deleteStudent(student)
            authManager.getCurrentUser()?.uid?.let { uid ->
                syncManager.deleteStudentAndMarks(uid, student.year, student.rollNumber).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync student deletion")) }
                )
            }
        }
    }

    fun addSubject(
        id: String,
        title: String,
        maxMarks: Int,
        passMarks: Int,
        hasMcq: Boolean,
        maxMcq: Int,
        hasWritten: Boolean,
        maxWritten: Int,
        hasPractical: Boolean,
        maxPractical: Int
    ) {
        viewModelScope.launch {
            val subject = SubjectEntity(
                id = id,
                title = title,
                maxMarks = maxMarks,
                passMarks = passMarks,
                hasMcq = hasMcq,
                maxMcq = maxMcq,
                hasWritten = hasWritten,
                maxWritten = maxWritten,
                hasPractical = hasPractical,
                maxPractical = maxPractical
            )
            repository.insertSubject(subject)
            authManager.getCurrentUser()?.uid?.let { uid ->
                syncManager.pushSingleChange(uid, "subjects", subject.id, subject).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync subject")) }
                )
            }
        }
    }

    fun addSubject(
        title: String,
        code: String,
        maxMcq: Int,
        maxWritten: Int,
        maxPractical: Int
    ) {
        viewModelScope.launch {
            val id = "sub_" + System.currentTimeMillis()
            val hasMcq = maxMcq > 0
            val hasWritten = maxWritten > 0
            val hasPractical = maxPractical > 0
            val maxMarks = (if (hasMcq) maxMcq else 0) + (if (hasWritten) maxWritten else 0) + (if (hasPractical) maxPractical else 0)
            val subject = SubjectEntity(
                id = id,
                title = title,
                maxMarks = if (maxMarks > 0) maxMarks else 100,
                passMarks = 33,
                hasMcq = hasMcq,
                maxMcq = maxMcq,
                hasWritten = hasWritten,
                maxWritten = maxWritten,
                hasPractical = hasPractical,
                maxPractical = maxPractical
            )
            repository.insertSubject(subject)
            authManager.getCurrentUser()?.uid?.let { uid ->
                syncManager.pushSingleChange(uid, "subjects", subject.id, subject).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync subject")) }
                )
            }
        }
    }

    fun updateSubject(subject: SubjectEntity) {
        viewModelScope.launch {
            repository.updateSubject(subject)
            authManager.getCurrentUser()?.uid?.let { uid ->
                syncManager.pushSingleChange(uid, "subjects", subject.id, subject).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync subject update")) }
                )
            }
        }
    }

    fun deleteSubject(subject: SubjectEntity, replaceWithId: String? = null) {
        viewModelScope.launch {
            repository.deleteSubjectAndTransferMarks(subject, replaceWithId)
            authManager.getCurrentUser()?.uid?.let { uid ->
                syncManager.syncSubjectDeletionOrTransfer(uid, subject.id, replaceWithId).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync subject deletion")) }
                )
            }
        }
    }

    fun resetAllSubjectsToDefault() {
        viewModelScope.launch {
            repository.ensurePredefinedSubjectsExist()
            val subjects = repository.allSubjects.first()
            authManager.getCurrentUser()?.uid?.let { uid ->
                updateSyncStatus(SyncStatus.Syncing)
                syncManager.pushSubjectsOnly(uid, subjects).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Reset subjects sync failed")) }
                )
            }
        }
    }

    fun loadPredefinedSubjects() {
        viewModelScope.launch {
            repository.ensurePredefinedSubjectsExist()
            val subjects = repository.allSubjects.first()
            authManager.getCurrentUser()?.uid?.let { uid ->
                updateSyncStatus(SyncStatus.Syncing)
                syncManager.pushSubjectsOnly(uid, subjects).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Load predefined subjects sync failed")) }
                )
            }
        }
    }

    fun setAllSubjectsFullWritten() {
        viewModelScope.launch {
            val updatedSubjects = repository.setAllSubjectsFullWritten()
            authManager.getCurrentUser()?.uid?.let { uid ->
                updateSyncStatus(SyncStatus.Syncing)
                syncManager.pushSubjectsOnly(uid, updatedSubjects).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Set all full written sync failed")) }
                )
            }
        }
    }

    // --- QUICK EDIT STATE ---
    private val _selectedSubjectId = MutableStateFlow<String?>(null)
    val selectedSubjectId = _selectedSubjectId.asStateFlow()

    val selectedSubject = combine(_selectedSubjectId, allSubjects) { id, subjects ->
        if (id == null) subjects.firstOrNull() else subjects.find { it.id == id }
    }.stateIn(viewModelScope, SharingStarted.Lazily, null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeQuickEditData = combine(selectedSubject, _selectedYearInt, _selectedTerm, ::Triple)
        .flatMapLatest { (subject, year, term) ->
            if (subject == null) {
                flowOf(emptyList())
            } else {
                combine(allStudents, repository.getMarksForSubject(subject.id, year, term)) { students, marks ->
                    val markMap = marks.associateBy { it.rollNumber }
                    students.map { student ->
                        StudentWithMark(student, markMap[student.rollNumber])
                    }
                }
            }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun selectSubject(subjectId: String) {
        _selectedSubjectId.value = subjectId
    }

    private val activePushJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    fun saveMark(subjectId: String, rollNumber: Int, mcq: Int?, written: Int?, practical: Int?) {
        val year = _selectedYearInt.value
        val term = _selectedTerm.value
        val jobKey = "${year}_${term}_${rollNumber}_${subjectId}"

        activePushJobs[jobKey]?.cancel()

        activePushJobs[jobKey] = viewModelScope.launch {
            repository.saveMark(rollNumber, subjectId, mcq, written, practical, year, term)
            authManager.getCurrentUser()?.uid?.let { uid ->
                val mark = MarkEntity(
                    rollNumber = rollNumber,
                    subjectId = subjectId,
                    year = year,
                    term = term,
                    mcq = mcq,
                    written = written,
                    practical = practical
                )
                syncManager.pushSingleChange(uid, "marks", jobKey, mark).fold(
                    onSuccess = { updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis())) },
                    onFailure = { e -> updateSyncStatus(SyncStatus.Error(e.message ?: "Failed to sync mark")) }
                )
            }
            activePushJobs.remove(jobKey)
        }
    }

    // --- TABULATION STATE ---
    val tabulationData = combine(
        combine(allStudents, allMarks, allSubjects, ::Triple),
        combine(
            combine(ardhoMarks, barshikMarks, ::Pair),
            combine(_selectedTerm, _ardhoPercent, ::Pair),
            ::Pair
        )
    ) { (students, marks, subjects), (termLists, termConfig) ->
        val (ardhoList, barshikList) = termLists
        val (term, ardhoPct) = termConfig
        val ardhoMap = ardhoList.associateBy { Pair(it.rollNumber, it.subjectId) }
        val barshikMap = barshikList.associateBy { Pair(it.rollNumber, it.subjectId) }
        val termMarksMap = marks.associateBy { Pair(it.rollNumber, it.subjectId) }

        val isSomonnito = term == "SOMONNITO"

        val tabulationRows = students.map { student ->
            // Build full results map ensuring every subject exists (even if missing/null)
            val results = subjects.associate { subj ->
                val key = Pair(student.rollNumber, subj.id)
                val sr = if (isSomonnito) {
                    val ardho = ardhoMap[key]
                    val barshik = barshikMap[key]
                    val exact = CalculationUtils.getSomonnitoExactTotal(ardho, barshik, ardhoPct, subj)
                    if (exact != null) {
                        SubjectResult(subj, null, null, null, exactTotal = exact)
                    } else {
                        SubjectResult(subj, null, null, null, exactTotal = null)
                    }
                } else {
                    val mark = termMarksMap[key]
                    SubjectResult(subj, mark?.mcq, mark?.written, mark?.practical)
                }
                subj.id to sr
            }

            var totalMarks = 0.0
            var totalPoints = 0.0
            var failedSubjectCount = 0
            var normalSubjectCount = 0

            val bangla1 = results.values.find { it.subject.title.contains("bangla", true) && it.subject.title.contains("1st", true) }
            val bangla2 = results.values.find { it.subject.title.contains("bangla", true) && it.subject.title.contains("2nd", true) }
            val english1 = results.values.find { it.subject.title.contains("english", true) && it.subject.title.contains("1st", true) }
            val english2 = results.values.find { it.subject.title.contains("english", true) && it.subject.title.contains("2nd", true) }

            val combinedSubjects = setOfNotNull(bangla1?.subject?.id, bangla2?.subject?.id, english1?.subject?.id, english2?.subject?.id)

            fun processCombined(paper1: SubjectResult?, paper2: SubjectResult?) {
                val p1Inputted = paper1?.isEntered == true
                val p2Inputted = paper2?.isEntered == true

                if (paper1 != null && paper2 != null) {
                    if (p1Inputted && p2Inputted) {
                        val total = paper1.total + paper2.total
                        totalMarks += total

                        val combinedGrade = calculateGrade(
                            total,
                            paper1.subject.maxMarks + paper2.subject.maxMarks,
                            paper1.subject.passMarks + paper2.subject.passMarks
                        )

                        if (combinedGrade.point == 0.0) {
                            failedSubjectCount++
                        }

                        totalPoints += combinedGrade.point
                        normalSubjectCount++
                    } else if (p1Inputted) {
                        totalMarks += paper1.total
                        val grade = calculateGrade(paper1.total, paper1.subject.maxMarks, paper1.subject.passMarks)
                        if (grade.point == 0.0) failedSubjectCount++
                        totalPoints += grade.point
                        normalSubjectCount++
                    } else if (p2Inputted) {
                        totalMarks += paper2.total
                        val grade = calculateGrade(paper2.total, paper2.subject.maxMarks, paper2.subject.passMarks)
                        if (grade.point == 0.0) failedSubjectCount++
                        totalPoints += grade.point
                        normalSubjectCount++
                    }
                } else if (paper1 != null && p1Inputted) {
                    totalMarks += paper1.total
                    val grade = calculateGrade(paper1.total, paper1.subject.maxMarks, paper1.subject.passMarks)
                    if (grade.point == 0.0) failedSubjectCount++
                    totalPoints += grade.point
                    normalSubjectCount++
                } else if (paper2 != null && p2Inputted) {
                    totalMarks += paper2.total
                    val grade = calculateGrade(paper2.total, paper2.subject.maxMarks, paper2.subject.passMarks)
                    if (grade.point == 0.0) failedSubjectCount++
                    totalPoints += grade.point
                    normalSubjectCount++
                }
            }

            processCombined(bangla1, bangla2)
            processCombined(english1, english2)

            results.values.forEach { result ->
                if (!combinedSubjects.contains(result.subject.id)) {
                    if (result.isEntered) {
                        totalMarks += result.total

                        val grade = calculateGrade(result.total, result.subject.maxMarks, result.subject.passMarks)
                        if (grade.point == 0.0) {
                            failedSubjectCount++
                        }

                        totalPoints += grade.point
                        normalSubjectCount++
                    }
                }
            }

            var finalGpa = 0.0
            var finalGrade = if (normalSubjectCount == 0) "-" else "F"

            val hasFail = failedSubjectCount > 0

            if (!hasFail && normalSubjectCount > 0) {
                finalGpa = totalPoints / normalSubjectCount
                if (finalGpa > 5.0) finalGpa = 5.0

                // Format up to 2 decimal places logically for the step comparison
                val gpaRounded = (round(finalGpa * 100) / 100.0)

                finalGrade = when {
                    gpaRounded >= 5.0 -> "A+"
                    gpaRounded >= 4.0 -> "A"
                    gpaRounded >= 3.5 -> "A-"
                    gpaRounded >= 3.0 -> "B"
                    gpaRounded >= 2.0 -> "C"
                    gpaRounded >= 1.0 -> "D"
                    else -> "F"
                }
            }

            TabulationRow(
                student = student,
                results = results,
                totalMarks = totalMarks,
                finalGpa = round(finalGpa * 100) / 100.0,
                finalGrade = finalGrade,
                failedSubjectCount = failedSubjectCount
            )
        }

        // Calculate merit position
        assignMeritPositions(tabulationRows).sortedBy { it.student.rollNumber } // Return sorted by roll number for the grid
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // --- MARKSHEET STATE ---
    private val _marksheetSearchQuery = MutableStateFlow("")
    val marksheetSearchQuery = _marksheetSearchQuery.asStateFlow()

    val searchedMarksheet = combine(tabulationData, _marksheetSearchQuery) { tabulation, query ->
        val queryRoll = query.toIntOrNull() ?: return@combine null
        tabulation.find { it.student.rollNumber == queryRoll }
    }.stateIn(viewModelScope, SharingStarted.Lazily, null)

    fun onMarksheetSearchChanged(query: String) {
        _marksheetSearchQuery.value = query
    }
}

internal fun assignMeritPositions(tabulationRows: List<TabulationRow>): List<TabulationRow> {
    val sortedTabulation = tabulationRows.sortedWith(
        compareBy<TabulationRow> { if (it.finalGrade == "-") 1 else 0 }
            .thenBy { it.failedSubjectCount }
            .thenByDescending { it.totalMarks }
            .thenBy { it.student.rollNumber }
    )

    return sortedTabulation.mapIndexed { index, row ->
        row.copy(meritPosition = if (row.finalGrade == "-") 0 else index + 1)
    }
}
