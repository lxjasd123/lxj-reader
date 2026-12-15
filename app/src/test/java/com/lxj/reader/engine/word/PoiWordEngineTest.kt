package com.lxj.reader.engine.word

import com.lxj.reader.engine.rich.RichBlock
import com.lxj.reader.engine.rich.RichDocumentSearch
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.EngineError
import kotlinx.coroutines.test.runTest
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.FileOutputStream

class PoiWordEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val engine = PoiWordEngine()

    @Test
    fun parsesDocxHeadingsStylesHyperlinksAndTables() = runTest {
        val file = tempFolder.newFile("spec.docx")
        XWPFDocument().use { doc ->
            val h1 = doc.createParagraph()
            h1.style = "Heading1"
            h1.createRun().setText("架构设计总览")

            val p = doc.createParagraph()
            val r1 = p.createRun()
            r1.isBold = true
            r1.color = "1E40AF"
            r1.setText("纯离线文档阅读器")

            val linkRun = p.createHyperlinkRun("https://lxj.example.org/docs")
            linkRun.setText("参考文档")

            val table = doc.createTable(2, 2)
            table.getRow(0).getCell(0).text = "模块"
            table.getRow(0).getCell(1).text = "说明"
            table.getRow(1).getCell(0).text = "Word引擎"
            table.getRow(1).getCell(1).text = "Route C 插件化架构"

            FileOutputStream(file).use { doc.write(it) }
        }

        val result = engine.load(file, DocumentFormat.DOCX, "spec.docx").getOrThrow()

        assertEquals(1, result.toc.size)
        assertEquals("架构设计总览", result.toc[0].title)

        val para = result.blocks.filterIsInstance<RichBlock.Paragraph>().first()
        assertTrue(para.spans.any { it.bold && it.textColorArgb == 0xFF1E40AF.toInt() })
        assertTrue(para.spans.any { it.linkUrl == "https://lxj.example.org/docs" })

        val table = result.blocks.filterIsInstance<RichBlock.TableBlock>().first()
        assertEquals(2, table.rows.size)
        assertEquals("Route C 插件化架构", table.rows[1].cells[1].plainText)

        assertTrue(RichDocumentSearch.search(result, "插件化架构").isNotEmpty())
    }

    @Test
    fun parsesLegacyRtfAndOle2KingsoftWpsGracefully() = runTest {
        val rtfWps = tempFolder.newFile("legacy_rtf.wps")
        rtfWps.writeText("{\\rtf1\\ansi{\\fonttbl\\f0 Arial;}Hello Kingsoft WPS\\par Second line}", Charsets.US_ASCII)

        val rtfDoc = engine.load(rtfWps, DocumentFormat.WPS, "legacy_rtf.wps").getOrThrow()
        assertNotNull(rtfDoc.compatibilityNotice)
        assertTrue(RichDocumentSearch.search(rtfDoc, "Kingsoft WPS").isNotEmpty())

        // Proprietary OLE2 WPS stream without standard WordDocument stream
        val oleWps = tempFolder.newFile("legacy_ole.wps")
        POIFSFileSystem().use { fs ->
            val utf16Payload = "金山文字私有流正文内容测试".toByteArray(Charsets.UTF_16LE)
            fs.createDocument(ByteArrayInputStream(utf16Payload), "Wps")
            FileOutputStream(oleWps).use { fs.writeFilesystem(it) }
        }

        val oleDoc = engine.load(oleWps, DocumentFormat.WPS, "legacy_ole.wps").getOrThrow()
        assertNotNull(oleDoc.compatibilityNotice)
        assertTrue(RichDocumentSearch.search(oleDoc, "金山文字私有流").isNotEmpty())
    }

    @Test
    fun rejectsEncryptedWordDocumentWithFriendlyError() = runTest {
        val encrypted = tempFolder.newFile("secret.docx")
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "EncryptionInfo")
            fs.createDocument(ByteArrayInputStream(byteArrayOf(4, 5, 6)), "EncryptedPackage")
            FileOutputStream(encrypted).use { fs.writeFilesystem(it) }
        }

        val res = engine.load(encrypted, DocumentFormat.DOCX, "secret.docx")
        assertTrue(res.isFailure)
        val ex = res.exceptionOrNull() as? DocumentEngineException
        assertEquals(EngineError.EncryptedDocumentNotSupported, ex?.error)
    }

    @Test
    fun registryDefaultsToPoiWhenLokitNativeLibraryAbsent() {
        val registry = WordEngineRegistry()
        assertFalse(registry.isLokitSlotReady())
        assertEquals(WordEngineBackend.POI_NATIVE, registry.activeEngine().backend)
    }
}
