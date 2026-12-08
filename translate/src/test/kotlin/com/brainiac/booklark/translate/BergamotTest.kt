package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Translating for real, with the library built for this machine and Mozilla's models, when they are here:
 * BOOKLARK_TRANSLATE is a folder with tr-en-it, tr-it-en and tr-en-de in it (`gradle :translate:fetchModels -Pinto=dir`).
 */
class BergamotTest {
    @get:Rule val tmp = TemporaryFolder()

    @Before fun modelsAreHere() {
        assumeTrue("BOOKLARK_TRANSLATE names a folder of models", models != null && library != null)
    }

    private val catalog = TranslationCatalog.BUILT_IN

    private fun translate(from: String, to: String, vararg texts: String): List<String> =
        engine.translate(catalog.route(from, to)!!, texts.toList(), html = false)

    @Test fun englishBecomesItalian() {
        val out = translate("en", "it", "The cat is sleeping on the sofa.", "I would like a cup of coffee, please.")
        println("en→it: $out")
        assertTrue(out[0], out[0].contains("gatto", ignoreCase = true))
        assertTrue(out[1], out[1].contains("caffè", ignoreCase = true))
    }

    @Test fun italianBecomesGermanThroughEnglish() {
        val route = catalog.route("it", "de")!!
        assertEquals(listOf("it-en", "en-de"), route.models.map { it.pair })
        val out = engine.translate(route, listOf("Il cane mangia una mela rossa nel giardino."), html = false).single()
        println("it→de: $out")
        assertTrue(out, out.contains("Hund") && out.contains("Apfel"))
    }

    @Test fun aChapterKeepsItsTagsLinksAndNotes() {
        val chapter = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>One</title></head>
            <body>
            <h1 id="c1">The <i>first</i> chapter</h1>
            <p class="x">The <b>red</b> car is very fast<a href="#n1" epub:type="noteref"><sup>1</sup></a>, and the old man drives it &amp; smiles.</p>
            <p>He opened the door.<br/>Then he went out into the rain.</p>
            <aside epub:type="footnote" id="n1"><p>1. A small car made in Turin.</p></aside>
            </body></html>
        """.trimIndent()
        val doc = Translator(engine, Routing(catalog) { null }).translate(chapter, "it", "en")
        println(doc.xhtml)
        assertEquals(4, doc.translated)
        assertTrue(Markup.wellFormed(doc.xhtml.substringAfter("<body>").substringBefore("</body>")))
        val body = doc.xhtml.substringAfter("<body>")
        for (tag in listOf("<i>", "<b>", "<a href=\"#n1\" epub:type=\"noteref\"><sup>1</sup></a>", "<br/>", "<h1 id=\"c1\">", "<p class=\"x\">")) {
            assertTrue("$tag kept", body.contains(tag))
        }
        assertTrue(body, body.contains("auto", ignoreCase = true) || body.contains("macchina", ignoreCase = true))
        assertTrue(body, body.contains("pioggia", ignoreCase = true))
        assertTrue(body, body.contains("&amp;") || body.contains(" e "))
        assertEquals("the head is untouched", chapter.substringBefore("<body>"), doc.xhtml.substringBefore("<body>"))
    }

    @Test fun aReflowedPageKeepsWherePagesBeginSideBySideToo() {
        // as Reflow writes a fixed-page book: each page's first word carries the page's id
        val book = """
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Book</title></head><body>
            <h1><span id="p0">Chapter</span> one</h1>
            <p><span id="p1">The</span> old fisherman walked slowly towards the harbour, where his boat was waiting.</p>
            <p>It was <i>early</i> in the morning<sup>2</sup> and <span id="p2">the</span> sea was calm.</p>
            </body></html>
        """.trimIndent()
        val translator = Translator(engine, Routing(catalog) { null })
        for (layout in Translator.Layout.entries) {
            val doc = translator.translate(book, "it", "en", layout = layout)
            println("$layout: ${doc.xhtml.substringAfter("<body>")}")
            assertEquals(3, doc.translated)
            for (page in 0..2) assertEquals("p$page once in $layout", 1, Regex("id=\"p$page\"").findAll(doc.xhtml).count())
            assertTrue(doc.xhtml, doc.xhtml.contains("mare", ignoreCase = true))
            if (layout == Translator.Layout.SIDE_BY_SIDE) assertTrue(doc.xhtml.contains("The</span> old fisherman walked slowly"))
        }
    }

    @Test fun aWholeEpubSideBySide() {
        fun page(title: String, body: String) =
            """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en" lang="en"><head><title>$title</title></head><body>$body</body></html>"""
        val picture = ByteArray(64) { it.toByte() }
        val book = tmp.newFile("story.epub")
        java.util.zip.ZipOutputStream(book.outputStream()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("content.opf", """<?xml version="1.0" encoding="UTF-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">x</dc:identifier><dc:title>The Grey Sea</dc:title><dc:language>en</dc:language></metadata><manifest><item id="boat" href="boat.png" media-type="image/png"/><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""")
            z.putNextEntry(java.util.zip.ZipEntry("boat.png")); z.write(picture); z.closeEntry()
            put("c1.xhtml", page("The harbour", "<h1>The harbour</h1><p>The old fisherman walked slowly to the harbour, where his <i>little</i> boat was waiting.</p>" +
                """<p><img src="boat.png" alt="A boat"/></p><p>He looked at the grey sea for a long time<a href="#n1" id="r1"><sup>1</sup></a>.</p>""" +
                "<p>The sea was calm and the sky was clear, but the gulls were crying over the water.</p>" +
                """<p id="n1"><a href="#r1">1</a>. His father had been a fisherman too.</p>"""))
        }
        val out = File(tmp.root, "story-it.epub")
        EpubText(book).use { text ->
            val t = BookTranslation(text, Translator(engine, Routing(catalog) { null }, TranslationCache(tmp.newFile("it.cache"))), "it", "en")
            val outcome = t.translate(BookTranslation.Place(0))
            assertTrue("$outcome", outcome.translated >= 5)
            t.write(out, Translator.Layout.SIDE_BY_SIDE)
        }
        java.util.zip.ZipFile(out).use { z ->
            val c1 = z.getInputStream(z.getEntry("c1.xhtml")).readBytes().toString(Charsets.UTF_8)
            println(c1)
            assertTrue(c1, c1.contains("The old fisherman walked slowly") && c1.contains("pescatore", ignoreCase = true))
            assertTrue(c1, c1.contains("""<img src="boat.png" alt="A boat"/>"""))
            assertEquals("the note's mark and its way back are kept once each", 1, Regex("id=\"r1\"").findAll(c1).count())
            assertTrue(c1, c1.contains("lang=\"it\""))
            assertTrue("no stop twice", !c1.contains(". ."))
            assertTrue(picture.contentEquals(z.getInputStream(z.getEntry("boat.png")).readBytes()))
        }
        // to look at (BOOKLARK_TRANSLATE_OUT)
        System.getenv("BOOKLARK_TRANSLATE_OUT")?.takeIf { it.isNotEmpty() }?.let { out.copyTo(File(it, out.name), overwrite = true) }
    }

