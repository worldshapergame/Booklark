package com.worldshaper.bookworm.speech

import android.util.LruCache
import com.worldshaper.bookworm.core.speech.Heard
import com.worldshaper.bookworm.core.speech.Languages
import com.worldshaper.bookworm.core.speech.Mark
import com.worldshaper.bookworm.core.speech.Narration
import com.worldshaper.bookworm.core.speech.NarrationSettings
import com.worldshaper.bookworm.core.speech.Utterance
import com.worldshaper.bookworm.core.text.FlowPage
import com.worldshaper.bookworm.core.text.PageText
import com.worldshaper.bookworm.doc.MuBook
import com.worldshaper.bookworm.doc.flowPage

/**
 * What there is to say in a book, stretch by stretch from [from] on: a few pages read at a time (with two before, to
 * know how the text going on from them began), so reading starts at once and the whole book is never read into memory.
 * [heard] carries what was said already from one stretch to the next.
 */
class Script(
    private val mu: MuBook,
    private val printed: Boolean,
    private val settings: NarrationSettings,
    private val languages: Languages,
    private val heard: Heard,
    from: Mark,
) {
    private var next: Mark? = from
    private var first = true
    private val pages = object : LruCache<Int, FlowPage>(32) {}

    /** The next utterances, or null when the book has been read to its end. */
    suspend fun more(): List<Utterance>? {
        val count = mu.pageCount()
        while (true) {
            val from = next ?: return null
            if (from.page >= count) { next = null; return null }
            val start = (from.page - 2).coerceAtLeast(0)
            // a short first stretch, so the voice begins at once; longer ones after
            val end = minOf(count, from.page + if (first) 3 else 10)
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

    private suspend fun page(index: Int): FlowPage =
        pages.get(index) ?: runCatching { mu.flowPage(index) }.getOrElse { FlowPage(index, 1f, 1f, emptyList()) }.also { pages.put(index, it) }
}
