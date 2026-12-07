package com.brainiac.booklark.speech

import android.util.LruCache
import com.brainiac.booklark.core.speech.Heard
import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.Narration
import com.brainiac.booklark.core.speech.NarrationSettings
import com.brainiac.booklark.core.speech.Utterance
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.PageText
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.flowPage
import kotlinx.coroutines.CancellationException

/**
 * What there is to say in a book, stretch by stretch from [from] on: a few pages read at a time (with two before, to
 * know how the text going on from them began), so reading starts at once and the whole book is never read into memory.
 * [heard] carries what was said already from one stretch to the next. Pages that are pictures of text get their text
 * from [pictures]; recognising takes seconds a page, so then the first stretch is the page itself, and the stretches
 * after are short.
 */
class Script(
    private val mu: MuBook,
    private val printed: Boolean,
    private val settings: NarrationSettings,
    private val languages: Languages,
    private val heard: Heard,
    from: Mark,
    private val pictures: Pictures? = null,
) {
    /** How a page that is a picture of text gets its text. */
    fun interface Pictures {
        /**
         * [page] with its text recognised when it is a picture of text with none of its own, or [page] itself.
         * Throws [Recognition.Needed] when it can't be recognised yet.
         */
        suspend fun of(page: FlowPage): FlowPage
    }

    private var next: Mark? = from
    private var first = true
    private val pages = object : LruCache<Int, FlowPage>(32) {}

    /** Some page had to be recognised: its pages are pictures. */
    private var slow = false

    /** The next utterances, or null when the book has been read to its end. */
    suspend fun more(): List<Utterance>? {
        val count = mu.pageCount()
        while (true) {
            val from = next ?: return null
            if (from.page >= count) { next = null; return null }
            // the page itself first: whether it is a picture decides the stretch
            page(from.page)
            val start = (from.page - if (first && slow) 0 else 2).coerceAtLeast(0)
            // a short first stretch, so the voice begins at once; longer ones after
            val end = minOf(count, from.page + when {
                slow -> if (first) 1 else 2
                first -> 3
                else -> 10
            })
            first = false
            val stretch = (start until end).map { page(it) }
            val n = Narration.narrate(stretch, from, toEnd = end == count, printed, settings, heard, languages)
            // always forward, whatever the pages hold
            next = n.next?.let { if (it <= from) Mark(end, 0) else it }
            if (n.utterances.isNotEmpty()) return n.utterances
        }
    }

    /** Page [index]'s text, in which the letters of what is said are counted. */
    suspend fun text(index: Int): PageText = page(index).text

    private suspend fun page(index: Int): FlowPage {
        pages.get(index)?.let { return it }
        val drawn = try {
            mu.flowPage(index)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            FlowPage(index, 1f, 1f, emptyList())
        }
        // Recognition.Needed goes on up: the listener is asked
        val p = pictures?.of(drawn) ?: drawn
        if (p !== drawn) slow = true
        pages.put(index, p)
        return p
    }
}