    @Test fun twoHundredSentencesAtOnce() {
        val subjects = listOf("The farmer", "A young doctor", "My sister", "The old teacher", "Our neighbour")
        val verbs = listOf("reads a long letter", "walks to the station", "buys fresh bread", "writes a short story", "waits for the train")
        val times = listOf("every morning.", "after dinner.", "on Sundays.", "before the storm.", "in the summer.", "with a friend.", "at the market.", "near the river.")
        val sentences = (0 until 200).map { i -> "${subjects[i % 5]} ${verbs[(i / 5) % 5]} ${times[(i / 25) % 8]}" }
        engine.translate(catalog.route("en", "it")!!, sentences.take(4), html = false) // loaded and warm
        val started = System.nanoTime()
        val out = engine.translate(catalog.route("en", "it")!!, sentences, html = false)
        val seconds = (System.nanoTime() - started) / 1e9
        val words = sentences.sumOf { it.split(' ').size }
        println("200 sentences ($words words) en→it in %.2f s: %.0f words a second on ${BergamotEngine.defaultWorkers()} threads".format(seconds, words / seconds))
        assertEquals(200, out.size)
        assertTrue(out.all { it.isNotBlank() })
        assertTrue(out.zip(sentences).count { (a, b) -> a != b } >= 195)
        assertTrue("took $seconds s", seconds < 120)
    }

    @Test fun aDamagedModelIsRefusedWithoutEndingTheApp() {
        val model = catalog.model("en", "it")!!
        val good = File(models, model.id)
        val bad = tmp.newFolder(model.id)
        for (f in model.files) {
            val target = File(bad, f.name)
            if (f.kind == TranslationFile.MODEL) target.writeBytes(ByteArray(4096) { (it * 7).toByte() }) else File(good, f.name).copyTo(target)
        }
        val broken = BergamotEngine({ bad }, library = library)
        try {
            broken.translate(Route("en", "it", listOf(model.copy(files = model.files.map { if (it.kind == "model") it.copy(sha256 = "0".repeat(64)) else it }))), listOf("Hello"), html = false)
            error("a damaged model translated")
        } catch (e: ModelUnusableException) {
            println("refused: ${e.message}: ${e.cause?.message}")
        }
        // and the engine still works
        assertNotEquals("Hello", translate("en", "it", "Hello, my friend.").single())
    }

    companion object {
        private val models = System.getenv("BOOKLARK_TRANSLATE")?.takeIf { it.isNotEmpty() }?.let(::File)
        private val library = System.getenv("BOOKLARK_TRANSLATE_LIB")?.takeIf { it.isNotEmpty() }?.let(::File)

        // one for all the tests, as the app has: its models stay loaded
        private val engine by lazy { BergamotEngine({ File(models, it.id) }, library = library) }
    }
}
