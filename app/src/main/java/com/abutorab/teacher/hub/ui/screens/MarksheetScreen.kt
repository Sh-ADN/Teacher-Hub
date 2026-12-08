package com.abutorab.teacher.hub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS
import com.abutorab.teacher.hub.domain.SubjectResult
import com.abutorab.teacher.hub.domain.TabulationRow
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.util.NumeralFormat
import kotlin.math.round

private data class MarksheetRowSpec(
    val displayName: String,
    val subject: SubjectEntity?,
    val subjectResult: SubjectResult?
)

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

    val termText = when (selectedTerm) {
        "ARDHOBARSHIK" -> "অর্ধবার্ষিক"
        "BARSHIK" -> "বার্ষিক"
        "SOMONNITO" -> "সমন্বিত"
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        // Student Roll Search & Navigation Bar
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 2.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                MarksheetCard(marksheet!!, allSubjectsRaw, termText, schoolName)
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
fun MarksheetCard(
    row: TabulationRow,
    allSubjectsRaw: List<SubjectEntity>,
    termText: String,
    schoolName: String
) {
    val marksheetRows = remember(allSubjectsRaw, row) {
        val predefinedIndexById = PREDEFINED_SUBJECTS.withIndex().associate { it.value.id to it.index }
        val realRows: List<Pair<Int, MarksheetRowSpec>> = allSubjectsRaw.mapIndexed { fallbackIdx, subj ->
            val predefinedIdx = predefinedIndexById[subj.id]
            val orderKey = when {
                predefinedIdx == null -> 23 + fallbackIdx
                predefinedIdx <= 6 -> predefinedIdx
                predefinedIdx <= 11 -> predefinedIdx + 1
                else -> predefinedIdx + 2
            }
            val bengaliTitle = PREDEFINED_SUBJECTS.find { it.id == subj.id }?.bengaliTitle ?: subj.title
            orderKey to MarksheetRowSpec(bengaliTitle, subj, row.results[subj.id])
        }

        val placeholderRows: List<Pair<Int, MarksheetRowSpec>> = listOf(
            7 to MarksheetRowSpec("শরীর চর্চা ও চারুকারু", null, null),
            13 to MarksheetRowSpec("কম্পিউটার", null, null),
            22 to MarksheetRowSpec("কর্ম ও জীবন মুখী শিক্ষা", null, null)
        )

        (realRows + placeholderRows).sortedBy { it.first }.map { it.second }
    }

    val isNoMarks = row.finalGrade == "-"

    Column(modifier = Modifier.fillMaxSize()) {
        // School & Student Summary Header Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    schoolName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "Mirsarai, Chattogram",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    row.student.name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val rollStr = "Roll ${row.student.rollNumber}"
                val subtitle = if (termText.isNotEmpty()) "$rollStr · $termText" else rollStr
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    SummaryStat(
                        label = "Total",
                        value = CalculationUtils.formatMark(row.totalMarks),
                        localize = true
                    )
                    SummaryStat(
                        label = "GPA",
                        value = if (isNoMarks) "-" else "%.2f".format(row.finalGpa),
                        localize = false
                    )
                    SummaryStat(
                        label = "Grade",
                        value = if (row.failedSubjectCount > 0) "${row.failedSubjectCount}F" else row.finalGrade,
                        valueColor = if (row.failedSubjectCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        localize = false
                    )
                    SummaryStat(
                        label = "Rank",
                        value = if (row.meritPosition <= 0) "-" else row.meritPosition.toString(),
                        localize = false
                    )
                }
            }
        }

        // Physical Marksheet Paper Subject Ledger Card
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        LedgerHeaderCell("বিষয়", Modifier.weight(1f), TextAlign.Start)
                        LedgerHeaderCell("নৈর্ব্যঃ", Modifier.width(42.dp))
                        LedgerHeaderCell("রচনা", Modifier.width(42.dp))
                        LedgerHeaderCell("ব্যঃ", Modifier.width(42.dp))
                        LedgerHeaderCell("মোট", Modifier.width(46.dp))
                        LedgerHeaderCell("গ্রেড", Modifier.width(44.dp))
                    }
                    HorizontalDivider()
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                    ) {
                        marksheetRows.forEachIndexed { index, rowSpec ->
                            val subj = rowSpec.subject
                            val sr = rowSpec.subjectResult
                            val isEntered = sr?.isEntered == true
                            val isFailed = isEntered && sr.grade.point == 0.0
                            val componentCount = subj?.let {
                                listOfNotNull(
                                    if (it.hasMcq) it.maxMcq else null,
                                    if (it.hasWritten) it.maxWritten else null,
                                    if (it.hasPractical) it.maxPractical else null
                                ).size
                            } ?: 0

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    rowSpec.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (!isEntered) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                LedgerValueCell(
                                    text = formatMark(sr?.activeMcq),
                                    modifier = Modifier.width(42.dp),
                                    color = if (isEntered && subj?.hasMcq == true && isComponentFailed(sr.activeMcq, subj.maxMcq, componentCount, isFailed)) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                LedgerValueCell(
                                    text = formatMark(sr?.activeWritten),
                                    modifier = Modifier.width(42.dp),
                                    color = if (isEntered && subj?.hasWritten == true && isComponentFailed(sr.activeWritten, subj.maxWritten, componentCount, isFailed)) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                LedgerValueCell(
                                    text = formatMark(sr?.activePractical),
                                    modifier = Modifier.width(42.dp),
                                    color = if (isEntered && subj?.hasPractical == true && isComponentFailed(sr.activePractical, subj.maxPractical, componentCount, isFailed)) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                LedgerValueCell(
                                    text = formatTotalMark(sr),
                                    modifier = Modifier.width(46.dp),
                                    color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                )
                                LedgerValueCell(
                                    text = if (!isEntered) "-" else sr.grade.letter,
                                    modifier = Modifier.width(44.dp),
                                    color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                                    localize = false
                                )
                            }
                            if (index < marksheetRows.lastIndex) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
                            }
                        }
                        HorizontalDivider(thickness = 2.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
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
                            LedgerValueCell(CalculationUtils.formatMark(row.totalMarks), Modifier.width(46.dp))
                            LedgerValueCell("", Modifier.width(44.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SummaryStat(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.tertiary,
    localize: Boolean = true
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            NumeralFormat.localize(value, localize),
            style = MaterialTheme.typography.headlineSmall,
            color = valueColor
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
private fun LedgerValueCell(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    localize: Boolean = true
) {
    Text(
        NumeralFormat.localize(text, localize),
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        textAlign = TextAlign.Center,
        modifier = modifier
    )
}

private fun formatMark(mark: Int?): String {
    if (mark == null) return "-"
    return mark.toString().padStart(2, '0')
}

private fun formatTotalMark(sr: SubjectResult?): String {
    if (sr == null || !sr.isEntered) return "-"
    return if (sr.total % 1.0 == 0.0) {
        sr.total.toInt().toString().padStart(2, '0')
    } else {
        CalculationUtils.formatMark(sr.total)
    }
}

private fun isComponentFailed(mark: Int?, max: Int?, componentCount: Int, subjectFailed: Boolean): Boolean {
    if (max == null || max <= 0) return false
    if (componentCount <= 1) return subjectFailed
    val threshold = round(max / 3.0).toInt()
    return (mark ?: 0) < threshold
}
