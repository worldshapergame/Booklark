package com.brainiac.booklark.translate

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * An EPUB's text: the documents of its spine in order (and its navigation document, whose titles are read too), and
 * the titles of its NCX table of contents. Written back, it is the same book with those translated and its language
 * changed; its styles, pictures, fonts and links are copied as they are, so it reads and finds its places as before.
 */
class EpubText(file: File) : BookText {
    private val zip = ZipFile(file)

    /** The package document (OPF), its folder, and its text. */
    private val opfPath: String
    private val opf: String

    /** The spine's documents, as zip entries, in order (MuPDF's chapters). */
    val spine: List<String>
    override val parts: List<String>
    private val ncxPath: String?

    init {
        val container = parse(bytes("META-INF/container.xml") ?: throw IOException("Not an EPUB: no META-INF/container.xml"))
        opfPath = elements(container, "rootfile").firstNotNullOfOrNull { it.getAttribute("full-path").ifEmpty { null } }
            ?.let { resolve("", it) } ?: throw IOException("Not an EPUB: no package document")
        val opfBytes = bytes(opfPath) ?: throw IOException("Not an EPUB: $opfPath is missing")
        opf = XmlText.decode(opfBytes)
        val pkg = parse(opfBytes)
        val base = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        class Item(val path: String, val type: String, val properties: String)
        val items = LinkedHashMap<String, Item>()
        for (e in elements(pkg, "item")) {
            val href = e.getAttribute("href").ifEmpty { continue }
            items[e.getAttribute("id")] = Item(resolve(base, href), e.getAttribute("media-type"), e.getAttribute("properties"))
        }
        val spineElement = elements(pkg, "spine").firstOrNull()
        spine = elements(pkg, "itemref").mapNotNull { items[it.getAttribute("idref")]?.path }
        val documents = items.values.filter { it.type == "application/xhtml+xml" || it.type == "text/html" }.map { it.path }.toSet()
        val nav = items.values.firstOrNull { "nav" in it.properties.split(' ') }?.path
        parts = (spine.filter { it in documents && zip.getEntry(it) != null } + listOfNotNull(nav?.takeIf { zip.getEntry(it) != null }))
            .distinct()
        ncxPath = (spineElement?.getAttribute("toc")?.let { items[it]?.path }
            ?: items.values.firstOrNull { it.type == "application/x-dtbncx+xml" }?.path)?.takeIf { zip.getEntry(it) != null }
    }

    private val ncx: String? = ncxPath?.let { bytes(it) }?.let(XmlText::decode)

    /** Where each title of the NCX is: its text's start and end. */
    private val titleRanges: List<IntRange> = ncx?.let(::textRanges).orEmpty()

    override val titles: List<String> = titleRanges.map { Markup.decode(ncx!!.substring(it.first, it.last + 1)).trim() }

    override fun read(part: String): String = XmlText.decode(bytes(part) ?: throw IOException("$part is missing"))

    override fun part(chapter: Int): Int? = spine.getOrNull(chapter)?.let { parts.indexOf(it) }?.takeIf { it >= 0 }

    override fun write(out: File, language: String, documents: Map<String, String>, titles: Map<String, String>, title: String?) {
        out.parentFile?.mkdirs()
        val tmp = File(out.path + ".part")
        ZipOutputStream(tmp.outputStream().buffered(1 shl 16)).use { zout ->
            // the mimetype first and stored, as readers look for it
            put(zout, "mimetype", "application/epub+zip".toByteArray(Charsets.US_ASCII), stored = true)
            for (entry in zip.entries()) {
                val name = entry.name
                if (name == "mimetype" || entry.isDirectory) continue
                val bytes = when (name) {
                    in documents -> XmlText.utf8(XmlText.relang(documents.getValue(name), language)).toByteArray(Charsets.UTF_8)
                    opfPath -> XmlText.utf8(relanguage(title?.let { XmlText.retitle(opf, "title", it) } ?: opf, language)).toByteArray(Charsets.UTF_8)
                    ncxPath -> XmlText.utf8(XmlText.relang(retitled(titles), language)).toByteArray(Charsets.UTF_8)
                    else -> zip.getInputStream(entry).use { it.readBytes() }
                }
                put(zout, name, bytes, stored = name.substringAfterLast('.').lowercase() in PACKED)
            }
        }
        if (!tmp.renameTo(out)) { out.delete(); if (!tmp.renameTo(out)) throw IOException("Couldn't write $out") }
    }

