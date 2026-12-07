package com.abutorab.teacher.hub.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.network.ScanResultItem

data class EditableScanRow(
    val id: String = java.util.UUID.randomUUID().toString(),
    var roll: String,
    var mcq: String,
    var written: String,
    var practical: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AIScanDialog(
    results: List<ScanResultItem>,
    subject: SubjectEntity,
    validRolls: Set<Int>,
    onDismiss: () -> Unit,
    onApplyValid: (List<ScanResultItem>) -> Unit
) {
    val context = LocalContext.current
    var rows by remember {
        mutableStateOf(
            results.map { item ->
                EditableScanRow(
                    roll = item.roll.toString(),
                    mcq = item.mcq?.toString() ?: "",
                    written = item.written?.toString() ?: "",
                    practical = item.practical?.toString() ?: ""
                )
            }
        )
    }

    fun normalizeDigits(input: String): String {
        val bengali = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')
        val english = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9')
        var res = input
        for (i in bengali.indices) {
            res = res.replace(bengali[i], english[i])
        }
        return res
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "Review Scanned Marks (${subject.title})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "Review and edit scanned rows below. Unknown rolls or out-of-range marks will be skipped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(16.dp))
                
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(rows, key = { it.id }) { row ->
                        val normalizedRoll = normalizeDigits(row.roll)
                        val rollInt = normalizedRoll.toIntOrNull()
                        val isUnknownRoll = rollInt == null || rollInt !in validRolls

                        val normalizedMcq = normalizeDigits(row.mcq)
                        val mcqInt = normalizedMcq.toIntOrNull()
                        val isMcqInvalid = subject.hasMcq && row.mcq.isNotBlank() && (mcqInt == null || mcqInt < 0 || mcqInt > subject.maxMcq)

                        val normalizedWritten = normalizeDigits(row.written)
                        val writtenInt = normalizedWritten.toIntOrNull()
                        val isWrittenInvalid = subject.hasWritten && row.written.isNotBlank() && (writtenInt == null || writtenInt < 0 || writtenInt > subject.maxWritten)

                        val normalizedPractical = normalizeDigits(row.practical)
                        val practicalInt = normalizedPractical.toIntOrNull()
                        val isPracticalInvalid = subject.hasPractical && row.practical.isNotBlank() && (practicalInt == null || practicalInt < 0 || practicalInt > subject.maxPractical)

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isUnknownRoll || isMcqInvalid || isWrittenInvalid || isPracticalInvalid) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            )
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = row.roll,
                                        onValueChange = { newVal ->
                                            rows = rows.map { if (it.id == row.id) it.copy(roll = newVal) else it }
                                        },
                                        label = { Text("Roll") },
                                        isError = isUnknownRoll,
                                        modifier = Modifier.width(100.dp),
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                    )

                                    if (subject.hasMcq) {
                                        OutlinedTextField(
                                            value = row.mcq,
                                            onValueChange = { newVal ->
                                                rows = rows.map { if (it.id == row.id) it.copy(mcq = newVal) else it }
                                            },
                                            label = { Text("MCQ (${subject.maxMcq})") },
                                            isError = isMcqInvalid,
                                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                        )
                                    }

                                    if (subject.hasWritten) {
                                        OutlinedTextField(
                                            value = row.written,
                                            onValueChange = { newVal ->
                                                rows = rows.map { if (it.id == row.id) it.copy(written = newVal) else it }
                                            },
                                            label = { Text("Written (${subject.maxWritten})") },
                                            isError = isWrittenInvalid,
                                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                        )
                                    }

                                    if (subject.hasPractical) {
                                        OutlinedTextField(
                                            value = row.practical,
                                            onValueChange = { newVal ->
                                                rows = rows.map { if (it.id == row.id) it.copy(practical = newVal) else it }
                                            },
                                            label = { Text("Prac (${subject.maxPractical})") },
                                            isError = isPracticalInvalid,
                                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                        )
                                    }

                                    IconButton(onClick = {
                                        rows = rows.filter { it.id != row.id }
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete Row", tint = MaterialTheme.colorScheme.error)
                                    }
                                }

                                if (isUnknownRoll) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        "Unknown Roll (will skip)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Bold
                                    )
                                } else if (isMcqInvalid || isWrittenInvalid || isPracticalInvalid) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        "One or more marks are out of range or negative (will skip)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
                
                Spacer(modifier = Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = {
                        var savedCount = 0
                        var skippedCount = 0
                        val validItems = mutableListOf<ScanResultItem>()

                        for (row in rows) {
                            val normalizedRoll = normalizeDigits(row.roll)
                            val r = normalizedRoll.toIntOrNull()
                            if (r == null || r !in validRolls) {
                                skippedCount++
                                continue
                            }

                            val m = if (subject.hasMcq && row.mcq.isNotBlank()) normalizeDigits(row.mcq).toIntOrNull() else null
                            val w = if (subject.hasWritten && row.written.isNotBlank()) normalizeDigits(row.written).toIntOrNull() else null
                            val p = if (subject.hasPractical && row.practical.isNotBlank()) normalizeDigits(row.practical).toIntOrNull() else null

                            // Skip saving if all marks are null/blank (so a blank scanned row never overwrites existing marks)
                            if (m == null && w == null && p == null) {
                                skippedCount++
                                continue
                            }

                            val isInvalid = (subject.hasMcq && row.mcq.isNotBlank() && (m == null || m < 0 || m > subject.maxMcq)) ||
                                            (subject.hasWritten && row.written.isNotBlank() && (w == null || w < 0 || w > subject.maxWritten)) ||
                                            (subject.hasPractical && row.practical.isNotBlank() && (p == null || p < 0 || p > subject.maxPractical))

                            if (isInvalid) {
                                skippedCount++
                            } else {
                                savedCount++
                                validItems.add(ScanResultItem(roll = r, mcq = m, written = w, practical = p))
                            }
                        }

                        Toast.makeText(
                            context,
                            "Saved $savedCount rows, skipped $skippedCount rows.",
                            Toast.LENGTH_LONG
                        ).show()

                        onApplyValid(validItems)
                    }) {
                        Text("Save All")
                    }
                }
            }
        }
    }
}
