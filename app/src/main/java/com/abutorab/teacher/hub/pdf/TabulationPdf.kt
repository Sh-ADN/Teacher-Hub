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
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import com.abutorab.teacher.hub.R
import com.abutorab.teacher.hub.data.CalculationUtils
import com.abutorab.teacher.hub.data.MarkEntity
import com.abutorab.teacher.hub.data.SubjectEntity
import com.abutorab.teacher.hub.domain.PREDEFINED_SUBJECTS
import com.abutorab.teacher.hub.domain.TabulationRow
import com.abutorab.teacher.hub.util.NumeralFormat
import kotlin.math.floor

data class PdfColumnLayout(
    val widths: List<Float>,
    val fontSizePt: Float
)

object TabulationPdf {
    const val PAGE_WIDTH_PT = 842
    const val PAGE_HEIGHT_PT = 595
    private const val MARGIN_HORIZONTAL_PT = 24f
    private const val MARGIN_TOP_PT = 20f
    private const val MARGIN_BOTTOM_PT = 20f
    private const val HEADER_BLOCK_HEIGHT_PT = 56f
    private const val COLUMN_HEADER_HEIGHT_PT = 34f
    private const val FOOTER_HEIGHT_PT = 18f
    private const val ROW_HEIGHT_PT = 24f

    private const val FAIL_RED = 0xFFE53935.toInt()
    private const val FAIL_DARK_RED = 0xFFB71C1C.toInt()
    private const val TEXT_DARK = 0xFF1C1B1F.toInt()
    private const val TEXT_MUTED = 0xFF5F6368.toInt()
    private const val HEADER_BG = 0xFFEEF2F7.toInt()
    private const val ALT_ROW_BG = 0xFFFAFBFC.toInt()
    private const val BORDER_COLOR = 0xFFCCD2DA.toInt()

    fun paginate(rowCount: Int, rowsPerPage: Int): List<IntRange> {
        val safePerPage = rowsPerPage.coerceAtLeast(1)
        if (rowCount <= 0) return listOf(IntRange.EMPTY)
        val pages = mutableListOf<IntRange>()
        var start = 0
        while (start < rowCount) {
            val endExclusive = minOf(start + safePerPage, rowCount)
            pages.add(start until endExclusive)
            start = endExclusive
        }
        return pages
    }

    fun columnWidths(
        subjectCount: Int,
        availableWidth: Float,
        isSomonnito: Boolean = false,
        baseFontSizePt: Float = 9.0f,
        minFontSizePt: Float = 6.0f
    ): PdfColumnLayout {
        val subjectBaseWidth = if (isSomonnito) 64f else 54f
        val baseWidths = buildList {
            add(28f) // Roll
            add(88f) // Name
            repeat(subjectCount) { add(subjectBaseWidth) }
            add(36f) // Total
            add(32f) // GPA
            add(32f) // Grade
            add(38f) // Merit
        }

        val steps = generateSequence(baseFontSizePt) { prev ->
            val next = prev - 0.5f
            if (next >= minFontSizePt - 0.001f) next else null
        }.toList()

        for (fontPt in steps) {
            val scale = fontPt / baseFontSizePt
            val candidate = baseWidths.map { it * scale }
            val sum = candidate.sum()
            if (sum <= availableWidth) {
                val extra = availableWidth - sum
                val expanded = if (extra > 0f && sum > 0f) {
                    candidate.map { w -> w + extra * (w / sum) }
                } else {
                    candidate
                }
                return PdfColumnLayout(widths = expanded, fontSizePt = fontPt)
            }
        }

        val minScale = minFontSizePt / baseFontSizePt
        val minCandidate = baseWidths.map { it * minScale }
        val minSum = minCandidate.sum().coerceAtLeast(1f)
        val fitted = minCandidate.map { it * (availableWidth / minSum) }
        return PdfColumnLayout(widths = fitted, fontSizePt = minFontSizePt)
    }

    fun rowsPerPageForLayout(): Int {
        val availableTableHeight = PAGE_HEIGHT_PT -
            MARGIN_TOP_PT -
            HEADER_BLOCK_HEIGHT_PT -
            COLUMN_HEADER_HEIGHT_PT -
            FOOTER_HEIGHT_PT -
            MARGIN_BOTTOM_PT -
            8f
        return floor(availableTableHeight / ROW_HEIGHT_PT).toInt().coerceAtLeast(1)
    }

