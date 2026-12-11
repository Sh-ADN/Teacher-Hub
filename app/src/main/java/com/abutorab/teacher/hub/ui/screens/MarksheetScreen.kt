package com.abutorab.teacher.hub.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.SubjectResult
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.domain.TabulationRow
import com.abutorab.teacher.hub.pdf.MarksheetPdf
import com.abutorab.teacher.hub.pdf.MarksheetRowSpec
import com.abutorab.teacher.hub.pdf.buildMarksheetRows
import com.abutorab.teacher.hub.pdf.formatMarksheetMark
import com.abutorab.teacher.hub.pdf.formatMarksheetTotalMark
import com.abutorab.teacher.hub.pdf.isMarksheetComponentFailed
import com.abutorab.teacher.hub.util.NumeralFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarksheetScreen(viewModel: TeacherViewModel) {
    val searchQuery by viewModel.marksheetSearchQuery.collectAsStateWithLifecycle()
    val marksheet by viewModel.searchedMarksheet.collectAsStateWithLifecycle()
    val allSubjectsRaw by viewModel.allSubjects.collectAsStateWithLifecycle()
    val selectedTerm by viewModel.selectedTerm.collectAsStateWithLifecycle()
    val selectedYearInt by viewModel.selectedYearInt.collectAsStateWithLifecycle()
    val schoolName by viewModel.schoolName.collectAsStateWithLifecycle()
    val tabulationRows by viewModel.tabulationData.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var localQuery by remember(searchQuery) { mutableStateOf(searchQuery) }
    var showMenu by remember { mutableStateOf(false) }
    var pendingSingleRow by remember { mutableStateOf<TabulationRow?>(null) }
    val exportProgressFlow = remember { MutableStateFlow<Pair<Int, Int>?>(null) }
    val exportProgress by exportProgressFlow.collectAsStateWithLifecycle()

    val createSinglePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val targetRow = pendingSingleRow ?: marksheet
        pendingSingleRow = null
        if (uri == null || targetRow == null) return@rememberLauncherForActivityResult

        val subjectsSnapshot = allSubjectsRaw.toList()
        val termSnapshot = selectedTerm
        val yearSnapshot = selectedYearInt
        val schoolNameSnapshot = schoolName

        coroutineScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    MarksheetPdf.writeSingleMarksheetPdfToUri(
                        context = context,
                        uri = uri,
                        row = targetRow,
                        allSubjectsRaw = subjectsSnapshot,
                        term = termSnapshot,
                        year = yearSnapshot,
                        schoolName = schoolNameSnapshot
                    )
                }
                Toast.makeText(context, "PDF saved", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    "Could not save PDF: ${e.message ?: "Write failed"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val createAllPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val rowsSnapshot = tabulationRows.toList()
        if (rowsSnapshot.isEmpty()) {
            Toast.makeText(context, "No marksheets to export.", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        val subjectsSnapshot = allSubjectsRaw.toList()
        val termSnapshot = selectedTerm
        val yearSnapshot = selectedYearInt
        val schoolNameSnapshot = schoolName

        coroutineScope.launch {
            exportProgressFlow.value = 0 to rowsSnapshot.size
            try {
                withContext(Dispatchers.IO) {
                    MarksheetPdf.writeAllMarksheetsPdfToUri(
                        context = context,
                        uri = uri,
                        rows = rowsSnapshot,
                        allSubjectsRaw = subjectsSnapshot,
                        term = termSnapshot,
                        year = yearSnapshot,
                        schoolName = schoolNameSnapshot,
                        onProgress = { current, total ->
                            exportProgressFlow.value = current to total
                        }
                    )
                }
                Toast.makeText(context, "PDF saved", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    "Could not save PDF: ${e.message ?: "Write failed"}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                exportProgressFlow.value = null
            }
        }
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

                Box {
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier.testTag("marksheet_menu_button")
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Marksheet menu")
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Save this student as PDF") },
                            enabled = marksheet != null && exportProgress == null,
                            modifier = Modifier.testTag("save_single_marksheet_pdf"),
                            onClick = {
                                showMenu = false
                                val currentMarksheet = marksheet ?: return@DropdownMenuItem
                                pendingSingleRow = currentMarksheet
                                createSinglePdfLauncher.launch(
                                    "Marksheet-${currentMarksheet.student.rollNumber}-$selectedYearInt-$selectedTerm.pdf"
                                )
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Save all students as PDF") },
                            enabled = tabulationRows.isNotEmpty() && exportProgress == null,
                            modifier = Modifier.testTag("save_all_marksheets_pdf"),
                            onClick = {
                                showMenu = false
                                createAllPdfLauncher.launch(
                                    "Marksheets-$selectedYearInt-$selectedTerm.pdf"
                                )
                            }
                        )
                    }
                }
            }
        }

        exportProgress?.let { (done, total) ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Exporting Marksheets PDF") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Generating marksheet $done of $total...")
                        LinearProgressIndicator(
                            progress = {
                                if (total > 0) done.toFloat() / total.toFloat() else 0f
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {}
            )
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
        buildMarksheetRows(allSubjectsRaw, row)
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
                    if (row.isIncomplete) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                row.incompleteLabel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                "GPA / Grade",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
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
                    }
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
                                    text = formatMarksheetMark(sr?.activeMcq),
                                    modifier = Modifier.width(42.dp),
                                    color = if (isEntered && subj?.hasMcq == true && isMarksheetComponentFailed(sr.activeMcq, subj.maxMcq, componentCount, isFailed)) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                LedgerValueCell(
                                    text = formatMarksheetMark(sr?.activeWritten),
                                    modifier = Modifier.width(42.dp),
                                    color = if (isEntered && subj?.hasWritten == true && isMarksheetComponentFailed(sr.activeWritten, subj.maxWritten, componentCount, isFailed)) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                LedgerValueCell(
                                    text = formatMarksheetMark(sr?.activePractical),
                                    modifier = Modifier.width(42.dp),
                                    color = if (isEntered && subj?.hasPractical == true && isMarksheetComponentFailed(sr.activePractical, subj.maxPractical, componentCount, isFailed)) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                LedgerValueCell(
                                    text = formatMarksheetTotalMark(sr),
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
