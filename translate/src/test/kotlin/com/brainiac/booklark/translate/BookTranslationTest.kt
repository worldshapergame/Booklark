package com.brainiac.booklark.translate

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Whole books translated through an engine that writes in capitals: an EPUB made here, and one-document books. */
class BookTranslationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val picture = ByteArray(300) { (it * 7).toByte() }
    private val css = "p { text-indent: 1.5em; }\n.note { font-size: small; }\n"

    private fun chapter(title: String, vararg paragraphs: String) = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE html>
        <html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en" lang="en">
        <head><title>$title</title><link rel="stylesheet" href="../style.css"/></head>
        <body>
        <h1 id="top">$title</h1>
        ${paragraphs.joinToString("\n") { "<p>$it</p>" }}
        </body>
        </html>
    """.trimIndent()

    private val nav = """
        <?xml version="1.0" encoding="UTF-8"?>
        <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="en">
        <head><title>Contents</title></head>
        <body><nav epub:type="toc"><ol>
        <li><a href="text/one.xhtml">The beginning</a></li>
        <li><a href="text/two.xhtml#top">The middle</a></li>
        </ol></nav></body>
        </html>
    """.trimIndent()

    private val ncx = """
        <?xml version="1.0" encoding="UTF-8"?>
        <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1" xml:lang="en">
        <head><meta name="dtb:uid" content="urn:uuid:1"/></head>
        <docTitle><text>A Small Book</text></docTitle>
        <navMap>
        <navPoint id="n1" playOrder="1"><navLabel><text>The beginning</text></navLabel><content src="text/one.xhtml"/></navPoint>
        <navPoint id="n2" playOrder="2"><navLabel><text>The middle &amp; more</text></navLabel><content src="text/two.xhtml#top"/></navPoint>
        <navPoint id="n3" playOrder="3"><navLabel><text>3</text></navLabel><content src="text/chapter%203.xhtml"/></navPoint>
        </navMap>
        </ncx>
    """.trimIndent()

    private val opf = """
        <?xml version="1.0" encoding="UTF-8"?>
        <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
        <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
        <dc:identifier id="id">urn:uuid:1</dc:identifier><dc:title>A Small Book</dc:title><dc:language>en</dc:language>
        </metadata>
        <manifest>
        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
        <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
        <item id="css" href="style.css" media-type="text/css"/>
        <item id="pic" href="images/pic.png" media-type="image/png"/>
        <item id="c1" href="text/one.xhtml" media-type="application/xhtml+xml"/>
        <item id="c2" href="text/two.xhtml" media-type="application/xhtml+xml"/>
        <item id="c3" href="text/chapter%203.xhtml" media-type="application/xhtml+xml"/>
        </manifest>
        <spine toc="ncx"><itemref idref="c1"/><itemref idref="c2"/><itemref idref="c3" linear="no"/></spine>
        </package>
    """.trimIndent()

    private val one = chapter("The beginning", "It was a cold day.", """She looked up.<img src="../images/pic.png" alt=""/>""")
    private val two = chapter("The middle", "Nothing happened.", "Then something did.")
    private val three = chapter("Notes", "A note at the end.")

    private fun epub(): File {
        val file = tmp.newFile("book.epub")
        ZipOutputStream(file.outputStream()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put("mimetype", "application/epub+zip".toByteArray())
            put("META-INF/container.xml", """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""".toByteArray())
            put("OEBPS/content.opf", opf.toByteArray())
            put("OEBPS/toc.ncx", ncx.toByteArray())
            put("OEBPS/nav.xhtml", nav.toByteArray())
            put("OEBPS/style.css", css.toByteArray())
            put("OEBPS/images/pic.png", picture)
            put("OEBPS/text/one.xhtml", one.toByteArray())
            put("OEBPS/text/two.xhtml", two.toByteArray())
            put("OEBPS/text/chapter 3.xhtml", three.toByteArray())
        }
        return file
    }

    private fun translator(engine: Engine, cache: TranslationCache) =
        Translator(engine, Routing(testCatalog()) { null }, cache)

    private fun ZipFile.text(name: String) = getInputStream(getEntry(name)).use { String(it.readBytes(), Charsets.UTF_8) }

    @Test fun anEpubIsReadByItsSpineWithItsNavigationAndTitles() {
        EpubText(epub()).use { book ->
            assertEquals(listOf("OEBPS/text/one.xhtml", "OEBPS/text/two.xhtml", "OEBPS/text/chapter 3.xhtml", "OEBPS/nav.xhtml"), book.parts)
            assertEquals("titles with letters, references spelled out", listOf("A Small Book", "The beginning", "The middle & more"), book.titles)
            assertEquals(1, book.part(1))
            assertEquals(null, book.part(7))
            assertEquals(two, book.read("OEBPS/text/two.xhtml"))
        }
    }

    @Test fun theBookIsTranslatedFromTheReadersPlaceOnThenFromItsStart() {
        val engine = FakeEngine()
        EpubText(epub()).use { book ->
            val t = BookTranslation(book, translator(engine, TranslationCache(tmp.root.resolve("c"))), "it", "en")
            val shares = ArrayList<Float>()
            val finished = ArrayList<Int>()
            val outcome = t.translate(BookTranslation.Place(1, anchor = "top"), progress = { s, f -> shares += s; f?.let(finished::add) })
            assertEquals(
                listOf(
                    listOf("The middle", "Nothing happened.", "Then something did."),
                    listOf("Notes", "A note at the end."),
                    listOf("<a x=\"0\">The beginning</a>", "<a x=\"0\">The middle</a>"),
                    listOf("The beginning", "It was a cold day.", "She looked up.<img x=\"0\">"),
                    listOf("A Small Book", "The beginning", "The middle & more"),
                ),
                engine.calls.map { it.texts },
            )
            assertEquals(listOf(1, 2, 3, 0), finished)
            assertTrue("the share only grows", shares.zipWithNext().all { (a, b) -> a <= b })
            assertEquals(1f, shares.last())
            assertEquals(10, outcome.translated)
            assertTrue(outcome.missing.isEmpty())
        }
    }

    @Test fun theTranslatedEpubKeepsEverythingButTheWordsAndLanguage() {
        EpubText(epub()).use { book ->
            val t = BookTranslation(book, translator(FakeEngine(), TranslationCache(tmp.root.resolve("c"))), "it", "en")
            t.translate(BookTranslation.Place(0))
            val out = tmp.root.resolve("out/book.it.epub")
            val written = t.write(out)
            ZipFile(out).use { z ->
                val first = z.entries().nextElement()
                assertEquals("mimetype", first.name)
                assertEquals(ZipEntry.STORED, first.method)
                assertTrue(z.text("OEBPS/content.opf").contains("<dc:language>it</dc:language>"))
                assertEquals("the styles are as they were", css, z.text("OEBPS/style.css"))
                assertArrayEquals("so is the picture", picture, z.getInputStream(z.getEntry("OEBPS/images/pic.png")).readBytes())
                assertEquals(ZipEntry.STORED, z.getEntry("OEBPS/images/pic.png").method)
                val ch1 = z.text("OEBPS/text/one.xhtml")
                assertEquals(
                    one.replace("xml:lang=\"en\" lang=\"en\"", "xml:lang=\"it\" lang=\"it\"")
                        .replace("<h1 id=\"top\">The beginning", "<h1 id=\"top\">THE BEGINNING")
                        .replace("It was a cold day.", "IT WAS A COLD DAY.").replace("She looked up.", "SHE LOOKED UP."),
                    ch1,
                )
                assertTrue(z.text("OEBPS/text/chapter 3.xhtml").contains("<p>A NOTE AT THE END.</p>"))
                assertTrue(z.text("OEBPS/nav.xhtml").contains("""<a href="text/two.xhtml#top">THE MIDDLE</a>"""))
                val toc = z.text("OEBPS/toc.ncx")
                assertTrue(toc.contains("<docTitle><text>A SMALL BOOK!</text></docTitle>"))
                assertTrue(toc.contains("<text>THE MIDDLE &amp; MORE!</text>"))
                assertTrue("a number stays", toc.contains("<text>3</text>"))
                assertTrue(toc.contains("xml:lang=\"it\""))
            }
            assertTrue(written.pairs.contains("IT WAS A COLD DAY." to "It was a cold day."))
        }
    }

    @Test fun whatIsWrittenBeforeTheEndHasTheRestAsItWas() {
        val engine = FakeEngine()
        EpubText(epub()).use { book ->
            val t = BookTranslation(book, translator(engine, TranslationCache(tmp.root.resolve("c"))), "it", "en")
            try {
                t.translate(BookTranslation.Place(1), cancelled = { engine.calls.size >= 1 })
                error("not stopped")
            } catch (_: CancellationException) {
            }
            val out = tmp.root.resolve("partly.epub")
            val side = t.write(out, Translator.Layout.SIDE_BY_SIDE)
            ZipFile(out).use { z ->
                assertEquals("untouched", one, z.text("OEBPS/text/one.xhtml"))
                val ch2 = z.text("OEBPS/text/two.xhtml")
                assertTrue(ch2, ch2.contains("""<p>Nothing happened.<br class="booklark-tr"/><span class="booklark-tr" lang="it">NOTHING HAPPENED.</span></p>"""))
                assertTrue("no id twice", ch2.contains("""<span class="booklark-tr" lang="it">THE MIDDLE</span></h1>"""))
                assertFalse("titles not reached", z.text("OEBPS/toc.ncx").contains("A SMALL BOOK"))
            }
            assertEquals(3, side.pairs.size)
        }
    }

    @Test fun aFictionBookInItsOwnEncodingIsWrittenBackInUtf8() {
        val fb2 = """
            <?xml version="1.0" encoding="windows-1251"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
            <description><title-info><book-title>Книга</book-title><lang>ru</lang></title-info></description>
            <body><section><title><p>Глава первая</p></title><p>Было холодно.</p></section></body>
            </FictionBook>
        """.trimIndent()
        val file = tmp.newFile("book.fb2").apply { writeBytes(fb2.toByteArray(charset("windows-1251"))) }
        val book = OneDocument(file)
        assertEquals(fb2, book.read("book.fb2"))
        val engine = FakeEngine()
        val t = BookTranslation(book, Translator(engine, Routing(testCatalog("ru-en", "en-ru", "en-it")) { null }, TranslationCache(tmp.root.resolve("c"))), "en", "ru")
        t.translate(BookTranslation.Place(0))
        val out = tmp.root.resolve("book.en.fb2")
        t.write(out)
        assertEquals(
            fb2.replace("windows-1251", "UTF-8").replace("<lang>ru</lang>", "<lang>en</lang>")
                .replace("Глава первая", "ГЛАВА ПЕРВАЯ").replace("Было холодно.", "БЫЛО ХОЛОДНО."),
            out.readText(Charsets.UTF_8),
        )
        assertEquals("not the book's details", listOf(listOf("Глава первая", "Было холодно.")), engine.calls.map { it.texts })
    }

    @Test fun aCopyIsCalledWhatItIsGiven() {
        EpubText(epub()).use { book ->
            val t = BookTranslation(book, translator(FakeEngine(), TranslationCache(tmp.root.resolve("c"))), "it", "en")
            t.translate(BookTranslation.Place(0))
            val out = tmp.root.resolve("copy.epub")
            t.write(out, title = "A Small Book (Italian) & more")
            ZipFile(out).use { z ->
                val opf = z.text("OEBPS/content.opf")
                assertTrue(opf, opf.contains("<dc:title>A Small Book (Italian) &amp; more</dc:title><dc:language>it</dc:language>"))
                assertTrue("the contents' title is its translation", z.text("OEBPS/toc.ncx").contains("<docTitle><text>A SMALL BOOK!</text>"))
            }
        }
        val fb2 = tmp.newFile("named.fb2").apply {
            writeText("""<?xml version="1.0" encoding="UTF-8"?><FictionBook><description><title-info><book-title>Книга</book-title></title-info></description><body><p>Было.</p></body></FictionBook>""")
        }
        val engine = FakeEngine()
        val t = BookTranslation(OneDocument(fb2), Translator(engine, Routing(testCatalog("ru-en", "en-ru")) { null }, TranslationCache(tmp.root.resolve("d"))), "en", "ru")
        t.write(tmp.root.resolve("named.en.fb2"), title = "Книга (English)")
        assertTrue(tmp.root.resolve("named.en.fb2").readText().contains("<book-title>Книга (English)</book-title>"))
        val html = tmp.newFile("page.html").apply { writeText("<html><head><title>Page</title></head><body><p>Hello.</p></body></html>") }
        BookTranslation(OneDocument(html), translator(FakeEngine(), TranslationCache(tmp.root.resolve("e"))), "it", "en")
            .write(tmp.root.resolve("page.it.html"), title = "Page (Italian)")
        assertTrue(tmp.root.resolve("page.it.html").readText().contains("<title>Page (Italian)</title>"))
    }

    @Test fun theReadersPlaceIsAnAnchorOrAShare() {
        val xhtml = """<p>One</p><p><span id="p7">Two</span></p><p>Three</p>"""
        assertEquals(xhtml.indexOf("<span id=\"p7\""), BookTranslation.startOf(xhtml, BookTranslation.Place(0, 0.9f, "p7")))
        assertEquals(xhtml.length / 2, BookTranslation.startOf(xhtml, BookTranslation.Place(0, 0.5f, "p99")))
    }
}

/** A passage selected in a translated book, traced back to what it translates. */
class OriginalsTest {
    private val pairs = listOf(
        "Capitolo uno" to "Chapter one",
        "Il vecchio pescatore camminava lentamente verso il porto." to "The old fisherman walked slowly towards the harbour.",
        "Era mattina presto e il mare era calmo." to "It was early in the morning and the sea was calm.",
        "Fine." to "The end.",
    )

    @Test fun aPassageInOneRunGivesThatRunsOriginal() {
        assertEquals("The old fisherman walked slowly towards the harbour.", Originals.find(pairs, "pescatore  camminava\nlentamente"))
    }

    @Test fun aPassageOverRunsGivesEachOfTheirs() {
        assertEquals(
            "The old fisherman walked slowly towards the harbour.\n\nIt was early in the morning and the sea was calm.",
            Originals.find(pairs, "verso il porto. Era mattina presto e il mare"),
        )
        assertEquals("Chapter one\n\nThe old fisherman walked slowly towards the harbour.\n\nIt was early in the morning and the sea was calm.",
            Originals.find(pairs, "Capitolo uno Il vecchio pescatore camminava lentamente verso il porto. Era mattina presto"))
    }

    @Test fun somethingNotInTheBookGivesNothing() {
        assertEquals(null, Originals.find(pairs, "una frase che non c'è"))
        assertEquals(null, Originals.find(pairs, "  "))
    }
}
