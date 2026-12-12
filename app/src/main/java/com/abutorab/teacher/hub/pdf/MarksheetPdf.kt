package com.abutorab.teacher.hub.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.DocumentsContract
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.format.DateFormat
import android.util.Log
import com.abutorab.teacher.hub.R
import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS
import com.abutorab.teacher.hub.domain.SubjectResult
import com.abutorab.teacher.hub.domain.TabulationRow
import com.abutorab.teacher.hub.util.NumeralFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.round

data class MarksheetRowSpec(
    val displayName: String,
    val subject: SubjectEntity?,
    val subjectResult: SubjectResult?
)

fun buildMarksheetRows(
    allSubjectsRaw: List<SubjectEntity>,
    row: TabulationRow
): List<MarksheetRowSpec> {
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

    return (realRows + placeholderRows).sortedBy { it.first }.map { it.second }
}

fun formatMarksheetMark(mark: Int?): String {
    if (mark == null) return "-"
    return mark.toString().padStart(2, '0')
}

fun formatMarksheetTotalMark(sr: SubjectResult?): String {
    if (sr == null || !sr.isEntered) return "-"
    return if (sr.total % 1.0 == 0.0) {
        sr.total.toInt().toString().padStart(2, '0')
    } else {
        CalculationUtils.formatMark(sr.total)
    }
}

fun isMarksheetComponentFailed(
    mark: Int?,
    max: Int?,
    componentCount: Int,
    subjectFailed: Boolean
): Boolean {
    if (max == null || max <= 0) return false
    if (componentCount <= 1) return subjectFailed
    val threshold = round(max / 3.0).toInt()
    return (mark ?: 0) < threshold
}

data class MarksheetTableMetrics(
    val rowHeightPt: Float,
    val fontSizePt: Float
)

object MarksheetPdf {
    const val PAGE_WIDTH_PT = 595
    const val PAGE_HEIGHT_PT = 842
    private const val MARGIN_X_PT = 36f
    private const val MARGIN_TOP_PT = 28f
    private const val MARGIN_BOTTOM_PT = 24f
    private const val HEADER_CARD_HEIGHT_PT = 158f
    private const val HEADER_TO_TABLE_GAP_PT = 14f
    private const val LEDGER_HEADER_HEIGHT_PT = 26f
    private const val LEDGER_TOTAL_ROW_HEIGHT_PT = 26f
    private const val FOOTER_HEIGHT_PT = 18f

    private const val FAIL_RED = 0xFFE53935.toInt()
    private const val PASS_TEAL = 0xFF00695C.toInt()
    private const val TEXT_DARK = 0xFF1C1B1F.toInt()
    private const val TEXT_MUTED = 0xFF5F6368.toInt()
    private const val PRIMARY_BLUE = 0xFF1A56DB.toInt()
    private const val CARD_BG = 0xFFF5F7FA.toInt()
    private const val TABLE_HEADER_BG = 0xFFEEF2F7.toInt()
    private const val BORDER_COLOR = 0xFFCFD6E0.toInt()

    fun paginateStudents(studentCount: Int): List<Int> {
        return if (studentCount <= 0) emptyList() else (0 until studentCount).toList()
    }

    fun computeTableMetrics(rowCount: Int, availableRowsHeightPt: Float): MarksheetTableMetrics {
        val safeCount = rowCount.coerceAtLeast(1)
        val maxRowHeight = 28f
        val minRowHeight = 16f
        val rawRowHeight = (availableRowsHeightPt / safeCount).coerceIn(minRowHeight, maxRowHeight)
        val fontSizePt = when {
            rawRowHeight >= 25f -> 10.5f
            rawRowHeight >= 22f -> 9.5f
            rawRowHeight >= 19f -> 8.5f
            else -> 7.5f
        }
        return MarksheetTableMetrics(rowHeightPt = rawRowHeight, fontSizePt = fontSizePt)
    }

