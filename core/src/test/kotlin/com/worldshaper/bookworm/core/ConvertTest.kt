package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.convert.Docx
import com.worldshaper.bookworm.core.convert.EpubBook
import com.worldshaper.bookworm.core.convert.EpubWriter
import com.worldshaper.bookworm.core.convert.Odt
import com.worldshaper.bookworm.core.convert.Rtf
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConvertTest {
    private val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")

    private fun zipFile(name: String, entries: Map<String, ByteArray>): File {
        val f = File.createTempFile(name, ".zip")
        ZipOutputStream(f.outputStream()).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return f
    }

    private fun EpubBook.all() = chapters.joinToString("\n") { it.body }

    /** Writes the EPUB (to -PartDir too, so it can be checked with MuPDF) and checks its container. */
    private fun written(book: EpubBook, name: String): ByteArray {
        val bytes = ByteArrayOutputStream().also { EpubWriter.write(book, it) }.toByteArray()
        ZipInputStream(bytes.inputStream()).use { z ->
            val first = z.nextEntry!!
            assertEquals("mimetype", first.name)
            assertEquals(ZipEntry.STORED, first.method)
            val names = generateSequence { z.nextEntry?.name }.toList()
            assertTrue("OEBPS/content.opf" in names && "OEBPS/nav.xhtml" in names && "OEBPS/c0.xhtml" in names, names.toString())
        }
        System.getProperty("artDir")?.takeIf { it.isNotBlank() }?.let { File(it).mkdirs(); File(it, "$name.epub").writeBytes(bytes) }
        return bytes
    }

    @Test fun docx() {
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
        val f = zipFile("docx", mapOf(
            "word/document.xml" to """<?xml version="1.0"?><w:document $w><w:body>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Chapter One</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">Plain and </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>bold</w:t></w:r><w:r><w:t xml:space="preserve"> words</w:t></w:r><w:r><w:footnoteReference w:id="2"/></w:r><w:r><w:t>.</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>first item</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>second item</w:t></w:r></w:p>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
<w:p><w:r><w:drawing><wp:inline><wp:docPr id="1" name="p" descr="a dot"/><a:graphic><a:graphicData><a:blip r:embed="rId9"/></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Chapter Two</w:t></w:r></w:p>
<w:p><w:r><w:rPr><w:i/></w:rPr><w:t>The end</w:t></w:r><w:r><w:rPr><w:vertAlign w:val="superscript"/></w:rPr><w:t>2</w:t></w:r></w:p>
</w:body></w:document>""".toByteArray(),
            "word/styles.xml" to """<?xml version="1.0"?><w:styles $w><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/></w:style></w:styles>""".toByteArray(),
            "word/footnotes.xml" to """<?xml version="1.0"?><w:footnotes $w><w:footnote w:id="2"><w:p><w:r><w:t>A note about bold words.</w:t></w:r></w:p></w:footnote></w:footnotes>""".toByteArray(),
            "word/_rels/document.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId9" Type="image" Target="media/image1.png"/></Relationships>""".toByteArray(),
            "word/media/image1.png" to png,
            "docProps/core.xml" to """<?xml version="1.0"?><cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>The Orchard Papers</dc:title><dc:creator>Maren Holt</dc:creator></cp:coreProperties>""".toByteArray(),
        ))
        val book = Docx.toEpub(f, "fallback")
        assertEquals("The Orchard Papers", book.title)
        assertEquals("Maren Holt", book.author)
        assertEquals(listOf("Chapter One", "Chapter Two"), book.chapters.map { it.title })
        val html = book.all()
        assertTrue("<b>bold</b>" in html, html)
        assertTrue("epub:type=\"noteref\"" in html && "A note about bold words." in html, html)
        assertTrue("<ul>" in html && "<li>first item</li>" in html && "<li>second item</li>" in html, html)
        assertTrue("<td>A1</td><td>B1</td>" in html, html)
        assertTrue("<img src=\"images/image1.png\" alt=\"a dot\"/>" in html, html)
        assertTrue("<i>The end</i><sup>2</sup>" in html, html)
        assertEquals(1, book.resources.size)
        written(book, "docx")
    }

    @Test fun odt() {
        val ns = "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\""
        val f = zipFile("odt", mapOf(
            "content.xml" to """<?xml version="1.0"?><office:document-content $ns><office:automatic-styles>
<style:style style:name="T1" style:family="text"><style:text-properties fo:font-weight="bold"/></style:style></office:automatic-styles>
<office:body><office:text><text:h text:outline-level="1">Uno</text:h>
<text:p>Testo <text:span text:style-name="T1">forte</text:span><text:s text:c="2"/>e note<text:note text:note-class="footnote"><text:note-citation>1</text:note-citation><text:note-body><text:p>La nota.</text:p></text:note-body></text:note>.</text:p>
<text:list><text:list-item><text:p>voce</text:p></text:list-item></text:list>
<table:table><table:table-row><table:table-cell><text:p>c1</text:p></table:table-cell></table:table-row></table:table>
</office:text></office:body></office:document-content>""".toByteArray(),
            "meta.xml" to """<?xml version="1.0"?><office:document-meta $ns xmlns:dc="http://purl.org/dc/elements/1.1/"><office:meta><dc:title>Il Frutteto</dc:title><dc:creator>Elena Moretti</dc:creator><dc:language>it</dc:language></office:meta></office:document-meta>""".toByteArray(),
        ))
        val book = Odt.toEpub(f, "fallback")
        assertEquals("Il Frutteto", book.title)
        assertEquals("Elena Moretti", book.author)
        assertEquals("it", book.language)
        val html = book.all()
        assertTrue("<h1>Uno</h1>" in html, html)
        assertTrue("Testo <b>forte</b>  e note" in html, html)
        assertTrue("noteref" in html && "La nota." in html, html)
        assertTrue("<li>voce</li>" in html && "<td>c1</td>" in html, html)
        written(book, "odt")
    }

    @Test fun rtf() {
        val rtf = """{\rtf1\ansi\ansicpg1252\deff0{\fonttbl{\f0\froman Times;}}{\colortbl;\red0\green0\blue0;}
{\stylesheet{\s0 Normal;}{\s1 heading 1;}}
{\info{\title The Orchard}{\author Maren Holt}}
\pard\s1 Chapter \'c9t\'e9\par
\pard Plain {\b bold} and {\i italic} text\u8212?with a dash{\footnote \pard A footnote here.}.\par
\pard Caf\'e9 \ldblquote quoted\rdblquote\par
{\*\generator Some Writer;}\pard Last {\field{\*\fldinst HYPERLINK "x"}{\fldrslt link text}} here.\par
}"""
        val book = Rtf.convert(rtf.toByteArray(Charsets.ISO_8859_1), "fallback")
        assertEquals("The Orchard", book.title)
        assertEquals("Maren Holt", book.author)
        val html = book.all()
        assertTrue("<h1>Chapter Été</h1>" in html, html)
        assertTrue("Plain <b>bold</b> and <i>italic</i> text—with a dash" in html, html)
        assertTrue("noteref" in html && "A footnote here." in html, html)
        assertTrue("Café “quoted”" in html, html)
        assertTrue("Last link text here." in html, html)
        assertTrue("Times" !in html && "Some Writer" !in html && "HYPERLINK" !in html, html)
        written(book, "rtf")
    }
}
