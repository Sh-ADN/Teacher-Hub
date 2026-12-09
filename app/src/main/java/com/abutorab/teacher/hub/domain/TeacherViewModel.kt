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
import com.abutorab.teacher.hub.sync.isOfflineOrTimeout
import com.abutorab.teacher.hub.util.ThemePreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.math.roundToInt

enum class PendingWipeAction {
    SIGN_OUT_AND_CLEAR,
    SWITCH_ACCOUNT_AND_CLEAR
}

sealed class WipeCheckState {
    data object Idle : WipeCheckState()
    data class UploadingBeforeWipe(val action: PendingWipeAction) : WipeCheckState()
    data class BlockedUnsynced(val message: String) : WipeCheckState()
    data class ReadyToConfirm(
        val action: PendingWipeAction,
        val studentCount: Int,
        val markCount: Int
    ) : WipeCheckState()
}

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

    private val syncMutex = Mutex()

    private val _hasFailedPush = MutableStateFlow(userPrefs.getBoolean("has_failed_push", false))
    val hasFailedPush: StateFlow<Boolean> = _hasFailedPush.asStateFlow()

    private val _hasUnsyncedChanges = MutableStateFlow(userPrefs.getBoolean("has_unsynced_changes", false))
    val hasUnsyncedChanges: StateFlow<Boolean> = _hasUnsyncedChanges.asStateFlow()

    private val _pendingPushCount = MutableStateFlow(0)
    val pendingPushCount: StateFlow<Int> = _pendingPushCount.asStateFlow()

    private val _syncStatus = MutableStateFlow<SyncStatus>(
        run {
            val hasFailed = userPrefs.getBoolean("has_failed_push", false)
            val hasUnsynced = userPrefs.getBoolean("has_unsynced_changes", false)
            val lastSync = userPrefs.getLong("last_synced_at", 0L)
            val lastChangeCount = userPrefs.getInt("last_sync_change_count", -1)
            when {
                hasFailed || hasUnsynced -> SyncStatus.Idle
                lastSync > 0 -> SyncStatus.Synced(lastSync, if (lastChangeCount >= 0) lastChangeCount else null)
                else -> SyncStatus.Idle
            }
        }
    )
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _wipeCheckState = MutableStateFlow<WipeCheckState>(WipeCheckState.Idle)
    val wipeCheckState: StateFlow<WipeCheckState> = _wipeCheckState.asStateFlow()

    private fun updateSyncStatus(status: SyncStatus) {
        _syncStatus.value = status
        if (status is SyncStatus.Synced) {
            val editor = userPrefs.edit().putLong("last_synced_at", status.timestamp)
            if (status.changeCount != null) {
                editor.putInt("last_sync_change_count", status.changeCount)
            } else {
                editor.remove("last_sync_change_count")
            }
            editor.apply()
        }
    }

    private fun markFailedPush() {
        userPrefs.edit().putBoolean("has_failed_push", true).apply()
        _hasFailedPush.value = true
    }

    // Cleared in one place only: after a full successful autoMergeWithCloud
    private fun clearFailedPush() {
        userPrefs.edit().putBoolean("has_failed_push", false).apply()
        _hasFailedPush.value = false
    }

    private fun markUnsyncedChanges() {
        userPrefs.edit().putBoolean("has_unsynced_changes", true).apply()
        _hasUnsyncedChanges.value = true
        if (_syncStatus.value is SyncStatus.Synced) {
            _syncStatus.value = SyncStatus.Idle
        }
    }

    private fun clearUnsyncedChanges() {
        userPrefs.edit().putBoolean("has_unsynced_changes", false).apply()
        _hasUnsyncedChanges.value = false
    }

    private fun failureStatusFromError(error: Throwable, fallback: String): SyncStatus {
        return if (isOfflineOrTimeout(error)) {
            SyncStatus.Offline("Offline - will upload later")
        } else {
            SyncStatus.Error(error.message ?: fallback)
        }
    }

    private suspend fun runFullSync(uid: String, failureFallback: String = "Sync failed"): Result<Unit> =
        syncMutex.withLock {
            updateSyncStatus(SyncStatus.Syncing)
            val result = try {
                withTimeout(180_000L) {
                    syncManager.autoMergeWithCloud(uid)
                }
            } catch (e: TimeoutCancellationException) {
                Result.failure(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            result.fold(
                onSuccess = { changeCount ->
                    val now = System.currentTimeMillis()
                    userPrefs.edit().putLong("last_full_sync_time", now).apply()
                    clearFailedPush()
                    clearUnsyncedChanges()
                    updateSyncStatus(SyncStatus.Synced(now, changeCount))
                },
                onFailure = { e ->
                    updateSyncStatus(failureStatusFromError(e, failureFallback))
                }
            )
            result.map { }
        }

    private suspend fun runSinglePush(
        failureFallback: String,
        pushAction: suspend () -> Result<Unit>
    ) {
        _pendingPushCount.update { it + 1 }
        var decremented = false
        try {
            val previousStatus = _syncStatus.value
            val result = pushAction()
            decremented = true
            val remaining = _pendingPushCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            handlePartialPushResult(result, previousStatus, failureFallback, remaining)
        } finally {
            if (!decremented) {
                _pendingPushCount.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    private fun handlePartialPushResult(
        result: Result<Unit>,
        previousStatus: SyncStatus,
        failureFallback: String,
        remainingPendingPushes: Int
    ) {
        result.fold(
            onSuccess = {
                if (remainingPendingPushes == 0 && !_hasFailedPush.value) {
                    clearUnsyncedChanges()
                    updateSyncStatus(SyncStatus.Synced(System.currentTimeMillis()))
                } else if (previousStatus is SyncStatus.Error) {
                    updateSyncStatus(previousStatus)
                } else if (_syncStatus.value is SyncStatus.Syncing || _syncStatus.value is SyncStatus.Offline || _syncStatus.value is SyncStatus.Synced) {
                    updateSyncStatus(SyncStatus.Idle)
                }
            },
            onFailure = { e ->
                markFailedPush()
                markUnsyncedChanges()
                updateSyncStatus(failureStatusFromError(e, failureFallback))
            }
        )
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

    private suspend fun handleSuccessfulAuth(user: com.google.firebase.auth.FirebaseUser) {
        val email = user.email ?: ""
        val name = user.displayName?.ifBlank { "Senior Teacher" } ?: "Senior Teacher"
        val uid = user.uid

        val lastUid = userPrefs.getString("last_signed_in_uid", null)
        val isDifferentAccount = lastUid != null && lastUid != uid
        val hasLocal = syncManager.hasLocalData()

        if (isDifferentAccount && (hasLocal || _hasUnsyncedChanges.value || _hasFailedPush.value)) {
            updateSyncStatus(SyncStatus.Idle)
            _showDifferentAccountDialog.value = email
            return
        }

        if (isDifferentAccount) {
            wipeLocalDataWhenEmptyAndSynced()
            _geminiApiKey.value = ""
            userPrefs.edit()
                .remove("gemini_api_key")
                .remove("last_synced_at")
                .remove("last_full_sync_time")
                .remove("last_sync_change_count")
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

        runFullSync(uid, "Auto-merge failed")
    }

    fun signInWithGoogle(context: Context) {
        viewModelScope.launch {
            updateSyncStatus(SyncStatus.Syncing)
            val result = authManager.signInWithGoogle(context)
            result.onSuccess { user ->
                handleSuccessfulAuth(user)
            }.onFailure { e ->
                if (e is com.abutorab.teacher.hub.auth.AuthCancelledException) {
                    val lastSync = userPrefs.getLong("last_synced_at", 0L)
                    val lastChangeCount = userPrefs.getInt("last_sync_change_count", -1)
                    _syncStatus.value = when {
                        _hasFailedPush.value || _hasUnsyncedChanges.value -> SyncStatus.Idle
                        lastSync > 0 -> SyncStatus.Synced(lastSync, if (lastChangeCount >= 0) lastChangeCount else null)
                        else -> SyncStatus.Idle
                    }
                } else {
                    updateSyncStatus(SyncStatus.Error(e.message ?: "Sign-in failed"))
                    android.widget.Toast.makeText(context, "Sign-in failed: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun signInWithEmail(email: String, pass: String, context: Context? = null) {
        viewModelScope.launch {
            updateSyncStatus(SyncStatus.Syncing)
            val result = authManager.signInWithEmail(email, pass)
            result.onSuccess { user ->
                handleSuccessfulAuth(user)
                context?.let { ctx ->
                    android.widget.Toast.makeText(ctx, "Welcome back, ${user.displayName ?: user.email}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }.onFailure { e ->
                val errorMsg = e.message ?: "Email sign-in failed"
                updateSyncStatus(SyncStatus.Error(errorMsg))
                context?.let { ctx ->
                    android.widget.Toast.makeText(ctx, errorMsg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun signUpWithEmail(email: String, pass: String, name: String, context: Context? = null) {
        viewModelScope.launch {
            updateSyncStatus(SyncStatus.Syncing)
            val result = authManager.signUpWithEmail(email, pass, name)
            result.onSuccess { user ->
                handleSuccessfulAuth(user)
                context?.let { ctx ->
                    android.widget.Toast.makeText(ctx, "Account created successfully", android.widget.Toast.LENGTH_SHORT).show()
                }
            }.onFailure { e ->
                val errorMsg = e.message ?: "Registration failed"
                updateSyncStatus(SyncStatus.Error(errorMsg))
                context?.let { ctx ->
                    android.widget.Toast.makeText(ctx, errorMsg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private suspend fun wipeLocalDataWhenEmptyAndSynced() {
        if (!syncManager.hasLocalData() && !_hasUnsyncedChanges.value && !_hasFailedPush.value) {
            repository.clearAllDataGlobal()
            repository.ensurePredefinedSubjectsExist()
        }
    }

    fun requestSignOutAndClearData() {
        viewModelScope.launch {
            _wipeCheckState.value = WipeCheckState.UploadingBeforeWipe(PendingWipeAction.SIGN_OUT_AND_CLEAR)
            val uid = authManager.getCurrentUser()?.uid
            val uploadOk = if (uid != null) {
                runFullSync(uid, "Upload failed").isSuccess
            } else {
                false
            }
            if (!uploadOk || _hasUnsyncedChanges.value || _hasFailedPush.value) {
                _wipeCheckState.value = WipeCheckState.BlockedUnsynced(
                    "Some changes are not uploaded yet. Connect to the internet, tap Sync Now, then try again."
                )
            } else {
                val studentCount = repository.allStudentsGlobal.first().size
                val markCount = repository.allMarksGlobal.first().size
                _wipeCheckState.value = WipeCheckState.ReadyToConfirm(
                    action = PendingWipeAction.SIGN_OUT_AND_CLEAR,
                    studentCount = studentCount,
                    markCount = markCount
                )
            }
        }
    }

    fun requestSwitchAccountAndClear() {
        val user = authManager.getCurrentUser() ?: run {
            _showDifferentAccountDialog.value = null
            return
        }
        viewModelScope.launch {
            _wipeCheckState.value = WipeCheckState.UploadingBeforeWipe(PendingWipeAction.SWITCH_ACCOUNT_AND_CLEAR)
            val lastUid = userPrefs.getString("last_signed_in_uid", null)
            val uploadOk = if (lastUid == null || lastUid == user.uid) {
                runFullSync(user.uid, "Upload failed").isSuccess
            } else {
                // Local records belong to a previous account; only proceed if already fully synced
                !_hasUnsyncedChanges.value && !_hasFailedPush.value
            }

            if (!uploadOk || _hasUnsyncedChanges.value || _hasFailedPush.value) {
                _wipeCheckState.value = WipeCheckState.BlockedUnsynced(
                    "Some changes are not uploaded yet. Connect to the internet, tap Sync Now, then try again."
                )
            } else {
                val studentCount = repository.allStudentsGlobal.first().size
                val markCount = repository.allMarksGlobal.first().size
                _wipeCheckState.value = WipeCheckState.ReadyToConfirm(
                    action = PendingWipeAction.SWITCH_ACCOUNT_AND_CLEAR,
                    studentCount = studentCount,
                    markCount = markCount
                )
            }
        }
    }

    fun confirmVerifiedWipe(context: Context) {
        val ready = _wipeCheckState.value as? WipeCheckState.ReadyToConfirm ?: return
        viewModelScope.launch {
            if (_hasUnsyncedChanges.value || _hasFailedPush.value) {
                _wipeCheckState.value = WipeCheckState.BlockedUnsynced(
                    "Some changes are not uploaded yet. Connect to the internet, tap Sync Now, then try again."
                )
                return@launch
            }

            when (ready.action) {
                PendingWipeAction.SIGN_OUT_AND_CLEAR -> {
                    activePushJobs.values.forEach { it.cancel() }
                    activePushJobs.clear()
                    authManager.signOut(context)
                    repository.clearAllDataGlobal()
                    repository.ensurePredefinedSubjectsExist()
                    _geminiApiKey.value = ""
                    _teacherName.value = "Abu Torab High School Teacher"
                    _schoolName.value = "Abu Torab High School"
                    _userEmail.value = "teacher@abutorab.edu.bd"
                    userPrefs.edit()
                        .putBoolean("is_logged_in", false)
                        .remove("last_synced_at")
                        .remove("last_full_sync_time")
                        .remove("last_sync_change_count")
                        .remove("last_signed_in_uid")
                        .remove("gemini_api_key")
                        .putString("teacher_name", "Abu Torab High School Teacher")
                        .putString("school_name", "Abu Torab High School")
                        .putString("user_email", "teacher@abutorab.edu.bd")
                        .apply()
                    _isLoggedIn.value = false
                    updateSyncStatus(SyncStatus.Idle)
                    _wipeCheckState.value = WipeCheckState.Idle
                }
                PendingWipeAction.SWITCH_ACCOUNT_AND_CLEAR -> {
                    val user = authManager.getCurrentUser() ?: run {
                        _wipeCheckState.value = WipeCheckState.Idle
                        _showDifferentAccountDialog.value = null
                        return@launch
                    }
                    activePushJobs.values.forEach { it.cancel() }
                    activePushJobs.clear()
                    repository.clearAllDataGlobal()
                    repository.ensurePredefinedSubjectsExist()
                    _geminiApiKey.value = ""

                    val email = user.email ?: ""
                    val name = user.displayName?.ifBlank { "Senior Teacher" } ?: "Senior Teacher"
                    val uid = user.uid

                    userPrefs.edit()
                        .putBoolean("is_logged_in", true)
                        .putString("user_email", email)
                        .putString("teacher_name", name)
                        .putString("last_signed_in_uid", uid)
                        .remove("gemini_api_key")
                        .remove("last_synced_at")
                        .remove("last_full_sync_time")
                        .remove("last_sync_change_count")
                        .apply()

                    _isLoggedIn.value = true
                    _userEmail.value = email
                    _teacherName.value = name
                    _showDifferentAccountDialog.value = null
                    _wipeCheckState.value = WipeCheckState.Idle

                    runFullSync(uid, "Cloud sync failed")
                }
            }
        }
    }

    fun dismissWipeCheck() {
        _wipeCheckState.value = WipeCheckState.Idle
    }

    fun confirmSwitchAccountAndClearLocal() {
        requestSwitchAccountAndClear()
    }

    fun cancelSwitchAccount(context: Context) {
        viewModelScope.launch {
            authManager.signOut(context)
            userPrefs.edit().putBoolean("is_logged_in", false).apply()
            _isLoggedIn.value = false
            updateSyncStatus(SyncStatus.Idle)
            _showDifferentAccountDialog.value = null
            _wipeCheckState.value = WipeCheckState.Idle
        }
    }

    fun triggerManualSync() {
        val user = authManager.getCurrentUser() ?: return
        viewModelScope.launch {
            runFullSync(user.uid, "Sync failed")
        }
    }

    fun resolveSyncConflict(keepLocal: Boolean) {
        triggerManualSync()
        _showSyncConflictDialog.value = false
    }

    fun dismissSyncConflict() {
        _showSyncConflictDialog.value = false
    }

    fun signOut(context: Context? = null, clearDeviceData: Boolean = false) {
        if (clearDeviceData) {
            requestSignOutAndClearData()
            return
        }
        viewModelScope.launch {
            activePushJobs.values.forEach { it.cancel() }
            activePushJobs.clear()
            val currentUid = authManager.getCurrentUser()?.uid ?: userPrefs.getString("last_signed_in_uid", null)
            if (context != null) {
                authManager.signOut(context)
            }
            val editor = userPrefs.edit().putBoolean("is_logged_in", false)
            if (currentUid != null) {
                editor.putString("last_signed_in_uid", currentUid)
            }
            editor.apply()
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
    val allMarks = combine(_selectedTerm, ardhoMarks, barshikMarks) { term, ardhoList, barshikList ->
        Triple(term, ardhoList, barshikList)
    }.flatMapLatest { (term, ardhoList, barshikList) ->
        if (term == "SOMONNITO") {
            flowOf(emptyList())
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

                if (isDifferent && (hasLocal || _hasUnsyncedChanges.value || _hasFailedPush.value)) {
                    _showDifferentAccountDialog.value = currentUser.email ?: ""
                    updateSyncStatus(SyncStatus.Idle)
                } else {
                    if (isDifferent) {
                        wipeLocalDataWhenEmptyAndSynced()
                        _geminiApiKey.value = ""
                        userPrefs.edit()
                            .remove("gemini_api_key")
                            .remove("last_synced_at")
                            .remove("last_full_sync_time")
                            .remove("last_sync_change_count")
                            .apply()
                    }
                    userPrefs.edit().putString("last_signed_in_uid", uid).apply()
                    val lastFullSyncTime = userPrefs.getLong("last_full_sync_time", 0L)
                    val twelveHoursMs = 12L * 60L * 60L * 1000L
                    if (System.currentTimeMillis() - lastFullSyncTime >= twelveHoursMs) {
                        runFullSync(uid, "Startup sync failed")
                    }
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
            val student = StudentEntity(
                rollNumber = rollNumber,
                name = name,
                year = _selectedYearInt.value,
                updatedAt = System.currentTimeMillis()
            )
            withContext(NonCancellable) {
                repository.insertStudent(student)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync student") {
                    syncManager.pushSingleChange(uid, "students", "${student.year}_${student.rollNumber}", student)
                }
            }
        }
    }

    fun importStudentsFromCsv(csvData: String) {
        viewModelScope.launch {
            val lines = csvData.lines()
            val studentsToImport = mutableListOf<StudentEntity>()
            val currentYear = _selectedYearInt.value
            val now = System.currentTimeMillis()
            for (line in lines) {
                if (line.isBlank()) continue
                val parts = line.split(",")
                if (parts.size >= 2) {
                    val roll = parts[0].trim().toIntOrNull()
                    val name = parts[1].trim()
                    if (roll != null && name.isNotBlank()) {
                        studentsToImport.add(
                            StudentEntity(
                                rollNumber = roll,
                                name = name,
                                year = currentYear,
                                updatedAt = now
                            )
                        )
                    }
                }
            }
            if (studentsToImport.isNotEmpty()) {
                withContext(NonCancellable) {
                    repository.insertStudents(studentsToImport)
                }
                authManager.getCurrentUser()?.uid?.let { uid ->
                    markUnsyncedChanges()
                    runSinglePush("CSV import sync failed") {
                        syncManager.pushStudentsOnly(uid, studentsToImport)
                    }
                }
            }
        }
    }

    fun updateStudent(student: StudentEntity) {
        viewModelScope.launch {
            val updatedStudent = student.copy(updatedAt = System.currentTimeMillis())
            withContext(NonCancellable) {
                repository.updateStudent(updatedStudent)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync student update") {
                    syncManager.pushSingleChange(
                        uid,
                        "students",
                        "${updatedStudent.year}_${updatedStudent.rollNumber}",
                        updatedStudent
                    )
                }
            }
        }
    }

    fun deleteStudent(student: StudentEntity) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            withContext(NonCancellable) {
                repository.deleteStudent(student, now)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync student deletion") {
                    syncManager.deleteStudentAndMarks(uid, student.year, student.rollNumber, now)
                }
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
                maxPractical = maxPractical,
                updatedAt = System.currentTimeMillis()
            )
            withContext(NonCancellable) {
                repository.insertSubject(subject)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync subject") {
                    syncManager.pushSingleChange(uid, "subjects", subject.id, subject)
                }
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
            val now = System.currentTimeMillis()
            val id = "sub_$now"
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
                maxPractical = maxPractical,
                updatedAt = now
            )
            withContext(NonCancellable) {
                repository.insertSubject(subject)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync subject") {
                    syncManager.pushSingleChange(uid, "subjects", subject.id, subject)
                }
            }
        }
    }

    fun updateSubject(subject: SubjectEntity) {
        viewModelScope.launch {
            val updatedSubject = subject.copy(updatedAt = System.currentTimeMillis())
            withContext(NonCancellable) {
                repository.updateSubject(updatedSubject)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync subject update") {
                    syncManager.pushSingleChange(uid, "subjects", updatedSubject.id, updatedSubject)
                }
            }
        }
    }

    fun deleteSubject(subject: SubjectEntity, replaceWithId: String? = null) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            withContext(NonCancellable) {
                repository.deleteSubjectAndTransferMarks(subject, replaceWithId, now)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync subject deletion") {
                    syncManager.syncSubjectDeletionOrTransfer(uid, subject.id, replaceWithId, now)
                }
            }
        }
    }

    fun resetAllSubjectsToDefault() {
        viewModelScope.launch {
            val subjects = withContext(NonCancellable) {
                repository.ensurePredefinedSubjectsExist()
                repository.allSubjects.first()
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Reset subjects sync failed") {
                    syncManager.pushSubjectsOnly(uid, subjects)
                }
            }
        }
    }

    fun loadPredefinedSubjects() {
        viewModelScope.launch {
            val subjects = withContext(NonCancellable) {
                repository.ensurePredefinedSubjectsExist()
                repository.allSubjects.first()
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Load predefined subjects sync failed") {
                    syncManager.pushSubjectsOnly(uid, subjects)
                }
            }
        }
    }

    fun setAllSubjectsFullWritten() {
        viewModelScope.launch {
            val updatedSubjects = withContext(NonCancellable) {
                repository.setAllSubjectsFullWritten()
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Set all full written sync failed") {
                    syncManager.pushSubjectsOnly(uid, updatedSubjects)
                }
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
        if (authManager.getCurrentUser() != null) {
            markUnsyncedChanges()
        }

        activePushJobs[jobKey] = viewModelScope.launch {
            val now = System.currentTimeMillis()
            withContext(NonCancellable) {
                repository.saveMark(rollNumber, subjectId, mcq, written, practical, year, term, now)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                val mark = MarkEntity(
                    rollNumber = rollNumber,
                    subjectId = subjectId,
                    year = year,
                    term = term,
                    mcq = mcq,
                    written = written,
                    practical = practical,
                    updatedAt = now
                )
                runSinglePush("Failed to sync mark") {
                    syncManager.pushSingleChange(uid, "marks", jobKey, mark)
                }
            }
            activePushJobs.remove(jobKey)
        }
    }

    fun deleteMark(mark: MarkEntity) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            withContext(NonCancellable) {
                repository.deleteMark(mark, now)
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync mark deletion") {
                    syncManager.deleteMark(uid, mark, now)
                }
            }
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
                finalGpa = calculateTruncatedGpa(totalPoints, normalSubjectCount)

                finalGrade = when {
                    finalGpa >= 5.0 -> "A+"
                    finalGpa >= 4.0 -> "A"
                    finalGpa >= 3.5 -> "A-"
                    finalGpa >= 3.0 -> "B"
                    finalGpa >= 2.0 -> "C"
                    finalGpa >= 1.0 -> "D"
                    else -> "F"
                }
            }

            TabulationRow(
                student = student,
                results = results,
                totalMarks = totalMarks,
                finalGpa = finalGpa,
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

internal fun calculateTruncatedGpa(totalPoints: Double, normalSubjectCount: Int): Double {
    if (normalSubjectCount <= 0) return 0.0
    val twicePoints = (totalPoints * 2).roundToInt()
    val hundredths = (twicePoints * 50) / normalSubjectCount
    val finalGpa = hundredths / 100.0
    return if (finalGpa > 5.0) 5.0 else finalGpa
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
