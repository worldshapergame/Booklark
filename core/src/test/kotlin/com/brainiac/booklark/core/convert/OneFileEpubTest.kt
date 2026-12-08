package com.brainiac.booklark.core.convert

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class OneFileEpubTest {
    private val png = byteArrayOf(-119, 80, 78, 71, 1, 2, 3)

    /** A book's text reflowed and translated, as the app writes it: one document, its pictures beside it. */
    private val doc = """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="it" lang="it"><head><title>Il mare</title><style>p.c { text-align: center }
div.fig { margin: 1em 0 }</style></head><body>
<p class="c">Il mare grigio</p>
<h1 class="c">Capitolo uno</h1>
<p>Il vecchio pescatore<sup><a href="#n1">1</a></sup> camminava verso il porto &amp; la barca.</p>
<div class="fig" id="f1"><img src="p3-1.png" style="width:200pt" alt=""/></div>
<div><h1>Non un capitolo</h1></div>
<h1>Capitolo <i>due</i></h1>
<p id="x">Di sera venne il vento.</p>
<p>Vedi <a href="#x">sopra</a> e <a href="#f1">la figura</a>; <img src="manca.png" alt=""/></p>
<aside id="n1"><p>1 Una nota.</p></aside>
</body></html>
"""

    private fun book() = OneFileEpub.book(doc, "Il mare grigio", "Ada Lane", "it") { src -> if (src == "p3-1.png") png else null }

    @Test fun cutIntoChaptersAtItsTopHeadings() {
        val b = book()
        // what comes before the first heading stays at the front; a heading inside something else isn't a chapter's
        assertEquals(listOf("Il mare grigio", "Capitolo uno", "Capitolo due"), b.chapters.map { it.title })
        assertTrue(b.chapters[0].body.startsWith("<p class=\"c\">Il mare grigio</p>"))
        assertTrue(b.chapters[1].body.contains("<h1>Non un capitolo</h1>"))
        assertEquals("it", b.language)
        assertEquals("Ada Lane", b.author)
        assertTrue(b.css!!.contains("div.fig"))
    }

    @Test fun linksFindWhatTheyPointToInItsChapter() {
        val b = book()
        // the note is in the third chapter now; the figure in the second; the paragraph in the same chapter
        assertTrue(b.chapters[1].body, b.chapters[1].body.contains("""<a href="c2.xhtml#n1">1</a>"""))
        assertTrue(b.chapters[2].body, b.chapters[2].body.contains("""<a href="#x">sopra</a>"""))
        assertTrue(b.chapters[2].body, b.chapters[2].body.contains("""<a href="c1.xhtml#f1">la figura</a>"""))
    }

    @Test fun picturesArePackedInAndMissingOnesLeftAsTheyWere() {
        val b = book()
        assertEquals(listOf("images/p1.png"), b.resources.map { it.path })
        assertArrayEquals(png, b.resources.single().bytes)
        assertEquals("image/png", b.resources.single().mediaType)
        assertTrue(b.chapters[1].body.contains("""<img src="images/p1.png" style="width:200pt" alt=""/>"""))
        assertTrue(b.chapters[2].body.contains("""<img src="manca.png" alt=""/>"""))
    }

    @Test fun aDocumentWithoutHeadingsIsOneChapter() {
        val b = OneFileEpub.book("<html><body><p>Solo.</p><p>Due.</p></body></html>", "Breve", null, "it") { null }
        assertEquals(1, b.chapters.size)
        assertEquals("Breve", b.chapters.single().title)
    }

    @Test fun itsChaptersAreWellFormedInTheEpub() {
        val out = ByteArrayOutputStream()
        EpubWriter.write(book(), out)
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z ->
            while (true) { val e = z.nextEntry ?: break; files[e.name] = z.readBytes() }
        }
        assertTrue(files.keys.toString(), files.keys.containsAll(listOf("OEBPS/c0.xhtml", "OEBPS/c1.xhtml", "OEBPS/c2.xhtml", "OEBPS/images/p1.png")))
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        for (i in 0..2) parser.parse(InputSource(StringReader(String(files.getValue("OEBPS/c$i.xhtml"), Charsets.UTF_8).replace("<!DOCTYPE html>", ""))))
        val opf = String(files.getValue("OEBPS/content.opf"), Charsets.UTF_8)
        assertTrue(opf, opf.contains("<dc:language>it</dc:language>") && opf.contains("images/p1.png"))
        assertTrue(String(files.getValue("OEBPS/style.css")).contains("div.fig { margin: 1em 0 }"))
        assertTrue(String(files.getValue("OEBPS/nav.xhtml")).contains("Capitolo due"))
    }

    @Test fun referencesAreRead() {
        assertEquals("a & b < c   é 😀 &bogus;", Xhtml.unescape("a &amp; b &lt; c &nbsp; &#233; &#x1F600; &bogus;"))
    }
}
