package com.brainiac.booklark.translate

import java.io.File

/**
 * A whole book translated into [target]: [translate] goes through its documents from the reader's place on, then wraps
 * round to the start, keeping what it translates in the [translator]'s cache; [write] writes the book with what is
 * there so far (the rest as it was), as often as wanted, without translating anything.
 */
class BookTranslation(
    val text: BookText,
    private val translator: Translator,
    val target: String,
    /** The book's language, for runs too short to tell. */
    private val language: String?,
) {
    /** A place in the book: a document ([BookText.parts]'s index), and in it an element's id or a share of its length. */
    data class Place(val part: Int, val along: Float = 0f, val anchor: String? = null)

    /** What came of translating: the models that would translate more, and the languages none can. */
    data class Outcome(
        val runs: Int, val translated: Int, val missing: Set<TranslationModel>, val unsupported: Set<String>,
        /** Why the translator off the phone (Gemini) stopped being asked, when it did: the models here went on. */
        val remoteProblem: String? = null,
    )

    /** What was written: each translated run's words, translated and as they were (see [Translator.Document.pairs]). */
    data class Written(val pairs: List<Pair<String, String>>)

    /**
     * Translates the book from [from] on: the rest of that document, the documents after it, those before it, then the
     * titles. [progress] hears the share of the book done (by length) and, when one is, the document finished;
     * [cancelled] is asked between batches.
     */
    fun translate(
        from: Place,
        progress: (share: Float, finished: Int?) -> Unit = { _, _ -> },
        cancelled: () -> Boolean = { false },
    ): Outcome {
        val parts = text.parts
        val first = from.part.coerceIn(0, maxOf(0, parts.size - 1))
        val order = (first until parts.size) + (0 until first)
        // each document's share of the progress is its length
        val sizes = parts.map { text.read(it).length.toLong() }
        val total = sizes.sum().coerceAtLeast(1L)
        var done = 0L
        var runs = 0
        var translated = 0
        val missing = LinkedHashSet<TranslationModel>()
        val unsupported = LinkedHashSet<String>()
        var remoteProblem: String? = null
        for (i in order) {
            val xhtml = text.read(parts[i])
            val startAt = if (i == first) startOf(xhtml, from) else 0
            val doc = translator.translate(
                xhtml, target, language,
                progress = { d, t -> if (t > 0) progress(((done + sizes[i] * d / t).toFloat() / total).coerceAtMost(1f), null) },
                cancelled = cancelled,
                startAt = startAt,
            )
            done += sizes[i]
            runs += doc.runs
            translated += doc.translated
            missing += doc.missing
            unsupported += doc.unsupported
            remoteProblem = remoteProblem ?: doc.remoteProblem
            progress((done.toFloat() / total).coerceAtMost(1f), i)
        }
        if (text.titles.isNotEmpty()) {
            val t = translator.translateTexts(text.titles, target, language, cancelled)
            missing += t.missing
            unsupported += t.unsupported
            remoteProblem = remoteProblem ?: t.remoteProblem
        }
        progress(1f, null)
        return Outcome(runs, translated, missing, unsupported, remoteProblem)
    }

    /**
     * Writes the book to [out] laid out as [layout], with the translations made so far (nothing is translated here):
     * the parts not reached yet stay as they were. With [title], the book written is called that.
     */
    fun write(out: File, layout: Translator.Layout = Translator.Layout.TRANSLATED, title: String? = null): Written {
        val documents = HashMap<String, String>()
        val pairs = ArrayList<Pair<String, String>>()
        for (part in text.parts) {
            val doc = translator.translate(text.read(part), target, language, layout = layout, fresh = false)
            if (doc.translated > 0) documents[part] = doc.xhtml
            pairs += doc.pairs
        }
        val titles = HashMap<String, String>()
        if (text.titles.isNotEmpty()) {
            val t = translator.translateTexts(text.titles, target, language, fresh = false)
            for ((i, title) in text.titles.withIndex()) t.translations[i]?.let { titles[title] = it }
        }
        text.write(out, target, documents, titles, title)
        return Written(pairs)
    }

    /** Each run translated so far, translated and as it was, in the book's order (see [Written.pairs]), without writing. */
    fun pairs(): List<Pair<String, String>> =
        text.parts.flatMap { translator.translate(text.read(it), target, language, fresh = false).pairs }

    companion object {
        /** Some of [text]'s words (its first runs, without tags), up to about [limit] characters: to tell its language. */
        fun sample(text: BookText, limit: Int = 20_000): String = buildString {
            for (part in text.parts) {
                val xhtml = text.read(part)
                for (b in Blocks.split(xhtml)) {
                    append(Markup.plain(xhtml.substring(b.start, b.end))).append('\n')
                    if (length >= limit) return@buildString
                }
            }
        }

        /** Where in [xhtml] the reader is: the element with [Place.anchor] as its id, or the share [Place.along] of it. */
        fun startOf(xhtml: String, place: Place): Int {
            place.anchor?.let { id ->
                val at = Regex("""\s(?:xml:)?id\s*=\s*["']${Regex.escape(id)}["']""").find(xhtml)?.range?.first
                if (at != null) return xhtml.lastIndexOf('<', at).coerceAtLeast(0)
            }
            return (xhtml.length * place.along.coerceIn(0f, 1f)).toInt()
        }
    }
}
