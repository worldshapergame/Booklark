package com.brainiac.booklark.core.convert

import java.io.OutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A chapter: its title (for the contents) and its XHTML body content. */
data class Chapter(val title: String, val body: String)

/** A file inside the book (an image), at [path] relative to the chapters. */
class Resource(val path: String, val mediaType: String, val bytes: ByteArray)

/** A book ready to be written as EPUB 3. */
data class EpubBook(
    val title: String,
    val author: String? = null,
    val language: String? = null,
    val chapters: List<Chapter>,
    val resources: List<Resource> = emptyList(),
    /** Path of the cover image among [resources]. */
    val cover: String? = null,
    /** Style rules of the book's own, after the usual ones. */
    val css: String? = null,
)

/** Writes [EpubBook]s. Converted documents become EPUBs so they get MuPDF's reflowable layout and the app's EPUB handling. */
object EpubWriter {
    private const val CSS = """
body { margin: 0; line-height: 1.45; }
h1, h2, h3, h4, h5, h6 { line-height: 1.2; margin: 1.2em 0 0.5em; }
p { margin: 0 0 0.6em; }
p.center { text-align: center; }
p.right { text-align: right; }
table { border-collapse: collapse; margin: 0.6em 0; }
td, th { border: 1px solid #999; padding: 0.2em 0.4em; vertical-align: top; }
img { max-width: 100%; }
aside { font-size: 0.85em; margin: 0.4em 0; }
a.noteref { vertical-align: super; font-size: 0.75em; text-decoration: none; }
"""

