package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Small books in every format the app opens, made on the device so the tests need no binary fixtures. */
object Fixtures {
    private const val TEXT = "It was a quiet morning in the orchard. The rows of trees stood still and the grass was wet."

    fun all(dir: File): Map<String, File> = linkedMapOf(
        "pdf" to pdf(File(dir, "sample.pdf")),
        "epub" to epub(File(dir, "sample.epub")),
        "fb2" to File(dir, "sample.fb2").apply { writeText(FB2) },
        "txt" to File(dir, "sample.txt").apply { writeText("The Orchard\n\n$TEXT\n\n$TEXT\n") },
        "html" to File(dir, "sample.html").apply { writeText("<html><head><title>The Orchard</title></head><body><h1>The Orchard</h1><p>$TEXT</p></body></html>") },
        "md" to File(dir, "sample.md").apply { writeText("# The Orchard\n\n$TEXT\n\n*Second* paragraph with **bold** words.\n") },
        "svg" to File(dir, "sample.svg").apply { writeText("""<svg xmlns="http://www.w3.org/2000/svg" width="200" height="300"><rect width="200" height="300" fill="#2f6b4f"/><circle cx="100" cy="150" r="60" fill="#f4ebdd"/></svg>""") },
        "png" to File(dir, "sample.png").apply { outputStream().use { page(0).compress(Bitmap.CompressFormat.PNG, 100, it) } },
        "cbz" to zip(File(dir, "sample.cbz"), (1..3).associate { "page$it.png" to png(it) }),
        "cbt" to tar(File(dir, "sample.cbt"), (1..3).associate { "page$it.png" to png(it) }),
        "cb7" to sevenZ(File(dir, "sample.cb7"), (1..3).associate { "page$it.png" to png(it) }),
        // a folder, a note and pages whose order needs natural sorting (page2 before page10)
        "cbr" to rar(File(dir, "sample.cbr"), linkedMapOf("pages" to null, "pages/page10.png" to png(3), "pages/page2.png" to png(2),
            "pages/page1.png" to png(1), "notes.txt" to "not a page".toByteArray())),
        "rtf" to File(dir, "sample.rtf").apply { writeText("{\\rtf1\\ansi{\\fonttbl\\f0\\fswiss Helvetica;}\\f0\\pard {\\b The Orchard}\\par $TEXT\\par}") },
        "docx" to docx(File(dir, "sample.docx")),
        "fb2.zip" to zip(File(dir, "sample.fb2.zip"), mapOf("inner/sample2.fb2" to FB2.replace("The Orchard", "The Orchard Zipped").toByteArray())),
    )

