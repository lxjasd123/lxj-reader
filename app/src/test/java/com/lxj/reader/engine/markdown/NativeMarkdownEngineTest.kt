package com.lxj.reader.engine.markdown

import com.lxj.reader.engine.rich.RichBlock
import com.lxj.reader.engine.rich.RichDocumentSearch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.Charset

class NativeMarkdownEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val engine = NativeMarkdownEngine()

    @Test
    fun parsesHeadingsTocTablesLinksAndBlocksRemoteImages() = runTest {
        val md = """
            # 第一章 概述

            这是一段包含 **加粗** 与 [官网链接](https://example.com/privacy) 的正文。

            ![追踪像素](https://tracker.evil.example/pixel.png)

            ## 1.1 参数表

            | 项目 | 状态 |
            | --- | --- |
            | 联网权限 | 零 |
            | 隐私保护 | 开启 |

            > 引用段落：本地纯离线解析。
        """.trimIndent()

        val file = tempFolder.newFile("readme.md")
        file.writeText(md, Charsets.UTF_8)

        val doc = engine.load(file, "readme.md").getOrThrow()

        // TOC extracted from headings
        assertEquals(2, doc.toc.size)
        assertEquals("第一章 概述", doc.toc[0].title)
        assertEquals(1, doc.toc[0].level)
        assertEquals("1.1 参数表", doc.toc[1].title)
        assertEquals(2, doc.toc[1].level)

        // External link preserved for confirmation dialog
        val para = doc.blocks.filterIsInstance<RichBlock.Paragraph>().first()
        val linkSpan = para.spans.firstOrNull { it.linkUrl != null }
        assertNotNull(linkSpan)
        assertEquals("https://example.com/privacy", linkSpan?.linkUrl)

        // Remote image MUST be blocked with zero bytes loaded
        val imgBlock = doc.blocks.filterIsInstance<RichBlock.EmbeddedImage>().first()
        assertNull(imgBlock.imageBytes)
        assertEquals("https://tracker.evil.example/pixel.png", imgBlock.blockedRemoteUrl)
        assertEquals("追踪像素", imgBlock.altText)

        // GFM table parsed
        val table = doc.blocks.filterIsInstance<RichBlock.TableBlock>().first()
        assertEquals(3, table.rows.size)
        assertEquals("联网权限", table.rows[1].cells[0].plainText)

        // Full-text search finds keyword cleanly
        val hits = RichDocumentSearch.search(doc, "隐私保护")
        assertTrue(hits.isNotEmpty())
    }

    @Test
    fun decodesChineseGb18030MarkdownCleanly() = runTest {
        val file = tempFolder.newFile("gbk_doc.md")
        val content = "# 中文编码测试\n离线阅读器支持 GB18030 中文文档。"
        file.writeBytes(content.toByteArray(Charset.forName("GB18030")))

        val doc = engine.load(file, "gbk_doc.md").getOrThrow()
        assertEquals("中文编码测试", doc.toc.first().title)
        assertTrue(RichDocumentSearch.search(doc, "离线阅读器").isNotEmpty())
    }
}
