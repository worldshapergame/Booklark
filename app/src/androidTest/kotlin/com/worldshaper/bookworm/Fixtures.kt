package com.worldshaper.bookworm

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

    private fun png(n: Int): ByteArray = ByteArrayOutputStream().also { page(n).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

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
