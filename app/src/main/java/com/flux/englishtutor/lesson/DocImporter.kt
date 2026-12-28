/*
 * WHAT: Turns a file the learner shares or picks (an article, a paper, a book) into lessons.
 * HOW: The text is taken out of the file on the phone: Word, EPUB, OpenDocument and PowerPoint
 * are zip archives of XML; HTML, FictionBook, RTF and plain text are read directly. A PDF has no
 * simple text layer to read without a large library, so the text model extracts it (this is the
 * only step that sends the file out, to the same Gemini API as the conversation). A long text is
 * cut into parts at paragraph borders, one lesson per part. The scenario for a part is prepared
 * when it is first opened, like any other lesson. Messages are in Russian: the learner reads them.
 */
package com.flux.englishtutor.lesson

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.flux.englishtutor.prompt.TopicPreparer
import com.flux.englishtutor.settings.AppSettings
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The texts of imported lessons, one private file per lesson id. */
class DocStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "docs")

    suspend fun textOf(lessonId: String): String? = withContext(Dispatchers.IO) {
        File(dir, "$lessonId.txt").takeIf { it.exists() }?.readText()
    }

    suspend fun save(lessonId: String, text: String) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        File(dir, "$lessonId.txt").writeText(text)
    }

    suspend fun delete(lessonId: String) = withContext(Dispatchers.IO) {
        File(dir, "$lessonId.txt").delete()
        Unit
    }
}

class DocImporter(
    private val context: Context,
    private val lessonStore: LessonStore,
    private val docStore: DocStore = DocStore(context),
    private val preparer: TopicPreparer = TopicPreparer(),
) {
    /** The lessons made from the file at [uri], in reading order; throws IOException with a message for the learner. */
    suspend fun importFile(uri: Uri, settings: AppSettings): List<Lesson> {
        val (name, bytes) = withContext(Dispatchers.IO) { read(uri) }
        val text = when (DocText.kindOf(name, bytes)) {
            DocText.Kind.Pdf -> {
                if (!settings.hasApiKey) throw IOException("Для PDF нужен ключ Gemini: введите его в настройках.")
                if (bytes.size > MAX_PDF_BYTES) throw IOException("PDF больше 14 МБ. Разделите его на части или сохраните как текст.")
                preparer.extractPdf(settings.apiKey, settings.textModel, bytes)
            }
            DocText.Kind.OldWord -> throw IOException("Старый формат .doc не читается. Сохраните файл как .docx или PDF.")
            else -> withContext(Dispatchers.Default) { DocText.extract(name, bytes) }
        }
        return importText(name.substringBeforeLast('.').ifBlank { "Text" }, text)
    }

    /** The lessons made from shared [text]. */
    suspend fun importText(title: String, text: String): List<Lesson> {
        val clean = DocText.tidy(text)
        if (clean.length < MIN_CHARS) {
            throw IOException("В файле почти нет текста. Если это скан или картинки, сохраните его как PDF с текстом.")
        }
        val parts = DocText.split(clean, PART_CHARS).take(MAX_PARTS)
        val now = System.currentTimeMillis()
        val shortTitle = title.trim().take(MAX_TITLE)
        return parts.mapIndexed { index, part ->
            val lesson = Lesson(
                // Ids sort by creation, which keeps the parts of a book in order.
                id = "custom-${now + index}",
                title = if (parts.size == 1) shortTitle else "$shortTitle (${index + 1}/${parts.size})",
                request = "Talk about the text \"$shortTitle\"" + if (parts.size == 1) "" else ", part ${index + 1} of ${parts.size}",
                custom = true,
            )
            docStore.save(lesson.id, part)
            lessonStore.save(lesson)
            lesson
        }
    }

    private fun read(uri: Uri): Pair<String, ByteArray> {
        var name = uri.lastPathSegment ?: "file"
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0)
            }
        } catch (e: RuntimeException) {
            // Some providers do not answer the name query; the path segment is good enough.
        }
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_BYTES) throw IOException("Файл больше 40 МБ. Возьмите файл поменьше или одну главу.")
                }
                out.toByteArray()
            }
        } catch (e: SecurityException) {
            throw IOException("Нет доступа к файлу. Выберите его ещё раз через кнопку «Добавить текст».", e)
        } ?: throw IOException("Файл не открывается.")
        return name to bytes
    }

    private companion object {
        const val MAX_BYTES = 40 * 1024 * 1024
        const val MAX_PDF_BYTES = 14 * 1024 * 1024
        const val MIN_CHARS = 200
        const val PART_CHARS = 24_000
        const val MAX_PARTS = 200
        const val MAX_TITLE = 60
    }
}