    fun write(book: EpubBook, out: OutputStream) {
        val id = "urn:uuid:" + UUID.nameUUIDFromBytes((book.title + book.author + book.chapters.size).toByteArray())
        val chapters = book.chapters.ifEmpty { listOf(Chapter(book.title, "<p></p>")) }
        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray, store: Boolean = false) {
                val e = ZipEntry(name)
                if (store) { e.method = ZipEntry.STORED; e.size = bytes.size.toLong(); e.compressedSize = bytes.size.toLong(); e.crc = CRC32().apply { update(bytes) }.value }
                z.putNextEntry(e); z.write(bytes); z.closeEntry()
            }
            put("mimetype", "application/epub+zip".toByteArray(), store = true)
            put("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray())
            val manifest = StringBuilder()
            manifest.append("""<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
            manifest.append("""<item id="css" href="style.css" media-type="text/css"/>""")
            chapters.indices.forEach { manifest.append("""<item id="c$it" href="c$it.xhtml" media-type="application/xhtml+xml"/>""") }
            book.resources.forEachIndexed { i, r ->
                val props = if (r.path == book.cover) """ properties="cover-image"""" else ""
                manifest.append("""<item id="r$i" href="${Xhtml.attr(r.path)}" media-type="${r.mediaType}"$props/>""")
            }
            val coverMeta = book.resources.indexOfFirst { it.path == book.cover }.takeIf { it >= 0 }?.let { """<meta name="cover" content="r$it"/>""" } ?: ""
            put("OEBPS/content.opf", """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">$id</dc:identifier>
<dc:title>${Xhtml.text(book.title)}</dc:title>
${book.author?.let { "<dc:creator>${Xhtml.text(it)}</dc:creator>" } ?: ""}
<dc:language>${Xhtml.text(book.language ?: "und")}</dc:language>
<meta property="dcterms:modified">2000-01-01T00:00:00Z</meta>
$coverMeta
</metadata>
<manifest>$manifest</manifest>
<spine>${chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" }}</spine>
</package>""".toByteArray())
            put("OEBPS/nav.xhtml", Xhtml.page("Contents", """<nav epub:type="toc" id="toc"><ol>${
                chapters.withIndex().joinToString("") { (i, c) -> """<li><a href="c$i.xhtml">${Xhtml.text(c.title.ifBlank { "Part ${i + 1}" })}</a></li>""" }
            }</ol></nav>""", book.language).toByteArray())
            put("OEBPS/style.css", (CSS.trimIndent() + (book.css?.let { "\n" + it } ?: "")).toByteArray())
            chapters.forEachIndexed { i, c -> put("OEBPS/c$i.xhtml", Xhtml.page(c.title, c.body, book.language).toByteArray()) }
            book.resources.forEach { put("OEBPS/${it.path}", it.bytes) }
        }
    }
}

/** Small helpers for writing well-formed XHTML. */
object Xhtml {
    fun text(s: String): String {
        val b = StringBuilder(s.length + 16)
        for (ch in s) when {
            ch == '&' -> b.append("&amp;")
            ch == '<' -> b.append("&lt;")
            ch == '>' -> b.append("&gt;")
            // characters XML forbids (control codes from old documents)
            ch < ' ' && ch != '\n' && ch != '\t' && ch != '\r' -> {}
            ch == '￾' || ch == '￿' -> {}
            else -> b.append(ch)
        }
        return b.toString()
    }

    fun attr(s: String) = text(s).replace("\"", "&quot;")

    /** [s] with XML's character references read: the text they stand for. */
    fun unescape(s: String): String = if ('&' !in s) s else REFERENCE.replace(s) { m ->
        val r = m.groupValues[1]
        when {
            r.startsWith("#x") || r.startsWith("#X") -> r.drop(2).toIntOrNull(16)?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) }
            r.startsWith("#") -> r.drop(1).toIntOrNull()?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) }
            else -> NAMED[r]
        } ?: m.value
    }

    private val REFERENCE = Regex("&(#[0-9]+|#[xX][0-9A-Fa-f]+|[A-Za-z]+);")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0")

    fun page(title: String, body: String, language: String?): String = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"${language?.let { " xml:lang=\"${attr(it)}\" lang=\"${attr(it)}\"" } ?: ""}>
<head><meta charset="utf-8"/><title>${text(title)}</title><link rel="stylesheet" type="text/css" href="style.css"/></head>
<body>
$body
</body>
</html>"""

    /** The media type of an image file name. */
    fun imageType(name: String): String? = when (name.substringAfterLast('.').lowercase()) {
        "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"; "svg" -> "image/svg+xml"
        "webp" -> "image/webp"; "bmp" -> "image/bmp"; else -> null
    }
}

/**
 * Collects a document's content while converting: paragraphs go into chapters (a new chapter starts at each
 * top-level heading), footnotes become EPUB note links with the note at the end of the chapter.
 */
class BookBuilder(private val splitLevel: Int = 1) {
    private val chapters = mutableListOf<Chapter>()
    private var title = ""
    private val body = StringBuilder()
    private val notes = StringBuilder()
    private var noteCount = 0
    val resources = mutableListOf<Resource>()

    fun heading(level: Int, html: String, plain: String) {
        if (level <= splitLevel && body.isNotBlank()) flush()
        if (level <= splitLevel || title.isEmpty()) title = plain.trim().take(120)
        body.append("<h${level.coerceIn(1, 6)}>").append(html).append("</h${level.coerceIn(1, 6)}>\n")
    }

    fun block(html: String) { body.append(html).append('\n') }

    /** Adds a footnote and returns the marker to put in the text where it is cited. */
    fun note(label: String, html: String): String {
        val n = ++noteCount
        notes.append("""<aside epub:type="footnote" id="fn$n"><p><a href="#ref$n">${Xhtml.text(label)}</a> $html</p></aside>""").append('\n')
        return """<a epub:type="noteref" class="noteref" id="ref$n" href="#fn$n">${Xhtml.text(label)}</a>"""
    }

    /** Stores an image and returns its path for an img src. */
    fun image(name: String, bytes: ByteArray): String? {
        val type = Xhtml.imageType(name) ?: return null
        val path = "images/" + name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (resources.none { it.path == path }) resources += Resource(path, type, bytes)
        return path
    }

    private fun flush() {
        if (body.isBlank() && notes.isBlank()) return
        chapters += Chapter(title, body.toString() + notes.toString())
        body.setLength(0); notes.setLength(0); title = ""
    }

    fun build(title: String, author: String?, language: String?): EpubBook {
        flush()
        return EpubBook(title, author, language, chapters.toList(), resources.toList(), cover = null)
    }
}