    suspend fun writeSingleMarksheetPdfToUri(
        context: Context,
        uri: Uri,
        row: TabulationRow,
        allSubjectsRaw: List<SubjectEntity>,
        term: String,
        year: Int,
        schoolName: String,
        exportedAtMs: Long = System.currentTimeMillis()
    ) {
        writeAllMarksheetsPdfToUri(
            context = context,
            uri = uri,
            rows = listOf(row),
            allSubjectsRaw = allSubjectsRaw,
            term = term,
            year = year,
            schoolName = schoolName,
            exportedAtMs = exportedAtMs,
            onProgress = null
        )
    }

    suspend fun writeAllMarksheetsPdfToUri(
        context: Context,
        uri: Uri,
        rows: List<TabulationRow>,
        allSubjectsRaw: List<SubjectEntity>,
        term: String,
        year: Int,
        schoolName: String,
        exportedAtMs: Long = System.currentTimeMillis(),
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ) {
        try {
            if (rows.isEmpty()) {
                throw IllegalArgumentException("No student marksheets available to export.")
            }

            val document = PdfDocument()
            val logoBitmap = loadLogoBitmap(context)
            try {
                val usableWidth = PAGE_WIDTH_PT - (MARGIN_X_PT * 2f)
                val termText = when (term) {
                    "ARDHOBARSHIK" -> "অর্ধবার্ষিক"
                    "BARSHIK" -> "বার্ষিক"
                    "SOMONNITO" -> "সমন্বিত"
                    else -> term
                }
                val printDateStr = DateFormat.format("dd MMM yyyy", exportedAtMs).toString()
                val colWidths = listOf(
                    usableWidth - 280f, // Subject
                    54f,                // MCQ
                    54f,                // Written
                    54f,                // Practical
                    60f,                // Total
                    58f                 // Grade
                )

                rows.forEachIndexed { index, row ->
                    currentCoroutineContext().ensureActive()
                    val pageInfo = PdfDocument.PageInfo.Builder(
                        PAGE_WIDTH_PT,
                        PAGE_HEIGHT_PT,
                        index + 1
                    ).create()
                    val page = document.startPage(pageInfo)
                    val canvas = page.canvas

                    val marksheetRows = buildMarksheetRows(allSubjectsRaw, row)
                    drawStudentMarksheetPage(
                        canvas = canvas,
                        logoBitmap = logoBitmap,
                        row = row,
                        marksheetRows = marksheetRows,
                        colWidths = colWidths,
                        usableWidth = usableWidth,
                        schoolName = schoolName,
                        termText = termText,
                        year = year,
                        printDate = printDateStr,
                        pageNumber = index + 1,
                        totalPages = rows.size
                    )

                    document.finishPage(page)
                    onProgress?.invoke(index + 1, rows.size)
                }

                val outputStream = context.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Could not open selected PDF file.")
                outputStream.use { stream ->
                    document.writeTo(stream)
                }
            } finally {
                logoBitmap?.recycle()
                document.close()
            }
        } catch (t: Throwable) {
            try {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            } catch (_: Throwable) {
            }
            throw t
        }
    }

    private fun loadLogoBitmap(context: Context): Bitmap? {
        return try {
            BitmapFactory.decodeResource(context.resources, R.drawable.school_logo)
        } catch (e: Exception) {
            Log.e("MarksheetPdf", "Load logo failed: ${e::class.java.simpleName}")
            null
        }
    }

