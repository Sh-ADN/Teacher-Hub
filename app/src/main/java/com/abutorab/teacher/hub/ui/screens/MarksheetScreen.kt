package com.abutorab.teacher.hub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.TabulationRow
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.util.NumeralFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarksheetScreen(viewModel: TeacherViewModel) {
    val searchQuery by viewModel.marksheetSearchQuery.collectAsStateWithLifecycle()
    val marksheet by viewModel.searchedMarksheet.collectAsStateWithLifecycle()
    val allSubjectsRaw by viewModel.allSubjects.collectAsStateWithLifecycle()
    val selectedTerm by viewModel.selectedTerm.collectAsStateWithLifecycle()
    val schoolName by viewModel.schoolName.collectAsStateWithLifecycle()
    val tabulationRows by viewModel.tabulationData.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    var localQuery by remember(searchQuery) { mutableStateOf(searchQuery) }

    fun normalizeDigits(input: String): String {
        val bengali = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')
        val english = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9')
        var res = input
        for (i in bengali.indices) {
            res = res.replace(bengali[i], english[i])
        }
        return res
    }

    val currentRoll = marksheet?.student?.rollNumber ?: localQuery.toIntOrNull()
    val currentIndex = tabulationRows.indexOfFirst { it.student.rollNumber == currentRoll }

    val onSelectRoll: (Int) -> Unit = { roll ->
        localQuery = roll.toString()
        viewModel.onMarksheetSearchChanged(roll.toString())
        focusManager.clearFocus()
    }

    val allSubjects = remember(allSubjectsRaw) {
        allSubjectsRaw.sortedBy { subj ->
            val idx = com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS.indexOfFirst { it.id == subj.id }
            if (idx == -1) Int.MAX_VALUE else idx
        }
    }

    val termText = when(selectedTerm) {
        "ARDHOBARSHIK" -> "অর্ধবার্ষিক"
        "BARSHIK" -> "বার্ষিক"
        "SOMONNITO" -> "সমন্বিত"
        else -> ""
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
        // Always show search / navigation bar at the top
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 2.dp
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Previous Roll Button
                IconButton(
                    onClick = {
                        if (currentIndex > 0) {
                            onSelectRoll(tabulationRows[currentIndex - 1].student.rollNumber)
                        } else if (tabulationRows.isNotEmpty() && currentIndex == -1) {
                            onSelectRoll(tabulationRows.last().student.rollNumber)
                        }
                    },
                    enabled = tabulationRows.isNotEmpty()
                ) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous Roll")
                }

                // Roll number search input
                OutlinedTextField(
                    value = localQuery,
                    onValueChange = { newVal ->
                        val normalized = normalizeDigits(newVal)
                        localQuery = normalized
                        val roll = normalized.toIntOrNull()
                        if (roll != null) {
                            viewModel.onMarksheetSearchChanged(roll.toString())
                        } else if (normalized.isEmpty()) {
                            viewModel.onMarksheetSearchChanged("")
                        }
                    },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Roll Number") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                    trailingIcon = {
                        if (localQuery.isNotEmpty()) {
                            IconButton(onClick = { 
                                localQuery = ""
                                viewModel.onMarksheetSearchChanged("")
                                focusManager.clearFocus()
                            }) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear Search")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { 
                        viewModel.onMarksheetSearchChanged(localQuery)
                        focusManager.clearFocus() 
                    }),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedContainerColor = MaterialTheme.colorScheme.surface
                    )
                )

                // Next Roll Button
                IconButton(
                    onClick = {
                        if (currentIndex != -1 && currentIndex < tabulationRows.lastIndex) {
                            onSelectRoll(tabulationRows[currentIndex + 1].student.rollNumber)
                        } else if (tabulationRows.isNotEmpty() && currentIndex == -1) {
                            onSelectRoll(tabulationRows.first().student.rollNumber)
                        }
                    },
                    enabled = tabulationRows.isNotEmpty()
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Next Roll")
                }
            }
        }

        if (marksheet != null) {
            Column(modifier = Modifier.weight(1f)) {
                MarksheetCard(marksheet!!, allSubjects, termText, schoolName)
            }
        } else if (searchQuery.isNotEmpty()) {
            Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                Text("No student found with Roll $searchQuery")
            }
        } else {
            Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                Text("Search for a student or use arrows to view marksheet")
            }
        }
    }
}

