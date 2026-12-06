package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.meta.BookMeta
import com.worldshaper.bookworm.core.meta.EpubMeta
import com.worldshaper.bookworm.core.meta.TitleGuess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MetaTest {
    @Test fun epub3() {
        val container = """<container><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
        assertEquals("OEBPS/content.opf", EpubMeta.opfPath(container))
        val opf = """<package version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:title id="t">The Fellowship &amp; the Ring</dc:title>
            <dc:creator id="c1">J. R. R. Tolkien</dc:creator>
            <dc:language>EN-GB</dc:language>
            <meta property="belongs-to-collection" id="s">The Lord of the Rings</meta>
            <meta refines="#s" property="group-position">1</meta>
          </metadata><manifest>
            <item id="img1" href="images/cover%20art.jpg" media-type="image/jpeg" properties="cover-image"/>
          </manifest></package>"""
        val m = EpubMeta.parse(opf, "OEBPS/content.opf")
        assertEquals("The Fellowship & the Ring", m.title)
        assertEquals("J. R. R. Tolkien", m.author)
        assertEquals("en-gb", m.language)
        assertEquals("The Lord of the Rings", m.series)
        assertEquals(1f, m.seriesIndex)
        assertEquals("OEBPS/images/cover art.jpg", m.coverPath)
    }

    @Test fun epub2WithCalibreSeriesAndCoverMeta() {
        val opf = """<package><metadata>
            <dc:title>Dune</dc:title>
            <dc:creator opf:role="edt">Some Editor</dc:creator>
            <dc:creator opf:role="aut">Frank Herbert</dc:creator>
            <meta name="calibre:series" content="Dune Chronicles"/>
            <meta name="calibre:series_index" content="1.0"/>
            <meta name="cover" content="cov"/>
          </metadata><manifest><item href="../img/c.png" id="cov" media-type="image/png"/></manifest></package>"""
        val m = EpubMeta.parse(opf, "text/content.opf")
        assertEquals("Frank Herbert", m.author)
        assertEquals("Dune Chronicles", m.series)
        assertEquals("img/c.png", m.coverPath)
    }

    @Test fun titles() {
        assertTrue(TitleGuess.isJunk("Microsoft Word - thesis_final.docx"))
        assertTrue(TitleGuess.isJunk("untitled"))
        assertTrue(!TitleGuess.isJunk("Moby-Dick"))
        assertEquals("Frank Herbert - Dune", TitleGuess.fromFileName("Frank_Herbert_-_Dune_(z-lib.org).epub"))
        assertEquals("Frank Herbert" to "Dune", TitleGuess.splitAuthorTitle("Frank Herbert - Dune"))
        assertNull(TitleGuess.splitAuthorTitle("chapter 3 - the war"))
        assertEquals("Dune" to "Frank Herbert", TitleGuess.choose(BookMeta(title = "untitled"), "Frank Herbert - Dune.pdf"))
        assertEquals("Il nome della rosa" to "Umberto Eco", TitleGuess.choose(BookMeta("Il nome della rosa", "Umberto Eco"), "x.epub"))
    }
}
