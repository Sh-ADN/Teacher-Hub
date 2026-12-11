package com.abutorab.teacher.hub.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.TeacherViewModel
import com.abutorab.teacher.hub.network.ScanResultItem
import com.abutorab.teacher.hub.network.ScannerUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickEditScreen(viewModel: TeacherViewModel) {
    val selectedSubject by viewModel.selectedSubject.collectAsStateWithLifecycle()
    val allSubjects by viewModel.allSubjects.collectAsStateWithLifecycle()
    val data by viewModel.activeQuickEditData.collectAsStateWithLifecycle()
    val geminiApiKey by viewModel.geminiApiKey.collectAsStateWithLifecycle()
    val allStudents by viewModel.allStudents.collectAsStateWithLifecycle()
    val selectedYearInt by viewModel.selectedYearInt.collectAsStateWithLifecycle()
    val selectedTerm by viewModel.selectedTerm.collectAsStateWithLifecycle()
    val allMarks by viewModel.allMarks.collectAsStateWithLifecycle()
    val schoolName by viewModel.schoolName.collectAsStateWithLifecycle()

    val animatedSurfaceVariant by animateColorAsState(targetValue = MaterialTheme.colorScheme.surfaceVariant, animationSpec = tween(300))
    val animatedOnSurfaceVariant by animateColorAsState(targetValue = MaterialTheme.colorScheme.onSurfaceVariant, animationSpec = tween(300))
    val animatedOnSurface by animateColorAsState(targetValue = MaterialTheme.colorScheme.onSurface, animationSpec = tween(300))
    val animatedSurface by animateColorAsState(targetValue = MaterialTheme.colorScheme.surface, animationSpec = tween(300))
    val animatedPrimary by animateColorAsState(targetValue = MaterialTheme.colorScheme.primary, animationSpec = tween(300))

    var isScanning by remember { mutableStateOf(false) }
    var scanResults by remember { mutableStateOf<List<ScanResultItem>?>(null) }
    var showVerificationSheet by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isScanning = true
            coroutineScope.launch {
                val jpegBytes = try {
                    withContext(Dispatchers.IO) {
                        decodeAndCompressMarksheetPhoto(context, uri)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: OutOfMemoryError) {
                    isScanning = false
                    Toast.makeText(context, "This photo is too large. Try a smaller photo.", Toast.LENGTH_LONG).show()
                    return@launch
                } catch (_: Exception) {
                    isScanning = false
                    Toast.makeText(context, "This photo is too large. Try a smaller photo.", Toast.LENGTH_LONG).show()
                    return@launch
                }

                val result = try {
                    ScannerUtil.scanMarksheet(jpegBytes, geminiApiKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: OutOfMemoryError) {
                    isScanning = false
                    Toast.makeText(context, "This photo is too large. Try a smaller photo.", Toast.LENGTH_LONG).show()
                    return@launch
                }
                isScanning = false
                result.fold(
                    onSuccess = { results ->
                        if (results.isEmpty()) {
                            Toast.makeText(context, "No marks found in the image.", Toast.LENGTH_LONG).show()
                        } else {
                            scanResults = results
                        }
                    },
                    onFailure = { error ->
                        Toast.makeText(context, "Scan failed: ${error.message}", Toast.LENGTH_LONG).show()
                    }
                )
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(animatedSurfaceVariant)) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Quick Edit Marks",
                style = MaterialTheme.typography.headlineMedium,
                color = animatedOnSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    if (geminiApiKey.isEmpty()) {
                        Toast.makeText(context, "Please configure your Gemini API Key in Settings first.", Toast.LENGTH_LONG).show()
                    } else {
                        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                }) {
                    Icon(Icons.Default.DocumentScanner, contentDescription = "Scan Marksheet", tint = animatedPrimary)
                }
            }
        }

        if (showVerificationSheet && selectedSubject != null) {
            VerificationSheetDialog(
                year = selectedYearInt,
                term = selectedTerm,
                subject = selectedSubject!!,
                students = allStudents,
                marks = allMarks.filter { it.subjectId == selectedSubject!!.id },
                schoolName = schoolName,
                onDismiss = { showVerificationSheet = false }
            )
        }

        if (isScanning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (scanResults != null && selectedSubject != null) {
            AIScanDialog(
                results = scanResults!!,
                subject = selectedSubject!!,
                validRolls = allStudents.map { it.rollNumber }.toSet(),
                onDismiss = { scanResults = null },
                onApplyValid = { validResults ->
                    validResults.forEach { res ->
                        viewModel.saveMark(selectedSubject!!.id, res.roll, res.mcq, res.written, res.practical)
                    }
                    scanResults = null
                }
            )
        }

        // Subject Selector
        var expanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            OutlinedTextField(
                value = selectedSubject?.title ?: "Select Subject",
                onValueChange = {},
                readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                label = { Text("Select Subject", color = animatedOnSurfaceVariant) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = animatedOnSurface,
                    unfocusedTextColor = animatedOnSurface,
                    focusedContainerColor = animatedSurface,
                    unfocusedContainerColor = animatedSurface,
                    focusedBorderColor = animatedPrimary,
                    unfocusedBorderColor = animatedOnSurfaceVariant
                )
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                allSubjects.forEach { subj ->
                    DropdownMenuItem(
                        text = { Text(subj.title, color = animatedOnSurface) },
                        onClick = {
                            viewModel.selectSubject(subj.id)
                            expanded = false
                        }
                    )
                }
            }
        }

        // Students List
        val currentSubject = selectedSubject
        if (currentSubject != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val marksEnteredCount = remember(allMarks, currentSubject) {
                    allMarks.count { m ->
                        m.subjectId == currentSubject.id &&
                            ((currentSubject.hasMcq && m.mcq != null) ||
                                (currentSubject.hasWritten && m.written != null) ||
                                (currentSubject.hasPractical && m.practical != null))
                    }
                }
                Text(
                    text = "${data.size} Students • $marksEnteredCount Marks Entered",
                    style = MaterialTheme.typography.bodySmall,
                    color = animatedOnSurfaceVariant
                )
                FilledTonalButton(
                    onClick = { showVerificationSheet = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.FactCheck,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("নম্বর ফর্দ (Verify)", style = MaterialTheme.typography.labelMedium)
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().imePadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(data, key = { it.student.rollNumber }) { item ->
                    StudentMarkRow(
                        item = item,
                        subject = currentSubject,
                        onMarkChanged = { subjectId, mcq, written, practical ->
                            viewModel.saveMark(subjectId, item.student.rollNumber, mcq, written, practical)
                        }
                    )
                }
                item {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Please select a subject above", color = animatedOnSurfaceVariant)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun StudentMarkRow(
    item: com.abutorab.teacher.hub.domain.StudentMarkRow,
    subject: SubjectEntity,
    onMarkChanged: (String, Int?, Int?, Int?) -> Unit
) {
    var flashTrigger by remember(subject.id, item.student.rollNumber) { mutableStateOf(0) }
    var isInitialLoad by remember(subject.id, item.student.rollNumber) { mutableStateOf(true) }

    LaunchedEffect(item.mark) {
        if (!isInitialLoad) {
            flashTrigger++
        }
        isInitialLoad = false
    }

    val defaultColor = MaterialTheme.colorScheme.surface
    val highlightColor = MaterialTheme.colorScheme.primaryContainer
    var isHighlight by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }

    LaunchedEffect(flashTrigger) {
        if (flashTrigger > 0) {
            isHighlight = true
            delay(700)
            isHighlight = false
        }
    }

    val targetColor = if (isHighlight) highlightColor else defaultColor
    val animatedColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 300)
    )

    val animatedPrimaryContainer by animateColorAsState(targetValue = MaterialTheme.colorScheme.primaryContainer, animationSpec = tween(300))
    val animatedOnPrimaryContainer by animateColorAsState(targetValue = MaterialTheme.colorScheme.onPrimaryContainer, animationSpec = tween(300))
    val animatedOnSurface by animateColorAsState(targetValue = MaterialTheme.colorScheme.onSurface, animationSpec = tween(300))
    val animatedOnSurfaceVariant by animateColorAsState(targetValue = MaterialTheme.colorScheme.onSurfaceVariant, animationSpec = tween(300))
    val animatedPrimary by animateColorAsState(targetValue = MaterialTheme.colorScheme.primary, animationSpec = tween(300))

    val cardRequester = remember { BringIntoViewRequester() }
    val currentSubjectId by rememberUpdatedState(subject.id)

    val initialMark = item.mark?.takeIf { it.subjectId.isEmpty() || it.subjectId == subject.id }
    var mcqText by remember(subject.id, item.student.rollNumber) { mutableStateOf(initialMark?.mcq?.toString() ?: "") }
    var writtenText by remember(subject.id, item.student.rollNumber) { mutableStateOf(initialMark?.written?.toString() ?: "") }
    var practicalText by remember(subject.id, item.student.rollNumber) { mutableStateOf(initialMark?.practical?.toString() ?: "") }

    var hasUserEdited by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
    var isMcqFocused by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
    var isWrittenFocused by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
    var isPracticalFocused by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
    var isAnyFieldFocused by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }

    LaunchedEffect(isAnyFieldFocused) {
        if (isAnyFieldFocused) {
            cardRequester.bringIntoView()
        }
    }

    LaunchedEffect(item.mark) {
        if (!hasUserEdited && !isAnyFieldFocused) {
            val syncedMark = item.mark?.takeIf { it.subjectId.isEmpty() || it.subjectId == currentSubjectId }
            mcqText = syncedMark?.mcq?.toString() ?: ""
            writtenText = syncedMark?.written?.toString() ?: ""
            practicalText = syncedMark?.practical?.toString() ?: ""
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

    fun parseAndValidate(input: String, max: Int): Int? {
        val normalized = normalizeDigits(input).trim()
        if (normalized.isEmpty()) return null
        val num = normalized.toIntOrNull() ?: return null
        if (num < 0 || num > max) return null
        return num
    }

    val flushMarks = {
        if (hasUserEdited) {
            val m = if (subject.hasMcq) parseAndValidate(mcqText, subject.maxMcq) else null
            val w = if (subject.hasWritten) parseAndValidate(writtenText, subject.maxWritten) else null
            val p = if (subject.hasPractical) parseAndValidate(practicalText, subject.maxPractical) else null

            val currentDbMcq = item.mark?.mcq
            val currentDbWritten = item.mark?.written
            val currentDbPractical = item.mark?.practical

            if (!(m == currentDbMcq && w == currentDbWritten && p == currentDbPractical)) {
                onMarkChanged(subject.id, m, w, p)
            }
            hasUserEdited = false
        }
    }

    val latestFlush by rememberUpdatedState(flushMarks)

    LaunchedEffect(mcqText, writtenText, practicalText) {
        if (hasUserEdited) {
            delay(500)
            latestFlush()
        }
    }

    DisposableEffect(subject.id, item.student.rollNumber) {
        onDispose {
            latestFlush()
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(cardRequester),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = animatedColor)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(animatedPrimaryContainer, shape = CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.student.rollNumber.toString(),
                        fontWeight = FontWeight.Bold,
                        color = animatedOnPrimaryContainer
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "${item.student.name} (Roll: ${item.student.rollNumber})",
                    style = MaterialTheme.typography.titleMedium,
                    color = animatedOnSurface
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (subject.hasMcq) {
                    var wasFocused by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
                    var maxWarningTrigger by remember(subject.id, item.student.rollNumber) { mutableStateOf(0) }
                    var showMaxWarning by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
                    LaunchedEffect(maxWarningTrigger) {
                        if (maxWarningTrigger > 0) {
                            showMaxWarning = true
                            delay(2000)
                            showMaxWarning = false
                        }
                    }
                    OutlinedTextField(
                        value = mcqText,
                        onValueChange = { newVal ->
                            val normalized = normalizeDigits(newVal).filter { it.isDigit() }
                            val num = normalized.toIntOrNull()
                            if (normalized.isEmpty() || (num != null && num >= 0 && num <= subject.maxMcq)) {
                                mcqText = normalized
                                hasUserEdited = true
                                showMaxWarning = false
                            } else {
                                maxWarningTrigger++
                            }
                        },
                        label = { Text("MCQ (${subject.maxMcq})", color = animatedOnSurfaceVariant) },
                        supportingText = if (showMaxWarning) {
                            { Text("Max ${subject.maxMcq}", color = MaterialTheme.colorScheme.error) }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier
                            .weight(1f)
                            .onFocusEvent { focusState ->
                                val isFocused = focusState.isFocused
                                isMcqFocused = isFocused
                                isAnyFieldFocused = isMcqFocused || isWrittenFocused || isPracticalFocused
                                if (wasFocused && !isFocused) {
                                    latestFlush()
                                }
                                wasFocused = isFocused
                            },
                        singleLine = true,
                        isError = (mcqText.toIntOrNull() ?: 0) > subject.maxMcq,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = animatedOnSurface,
                            unfocusedTextColor = animatedOnSurface,
                            focusedBorderColor = animatedPrimary,
                            unfocusedBorderColor = animatedOnSurfaceVariant,
                            focusedLabelColor = animatedPrimary,
                            unfocusedLabelColor = animatedOnSurfaceVariant
                        )
                    )
                }

                if (subject.hasWritten) {
                    var wasFocused by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
                    var maxWarningTrigger by remember(subject.id, item.student.rollNumber) { mutableStateOf(0) }
                    var showMaxWarning by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
                    LaunchedEffect(maxWarningTrigger) {
                        if (maxWarningTrigger > 0) {
                            showMaxWarning = true
                            delay(2000)
                            showMaxWarning = false
                        }
                    }
                    OutlinedTextField(
                        value = writtenText,
                        onValueChange = { newVal ->
                            val normalized = normalizeDigits(newVal).filter { it.isDigit() }
                            val num = normalized.toIntOrNull()
                            if (normalized.isEmpty() || (num != null && num >= 0 && num <= subject.maxWritten)) {
                                writtenText = normalized
                                hasUserEdited = true
                                showMaxWarning = false
                            } else {
                                maxWarningTrigger++
                            }
                        },
                        label = { Text("Written (${subject.maxWritten})", color = animatedOnSurfaceVariant) },
                        supportingText = if (showMaxWarning) {
                            { Text("Max ${subject.maxWritten}", color = MaterialTheme.colorScheme.error) }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier
                            .weight(1f)
                            .onFocusEvent { focusState ->
                                val isFocused = focusState.isFocused
                                isWrittenFocused = isFocused
                                isAnyFieldFocused = isMcqFocused || isWrittenFocused || isPracticalFocused
                                if (wasFocused && !isFocused) {
                                    latestFlush()
                                }
                                wasFocused = isFocused
                            },
                        singleLine = true,
                        isError = (writtenText.toIntOrNull() ?: 0) > subject.maxWritten,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = animatedOnSurface,
                            unfocusedTextColor = animatedOnSurface,
                            focusedBorderColor = animatedPrimary,
                            unfocusedBorderColor = animatedOnSurfaceVariant,
                            focusedLabelColor = animatedPrimary,
                            unfocusedLabelColor = animatedOnSurfaceVariant
                        )
                    )
                }

                if (subject.hasPractical) {
                    var wasFocused by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
                    var maxWarningTrigger by remember(subject.id, item.student.rollNumber) { mutableStateOf(0) }
                    var showMaxWarning by remember(subject.id, item.student.rollNumber) { mutableStateOf(false) }
                    LaunchedEffect(maxWarningTrigger) {
                        if (maxWarningTrigger > 0) {
                            showMaxWarning = true
                            delay(2000)
                            showMaxWarning = false
                        }
                    }
                    OutlinedTextField(
                        value = practicalText,
                        onValueChange = { newVal ->
                            val normalized = normalizeDigits(newVal).filter { it.isDigit() }
                            val num = normalized.toIntOrNull()
                            if (normalized.isEmpty() || (num != null && num >= 0 && num <= subject.maxPractical)) {
                                practicalText = normalized
                                hasUserEdited = true
                                showMaxWarning = false
                            } else {
                                maxWarningTrigger++
                            }
                        },
                        label = { Text("Prac (${subject.maxPractical})", color = animatedOnSurfaceVariant) },
                        supportingText = if (showMaxWarning) {
                            { Text("Max ${subject.maxPractical}", color = MaterialTheme.colorScheme.error) }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        modifier = Modifier
                            .weight(1f)
                            .onFocusEvent { focusState ->
                                val isFocused = focusState.isFocused
                                isPracticalFocused = isFocused
                                isAnyFieldFocused = isMcqFocused || isWrittenFocused || isPracticalFocused
                                if (wasFocused && !isFocused) {
                                    latestFlush()
                                }
                                wasFocused = isFocused
                            },
                        singleLine = true,
                        isError = (practicalText.toIntOrNull() ?: 0) > subject.maxPractical,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = animatedOnSurface,
                            unfocusedTextColor = animatedOnSurface,
                            focusedBorderColor = animatedPrimary,
                            unfocusedBorderColor = animatedOnSurfaceVariant,
                            focusedLabelColor = animatedPrimary,
                            unfocusedLabelColor = animatedOnSurfaceVariant
                        )
                    )
                }
            }
            if (item.mark?.mcq == null && item.mark?.written == null && item.mark?.practical == null) {
                Text(
                    text = "No marks entered",
                    style = MaterialTheme.typography.bodySmall,
                    color = animatedOnSurfaceVariant,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

private fun decodeAndCompressMarksheetPhoto(
    context: Context,
    uri: Uri,
    maxLongestSide: Int = 1600,
    jpegQuality: Int = 85
): ByteArray {
    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val width = info.size.width
            val height = info.size.height
            val longestSide = maxOf(width, height)
            if (longestSide > maxLongestSide && longestSide > 0) {
                val scale = maxLongestSide.toFloat() / longestSide.toFloat()
                val targetWidth = (width * scale).toInt().coerceAtLeast(1)
                val targetHeight = (height * scale).toInt().coerceAtLeast(1)
                decoder.setTargetSize(targetWidth, targetHeight)
            }
        }
    } else {
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        } ?: throw IllegalStateException("Could not open image stream")

        val outWidth = boundsOptions.outWidth
        val outHeight = boundsOptions.outHeight
        if (outWidth <= 0 || outHeight <= 0) {
            throw IllegalStateException("Invalid image dimensions")
        }

        var inSampleSize = 1
        val longestSide = maxOf(outWidth, outHeight)
        while ((longestSide / inSampleSize) > maxLongestSide) {
            inSampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
        }
        val sampled = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: throw IllegalStateException("Could not decode image stream")

        val sampledMax = maxOf(sampled.width, sampled.height)
        if (sampledMax > maxLongestSide && sampledMax > 0) {
            val scale = maxLongestSide.toFloat() / sampledMax.toFloat()
            val targetWidth = (sampled.width * scale).toInt().coerceAtLeast(1)
            val targetHeight = (sampled.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(sampled, targetWidth, targetHeight, true)
            if (scaled !== sampled) {
                sampled.recycle()
            }
            scaled
        } else {
            sampled
        }
    }

    try {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
        return baos.toByteArray()
    } finally {
        bitmap.recycle()
    }
}