/** Text extraction and splitting; pure functions without Android dependencies, so they can be unit-tested on the JVM. */
object DocText {
    enum class Kind { Pdf, Zip, OldWord, Rtf, Markup, Plain }

    fun kindOf(name: String, bytes: ByteArray): Kind {
        fun startsWith(vararg values: Int) = bytes.size >= values.size && values.indices.all { (bytes[it].toInt() and 0xFF) == values[it] }
        val lower = name.lowercase()
        return when {
            startsWith(0x25, 0x50, 0x44, 0x46) -> Kind.Pdf
            startsWith(0x50, 0x4B, 0x03, 0x04) -> Kind.Zip
            startsWith(0xD0, 0xCF, 0x11, 0xE0) -> Kind.OldWord
            startsWith(0x7B, 0x5C, 0x72, 0x74, 0x66) -> Kind.Rtf
            lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".xhtml") || lower.endsWith(".fb2") || lower.endsWith(".xml") -> Kind.Markup
            else -> Kind.Plain
        }
    }

    /** The plain text of a non-PDF file; throws IOException with a message for the learner. */
    fun extract(name: String, bytes: ByteArray): String = when (kindOf(name, bytes)) {
        Kind.Zip -> fromZip(bytes)
        Kind.Rtf -> fromRtf(String(bytes, Charsets.ISO_8859_1))
        Kind.Markup -> fromMarkup(decode(bytes))
        Kind.Plain -> decode(bytes).also {
            val odd = it.count { c -> c.code < 9 || c == '\uFFFD' }
            if (it.isNotEmpty() && odd * 20 > it.length) throw IOException("Этот формат не читается. Подойдут PDF, Word (.docx), EPUB, FB2, TXT, HTML.")
        }
        Kind.Pdf, Kind.OldWord -> throw IOException("Этот формат здесь не читается.")
    }

    /** UTF-8 when the bytes are valid UTF-8 (with or without BOM), UTF-16 with a BOM, otherwise Windows-1251. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, Charsets.UTF_16LE).removePrefix("\uFEFF")
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, Charsets.UTF_16BE).removePrefix("\uFEFF")
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (e: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1251"))
        }
    }

    private fun fromZip(bytes: ByteArray): String {
        val entries = LinkedHashMap<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val wanted = name == "word/document.xml" || name == "content.xml" ||
                        (name.startsWith("ppt/slides/slide") && name.endsWith(".xml")) ||
                        name.endsWith(".xhtml") || name.endsWith(".html") || name.endsWith(".htm")
                    if (wanted) {
                        // A book is a few megabytes of text; more means a damaged or hostile archive.
                        // The limit is checked while reading, so such a file never fills the memory.
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_UNZIPPED) throw IOException("Файл слишком большой после распаковки.")
                            out.write(buffer, 0, read)
                        }
                        entries[name] = out.toByteArray()
                    }
                }
            }
        } catch (e: java.util.zip.ZipException) {
            throw IOException("Файл повреждён и не открывается.", e)
        }
        entries["word/document.xml"]?.let { return fromRuns(decode(it), WORD_TOKEN) }
        entries["content.xml"]?.let { return fromXml(decode(it), paragraphEnd = "</text:p>", lineBreak = "<text:line-break") }
        val slides = entries.filterKeys { it.startsWith("ppt/slides/slide") }
        if (slides.isNotEmpty()) {
            return slides.toSortedMap(compareBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }).values
                .joinToString("\n\n") { fromRuns(decode(it), SLIDE_TOKEN) }
        }
        val pages = entries.filterKeys { it.endsWith("html") || it.endsWith(".htm") }
        if (pages.isNotEmpty()) return pages.values.joinToString("\n\n") { fromMarkup(decode(it)) }
        throw IOException("В этом архиве нет текста. Подойдут Word (.docx), EPUB, презентация (.pptx) или OpenDocument (.odt).")
    }

    /**
     * WHAT: The visible text of Word or PowerPoint XML.
     * HOW: Only text runs are taken, with paragraph ends, line breaks and tabs. Everything else in
     * the file that looks like text is not: citation-manager field codes, deleted tracked changes,
     * picture offsets. Fallback copies of text boxes are dropped, so their text is not doubled.
     */
    private fun fromRuns(xml: String, token: Regex): String {
        val out = StringBuilder()
        for (match in token.findAll(xml.replace(FALLBACK, ""))) {
            val text = match.groups[1]?.value
            when {
                text != null -> out.append(text)
                match.value.startsWith("</") -> out.append('\n')
                match.value.contains(":tab") -> out.append(' ')
                else -> out.append('\n')
            }
        }
        return unescape(out.toString())
    }

    private fun fromXml(xml: String, paragraphEnd: String, lineBreak: String): String =
        unescape(xml.replace(paragraphEnd, "\n").replace(lineBreak, "\n$lineBreak").replace(TAG, ""))

    /** HTML, XHTML and FictionBook: scripts, styles and embedded images are dropped, block tags become line breaks. */
    fun fromMarkup(markup: String): String =
        unescape(
            markup.replace(HIDDEN, " ")
                .replace(BLOCK, "\n")
                .replace(TAG, ""),
        )

    private fun fromRtf(rtf: String): String {
        val out = StringBuilder()
        var i = 0
        var depthToSkip = -1
        var depth = 0
        val cp1251 = Charset.forName("windows-1251")
        while (i < rtf.length) {
            val c = rtf[i]
            when {
                c == '{' -> {
                    depth++
                    // Font tables, style sheets, pictures and other destinations hold no text.
                    if (depthToSkip < 0 && RTF_SKIPPED.any { rtf.startsWith(it, i + 1) }) depthToSkip = depth
                    i++
                }
                c == '}' -> {
                    if (depth == depthToSkip) depthToSkip = -1
                    depth--
                    i++
                }
                c == '\\' && i + 1 < rtf.length -> {
                    val next = rtf[i + 1]
                    if (next == '\'' && i + 3 < rtf.length) {
                        val code = rtf.substring(i + 2, i + 4).toIntOrNull(16)
                        if (code != null && depthToSkip < 0) out.append(String(byteArrayOf(code.toByte()), cp1251))
                        i += 4
                    } else if (next.isLetter()) {
                        var j = i + 1
                        while (j < rtf.length && rtf[j].isLetter()) j++
                        val word = rtf.substring(i + 1, j)
                        var k = j
                        if (k < rtf.length && (rtf[k] == '-' || rtf[k].isDigit())) {
                            k++
                            while (k < rtf.length && rtf[k].isDigit()) k++
                        }
                        val number = rtf.substring(j, k).toIntOrNull()
                        if (k < rtf.length && rtf[k] == ' ') k++
                        if (word == "u" && number != null) {
                            if (depthToSkip < 0) out.append((if (number < 0) number + 65536 else number).toChar())
                            // What follows \uN is its fallback for old readers: one character or one \'hh.
                            if (rtf.startsWith("\\'", k) && k + 3 < rtf.length) k += 4 else if (k < rtf.length && rtf[k] != '\\' && rtf[k] != '{' && rtf[k] != '}') k++
                        } else if (depthToSkip < 0) {
                            when (word) {
                                "par", "line", "sect", "page" -> out.append('\n')
                                "tab" -> out.append(' ')
                                else -> RTF_SYMBOLS[word]?.let { out.append(it) }
                            }
                        }
                        i = k
                    } else {
                        if (depthToSkip < 0 && (next == '\\' || next == '{' || next == '}')) out.append(next)
                        i += 2
                    }
                }
                else -> {
                    if (depthToSkip < 0 && c != '\r' && c != '\n') out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun unescape(text: String): String =
        ENTITY.replace(text) { match ->
            val body = match.groupValues[1]
            when {
                body.startsWith("#x") || body.startsWith("#X") -> body.drop(2).toIntOrNull(16)?.let(::codePoint)
                body.startsWith("#") -> body.drop(1).toIntOrNull()?.let(::codePoint)
                else -> ENTITIES[body]
            } ?: match.value
        }

    private fun codePoint(code: Int): String? =
        if (Character.isValidCodePoint(code) && code != 0) String(Character.toChars(code)) else null

    /** One paragraph per line, single spaces, at most one empty line in a row. */
    fun tidy(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n').replace('\u00A0', ' ')
            .lines().joinToString("\n") { it.replace(SPACES, " ").trim() }
            .replace(BLANK_LINES, "\n\n").trim()

    /** Cuts [text] into parts of at most about [limit] characters, at paragraph borders where possible. */
    fun split(text: String, limit: Int): List<String> {
        if (text.length <= limit) return listOf(text)
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        for (paragraph in text.split("\n")) {
            var rest = paragraph
            // A single paragraph longer than a part (a text without line breaks) is cut at a sentence or a space.
            while (rest.length > limit) {
                if (current.isNotEmpty()) {
                    parts += current.toString().trim()
                    current.clear()
                }
                var cut = rest.lastIndexOf(". ", limit)
                if (cut < limit / 2) cut = rest.lastIndexOf(' ', limit)
                if (cut < limit / 2) cut = limit - 1
                parts += rest.substring(0, cut + 1).trim()
                rest = rest.substring(cut + 1)
            }
            if (current.length + rest.length + 1 > limit && current.isNotEmpty()) {
                parts += current.toString().trim()
                current.clear()
            }
            current.append(rest).append('\n')
        }
        if (current.isNotBlank()) parts += current.toString().trim()
        return parts.filter { it.isNotBlank() }
    }

    private const val MAX_UNZIPPED = 60L * 1024 * 1024
    private val TAG = Regex("<[^>]*>")
    private val HIDDEN = Regex("<(script|style|head|binary)\\b[^>]*>.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val BLOCK = Regex("</?(p|div|br|h[1-6]|li|tr|section|title|subtitle|blockquote|empty-line|v|stanza)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(#?[A-Za-z0-9]{1,10});")
    private val SPACES = Regex("[ \\t\\u000B\\f]+")
    private val BLANK_LINES = Regex("\\n{3,}")
    private val FALLBACK = Regex("<mc:Fallback\\b.*?</mc:Fallback>", RegexOption.DOT_MATCHES_ALL)
    private val WORD_TOKEN = Regex("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>|</w:p>|<w:tab\\b[^>]*/>|<w:br\\b[^>]*/>|<w:cr\\b[^>]*/>")
    private val SLIDE_TOKEN = Regex("<a:t(?:\\s[^>]*)?>([^<]*)</a:t>|</a:p>|<a:tab\\b[^>]*/>|<a:br\\b[^>]*/>")
    private val RTF_SYMBOLS = mapOf(
        "rquote" to "’", "lquote" to "‘", "rdblquote" to "”", "ldblquote" to "“",
        "emdash" to "—", "endash" to "–", "bullet" to "•", "emspace" to " ", "enspace" to " ",
    )
    private val RTF_SKIPPED = listOf("\\fonttbl", "\\colortbl", "\\stylesheet", "\\info", "\\pict", "\\*", "\\header", "\\footer", "\\object")
    private val ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "mdash" to "—", "ndash" to "–", "hellip" to "…", "laquo" to "«", "raquo" to "»",
        "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "copy" to "©", "deg" to "°",
        "plusmn" to "±", "times" to "×", "micro" to "µ", "le" to "≤", "ge" to "≥",
    )
}
