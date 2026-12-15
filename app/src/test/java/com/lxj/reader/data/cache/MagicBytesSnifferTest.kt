package com.lxj.reader.data.cache

import com.lxj.reader.model.DocumentFormat
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.FileOutputStream

class MagicBytesSnifferTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectsPdfByMagicBytes() {
        val file = tempFolder.newFile("sample.pdf")
        file.writeBytes("%PDF-1.7\n...".encodeToByteArray())

        val result = MagicBytesSniffer.detect(file, "sample.pdf")
        assertEquals(DocumentFormat.PDF, result.format)
        assertEquals(ContainerKind.PDF, result.containerKind)
        assertFalse(result.isEncrypted)
    }

    @Test
    fun detectsDocxAndOoxmlWps() {
        val docxFile = tempFolder.newFile("report.docx")
        XWPFDocument().use { doc ->
            doc.createParagraph().createRun().setText("Hello")
            FileOutputStream(docxFile).use { doc.write(it) }
        }
        val resDocx = MagicBytesSniffer.detect(docxFile, "report.docx")
        assertEquals(DocumentFormat.DOCX, resDocx.format)
        assertEquals(ContainerKind.OOXML_ZIP, resDocx.containerKind)

        // Same OOXML container saved with Kingsoft .wps extension
        val wpsFile = tempFolder.newFile("kingsoft.wps")
        docxFile.copyTo(wpsFile, overwrite = true)
        val resWps = MagicBytesSniffer.detect(wpsFile, "kingsoft.wps")
        assertEquals(DocumentFormat.WPS, resWps.format)
        assertEquals(ContainerKind.OOXML_ZIP, resWps.containerKind)
    }

    @Test
    fun detectsXlsxXlsAndEtContainers() {
        val xlsxFile = tempFolder.newFile("sheet.xlsx")
        XSSFWorkbook().use { wb ->
            wb.createSheet("S1").createRow(0).createCell(0).setCellValue("Data")
            FileOutputStream(xlsxFile).use { wb.write(it) }
        }
        assertEquals(DocumentFormat.XLSX, MagicBytesSniffer.detect(xlsxFile, "sheet.xlsx").format)

        val ooxmlEt = tempFolder.newFile("kingsoft.et")
        xlsxFile.copyTo(ooxmlEt, overwrite = true)
        val etZipResult = MagicBytesSniffer.detect(ooxmlEt, "kingsoft.et")
        assertEquals(DocumentFormat.ET, etZipResult.format)
        assertEquals(ContainerKind.OOXML_ZIP, etZipResult.containerKind)

        val xlsFile = tempFolder.newFile("legacy.xls")
        HSSFWorkbook().use { wb ->
            wb.createSheet("S1").createRow(0).createCell(0).setCellValue(42.0)
            FileOutputStream(xlsFile).use { wb.write(it) }
        }
        val xlsResult = MagicBytesSniffer.detect(xlsFile, "legacy.xls")
        assertEquals(DocumentFormat.XLS, xlsResult.format)
        assertEquals(ContainerKind.OLE2, xlsResult.containerKind)

        val oleEt = tempFolder.newFile("legacy_kingsoft.et")
        xlsFile.copyTo(oleEt, overwrite = true)
        val etOleResult = MagicBytesSniffer.detect(oleEt, "legacy_kingsoft.et")
        assertEquals(DocumentFormat.ET, etOleResult.format)
        assertEquals(ContainerKind.OLE2, etOleResult.containerKind)
    }

    @Test
    fun detectsEncryptedOle2Container() {
        val encFile = tempFolder.newFile("protected.docx")
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "EncryptionInfo")
            fs.createDocument(ByteArrayInputStream(byteArrayOf(4, 5, 6)), "EncryptedPackage")
            FileOutputStream(encFile).use { fs.writeFilesystem(it) }
        }

        val result = MagicBytesSniffer.detect(encFile, "protected.docx")
        assertTrue(result.isEncrypted)
    }

    @Test
    fun detectsMarkdownAndRtfWps() {
        val mdFile = tempFolder.newFile("notes.md")
        mdFile.writeText("# Title\nHello markdown", Charsets.UTF_8)
        assertEquals(DocumentFormat.MARKDOWN, MagicBytesSniffer.detect(mdFile, "notes.md").format)

        val rtfWps = tempFolder.newFile("old.wps")
        rtfWps.writeText("{\\rtf1\\ansi Hello RTF}", Charsets.US_ASCII)
        val res = MagicBytesSniffer.detect(rtfWps, "old.wps")
        assertEquals(DocumentFormat.WPS, res.format)
        assertEquals(ContainerKind.RTF, res.containerKind)
    }

    @Test
    fun detectsExtensionlessWeChatOpaqueFilesAndMimeAliases() {
        val opaquePdf = tempFolder.newFile("attachment_987654")
        opaquePdf.writeBytes("%PDF-1.7\n...".encodeToByteArray())
        assertEquals(DocumentFormat.PDF, MagicBytesSniffer.detect(opaquePdf, "attachment_987654").format)

        val opaqueDocx = tempFolder.newFile("wechat_blob_1")
        XWPFDocument().use { doc ->
            doc.createParagraph().createRun().setText("WeChat file")
            FileOutputStream(opaqueDocx).use { doc.write(it) }
        }
        assertEquals(DocumentFormat.DOCX, MagicBytesSniffer.detect(opaqueDocx, "wechat_blob_1").format)

        val opaqueWps = tempFolder.newFile("wechat_blob_wps")
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream("test".toByteArray()), "Wps")
            FileOutputStream(opaqueWps).use { fs.writeFilesystem(it) }
        }
        assertEquals(DocumentFormat.WPS, MagicBytesSniffer.detect(opaqueWps, "wechat_blob_wps").format)

        val opaqueEt = tempFolder.newFile("wechat_blob_et")
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream("test".toByteArray()), "ET")
            FileOutputStream(opaqueEt).use { fs.writeFilesystem(it) }
        }
        assertEquals(DocumentFormat.ET, MagicBytesSniffer.detect(opaqueEt, "wechat_blob_et").format)

        assertEquals(DocumentFormat.WPS, SandboxCacheManager.inferFormatFromMime("application/wps-office.wps"))
        assertEquals(DocumentFormat.DOCX, SandboxCacheManager.inferFormatFromMime("application/wps-office.docx"))
        assertEquals(DocumentFormat.ET, SandboxCacheManager.inferFormatFromMime("application/wps-office.et"))
        assertEquals(DocumentFormat.MARKDOWN, SandboxCacheManager.inferFormatFromMime("text/markdown; charset=utf-8"))
        assertEquals(
            "年度报告.wps",
            SandboxCacheManager.extractNameFromRawUriSegment("/attachment/%E5%B9%B4%E5%BA%A6%E6%8A%A5%E5%91%8A.wps?token=1")
        )
    }
}
