package com.brainiac.booklark.translate

import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * Translates books' XHTML and plain texts into a language: each run of text from the language it is in ([Routing]),
 * with what was translated before taken from [cache], and only with models that are here ([installed]).
 */
class Translator(
    private val engine: Engine,
    private val routing: Routing,
    private val cache: TranslationCache? = null,
    private val installed: (TranslationModel) -> Boolean = { true },
    /** How many runs go to the engine at once, between which [translate] can be stopped. */
    private val batch: Int = 24,
) {
    /**
     * A document translated: its [xhtml], how many of its runs were [translated] out of [runs], the [missing] models
     * that would translate the rest, and the languages found that no model translates from ([unsupported]). [pairs]
     * has each translated run's words, translated and as they were (without tags), so a translation can be traced back.
     */
    data class Document(
        val xhtml: String, val runs: Int, val translated: Int, val missing: Set<TranslationModel>, val unsupported: Set<String>,
        val pairs: List<Pair<String, String>> = emptyList(),
    )

    /** How a translated document reads: the translation in place of the text, or each run followed by its translation. */
    enum class Layout { TRANSLATED, SIDE_BY_SIDE }

    /** Texts translated: each one's translation, or null where it stays as it was (see [Document] for the rest). */
    data class Texts(val translations: List<String?>, val missing: Set<TranslationModel>, val unsupported: Set<String>)

    /**
     * [xhtml] with its runs of text translated into [target] (a BCP-47 tag), keeping every tag; runs that can't be
     * stay as they were. [language] is the book's, for runs too short to tell. [progress] hears runs done out of all;
     * [cancelled] is asked between batches and stops it with a [CancellationException].
     *
     * The runs from character [startAt] on are translated first, then those before it. With [fresh] false nothing is
     * translated: only what the cache has is put in, the rest left as it was.
     */
    fun translate(
        xhtml: String,
        target: String,
        language: String?,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
        layout: Layout = Layout.TRANSLATED,
        fresh: Boolean = true,
        startAt: Int = 0,
    ): Document {
        val blocks = Blocks.split(xhtml)
        val runs = blocks.map { Markup.encode(xhtml.substring(it.start, it.end)) }
        val plan = routing.plan(runs.map { it.plain }, target, language)
        val result = arrayOfNulls<String>(blocks.size)
        val missing = LinkedHashSet<TranslationModel>()
        val total = plan.routes.values.sumOf { it.size }
        var done = 0
        for ((route, all) in plan.routes) {
            val absent = route.models.filterNot(installed)
            if (absent.isNotEmpty()) { missing += absent; continue }
            // (a stable sort: those from startAt on, then the rest, each in the document's order)
            val indices = if (startAt <= 0) all else all.sortedBy { if (blocks[it].start >= startAt) 0 else 1 }
            val todo = ArrayList<Int>()
            for (i in indices) {
                val known = cache?.get(TranslationCache.Key.of(route, true, runs[i].html))?.let(runs[i]::decode)
                if (known != null) result[i] = known else todo += i
            }
            done += indices.size - todo.size
            progress(done, total)
            if (!fresh) {
                // runs whose markup didn't come back: their words, when those were translated
                for (i in todo) if (runs[i].tags.none(::link)) result[i] = words(route, runs[i], fresh = false)
                continue
            }
            for (chunk in todo.chunked(batch)) {
                if (cancelled()) throw CancellationException()
                val answers = html(route, chunk.map { runs[it].html })
                for ((k, i) in chunk.withIndex()) {
                    val back = answers[k]?.let(runs[i]::decode)
                    if (back != null) {
                        cache?.put(TranslationCache.Key.of(route, true, runs[i].html), answers[k]!!)
                        result[i] = back
                    } else if (runs[i].tags.none(::link)) {
                        // markup that didn't come back whole: the words alone, when no link around words is lost (notes'
                        // numbers, pictures and what links land on are kept)
                        result[i] = words(route, runs[i], fresh = true)
                    }
                }
                done += chunk.size
                progress(done, total)
            }
        }
        val out = when (layout) {
            Layout.TRANSLATED -> Blocks.join(xhtml, blocks) { result[it] }
            Layout.SIDE_BY_SIDE -> Blocks.join(xhtml, blocks) { i ->
                result[i]?.let { xhtml.substring(blocks[i].start, blocks[i].end) + sideBySide(it, target) }
            }
        }
        val pairs = result.indices.mapNotNull { i -> result[i]?.let { Markup.plain(it) to runs[i].plain } }
        return Document(out, blocks.size, result.count { it != null }, missing, plan.unsupported.keys, pairs)
    }

    /**
     * [texts] (plain text) translated into [target], each from the language it is in (see [translate]); with [fresh]
     * false, only from the cache.
     */
    fun translateTexts(texts: List<String>, target: String, language: String?, cancelled: () -> Boolean = { false }, fresh: Boolean = true): Texts {
        val plan = routing.plan(texts, target, language)
        val result = arrayOfNulls<String>(texts.size)
        val missing = LinkedHashSet<TranslationModel>()
        for ((route, indices) in plan.routes) {
            val absent = route.models.filterNot(installed)
            if (absent.isNotEmpty()) { missing += absent; continue }
            for (chunk in indices.chunked(batch)) {
                if (cancelled()) throw CancellationException()
                val answers = plain(route, chunk.map { texts[it] }, fresh)
                for ((k, i) in chunk.withIndex()) result[i] = answers[k]
            }
        }
        return Texts(result.toList(), missing, plan.unsupported.keys)
    }

    /**
     * [texts] as HTML along [route]; where the engine refuses the batch, each is tried alone (null if refused). A model
     * that won't load stops it all ([ModelUnusableException]).
     */
    private fun html(route: Route, texts: List<String>): List<String?> = try {
        engine.translate(route, texts, html = true)
    } catch (e: ModelUnusableException) {
        throw e
    } catch (e: IOException) {
        if (texts.size == 1) listOf(null) else texts.map { html(route, listOf(it)).single() }
    }

    /** [run]'s words alone translated, with what links land on, notes' numbers and pictures put back. */
    private fun words(route: Route, run: Encoded, fresh: Boolean): String? =
        plain(route, listOf(run.plain), fresh).single()?.let { run.kept(Markup.escape(it), words = true) }

    /** [texts] as plain text along [route], from the cache where it can (and only from it unless [fresh]). */
    private fun plain(route: Route, texts: List<String>, fresh: Boolean = true): List<String?> {
        val keys = texts.map { TranslationCache.Key.of(route, false, it) }
        val out = keys.map { cache?.get(it) }.toMutableList<String?>()
        val todo = out.indices.filter { out[it] == null }
        if (todo.isEmpty() || !fresh) return out
        val answers = try {
            engine.translate(route, todo.map { texts[it] }, html = false)
        } catch (e: ModelUnusableException) {
            throw e
        } catch (e: IOException) {
            return out
        }
        for ((k, i) in todo.withIndex()) {
            out[i] = answers[k]
            cache?.put(keys[i], answers[k])
        }
        return out
    }

    /**
     * A run's translation shown under it: on a line of its own, in a span the reader styles apart (see [SIDE_CLASS]).
     * Notes' numbers and links in it are copies without ids, so links still land on the original.
     */
    private fun sideBySide(translation: String, target: String) =
        "<br class=\"$SIDE_CLASS\"/><span class=\"$SIDE_CLASS\" lang=\"${Markup.escape(target)}\">${Markup.withoutIds(translation)}</span>"

    /** Whether [tag] starts a link around words, which the words alone would lose. */
    private fun link(tag: String): Boolean {
        val tokens = Markup.tokens(tag)
        return tokens.size == 1 && tokens[0].name == "a" && HREF.containsMatchIn(tag)
    }

    companion object {
        /** The class of the translations put under each run in [Layout.SIDE_BY_SIDE]. */
        const val SIDE_CLASS = "booklark-tr"
        /** href, or FictionBook's l:href */
        private val HREF = Regex("""\s(?:[\w-]+:)?href\s*=""")
    }
}
