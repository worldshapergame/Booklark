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
