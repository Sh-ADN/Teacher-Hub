package com.abutorab.teacher.hub.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.domain.WipeCheckState
import com.abutorab.teacher.hub.sync.SyncStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: TeacherViewModel,
    onNavigateToYearPicker: (() -> Unit)? = null,
    onNavigateToTermPicker: (() -> Unit)? = null
) {
    val selectedTerm by viewModel.selectedTerm.collectAsStateWithLifecycle()
    val selectedYear by viewModel.selectedYear.collectAsStateWithLifecycle()
    val geminiApiKey by viewModel.geminiApiKey.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()
    val teacherName by viewModel.teacherName.collectAsStateWithLifecycle()
    val schoolName by viewModel.schoolName.collectAsStateWithLifecycle()
    val userEmail by viewModel.userEmail.collectAsStateWithLifecycle()
    val showDifferentAccountDialog by viewModel.showDifferentAccountDialog.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val hasFailedPush by viewModel.hasFailedPush.collectAsStateWithLifecycle()
    val wipeCheckState by viewModel.wipeCheckState.collectAsStateWithLifecycle()
    val lastBackupAt by viewModel.lastBackupAt.collectAsStateWithLifecycle()
    val pendingBackupRestore by viewModel.pendingBackupRestore.collectAsStateWithLifecycle()

    val uriHandler = LocalUriHandler.current
    val context = androidx.compose.ui.platform.LocalContext.current

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackupToUri(context, uri)
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.previewBackupFromUri(context, uri)
        }
    }

    var showProfileDialog by remember { mutableStateOf(false) }
    var showResetSubjectsDialog by remember { mutableStateOf(false) }
    var showSignOutDialog by remember { mutableStateOf(false) }
    var showEmailAuthDialog by remember { mutableStateOf(false) }

    val animatedSurfaceVariant by animateColorAsState(targetValue = MaterialTheme.colorScheme.surfaceVariant, animationSpec = tween(300))
    val animatedOnSurfaceVariant by animateColorAsState(targetValue = MaterialTheme.colorScheme.onSurfaceVariant, animationSpec = tween(300))
    val animatedOnSurface by animateColorAsState(targetValue = MaterialTheme.colorScheme.onSurface, animationSpec = tween(300))
    val animatedSurface by animateColorAsState(targetValue = MaterialTheme.colorScheme.surface, animationSpec = tween(300))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(animatedSurfaceVariant)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            "Settings & Setup",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = animatedOnSurfaceVariant
        )

        // 1. Google Sign-In & Teacher Identity Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = animatedSurface),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(
                            modifier = Modifier.size(44.dp).clip(CircleShape),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (isLoggedIn) Icons.Default.AccountCircle else Icons.Default.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                if (isLoggedIn) teacherName else "Teacher Account",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = animatedOnSurface
                            )
                            Text(
                                if (isLoggedIn) "$userEmail • $schoolName" else "Sign in to sync marks & reports",
                                style = MaterialTheme.typography.bodySmall,
                                color = animatedOnSurfaceVariant
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Cloud Sync Status Banner
                when (val status = syncStatus) {
                    is SyncStatus.Syncing -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Syncing changes with cloud...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    is SyncStatus.Offline -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(status.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    is SyncStatus.Error -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                            Text("Sync error: ${status.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    is SyncStatus.Synced -> {
                        if (hasFailedPush && isLoggedIn) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                Text("Unsynced local changes — tap Sync Now to upload", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        } else {
                            val baseStatusText = if (status.changeCount != null) {
                                val timeStr = android.text.format.DateFormat.format("HH:mm", status.timestamp).toString()
                                val label = if (status.changeCount == 1) "change" else "changes"
                                "Synced $timeStr - ${status.changeCount} $label"
                            } else {
                                val dateStr = android.text.format.DateFormat.format("hh:mm a, dd MMM yyyy", status.timestamp).toString()
                                "Last synced: $dateStr"
                            }
                            val statusText = if (status.parseFailureCount > 0) {
                                "$baseStatusText (${status.parseFailureCount} cloud documents could not be read)"
                            } else {
                                baseStatusText
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(statusText, style = MaterialTheme.typography.bodySmall, color = animatedOnSurfaceVariant)
                            }
                        }
                    }
                    is SyncStatus.Idle -> {
                        if (isLoggedIn) {
                            if (hasFailedPush) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                    Text("Unsynced local changes — tap Sync Now to upload", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                            } else {
                                Text("Cloud sync ready", style = MaterialTheme.typography.bodySmall, color = animatedOnSurfaceVariant)
                            }
                        }
                    }
                }

                if (isLoggedIn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = { showProfileDialog = true }) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Edit Profile")
                        }
                        TextButton(
                            onClick = { showSignOutDialog = true },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sign Out")
                        }
                    }
                    Button(
                        onClick = { viewModel.triggerManualSync() },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sync Now")
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { viewModel.signInWithGoogle(context) },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Sign In with Google")
                        }
                        OutlinedButton(
                            onClick = { showEmailAuthDialog = true },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Sign In with Email & Password")
                        }
                    }
                }
            }
        }

        // 2. Theme & Display (Light / Dark Mode Toggle)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = animatedSurface),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Appearance & Theme",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = animatedOnSurface
                )
                Text(
                    "Choose between Light, Dark, or System theme mode",
                    style = MaterialTheme.typography.bodySmall,
                    color = animatedOnSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = themeMode == "system",
                        onClick = { viewModel.setThemeMode("system") },
                        leadingIcon = { Icon(Icons.Default.BrightnessAuto, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text("System") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = themeMode == "light",
                        onClick = { viewModel.setThemeMode("light") },
                        leadingIcon = { Icon(Icons.Default.LightMode, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text("Light") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = themeMode == "dark",
                        onClick = { viewModel.setThemeMode("dark") },
                        leadingIcon = { Icon(Icons.Default.DarkMode, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text("Dark") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 3. Academic Session (Term & Year)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = animatedSurface),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Academic Session",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = animatedOnSurface
                )

                Text("Academic Term", style = MaterialTheme.typography.labelMedium, color = animatedOnSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val terms = listOf(
                        "ARDHOBARSHIK" to "অর্ধবার্ষিক",
                        "BARSHIK" to "বার্ষিক",
                        "SOMONNITO" to "সমন্বিত"
                    )
                    terms.forEach { (key, label) ->
                        FilterChip(
                            selected = selectedTerm == key,
                            onClick = { viewModel.selectTerm(key) },
                            label = { Text(label) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Academic Year", style = MaterialTheme.typography.titleSmall, color = animatedOnSurface)
                        Text(selectedYear, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    if (onNavigateToYearPicker != null) {
                        OutlinedButton(onClick = onNavigateToYearPicker) {
                            Text("Change Year")
                        }
                    }
                }
            }
        }

        // 4. Fixed Subjects & Curriculum Setup
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = animatedSurface),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Curriculum & Fixed Subjects",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = animatedOnSurface
                        )
                        Text(
                            "Restore standard NCTB secondary subjects (Bangla, English, Math, Science, ICT, Agriculture)",
                            style = MaterialTheme.typography.bodySmall,
                            color = animatedOnSurfaceVariant
                        )
                    }
                }

                Button(
                    onClick = { showResetSubjectsDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.School, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Load Fixed NCTB Subjects")
                }
            }
        }

        // 5. AI Scanner Configuration
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = animatedSurface),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "AI Marksheet Scanner",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = animatedOnSurface
                )

                var apiKeyInput by remember(geminiApiKey) { mutableStateOf(geminiApiKey) }
                var isEditingKey by remember { mutableStateOf(false) }

                if (isEditingKey) {
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("Gemini API Key") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { isEditingKey = false; apiKeyInput = geminiApiKey }) {
                            Text("Cancel")
                        }
                        Button(onClick = {
                            viewModel.saveGeminiApiKey(apiKeyInput.trim())
                            isEditingKey = false
                        }) {
                            Text("Save")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Gemini API Key", style = MaterialTheme.typography.bodyLarge, color = animatedOnSurface)
                            if (geminiApiKey.isEmpty()) {
                                Text("Not configured (Tap to configure)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            } else {
                                Text("••••••••••••••••", style = MaterialTheme.typography.bodySmall, color = animatedOnSurfaceVariant)
                            }
                        }
                        Button(onClick = { isEditingKey = true }) {
                            Text(if (geminiApiKey.isEmpty()) "Set Key" else "Update")
                        }
                    }
                    Text(
                        "Enables instant optical character recognition for paper marksheets and handwritten score sheets.",
                        style = MaterialTheme.typography.bodySmall,
                        color = animatedOnSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    
                    TextButton(
                        onClick = {
                            try {
                                uriHandler.openUri("https://aistudio.google.com/app/apikey")
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(context, "No web browser found to open link.", android.widget.Toast.LENGTH_LONG).show()
                            }
                        },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text("Get a free Gemini API Key")
                    }
                }
            }
        }

        // 6. Backup & Restore
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = animatedSurface),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Backup & Restore",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = animatedOnSurface
                )
                Text(
                    "Save all students, subjects, and marks to a local JSON file you can keep anywhere, or restore from one later.",
                    style = MaterialTheme.typography.bodySmall,
                    color = animatedOnSurfaceVariant
                )
                val lastBackupLabel = if (lastBackupAt > 0L) {
                    val dateStr = android.text.format.DateFormat.format("dd MMM yyyy, hh:mm a", lastBackupAt).toString()
                    "Last backup: $dateStr"
                } else {
                    "Last backup: Never"
                }
                Text(
                    text = lastBackupLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = animatedOnSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val dateStamp = android.text.format.DateFormat.format("yyyy-MM-dd", System.currentTimeMillis()).toString()
                            createBackupLauncher.launch("TeacherHub-backup-$dateStamp.json")
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save backup")
                    }
                    OutlinedButton(
                        onClick = {
                            openBackupLauncher.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore backup")
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }

    pendingBackupRestore?.let { backup ->
        val dateStr = if (backup.exportedAt > 0L) {
            android.text.format.DateFormat.format("dd MMM yyyy, hh:mm a", backup.exportedAt).toString()
        } else {
            "unknown date"
        }
        AlertDialog(
            onDismissRequest = { viewModel.cancelRestoreBackup() },
            title = { Text("Restore Backup?") },
            text = {
                Text(
                    "Backup from $dateStr: ${backup.students.size} students, ${backup.marks.size} marks, ${backup.subjects.size} subjects. " +
                        "Restoring adds missing records and replaces records that are older than the backup. Nothing is deleted."
                )
            },
            confirmButton = {
                Button(onClick = { viewModel.confirmRestoreBackup() }) {
                    Text("Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelRestoreBackup() }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Edit Profile Dialog
    if (showProfileDialog) {
        var nameInput by remember(teacherName) { mutableStateOf(teacherName) }
        var schoolInput by remember(schoolName) { mutableStateOf(schoolName) }

        AlertDialog(
            onDismissRequest = { showProfileDialog = false },
            title = { Text("Teacher Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Teacher Name") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = schoolInput,
                        onValueChange = { schoolInput = it },
                        label = { Text("School Name") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateTeacherProfile(nameInput.trim(), schoolInput.trim())
                    showProfileDialog = false
                }) {
                    Text("Save Changes")
                }
            },
            dismissButton = {
                TextButton(onClick = { showProfileDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Restore subjects dialog
    if (showResetSubjectsDialog) {
        AlertDialog(
            onDismissRequest = { showResetSubjectsDialog = false },
            title = { Text("Load Standard NCTB Subjects?") },
            text = { Text("This will configure Bangladesh National Curriculum standard subjects (Bangla 1st/2nd, English 1st/2nd, Math, Religion, BGS, Science, ICT, Agriculture) with default mark distribution.") },
            confirmButton = {
                Button(onClick = {
                    viewModel.resetAllSubjectsToDefault()
                    showResetSubjectsDialog = false
                }) {
                    Text("Load Subjects")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetSubjectsDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showEmailAuthDialog) {
        var isSignUpMode by remember { mutableStateOf(false) }
        var emailInput by remember { mutableStateOf("") }
        var passwordInput by remember { mutableStateOf("") }
        var nameInput by remember { mutableStateOf("") }
        var passwordVisible by remember { mutableStateOf(false) }
        var errorMessage by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showEmailAuthDialog = false },
            icon = { Icon(Icons.Default.Email, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(if (isSignUpMode) "Create Teacher Account" else "Sign In with Email") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !isSignUpMode,
                            onClick = {
                                isSignUpMode = false
                                errorMessage = null
                            },
                            label = { Text("Log In") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = isSignUpMode,
                            onClick = {
                                isSignUpMode = true
                                errorMessage = null
                            },
                            label = { Text("Create Account") },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (isSignUpMode) {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it; errorMessage = null },
                            label = { Text("Teacher Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = { emailInput = it; errorMessage = null },
                        label = { Text("Email Address") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it; errorMessage = null },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (passwordVisible) "Hide password" else "Show password"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (errorMessage != null) {
                        Text(
                            text = errorMessage!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmedEmail = emailInput.trim()
                        val trimmedName = nameInput.trim()
                        when {
                            isSignUpMode && trimmedName.isBlank() -> {
                                errorMessage = "Please enter your name."
                            }
                            !android.util.Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches() -> {
                                errorMessage = "Please enter a valid email address."
                            }
                            passwordInput.length < 6 -> {
                                errorMessage = "Password must be at least 6 characters."
                            }
                            else -> {
                                if (isSignUpMode) {
                                    viewModel.signUpWithEmail(trimmedEmail, passwordInput, trimmedName, context)
                                } else {
                                    viewModel.signInWithEmail(trimmedEmail, passwordInput, context)
                                }
                                showEmailAuthDialog = false
                            }
                        }
                    }
                ) {
                    Text(if (isSignUpMode) "Create Account" else "Sign In")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmailAuthDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text("Sign Out") },
            text = {
                Text("Choose whether to keep offline data on this device or clear all local records before signing out.")
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.signOut(context, clearDeviceData = false)
                            showSignOutDialog = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Sign Out (Keep Offline Data)")
                    }
                    OutlinedButton(
                        onClick = {
                            showSignOutDialog = false
                            viewModel.requestSignOutAndClearData()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Sign Out & Clear Device Data")
                    }
                    TextButton(
                        onClick = { showSignOutDialog = false },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cancel")
                    }
                }
            },
            dismissButton = null
        )
    }

    if (showDifferentAccountDialog != null && wipeCheckState is WipeCheckState.Idle) {
        val newEmail = showDifferentAccountDialog ?: ""
        AlertDialog(
            onDismissRequest = { viewModel.cancelSwitchAccount(context) },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Switch Account?") },
            text = {
                Text("Local offline records on this device belong to a previous account. Switching to $newEmail will clear this device's local data before syncing.")
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.requestSwitchAccountAndClear() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Clear Local & Switch Account")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { viewModel.cancelSwitchAccount(context) }
                ) {
                    Text("Cancel & Keep Local Data")
                }
            }
        )
    }

    when (val state = wipeCheckState) {
        is WipeCheckState.Idle -> Unit
        is WipeCheckState.UploadingBeforeWipe -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Checking Cloud Backup") },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        Text("Uploading local changes before clearing device data...")
                    }
                },
                confirmButton = {}
            )
        }
        is WipeCheckState.BlockedUnsynced -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissWipeCheck() },
                icon = { Icon(Icons.Default.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                title = { Text("Unsynced Changes Remaining") },
                text = { Text(state.message) },
                confirmButton = {
                    Button(onClick = { viewModel.dismissWipeCheck() }) {
                        Text("OK")
                    }
                }
            )
        }
        is WipeCheckState.ReadyToConfirm -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissWipeCheck() },
                icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                title = { Text("Confirm Clear Device Data") },
                text = {
                    Text("This will remove ${state.studentCount} students and ${state.markCount} marks from this phone. They stay in your cloud account.")
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.confirmVerifiedWipe(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        )
                    ) {
                        Text("Remove Local Data")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { viewModel.dismissWipeCheck() }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}
