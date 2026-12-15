package com.lxj.reader.engine.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.EngineError
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.model.TocItem
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

data class PdfPageSize(val widthPt: Float, val heightPt: Float)

data class PdfSearchMatch(
    val pageIndex: Int,
    val boundsInPdfPoints: List<RectF>,
    val snippet: String
)

data class PdfExternalLink(
    val url: String,
    val boundsInPdfPoints: List<RectF>
)

data class PdfGotoLink(
    val destinationPage: Int,
    val boundsInPdfPoints: List<RectF>
)

data class PdfPageLinks(
    val externalLinks: List<PdfExternalLink> = emptyList(),
    val gotoLinks: List<PdfGotoLink> = emptyList()
)

data class PdfSelectionResult(
    val pageIndex: Int,
    val selectedText: String,
    val boundsInPdfPoints: List<RectF>
)

/**
 * Offline PDF engine powered by Android 15 native [PdfRenderer] (PDFium Mainline) for rendering,
 * search, text selection, and links, plus pure-Java PDFBox-Android strictly for TOC outline extraction.
 */
class AndroidPdfEngine private constructor(
    private val file: File,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) : Closeable {

    private val mutex = Mutex()
    val pageCount: Int = renderer.pageCount

    private val pageSizeCache = ConcurrentHashMap<Int, PdfPageSize>()
    private val cropBoundsCache = ConcurrentHashMap<Int, RectF>()
    private val linksCache = ConcurrentHashMap<Int, PdfPageLinks>()

    private val bitmapCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024L) / 8L).toInt().coerceIn(16 * 1024, 96 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount / 1024
    }

    @Volatile
    private var closed = false

    suspend fun getPageSize(pageIndex: Int): PdfPageSize = withContext(Dispatchers.IO) {
        pageSizeCache[pageIndex]?.let { return@withContext it }
        mutex.withLock {
            if (closed) return@withLock PdfPageSize(595f, 842f)
            renderer.openPage(pageIndex).use { page ->
                val size = PdfPageSize(page.width.toFloat(), page.height.toFloat())
                pageSizeCache[pageIndex] = size
                size
            }
        }
    }

    suspend fun getCropBounds(pageIndex: Int): RectF = withContext(Dispatchers.IO) {
        cropBoundsCache[pageIndex]?.let { return@withContext it }
        mutex.withLock {
            if (closed) return@withLock RectF(0f, 0f, 1f, 1f)
            renderer.openPage(pageIndex).use { page ->
                val pageW = page.width.coerceAtLeast(1)
                val pageH = page.height.coerceAtLeast(1)
                pageSizeCache[pageIndex] = PdfPageSize(pageW.toFloat(), pageH.toFloat())
                val thumbW = 180
                val thumbH = ((thumbW.toFloat() / pageW) * pageH).roundToInt().coerceIn(40, 480)
                val thumb = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.ARGB_8888)
                thumb.eraseColor(Color.WHITE)
                page.render(thumb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val bounds = AutoCropAnalyzer.computeNormalizedInkBounds(thumb)
                thumb.recycle()
                cropBoundsCache[pageIndex] = bounds
                bounds
            }
        }
    }

    suspend fun renderPage(
        pageIndex: Int,
        targetWidthPx: Int,
        autoCrop: Boolean
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (closed || pageIndex !in 0 until pageCount) return@withContext null
        val clampedWidth = targetWidthPx.coerceIn(320, MAX_RENDER_WIDTH_PX)
        val widthBucket = ((clampedWidth + 63) / 64) * 64
        val cacheKey = "${pageIndex}_${widthBucket}_${if (autoCrop) 1 else 0}"
        bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return@withContext it }

        val crop = if (autoCrop) getCropBounds(pageIndex) else FULL_PAGE_RECT

        mutex.withLock {
            if (closed) return@withLock null
            bitmapCache.get(cacheKey)?.let { if (!it.isRecycled) return@withLock it }
            renderer.openPage(pageIndex).use { page ->
                val pageW = page.width.toFloat().coerceAtLeast(1f)
                val pageH = page.height.toFloat().coerceAtLeast(1f)
                pageSizeCache[pageIndex] = PdfPageSize(pageW, pageH)

                val cropW = (crop.width() * pageW).coerceAtLeast(1f)
                val cropH = (crop.height() * pageH).coerceAtLeast(1f)
                val scale = widthBucket.toFloat() / cropW
                val outH = (cropH * scale).roundToInt().coerceIn(64, MAX_RENDER_HEIGHT_PX)
                val finalScale = if (cropH * scale > MAX_RENDER_HEIGHT_PX) {
                    MAX_RENDER_HEIGHT_PX.toFloat() / cropH
                } else {
                    scale
                }
                val outW = (cropW * finalScale).roundToInt().coerceIn(64, MAX_RENDER_WIDTH_PX)

                val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)

                val matrix = Matrix().apply {
                    postTranslate(-crop.left * pageW, -crop.top * pageH)
                    postScale(finalScale, finalScale)
                }
                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmapCache.put(cacheKey, bitmap)
                bitmap
            }
        }
    }

    suspend fun loadOutline(): List<TocItem> = withContext(Dispatchers.IO) {
        runCatching {
            val result = mutableListOf<TocItem>()
            PDDocument.load(file).use { pdDoc ->
                val outline = pdDoc.documentCatalog?.documentOutline ?: return@use
                var counter = 0
                fun traverse(item: PDOutlineItem?, level: Int) {
                    var current = item
                    while (current != null) {
                        val title = current.title?.trim().orEmpty()
                        val destPage = runCatching {
                            val page = current.findDestinationPage(pdDoc)
                            if (page != null) pdDoc.pages.indexOf(page) else -1
                        }.getOrDefault(-1)
                        if (title.isNotEmpty() && destPage in 0 until pageCount) {
                            result += TocItem(
                                id = "pdf_toc_${counter++}",
                                title = title,
                                level = level.coerceIn(1, 5),
                                target = NavigationTarget.PdfPage(destPage)
                            )
                        }
                        traverse(current.firstChild, level + 1)
                        current = current.nextSibling
                    }
                }
                traverse(outline.firstChild, 1)
            }
            result
        }.getOrDefault(emptyList())
    }

    suspend fun searchAllPages(rawQuery: String): List<PdfSearchMatch> = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.isEmpty() || closed) return@withContext emptyList()
        val matches = mutableListOf<PdfSearchMatch>()

        for (pageIdx in 0 until pageCount) {
            coroutineContext.ensureActive()
            val pageMatches = mutex.withLock {
                if (closed) return@withLock emptyList()
                runCatching {
                    renderer.openPage(pageIdx).use { page ->
                        page.searchText(query).map { match ->
                            PdfSearchMatch(
                                pageIndex = pageIdx,
                                boundsInPdfPoints = match.bounds.map { RectF(it) },
                                snippet = "第 ${pageIdx + 1} 页 · 匹配 \"$query\""
                            )
                        }
                    }
                }.getOrDefault(emptyList())
            }
            matches.addAll(pageMatches)
        }
        matches
    }

    suspend fun getPageLinks(pageIndex: Int): PdfPageLinks = withContext(Dispatchers.IO) {
        linksCache[pageIndex]?.let { return@withContext it }
        mutex.withLock {
            if (closed || pageIndex !in 0 until pageCount) return@withLock PdfPageLinks()
            val links = runCatching {
                renderer.openPage(pageIndex).use { page ->
                    val ext = page.linkContents.mapNotNull { link ->
                        val uriStr = link.uri?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        PdfExternalLink(
                            url = uriStr,
                            boundsInPdfPoints = link.bounds.map { RectF(it) }
                        )
                    }
                    val gotos = page.gotoLinks.mapNotNull { gotoLink ->
                        val destPage = gotoLink.destination?.pageNumber ?: return@mapNotNull null
                        if (destPage !in 0 until pageCount) return@mapNotNull null
                        PdfGotoLink(
                            destinationPage = destPage,
                            boundsInPdfPoints = gotoLink.bounds.map { RectF(it) }
                        )
                    }
                    PdfPageLinks(externalLinks = ext, gotoLinks = gotos)
                }
            }.getOrDefault(PdfPageLinks())
            linksCache[pageIndex] = links
            links
        }
    }

    suspend fun selectTextAt(
        pageIndex: Int,
        startPtInPdf: Point,
        endPtInPdf: Point
    ): PdfSelectionResult? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed || pageIndex !in 0 until pageCount) return@withLock null
            runCatching {
                renderer.openPage(pageIndex).use { page ->
                    val selection = page.selectContent(
                        SelectionBoundary(startPtInPdf),
                        SelectionBoundary(endPtInPdf)
                    ) ?: return@use null
                    val texts = selection.selectedTextContents
                    val joined = texts.joinToString("\n") { it.text }.trim()
                    if (joined.isEmpty()) return@use null
                    val bounds = texts.flatMap { content -> content.bounds.map { RectF(it) } }
                    PdfSelectionResult(
                        pageIndex = pageIndex,
                        selectedText = joined,
                        boundsInPdfPoints = bounds
                    )
                }
            }.getOrNull()
        }
    }

    suspend fun getPageText(pageIndex: Int): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed || pageIndex !in 0 until pageCount) return@withLock ""
            runCatching {
                renderer.openPage(pageIndex).use { page ->
                    page.textContents.joinToString("\n") { it.text }.trim()
                }
            }.getOrDefault("")
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        bitmapCache.evictAll()
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }

    companion object {
        private const val MAX_RENDER_WIDTH_PX = 2048
        private const val MAX_RENDER_HEIGHT_PX = 3600
        private val FULL_PAGE_RECT = RectF(0f, 0f, 1f, 1f)

        suspend fun open(file: File): Result<AndroidPdfEngine> = withContext(Dispatchers.IO) {
            runCatching {
                if (!file.exists()) throw DocumentEngineException(EngineError.FileNotFound)
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                try {
                    val renderer = PdfRenderer(pfd)
                    AndroidPdfEngine(file, pfd, renderer)
                } catch (sec: SecurityException) {
                    runCatching { pfd.close() }
                    throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported, sec)
                } catch (t: Throwable) {
                    runCatching { pfd.close() }
                    throw DocumentEngineException(
                        EngineError.UnsupportedOrCorrupted(t.message ?: "无法打开 PDF 文件"),
                        t
                    )
                }
            }
        }
    }
}
