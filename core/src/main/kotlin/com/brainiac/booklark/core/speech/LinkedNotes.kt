package com.brainiac.booklark.core.speech

import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.FlowParagraph
import com.brainiac.booklark.core.text.Reflow
import kotlin.math.abs

/**
 * A link on a page to another place in the book: the box it covers on its page, in points, and the [page] it goes to,
 * at height [y] on it (NaN: the link says only the page).
 */
class LinkTo(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val page: Int, val y: Float)

/**
 * A note reached by a link from its mark (a blue number going to the foot of the page, or to the notes at the end of
 * the chapter or the book): the [mark], and the note's paragraphs, the first of them beginning at [at].
 */
class LinkedNote(val mark: String, val at: Mark, val paragraphs: List<FlowParagraph>) {
    val key get() = "@${at.page}:${at.char}"
}

/** The notes that marks on a book's pages link to. */
fun interface LinkedNotes {
    /** The note that letter [char] of page [page] is (a part of) the mark of, if it is one. */
    fun at(page: Int, char: Int): LinkedNote?

    companion object {
        val NONE = LinkedNotes { _, _ -> null }
    }
}

/** Telling the links of a page that are notes' marks, and finding the notes they go to. */
object NoteLinks {
    /** A link that is a note's mark: the letters of its page it covers (with brackets around them), and the mark. */
    class Found(val letters: IntRange, val mark: String, val link: LinkTo)

    /**
     * The links among [links] (those of [page]) that are notes' marks: covering only a mark's few letters (12, [12], *,
     * †, a), right after a word, and going on in the book. Not a contents page's page numbers (after a space or leader
     * dots), an index's (after a comma and a space), nor the way back from a note to where it is cited.
     */
    fun marks(page: FlowPage, links: List<LinkTo>): List<Found> {
        val t = page.text
        val s = t.text
        val out = ArrayList<Found>()
        for (l in links) {
            if (l.page < page.index || l.page < 0) continue
            var a = -1
            var b = -1
            for (i in s.indices) {
                if (!t.placed(i) || s[i].isWhitespace()) continue
                val x = (t.left(i) + t.right(i)) / 2
                val y = (t.top(i) + t.bottom(i)) / 2
                if (x < l.x0 - SLACK || x > l.x1 + SLACK || y < l.y0 - SLACK || y > l.y1 + SLACK) continue
                if (a < 0) a = i
                b = i
            }
            if (a < 0 || b - a > 6) continue
            // back up the page: not a note, which comes after the text citing it
            if (l.page == page.index && !l.y.isNaN() && l.y < t.top(a)) continue
            if (a > 0 && s[a - 1] == '[' && b + 1 < s.length && s[b + 1] == ']') { a--; b++ }
            val covered = s.substring(a, b + 1)
            val m = MARK.matchEntire(covered) ?: continue
            val bracketed = covered.startsWith("[")
            val before = s.getOrNull(a - 1) ?: continue
            // a small raised mark may be set a little apart from its word
            val word = (a - 1 downTo 0).firstOrNull { !s[it].isWhitespace() }
            val raised = before == ' ' && word != null && t.placed(word) && t.placed(b) &&
                t.bottom(b) - t.top(b) < 0.8f * (t.bottom(word) - t.top(word))
            if (before == '\n' || (before.isWhitespace() && !bracketed && !raised)) continue
            // a contents page's leader dots
            if (before == '.' && s.getOrNull(a - 2) == '.') continue
            if (out.any { it.letters.first == a }) continue
            out += Found(a..b, m.groupValues[1].map { SUPERSCRIPTS[it] ?: it }.joinToString(""), l)
        }
        return out
    }

    /**
     * The note at height [y] of [target], the page a mark links to: the paragraph beginning there (with those going on
     * from it at the foot of the page, for a footnote). A paragraph there beginning with the [mark] is taken first, the
     * one nearest [y] when there are several: a note's own number is surer than the height, which in a reflowed book
     * can leave out the page's top margin. When the link says only the page ([y] NaN), it is the only way. Null when
     * what is there is not a note: a heading.
     */
    fun note(mark: String, target: FlowPage, y: Float, printed: Boolean): LinkedNote? {
        val t = target.text
        val items = Reflow(listOf(target), printed).flow { _, _ -> false }.filterIsInstance<FlowParagraph>()
        // the paragraphs beginning on this page, and where
        val begun = items.indices.mapNotNull { i ->
            first(items[i])?.takeIf { it.page == target.index && t.placed(it.char) }?.let { i to it }
        }
        val numbered = begun.filter { (i, _) -> Narration.leadingMark(items[i])?.first == mark }
        // the paragraph whose first line is at the place linked to, or the nearest below it
        fun nearest(among: List<Pair<Int, Mark>>) =
            among.filter { (_, f) -> t.bottom(f.char) > y }.minByOrNull { (_, f) -> abs(t.top(f.char) - y) }
        val (best, at) = when {
            y.isNaN() -> numbered.firstOrNull()
            numbered.isNotEmpty() -> nearest(numbered) ?: numbered.minBy { (_, f) -> abs(t.top(f.char) - y) }
            else -> nearest(begun)
        } ?: return null
        val p = items[best]
        if (p.kind.heading || p.text.none { it.isLetterOrDigit() }) return null
        val paragraphs = mutableListOf(p)
        if (p.note) {
            // a note going on in paragraphs of its own, with no mark beginning them
            for (q in items.drop(best + 1)) {
                if (!q.note || Narration.leadingMark(q) != null) break
                paragraphs += q
            }
        }
        return LinkedNote(mark, at, paragraphs)
    }

    internal fun first(p: FlowParagraph): Mark? {
        for (r in p.runs) for (i in 0 until r.length) if (r.source(i) >= 0) return Mark(r.page, r.source(i))
        return null
    }

    /** How far a letter may stand outside a link's box and be covered by it, in points. */
    private const val SLACK = 1f
    private val MARK = Regex("\\[?(\\d{1,3}|[¹²³⁴⁵⁶⁷⁸⁹⁰]{1,3}|[*†‡§¶]{1,3}|[a-z])]?")
    private val SUPERSCRIPTS = mapOf('⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4', '⁵' to '5', '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9')
}
