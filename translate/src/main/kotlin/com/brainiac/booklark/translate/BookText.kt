package com.brainiac.booklark.translate

import java.io.Closeable
import java.io.File
import java.nio.charset.Charset

/**
 * A book's text as documents of XHTML (or FictionBook, or HTML) that are translated one by one, and the book written
 * out again with them translated: an EPUB ([EpubText]) or a single document ([OneDocument]).
 */
interface BookText : Closeable {
    /** The documents' names, in reading order. */
    val parts: List<String>

    /** [part]'s text. */
    fun read(part: String): String

    /** The titles of the table of contents, as text. */
    val titles: List<String>

    /** The index in [parts] of the reader's [chapter] (as MuPDF counts them), or null when it isn't one of them. */
    fun part(chapter: Int): Int?

    /**
     * Writes the book to [out] in [language] (a BCP-47 tag): [documents] (by part) in place of its parts, the others
     * as they were, and [titles] (by title) in place of the table of contents' titles; with [title], the book is called
     * that. Pictures, styles and the rest are copied as they are.
     */
    fun write(out: File, language: String, documents: Map<String, String>, titles: Map<String, String>, title: String? = null)

    override fun close() {}
}

/**
 * A book that is one document: the XHTML a fixed-page book is reflowed into, an HTML page or a FictionBook (FB2), whose
 * pictures are inside it. It is written back in UTF-8, saying so.
 */
class OneDocument(private val file: File) : BookText {
    override val parts = listOf(file.name)
    override val titles = emptyList<String>()

    override fun read(part: String): String = XmlText.decode(file.readBytes())

    override fun part(chapter: Int): Int? = 0

    override fun write(out: File, language: String, documents: Map<String, String>, titles: Map<String, String>, title: String?) {
        val text = (documents[file.name] ?: read(file.name)).let { t ->
            // a FictionBook's title is its book-title; an HTML page's, its title
            if (title == null) t else XmlText.retitle(t, if (file.extension.equals("fb2", ignoreCase = true)) "book-title" else "title", title)
        }
        out.parentFile?.mkdirs()
        val tmp = File(out.path + ".part")
        tmp.writeText(XmlText.utf8(XmlText.relang(text, language)), Charsets.UTF_8)
        if (!tmp.renameTo(out)) { out.delete(); if (!tmp.renameTo(out)) error("Couldn't write $out") }
    }
}

/** Reading and writing XML and HTML text: its encoding, and the language it says it is in. */
internal object XmlText {
    private val DECLARED = Regex("""^\s*<\?xml[^>]*?\sencoding\s*=\s*["']([A-Za-z0-9._:-]+)["']""")
    private val META = Regex("""<meta\s[^>]*?charset\s*=\s*["']?([A-Za-z0-9._:-]+)""", RegexOption.IGNORE_CASE)

    /**
     * [doc] with the text of its first element called [name] (its name without a prefix, so "title" is dc:title too)
     * made [text]; as it was when it has none.
     */
    fun retitle(doc: String, name: String, text: String): String {
        val tokens = Markup.tokens(doc)
        for ((i, t) in tokens.withIndex()) {
            if (t.kind != Token.Kind.OPEN || t.name != name || t.selfClosing) continue
            val end = (i + 1 until tokens.size).firstOrNull { tokens[it].kind == Token.Kind.CLOSE && tokens[it].name == name } ?: return doc
            return doc.substring(0, t.end) + Markup.escape(text) + doc.substring(tokens[end].start)
        }
        return doc
    }

    /** [bytes] as text, in the encoding its byte order mark, XML declaration or HTML meta says (UTF-8 if none). */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        // what it says, from its first bytes read as ASCII
        val head = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
        val name = DECLARED.find(head)?.groupValues?.get(1) ?: META.find(head)?.groupValues?.get(1)
        val charset = name?.let { runCatching { Charset.forName(it) }.getOrNull() }
            ?.takeUnless { it.name().startsWith("UTF-16") } ?: Charsets.UTF_8
        return String(bytes, charset)
    }

    /** [text] saying it is UTF-8, in its XML declaration and its HTML meta (when they say otherwise). */
    fun utf8(text: String): String {
        var s = text
        DECLARED.find(s)?.groups?.get(1)?.let { g -> if (!g.value.equals("UTF-8", true)) s = s.replaceRange(g.range, "UTF-8") }
        META.find(s.substring(0, minOf(s.length, 4096)))?.groups?.get(1)?.let { g ->
            if (!g.value.equals("UTF-8", true)) s = s.replaceRange(g.range, "UTF-8")
        }
        return s
    }

    /**
     * [doc] saying it is in [language]: the lang and xml:lang of its root (XHTML), or the book's own language in its
     * title-info (FictionBook). Nothing is added where it said nothing.
     */
    fun relang(doc: String, language: String): String {
        val tokens = Markup.tokens(doc)
        val root = tokens.firstOrNull { it.kind == Token.Kind.OPEN } ?: return doc
        if (root.name == "fictionbook") {
            var inTitleInfo = false
            for ((i, t) in tokens.withIndex()) {
                when {
                    t.kind == Token.Kind.OPEN && t.name == "title-info" -> inTitleInfo = true
                    t.kind == Token.Kind.CLOSE && t.name == "title-info" -> return doc
                    inTitleInfo && t.kind == Token.Kind.OPEN && t.name == "lang" && !t.selfClosing -> {
                        val end = tokens.getOrNull(i + 1)?.takeIf { it.kind == Token.Kind.TEXT }?.end ?: t.end
                        return doc.substring(0, t.end) + Markup.escape(language) + doc.substring(end)
                    }
                }
            }
            return doc
        }
        val tag = doc.substring(root.start, root.end)
        val changed = LANG.replace(tag) { m -> m.groupValues[1] + m.groupValues[2] + Markup.escape(language) + m.groupValues[2] }
        return if (changed == tag) doc else doc.substring(0, root.start) + changed + doc.substring(root.end)
    }

    private val LANG = Regex("""(\s(?:xml:)?lang\s*=\s*)(["'])[^"']*\2""")
}