    fun writePdfToUri(
        context: Context,
        uri: Uri,
        rows: List<TabulationRow>,
        subjects: List<SubjectEntity>,
        ardhoMarks: List<MarkEntity>,
        barshikMarks: List<MarkEntity>,
        term: String,
        year: Int,
        ardhoPercent: Int,
        schoolName: String,
        exportedAtMs: Long = System.currentTimeMillis()
    ) {
        val document = PdfDocument()
        val logoBitmap = loadLogoBitmap(context)
        try {
            val usableWidth = PAGE_WIDTH_PT - (MARGIN_HORIZONTAL_PT * 2f)
            val isSomonnito = term == "SOMONNITO"
            val colLayout = columnWidths(
                subjectCount = subjects.size,
                availableWidth = usableWidth,
                isSomonnito = isSomonnito
            )
            val rowsPerPage = rowsPerPageForLayout()
            val pages = paginate(rows.size, rowsPerPage)
            val totalPages = pages.size

            val ardhoMap = ardhoMarks.associateBy { it.rollNumber to it.subjectId }
            val barshikMap = barshikMarks.associateBy { it.rollNumber to it.subjectId }

            val termDisplay = when (term) {
                "ARDHOBARSHIK" -> "অর্ধবার্ষিক"
                "BARSHIK" -> "বার্ষিক"
                "SOMONNITO" -> "সমন্বিত"
                else -> term
            }
            val printDateStr = DateFormat.format("dd MMM yyyy", exportedAtMs).toString()

            val headers = buildList {
                add("রোল")
                add("নাম")
                subjects.forEach { subj ->
                    add(PREDEFINED_SUBJECTS.find { it.id == subj.id }?.bengaliTitle ?: subj.title)
                }
                add("মোট")
                add("জিপিএ")
                add("গ্রেড")
                add("মেধা স্থান")
            }

            pages.forEachIndexed { pageIndex, rowRange ->
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH_PT, PAGE_HEIGHT_PT, pageIndex + 1).create()
                val page = document.startPage(pageInfo)
                val canvas = page.canvas

                drawPageHeader(
                    canvas = canvas,
                    logoBitmap = logoBitmap,
                    schoolName = schoolName,
                    titleLine = "Tabulation Sheet - $termDisplay - $year",
                    usableWidth = usableWidth
                )

                val headerTop = MARGIN_TOP_PT + HEADER_BLOCK_HEIGHT_PT
                drawColumnHeaders(
                    canvas = canvas,
                    headers = headers,
                    widths = colLayout.widths,
                    fontSizePt = colLayout.fontSizePt,
                    topY = headerTop
                )

                var rowTop = headerTop + COLUMN_HEADER_HEIGHT_PT
                if (rowRange.isEmpty()) {
                    drawEmptyNotice(canvas, rowTop, usableWidth, colLayout.fontSizePt)
                } else {
                    var visualIndex = 0
                    for (idx in rowRange) {
                        drawDataRow(
                            canvas = canvas,
                            rowData = rows[idx],
                            subjects = subjects,
                            ardhoMap = ardhoMap,
                            barshikMap = barshikMap,
                            isSomonnito = isSomonnito,
                            ardhoPercent = ardhoPercent,
                            widths = colLayout.widths,
                            fontSizePt = colLayout.fontSizePt,
                            topY = rowTop,
                            alternateBg = (visualIndex % 2 == 1)
                        )
                        rowTop += ROW_HEIGHT_PT
                        visualIndex++
                    }
                }

                drawPageFooter(
                    canvas = canvas,
                    pageNumber = pageIndex + 1,
                    totalPages = totalPages,
                    printDate = printDateStr,
                    usableWidth = usableWidth
                )

                document.finishPage(page)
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
    }

    private fun loadLogoBitmap(context: Context): Bitmap? {
        return try {
            BitmapFactory.decodeResource(context.resources, R.drawable.school_logo)
        } catch (_: Exception) {
            null
        }
    }

    private fun drawPageHeader(
        canvas: Canvas,
        logoBitmap: Bitmap?,
        schoolName: String,
        titleLine: String,
        usableWidth: Float
    ) {
        val leftX = MARGIN_HORIZONTAL_PT
        val topY = MARGIN_TOP_PT
        var textStartX = leftX

        if (logoBitmap != null && !logoBitmap.isRecycled) {
            val logoSize = 38f
            val dest = RectF(leftX, topY, leftX + logoSize, topY + logoSize)
            canvas.drawBitmap(logoBitmap, null, dest, null)
            textStartX += logoSize + 10f
        }

        val schoolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val placePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 9.5f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 10.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        canvas.drawText(schoolName, textStartX, topY + 13f, schoolPaint)
        canvas.drawText("Mirsarai, Chattogram", textStartX, topY + 26f, placePaint)
        canvas.drawText(titleLine, textStartX, topY + 41f, titlePaint)

        val dividerPaint = Paint().apply {
            color = BORDER_COLOR
            strokeWidth = 0.8f
        }
        canvas.drawLine(leftX, topY + HEADER_BLOCK_HEIGHT_PT - 6f, leftX + usableWidth, topY + HEADER_BLOCK_HEIGHT_PT - 6f, dividerPaint)
    }

    private fun drawColumnHeaders(
        canvas: Canvas,
        headers: List<String>,
        widths: List<Float>,
        fontSizePt: Float,
        topY: Float
    ) {
        val bgPaint = Paint().apply {
            color = HEADER_BG
            style = Paint.Style.FILL
        }
        val borderPaint = Paint().apply {
            color = BORDER_COLOR
            style = Paint.Style.STROKE
            strokeWidth = 0.6f
        }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = fontSizePt
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        var x = MARGIN_HORIZONTAL_PT
        headers.forEachIndexed { index, title ->
            val w = widths[index]
            val rect = RectF(x, topY, x + w, topY + COLUMN_HEADER_HEIGHT_PT)
            canvas.drawRect(rect, bgPaint)
            canvas.drawRect(rect, borderPaint)
            val alignment = if (index == 1) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER
            drawStaticCellText(canvas, title, textPaint, x, topY, w, COLUMN_HEADER_HEIGHT_PT, alignment)
            x += w
        }
    }

    private fun drawDataRow(
        canvas: Canvas,
        rowData: TabulationRow,
        subjects: List<SubjectEntity>,
        ardhoMap: Map<Pair<Int, String>, MarkEntity>,
        barshikMap: Map<Pair<Int, String>, MarkEntity>,
        isSomonnito: Boolean,
        ardhoPercent: Int,
        widths: List<Float>,
        fontSizePt: Float,
        topY: Float,
        alternateBg: Boolean
    ) {
        val bgPaint = Paint().apply {
            color = if (alternateBg) ALT_ROW_BG else Color.WHITE
            style = Paint.Style.FILL
        }
        val borderPaint = Paint().apply {
            color = BORDER_COLOR
            style = Paint.Style.STROKE
            strokeWidth = 0.5f
        }
        val normalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = fontSizePt
        }
        val failPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = FAIL_RED
            textSize = fontSizePt
        }
        val mutedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = fontSizePt
        }

        var colIdx = 0
        var x = MARGIN_HORIZONTAL_PT

        fun nextCell(text: CharSequence, paint: TextPaint = normalPaint, alignStart: Boolean = false) {
            val w = widths[colIdx++]
            val rect = RectF(x, topY, x + w, topY + ROW_HEIGHT_PT)
            canvas.drawRect(rect, bgPaint)
            canvas.drawRect(rect, borderPaint)
            val alignment = if (alignStart) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER
            drawStaticCellText(canvas, text, paint, x, topY, w, ROW_HEIGHT_PT, alignment)
            x += w
        }

        // Roll & Name
        nextCell(NumeralFormat.localize(rowData.student.rollNumber.toString(), true))
        nextCell(rowData.student.name, alignStart = true)

        // Subjects
        subjects.forEach { subj ->
            val sr = rowData.results[subj.id]
            if (isSomonnito) {
                if (sr?.isEntered != true) {
                    nextCell("-")
                } else {
                    val key = rowData.student.rollNumber to subj.id
                    val ardhoMark = ardhoMap[key]
                    val barshikMark = barshikMap[key]
                    val ardhoTotal = CalculationUtils.getActiveTotal(ardhoMark, subj)
                    val barshikTotal = CalculationUtils.getActiveTotal(barshikMark, subj)
                    val exactTotalStr = CalculationUtils.formatMark(sr.total)

                    val prefix = if (ardhoPercent == 50) {
                        NumeralFormat.localize("${ardhoTotal + barshikTotal}÷2=", true)
                    } else {
                        NumeralFormat.localize("$ardhoTotal($ardhoPercent%)+$barshikTotal(${100 - ardhoPercent}%)=", true)
                    }
                    val totalPart = NumeralFormat.localize(exactTotalStr, true)
                    val isFail = sr.grade.point == 0.0

                    val ssb = SpannableStringBuilder(prefix)
                    val start = ssb.length
                    ssb.append(totalPart)
                    if (isFail) {
                        ssb.setSpan(ForegroundColorSpan(FAIL_DARK_RED), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ssb.setSpan(UnderlineSpan(), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        ssb.setSpan(StyleSpan(Typeface.BOLD), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    nextCell(ssb)
                }
            } else {
                if (sr?.isEntered != true) {
                    nextCell("-")
                } else {
                    val textParts = mutableListOf<String>()
                    if (subj.hasMcq) textParts.add(sr.mcq?.toString() ?: "-")
                    if (subj.hasWritten) textParts.add(sr.written?.toString() ?: "-")
                    if (subj.hasPractical) textParts.add(sr.practical?.toString() ?: "-")
                    val text = if (textParts.isEmpty()) {
                        CalculationUtils.formatMark(sr.total)
                    } else {
                        textParts.joinToString("+") + if (textParts.size > 1) "=${CalculationUtils.formatMark(sr.total)}" else ""
                    }
                    val localized = NumeralFormat.localize(text, true)
                    val isFail = sr.grade.point == 0.0
                    nextCell(localized, paint = if (isFail) failPaint else normalPaint)
                }
            }
        }

        // Total
        nextCell(NumeralFormat.localize(CalculationUtils.formatMark(rowData.totalMarks), true))

        // GPA + Grade (merged when incomplete, matching on-screen table)
        if (rowData.isIncomplete) {
            val gpaWidth = widths[colIdx]
            val gradeWidth = widths[colIdx + 1]
            colIdx += 2
            val mergedWidth = gpaWidth + gradeWidth
            val rect = RectF(x, topY, x + mergedWidth, topY + ROW_HEIGHT_PT)
            canvas.drawRect(rect, bgPaint)
            canvas.drawRect(rect, borderPaint)
            drawStaticCellText(canvas, rowData.incompleteLabel, mutedPaint, x, topY, mergedWidth, ROW_HEIGHT_PT, Layout.Alignment.ALIGN_CENTER)
            x += mergedWidth
        } else {
            val isNoMarks = rowData.finalGrade == "-"
            nextCell(if (isNoMarks) "-" else rowData.finalGpa.toString())
            nextCell(
                rowData.finalGrade,
                paint = if (rowData.finalGpa == 0.0 && !isNoMarks) failPaint else normalPaint
            )
        }

        // Merit
        nextCell(NumeralFormat.localize(if (rowData.meritPosition <= 0) "-" else rowData.meritPosition.toString(), true))
    }

    private fun drawEmptyNotice(canvas: Canvas, topY: Float, usableWidth: Float, fontSizePt: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = fontSizePt
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("No data available.", MARGIN_HORIZONTAL_PT + usableWidth / 2f, topY + 20f, paint)
    }

    private fun drawPageFooter(
        canvas: Canvas,
        pageNumber: Int,
        totalPages: Int,
        printDate: String,
        usableWidth: Float
    ) {
        val footerY = PAGE_HEIGHT_PT - MARGIN_BOTTOM_PT
        val leftX = MARGIN_HORIZONTAL_PT
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 8.5f
        }
        canvas.drawText("Page $pageNumber of $totalPages", leftX, footerY, footerPaint)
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
        val paddingX = 2.5f
        val innerWidth = (cellWidth - paddingX * 2f).toInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, innerWidth)
            .setAlignment(alignment)
            .setIncludePad(false)
            .setMaxLines(2)
            .build()
        val yOffset = ((cellHeight - layout.height) / 2f).coerceAtLeast(1f)
        canvas.save()
        canvas.translate(cellX + paddingX, cellY + yOffset)
        canvas.clipRect(0f, 0f, innerWidth.toFloat(), (cellHeight - yOffset).coerceAtLeast(1f))
        layout.draw(canvas)
        canvas.restore()
    }
}
