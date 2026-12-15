package com.lxj.reader.ui.reader.rich

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lxj.reader.data.settings.ReaderSettings
import com.lxj.reader.engine.rich.BlockAlignment
import com.lxj.reader.engine.rich.RichBlock
import com.lxj.reader.engine.rich.RichDocument
import com.lxj.reader.engine.rich.RichSearchMatch
import com.lxj.reader.engine.rich.TextSpan
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.ui.theme.LocalReaderPalette
import com.lxj.reader.ui.theme.ReaderPalette
import kotlin.math.roundToInt

@Composable
fun RichDocumentViewerContent(
    document: RichDocument,
    settings: ReaderSettings,
    initialBlockIndex: Int,
    jumpTarget: NavigationTarget.RichBlockTarget?,
    jumpCounter: Long,
    searchMatches: List<RichSearchMatch>,
    activeMatchIndex: Int,
    showBars: Boolean,
    onToggleBars: () -> Unit,
    onBlockPositionChanged: (blockIndex: Int, totalBlocks: Int) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onChangeFontScale: (Float) -> Unit
) {
    val palette = LocalReaderPalette.current
    val totalBlocks = document.blocks.size.coerceAtLeast(1)
    val safeInitial = initialBlockIndex.coerceIn(0, totalBlocks - 1)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitial)

    val firstVisibleIndex by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    LaunchedEffect(firstVisibleIndex) {
        onBlockPositionChanged(firstVisibleIndex.coerceIn(0, totalBlocks - 1), totalBlocks)
    }

    LaunchedEffect(jumpCounter) {
        if (jumpTarget != null) {
            val idx = jumpTarget.blockIndex.coerceIn(0, totalBlocks - 1)
            listState.scrollToItem(idx)
        }
    }

    val activeMatch = searchMatches.getOrNull(activeMatchIndex)
    val matchesByBlock = remember(searchMatches) {
        searchMatches.groupBy { it.blockIndex }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvasBackground)
    ) {
        SelectionContainer {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = onToggleBars
                    ),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 12.dp,
                    bottom = 84.dp
                )
            ) {
                if (document.compatibilityNotice != null) {
                    item(key = "compat_notice") {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Info,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = document.compatibilityNotice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }

                items(document.blocks, key = { it.index }) { block ->
                    val blockMatches = matchesByBlock[block.index].orEmpty()
                    Surface(
                        color = palette.paperBackground,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)) {
                            RenderRichBlock(
                                block = block,
                                fontScale = settings.fontScale,
                                palette = palette,
                                matches = blockMatches,
                                activeMatch = activeMatch?.takeIf { it.blockIndex == block.index },
                                onOpenExternalUrl = onOpenExternalUrl
                            )
                        }
                    }
                }
            }
        }

        if (showBars) {
            val pct = (((firstVisibleIndex + 1).toFloat() / totalBlocks) * 100f)
                .roundToInt()
                .coerceIn(0, 100)

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { pct / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "阅读进度 $pct%  ·  字号 ${(settings.fontScale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row {
                            TextButton(
                                onClick = { onChangeFontScale((settings.fontScale - 0.1f).coerceAtLeast(0.75f)) }
                            ) { Text("A-") }
                            TextButton(
                                onClick = { onChangeFontScale(1.0f) }
                            ) { Text("重置") }
                            TextButton(
                                onClick = { onChangeFontScale((settings.fontScale + 0.1f).coerceAtMost(1.8f)) }
                            ) { Text("A+") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderRichBlock(
    block: RichBlock,
    fontScale: Float,
    palette: ReaderPalette,
    matches: List<RichSearchMatch>,
    activeMatch: RichSearchMatch?,
    onOpenExternalUrl: (String) -> Unit
) {
    when (block) {
        is RichBlock.Heading -> {
            val baseSize = when (block.level) {
                1 -> 22f
                2 -> 19f
                3 -> 17f
                else -> 15.5f
            } * fontScale
            val annotated = buildRichAnnotatedString(
                spans = block.spans,
                baseSizeSp = baseSize,
                forceBold = true,
                palette = palette,
                matches = matches,
                activeMatch = activeMatch,
                onOpenExternalUrl = onOpenExternalUrl
            )
            Text(
                text = annotated,
                textAlign = mapTextAlign(block.alignment),
                lineHeight = (baseSize * 1.4f).sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 6.dp)
            )
        }

        is RichBlock.Paragraph -> {
            val baseSize = 15f * fontScale
            val annotated = buildRichAnnotatedString(
                spans = block.spans,
                baseSizeSp = baseSize,
                forceBold = false,
                palette = palette,
                matches = matches,
                activeMatch = activeMatch,
                onOpenExternalUrl = onOpenExternalUrl
            )
            val bgModifier = if (block.bgColorArgb != null && !palette.isDark) {
                Modifier
                    .background(Color(block.bgColorArgb), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            } else Modifier

            Text(
                text = annotated,
                textAlign = mapTextAlign(block.alignment),
                lineHeight = (baseSize * 1.62f).sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = block.indentLeftDp.dp,
                        top = block.spacingBeforeDp.coerceAtMost(16f).dp,
                        bottom = block.spacingAfterDp.coerceIn(4f, 16f).dp
                    )
                    .then(bgModifier)
            )
        }

        is RichBlock.Quote -> {
            val baseSize = 14.5f * fontScale
            val annotated = buildRichAnnotatedString(
                spans = block.spans,
                baseSizeSp = baseSize,
                forceBold = false,
                palette = palette,
                matches = matches,
                activeMatch = activeMatch,
                onOpenExternalUrl = onOpenExternalUrl
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .background(palette.headerCellBg.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                    .padding(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(22.dp)
                        .background(palette.selectionAccent, RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = annotated,
                    lineHeight = (baseSize * 1.55f).sp,
                    color = palette.textSecondary,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        is RichBlock.CodeBlock -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.headerCellBg)
                    .padding(12.dp)
            ) {
                if (!block.language.isNullOrBlank()) {
                    Text(
                        text = block.language,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                Text(
                    text = block.code,
                    fontFamily = FontFamily.Monospace,
                    fontSize = (13f * fontScale).sp,
                    lineHeight = (19f * fontScale).sp,
                    color = palette.textPrimary,
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                )
            }
        }

        is RichBlock.BulletListItem -> {
            val baseSize = 15f * fontScale
            val annotated = buildRichAnnotatedString(
                spans = block.spans,
                baseSizeSp = baseSize,
                forceBold = false,
                palette = palette,
                matches = matches,
                activeMatch = activeMatch,
                onOpenExternalUrl = onOpenExternalUrl
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (block.depth * 18).dp, top = 2.dp, bottom = 4.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = block.marker,
                    fontSize = baseSize.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.width(24.dp)
                )
                Text(
                    text = annotated,
                    lineHeight = (baseSize * 1.55f).sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        is RichBlock.EmbeddedImage -> {
            if (block.blockedRemoteUrl != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.headerCellBg)
                        .padding(10.dp)
                ) {
                    Icon(
                        Icons.Default.Shield,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = Color(0xFF059669)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "已拦截外链图片（纯离线隐私保护）${block.altText?.let { "：$it" }.orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            } else if (block.imageBytes != null) {
                val decoded = remember(block.index) {
                    runCatching {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(block.imageBytes, 0, block.imageBytes.size, opts)
                        var sample = 1
                        while (opts.outWidth / sample > 1440 || opts.outHeight / sample > 2048) {
                            sample *= 2
                        }
                        val loadOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                        BitmapFactory.decodeByteArray(block.imageBytes, 0, block.imageBytes.size, loadOpts)
                    }.getOrNull()
                }
                if (decoded != null) {
                    Image(
                        bitmap = decoded.asImageBitmap(),
                        contentDescription = block.altText ?: "嵌入图片",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                    )
                }
            }
        }

        is RichBlock.TableBlock -> {
            val baseSize = 13.5f * fontScale
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .horizontalScroll(rememberScrollState())
                    .border(1.dp, palette.gridLine, RoundedCornerShape(6.dp))
            ) {
                for (row in block.rows) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (cell in row.cells) {
                            val cellWidth = (126 * cell.colSpan).dp
                            val bg = when {
                                cell.bgColorArgb != null && !palette.isDark -> Color(cell.bgColorArgb)
                                cell.isHeader -> palette.headerCellBg
                                else -> palette.paperBackground
                            }
                            val annotated = buildRichAnnotatedString(
                                spans = cell.spans,
                                baseSizeSp = baseSize,
                                forceBold = cell.isHeader,
                                palette = palette,
                                matches = emptyList(),
                                activeMatch = null,
                                onOpenExternalUrl = onOpenExternalUrl
                            )
                            Box(
                                modifier = Modifier
                                    .width(cellWidth)
                                    .background(bg)
                                    .border(0.5.dp, palette.gridLine)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = annotated,
                                    textAlign = mapTextAlign(cell.alignment),
                                    lineHeight = (baseSize * 1.4f).sp
                                )
                            }
                        }
                    }
                }
            }
        }

        is RichBlock.Divider -> {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = palette.gridLine
            )
        }
    }
}

private fun buildRichAnnotatedString(
    spans: List<TextSpan>,
    baseSizeSp: Float,
    forceBold: Boolean,
    palette: ReaderPalette,
    matches: List<RichSearchMatch>,
    activeMatch: RichSearchMatch?,
    onOpenExternalUrl: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        val resolvedColor = when {
            span.linkUrl != null -> palette.linkColor
            span.textColorArgb != null -> adaptTextColorForTheme(Color(span.textColorArgb), palette)
            else -> palette.textPrimary
        }
        val size = ((span.fontSizeSp ?: baseSizeSp) * if (span.fontSizeSp != null) (baseSizeSp / 15f) else 1f)
            .coerceIn(10f, 34f)
        val style = SpanStyle(
            color = resolvedColor,
            fontSize = size.sp,
            fontWeight = if (forceBold || span.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (span.italic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = when {
                span.underline && span.strikethrough -> TextDecoration.combine(
                    listOf(TextDecoration.Underline, TextDecoration.LineThrough)
                )
                span.underline -> TextDecoration.Underline
                span.strikethrough -> TextDecoration.LineThrough
                else -> TextDecoration.None
            },
            fontFamily = if (span.code) FontFamily.Monospace else FontFamily.Default,
            background = when {
                span.highlightColorArgb != null && !palette.isDark -> Color(span.highlightColorArgb)
                span.code -> palette.headerCellBg
                else -> Color.Unspecified
            }
        )

        val start = length
        if (span.linkUrl != null) {
            val url = span.linkUrl
            pushLink(
                LinkAnnotation.Clickable(
                    tag = "url",
                    styles = TextLinkStyles(style = style)
                ) {
                    onOpenExternalUrl(url)
                }
            )
            append(span.text)
            pop()
        } else {
            append(span.text)
            addStyle(style, start, length)
        }
    }

    // Apply search match highlights safely clamped to rendered length
    for (m in matches) {
        val s = m.startOffset.coerceIn(0, length)
        val e = m.endOffset.coerceIn(s, length)
        if (e > s) {
            val bg = if (m == activeMatch) palette.activeSearchHighlightBg else palette.searchHighlightBg
            addStyle(SpanStyle(background = bg, color = Color(0xFF111827)), s, e)
        }
    }
}

private fun adaptTextColorForTheme(color: Color, palette: ReaderPalette): Color {
    val lum = color.luminance()
    return when {
        palette.isDark && lum < 0.22f -> palette.textPrimary
        !palette.isDark && lum > 0.90f -> palette.textPrimary
        else -> color
    }
}

private fun mapTextAlign(alignment: BlockAlignment): TextAlign = when (alignment) {
    BlockAlignment.CENTER -> TextAlign.Center
    BlockAlignment.END -> TextAlign.End
    BlockAlignment.JUSTIFY -> TextAlign.Justify
    BlockAlignment.START -> TextAlign.Start
}
