package com.lxj.reader.engine.word

import com.lxj.reader.engine.rich.RichDocument
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.EngineError
import java.io.File

enum class WordEngineBackend(val displayName: String) {
    POI_NATIVE("Route C 第一阶段（纯开源本地引擎）"),
    LIBREOFFICE_KIT("Route C 第二阶段（LibreOfficeKit 高保真原生核心）")
}

/**
 * Route C decoupled Word/WPS engine contract.
 * Phase 1 uses [PoiWordEngine]; Phase 2 can drop in [LibreOfficeKitWordEngineSlot]
 * once `liblo-native-code.so` (arm64-v8a) is compiled and placed into `app/src/main/jniLibs/arm64-v8a/`.
 */
interface WordDocumentEngine {
    val backend: WordEngineBackend
    fun isAvailable(): Boolean
    suspend fun load(file: File, format: DocumentFormat, displayTitle: String): Result<RichDocument>
}

/**
 * Phase 2 extension slot for LibreOfficeKit (LOKit) native core.
 * Kept isolated so integrating a compiled arm64-v8a `liblo-native-code.so` requires zero UI/storage changes.
 */
class LibreOfficeKitWordEngineSlot : WordDocumentEngine {
    override val backend: WordEngineBackend = WordEngineBackend.LIBREOFFICE_KIT

    override fun isAvailable(): Boolean = runCatching {
        System.loadLibrary("lo-native-code")
        true
    }.getOrDefault(false)

    override suspend fun load(
        file: File,
        format: DocumentFormat,
        displayTitle: String
    ): Result<RichDocument> = Result.failure(
        DocumentEngineException(
            EngineError.UnsupportedOrCorrupted("LibreOfficeKit 原生库尚未挂载，当前使用第一阶段开源引擎")
        )
    )
}

class WordEngineRegistry(
    private val poiEngine: WordDocumentEngine = PoiWordEngine(),
    private val lokitSlot: WordDocumentEngine = LibreOfficeKitWordEngineSlot()
) {
    fun activeEngine(): WordDocumentEngine =
        if (lokitSlot.isAvailable()) lokitSlot else poiEngine

    fun activeBackendName(): String = activeEngine().backend.displayName
    fun isLokitSlotReady(): Boolean = lokitSlot.isAvailable()
}
