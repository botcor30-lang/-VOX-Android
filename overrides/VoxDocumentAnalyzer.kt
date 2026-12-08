package com.botcore.vox

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

data class VoxDocumentInfo(
    val id: String,
    val name: String,
    val format: String,
    val chars: Int,
    val originalPath: String,
    val textPath: String,
    val createdAt: Long
)

object VoxDocumentAnalyzer {
    fun importDocument(context: Context, uri: Uri): VoxDocumentInfo {
        val resolver = context.contentResolver
        val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }?.takeIf { it.isNotBlank() } ?: "document"
        val lowerName = displayName.lowercase(Locale.ROOT)
        val mime = resolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
        val format = when {
            lowerName.endsWith(".pdf") || mime == "application/pdf" -> "PDF"
            lowerName.endsWith(".docx") || mime.contains("wordprocessingml") -> "DOCX"
            lowerName.endsWith(".txt") || mime.startsWith("text/") -> "TXT"
            else -> error("Поддерживаются только PDF, TXT и DOCX")
        }
        val safeName = displayName.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").take(90).ifBlank { "document" }
        val id = UUID.randomUUID().toString()
        val directory = File(context.filesDir, "vox_documents").apply { mkdirs() }
        val extension = when (format) { "PDF" -> "pdf"; "DOCX" -> "docx"; else -> "txt" }
        val original = File(directory, "$id.$extension")
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(original).use { output -> input.copyTo(output) }
        } ?: error("Не удалось открыть выбранный файл")
        val extracted = when (format) {
            "PDF" -> extractPdf(context, original)
            "DOCX" -> extractDocx(original)
            else -> extractText(original)
        }.replace("\u0000", "").replace("\r\n", "\n").replace('\r', '\n').trim()
        if (extracted.isBlank()) {
            if (format == "PDF") error("В PDF не найден текст. Возможно, это скан без текстового слоя; распознавание изображений пока не подключено.")
            error("В документе не найден текст для анализа")
        }
        val textFile = File(directory, "$id.txt")
        textFile.writeText(extracted, Charsets.UTF_8)
        return VoxDocumentInfo(id, safeName, format, extracted.length, original.absolutePath, textFile.absolutePath, System.currentTimeMillis())
    }

    private fun extractPdf(context: Context, file: File): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(file).use { document -> return PDFTextStripper().getText(document) }
    }

    private fun extractDocx(file: File): String {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("word/document.xml") ?: error("В DOCX не найден основной текстовый документ")
            zip.getInputStream(entry).use { input ->
                val parser = Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                parser.setInput(input, "UTF-8")
                val output = StringBuilder()
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.TEXT -> output.append(parser.text)
                        XmlPullParser.END_TAG -> when (parser.name.substringAfter(':')) {
                            "p" -> output.append('\n')
                            "tab" -> output.append('\t')
                            "br" -> output.append('\n')
                        }
                    }
                    event = parser.next()
                }
                return output.toString()
            }
        }
    }

    private fun extractText(file: File): String {
        val bytes = file.readBytes()
        return when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else -> String(bytes, Charsets.UTF_8)
        }
    }

    fun splitText(text: String, maxChars: Int = 2000): List<String> {
        if (text.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = (start + maxChars).coerceAtMost(text.length)
            if (end < text.length) {
                val paragraph = text.lastIndexOf("\n\n", end)
                val line = text.lastIndexOf('\n', end)
                val space = text.lastIndexOf(' ', end)
                val preferred = listOf(paragraph, line, space).firstOrNull { it > start + maxChars / 2 } ?: -1
                if (preferred > start) end = preferred
            }
            val piece = text.substring(start, end).trim()
            if (piece.isNotBlank()) result.add(piece)
            start = end.coerceAtLeast(start + 1)
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return result
    }

    fun relevantChunks(text: String, query: String, limit: Int = 3): List<String> {
        val chunks = splitText(text, 1500)
        if (chunks.isEmpty()) return emptyList()
        val terms = Regex("[\\p{L}\\p{N}]{3,}").findAll(query.lowercase(Locale.ROOT)).map { it.value }.distinct().toList()
        if (terms.isEmpty()) return chunks.take(limit)
        return chunks.mapIndexed { index, chunk ->
            val normalized = chunk.lowercase(Locale.ROOT)
            val score = terms.sumOf { term -> Regex(Regex.escape(term)).findAll(normalized).count() }
            Triple(index, score, chunk)
        }.sortedWith(compareByDescending<Triple<Int, Int, String>> { it.second }.thenBy { it.first })
            .take(limit).sortedBy { it.first }.map { it.third }
    }
}
