package com.brainiac.booklark.translate

import java.io.IOException

/** A catalog of made-up models, with the shapes of Mozilla's: pairs to and from English, and Serbo-Croatian. */
internal fun testCatalog(vararg pairs: String = arrayOf("en-it", "it-en", "en-de", "de-en", "hbs-en", "en-hr", "en-zh_hant")) =
    TranslationCatalog(
        generated = "2026-12-08T00:00:00Z",
        base = "https://models.example/",
        models = pairs.map { pair ->
            val (from, to) = pair.split('-', limit = 2)
            val tag = from.replace("_", "") + to.replace("_", "")
            TranslationModel(
                from, to, "base-memory", "Release",
                listOf(
                    TranslationFile(TranslationFile.MODEL, "models/$pair/x/model.$tag.intgemm.alphas.bin.gz", 100, "a".repeat(64), 60),
                    TranslationFile(TranslationFile.SHORTLIST, "models/$pair/x/lex.50.50.$tag.s2t.bin.gz", 50, "b".repeat(64), 30),
                    TranslationFile(TranslationFile.VOCAB, "models/$pair/x/vocab.$tag.spm.gz", 20, "c".repeat(64), 10),
                ),
            )
        },
    )

/**
 * Translates by writing the words in capitals (in HTML, only the text between tags, and not character references), and
 * keeps every call it gets. [refuse] makes it refuse HTML the way Bergamot refuses what it can't read; [breaks] makes
 * it answer markup that doesn't nest.
 */
internal class FakeEngine(
    private val refuse: (String) -> Boolean = { false },
    private val breaks: (String) -> Boolean = { false },
) : Engine {
    data class Call(val route: String, val texts: List<String>, val html: Boolean)

    val calls = ArrayList<Call>()

    override fun translate(route: Route, texts: List<String>, html: Boolean): List<String> {
        calls += Call(route.models.joinToString("+") { it.pair }, texts, html)
        if (html && texts.any(refuse)) throw IOException("HTML parse error")
        return texts.map { text ->
            when {
                !html -> text.uppercase() + "!"
                breaks(text) -> "<b x=\"0\">" + capitals(text)
                else -> capitals(text)
            }
        }
    }

    private fun capitals(html: String): String = TAG_OR_REFERENCE.split(html).let { parts ->
        val seps = TAG_OR_REFERENCE.findAll(html).map { it.value }.toList()
        buildString {
            parts.forEachIndexed { i, p -> append(p.uppercase()); if (i < seps.size) append(seps[i]) }
        }
    }

    private companion object {
        val TAG_OR_REFERENCE = Regex("""<[^>]*>|&[^;\s]+;""")
    }
}
