package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Test

/** Each text goes by its own language, and only where there is something to do. */
class RoutingTest {
    private val catalog = testCatalog()
    private val languages = mapOf(
        "Ciao a tutti, come state oggi? Bene, grazie." to "it",
        "Guten Tag, wie geht es Ihnen heute? Sehr gut." to "de",
        "Hello there, how are you today, my old friend?" to "en",
        "Bonjour à tous, comment allez-vous aujourd'hui?" to "fr",
    )
    private val routing = Routing(catalog) { languages[it] }

    @Test fun aMixedPageGoesByEachParagraphsLanguage() {
        val texts = listOf(
            "Hello there, how are you today, my old friend?", // English: straight to Italian
            "Guten Tag, wie geht es Ihnen heute? Sehr gut.", // German: through English
            "Ciao a tutti, come state oggi? Bene, grazie.", // already Italian
            "OK, yes.", // too short to tell: the book's language
            "12 — 14", // no letters
            "Bonjour à tous, comment allez-vous aujourd'hui?", // French: no models here
        )
        val plan = routing.plan(texts, "it", "en")
        val byPairs = plan.routes.entries.associate { (route, indices) -> route.models.joinToString("+") { it.pair } to indices }
        assertEquals(mapOf("en-it" to listOf(0, 3), "de-en+en-it" to listOf(1)), byPairs)
        assertEquals(mapOf("fr" to listOf(5)), plan.unsupported)
    }

    @Test fun withoutTheBooksLanguageAShortTextTakesTheLastOneTold() {
        val plan = routing.plan(listOf("Guten Tag, wie geht es Ihnen heute? Sehr gut.", "Ja."), "en", null)
        assertEquals(listOf(listOf(0, 1)), plan.routes.values.toList())
        assertEquals("de-en", plan.routes.keys.single().models.single().pair)
    }

    @Test fun croatianGoesThroughSerboCroatianAndTraditionalChineseIsItsOwn() {
        assertEquals(listOf("hbs-en"), catalog.route("hr", "en")!!.models.map { it.pair })
        assertEquals(listOf("hbs-en", "en-it"), catalog.route("sr-Latn", "it")!!.models.map { it.pair })
        assertEquals(listOf("en-zh_hant"), catalog.route("en", "zh-TW")!!.models.map { it.pair })
        assertEquals(listOf("en-zh_hant"), catalog.route("en", "zh-Hant-HK")!!.models.map { it.pair })
        assertEquals(null, catalog.route("en", "zh-CN"))
        assertEquals(emptyList<TranslationModel>(), catalog.route("en-GB", "en")!!.models)
        assertEquals(null, catalog.route("fr", "en"))
    }
}
