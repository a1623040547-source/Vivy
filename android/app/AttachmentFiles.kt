package app.vivy.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Only user-selected content URIs are read. Never persist the URI or the original document. */
internal class AttachmentFiles(private val host: Main) {
    class Item(
        val name: String,
        val type: String,
        val pictures: List<Images.Attachment> = emptyList(),
        val text: String? = null
    ) {
        val thumbnail get() = pictures.firstOrNull()?.preview
        val encodedThumb=thumbnail?.let { bitmap ->
            java.io.ByteArrayOutputStream().use { out ->
                if (bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,83,out)) out.toByteArray() else null
            }
        }
        val label get() = when {
            type == "PDF" -> "PDF · " + pictures.size
            text != null -> type + " · " + text.length
            else -> type
        }
        val bytes get() = pictures.sumOf { it.size() } + (text?.length ?: 0) * 2
    }

    class Issue(val zh: String, val en: String) : IOException(en)

    companion object {
        const val MAX_ITEMS = 6
        private const val SOURCE_BYTES = 12 * 1024 * 1024
        private const val TEXT_BYTES = 512 * 1024
        private const val TEXT_CHARS = 60_000
        private const val IMAGE_BYTES = 4_000_000
        private const val DOCUMENT_XML = 16 * 1024 * 1024

        fun checkCount(count: Int) {
            if (count !in 1..MAX_ITEMS)
                throw Issue("一条消息最多添加 6 项。", "Add up to 6 attachments per message.")
        }

        fun check(items: List<Item>) {
            checkCount(items.size)
            if (items.sumOf { it.text?.length ?: 0 } > TEXT_CHARS)
                throw Issue("文件正文合计不能超过 60,000 字符。", "Use up to 60,000 characters of file text in total.")
            if (items.sumOf { it.pictures.size } > MAX_ITEMS)
                throw Issue("图片和 PDF 页面合计最多 6 张。", "Use up to 6 images and PDF pages in total.")
            if (items.sumOf { item -> item.pictures.sumOf { it.size() } } > IMAGE_BYTES)
                throw Issue("处理后图片合计超过 4 MB，请减少图片或页数。", "The converted images exceed 4 MB. Choose fewer images or pages.")
        }

        fun bundle(items: List<Item>): Images.Attachment {
            check(items)
            val data = JSONArray()
            items.forEach { item ->
                if (item.text != null) {
                    data.put(JSONObject().put("name", item.name).put("type", item.type).put("text", item.text))
                } else if (item.type == "PDF") {
                    data.put(JSONObject().put("name", item.name).put("type", "PDF").put("pagesAsImages", item.pictures.size))
                }
            }
            return Images.Attachment.group(items.flatMap { it.pictures }, if (data.length() == 0) "" else data.toString())
        }
    }

    private val resolver get() = host.contentResolver

    private fun name(uri: Uri, signal: CancellationSignal): String {
        val raw = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: Exception) { null }
        signal.throwIfCanceled()
        return raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\p{C}]"), "").trim().takeLast(160).ifBlank { "Document" }
    }

    fun read(uri: Uri, photos: Boolean, signal: CancellationSignal): Item {
        if (uri.scheme != "content" || uri.authority == null) throw IOException()
        val name = name(uri, signal)
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val type = resolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
        if (photos || type.startsWith("image/") || ext in setOf("jpg","jpeg","png","webp")) {
            val picture = try { host.images.decode(uri, signal, true) }
            catch (_: Exception) {
                throw Issue("请选择 12 MB 以内的 JPEG、PNG 或 WebP 图片。", "Choose JPEG, PNG or WebP images up to 12 MB.")
            }
            return Item(name, "IMAGE", listOf(picture))
        }
        if (ext == "pdf" || type == "application/pdf") return pdf(uri, name, signal)
        if (ext == "docx" || type == "application/vnd.openxmlformats-officedocument.wordprocessingml.document") {
            val bytes = input(uri, SOURCE_BYTES, signal) { it.bounded(SOURCE_BYTES, signal) }
            return Item(name, "DOCX", text = wordDocument(bytes, signal))
        }
        if (ext in setOf("doc", "ppt", "pptx", "xls", "xlsx", "zip", "rar", "apk", "rtf", "7z"))
            throw unsupported()
        val bytes = input(uri, TEXT_BYTES, signal) { it.bounded(TEXT_BYTES, signal) }
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: Exception) { throw unsupported() }
        if (text.any { it.isISOControl() && it !in "\t\r\n" }) throw unsupported()
        if (text.isBlank()) throw empty()
        val label = ext.takeIf { it.matches(Regex("[a-z0-9]{1,9}")) }?.uppercase(Locale.ROOT) ?: "TXT"
        return Item(name, label, text = text)
    }

    private fun empty() = Issue("此文件没有可读取的正文。", "This file contains no readable text.")
    private fun unsupported() = Issue("请选用 UTF-8 文本、DOCX、PDF 或图片。", "Choose UTF-8 text, DOCX, PDF or an image.")
    private fun tooLarge(limit: Int) = when (limit) {
        TEXT_BYTES -> Issue("文本文件不能超过 512 KB。", "Text files must be 512 KB or smaller.")
        DOCUMENT_XML -> Issue("此 DOCX 解压后过大。", "This DOCX is too large to unpack.")
        else -> Issue("单个文件不能超过 12 MB。", "Each file must be 12 MB or smaller.")
    }

    private fun <T> input(uri: Uri, limit: Int, signal: CancellationSignal, action: (InputStream) -> T): T {
        val descriptor = resolver.openAssetFileDescriptor(uri, "r", signal) ?: throw IOException()
        return descriptor.use {
            if (it.length > limit) throw tooLarge(limit)
            it.createInputStream().use(action)
        }
    }

    private fun InputStream.bounded(limit: Int, signal: CancellationSignal): ByteArray {
        val output = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            signal.throwIfCanceled()
            val n = read(buf)
            if (n < 0) break
            if (n == 0 || output.size() + n > limit) throw tooLarge(limit)
            output.write(buf, 0, n)
        }
        return output.toByteArray()
    }

    // Only the body is parsed. All entries, including skipped ones, count
    // toward the expansion budget. Do not follow links, macros or embedded objects.
    private fun wordDocument(bytes: ByteArray, signal: CancellationSignal): String {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            val buffer = ByteArray(16384)
            var remaining = DOCUMENT_XML
            var entries = 0
            while (true) {
                signal.throwIfCanceled()
                val entry = zip.nextEntry ?: break
                if (++entries > 512 || entry.size > remaining) throw tooLarge(DOCUMENT_XML)
                val xml = if (entry.name == "word/document.xml") ByteArrayOutputStream() else null
                while (true) {
                    signal.throwIfCanceled()
                    val n = zip.read(buffer)
                    if (n < 0) break
                    if (n == 0 || n > remaining) throw tooLarge(DOCUMENT_XML)
                    remaining -= n
                    xml?.write(buffer, 0, n)
                }
                if (xml != null) return wordText(xml.toByteArray(), signal)
            }
        }
        throw unsupported()
    }

    private fun wordText(xml: ByteArray, signal: CancellationSignal): String {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) throw unsupported()
        }
        parser.setInput(ByteArrayInputStream(xml), null)
        val out = StringBuilder()
        val namespaces = setOf("http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "http://purl.oclc.org/ooxml/wordprocessingml/main")
        while (true) {
            signal.throwIfCanceled()
            when (parser.nextToken()) {
                XmlPullParser.DOCDECL -> throw unsupported()
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.START_TAG -> if (parser.namespace in namespaces) when (parser.name) {
                    "t" -> out.append(parser.nextText())
                    "tab" -> out.append('\t')
                    "br", "cr" -> out.append('\n')
                }
                XmlPullParser.END_TAG -> if (parser.name == "p" && parser.namespace in namespaces) out.append('\n')
            }
            if (parser.depth > 128) throw unsupported()
            if (out.length > TEXT_CHARS) throw Issue("DOCX 正文超过 60,000 字符。", "This DOCX contains over 60,000 characters.")
        }
        return out.toString().trimEnd().ifBlank { throw empty() }
    }

    // A provider can return a pipe. PdfRenderer needs a seekable descriptor.
    // Unlink the private copy before parsing, including on failure.
    private fun seekable(context: Context, uri: Uri, signal: CancellationSignal): ParcelFileDescriptor {
        val file = File.createTempFile("pages", ".pdf", context.cacheDir)
        try {
            input(uri, SOURCE_BYTES, signal) { stream ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(16384)
                    var left = SOURCE_BYTES
                    while (true) {
                        signal.throwIfCanceled()
                        val n = stream.read(buffer)
                        if (n < 0) break
                        if (n == 0 || n > left) throw tooLarge(SOURCE_BYTES)
                        left -= n
                        output.write(buffer, 0, n)
                    }
                }
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally { file.delete() }
    }

    private fun pdf(uri: Uri, name: String, signal: CancellationSignal): Item {
        val pages = mutableListOf<Images.Attachment>()
        val descriptor = seekable(host, uri, signal)
        val renderer = try { PdfRenderer(descriptor) } catch (_: Exception) {
            descriptor.close()
            throw Issue("无法读取此 PDF，请确认文件完整且未加密。", "Choose an intact PDF without a password.")
        }
        renderer.use {
            if (renderer.pageCount !in 1..MAX_ITEMS)
                throw Issue("请选择 1 到 6 页的 PDF。", "Choose a PDF with 1 to 6 pages.")
            repeat(renderer.pageCount) { i ->
                signal.throwIfCanceled()
                renderer.openPage(i).use { page ->
                    val edge = max(page.width, page.height)
                    if (edge <= 0) throw IOException()
                    val scale = 1536f / edge
                    val pixels = Bitmap.createBitmap(max(1, (page.width * scale).roundToInt()),
                        max(1, (page.height * scale).roundToInt()), Bitmap.Config.ARGB_8888)
                    try {
                        pixels.eraseColor(Color.WHITE)
                        page.render(pixels, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        pages.add(Images.encode(pixels, i == 0))
                        if (pages.sumOf { it.size() } > IMAGE_BYTES)
                            throw Issue("此 PDF 转图后超过 4 MB。", "Converted PDF images exceed 4 MB.")
                    } finally { pixels.recycle() }
                }
            }
        }
        return Item(name, "PDF", pictures = pages)
    }
}
