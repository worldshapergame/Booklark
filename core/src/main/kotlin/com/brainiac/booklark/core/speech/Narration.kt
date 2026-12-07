package com.brainiac.booklark.core.speech

import com.brainiac.booklark.core.text.FlowItem
import com.brainiac.booklark.core.text.FlowLine
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.FlowParagraph
import com.brainiac.booklark.core.text.FlowRun
import com.brainiac.booklark.core.text.Reflow

/** How a book's running heads and feet are read (page numbers never are). */
enum class RunningText {
    /** Each the first time it is met, and not again (nor when a heading said it already). */
    ONCE,
    NEVER,
    /** Every time, at the next paragraph. */
    ALWAYS,
}

/** When a footnote is read. */
enum class NoteTime { AFTER_WORD, AFTER_SENTENCE, AFTER_PARAGRAPH, SKIP }

data class NarrationSettings(val running: RunningText = RunningText.ONCE, val notes: NoteTime = NoteTime.AFTER_WORD)

/**
 * What has been said already while listening to a book: running heads, headings and notes, which are said once. Each
 * is kept with where it was said, so listening again from an earlier place ([rewind]) says them again there.
 */
class Heard {
    /** Running heads by their words, with the page they were said on. */
    internal val running = HashMap<String, Int>()
    internal val headings = ArrayList<String>()
    /** Notes by page and mark, with where the sentence citing them ends. */
    internal val notes = HashMap<String, Mark>()
    /** Where the paragraphs of notes said where a link cites them begin, with where that was: not said where they stand. */
    internal val linked = HashMap<Mark, Mark>()
    /** Notes reached by links are being said where they stand, as listening began among them. */
    internal var amongNotes = false
    /** The last page whose running heads have been dealt with. */
    internal var runningUpTo = -1

    /** Forgets what was said from [to] on: speech made ahead of time and never heard, or heard again from there. */
    fun rewind(to: Mark) {
        running.values.removeAll { it >= to.page }
        notes.values.removeAll { it >= to }
        linked.values.removeAll { it >= to }
        amongNotes = false
        runningUpTo = minOf(runningUpTo, to.page - 1)
    }
}

/** What to say for a stretch of the book, and where the next stretch begins (null: the book has been read to its end). */
class Narrated(val utterances: List<Utterance>, val next: Mark?)

/**
 * Reading a book aloud the way a person would. The pages' text is put in reading order by [Reflow]: running heads and
 * page numbers taken out, paragraphs joined over pages, broken words joined again. Then:
 *
 * - page numbers are never read, and a running head only the first time it comes (as [NarrationSettings.running]
 *   says), at the start of the next paragraph rather than in the middle of a sentence;
 * - a footnote mark (a small raised number or sign, ¹²³, [12], * † ‡) counts only when the page has a note that
 *   begins with it, which tells it from an exponent; the mark isn't read, and the note is read right after the word
 *   it follows (or after the sentence or paragraph), once; notes are not read again where they stand on the page;
 * - so are notes that a mark links to ([LinkedNotes]: a blue number going to the end of the chapter or the book), and
 *   those aren't read again where they stand either, unless listening begins among them;
 * - every sentence is said in its own language ([Languages]), and spelt out the way it should be said ([Speakable]).
 */
object Narration {
    /** Milliseconds of silence after a paragraph, a heading, a running head and a note. */
    const val PARAGRAPH_PAUSE = 350
    const val HEADING_PAUSE = 650
    const val RUNNING_PAUSE = 450
    const val NOTE_PAUSE = 300

