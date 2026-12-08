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
     * that would translate the rest, and the languages found that no model translates from ([unsupported]).
     */
    data class Document(val xhtml: String, val runs: Int, val translated: Int, val missing: Set<TranslationModel>, val unsupported: Set<String>)

    /** Texts translated: each one's translation, or null where it stays as it was (see [Document] for the rest). */
    data class Texts(val translations: List<String?>, val missing: Set<TranslationModel>, val unsupported: Set<String>)

    /**
     * [xhtml] with its runs of text translated into [target] (a BCP-47 tag), keeping every tag; runs that can't be
     * stay as they were. [language] is the book's, for runs too short to tell. [progress] hears runs done out of all;
     * [cancelled] is asked between batches and stops it with a [CancellationException].
     */
    fun translate(
        xhtml: String,
        target: String,
        language: String?,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
    ): Document {
        val blocks = Blocks.split(xhtml)
        val runs = blocks.map { Markup.encode(xhtml.substring(it.start, it.end)) }
        val plan = routing.plan(runs.map { it.plain }, target, language)
        val result = arrayOfNulls<String>(blocks.size)
        val missing = LinkedHashSet<TranslationModel>()
        val total = plan.routes.values.sumOf { it.size }
        var done = 0
        for ((route, indices) in plan.routes) {
            val absent = route.models.filterNot(installed)
            if (absent.isNotEmpty()) { missing += absent; continue }
            val todo = ArrayList<Int>()
            for (i in indices) {
                val known = cache?.get(TranslationCache.Key.of(route, true, runs[i].html))?.let(runs[i]::decode)
                if (known != null) result[i] = known else todo += i
            }
            done += indices.size - todo.size
            progress(done, total)
            for (chunk in todo.chunked(batch)) {
                if (cancelled()) throw CancellationException()
                val answers = html(route, chunk.map { runs[it].html })
                for ((k, i) in chunk.withIndex()) {
                    val back = answers[k]?.let(runs[i]::decode)
                    if (back != null) {
                        cache?.put(TranslationCache.Key.of(route, true, runs[i].html), answers[k]!!)
                        result[i] = back
                    } else if (runs[i].tags.none(::anchors)) {
                        // markup that didn't come back whole: the words alone, when no link or picture is lost
                        result[i] = plain(route, listOf(runs[i].plain)).single()?.let(Markup::escape)
                    }
                }
                done += chunk.size
                progress(done, total)
            }
        }
        val out = Blocks.join(xhtml, blocks) { result[it] }
        return Document(out, blocks.size, result.count { it != null }, missing, plan.unsupported.keys)
    }

    /** [texts] (plain text) translated into [target], each from the language it is in (see [translate]). */
    fun translateTexts(texts: List<String>, target: String, language: String?, cancelled: () -> Boolean = { false }): Texts {
        val plan = routing.plan(texts, target, language)
        val result = arrayOfNulls<String>(texts.size)
        val missing = LinkedHashSet<TranslationModel>()
        for ((route, indices) in plan.routes) {
            val absent = route.models.filterNot(installed)
            if (absent.isNotEmpty()) { missing += absent; continue }
            for (chunk in indices.chunked(batch)) {
                if (cancelled()) throw CancellationException()
                val answers = plain(route, chunk.map { texts[it] })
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

    /** [texts] as plain text along [route], from the cache where it can. */
    private fun plain(route: Route, texts: List<String>): List<String?> {
        val keys = texts.map { TranslationCache.Key.of(route, false, it) }
        val out = keys.map { cache?.get(it) }.toMutableList<String?>()
        val todo = out.indices.filter { out[it] == null }
        if (todo.isEmpty()) return out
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

    /** Whether [tag] is a link or a picture, which the words alone would lose. */
    private fun anchors(tag: String): Boolean = Markup.tokens(tag).firstOrNull()?.name in setOf("a", "img", "image")
}
