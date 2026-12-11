package com.abutorab.teacher.hub.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.abutorab.teacher.hub.data.StudentEntity
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.domain.formatCsvImportMessage
import com.abutorab.teacher.hub.domain.parseStudentCsv
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

private fun normalizeBengaliDigits(input: String): String {
    return input.map { char ->
        when (char) {
            '০' -> '0'
            '১' -> '1'
            '২' -> '2'
            '৩' -> '3'
            '৪' -> '4'
            '৫' -> '5'
            '৬' -> '6'
            '৭' -> '7'
            '৮' -> '8'
            '৯' -> '9'
            else -> char
        }
    }.joinToString("")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudentsScreen(viewModel: TeacherViewModel) {
    val searchQuery by viewModel.studentSearchQuery.collectAsStateWithLifecycle()
    val students by viewModel.filteredStudents.collectAsStateWithLifecycle()
    val allStudents by viewModel.allStudents.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var showAddDialog by remember { mutableStateOf(false) }
    var editingStudent by remember { mutableStateOf<StudentEntity?>(null) }
    var studentToDelete by remember { mutableStateOf<StudentEntity?>(null) }
    var csvImportSummary by remember { mutableStateOf<String?>(null) }

    val csvFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    val parsed = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { inputStream ->
                            val text = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).readText()
                            parseStudentCsv(text)
                        } ?: throw Exception("Cannot open selected file")
                    }
                    if (parsed.rows.isEmpty() && parsed.skipped.isEmpty()) {
                        Toast.makeText(context, "No valid students found in CSV", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val saved = if (parsed.rows.isNotEmpty()) {
                        viewModel.importStudents(parsed.rows)
                    } else {
                        false
                    }
                    if (saved) {
                        Toast.makeText(context, "Saved ${parsed.rows.size} students", Toast.LENGTH_SHORT).show()
                        csvImportSummary = formatCsvImportMessage(parsed)
                    } else if (parsed.rows.isEmpty() && parsed.skipped.isNotEmpty()) {
                        csvImportSummary = formatCsvImportMessage(parsed)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(context, "Failed to read CSV: ${e.localizedMessage ?: e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add Student")
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Text(
                "Students Directory",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
            )
            OutlinedTextField(
                value = searchQuery,
                onValueChange = viewModel::onStudentSearchChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                placeholder = { Text("Search by Name or Roll") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                singleLine = true
            )
            
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = { csvFileLauncher.launch("*/*") }) {
                    Text("Import CSV")
                }
            }

            if (students.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No students found.")
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(16.dp, bottom = 80.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(students, key = { it.rollNumber }) { student ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .background(MaterialTheme.colorScheme.primaryContainer, shape = CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = student.name.take(1).uppercase(),
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Roll: ${student.rollNumber}",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = student.name,
                                            style = MaterialTheme.typography.bodyLarge
                                        )
                                    }
                                }
                                Row {
                                    IconButton(onClick = { editingStudent = student }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit")
                                    }
                                    IconButton(onClick = { studentToDelete = student }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog || editingStudent != null) {
        val st = editingStudent
        var rollText by remember(st) { mutableStateOf(st?.rollNumber?.toString() ?: "") }
        var name by remember(st) { mutableStateOf(st?.name ?: "") }
        var editError by remember(st) { mutableStateOf<String?>(null) }
        var pendingRollMove by remember(st) { mutableStateOf<Pair<Int, String>?>(null) }

        AlertDialog(
            onDismissRequest = {
                showAddDialog = false
                editingStudent = null
            },
            title = { Text(if (st == null) "Add New Student" else "Edit Student") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rollText,
                        onValueChange = {
                            rollText = normalizeBengaliDigits(it)
                            editError = null
                        },
                        label = { Text("Roll Number") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Student Name") },
                        singleLine = true
                    )
                    if (st == null) {
                        val typedRoll = rollText.toIntOrNull()
                        val existing = if (typedRoll != null) allStudents.find { it.rollNumber == typedRoll } else null
                        if (existing != null) {
                            Text(
                                text = "Roll ${existing.rollNumber} already exists — saving will only update the name, marks will be kept",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    } else if (editError != null) {
                        Text(
                            text = editError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val roll = normalizeBengaliDigits(rollText).toIntOrNull()
                        val trimmedName = name.trim()
                        if (roll != null && trimmedName.isNotBlank()) {
                            if (st == null) {
                                viewModel.addStudent(roll, trimmedName)
                                showAddDialog = false
                                editingStudent = null
                            } else if (roll <= 0) {
                                editError = "Roll number must be greater than 0"
                            } else if (roll == st.rollNumber) {
                                viewModel.updateStudent(st.copy(name = trimmedName))
                                editingStudent = null
                            } else {
                                val duplicate = allStudents.any { it.rollNumber == roll && it.year == st.year }
                                if (duplicate) {
                                    editError = "Roll $roll already exists in ${st.year}"
                                } else {
                                    pendingRollMove = roll to trimmedName
                                }
                            }
                        }
                    }
                ) {
                    Text(if (st == null) "Add" else "Save")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddDialog = false
                    editingStudent = null
                }) {
                    Text("Cancel")
                }
            }
        )

        if (st != null && pendingRollMove != null) {
            val (newRoll, newName) = pendingRollMove!!
            AlertDialog(
                onDismissRequest = { pendingRollMove = null },
                title = { Text("Change Roll Number?") },
                text = { Text("Move all marks of roll ${st.rollNumber} to roll $newRoll?") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.changeStudentRoll(st.rollNumber, newRoll, st.year, newName)
                            pendingRollMove = null
                            editingStudent = null
                        }
                    ) {
                        Text("Move")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingRollMove = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }

    studentToDelete?.let { st ->
        AlertDialog(
            onDismissRequest = { studentToDelete = null },
            title = { Text("Delete Student?") },
            text = { Text("Are you sure you want to delete ${st.name}? This will also delete all marks associated with this student for the current academic year. This action cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteStudent(st)
                        studentToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { studentToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    csvImportSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = { csvImportSummary = null },
            title = { Text("CSV Import Summary") },
            text = { Text(summary) },
            confirmButton = {
                TextButton(onClick = { csvImportSummary = null }) {
                    Text("OK")
                }
            }
        )
    }
}