    /**
     * What to say for [pages] (a stretch of the book, in order), from [from] on. Unless [toEnd] (the stretch ends where the
     * book does), a paragraph that reaches the stretch's last page is left for the next stretch, as it may go on after it.
     * [printed]: pages of a printed book (a PDF), with running heads and footnotes; not those of a book laid out on the fly.
     * [linked]: the notes that marks on the pages link to.
     */
    fun narrate(
        pages: List<FlowPage>, from: Mark, toEnd: Boolean, printed: Boolean,
        settings: NarrationSettings, heard: Heard, languages: Languages, linked: LinkedNotes = LinkedNotes.NONE,
    ): Narrated {
        val last = pages.lastOrNull()?.index ?: return Narrated(emptyList(), if (toEnd) null else from)
        val reflow = Reflow(pages, printed)
        val items = reflow.flow { _, _ -> false }
        val notes = Notes(items)
        val out = Speaker(languages, settings, heard, notes, linked)
        for (item in items) {
            if (item !is FlowParagraph || item.note) continue
            val start = first(item) ?: continue
            val end = last(item) ?: continue
            if (end < from) continue
            if (start in heard.linked) {
                // a note said already where a link cites it: not again here, unless listening began in it (or among them)
                if (!heard.amongNotes && start > from) continue
                heard.amongNotes = true
            } else {
                heard.amongNotes = false
            }
            if (!toEnd && item.lastPage >= last && out.said.isNotEmpty()) return Narrated(out.said, start)
            // the running heads of the pages reached, before the paragraph rather than in the middle of a sentence
            for (page in pages) {
                if (page.index <= heard.runningUpTo || page.index < from.page || page.index > item.page) continue
                if (printed) out.running(page.index, reflow.running(page))
                heard.runningUpTo = page.index
            }
            out.paragraph(item, from)
        }
        return Narrated(out.said, if (toEnd) null else Mark(last + 1, 0))
    }

    private fun first(p: FlowParagraph): Mark? = NoteLinks.first(p)

    /** The mark a note's paragraph begins with ("1 ", "12. ", "[3] ", "¹", "* "), and how many of its letters the mark takes. */
    internal fun leadingMark(p: FlowParagraph): Pair<String, Int>? = Notes.markOf(p)

    private fun last(p: FlowParagraph): Mark? {
        for (r in p.runs.asReversed()) for (i in r.length - 1 downTo 0) if (r.source(i) >= 0) return Mark(r.page, r.source(i))
        return null
    }

    /** A note cited at letter [at] of a paragraph's text. */
    private class Citation(val at: Int, val note: Note)

    /**
     * A footnote: its paragraphs (the first begins with [mark], or may for a [linked] note; a note can go on over the
     * page), known by its [key].
     */
    private class Note(val key: String, val mark: String, val paragraphs: MutableList<FlowParagraph>, val linked: Boolean = false)

    /** The stretch's footnotes, by page and mark. */
    private class Notes(items: List<FlowItem>) {
        private val notes = HashMap<String, Note>()

        init {
            var open: Note? = null
            for (item in items) {
                if (item !is FlowParagraph || !item.note) continue
                val m = markOf(item)
                val o = open
                if (m != null) {
                    open = Note("${item.page}:${m.first}", m.first, mutableListOf(item)).also { notes.putIfAbsent(it.key, it) }
                } else if (o != null && item.page - o.paragraphs.last().lastPage in 0..1) {
                    // a note that goes on: a second paragraph, or the rest of it at the foot of the next page
                    o.paragraphs += item
                }
            }
        }

        fun find(page: Int, mark: String): Note? = notes["$page:$mark"]

