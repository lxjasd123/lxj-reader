package com.lxj.reader.model

import com.lxj.reader.engine.spreadsheet.columnIndexToName
import com.lxj.reader.engine.spreadsheet.formatCellAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchAndBookmarkModelTest {

    @Test
    fun navigationTargetRoundTripsToJson() {
        val pdfTarget = NavigationTarget.PdfPage(pageIndex = 7, yFraction = 0.25f)
        assertEquals(pdfTarget, NavigationTarget.fromJson(pdfTarget.toJson()))

        val richTarget = NavigationTarget.RichBlockTarget(blockIndex = 42, charOffset = 10)
        assertEquals(richTarget, NavigationTarget.fromJson(richTarget.toJson()))

        val sheetTarget = NavigationTarget.SheetCellTarget(sheetIndex = 2, row = 15, col = 4)
        assertEquals(sheetTarget, NavigationTarget.fromJson(sheetTarget.toJson()))

        assertNull(NavigationTarget.fromJson("{}"))
        assertNull(NavigationTarget.fromJson("invalid-json"))
    }

    @Test
    fun formatsExcelColumnLettersAndAddresses() {
        assertEquals("A", columnIndexToName(0))
        assertEquals("Z", columnIndexToName(25))
        assertEquals("AA", columnIndexToName(26))
        assertEquals("AB", columnIndexToName(27))
        assertEquals("B14", formatCellAddress(13, 1))
    }

    @Test
    fun mapsExtensionsToDocumentFormats() {
        assertEquals(DocumentFormat.PDF, DocumentFormat.fromExtension("PDF"))
        assertEquals(DocumentFormat.WPS, DocumentFormat.fromExtension(".wps"))
        assertEquals(DocumentFormat.ET, DocumentFormat.fromExtension("et"))
        assertEquals(DocumentFormat.MARKDOWN, DocumentFormat.fromExtension("markdown"))
        assertNull(DocumentFormat.fromExtension("exe"))
    }
}