    override fun close() = zip.close()

    /** The NCX with each title that has a translation in [titles] replaced by it. */
    private fun retitled(titles: Map<String, String>): String {
        val text = ncx ?: return ""
        val out = StringBuilder(text.length)
        var at = 0
        for ((i, r) in titleRanges.withIndex()) {
            val translation = titles[this.titles[i]] ?: continue
            out.append(text, at, r.first).append(Markup.escape(translation))
            at = r.last + 1
        }
        return out.append(text, at, text.length).toString()
    }

    private fun bytes(name: String): ByteArray? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }

    private companion object {
        /** Kinds of file that are compressed already, so they are stored as they are. */
        val PACKED = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "mp3", "mp4", "m4a", "ogg", "woff", "woff2")

        fun put(zout: ZipOutputStream, name: String, bytes: ByteArray, stored: Boolean) {
            val e = ZipEntry(name)
            if (stored) {
                e.method = ZipEntry.STORED
                e.size = bytes.size.toLong()
                e.compressedSize = bytes.size.toLong()
                e.crc = CRC32().apply { update(bytes) }.value
            }
            zout.putNextEntry(e)
            zout.write(bytes)
            zout.closeEntry()
        }

        fun parse(bytes: ByteArray): org.w3c.dom.Document {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = true
            // a book's XML is read, never anything it points to
            runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", false) }
            runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            f.isExpandEntityReferences = false
            val builder = f.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> org.xml.sax.InputSource(ByteArrayInputStream(ByteArray(0))) }
            return builder.parse(ByteArrayInputStream(bytes))
        }

        fun elements(doc: org.w3c.dom.Document, local: String): List<Element> {
            val list = doc.getElementsByTagNameNS("*", local)
            return (0 until list.length).map { list.item(it) as Element }
        }

        /** [href] (relative, %-encoded, perhaps with a fragment) from the folder [base] as a zip entry's name. */
        fun resolve(base: String, href: String): String {
            val path = percentDecoded(href.substringBefore('#'))
            val segments = ArrayList<String>()
            for (s in (if (path.startsWith("/")) path.substring(1) else base + path).split('/')) {
                when (s) {
                    "", "." -> {}
                    ".." -> segments.removeLastOrNull()
                    else -> segments += s
                }
            }
            return segments.joinToString("/")
        }

        fun percentDecoded(s: String): String {
            if ('%' !in s) return s
            val bytes = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 2 < s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) { bytes.write(v); i += 3; continue }
                }
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
            return bytes.toString(Charsets.UTF_8)
        }

        /** Where the text of each `<text>` element in a navLabel or docTitle is (the NCX's titles). */
        fun textRanges(ncx: String): List<IntRange> {
            val out = ArrayList<IntRange>()
            val tokens = Markup.tokens(ncx)
            for ((i, t) in tokens.withIndex()) {
                if (t.kind != Token.Kind.OPEN || t.name != "text" || t.selfClosing) continue
                val text = tokens.getOrNull(i + 1)?.takeIf { it.kind == Token.Kind.TEXT } ?: continue
                if (tokens.getOrNull(i + 2)?.kind != Token.Kind.CLOSE) continue
                if (Markup.decode(ncx.substring(text.start, text.end)).any(Char::isLetter)) out += text.start until text.end
            }
            return out
        }

        /** The OPF with its first dc:language saying [language]. */
        fun relanguage(opf: String, language: String): String {
            val tokens = Markup.tokens(opf)
            for ((i, t) in tokens.withIndex()) {
                if (t.kind != Token.Kind.OPEN || t.name != "language" || t.selfClosing) continue
                val end = tokens.getOrNull(i + 1)?.takeIf { it.kind == Token.Kind.TEXT }?.end ?: t.end
                return opf.substring(0, t.end) + Markup.escape(language) + opf.substring(end)
            }
            return opf
        }
    }
}
