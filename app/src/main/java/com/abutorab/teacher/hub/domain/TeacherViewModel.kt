package com.abutorab.teacher.hub.domain

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.abutorab.teacher.hub.auth.AuthManager
import com.abutorab.teacher.hub.data.AppRepository
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.data.TeacherDatabase
import com.abutorab.teacher.hub.data.TombstoneUtils
import com.abutorab.teacher.hub.sync.BackupFormat
import com.abutorab.teacher.hub.sync.SyncManager
import com.abutorab.teacher.hub.sync.SyncMergeEngine
import com.abutorab.teacher.hub.sync.SyncStatus
import com.abutorab.teacher.hub.sync.TeacherBackup
import com.abutorab.teacher.hub.sync.isClockSuspicious
import com.abutorab.teacher.hub.sync.isOfflineOrTimeout
import com.abutorab.teacher.hub.sync.shouldAutoRetry
import com.abutorab.teacher.hub.sync.shouldForceFullSync
import com.abutorab.teacher.hub.util.ThemePreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

    private val userPrefs = application.getSharedPreferences("teacher_hub_prefs", Context.MODE_PRIVATE)
    val authManager = AuthManager()

    private val _ardhoPercent = MutableStateFlow(DEFAULT_ARDHO_PERCENT)
    val ardhoPercent = _ardhoPercent.asStateFlow()

    val syncManager = SyncManager(repository)

    private val syncMutex = Mutex()
    private val autoRetryLock = Any()

    @Volatile
    private var lastAutoRetryAttemptMs: Long = 0L

    private val connectivityManager: ConnectivityManager? =
        application.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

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

    private val _showClockWarning = MutableStateFlow(false)
    val showClockWarning: StateFlow<Boolean> = _showClockWarning.asStateFlow()

    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    private val _lastBackupAt = MutableStateFlow(userPrefs.getLong("last_backup_at", 0L))
    val lastBackupAt: StateFlow<Long> = _lastBackupAt.asStateFlow()

    private val _pendingBackupRestore = MutableStateFlow<TeacherBackup?>(null)
    val pendingBackupRestore: StateFlow<TeacherBackup?> = _pendingBackupRestore.asStateFlow()

    private suspend inline fun <T> runLocalDbCall(crossinline block: suspend () -> T): T? {
        return try {
            withContext(NonCancellable) {
                block()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SQLiteConstraintException) {
            _userMessages.tryEmit("That student no longer exists.")
            null
        } catch (e: Exception) {
            Log.e("TeacherViewModel", "Database error: ${e::class.java.simpleName}")
            _userMessages.tryEmit("Could not save. Please try again.")
            null
        }
    }

    fun dismissClockWarning() {
        _showClockWarning.value = false
    }

    private suspend fun checkDeviceClock(extraNewestTimeSeen: Long = 0L) {
        val newestLocal = syncManager.getLocalNewestTimestamp()
        val newest = maxOf(newestLocal, extraNewestTimeSeen)
        _showClockWarning.value = isClockSuspicious(System.currentTimeMillis(), newest)
    }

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

    // Cleared only after a full or incremental sync completely succeeds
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

    private fun hasSyncCursor(): Boolean =
        userPrefs.contains("pull_cursor") && userPrefs.contains("last_push_time")

    private fun canRunIncrementalSync(): Boolean {
        if (!hasSyncCursor()) return false
        val lastPushTimeMs = userPrefs.getLong("last_push_time", 0L)
        val pullCursorMs = userPrefs.getLong("pull_cursor", 0L)
        if (shouldForceFullSync(lastPushTimeMs, pullCursorMs, System.currentTimeMillis())) {
            userPrefs.edit()
                .remove("pull_cursor")
                .remove("last_push_time")
                .apply()
            return false
        }
        return true
    }

    private suspend fun runFullSync(uid: String, failureFallback: String = "Sync failed"): Result<Unit> =
        syncMutex.withLock {
            updateSyncStatus(SyncStatus.Syncing)
            val syncStartTime = System.currentTimeMillis()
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
                    userPrefs.edit()
                        .putLong("last_full_sync_time", now)
                        .putLong("pull_cursor", syncManager.lastFullSyncMergedNewestTime)
                        .putLong("last_push_time", syncStartTime)
                        .apply()
                    clearFailedPush()
                    clearUnsyncedChanges()
                    updateSyncStatus(SyncStatus.Synced(now, changeCount, syncManager.lastSyncParseFailures))
                    checkDeviceClock(syncManager.lastSyncNewestTimeSeen)
                },
                onFailure = { e ->
                    updateSyncStatus(failureStatusFromError(e, failureFallback))
                }
            )
            result.map { }
        }

    private suspend fun runIncrementalSync(uid: String, failureFallback: String = "Sync failed"): Result<Unit> =
        syncMutex.withLock {
            updateSyncStatus(SyncStatus.Syncing)
            val pullCursor = userPrefs.getLong("pull_cursor", 0L)
            val lastPushTime = userPrefs.getLong("last_push_time", 0L)
            val result = try {
                withTimeout(180_000L) {
                    syncManager.incrementalSync(uid, pullCursor, lastPushTime)
                }
            } catch (e: TimeoutCancellationException) {
                Result.failure(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            result.fold(
                onSuccess = { outcome ->
                    val now = System.currentTimeMillis()
                    userPrefs.edit()
                        .putLong("last_full_sync_time", now)
                        .putLong("pull_cursor", outcome.newPullCursor)
                        .putLong("last_push_time", outcome.syncStartTime)
                        .apply()
                    clearFailedPush()
                    clearUnsyncedChanges()
                    updateSyncStatus(SyncStatus.Synced(now, outcome.changeCount, outcome.parseFailureCount))
                    checkDeviceClock(outcome.newestTimeSeen)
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
                .remove("pull_cursor")
                .remove("last_push_time")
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
                if (canRunIncrementalSync()) {
                    runIncrementalSync(uid, "Upload failed").isSuccess
                } else {
                    runFullSync(uid, "Upload failed").isSuccess
                }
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
                if (canRunIncrementalSync()) {
                    runIncrementalSync(user.uid, "Upload failed").isSuccess
                } else {
                    runFullSync(user.uid, "Upload failed").isSuccess
                }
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
                        .remove("pull_cursor")
                        .remove("last_push_time")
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
                        .remove("pull_cursor")
                        .remove("last_push_time")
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
            if (canRunIncrementalSync()) {
                runIncrementalSync(user.uid, "Sync failed")
            } else {
                runFullSync(user.uid, "Sync failed")
            }
        }
    }

    fun retryFailedSyncIfNeeded() {
        authManager.getCurrentUser() ?: return
        val nowMs = System.currentTimeMillis()
        val shouldRetry = synchronized(autoRetryLock) {
            val syncRunning = syncMutex.isLocked || _syncStatus.value is SyncStatus.Syncing
            val canRetry = shouldAutoRetry(
                hasFailedPush = _hasFailedPush.value,
                isLoggedIn = _isLoggedIn.value,
                syncRunning = syncRunning,
                lastAttemptMs = lastAutoRetryAttemptMs,
                nowMs = nowMs
            )
            if (canRetry) {
                lastAutoRetryAttemptMs = nowMs
            }
            canRetry
        }
        if (shouldRetry) {
            triggerManualSync()
        }
    }

    private fun registerNetworkCallback() {
        val cm = connectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                retryFailedSyncIfNeeded()
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (_: Exception) {
            networkCallback = null
        }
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

    fun exportBackupToUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            try {
                val (exportedAt, studentCount, markCount, subjectCount) = withContext(Dispatchers.IO) {
                    val subjects = repository.allSubjects.first()
                    val students = repository.allStudentsGlobal.first()
                    val marks = repository.allMarksGlobal.first()
                    val tombstones = repository.getAllDeletedRecordsOnce()
                    val now = System.currentTimeMillis()
                    val json = BackupFormat.exportToJson(
                        subjects = subjects,
                        students = students,
                        marks = marks,
                        tombstones = tombstones,
                        exportedAt = now
                    )
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open backup destination.")
                    stream.bufferedWriter().use { writer ->
                        writer.write(json)
                    }
                    listOf(now, students.size.toLong(), marks.size.toLong(), subjects.size.toLong())
                }
                userPrefs.edit().putLong("last_backup_at", exportedAt).apply()
                _lastBackupAt.value = exportedAt
                _userMessages.tryEmit(
                    "Backup saved: $studentCount students, $markCount marks, $subjectCount subjects."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("TeacherViewModel", "Backup export failed: ${e::class.java.simpleName}")
                _userMessages.tryEmit("Could not save backup: ${e.message ?: "Write failed"}")
            }
        }
    }

    fun previewBackupFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            try {
                val backup = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Could not open selected backup file.")
                    val json = stream.bufferedReader().use { it.readText() }
                    BackupFormat.parseBackupJson(json).getOrThrow()
                }
                _pendingBackupRestore.value = backup
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("TeacherViewModel", "Backup read failed: ${e::class.java.simpleName}")
                _userMessages.tryEmit(e.message ?: "Could not read backup file.")
            }
        }
    }

    fun cancelRestoreBackup() {
        _pendingBackupRestore.value = null
    }

    fun confirmRestoreBackup() {
        val backup = _pendingBackupRestore.value ?: return
        _pendingBackupRestore.value = null
        viewModelScope.launch {
            try {
                val newestSeen = withContext(Dispatchers.IO) {
                    val localStudents = repository.allStudentsGlobal.first()
                    val localSubjects = repository.allSubjects.first()
                    val localMarks = repository.allMarksGlobal.first()
                    val localTombstones = repository.getAllDeletedRecordsOnce()

                    val merged = SyncMergeEngine.merge(
                        cloudStudentsById = backup.students.associateBy {
                            TombstoneUtils.studentKey(it.year, it.rollNumber)
                        },
                        cloudSubjectsById = backup.subjects.associateBy {
                            TombstoneUtils.subjectKey(it.id)
                        },
                        cloudMarksById = backup.marks.associateBy {
                            TombstoneUtils.markKey(it.year, it.term, it.rollNumber, it.subjectId)
                        },
                        cloudTombstonesByKey = backup.tombstones.associateBy { it.key },
                        localStudents = localStudents,
                        localSubjects = localSubjects,
                        localMarks = localMarks,
                        localTombstones = localTombstones
                    )

                    repository.replaceDeletedRecords(merged.mergedTombstones)
                    repository.replaceAllData(
                        merged.mergedSubjects,
                        merged.mergedStudents,
                        merged.mergedMarks
                    )
                    merged.newestTimeSeen
                }

                checkDeviceClock(newestSeen)
                userPrefs.edit()
                    .remove("pull_cursor")
                    .remove("last_push_time")
                    .apply()
                markUnsyncedChanges()
                _userMessages.tryEmit(
                    "Backup restored: ${backup.students.size} students, ${backup.marks.size} marks, ${backup.subjects.size} subjects."
                )
                if (authManager.getCurrentUser() != null) {
                    triggerManualSync()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("TeacherViewModel", "Backup restore failed: ${e::class.java.simpleName}")
                _userMessages.tryEmit("Could not restore backup: ${e.message ?: "Restore failed"}")
            }
        }
    }

    // --- GLOBAL SCOPE STATE ---
    private val defaultYear = currentCalendarYear()
    private val savedYearInPrefs: Int? = if (userPrefs.contains("last_selected_year")) {
        userPrefs.getInt("last_selected_year", defaultYear)
    } else {
        null
    }
    private val savedTermInPrefs: String? = userPrefs.getString("last_selected_term", null)?.takeIf { it.isNotBlank() }

    private val _selectedYearInt = MutableStateFlow(savedYearInPrefs ?: defaultYear)
    val selectedYear: StateFlow<String> = _selectedYearInt.map { it.toString() }.stateIn(
        viewModelScope,
        SharingStarted.Lazily,
        (_selectedYearInt.value).toString()
    )
    val selectedYearInt: StateFlow<Int> = _selectedYearInt.asStateFlow()

    private val _selectedTerm = MutableStateFlow(savedTermInPrefs ?: "ARDHOBARSHIK")
    val selectedTerm: StateFlow<String> = _selectedTerm.asStateFlow()

    private val _rememberedSession = MutableStateFlow(
        if (savedYearInPrefs != null && savedTermInPrefs != null) savedYearInPrefs to savedTermInPrefs else null
    )
    val rememberedSession: StateFlow<Pair<Int, String>?> = _rememberedSession.asStateFlow()

    val availableYears: StateFlow<List<Int>> = repository.allStudentsGlobal
        .map { students ->
            buildAvailableYears(
                currentYear = currentCalendarYear(),
                studentYears = students.map { it.year }
            )
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, buildAvailableYears())

    private fun persistSelectedSession(year: Int, term: String) {
        userPrefs.edit()
            .putInt("last_selected_year", year)
            .putString("last_selected_term", term)
            .apply()
        _rememberedSession.value = year to term
    }

    fun selectYear(year: String) {
        val parsed = year.toIntOrNull() ?: currentCalendarYear()
        _selectedYearInt.value = parsed
        persistSelectedSession(parsed, _selectedTerm.value)
    }

    fun selectYear(year: Int) {
        _selectedYearInt.value = year
        persistSelectedSession(year, _selectedTerm.value)
    }

    fun selectTerm(term: String) {
        _selectedTerm.value = term
        persistSelectedSession(_selectedYearInt.value, term)
    }

    fun setYearAndTerm(year: Int, term: String) {
        _selectedYearInt.value = year
        _selectedTerm.value = term
        persistSelectedSession(year, term)
    }

    // Global
    val allSubjects = repository.allSubjects.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val allMarksGlobal = repository.allMarksGlobal.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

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
        registerNetworkCallback()
        viewModelScope.launch {
            repository.createInitialDataIfEmpty()
            repository.ensurePredefinedSubjectsExist()
            checkDeviceClock()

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
                            .remove("pull_cursor")
                            .remove("last_push_time")
                            .apply()
                    }
                    userPrefs.edit().putString("last_signed_in_uid", uid).apply()
                    val lastFullSyncTime = userPrefs.getLong("last_full_sync_time", 0L)
                    val twelveHoursMs = 12L * 60L * 60L * 1000L
                    if (System.currentTimeMillis() - lastFullSyncTime >= twelveHoursMs) {
                        if (canRunIncrementalSync()) {
                            runIncrementalSync(uid, "Startup sync failed")
                        } else {
                            runFullSync(uid, "Startup sync failed")
                        }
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
            runLocalDbCall {
                repository.insertStudent(student)
            } ?: return@launch
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync student") {
                    syncManager.pushSingleChange(uid, "students", "${student.year}_${student.rollNumber}", student)
                }
            }
        }
    }

    suspend fun importStudents(rows: List<ParsedStudentRow>): Boolean {
        if (rows.isEmpty()) return false
        val currentYear = _selectedYearInt.value
        val now = System.currentTimeMillis()
        val studentsToImport = rows.map { parsed ->
            StudentEntity(
                rollNumber = parsed.roll,
                name = parsed.name,
                year = currentYear,
                updatedAt = now
            )
        }
        runLocalDbCall {
            repository.insertStudents(studentsToImport)
        } ?: return false

        authManager.getCurrentUser()?.uid?.let { uid ->
            markUnsyncedChanges()
            viewModelScope.launch {
                runSinglePush("CSV import sync failed") {
                    syncManager.pushStudentsOnly(uid, studentsToImport)
                }
            }
        }
        return true
    }

    fun updateStudent(student: StudentEntity) {
        viewModelScope.launch {
            val updatedStudent = student.copy(updatedAt = System.currentTimeMillis())
            runLocalDbCall {
                repository.updateStudent(updatedStudent)
            } ?: return@launch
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

    fun changeStudentRoll(oldRoll: Int, newRoll: Int, year: Int, newName: String) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val result = runLocalDbCall {
                repository.changeRoll(oldRoll, newRoll, year, now, newName)
            } ?: return@launch

            when (result) {
                is RollChangeResult.NoOp -> return@launch
                is RollChangeResult.Error -> {
                    _userMessages.tryEmit(result.message)
                }
                is RollChangeResult.Plan -> {
                    authManager.getCurrentUser()?.uid?.let { uid ->
                        markUnsyncedChanges()
                        runSinglePush("Failed to sync roll change") {
                            syncManager.syncRollChange(uid, result)
                        }
                    }
                }
            }
        }
    }

    fun deleteStudent(student: StudentEntity) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            runLocalDbCall {
                repository.deleteStudent(student, now)
            } ?: return@launch
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
                runSinglePush("Failed to sync student deletion") {
                    syncManager.deleteStudentAndMarks(uid, student.year, student.rollNumber, now)
                }
            }
        }
    }

    fun updateSubject(subject: SubjectEntity) {
        viewModelScope.launch {
            val updatedSubject = subject.copy(updatedAt = System.currentTimeMillis())
            runLocalDbCall {
                repository.updateSubject(updatedSubject)
            } ?: return@launch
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
            runLocalDbCall {
                repository.deleteSubjectAndTransferMarks(subject, replaceWithId, now)
            } ?: return@launch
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
            val subjects = runLocalDbCall {
                repository.ensurePredefinedSubjectsExist()
                repository.allSubjects.first()
            } ?: return@launch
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
            val subjects = runLocalDbCall {
                repository.ensurePredefinedSubjectsExist()
                repository.allSubjects.first()
            } ?: return@launch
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
            val updatedSubjects = runLocalDbCall {
                repository.setAllSubjectsFullWritten()
            } ?: return@launch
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

        activePushJobs[jobKey] = viewModelScope.launch {
            val now = System.currentTimeMillis()
            val saved = runLocalDbCall {
                repository.saveMark(rollNumber, subjectId, mcq, written, practical, year, term, now)
            }
            if (saved == null) {
                activePushJobs.remove(jobKey)
                return@launch
            }
            authManager.getCurrentUser()?.uid?.let { uid ->
                markUnsyncedChanges()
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
            runLocalDbCall {
                repository.deleteMark(mark, now)
            } ?: return@launch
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
        buildTabulation(
            subjects = subjects,
            students = students,
            marks = marks,
            ardhoMarks = ardhoList,
            barshikMarks = barshikList,
            term = term,
            ardhoPercent = ardhoPct
        )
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

    override fun onCleared() {
        super.onCleared()
        networkCallback?.let { callback ->
            try {
                connectivityManager?.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
            networkCallback = null
        }
    }

    companion object {
        private const val DEFAULT_ARDHO_PERCENT = 50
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

fun currentCalendarYear(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

fun buildAvailableYears(
    currentYear: Int = currentCalendarYear(),
    studentYears: Collection<Int> = emptyList()
): List<Int> {
    val endYear = maxOf(2020, currentYear + 3)
    return ((2020..endYear) + studentYears).distinct().sorted()
}
