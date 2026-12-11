package com.abutorab.teacher.hub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS
import com.abutorab.teacher.hub.domain.SubjectImpact
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.domain.describeFullWrittenImpact
import com.abutorab.teacher.hub.domain.describeImpact

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SubjectsScreen(viewModel: TeacherViewModel) {
    val allSubjectsRaw by viewModel.allSubjects.collectAsStateWithLifecycle()
    val allMarksGlobal by viewModel.allMarksGlobal.collectAsStateWithLifecycle()
    val allSubjects = remember(allSubjectsRaw) {
        allSubjectsRaw.sortedBy { subj ->
            val idx = PREDEFINED_SUBJECTS.indexOfFirst { it.id == subj.id }
            if (idx == -1) Int.MAX_VALUE else idx
        }
    }

    var editingSubject by remember { mutableStateOf<SubjectEntity?>(null) }
    var subjectToDelete by remember { mutableStateOf<SubjectEntity?>(null) }
    var showFullWrittenConfirm by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceVariant
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Manage Subjects",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = { showFullWrittenConfirm = true },
                        enabled = allSubjects.isNotEmpty()
                    ) {
                        Text("Set All Full Written")
                    }
                }
            }
            items(allSubjects, key = { it.id }) { subject ->
                val isCustom = PREDEFINED_SUBJECTS.none { it.id == subject.id }
                val bengaliTitle = PREDEFINED_SUBJECTS.find { it.id == subject.id }?.bengaliTitle ?: subject.title

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer, shape = CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = "Subject",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$bengaliTitle [ID: ${subject.id}]",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Row {
                                    IconButton(onClick = { editingSubject = subject }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit")
                                    }
                                    if (isCustom) {
                                        IconButton(onClick = { subjectToDelete = subject }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete")
                                        }
                                    }
                                }
                            }
                            Text("Total Max: ${subject.maxMarks} | Pass: ${subject.passMarks}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "MCQ: ${if (subject.hasMcq) subject.maxMcq else "No"} | " +
                                       "Written: ${if (subject.hasWritten) subject.maxWritten else "No"} | " +
                                       "Practical: ${if (subject.hasPractical) subject.maxPractical else "No"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (subjectToDelete != null) {
        val st = subjectToDelete!!
        var replaceWithId by remember { mutableStateOf<String?>(null) }
        var expanded by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { subjectToDelete = null },
            title = { Text("Delete Subject") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("You can just delete this subject or replace it with an existing one. If replaced, all marks for this subject will be transferred to the new one.")

                    ExposedDropdownMenuBox(
                        expanded = expanded,
                        onExpandedChange = { expanded = !expanded }
                    ) {
                        OutlinedTextField(
                            value = replaceWithId?.let { id ->
                                allSubjects.find { it.id == id }?.let { subj ->
                                    PREDEFINED_SUBJECTS.find { p -> p.id == subj.id }?.bengaliTitle ?: subj.title
                                }
                            } ?: "Select replacement (optional)",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Replace with") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            allSubjects.filter { it.id != st.id }.forEach { subj ->
                                val bTitle = PREDEFINED_SUBJECTS.find { p -> p.id == subj.id }?.bengaliTitle ?: subj.title
                                DropdownMenuItem(
                                    text = { Text(bTitle) },
                                    onClick = {
                                        replaceWithId = subj.id
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteSubject(st, replaceWithId)
                        subjectToDelete = null
                    }
                ) {
                    Text(if (replaceWithId != null) "Replace & Delete" else "Just Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { subjectToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showFullWrittenConfirm) {
        val fullWrittenImpact = remember(allSubjects, allMarksGlobal) {
            describeFullWrittenImpact(allSubjects, allMarksGlobal)
        }
        AlertDialog(
            onDismissRequest = { showFullWrittenConfirm = false },
            title = { Text("Set All Full Written") },
            text = {
                Text(
                    "This changes results for all years and terms. " +
                        "${fullWrittenImpact.changedSubjectCount} subjects will change to Full Written only.\n\n" +
                        "${fullWrittenImpact.totalHiddenMarks} entered MCQ/practical marks will stop counting (they are kept, not deleted)."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setAllSubjectsFullWritten()
                        showFullWrittenConfirm = false
                    }
                ) {
                    Text("Save anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = { showFullWrittenConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (editingSubject != null) {
        val st = editingSubject!!
        var pendingSubjectSave by remember(st.id) { mutableStateOf<Pair<SubjectEntity, SubjectImpact>?>(null) }
        val id by remember(st.id) { mutableStateOf(st.id) }
        val title by remember(st.id) { mutableStateOf(st.title) }
        var maxMarks by remember(st.id) { mutableStateOf(st.maxMarks.toString()) }
        var passMarks by remember(st.id) { mutableStateOf(st.passMarks.toString()) }

        var hasMcq by remember(st.id) { mutableStateOf(st.hasMcq) }
        var maxMcq by remember(st.id) { mutableStateOf(st.maxMcq.toString()) }

        var hasWritten by remember(st.id) { mutableStateOf(st.hasWritten) }
        var maxWritten by remember(st.id) { mutableStateOf(st.maxWritten.toString()) }

        var hasPractical by remember(st.id) { mutableStateOf(st.hasPractical) }
        var maxPractical by remember(st.id) { mutableStateOf(st.maxPractical.toString()) }

        val parsedMax = maxMarks.toIntOrNull()
        val parsedPass = passMarks.toIntOrNull()
        val parsedMcq = maxMcq.toIntOrNull()
        val parsedWritten = maxWritten.toIntOrNull()
        val parsedPractical = maxPractical.toIntOrNull()

        val hasAnyComponent = hasMcq || hasWritten || hasPractical
        val isMaxValid = parsedMax != null && parsedMax > 0
        val isPassValid = isMaxValid && parsedPass != null && parsedPass in 1 until parsedMax!!
        val isMcqValid = !hasMcq || (parsedMcq != null && parsedMcq > 0)
        val isWrittenValid = !hasWritten || (parsedWritten != null && parsedWritten > 0)
        val isPracticalValid = !hasPractical || (parsedPractical != null && parsedPractical > 0)

        val componentSum = (if (hasMcq) (parsedMcq ?: 0) else 0) +
            (if (hasWritten) (parsedWritten ?: 0) else 0) +
            (if (hasPractical) (parsedPractical ?: 0) else 0)

        val validationError = when {
            !isMaxValid -> "Total Max Marks must be greater than 0."
            !isPassValid -> "Pass Marks must be between 1 and ${(parsedMax ?: 1) - 1}."
            !hasAnyComponent -> "Select at least one component (MCQ, Written, or Practical)."
            !isMcqValid -> "MCQ Max must be greater than 0."
            !isWrittenValid -> "Written Max must be greater than 0."
            !isPracticalValid -> "Practical Max must be greater than 0."
            else -> null
        }

        val sumMismatchWarning = if (validationError == null && parsedMax != null && componentSum != parsedMax) {
            "Warning: Checked components sum ($componentSum) does not equal Total Max Marks ($parsedMax)."
        } else {
            null
        }

        val isFormValid = validationError == null && id.isNotBlank() && title.isNotBlank()

        val isFullWritten100Preset = !hasMcq && hasWritten && !hasPractical &&
            parsedMax == 100 && parsedWritten == 100
        val isFullWritten50Preset = !hasMcq && hasWritten && !hasPractical &&
            parsedMax == 50 && parsedWritten == 50
        val isMcq30Written70Preset = hasMcq && hasWritten && !hasPractical &&
            parsedMax == 100 && parsedMcq == 30 && parsedWritten == 70

        AlertDialog(
            onDismissRequest = { editingSubject = null },
            title = { Text("Edit Subject") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = {},
                        label = { Text("Subject") },
                        readOnly = true,
                        enabled = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Quick Presets", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = isFullWritten100Preset,
                            onClick = {
                                maxMarks = "100"
                                passMarks = "33"
                                hasMcq = false
                                maxMcq = "0"
                                hasWritten = true
                                maxWritten = "100"
                                hasPractical = false
                                maxPractical = "0"
                            },
                            label = { Text("Full Written (100)") }
                        )
                        FilterChip(
                            selected = isFullWritten50Preset,
                            onClick = {
                                maxMarks = "50"
                                passMarks = "17"
                                hasMcq = false
                                maxMcq = "0"
                                hasWritten = true
                                maxWritten = "50"
                                hasPractical = false
                                maxPractical = "0"
                            },
                            label = { Text("Full Written (50)") }
                        )
                        FilterChip(
                            selected = isMcq30Written70Preset,
                            onClick = {
                                maxMarks = "100"
                                passMarks = "33"
                                hasMcq = true
                                maxMcq = "30"
                                hasWritten = true
                                maxWritten = "70"
                                hasPractical = false
                                maxPractical = "0"
                            },
                            label = { Text("MCQ 30 + Written 70") }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = maxMarks,
                            onValueChange = { maxMarks = it },
                            label = { Text("Total Max Marks") },
                            isError = !isMaxValid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = passMarks,
                            onValueChange = { passMarks = it },
                            label = { Text("Pass Marks") },
                            isError = !isPassValid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Components", style = MaterialTheme.typography.titleSmall)

                    // MCQ
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = hasMcq, onCheckedChange = { hasMcq = it })
                        Text("MCQ")
                        if (hasMcq) {
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedTextField(
                                value = maxMcq,
                                onValueChange = { maxMcq = it },
                                label = { Text("Max") },
                                isError = !isMcqValid,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                singleLine = true
                            )
                        }
                    }

                    // Written
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = hasWritten, onCheckedChange = { hasWritten = it })
                        Text("Written")
                        if (hasWritten) {
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedTextField(
                                value = maxWritten,
                                onValueChange = { maxWritten = it },
                                label = { Text("Max") },
                                isError = !isWrittenValid,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                singleLine = true
                            )
                        }
                    }

                    // Practical
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = hasPractical, onCheckedChange = { hasPractical = it })
                        Text("Practical")
                        if (hasPractical) {
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedTextField(
                                value = maxPractical,
                                onValueChange = { maxPractical = it },
                                label = { Text("Max") },
                                isError = !isPracticalValid,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                singleLine = true
                            )
                        }
                    }

                    if (validationError != null) {
                        Text(
                            text = validationError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (sumMismatchWarning != null) {
                        Text(
                            text = sumMismatchWarning,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = isFormValid,
                    onClick = {
                        if (isFormValid) {
                            val newSubject = SubjectEntity(
                                id = id,
                                title = title,
                                maxMarks = parsedMax!!,
                                passMarks = parsedPass!!,
                                hasMcq = hasMcq,
                                maxMcq = if (hasMcq) parsedMcq!! else 0,
                                hasWritten = hasWritten,
                                maxWritten = if (hasWritten) parsedWritten!! else 0,
                                hasPractical = hasPractical,
                                maxPractical = if (hasPractical) parsedPractical!! else 0
                            )
                            val hasRuleChanges = newSubject.maxMarks != st.maxMarks ||
                                newSubject.passMarks != st.passMarks ||
                                newSubject.hasMcq != st.hasMcq ||
                                newSubject.maxMcq != st.maxMcq ||
                                newSubject.hasWritten != st.hasWritten ||
                                newSubject.maxWritten != st.maxWritten ||
                                newSubject.hasPractical != st.hasPractical ||
                                newSubject.maxPractical != st.maxPractical

                            if (hasRuleChanges) {
                                val impact = describeImpact(
                                    marks = allMarksGlobal,
                                    subjectId = st.id,
                                    hidesMcq = st.hasMcq && !newSubject.hasMcq,
                                    hidesPractical = st.hasPractical && !newSubject.hasPractical
                                )
                                pendingSubjectSave = newSubject to impact
                            } else {
                                viewModel.updateSubject(newSubject)
                                editingSubject = null
                            }
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingSubjectSave = null
                    editingSubject = null
                }) {
                    Text("Cancel")
                }
            }
        )

        if (pendingSubjectSave != null) {
            val (subjectToSave, impact) = pendingSubjectSave!!
            val hiddenCount = impact.hiddenMcqCount + impact.hiddenPracticalCount
            val impactMessage = buildString {
                append("This changes results for all years and terms. ${impact.studentCount} students in ${impact.yearCount} years have marks in this subject.")
                if (hiddenCount > 0) {
                    append("\n\n$hiddenCount entered marks will stop counting (they are kept, not deleted).")
                }
            }
            AlertDialog(
                onDismissRequest = { pendingSubjectSave = null },
                title = { Text("Confirm Subject Changes") },
                text = { Text(impactMessage) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.updateSubject(subjectToSave)
                            pendingSubjectSave = null
                            editingSubject = null
                        }
                    ) {
                        Text("Save anyway")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingSubjectSave = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}
