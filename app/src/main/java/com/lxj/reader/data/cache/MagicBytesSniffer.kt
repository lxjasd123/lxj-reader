package com.lxj.reader.data.cache

import com.lxj.reader.model.DocumentFormat
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

enum class ContainerKind {
    PDF,
    OLE2,
    OOXML_ZIP,
    RTF,
    TEXT_OR_UNKNOWN
}

data class SniffResult(
    val format: DocumentFormat?,
    val containerKind: ContainerKind,
    val isEncrypted: Boolean = false
)

object MagicBytesSniffer {
    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val PDF_MAGIC = "%PDF-".encodeToByteArray()
    private val RTF_MAGIC = "{\\rtf".encodeToByteArray()

    fun detect(file: File, fileName: String): SniffResult {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val extFormat = DocumentFormat.fromExtension(ext)

        val header = readHeader(file, 16)
        if (header.isEmpty()) {
            return SniffResult(format = extFormat, containerKind = ContainerKind.TEXT_OR_UNKNOWN)
        }

        if (startsWith(header, PDF_MAGIC)) {
            return SniffResult(format = DocumentFormat.PDF, containerKind = ContainerKind.PDF)
        }

        if (startsWith(header, RTF_MAGIC)) {
            val fmt = if (extFormat == DocumentFormat.WPS || extFormat == DocumentFormat.DOC) {
                extFormat
            } else {
                DocumentFormat.WPS
            }
            return SniffResult(format = fmt, containerKind = ContainerKind.RTF)
        }

        if (startsWith(header, OLE2_MAGIC)) {
            return inspectOle2(file, extFormat)
        }

        if (startsWith(header, ZIP_MAGIC)) {
            return inspectZip(file, extFormat)
        }

        if (extFormat == DocumentFormat.MARKDOWN) {
            return SniffResult(format = DocumentFormat.MARKDOWN, containerKind = ContainerKind.TEXT_OR_UNKNOWN)
        }

        return SniffResult(format = extFormat, containerKind = ContainerKind.TEXT_OR_UNKNOWN)
    }

    private fun inspectOle2(file: File, extFormat: DocumentFormat?): SniffResult {
        return runCatching {
            POIFSFileSystem(file, true).use { fs ->
                val root = fs.root
                val entryNames = root.entryNames.map { it.lowercase() }.toSet()
                val isEncrypted = "encryptedpackage" in entryNames || "encryptioninfo" in entryNames

                val detectedFormat = when {
                    extFormat == DocumentFormat.WPS -> DocumentFormat.WPS
                    extFormat == DocumentFormat.ET -> DocumentFormat.ET
                    extFormat == DocumentFormat.DOC -> DocumentFormat.DOC
                    extFormat == DocumentFormat.XLS -> DocumentFormat.XLS
                    "worddocument" in entryNames -> DocumentFormat.DOC
                    "workbook" in entryNames || "book" in entryNames -> DocumentFormat.XLS
                    "wps" in entryNames -> DocumentFormat.WPS
                    "et" in entryNames -> DocumentFormat.ET
                    else -> extFormat
                }
                SniffResult(
                    format = detectedFormat,
                    containerKind = ContainerKind.OLE2,
                    isEncrypted = isEncrypted
                )
            }
        }.getOrElse {
            SniffResult(
                format = extFormat,
                containerKind = ContainerKind.OLE2,
                isEncrypted = false
            )
        }
    }

    private fun inspectZip(file: File, extFormat: DocumentFormat?): SniffResult {
        return runCatching {
            ZipFile(file).use { zip ->
                val hasWord = zip.getEntry("word/document.xml") != null
                val hasWorkbook = zip.getEntry("xl/workbook.xml") != null
                val detectedFormat = when {
                    hasWord && extFormat == DocumentFormat.WPS -> DocumentFormat.WPS
                    hasWord -> DocumentFormat.DOCX
                    hasWorkbook && extFormat == DocumentFormat.ET -> DocumentFormat.ET
                    hasWorkbook -> DocumentFormat.XLSX
                    else -> extFormat
                }
                SniffResult(
                    format = detectedFormat,
                    containerKind = ContainerKind.OOXML_ZIP,
                    isEncrypted = false
                )
            }
        }.getOrElse {
            SniffResult(
                format = extFormat,
                containerKind = ContainerKind.OOXML_ZIP,
                isEncrypted = false
            )
        }
    }

    private fun readHeader(file: File, count: Int): ByteArray {
        if (!file.exists() || !file.isFile) return ByteArray(0)
        val buffer = ByteArray(count)
        return runCatching {
            FileInputStream(file).use { input ->
                val read = input.read(buffer)
                if (read <= 0) ByteArray(0) else buffer.copyOf(read)
            }
        }.getOrDefault(ByteArray(0))
    }

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) {
            if (data[i] != prefix[i]) return false
        }
        return true
    }
}
