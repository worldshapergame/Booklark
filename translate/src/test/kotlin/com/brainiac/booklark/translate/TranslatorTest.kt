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

    private fun translator(engine: Engine, cache: TranslationCache? = null, installed: (TranslationModel) -> Boolean = { true }, languages: Map<String, String> = emptyMap()) =
        Translator(engine, Routing(catalog) { text -> languages.entries.firstOrNull { text.startsWith(it.key) }?.value }, cache, installed)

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
