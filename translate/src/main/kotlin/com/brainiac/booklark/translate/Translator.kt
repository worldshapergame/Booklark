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
    /** A translator off the phone to ask first (Gemini with the reader's key), when one is set up. */
    private val remote: Remote? = null,
    /** How many runs it is given at once, at most (and no more than [REMOTE_CHARS] characters of them). */
    private val remoteBatch: Int = 60,
) {
    /**
     * A document translated: its [xhtml], how many of its runs were [translated] out of [runs], the [missing] models
     * that would translate the rest, and the languages found that no model translates from ([unsupported]). [pairs]
     * has each translated run's words, translated and as they were (without tags), so a translation can be traced back.
     */
    data class Document(
        val xhtml: String, val runs: Int, val translated: Int, val missing: Set<TranslationModel>, val unsupported: Set<String>,
        val pairs: List<Pair<String, String>> = emptyList(),
        /** Why the translator off the phone stopped being asked, when it did. */
        val remoteProblem: String? = null,
    )

    /** How a translated document reads: the translation in place of the text, or each run followed by its translation. */
    enum class Layout { TRANSLATED, SIDE_BY_SIDE }

    /** Texts translated: each one's translation, or null where it stays as it was (see [Document] for the rest). */
    data class Texts(val translations: List<String?>, val missing: Set<TranslationModel>, val unsupported: Set<String>, val remoteProblem: String? = null)

    /**
     * [xhtml] with its runs of text translated into [target] (a BCP-47 tag), keeping every tag; runs that can't be
     * stay as they were. [language] is the book's, for runs too short to tell. [progress] hears runs done out of all;
     * [cancelled] is asked between batches and stops it with a [CancellationException].
     *
     * The runs from character [startAt] on are translated first, then those before it. With [fresh] false nothing is
     * translated: only what the cache has is put in, the rest left as it was.
     *
     * With a [remote] translator, it is asked first (runs in languages no model here translates from too), and the
     * models translate what it doesn't; once it fails it isn't asked again ([remoteProblem] says why).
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
        val groups = groups(plan)
        val total = groups.sumOf { it.indices.size }
        var done = 0
        for (g in groups) {
            // (a stable sort: those from startAt on, then the rest, each in the document's order)
            val indices = if (startAt <= 0) g.indices else g.indices.sortedBy { if (blocks[it].start >= startAt) 0 else 1 }
            // first the translator off the phone, when there is one
            remote?.let { r ->
                val by = remoteKey(r, g.from, target)
                val todo = ArrayList<Int>()
                for (i in indices) {
                    val known = cache?.get(TranslationCache.Key.of(by + r.keyOf(runs[i].html), true, runs[i].html))?.let(runs[i]::decode)
                    if (known != null) result[i] = known else todo += i
                }
                done += indices.size - todo.size
                progress(done, total)
                if (!fresh || !r.asks) return@let
                for (chunk in remoteChunks(todo) { runs[it].html.length }) {
                    if (cancelled()) throw CancellationException()
                    val before = (chunk.first() - CONTEXT until chunk.first()).filter { it >= 0 }.map { runs[it].plain }
                    val answers = remoteAnswers(r, chunk.map { runs[it].html }, g.from, target, html = true, before) ?: break
                    for ((k, i) in chunk.withIndex()) {
                        val answer = answers.getOrNull(k)?.takeIf { keepsLinks(runs[i], it) } ?: continue
                        val back = runs[i].decode(answer) ?: continue
                        cache?.put(TranslationCache.Key.of(by + r.keyOf(runs[i].html), true, runs[i].html), answer)
                        result[i] = back
                        done++
                    }
                    progress(done, total)
                }
            }
            // then the models on the phone, for what is left (none for a language they don't translate from)
            val route = g.route
            if (route == null) { done += indices.count { result[it] == null }; progress(done, total); continue }
            val all = indices.filter { result[it] == null }
            if (all.isEmpty()) continue
            val absent = route.models.filterNot(installed)
            if (absent.isNotEmpty()) { missing += absent; continue }
            val todo = ArrayList<Int>()
            for (i in all) {
                val known = cache?.get(TranslationCache.Key.of(route, true, runs[i].html))?.let(runs[i]::decode)
                if (known != null) result[i] = known else todo += i
            }
            done += all.size - todo.size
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
        val unsupported = plan.unsupported.filterValues { idx -> idx.any { result[it] == null } }.keys
        return Document(out, blocks.size, result.count { it != null }, missing, unsupported, pairs, remoteProblem)
    }

    /**
     * [texts] (plain text) translated into [target], each from the language it is in (see [translate]); with [fresh]
     * false, only from the cache.
     */
    fun translateTexts(texts: List<String>, target: String, language: String?, cancelled: () -> Boolean = { false }, fresh: Boolean = true): Texts {
        val plan = routing.plan(texts, target, language)
        val result = arrayOfNulls<String>(texts.size)
        val missing = LinkedHashSet<TranslationModel>()
        for (g in groups(plan)) {
            remote?.let { r ->
                val by = remoteKey(r, g.from, target)
                val todo = ArrayList<Int>()
                for (i in g.indices) {
                    val known = cache?.get(TranslationCache.Key.of(by + r.keyOf(texts[i]), false, texts[i]))
                    if (known != null) result[i] = known else todo += i
                }
                if (!fresh || !r.asks) return@let
                for (chunk in remoteChunks(todo) { texts[it].length }) {
                    if (cancelled()) throw CancellationException()
                    val answers = remoteAnswers(r, chunk.map { texts[it] }, g.from, target, html = false, emptyList()) ?: break
                    for ((k, i) in chunk.withIndex()) {
                        val answer = answers.getOrNull(k) ?: continue
                        cache?.put(TranslationCache.Key.of(by + r.keyOf(texts[i]), false, texts[i]), answer)
                        result[i] = answer
                    }
                }
            }
            val route = g.route ?: continue
            val left = g.indices.filter { result[it] == null }
            if (left.isEmpty()) continue
            val absent = route.models.filterNot(installed)
            if (absent.isNotEmpty()) { missing += absent; continue }
            for (chunk in left.chunked(batch)) {
                if (cancelled()) throw CancellationException()
                val answers = plain(route, chunk.map { texts[it] }, fresh)
                for ((k, i) in chunk.withIndex()) result[i] = answers[k]
            }
        }
        val unsupported = plan.unsupported.filterValues { idx -> idx.any { result[it] == null } }.keys
        return Texts(result.toList(), missing, unsupported, remoteProblem)
    }

    /** Runs in one language: the route of models that translates them (none when no model does), and which they are. */
    private class Group(val from: String?, val route: Route?, val indices: List<Int>)

    private fun groups(plan: Routing.Plan): List<Group> =
        plan.routes.map { (route, indices) -> Group(route.from, route, indices) } +
            if (remote == null) emptyList() else plan.unsupported.map { (from, indices) -> Group(from, null, indices) }

    /** Why the [remote] translator was last let go, when it was: it isn't asked again. */
    @Volatile var remoteProblem: String? = null
        private set

    /** [remote]'s answers, or null once it has failed (the models on the phone go on without it). */
    private fun remoteAnswers(r: Remote, texts: List<String>, from: String?, to: String, html: Boolean, before: List<String>): List<String?>? {
        if (remoteProblem != null) return null
        return try {
            r.translate(texts, from, to, html, before).also { if (it.size != texts.size) throw IOException("${it.size} answers for ${texts.size} passages") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // (not only IOException: whatever it does wrong, the models go on)
            remoteProblem = e.message ?: e.javaClass.simpleName
            null
        }
    }

    /** [todo]'s runs in turn, as many at a time as the [remote] is given at once (by count, and by [length]). */
    private fun remoteChunks(todo: List<Int>, length: (Int) -> Int): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var chunk = ArrayList<Int>()
        var chars = 0
        for (i in todo) {
            val n = length(i)
            if (chunk.isNotEmpty() && (chunk.size >= remoteBatch || chars + n > REMOTE_CHARS)) { out += chunk; chunk = ArrayList(); chars = 0 }
            chunk += i
            chars += n
        }
        if (chunk.isNotEmpty()) out += chunk
        return out
    }

    private fun remoteKey(r: Remote, from: String?, to: String) = "remote:${r.key}:${from.orEmpty()}>$to"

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

    /** Whether [answer] has the stand-in of each of [run]'s links around words (which would be lost without it). */
    private fun keepsLinks(run: Encoded, answer: String): Boolean =
        run.tags.indices.none { k -> link(run.tags[k]) && !answer.contains("x=\"$k\"") }

    /** Whether [tag] starts a link around words, which the words alone would lose. */
    private fun link(tag: String): Boolean {
        val tokens = Markup.tokens(tag)
        return tokens.size == 1 && tokens[0].name == "a" && HREF.containsMatchIn(tag)
    }

    companion object {
        /** The class of the translations put under each run in [Layout.SIDE_BY_SIDE]. */
        const val SIDE_CLASS = "booklark-tr"
        /** How many characters of runs the [remote] translator is given at once, at most. */
        const val REMOTE_CHARS = 6000

        /** How many runs before those given to the [remote] translator go with them, to say what they follow. */
        private const val CONTEXT = 2

        /** href, or FictionBook's l:href */
        private val HREF = Regex("""\s(?:[\w-]+:)?href\s*=""")
    }
}