    private fun drawStudentMarksheetPage(
        canvas: Canvas,
        logoBitmap: Bitmap?,
        row: TabulationRow,
        marksheetRows: List<MarksheetRowSpec>,
        colWidths: List<Float>,
        usableWidth: Float,
        schoolName: String,
        termText: String,
        year: Int,
        printDate: String,
        pageNumber: Int,
        totalPages: Int
    ) {
        val leftX = MARGIN_X_PT
        val headerTop = MARGIN_TOP_PT

        drawHeaderAndSummaryCard(
            canvas = canvas,
            logoBitmap = logoBitmap,
            row = row,
            schoolName = schoolName,
            termText = termText,
            year = year,
            leftX = leftX,
            topY = headerTop,
            width = usableWidth
        )

        val tableTop = headerTop + HEADER_CARD_HEIGHT_PT + HEADER_TO_TABLE_GAP_PT
        val availableRowsHeight = (
            PAGE_HEIGHT_PT -
                MARGIN_BOTTOM_PT -
                FOOTER_HEIGHT_PT -
                8f -
                tableTop -
                LEDGER_HEADER_HEIGHT_PT -
                LEDGER_TOTAL_ROW_HEIGHT_PT
            ).coerceAtLeast(100f)

        val metrics = computeTableMetrics(marksheetRows.size, availableRowsHeight)

        drawSubjectLedger(
            canvas = canvas,
            row = row,
            marksheetRows = marksheetRows,
            colWidths = colWidths,
            metrics = metrics,
            leftX = leftX,
            topY = tableTop,
            width = usableWidth
        )

        drawFooter(
            canvas = canvas,
            leftX = leftX,
            usableWidth = usableWidth,
            year = year,
            printDate = printDate,
            pageNumber = pageNumber,
            totalPages = totalPages
        )
    }

    private fun drawHeaderAndSummaryCard(
        canvas: Canvas,
        logoBitmap: Bitmap?,
        row: TabulationRow,
        schoolName: String,
        termText: String,
        year: Int,
        leftX: Float,
        topY: Float,
        width: Float
    ) {
        val cardRect = RectF(leftX, topY, leftX + width, topY + HEADER_CARD_HEIGHT_PT)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CARD_BG
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BORDER_COLOR
            style = Paint.Style.STROKE
            strokeWidth = 0.9f
        }
        canvas.drawRoundRect(cardRect, 10f, 10f, bgPaint)
        canvas.drawRoundRect(cardRect, 10f, 10f, borderPaint)

        val innerPad = 14f
        var textStartX = leftX + innerPad
        val contentTop = topY + innerPad

        if (logoBitmap != null && !logoBitmap.isRecycled) {
            val logoSize = 36f
            val dest = RectF(textStartX, contentTop, textStartX + logoSize, contentTop + logoSize)
            canvas.drawBitmap(logoBitmap, null, dest, null)
            textStartX += logoSize + 10f
        }

