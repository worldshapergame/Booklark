package com.brainiac.booklark.speech

import android.util.LruCache
import com.brainiac.booklark.core.speech.Heard
import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.LinkTo
import com.brainiac.booklark.core.speech.LinkedNote
import com.brainiac.booklark.core.speech.LinkedNotes
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.Narration
import com.brainiac.booklark.core.speech.NarrationSettings
import com.brainiac.booklark.core.speech.NoteLinks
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
 * after are short. Notes that marks link to (blue numbers going to the end of the chapter or the book) are found from
 * the pages' links, so they are read where they are cited.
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

    /** The notes that the marks of pages link to, by page and letter. */
    private val noteLinks = object : LruCache<Int, Map<Int, LinkedNote>>(48) {}
    private val linked = LinkedNotes { page, char -> noteLinks.get(page)?.get(char) }
    /** Pages that notes are on, as they are drawn. */
    private val notePages = object : LruCache<Int, FlowPage>(8) {}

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
            stretch.forEach { noteLinks(it) }
            val n = Narration.narrate(stretch, from, toEnd = end == count, printed, settings, heard, languages, linked)
            // always forward, whatever the pages hold
            next = n.next?.let { if (it <= from) Mark(end, 0) else it }
            if (n.utterances.isNotEmpty()) return n.utterances
        }
    }

    /** Page [index]'s text, in which the letters of what is said are counted. */
    suspend fun text(index: Int): PageText = page(index).text

    /** Finds the notes that [page]'s marks link to, if it hasn't been. */
    private suspend fun noteLinks(page: FlowPage) {
        if (noteLinks.get(page.index) != null) return
        val found = HashMap<Int, LinkedNote>()
        try {
            val links = mu.links(page.index).mapNotNull { l ->
                val to = l.page ?: return@mapNotNull null
                LinkTo(l.box.x0, l.box.y0, l.box.x1, l.box.y1, to, l.y)
            }
            for (m in NoteLinks.marks(page, links).take(MAX_NOTES)) {
                val target = notePage(m.link.page) ?: continue
                val note = NoteLinks.note(m.mark, target, m.link.y, printed) ?: continue
                for (c in m.letters) found[c] = note
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // no notes found: the marks are left out, as before
        }
        noteLinks.put(page.index, found)
    }

    private suspend fun notePage(index: Int): FlowPage? {
        if (index < 0 || index >= mu.pageCount()) return null
        notePages.get(index)?.let { return it }
        return mu.flowPage(index).also { notePages.put(index, it) }
    }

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

    private companion object {
        /** The most notes looked for on a page: an index or contents page links to many pages, and none is a note. */
        const val MAX_NOTES = 40
    }
}
