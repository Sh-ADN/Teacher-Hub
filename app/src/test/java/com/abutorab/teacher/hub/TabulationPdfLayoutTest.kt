package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.pdf.TabulationPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabulationPdfLayoutTest {

    @Test
    fun zeroRowsGivesOneEmptyPage() {
        val pages = TabulationPdf.paginate(rowCount = 0, rowsPerPage = 15)

        assertEquals(1, pages.size)
        assertTrue(pages[0].isEmpty())
    }

    @Test
    fun oneRowGivesOnePageWithIndexZero() {
        val pages = TabulationPdf.paginate(rowCount = 1, rowsPerPage = 15)

        assertEquals(1, pages.size)
        assertEquals(listOf(0), pages[0].toList())
    }

    @Test
    fun rowsPerPagePlusOneGivesTwoPagesAndEveryRowIndexAppearsOnce() {
        val rowsPerPage = 14
        val totalRows = rowsPerPage + 1

        val pages = TabulationPdf.paginate(rowCount = totalRows, rowsPerPage = rowsPerPage)

        assertEquals(2, pages.size)
        assertEquals(rowsPerPage, pages[0].toList().size)
        assertEquals(1, pages[1].toList().size)
        assertEquals((0 until totalRows).toList(), pages.flatten())
    }

    @Test
    fun columnWidthsNeverDropsColumnsAndShrinksFontDownTo6Pt() {
        val subjectCount = 14
        val availableWidth = 794f

        val layout = TabulationPdf.columnWidths(
            subjectCount = subjectCount,
            availableWidth = availableWidth
        )

        assertEquals(2 + subjectCount + 4, layout.widths.size)
        assertEquals(availableWidth, layout.widths.sum(), 0.5f)
        assertTrue(layout.fontSizePt >= 6.0f)
        assertTrue(layout.fontSizePt < 9.0f)
    }
}
