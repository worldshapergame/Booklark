package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CancellationException

/** Documents and texts translated through an engine that writes in capitals. */
class TranslatorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog = testCatalog()

    private fun translator(
        engine: Engine, cache: TranslationCache? = null, installed: (TranslationModel) -> Boolean = { true },
        languages: Map<String, String> = emptyMap(), batch: Int = 24,
    ) = Translator(engine, Routing(catalog) { text -> languages.entries.firstOrNull { text.startsWith(it.key) }?.value }, cache, installed, batch)

    private val page = """
        <html xmlns="http://www.w3.org/1999/xhtml"><head><title>One</title></head>
        <body>
        <h1>The <i>first</i> chapter</h1>
        <p>It was cold<a href="#n1"><sup>1</sup></a> &amp; dark.</p>
        <p>Era una notte buia e tempestosa, come sempre.</p>
        </body></html>
    """.trimIndent()

    @Test fun aDocumentIsTranslatedRunByRunKeepingItsMarkup() {
        val engine = FakeEngine()
        val doc = translator(engine, languages = mapOf("Era una" to "it")).translate(page, "de", "en")
        assertEquals(
            page.replace("The <i>first</i> chapter", "THE <i>FIRST</i> CHAPTER")
                .replace("It was cold<a href=\"#n1\"><sup>1</sup></a> &amp; dark.", "IT WAS COLD<a href=\"#n1\"><sup>1</sup></a> &amp; DARK.")
                .replace("Era una notte buia e tempestosa, come sempre.", "ERA UNA NOTTE BUIA E TEMPESTOSA, COME SEMPRE."),
            doc.xhtml,
        )
        assertEquals(3, doc.runs)
        assertEquals(3, doc.translated)
        // English straight to German, Italian through English, each as one batch of HTML with stand-ins
        assertEquals(listOf("en-de", "it-en+en-de"), engine.calls.map { it.route })
        assertEquals(listOf("The <i x=\"0\">first</i> chapter", "It was cold<img x=\"0\"> &amp; dark."), engine.calls[0].texts)
        assertTrue(engine.calls.all { it.html })
    }

    @Test fun runsAlreadyInTheTargetLanguageAreLeftAlone() {
        val engine = FakeEngine()
        val doc = translator(engine, languages = mapOf("Era una" to "it")).translate(page, "it", "en")
        assertTrue(doc.xhtml.contains("<p>Era una notte buia e tempestosa, come sempre.</p>"))
        assertEquals(2, doc.translated)
        assertEquals(listOf("en-it"), engine.calls.map { it.route })
    }

    @Test fun whatWasTranslatedBeforeComesFromTheCacheEvenWithOtherLinks() {
        val cache = TranslationCache(tmp.root.resolve("it.cache"))
        val first = FakeEngine()
        translator(first, cache).translate("<p>See <a href=\"#a\">this</a>.</p>", "it", "en")
        val second = FakeEngine()
        val doc = translator(second, cache).translate("<p>See <a href=\"#b\">this</a>.</p><p>New.</p>", "it", "en")
        assertEquals("<p>SEE <a href=\"#b\">THIS</a>.</p><p>NEW.</p>", doc.xhtml)
        assertEquals("only the new run went to the engine", listOf(listOf("New.")), second.calls.map { it.texts })
    }

    @Test fun missingModelsAreToldAndTheirRunsKept() {
        val engine = FakeEngine()
        val doc = translator(engine, installed = { it.pair != "en-it" }).translate(page, "it", "en")
        assertEquals(setOf("en-it"), doc.missing.map { it.pair }.toSet())
        assertEquals(page, doc.xhtml)
        assertEquals(0, doc.translated)
        assertTrue(engine.calls.isEmpty())
    }

    @Test fun languagesWithoutModelsAreTold() {
        val doc = translator(FakeEngine(), languages = mapOf("Era una" to "fr")).translate(page, "it", "en")
        assertEquals(setOf("fr"), doc.unsupported)
    }

    @Test fun markupThatComesBackBrokenFallsBackToTheWordsUnlessALinkWouldBeLost() {
        val engine = FakeEngine(breaks = { true })
        val doc = translator(engine).translate("<p>Plain <b>bold</b> words.</p><p>A <a href=\"#n\">link</a>.</p>", "it", "en")
        assertEquals("<p>PLAIN BOLD WORDS.!</p><p>A <a href=\"#n\">link</a>.</p>", doc.xhtml)
    }

    @Test fun theWordsAloneKeepWhereLinksLandNotesAndPictures() {
        val engine = FakeEngine(breaks = { true })
        val doc = translator(engine).translate(
            """<p><span id="p5">First</span> words<a href="#n1"><sup>1</sup></a> <img src="a.png" alt=""/>here.</p>""", "it", "en",
        )
        assertEquals("""<p><span id="p5"></span>FIRST WORDS HERE.!<a href="#n1"><sup>1</sup></a><img src="a.png" alt=""/></p>""", doc.xhtml)
        // FictionBook's links are links too
        val fb2 = translator(FakeEngine(breaks = { true })).translate("""<p>A <a l:href="#x">link</a>.</p>""", "it", "en")
        assertEquals("""<p>A <a l:href="#x">link</a>.</p>""", fb2.xhtml)
    }

    @Test fun sideBySideKeepsEachRunWithItsTranslationUnderIt() {
        val doc = translator(FakeEngine()).translate(
            """<h1><span id="p3">Chapter</span> one</h1><p>Words<a href="#n1" id="r1"><sup>1</sup></a>.</p>""", "it", "en",
            layout = Translator.Layout.SIDE_BY_SIDE,
        )
        assertEquals(
            """<h1><span id="p3">Chapter</span> one<br class="booklark-tr"/><span class="booklark-tr" lang="it"><span>CHAPTER</span> ONE</span></h1>""" +
                """<p>Words<a href="#n1" id="r1"><sup>1</sup></a>.<br class="booklark-tr"/><span class="booklark-tr" lang="it">WORDS<a href="#n1"><sup>1</sup></a>.</span></p>""",
            doc.xhtml,
        )
        assertEquals(listOf("CHAPTER ONE" to "Chapter one", "WORDS1." to "Words."), doc.pairs)
    }

    @Test fun withoutFreshOnlyWhatTheCacheHasIsPutIn() {
        val cache = TranslationCache(tmp.root.resolve("it.cache"))
        translator(FakeEngine(), cache).translate("<p>Known.</p>", "it", "en")
        translator(FakeEngine(breaks = { true }), cache).translate("<p>Broken <b>once</b>.</p>", "it", "en")
        val engine = FakeEngine()
        val doc = translator(engine, cache).translate("<p>Known.</p><p>New.</p><p>Broken <b>once</b>.</p>", "it", "en", fresh = false)
        assertEquals("<p>KNOWN.</p><p>New.</p><p>BROKEN ONCE.!</p>", doc.xhtml)
        assertEquals(2, doc.translated)
        assertTrue("nothing went to the engine", engine.calls.isEmpty())
    }

    @Test fun runsFromThePlaceOnGoFirstThenThoseBefore() {
        val engine = FakeEngine()
        val xhtml = "<p>One.</p><p>Two.</p><p>Three.</p><p>Four.</p>"
        translator(engine, batch = 2).translate(xhtml, "it", "en", startAt = xhtml.indexOf("<p>Three"))
        assertEquals(listOf(listOf("Three.", "Four."), listOf("One.", "Two.")), engine.calls.map { it.texts })
    }

    @Test fun aBatchRefusedIsTriedOneRunAtATime() {
        val engine = FakeEngine(refuse = { it.startsWith("Bad") })
        val doc = translator(engine).translate("<p>Good one.</p><p>Bad one.</p><p>Good two.</p>", "it", "en")
        assertEquals("<p>GOOD ONE.</p><p>BAD ONE.!</p><p>GOOD TWO.</p>", doc.xhtml)
    }

    @Test fun progressIsToldAndCancellingStops() {
        val seen = ArrayList<Pair<Int, Int>>()
        val many = (1..60).joinToString("") { "<p>Paragraph number $it.</p>" }
        translator(FakeEngine()).translate(many, "it", "en", progress = { d, t -> seen += d to t })
        assertEquals(60 to 60, seen.last())
        assertTrue(seen.zipWithNext().all { (a, b) -> a.first <= b.first })
        var asked = 0
        try {
            translator(FakeEngine()).translate(many, "it", "en", cancelled = { ++asked > 1 })
            error("not stopped")
        } catch (_: CancellationException) {
        }
    }

    @Test fun plainTextsAreTranslatedEachFromItsLanguage() {
        val engine = FakeEngine()
        val out = translator(engine, languages = mapOf("Guten" to "de")).translateTexts(listOf("Good morning, everyone.", "Guten Morgen, alle zusammen hier.", "Ciao"), "it", "en")
        assertEquals(listOf("GOOD MORNING, EVERYONE.!", "GUTEN MORGEN, ALLE ZUSAMMEN HIER.!", "CIAO!"), out.translations)
        assertTrue(engine.calls.none { it.html })
    }
}