        companion object {
            // "1 ", "12. ", "* ", "a) ", "[3] "; a letter only with a stop or bracket after it, or any note beginning "a" would be one
            private val LEADING = Regex("^\\s*(?:(\\d{1,3}|[*†‡§¶]{1,3})(?:[.)]\\s*|\\s+)|([a-z])[.)]\\s*|\\[(\\d{1,3}|[*†‡§¶]{1,3}|[a-z])]\\s*)")

            /** The mark a note begins with, and how many letters of its text the mark takes. */
            fun markOf(p: FlowParagraph): Pair<String, Int>? {
                val r = p.runs.firstOrNull { it.length > 0 } ?: return null
                if (r.sup) {
                    val m = r.text.trim().toString()
                    return if (MARK.matches(m)) m to r.length else null
                }
                val t = r.text
                SUPERSCRIPTS[t.firstOrNull()]?.let { _ ->
                    val n = t.takeWhile { it in SUPERSCRIPTS }.length
                    return t.take(n).map { SUPERSCRIPTS.getValue(it) }.joinToString("") to n
                }
                val m = LEADING.find(t) ?: return null
                return m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] } to m.value.length
            }
        }
    }

    /** Puts what is said together, utterance by utterance. */
    private class Speaker(
        val languages: Languages, val settings: NarrationSettings, val heard: Heard, val notes: Notes, val linked: LinkedNotes,
    ) {
        val said = ArrayList<Utterance>()
        private val linkedNotes = HashMap<String, Note>()

        private fun noteOf(l: LinkedNote) = linkedNotes.getOrPut(l.key) { Note(l.key, l.mark, l.paragraphs.toMutableList(), linked = true) }

        fun running(page: Int, lines: List<FlowLine>) {
            if (settings.running == RunningText.NEVER) return
            for (l in lines) {
                val key = words(l.text)
                if (key.count { it.isLetter() } < 2) continue
                if (settings.running == RunningText.ONCE) {
                    if (key in heard.running || heard.headings.any { contains(it, key) }) continue
                    heard.running[key] = page
                }
                val t = Traced()
                for (s in l.spans) for ((k, c) in s.text.withIndex()) t.add(c, if (s.at >= 0) page else -1, if (s.at >= 0) s.at + k else -1)
                // without the page number that shares its line ("12  THE SILENT ORCHARD")
                val tokens = Regex("\\S+").findAll(t.text).toList()
                var a = 0
                var b = t.length
                tokens.firstOrNull()?.takeIf { tokens.size > 1 && Reflow.isPageNumber(it.value) }?.let { a = it.range.last + 1 }
                tokens.lastOrNull()?.takeIf { tokens.size > 1 && Reflow.isPageNumber(it.value) }?.let { b = it.range.first }
                say(t.slice(a, b), Part.RUNNING, RUNNING_PAUSE)
            }
        }

        fun paragraph(p: FlowParagraph, from: Mark) {
            if (p.kind.heading) {
                heard.headings += words(p.text)
                val t = text(p, cite = false).first
                val end = last(t) ?: return
                if (end < from) return
                say(t.slice(0, t.length), Part.HEADING, HEADING_PAUSE, heading = true)
                return
            }
            val (t, citations) = text(p, cite = settings.notes != NoteTime.SKIP)
            val sentences = Sentences.split(t.text)
            // each mark goes with the sentence it is in, or follows (it may stand after the full stop)
            val bySentence = citations.groupBy { c -> sentences.indexOfLast { it.first < c.at }.coerceAtLeast(0) }
            val later = ArrayList<Note>()
            for ((si, s) in sentences.withIndex()) {
                val lastOne = si == sentences.size - 1
                val cited = bySentence[si].orEmpty()
                val end = (s.first..s.last).lastOrNull { t.charOf(it) >= 0 }?.let { Mark(t.pageOf(it), t.charOf(it)) }
                if (end != null && end < from) continue
                citedAt = end ?: Mark(p.page, 0)
                val pause = if (lastOne) PARAGRAPH_PAUSE else 0
                when (settings.notes) {
                    NoteTime.AFTER_WORD -> {
                        // a note cited inside the sentence comes right after its word; one cited at its end, after it
                        var a = s.first
                        for (c in cited.filter { it.at <= s.last }) {
                            if (c.at > a) { say(t.slice(a, c.at), Part.TEXT, 0); a = c.at }
                            note(c.note)
                        }
                        val after = cited.filter { it.at > s.last }
                        say(t.slice(a, s.last + 1), Part.TEXT, if (after.isEmpty()) pause else 0)
                        after.forEach { note(it.note) }
                        if (after.isNotEmpty() && lastOne) pauseAfterLast(PARAGRAPH_PAUSE)
                    }
                    NoteTime.AFTER_SENTENCE -> {
                        say(t.slice(s.first, s.last + 1), Part.TEXT, if (cited.isEmpty()) pause else 0)
                        cited.forEach { note(it.note) }
                        if (cited.isNotEmpty() && lastOne) pauseAfterLast(PARAGRAPH_PAUSE)
                    }
                    NoteTime.AFTER_PARAGRAPH -> {
                        later += cited.map { it.note }
                        say(t.slice(s.first, s.last + 1), Part.TEXT, pause)
                    }
                    NoteTime.SKIP -> say(t.slice(s.first, s.last + 1), Part.TEXT, pause)
                }
            }
            if (later.isNotEmpty()) { later.forEach { note(it) }; pauseAfterLast(PARAGRAPH_PAUSE) }
        }

        private fun last(t: Traced): Mark? = (t.length - 1 downTo 0).firstOrNull { t.charOf(it) >= 0 }?.let { Mark(t.pageOf(it), t.charOf(it)) }

        /** Where the sentence being said ends: listening again from before there says it again, and the notes it cites. */
        private var citedAt = Mark(0, 0)

        /** A note, said once however often it is cited. */
        private fun note(n: Note) {
            if (n.key in heard.notes) return
            heard.notes[n.key] = citedAt
            if (n.linked) for (p in n.paragraphs) first(p)?.let { heard.linked[it] = citedAt }
            val t = Traced()
            for ((i, p) in n.paragraphs.withIndex()) {
                // the mark beginning the note isn't said; a linked note may begin with something else
                var skip = if (i == 0) Notes.markOf(p)?.takeIf { !n.linked || it.first == n.mark }?.second ?: 0 else 0
                if (t.length > 0) t.add(" ")
                for (r in p.runs) {
                    if (r.br) { t.add(" "); continue }
                    for (k in 0 until r.length) {
                        if (skip > 0) { skip--; continue }
                        // the way back to where the note is cited
                        if (r.text[k] in BACK) continue
                        t.add(r.text[k], r.page, r.source(k))
                    }
                }
            }
            val ss = Sentences.split(t.text)
            for ((i, s) in ss.withIndex()) say(t.slice(s.first, s.last + 1), Part.NOTE, if (i == ss.size - 1) NOTE_PAUSE else 0)
        }

        private fun pauseAfterLast(ms: Int) {
            val u = said.lastOrNull() ?: return
            if (u.pauseAfter < ms) said[said.size - 1] = u.withPause(ms)
        }

        /**
         * The paragraph's text to say, with where each letter is, and the notes its marks cite (by where in the text
         * they go: after the word the mark follows). Marks without a note are left out when they follow a word (an
         * endnote's mark) and read when they follow a number (an exponent).
         */
        fun text(p: FlowParagraph, cite: Boolean): Pair<Traced, List<Citation>> {
            val t = Traced()
            val citations = ArrayList<Citation>()
            fun mark(m: String, page: Int): Boolean {
                val n = notes.find(page, m)
                if (n != null) { if (cite) citations += Citation(t.length, n); return true }
                val before = t.lastOrNull()
                return before != null && !before.isDigit() && !before.isWhitespace() && (m.all { it.isDigit() } || m.all { it in "*†‡§¶" })
            }
            fun link(l: LinkedNote) { if (cite) citations += Citation(t.length, noteOf(l)) }
            for (r in p.runs) {
                if (r.br) { t.add("\n"); continue }
                if (r.sup) {
                    val m = r.text.trim().toString()
                    // a mark linking to its note is cited as it is met, below
                    if (MARK.matches(m) && (notes.find(r.page, m) != null || linkAt(r, 0) == null) && mark(m, r.page)) continue
                }
                plain(r, t, ::mark, ::link)
            }
            return t to citations
        }

        /** The note the letters of [r] from [i] on are a mark linking to (but not one of the page's own notes). */
        private fun linkAt(r: FlowRun, i: Int): LinkedNote? {
            for (k in i until r.length) {
                if (r.text[k].isWhitespace()) continue
                val src = r.source(k)
                val l = if (src >= 0) linked.at(r.page, src) else null
                return l?.takeIf { notes.find(r.page, it.mark) == null }
            }
            return null
        }

        /**
         * Letters of [r] added to [t]; marks in the text itself (¹²³, [12], * after a word) go to [mark] instead, and
         * those linking to their note to [link].
         */
        private fun plain(r: FlowRun, t: Traced, mark: (String, Int) -> Boolean, link: (LinkedNote) -> Unit) {
            val s = r.text
            var i = 0
            while (i < s.length) {
                val c = s[i]
                val l = if (c.isWhitespace()) null else linkAt(r, i)
                if (l != null) {
                    var n = 1
                    while (i + n < s.length && r.source(i + n).let { it >= 0 && linked.at(r.page, it) === l }) n++
                    link(l)
                    i += n
                    continue
                }
                if (c in SUPERSCRIPTS) {
                    val n = s.drop(i).takeWhile { it in SUPERSCRIPTS }.length
                    val m = s.subSequence(i, i + n).map { SUPERSCRIPTS.getValue(it) }.joinToString("")
                    // with a note to go with it, a mark; without, an exponent ("mc²"), said as a number of its own
                    if (notes.find(r.page, m) != null && mark(m, r.page)) { i += n; continue }
                    t.add(" ")
                    for (k in 0 until n) t.add(SUPERSCRIPTS.getValue(s[i + k]), r.page, r.source(i + k))
                    i += n
                    continue
                }
                if (c == '[' && t.length > 0) {
                    val m = BRACKETED.matchAt(s, i)
                    if (m != null && notes.find(r.page, m.groupValues[1]) != null && mark(m.groupValues[1], r.page)) { i += m.value.length; continue }
                }
                if (c in "*†‡" && t.lastOrNull()?.isWhitespace() == false) {
                    val n = s.drop(i).takeWhile { it in "*†‡" }.length
                    val m = s.subSequence(i, i + n).toString()
                    if (notes.find(r.page, m) != null && mark(m, r.page)) { i += n; continue }
                }
                t.add(c, r.page, r.source(i))
                i++
            }
        }

        /** Says [t] as [part], each language by its own voice, then pauses for [pause] ms. */
        fun say(t: Traced, part: Part, pause: Int, heading: Boolean = false) {
            if ((0 until t.length).none { t[it].isLetterOrDigit() }) {
                // nothing to say (a row of stars between sections): only the pause
                if (pause > 0) pauseAfterLast(pause)
                return
            }
            val spoken = Speakable.of(t, heading = heading, titleCase = part == Part.HEADING || part == Part.RUNNING)
            val segments = languages.segments(spoken.text)
            for ((i, seg) in segments.withIndex()) {
                val piece = spoken.slice(seg.start, seg.end)
                if ((0 until piece.length).none { piece[it].isLetterOrDigit() }) continue
                said += piece.utterance(seg.language, part, if (i == segments.size - 1) pause else 0)
            }
        }

        private fun contains(heading: String, key: String) = " $heading ".contains(" $key ")

        /** [text]'s words, to tell whether two are the same: without case, punctuation or numbers. */
        private fun words(text: String) = Reflow.key(text).split(' ').filter { it.isNotEmpty() && it != "#" }.joinToString(" ")
    }

    private val MARK = Regex("\\d{1,3}|[*†‡§¶]{1,3}|[a-z]")
    /** Signs at a note that go back to where it is cited, not said. */
    private const val BACK = "↩↑⤴"
    private val BRACKETED = Regex("\\[(\\d{1,3})]")
    private val SUPERSCRIPTS = mapOf('⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4', '⁵' to '5', '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9')
}
