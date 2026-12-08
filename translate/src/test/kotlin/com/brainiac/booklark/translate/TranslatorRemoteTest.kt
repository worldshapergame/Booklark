package com.brainiac.booklark.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** A translator off the phone asked first, with the models on it for what it doesn't translate. */
class TranslatorRemoteTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog = testCatalog()

    /** Translates by writing "R:" before each passage, and keeps every call; see its options. */
    private class FakeRemote(
        /** Throws this on every call from the first. */
        private val fail: String? = null,
        /** Gives no answer for these. */
        private val none: (String) -> Boolean = { false },
        /** Answers these without their tags. */
        private val untag: (String) -> Boolean = { false },
        override val key: String = "fake",
    ) : Remote {
        data class Call(val texts: List<String>, val from: String?, val to: String, val html: Boolean, val before: List<String>)

        val calls = ArrayList<Call>()

        override fun translate(texts: List<String>, from: String?, to: String, html: Boolean, before: List<String>): List<String?> {
            calls += Call(texts, from, to, html, before)
            fail?.let { throw IOException(it) }
            return texts.map {
                when {
                    none(it) -> null
                    untag(it) -> "R:" + it.replace(Regex("<[^>]*>"), "")
                    else -> "R:$it"
                }
            }
        }
    }

    private fun translator(
        remote: Remote?, engine: Engine = FakeEngine(), cache: TranslationCache? = null,
        installed: (TranslationModel) -> Boolean = { true }, languages: Map<String, String> = emptyMap(), remoteBatch: Int = 60,
    ) = Translator(
        engine, Routing(catalog) { text -> languages.entries.firstOrNull { text.startsWith(it.key) }?.value }, cache, installed,
        remote = remote, remoteBatch = remoteBatch,
    )

    private val page = "<p>It was <i>cold</i>.</p><p>Era una notte buia e tempestosa, come sempre.</p><p>Then it rained.</p>"

    @Test fun theRemoteTranslatesFirstAndIsKeptApartInTheCache() {
        val cache = TranslationCache(tmp.root.resolve("it.cache"))
        val remote = FakeRemote()
        val engine = FakeEngine()
        val doc = translator(remote, engine, cache, languages = mapOf("Era una" to "de")).translate(page, "it", "en")
        assertEquals("<p>R:It was <i>cold</i>.</p><p>R:Era una notte buia e tempestosa, come sempre.</p><p>R:Then it rained.</p>", doc.xhtml)
        assertEquals(3, doc.translated)
        assertTrue("the models weren't needed", engine.calls.isEmpty())
        assertNull(doc.remoteProblem)
        // one call for each language, the stand-ins as the models get them
        assertEquals(listOf("en", "de"), remote.calls.map { it.from })
        assertEquals(listOf("It was <i x=\"0\">cold</i>.", "Then it rained."), remote.calls[0].texts)
        assertTrue(remote.calls.all { it.html && it.to == "it" })

        // read back from the cache without asking again
        val again = FakeRemote()
        assertEquals(doc.xhtml, translator(again, FakeEngine(), cache, languages = mapOf("Era una" to "de")).translate(page, "it", "en", fresh = false).xhtml)
        assertTrue(again.calls.isEmpty())
        // another model (or glossary) doesn't take them
        val other = FakeRemote(key = "other")
        translator(other, FakeEngine(), cache).translate(page, "it", "en")
        assertEquals(1, other.calls.size)
        // nor do the models on the phone
        val models = FakeEngine()
        val own = translator(null, models, cache).translate(page, "it", "en")
        assertEquals("<p>IT WAS <i>COLD</i>.</p><p>ERA UNA NOTTE BUIA E TEMPESTOSA, COME SEMPRE.</p><p>THEN IT RAINED.</p>", own.xhtml)
    }

    @Test fun aRemoteSwitchedOffIsntAskedButWhatItTranslatedIsRead() {
        val cache = TranslationCache(tmp.root.resolve("it.cache"))
        translator(FakeRemote(), FakeEngine(), cache).translate("<p>One.</p>", "it", "en")
        val off = object : Remote {
            override val key = "fake"
            override val asks = false
            override fun translate(texts: List<String>, from: String?, to: String, html: Boolean, before: List<String>) = error("asked")
        }
        val doc = translator(off, FakeEngine(), cache).translate("<p>One.</p><p>Two.</p>", "it", "en")
        assertEquals("<p>R:One.</p><p>TWO.</p>", doc.xhtml)
        assertNull(doc.remoteProblem)
    }

    @Test fun whenTheRemoteFailsTheModelsGoOnAndItIsntAskedAgain() {
        val remote = FakeRemote(fail = "Gemini refused the key: check it in Voices and models.")
        val engine = FakeEngine()
        val t = translator(remote, engine)
        val doc = t.translate(page, "it", "en")
        assertEquals("<p>IT WAS <i>COLD</i>.</p><p>ERA UNA NOTTE BUIA E TEMPESTOSA, COME SEMPRE.</p><p>THEN IT RAINED.</p>", doc.xhtml)
        assertEquals("Gemini refused the key: check it in Voices and models.", doc.remoteProblem)
        t.translate("<p>More.</p>", "it", "en")
        assertEquals(1, remote.calls.size)
    }

    @Test fun answersThatLoseALinkOrGiveNoneGoToTheModels() {
        val remote = FakeRemote(untag = { true }, none = { it.startsWith("Then") })
        val engine = FakeEngine()
        val doc = translator(remote, engine).translate(
            "<p>It was <i>cold</i>.</p><p>See <a href=\"#n\">the note</a> here.</p><p>Then it rained.</p>", "it", "en",
        )
        // emphasis lost is let go (the models may lose it too); a link isn't
        assertEquals("<p>R:It was cold.</p><p>SEE <a href=\"#n\">THE NOTE</a> HERE.</p><p>THEN IT RAINED.</p>", doc.xhtml)
        assertEquals(listOf(listOf("See <a x=\"0\">the note</a> here.", "Then it rained.")), engine.calls.map { it.texts })
    }

    @Test fun languagesNoModelTranslatesGoToTheRemote() {
        val languages = mapOf("Era una" to "fr")
        val doc = translator(FakeRemote(), languages = languages).translate(page, "it", "en")
        assertTrue(doc.xhtml.contains("<p>R:Era una notte buia e tempestosa, come sempre.</p>"))
        assertTrue(doc.unsupported.isEmpty())
        // and are told when it can't
        val failed = translator(FakeRemote(fail = "down"), languages = languages).translate(page, "it", "en")
        assertEquals(setOf("fr"), failed.unsupported)
        assertTrue(failed.xhtml.contains("<p>Era una notte buia e tempestosa, come sempre.</p>"))
    }

    @Test fun noModelsAreMissingWhenTheRemoteTranslatesItAll() {
        val doc = translator(FakeRemote(), installed = { false }).translate(page, "it", "en")
        assertTrue(doc.missing.isEmpty())
        assertEquals(3, doc.translated)
        // but are when it fails
        val failed = translator(FakeRemote(fail = "down"), installed = { false }).translate(page, "it", "en")
        assertEquals(setOf("en-it"), failed.missing.map { it.pair }.toSet())
    }

    @Test fun theRemoteGetsRunsInBatchesWithWhatCameBefore() {
        val remote = FakeRemote()
        val many = (1..5).joinToString("") { "<p>Paragraph $it.</p>" }
        val seen = ArrayList<Pair<Int, Int>>()
        translator(remote, remoteBatch = 2).translate(many, "it", "en", progress = { d, t -> seen += d to t })
        assertEquals(listOf(2, 2, 1), remote.calls.map { it.texts.size })
        assertEquals(listOf(emptyList(), listOf("Paragraph 1.", "Paragraph 2."), listOf("Paragraph 3.", "Paragraph 4.")), remote.calls.map { it.before })
        assertEquals(5 to 5, seen.last())
    }

    @Test fun longRunsAreSentFewerAtATime() {
        val remote = FakeRemote()
        val long = "x".repeat(Translator.REMOTE_CHARS / 2)
        translator(remote).translate((1..3).joinToString("") { "<p>$it $long</p>" }, "it", "en")
        assertEquals(listOf(1, 1, 1), remote.calls.map { it.texts.size })
    }

    @Test fun plainTextsGoToTheRemoteToo() {
        val remote = FakeRemote(none = { it == "Ciao" })
        val engine = FakeEngine()
        val out = translator(remote, engine).translateTexts(listOf("Good morning.", "Ciao"), "de", "en")
        assertEquals(listOf("R:Good morning.", "CIAO!"), out.translations)
        assertTrue(remote.calls.none { it.html })
    }
}