        val schoolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val placePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 9.5f
        }
        val yearBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 9.5f
            textAlign = Paint.Align.RIGHT
        }

        canvas.drawText(schoolName, textStartX, contentTop + 14f, schoolPaint)
        canvas.drawText("Mirsarai, Chattogram", textStartX, contentTop + 28f, placePaint)
        canvas.drawText("Academic Year: $year", leftX + width - innerPad, contentTop + 14f, yearBadgePaint)

        val dividerY = contentTop + 42f
        val dividerPaint = Paint().apply {
            color = BORDER_COLOR
            strokeWidth = 0.8f
        }
        canvas.drawLine(leftX + innerPad, dividerY, leftX + width - innerPad, dividerY, dividerPaint)

        val studentNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 14.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val studentSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 10f
        }

        canvas.drawText(row.student.name, leftX + innerPad, dividerY + 20f, studentNamePaint)
        val rollStr = "Roll ${row.student.rollNumber}"
        val subtitle = if (termText.isNotEmpty()) "$rollStr · $termText" else rollStr
        canvas.drawText(subtitle, leftX + innerPad, dividerY + 34f, studentSubPaint)

        val statsTop = dividerY + 52f
        val isNoMarks = row.finalGrade == "-"
        val slotWidth = (width - innerPad * 2f) / 4

        fun drawStat(slotIndex: Int, value: String, label: String, valueColor: Int, valueSize: Float = 14f) {
            val centerX = leftX + innerPad + slotWidth * slotIndex + slotWidth / 2f
            val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = valueColor
                textSize = valueSize
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = TEXT_MUTED
                textSize = 8.5f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(value, centerX, statsTop + 16f, valPaint)
            canvas.drawText(label, centerX, statsTop + 30f, lblPaint)
        }

        drawStat(
            slotIndex = 0,
            value = NumeralFormat.localize(CalculationUtils.formatMark(row.totalMarks), true),
            label = "Total",
            valueColor = PASS_TEAL
        )
        drawStat(
            slotIndex = 1,
            value = if (isNoMarks) "-" else "%.2f".format(row.finalGpa),
            label = "GPA",
            valueColor = PASS_TEAL
        )
        drawStat(
            slotIndex = 2,
            value = if (!isNoMarks && row.failedSubjectCount > 0) "${row.failedSubjectCount}F" else row.finalGrade,
            label = "Grade",
            valueColor = if (!isNoMarks && row.failedSubjectCount > 0) FAIL_RED else PASS_TEAL
        )
        drawStat(
            slotIndex = 3,
            value = if (row.meritPosition <= 0) "-" else row.meritPosition.toString(),
            label = "Rank",
            valueColor = PASS_TEAL
        )
    }

    private fun drawSubjectLedger(
        canvas: Canvas,
        row: TabulationRow,
        marksheetRows: List<MarksheetRowSpec>,
        colWidths: List<Float>,
        metrics: MarksheetTableMetrics,
        leftX: Float,
        topY: Float,
        width: Float
    ) {
        val totalTableHeight = LEDGER_HEADER_HEIGHT_PT +
            (marksheetRows.size * metrics.rowHeightPt) +
            LEDGER_TOTAL_ROW_HEIGHT_PT

        val cardRect = RectF(leftX, topY, leftX + width, topY + totalTableHeight)
        val whiteFill = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val borderPaint = Paint().apply {
            color = BORDER_COLOR
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        }
        val headerBgPaint = Paint().apply {
            color = TABLE_HEADER_BG
            style = Paint.Style.FILL
        }

        canvas.drawRect(cardRect, whiteFill)
        canvas.drawRect(RectF(leftX, topY, leftX + width, topY + LEDGER_HEADER_HEIGHT_PT), headerBgPaint)

        val headerTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRIMARY_BLUE
            textSize = (metrics.fontSizePt - 0.5f).coerceAtLeast(7.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val headers = listOf("বিষয়", "নৈর্ব্যঃ", "রচনা", "ব্যঃ", "মোট", "গ্রেড")
        var hx = leftX
        headers.forEachIndexed { idx, title ->
            val w = colWidths[idx]
            val align = if (idx == 0) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER
            drawStaticCellText(canvas, title, headerTextPaint, hx, topY, w, LEDGER_HEADER_HEIGHT_PT, align)
            hx += w
        }

        val dividerPaint = Paint().apply {
            color = BORDER_COLOR
            strokeWidth = 0.6f
        }
        canvas.drawLine(leftX, topY + LEDGER_HEADER_HEIGHT_PT, leftX + width, topY + LEDGER_HEADER_HEIGHT_PT, dividerPaint)

        val darkPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = metrics.fontSizePt
        }
        val mutedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = metrics.fontSizePt
        }
        val failPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = FAIL_RED
            textSize = metrics.fontSizePt
        }
        val passPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PASS_TEAL
            textSize = metrics.fontSizePt
        }
        val boldDarkPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = metrics.fontSizePt
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        var currentY = topY + LEDGER_HEADER_HEIGHT_PT
        marksheetRows.forEachIndexed { idx, rowSpec ->
            val subj = rowSpec.subject
            val sr = rowSpec.subjectResult
            val isEntered = sr?.isEntered == true
            val isFailed = isEntered && sr!!.grade.point == 0.0
            val componentCount = subj?.let {
                listOfNotNull(
                    if (it.hasMcq) it.maxMcq else null,
                    if (it.hasWritten) it.maxWritten else null,
                    if (it.hasPractical) it.maxPractical else null
                ).size
            } ?: 0

            val cells: List<Pair<String, TextPaint>> = listOf(
                rowSpec.displayName to if (!isEntered) mutedPaint else darkPaint,
                NumeralFormat.localize(formatMarksheetMark(sr?.activeMcq), true) to
                    if (isEntered && subj?.hasMcq == true && isMarksheetComponentFailed(sr?.activeMcq, subj.maxMcq, componentCount, isFailed)) failPaint else darkPaint,
                NumeralFormat.localize(formatMarksheetMark(sr?.activeWritten), true) to
                    if (isEntered && subj?.hasWritten == true && isMarksheetComponentFailed(sr?.activeWritten, subj.maxWritten, componentCount, isFailed)) failPaint else darkPaint,
                NumeralFormat.localize(formatMarksheetMark(sr?.activePractical), true) to
                    if (isEntered && subj?.hasPractical == true && isMarksheetComponentFailed(sr?.activePractical, subj.maxPractical, componentCount, isFailed)) failPaint else darkPaint,
                NumeralFormat.localize(formatMarksheetTotalMark(sr), true) to
                    if (isFailed) failPaint else darkPaint,
                (if (!isEntered) "-" else sr!!.grade.letter) to
                    if (isFailed) failPaint else passPaint
            )

            var cx = leftX
            cells.forEachIndexed { colIndex, (cellText, cellPaint) ->
                val w = colWidths[colIndex]
                val align = if (colIndex == 0) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER
                drawStaticCellText(canvas, cellText, cellPaint, cx, currentY, w, metrics.rowHeightPt, align)
                cx += w
            }

            currentY += metrics.rowHeightPt
            if (idx < marksheetRows.lastIndex) {
                canvas.drawLine(leftX + 8f, currentY, leftX + width - 8f, currentY, dividerPaint)
            }
        }

        val heavyDividerPaint = Paint().apply {
            color = TEXT_MUTED
            strokeWidth = 1.4f
        }
        canvas.drawLine(leftX, currentY, leftX + width, currentY, heavyDividerPaint)

        // Bottom Total Row ("মোট নম্বর-")
        drawStaticCellText(
            canvas = canvas,
            text = "মোট নম্বর-",
            paint = boldDarkPaint,
            cellX = leftX,
            cellY = currentY,
            cellWidth = colWidths[0],
            cellHeight = LEDGER_TOTAL_ROW_HEIGHT_PT,
            alignment = Layout.Alignment.ALIGN_OPPOSITE
        )
        val totalColX = leftX + colWidths[0] + colWidths[1] + colWidths[2] + colWidths[3]
        drawStaticCellText(
            canvas = canvas,
            text = NumeralFormat.localize(CalculationUtils.formatMark(row.totalMarks), true),
            paint = boldDarkPaint,
            cellX = totalColX,
            cellY = currentY,
            cellWidth = colWidths[4],
            cellHeight = LEDGER_TOTAL_ROW_HEIGHT_PT,
            alignment = Layout.Alignment.ALIGN_CENTER
        )

        canvas.drawRect(cardRect, borderPaint)
    }

    private fun drawFooter(
        canvas: Canvas,
        leftX: Float,
        usableWidth: Float,
        year: Int,
        printDate: String,
        pageNumber: Int,
        totalPages: Int
    ) {
        val footerY = PAGE_HEIGHT_PT - MARGIN_BOTTOM_PT
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 8.5f
        }
        canvas.drawText("Page $pageNumber of $totalPages  •  Session $year", leftX, footerY, footerPaint)
        footerPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Printed: $printDate", leftX + usableWidth, footerY, footerPaint)
    }

    private fun drawStaticCellText(
        canvas: Canvas,
        text: CharSequence,
        paint: TextPaint,
        cellX: Float,
        cellY: Float,
        cellWidth: Float,
        cellHeight: Float,
        alignment: Layout.Alignment
    ) {
        val paddingX = 6f
        val innerWidth = (cellWidth - paddingX * 2f).toInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, innerWidth)
            .setAlignment(alignment)
            .setIncludePad(false)
            .setMaxLines(1)
            .build()
        val yOffset = ((cellHeight - layout.height) / 2f).coerceAtLeast(1f)
        canvas.save()
        canvas.translate(cellX + paddingX, cellY + yOffset)
        canvas.clipRect(0f, 0f, innerWidth.toFloat(), (cellHeight - yOffset).coerceAtLeast(1f))
        layout.draw(canvas)
        canvas.restore()
    }
}
