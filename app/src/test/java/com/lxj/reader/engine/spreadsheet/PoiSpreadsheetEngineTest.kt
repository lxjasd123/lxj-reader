package com.lxj.reader.engine.spreadsheet

import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.EngineError
import kotlinx.coroutines.test.runTest
import org.apache.poi.common.usermodel.HyperlinkType
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.FileOutputStream

class PoiSpreadsheetEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val engine = PoiSpreadsheetEngine()

    @Test
    fun parsesXlsxSheetsFreezePanesMergedCellsColorsFormulasAndLinks() = runTest {
        val file = tempFolder.newFile("budget.xlsx")
        XSSFWorkbook().use { wb ->
            val s1 = wb.createSheet("汇总表")
            s1.createFreezePane(1, 1)

            val headerStyle = wb.createCellStyle().apply {
                fillPattern = FillPatternType.SOLID_FOREGROUND
                setFillForegroundColor(XSSFColor(byteArrayOf(0xD9.toByte(), 0xEA.toByte(), 0xD3.toByte()), null))
                val f = wb.createFont().apply { bold = true }
                setFont(f)
            }

            val r0 = s1.createRow(0)
            r0.createCell(0).apply {
                setCellValue("项目名称")
                cellStyle = headerStyle
            }
            r0.createCell(1).apply {
                setCellValue("金额")
                cellStyle = headerStyle
            }
            s1.addMergedRegion(CellRangeAddress(0, 0, 1, 2))

            val r1 = s1.createRow(1)
            r1.createCell(0).setCellValue("办公采购")
            r1.createCell(1).setCellValue(1250.5)
            val link = wb.creationHelper.createHyperlink(HyperlinkType.URL).apply {
                address = "https://finance.example.org/item/1"
            }
            r1.createCell(2).apply {
                setCellValue("查看明细")
                hyperlink = link
            }

            val s2 = wb.createSheet("明细表")
            s2.createRow(0).createCell(0).setCellValue("关键字目标单元格")

            FileOutputStream(file).use { wb.write(it) }
        }

        val doc = engine.load(file, DocumentFormat.XLSX, "budget.xlsx").getOrThrow()

        assertEquals(2, doc.sheets.size)
        val s1 = doc.sheets[0]
        assertEquals("汇总表", s1.name)
        assertEquals(1, s1.nativeFreezeRows)
        assertEquals(1, s1.nativeFreezeCols)
        assertEquals(1, s1.mergedRegions.size)
        assertEquals(MergedRegion(0, 0, 1, 2), s1.mergedRegions[0])

        val headerCell = s1.getCell(0, 0)
        assertNotNull(headerCell)
        assertTrue(headerCell!!.bold)
        assertEquals(0xFFD9EAD3.toInt(), headerCell.bgColorArgb)

        val linkCell = s1.getCell(1, 2)
        assertEquals("https://finance.example.org/item/1", linkCell?.linkUrl)

        // Cross-sheet search finds cell in Sheet 2
        val matches = SpreadsheetSearch.search(doc, "关键字目标")
        assertEquals(1, matches.size)
        assertEquals(1, matches[0].sheetIndex)
        assertEquals("A1", matches[0].cellAddress)
    }

    @Test
    fun parsesLegacyXlsAndEtWorkbooks() = runTest {
        val file = tempFolder.newFile("kingsoft_table.et")
        HSSFWorkbook().use { wb ->
            val sheet = wb.createSheet("工资表")
            val style = wb.createCellStyle().apply {
                fillPattern = FillPatternType.SOLID_FOREGROUND
                fillForegroundColor = IndexedColors.LIGHT_YELLOW.index
            }
            val row = sheet.createRow(0)
            row.createCell(0).apply {
                setCellValue("员工姓名")
                cellStyle = style
            }
            row.createCell(1).setCellValue(9800.0)
            FileOutputStream(file).use { wb.write(it) }
        }

        val doc = engine.load(file, DocumentFormat.ET, "kingsoft_table.et").getOrThrow()
        assertEquals(1, doc.sheets.size)
        assertEquals("工资表", doc.sheets[0].name)
        assertEquals("员工姓名", doc.sheets[0].getCell(0, 0)?.displayText)
        assertEquals("9800", doc.sheets[0].getCell(0, 1)?.displayText)
    }

    @Test
    fun rejectsEncryptedSpreadsheet() = runTest {
        val file = tempFolder.newFile("locked.xlsx")
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "EncryptionInfo")
            fs.createDocument(ByteArrayInputStream(byteArrayOf(4, 5, 6)), "EncryptedPackage")
            FileOutputStream(file).use { fs.writeFilesystem(it) }
        }

        val res = engine.load(file, DocumentFormat.XLSX, "locked.xlsx")
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull() as? DocumentEngineException
        assertEquals(EngineError.EncryptedDocumentNotSupported, ex?.error)
    }
}