    private fun page(n: Int): Bitmap {
        val b = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(240 - n * 30, 230, 200))
        c.drawCircle(150f, 225f, 80f, Paint().apply { color = Color.rgb(40, 80 + n * 40, 60) })
        c.drawText("Page $n", 120f, 60f, Paint().apply { textSize = 28f; color = Color.BLACK })
        return b
    }

    /** The text on the pages of [scannedRussianPdf], page by page. */
    val SCANNED_RUSSIAN = listOf(
        "Глава первая. Этнолингвистика изучает язык в его связи с культурой народа, с его обычаями, обрядами и " +
            "верованиями. Слово живёт в песне, в загадке и в поговорке, и каждая малая форма хранит память о том, " +
            "как люди видели мир вокруг себя.",
        "Пословица говорит коротко, но точно. Загадка прячет простую вещь за необычным образом, а заговор обращается " +
            "к силам природы. Все эти тексты передавались из уст в уста, от старших к младшим, много веков подряд.",
    )

    /**
     * A book of pictures of text, as a scanner makes: each page a JPEG of Russian text in a serif type at 150 dots an
     * inch, with no text over it.
     */
    fun scannedRussianPdf(f: File): File {
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; typeface = android.graphics.Typeface.SERIF; color = Color.rgb(20, 20, 20) }
        f.outputStream().use { out ->
            com.brainiac.booklark.core.scan.ScannedPdf(out).use { pdf ->
                for (text in SCANNED_RUSSIAN) {
                    // A5 at 150 dots an inch
                    val b = Bitmap.createBitmap(874, 1240, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    c.drawColor(Color.rgb(246, 243, 236))
                    var line = ""
                    var y = 150f
                    fun put() { c.drawText(line, 90f, y, ink); y += 52f; line = "" }
                    for (w in text.split(" ")) {
                        val next = if (line.isEmpty()) w else "$line $w"
                        if (line.isNotEmpty() && ink.measureText(next) > 694f) { put(); line = w } else line = next
                    }
                    if (line.isNotEmpty()) put()
                    val jpeg = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                    b.recycle()
                    pdf.add(com.brainiac.booklark.core.scan.ScannedPage(jpeg, 419.5f, 595.3f, emptyList()))
                }
            }
        }
        return f
    }

    /** Page [n] of the comic fixtures as a PNG. */
    fun png(n: Int): ByteArray = ByteArrayOutputStream().also { page(n).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    private fun pdf(f: File): File {
        val doc = PdfDocument()
        for (i in 1..3) {
            val p = doc.startPage(PdfDocument.PageInfo.Builder(300, 450, i).create())
            val paint = Paint().apply { textSize = 14f }
            p.canvas.drawText("The Orchard — page $i", 30f, 50f, paint)
            p.canvas.drawText(TEXT.take(40), 30f, 80f, paint)
            p.canvas.drawRect(30f, 120f, 270f, 300f, Paint().apply { color = Color.rgb(47, 107, 79) })
            doc.finishPage(p)
        }
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    /** A PDF made like a printed book, and what reflowing it should show. */
    class PrintedBook(val file: File, val pages: Int, val across: String)

    /**
     * A PDF set like a printed book: 11-point text wrapped to the measure, a running head and a page number on every
     * page, a chapter heading, a paragraph going on over a page, and a picture. With [scanned], only pictures.
     */
    fun printedPdf(f: File, scanned: Boolean = false): PrintedBook {
        val doc = PdfDocument()
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; typeface = android.graphics.Typeface.SERIF }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; typeface = android.graphics.Typeface.SERIF }
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f; typeface = android.graphics.Typeface.SERIF }
        val words = listOf("orchard", "river", "lantern", "meadow", "harbour", "chimney", "willow", "pebble", "thistle", "copper")
        val paragraphs = (1..9).map { p ->
            (1..(5 + p % 3)).joinToString(" ") { s -> "Sentence $s of part $p tells of the ${words[(p * 3 + s) % 10]} and the ${words[(p + s * 7) % 10]} by the gate." }
        }
        // wrapped greedily to a 240-point measure, the first line of each paragraph indented
        val lines = ArrayList<Pair<String, Boolean>>()
        for (para in paragraphs) {
            var line = ""
            var first = true
            for (w in para.split(" ")) {
                val width = if (first) 224f else 240f
                val next = if (line.isEmpty()) w else "$line $w"
                if (line.isNotEmpty() && body.measureText(next) > width) { lines += line to first; first = false; line = w } else line = next
            }
            lines += line to first
        }
        var across = ""
        var at = 0
        var page = 0
        while (at < lines.size && page < 4) {
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(300, 450, page + 1).create())
            val c = pg.canvas
            if (scanned) {
                c.drawBitmap(page(page + 1), null, android.graphics.Rect(0, 0, 300, 450), null)
                doc.finishPage(pg); page++; continue
            }
            c.drawText("The Orchard · ${page + 1}", 30f, 24f, small)
            val number = "– ${page + 1} –"
            c.drawText(number, 150f - small.measureText(number) / 2, 432f, small)
            var y = 70f
            if (page == 0) { c.drawText("Chapter One", 30f, y, big); y += 36f }
            if (page == 2) { c.drawBitmap(page(2), null, android.graphics.Rect(80, y.toInt(), 220, y.toInt() + 100), null); y += 116f }
            while (at < lines.size && y < 400f) {
                val (text, indent) = lines[at]
                // the second page ends in the middle of a paragraph: the words on either side of the break are kept
                if (page == 1 && y + 15f >= 400f && at + 1 < lines.size) {
                    if (lines[at + 1].second) {
                        // this line ends its paragraph: it goes over to the next page instead
                        across = lines[at - 1].first.substringAfterLast(' ') + " " + text.substringBefore(' ')
                        break
                    }
                    across = text.substringAfterLast(' ') + " " + lines[at + 1].first.substringBefore(' ')
                }
                c.drawText(text, if (indent) 46f else 30f, y, body)
                y += 15f
                at++
            }
            doc.finishPage(pg)
            page++
        }
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return PrintedBook(f, page, across)
    }

    private fun zip(f: File, entries: Map<String, ByteArray>, stored: Set<String> = emptySet()): File {
        ZipOutputStream(f.outputStream()).use { z ->
            for ((name, bytes) in entries) {
                val e = ZipEntry(name)
                if (name in stored) {
                    e.method = ZipEntry.STORED; e.size = bytes.size.toLong(); e.compressedSize = bytes.size.toLong()
                    e.crc = CRC32().apply { update(bytes) }.value
                }
                z.putNextEntry(e); z.write(bytes); z.closeEntry()
            }
        }
        return f
    }

    /**
     * A RAR 4 archive with its files stored as they are: RAR's compression can only be made with the proprietary
     * `rar` tool, and stored files are all the app's reader needs to be tested on comics. A null entry is a folder.
     */
    private fun rar(f: File, entries: Map<String, ByteArray?>): File {
        fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        fun head(type: Int, flags: Int, body: ByteArray): ByteArray {
            val h = le(5 + body.size).put(type.toByte()).putShort(flags.toShort()).putShort((7 + body.size).toShort()).put(body).array()
            return le(2).putShort(CRC32().apply { update(h) }.value.toShort()).array() + h
        }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00))
        out.write(head(0x73, 0, ByteArray(6)))
        for ((name, data) in entries) {
            val n = name.toByteArray()
            val d = data ?: ByteArray(0)
            // packed and unpacked size, Windows, CRC, DOS time, version 2.0, stored, name size, attributes, name
            val body = le(25 + n.size).putInt(d.size).putInt(d.size).put(2).putInt(CRC32().apply { update(d) }.value.toInt())
                .putInt(0x5A210000).put(20).put(0x30).putShort(n.size.toShort()).putInt(if (data == null) 0x10 else 0x20).put(n).array()
            out.write(head(0x74, 0x8000 or (if (data == null) 0xE0 else 0), body))
            out.write(d)
        }
        out.write(head(0x7B, 0x4000, ByteArray(0)))
        f.writeBytes(out.toByteArray())
        return f
    }

    private fun tar(f: File, entries: Map<String, ByteArray>): File {
        TarArchiveOutputStream(f.outputStream()).use { t ->
            for ((name, bytes) in entries) {
                t.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() }); t.write(bytes); t.closeArchiveEntry()
            }
        }
        return f
    }

    private fun sevenZ(f: File, entries: Map<String, ByteArray>): File {
        SevenZOutputFile(f).use { s ->
            for ((name, bytes) in entries) {
                val tmp = File.createTempFile("entry", ".png", f.parentFile).apply { writeBytes(bytes) }
                s.putArchiveEntry(s.createArchiveEntry(tmp, name)); s.write(bytes); s.closeArchiveEntry()
                tmp.delete()
            }
        }
        return f
    }

    private fun epub(f: File): File = zip(f, linkedMapOf(
        "mimetype" to "application/epub+zip".toByteArray(),
        "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
        "OEBPS/content.opf" to """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="id">urn:uuid:12345</dc:identifier><dc:title>The Silent Orchard</dc:title><dc:creator>Maren Holt</dc:creator><dc:language>en</dc:language>
<meta name="cover" content="cover-img"/></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="cover-img" href="cover.png" media-type="image/png" properties="cover-image"/>
<item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/></manifest>
<spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""".toByteArray(),
        "OEBPS/nav.xhtml" to """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><ol><li><a href="c1.xhtml">One</a></li><li><a href="c2.xhtml">Two</a></li></ol></nav></body></html>""".toByteArray(),
        "OEBPS/cover.png" to png(1),
        "OEBPS/c1.xhtml" to chapter("One", """<p><a href="c2.xhtml">On to chapter two</a></p>""").toByteArray(),
        "OEBPS/c2.xhtml" to chapter("Two").toByteArray(),
    ), stored = setOf("mimetype"))

    /**
     * A longer EPUB whose paragraphs all differ (each is numbered), in three chapters, for finding a page again by
     * its words.
     */
    fun distinctEpub(f: File): File {
        val words = listOf("orchard", "river", "lantern", "meadow", "harbour", "chimney", "willow", "pebble", "thistle", "copper")
        fun para(c: Int, n: Int) = "Paragraph $n of chapter $c tells of the ${words[n % 10]} and the ${words[(n * 7 + c) % 10]}, " +
            "which nobody in the village had seen since spring number ${c * 100 + n}."
        fun ch(c: Int) = """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>$c</title></head><body><h1>Chapter $c</h1>${(1..60).joinToString("") { "<p>${para(c, it)}</p>" }}</body></html>"""
        return zip(f, linkedMapOf(
            "mimetype" to "application/epub+zip".toByteArray(),
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
            "content.opf" to """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:uuid:678</dc:identifier><dc:title>Numbered</dc:title><dc:language>en</dc:language></metadata>
<manifest>${(1..3).joinToString("") { """<item id="c$it" href="c$it.xhtml" media-type="application/xhtml+xml"/>""" }}</manifest>
<spine>${(1..3).joinToString("") { """<itemref idref="c$it"/>""" }}</spine></package>""".toByteArray(),
        ) + (1..3).associate { "c$it.xhtml" to ch(it).toByteArray() }, stored = setOf("mimetype"))
    }

    /**
     * An EPUB whose notes are at its end, reached from their marks by links (blue numbers): chapter one cites note 1,
     * chapter two note 2, and the notes link back.
     */
    fun notesEpub(f: File): File {
        fun page(title: String, body: String) = """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>$title</title></head><body>$body</body></html>"""
        return zip(f, linkedMapOf(
            "mimetype" to "application/epub+zip".toByteArray(),
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
            "content.opf" to """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:uuid:1213</dc:identifier><dc:title>The Mill</dc:title><dc:language>en</dc:language></metadata>
<manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/><item id="notes" href="notes.xhtml" media-type="application/xhtml+xml"/></manifest>
<spine><itemref idref="c1"/><itemref idref="c2"/><itemref idref="notes"/></spine></package>""".toByteArray(),
            "c1.xhtml" to page("One", """<h1>Chapter One</h1><p>It was by the river that the old mill stood,<sup><a id="r1" href="notes.xhtml#n1">1</a></sup> and the miller lived there with his wife and his two sons for many years.</p>""").toByteArray(),
            "c2.xhtml" to page("Two", """<h1>Chapter Two</h1><p>Years later the mill was gone, and the sons had gone too.<sup><a id="r2" href="notes.xhtml#n2">2</a></sup></p><p>Only the stones were left by the water.</p>""").toByteArray(),
            "notes.xhtml" to page("Notes", """<h1>Notes</h1><p id="n1"><a href="c1.xhtml#r1">1.</a> The mill burned down in the winter of 1902.</p><p id="n2"><a href="c2.xhtml#r2">2.</a> Both of them went to sea.</p>""").toByteArray(),
        ), stored = setOf("mimetype"))
    }

    /**
     * A short EPUB in three chapters, with its contents and a cover: a book to make an audiobook of. Each chapter has a
     * few paragraphs, so a fast voice reads it in seconds.
     */
    fun chaptersEpub(f: File): File {
        val names = listOf("One", "Two", "Three")
        fun ch(c: Int) = """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>${names[c]}</title></head><body><h1>Chapter ${names[c]}</h1>""" +
            (1..6).joinToString("") { "<p>Paragraph $it of chapter ${names[c].lowercase()} tells of the orchard, the river and the lantern by the gate.</p>" } + "</body></html>"
        return zip(f, linkedMapOf(
            "mimetype" to "application/epub+zip".toByteArray(),
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
            "content.opf" to """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:uuid:91011</dc:identifier><dc:title>Three Chapters</dc:title><dc:creator>Ada Lane</dc:creator><dc:language>en</dc:language><meta name="cover" content="cover-img"/></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="cover-img" href="cover.png" media-type="image/png" properties="cover-image"/>${(0..2).joinToString("") { """<item id="c$it" href="c$it.xhtml" media-type="application/xhtml+xml"/>""" }}</manifest>
<spine>${(0..2).joinToString("") { """<itemref idref="c$it"/>""" }}</spine></package>""".toByteArray(),
            "nav.xhtml" to """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><ol>${(0..2).joinToString("") { """<li><a href="c$it.xhtml">${names[it]}</a></li>""" }}</ol></nav></body></html>""".toByteArray(),
            "cover.png" to png(1),
        ) + (0..2).associate { "c$it.xhtml" to ch(it).toByteArray() }, stored = setOf("mimetype"))
    }

    /**
     * A short English story in two chapters with a picture in the first and its contents: a book to translate. Its
     * sentences are plain, so a model gets their key words right.
     */
    fun storyEpub(f: File): File {
        fun page(title: String, body: String) = """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en" lang="en"><head><title>$title</title><link rel="stylesheet" href="style.css"/></head><body>$body</body></html>"""
        val one = page("The harbour", "<h1>The harbour</h1><p>The old fisherman walked slowly to the harbour.</p>" +
            """<p><img src="boat.png" alt="A boat"/></p><p>He looked at the grey sea for a long time.</p>""" +
            "<p>The sea was calm and the sky was clear.</p>".repeat(4))
        val two = page("The storm", "<h1>The storm</h1>" + "<p>In the evening the wind came and the rain fell on the sea.</p>".repeat(6))
        return zip(f, linkedMapOf(
            "mimetype" to "application/epub+zip".toByteArray(),
            "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray(),
            "content.opf" to """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:uuid:31415</dc:identifier><dc:title>The Grey Sea</dc:title><dc:creator>Ada Lane</dc:creator><dc:language>en</dc:language></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="css" href="style.css" media-type="text/css"/><item id="boat" href="boat.png" media-type="image/png"/><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="c2.xhtml" media-type="application/xhtml+xml"/></manifest>
<spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""".toByteArray(),
            "nav.xhtml" to """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><ol><li><a href="c1.xhtml">The harbour</a></li><li><a href="c2.xhtml">The storm</a></li></ol></nav></body></html>""".toByteArray(),
            "style.css" to "p { margin: 0 0 0.5em 0 } img { width: 60% }".toByteArray(),
            "boat.png" to png(2),
            "c1.xhtml" to one.toByteArray(),
            "c2.xhtml" to two.toByteArray(),
        ), stored = setOf("mimetype"))
    }

    /**
     * A mod with a voice that needs nothing ("hum:hum", English): it hums each thing it is given, [msPerLetter]
     * milliseconds a letter, as 16-bit PCM at 16 kHz.
     */
    fun humMod(msPerLetter: Int = 40, languages: List<String> = listOf("en")): ByteArray = ByteArrayOutputStream().also { out ->
        // the first voice is "hum"; one for each other language is "hum-<language>"
        val list = languages.mapIndexed { i, l -> "{id = '${if (i == 0) "hum" else "hum-$l"}', name = 'Hum', language = '$l'}" }.joinToString(", ")
        java.util.zip.ZipOutputStream(out).use { z ->
            fun add(name: String, bytes: ByteArray) { z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(bytes); z.closeEntry() }
            add("mod.json", """{"id": "hum", "name": "Hum", "version": "1", "api": 1}""".toByteArray())
            add("main.lua", """
                voices.add{
                  list = function() return {$list} end,
                  speak = function(req)
                    return {audio = string.rep(string.char(0, 16, 0, 240), #req.text * ${msPerLetter * 8}), format = 'pcm16', rate = 16000}
                  end,
                }
            """.trimIndent().toByteArray())
        }
    }.toByteArray()

    private fun chapter(t: String, top: String = "") = """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>$t</title></head><body><h1>Chapter $t</h1>$top${"<p>$TEXT</p>".repeat(30)}</body></html>"""

    private fun docx(f: File): File = zip(f, linkedMapOf(
        "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""".toByteArray(),
        "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""".toByteArray(),
        "word/document.xml" to """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>The Orchard</w:t></w:r></w:p><w:p><w:r><w:t>$TEXT</w:t></w:r></w:p></w:body></w:document>""".toByteArray(),
    ))

    private val FB2 = """<?xml version="1.0" encoding="UTF-8"?>
<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0"><description><title-info><author><first-name>Maren</first-name><last-name>Holt</last-name></author><book-title>The Orchard</book-title><lang>en</lang></title-info></description>
<body><section><title><p>Chapter One</p></title>${"<p>$TEXT</p>".repeat(20)}</section></body></FictionBook>"""
}
