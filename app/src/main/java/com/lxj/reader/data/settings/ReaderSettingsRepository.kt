package com.lxj.reader.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.readerSettingsDataStore by preferencesDataStore(name = "reader_settings")

enum class ReaderThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
    EYE_CARE("护眼")
}

enum class OrientationLock(val label: String) {
    SYSTEM("跟随系统"),
    PORTRAIT("锁定竖屏"),
    LANDSCAPE("锁定横屏")
}

enum class PdfScrollMode(val label: String) {
    CONTINUOUS_VERTICAL("连续滚动"),
    SINGLE_PAGE_HORIZONTAL("单页翻页")
}

data class ReaderSettings(
    val themeMode: ReaderThemeMode = ReaderThemeMode.SYSTEM,
    val keepScreenOn: Boolean = false,
    val orientationLock: OrientationLock = OrientationLock.SYSTEM,
    val pdfScrollMode: PdfScrollMode = PdfScrollMode.CONTINUOUS_VERTICAL,
    val pdfAutoCrop: Boolean = false,
    val pdfDarkInvert: Boolean = true,
    val fontScale: Float = 1.0f,
    val excelAutoFit: Boolean = false,
    val excelFreezeFirstRow: Boolean = false,
    val excelFreezeFirstCol: Boolean = false
)

class ReaderSettingsRepository(private val context: Context) {

    val settings: Flow<ReaderSettings> = context.readerSettingsDataStore.data.map { prefs ->
        ReaderSettings(
            themeMode = ReaderThemeMode.entries.firstOrNull {
                it.name == prefs[KEY_THEME_MODE]
            } ?: ReaderThemeMode.SYSTEM,
            keepScreenOn = prefs[KEY_KEEP_SCREEN_ON] ?: false,
            orientationLock = OrientationLock.entries.firstOrNull {
                it.name == prefs[KEY_ORIENTATION_LOCK]
            } ?: OrientationLock.SYSTEM,
            pdfScrollMode = PdfScrollMode.entries.firstOrNull {
                it.name == prefs[KEY_PDF_SCROLL_MODE]
            } ?: PdfScrollMode.CONTINUOUS_VERTICAL,
            pdfAutoCrop = prefs[KEY_PDF_AUTO_CROP] ?: false,
            pdfDarkInvert = prefs[KEY_PDF_DARK_INVERT] ?: true,
            fontScale = (prefs[KEY_FONT_SCALE] ?: 1.0f).coerceIn(0.75f, 1.8f),
            excelAutoFit = prefs[KEY_EXCEL_AUTO_FIT] ?: false,
            excelFreezeFirstRow = prefs[KEY_EXCEL_FREEZE_ROW] ?: false,
            excelFreezeFirstCol = prefs[KEY_EXCEL_FREEZE_COL] ?: false
        )
    }

    suspend fun setThemeMode(mode: ReaderThemeMode) {
        context.readerSettingsDataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.readerSettingsDataStore.edit { it[KEY_KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setOrientationLock(lock: OrientationLock) {
        context.readerSettingsDataStore.edit { it[KEY_ORIENTATION_LOCK] = lock.name }
    }

    suspend fun setPdfScrollMode(mode: PdfScrollMode) {
        context.readerSettingsDataStore.edit { it[KEY_PDF_SCROLL_MODE] = mode.name }
    }

    suspend fun setPdfAutoCrop(enabled: Boolean) {
        context.readerSettingsDataStore.edit { it[KEY_PDF_AUTO_CROP] = enabled }
    }

    suspend fun setPdfDarkInvert(enabled: Boolean) {
        context.readerSettingsDataStore.edit { it[KEY_PDF_DARK_INVERT] = enabled }
    }

    suspend fun setFontScale(scale: Float) {
        context.readerSettingsDataStore.edit {
            it[KEY_FONT_SCALE] = scale.coerceIn(0.75f, 1.8f)
        }
    }

    suspend fun setExcelAutoFit(enabled: Boolean) {
        context.readerSettingsDataStore.edit { it[KEY_EXCEL_AUTO_FIT] = enabled }
    }

    suspend fun setExcelFreezeFirstRow(enabled: Boolean) {
        context.readerSettingsDataStore.edit { it[KEY_EXCEL_FREEZE_ROW] = enabled }
    }

    suspend fun setExcelFreezeFirstCol(enabled: Boolean) {
        context.readerSettingsDataStore.edit { it[KEY_EXCEL_FREEZE_COL] = enabled }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        private val KEY_ORIENTATION_LOCK = stringPreferencesKey("orientation_lock")
        private val KEY_PDF_SCROLL_MODE = stringPreferencesKey("pdf_scroll_mode")
        private val KEY_PDF_AUTO_CROP = booleanPreferencesKey("pdf_auto_crop")
        private val KEY_PDF_DARK_INVERT = booleanPreferencesKey("pdf_dark_invert")
        private val KEY_FONT_SCALE = floatPreferencesKey("font_scale")
        private val KEY_EXCEL_AUTO_FIT = booleanPreferencesKey("excel_auto_fit")
        private val KEY_EXCEL_FREEZE_ROW = booleanPreferencesKey("excel_freeze_row")
        private val KEY_EXCEL_FREEZE_COL = booleanPreferencesKey("excel_freeze_col")
    }
}