@Composable
fun MarksheetCard(row: TabulationRow, allSubjects: List<SubjectEntity>, termText: String, schoolName: String) {
    Column(modifier = Modifier.fillMaxSize()) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(schoolName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text("Mirsarai, Chattogram", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(8.dp))
                Text(row.student.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                val rollStr = "Roll ${row.student.rollNumber}"
                val subtitle = if (termText.isNotEmpty()) "$rollStr • $termText" else rollStr
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    SummaryStat("Total", com.abutorab.teacher.hub.data.CalculationUtils.formatMark(row.totalMarks), localize = true)
                    val isNoMarks = row.finalGrade == "-"
                    SummaryStat("GPA", if (isNoMarks) "-" else row.finalGpa.toString(), localize = false)
                    SummaryStat(
                        "Grade",
                        row.finalGrade,
                        valueColor = if (row.finalGpa == 0.0 && !isNoMarks) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        localize = false
                    )
                    SummaryStat("Rank", if (row.meritPosition <= 0) "-" else row.meritPosition.toString(), localize = false)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(top = 8.dp)) {
                // Fixed Header Row
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    LedgerHeaderCell("বিষয়", Modifier.weight(1f), TextAlign.Start)
                    LedgerHeaderCell("নৈর্ব্যঃ", Modifier.width(42.dp))
                    LedgerHeaderCell("রচনা", Modifier.width(42.dp))
                    LedgerHeaderCell("ব্যঃ", Modifier.width(42.dp))
                    LedgerHeaderCell("মোট", Modifier.width(46.dp))
                    LedgerHeaderCell("গ্রেড", Modifier.width(44.dp))
                }
                HorizontalDivider()

                // Scrollable Subject Rows
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    allSubjects.forEachIndexed { index, subject ->
                        val sr = row.results[subject.id]
                        val bengaliTitle = com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS.find { it.id == subject.id }?.bengaliTitle ?: subject.title
                        val isEntered = sr?.isEntered == true
                        val isFailed = isEntered && sr.grade.point == 0.0

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                bengaliTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (!isEntered) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            LedgerValueCell(sr?.activeMcq?.toString() ?: "-", Modifier.width(42.dp))
                            LedgerValueCell(sr?.activeWritten?.toString() ?: "-", Modifier.width(42.dp))
                            LedgerValueCell(sr?.activePractical?.toString() ?: "-", Modifier.width(42.dp))
                            LedgerValueCell(
                                if (!isEntered) "-" else com.abutorab.teacher.hub.data.CalculationUtils.formatMark(sr.total),
                                Modifier.width(46.dp),
                                color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                bold = isEntered
                            )
                            LedgerValueCell(
                                if (!isEntered) "-" else sr.grade.letter,
                                Modifier.width(44.dp),
                                color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                                bold = isEntered,
                                localize = false
                            )
                        }
                        if (index < allSubjects.lastIndex) HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
                    }

                    HorizontalDivider(thickness = 2.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "মোট নম্বর-",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.End
                        )
                        LedgerValueCell("", Modifier.width(42.dp))
                        LedgerValueCell("", Modifier.width(42.dp))
                        LedgerValueCell("", Modifier.width(42.dp))
                        LedgerValueCell(com.abutorab.teacher.hub.data.CalculationUtils.formatMark(row.totalMarks), Modifier.width(46.dp), bold = true)
                        LedgerValueCell("", Modifier.width(44.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SummaryStat(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.tertiary, localize: Boolean = true) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            NumeralFormat.localize(value, localize),
            style = MaterialTheme.typography.titleLarge,
            color = valueColor,
            fontWeight = FontWeight.Normal
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LedgerHeaderCell(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        textAlign = align,
        modifier = modifier
    )
}

@Composable
private fun LedgerValueCell(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface, bold: Boolean = false, localize: Boolean = true) {
    Text(
        NumeralFormat.localize(text, localize),
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        textAlign = TextAlign.Center,
        modifier = modifier,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
    )
}
