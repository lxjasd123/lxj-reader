package com.lxj.reader

import android.app.Application
import com.lxj.reader.data.cache.SandboxCacheManager
import com.lxj.reader.data.db.LxjReaderDatabaseHelper
import com.lxj.reader.data.repository.DocumentRepository
import com.lxj.reader.data.settings.ReaderSettingsRepository
import com.lxj.reader.engine.markdown.NativeMarkdownEngine
import com.lxj.reader.engine.spreadsheet.PoiSpreadsheetEngine
import com.lxj.reader.engine.word.WordEngineRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class AppContainer(application: Application) {
    val dbHelper = LxjReaderDatabaseHelper(application)
    val cacheManager = SandboxCacheManager(application)
    val documentRepository = DocumentRepository(dbHelper, cacheManager)
    val settingsRepository = ReaderSettingsRepository(application)
    val markdownEngine = NativeMarkdownEngine()
    val wordEngineRegistry = WordEngineRegistry()
    val spreadsheetEngine = PoiSpreadsheetEngine()
}

class LxjReaderApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        configureOfflineXmlParsers()
        PDFBoxResourceLoader.init(applicationContext)
        container = AppContainer(this)
    }

    private fun configureOfflineXmlParsers() {
        // Bind Apache POI / XMLBeans StAX factories to Aalto XML before any POI usage
        System.setProperty(
            "org.apache.poi.javax.xml.stream.XMLInputFactory",
            "com.fasterxml.aalto.stax.InputFactoryImpl"
        )
        System.setProperty(
            "org.apache.poi.javax.xml.stream.XMLOutputFactory",
            "com.fasterxml.aalto.stax.OutputFactoryImpl"
        )
        System.setProperty(
            "org.apache.poi.javax.xml.stream.XMLEventFactory",
            "com.fasterxml.aalto.stax.EventFactoryImpl"
        )
        System.setProperty(
            "javax.xml.stream.XMLInputFactory",
            "com.fasterxml.aalto.stax.InputFactoryImpl"
        )
        System.setProperty(
            "javax.xml.stream.XMLOutputFactory",
            "com.fasterxml.aalto.stax.OutputFactoryImpl"
        )
        System.setProperty(
            "javax.xml.stream.XMLEventFactory",
            "com.fasterxml.aalto.stax.EventFactoryImpl"
        )
    }
}
