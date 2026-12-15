package com.lxj.reader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import com.lxj.reader.data.settings.ReaderThemeMode
import com.lxj.reader.model.FormatGroup

data class ReaderPalette(
    val isDark: Boolean,
    val isEyeCare: Boolean,
    val paperBackground: Color,
    val canvasBackground: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val gridLine: Color,
    val headerCellBg: Color,
    val selectionAccent: Color,
    val searchHighlightBg: Color,
    val activeSearchHighlightBg: Color,
    val linkColor: Color
)

val LocalReaderPalette = staticCompositionLocalOf {
    ReaderPalette(
        isDark = false,
        isEyeCare = false,
        paperBackground = Color(0xFFFFFFFF),
        canvasBackground = Color(0xFFF3F4F6),
        textPrimary = Color(0xFF1A1D21),
        textSecondary = Color(0xFF5F6672),
        gridLine = Color(0xFFD6DBE2),
        headerCellBg = Color(0xFFEEF1F6),
        selectionAccent = Color(0xFF2563EB),
        searchHighlightBg = Color(0x88FDE047),
        activeSearchHighlightBg = Color(0xCCF97316),
        linkColor = Color(0xFF1D4ED8)
    )
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E40AF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF475569),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF93C5FD),
    onPrimary = Color(0xFF0F172A),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0F172A),
    background = Color(0xFF101318),
    onBackground = Color(0xFFE5E7EB),
    surface = Color(0xFF161B22),
    onSurface = Color(0xFFE5E7EB),
    surfaceVariant = Color(0xFF1F2630),
    onSurfaceVariant = Color(0xFF9CA3AF),
    outline = Color(0xFF334155)
)

private val EyeCareColors = lightColorScheme(
    primary = Color(0xFF7C4D1E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEEDDC0),
    onPrimaryContainer = Color(0xFF43280E),
    secondary = Color(0xFF6B5A45),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF3EBDA),
    onBackground = Color(0xFF2E261D),
    surface = Color(0xFFF8F2E4),
    onSurface = Color(0xFF2E261D),
    surfaceVariant = Color(0xFFECE2CC),
    onSurfaceVariant = Color(0xFF5D4F3E),
    outline = Color(0xFFD2C3A8)
)

fun formatBadgeColor(group: FormatGroup): Color = when (group) {
    FormatGroup.PDF -> Color(0xFFDC2626)
    FormatGroup.WORD -> Color(0xFF2563EB)
    FormatGroup.SPREADSHEET -> Color(0xFF059669)
    FormatGroup.MARKDOWN -> Color(0xFF7C3AED)
    FormatGroup.ALL -> Color(0xFF475569)
}

/**
 * Hue-preserving gentle dark-mode color filter for PDF pages:
 * maps white paper to soft slate (#191C22) and black text to readable off-white (#E3E6EC).
 */
fun pdfDarkInvertColorFilter(): ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -0.84f, 0f, 0f, 0f, 236f,
            0f, -0.84f, 0f, 0f, 238f,
            0f, 0f, -0.82f, 0f, 240f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

/** Warm parchment tint for eye-care PDF reading. */
fun pdfEyeCareColorFilter(): ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.97f, 0f, 0f, 0f, 0f,
            0f, 0.94f, 0f, 0f, 0f,
            0f, 0f, 0.86f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
)

@Composable
fun LxjReaderTheme(
    themeMode: ReaderThemeMode,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = themeMode == ReaderThemeMode.DARK ||
        (themeMode == ReaderThemeMode.SYSTEM && systemDark)
    val useEyeCare = themeMode == ReaderThemeMode.EYE_CARE

    val colorScheme = when {
        useDark -> DarkColors
        useEyeCare -> EyeCareColors
        else -> LightColors
    }

    val palette = when {
        useDark -> ReaderPalette(
            isDark = true,
            isEyeCare = false,
            paperBackground = Color(0xFF171B22),
            canvasBackground = Color(0xFF0D1015),
            textPrimary = Color(0xFFE5E7EB),
            textSecondary = Color(0xFF9CA3AF),
            gridLine = Color(0xFF2D3542),
            headerCellBg = Color(0xFF1E2530),
            selectionAccent = Color(0xFF60A5FA),
            searchHighlightBg = Color(0x99EAB308),
            activeSearchHighlightBg = Color(0xDDF97316),
            linkColor = Color(0xFF93C5FD)
        )
        useEyeCare -> ReaderPalette(
            isDark = false,
            isEyeCare = true,
            paperBackground = Color(0xFFF8F1DF),
            canvasBackground = Color(0xFFEDE4CE),
            textPrimary = Color(0xFF2E261D),
            textSecondary = Color(0xFF645542),
            gridLine = Color(0xFFD2C3A6),
            headerCellBg = Color(0xFFECE2CA),
            selectionAccent = Color(0xFF8C5319),
            searchHighlightBg = Color(0x88FDE047),
            activeSearchHighlightBg = Color(0xCCF97316),
            linkColor = Color(0xFF8A4B16)
        )
        else -> ReaderPalette(
            isDark = false,
            isEyeCare = false,
            paperBackground = Color(0xFFFFFFFF),
            canvasBackground = Color(0xFFF1F5F9),
            textPrimary = Color(0xFF1A1D21),
            textSecondary = Color(0xFF5F6672),
            gridLine = Color(0xFFD6DBE2),
            headerCellBg = Color(0xFFEEF1F6),
            selectionAccent = Color(0xFF2563EB),
            searchHighlightBg = Color(0x88FDE047),
            activeSearchHighlightBg = Color(0xCCF97316),
            linkColor = Color(0xFF1D4ED8)
        )
    }

    CompositionLocalProvider(LocalReaderPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
