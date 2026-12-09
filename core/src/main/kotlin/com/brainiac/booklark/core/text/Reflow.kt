package com.brainiac.booklark.core.text

import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Turning a book of fixed pages (a PDF) into one flowing text that the reader lays out at any size, like an EPUB.
 * Running heads and page numbers are left out, lines are joined into paragraphs (and words broken over a line or a
 * page joined up again), headings are told by their size, footnotes wait until the paragraph they interrupt has
 * ended, and pictures are kept. What comes in is each page's text as the PDF draws it: blocks of lines of styled
 * letters with their boxes, in reading order.
 */

/**
 * Letters in one style as a page draws them, standing on [baseline] (points from the top of the page); [at] is where
 * they begin in the page's [PageText] (-1 when there is none). [serif] says whether the font has serifs (null: not
 * known, as for text recognised on a picture). [hidden]: drawn invisibly, as the words a scan was read as are laid over
 * its picture ([TextLayer]).
 */
data class FlowSpan(
    val text: String, val size: Float, val baseline: Float,
    val bold: Boolean = false, val italic: Boolean = false, val mono: Boolean = false, val at: Int = -1,
    val serif: Boolean? = null, val hidden: Boolean = false,
)

/** A line of a page and its box, in points from the page's top left. Turned lines (watermarks, margin notes) are left out. */
class FlowLine(val spans: List<FlowSpan>, val x0: Float, val y0: Float, val x1: Float, val y1: Float, val horizontal: Boolean = true) {
    val text: String = spans.joinToString("") { it.text }

    /** The size and baseline most of the line's letters have. */
    val size: Float
    val baseline: Float

    init {
        val weight = HashMap<Pair<Float, Float>, Int>()
        for (s in spans) {
            val n = s.text.count { !it.isWhitespace() }
            if (n > 0) weight.merge(round(s.size) to s.baseline, n, Int::plus)
        }
        val top = weight.maxByOrNull { it.value }?.key
        size = top?.first ?: spans.firstOrNull()?.size ?: 0f
        baseline = top?.second ?: spans.firstOrNull()?.baseline ?: y1
    }

    override fun toString() = "FlowLine($text)"
}

/** How a block's lines are set, as far as the PDF says. */
enum class FlowAlign { UNKNOWN, LEFT, CENTER, RIGHT, JUSTIFY }

sealed interface FlowBlock {
    val x0: Float
    val y0: Float
    val x1: Float
    val y1: Float

    /** Text, about a paragraph's worth, as the PDF's text extraction groups it. */
    class Text(val lines: List<FlowLine>, val align: FlowAlign = FlowAlign.UNKNOWN) : FlowBlock {
        override val x0 = lines.minOfOrNull { it.x0 } ?: 0f
        override val y0 = lines.minOfOrNull { it.y0 } ?: 0f
        override val x1 = lines.maxOfOrNull { it.x1 } ?: 0f
        override val y1 = lines.maxOfOrNull { it.y1 } ?: 0f
    }

    /** A picture, which the caller saves to a file when it is kept; [id] tells the page's pictures apart. */
    data class Picture(val id: Int, override val x0: Float, override val y0: Float, override val x1: Float, override val y1: Float) : FlowBlock
}

/** One page of the book: page [index] (from 0), [width]×[height] points, and its [text] with where each letter is. */
class FlowPage(val index: Int, val width: Float, val height: Float, val blocks: List<FlowBlock>, val text: PageText = PageText.EMPTY)

/** What a paragraph is, by how it is set. */
enum class ParaKind {
    P, H1, H2, H3, H4, SMALL, CODE;

    val heading get() = this == H1 || this == H2 || this == H3 || this == H4
}

/**
 * A run of a paragraph's text in one style, all from page [page]. Each letter knows where it came from in the page's
 * text ([source]), so what is read aloud can be shown on the page. [anchor] marks where a page of the original began.
 */
class FlowRun internal constructor(val page: Int, val bold: Boolean, val italic: Boolean, val sup: Boolean, val br: Boolean = false) {
    private val sb = StringBuilder()
    private var src = IntArray(16)
    var anchor: String? = null
        internal set

    val text: CharSequence get() = sb
    val length get() = sb.length

    /** Where letter [i] is in page [page]'s text, or -1 for a space put in between. */
    fun source(i: Int) = src[i]

    /** Adds [t], which begins at [at] in the page's text (-1: it is put in between, not on the page). */
    internal fun append(t: CharSequence, at: Int) {
        if (sb.length + t.length > src.size) src = src.copyOf(maxOf(src.size * 2, sb.length + t.length))
        for (k in t.indices) {
            src[sb.length] = if (at >= 0) at + k else -1
            sb.append(t[k])
        }
    }

    internal fun trimEnd() { while (sb.isNotEmpty() && sb.last().isWhitespace()) sb.setLength(sb.length - 1) }
    internal fun dropLast() = sb.setLength(sb.length - 1)

    override fun toString() = sb.toString()
}

/** The book's text in reading order: paragraphs (joined over pages) and pictures. */
sealed interface FlowItem

/** A paragraph, heading or note as it is to be read, perhaps begun on one page and ended on another. */
class FlowParagraph(val kind: ParaKind, val runs: List<FlowRun>, val centred: Boolean, val right: Boolean, val note: Boolean) : FlowItem {
    val page get() = runs.first().page
    val lastPage get() = runs.last().page
    val text: String get() = runs.joinToString("") { if (it.br) "\n" else it.text }
    override fun toString() = "FlowParagraph($kind, $text)"
}

/** A picture of page [page], kept with the text; [anchor] marks it as the page's beginning. */
class FlowFigure(val page: Int, val picture: FlowBlock.Picture, val anchor: String?) : FlowItem

/** Sizes are compared to the nearest half point. */
private fun round(size: Float) = (size * 2).roundToInt() / 2f

/** The book reflowed: what is left out, what is kept, and the whole of it written as XHTML by [write]. */
class Reflow(private val pages: List<FlowPage>, printed: Boolean = true) {
    private val furniture: MutableSet<FlowLine> = Collections.newSetFromMap(IdentityHashMap())
    private val numbers: MutableSet<FlowLine> = Collections.newSetFromMap(IdentityHashMap())

    /**
     * Whether the pages are printed pages, with running heads, page numbers and footnotes to find; not those of a
     * book laid out on the fly (an EPUB), whose first and last lines are only text.
     */
    private val printed = printed

    /** The size most of the book's text is set in. */
    val bodySize: Float

    /** Words the book spells with a hyphen inside a line, to keep the hyphen when one is broken over a line. */
    private val hyphenated = HashSet<String>()
    private val words = HashSet<String>()

    /** Letters of text outside the running heads and page numbers. */
    val letters: Int

    /**
     * The book begins its paragraphs with an indent, so a line at the top of a page that isn't indented goes on with
     * the paragraph before, even after a full stop.
     */
    private val indents: Boolean

    init {
        val sizes = HashMap<Float, Int>()
        for (p in pages) for (l in p.lines()) for (s in l.spans) {
            val n = s.text.count { !it.isWhitespace() }
            if (n > 0) sizes.merge(round(s.size), n, Int::plus)
        }
        bodySize = sizes.maxByOrNull { it.value }?.key ?: 10f
        if (printed) findFurniture() else for (p in pages) for (l in p.lines()) if (!l.horizontal) furniture += l
        var n = 0
        for (p in pages) for (l in p.lines()) {
            if (l in furniture) continue
            n += l.text.count { it.isLetterOrDigit() }
            // words inside the line (not at its ends, where a hyphen may only be a break)
            val ws = l.text.trim().split(WHITESPACE)
            for (w in ws.drop(1).dropLast(1)) {
                val word = w.trim { !it.isLetter() }.lowercase()
                if (word.isEmpty()) continue
                if ('-' in word) hyphenated += word else words += word
            }
        }
        letters = n
        var indented = 0
        var flush = 0
        for (p in pages) for (b in p.blocks) {
            if (b !is FlowBlock.Text || b.lines.size < 2 || b.align == FlowAlign.CENTER) continue
            val first = b.lines.first()
            if (first.x0 - b.lines.drop(1).minOf { it.x0 } > first.size * 0.8f) indented++ else flush++
        }
        indents = indented >= 3 && indented >= (indented + flush) * 0.6f
    }

    /** Whether there is text enough to reflow: not a book of scanned pages without any. */
    val hasText: Boolean get() = pages.isNotEmpty() && letters >= 30 * pages.size.coerceAtMost(20)

    /** Whether [line] is a running head, foot or page number, left out of the flow. */
    fun isFurniture(line: FlowLine) = line in furniture

    /** Page [page]'s running heads and feet, left out of the flow: not page numbers or turned lines. */
    fun running(page: FlowPage): List<FlowLine> = page.lines().filter { it in furniture && it !in numbers && it.horizontal }.toList()

    /**
     * The pictures worth keeping, page by page: not specks or ornaments, not a scan lying under its own text, and one
     * picture for pictures laid over each other (a scan's background and its letters, say), since a picture is saved
     * as it shows on the page, with whatever lies over it.
     */
    val pictures: List<Pair<Int, FlowBlock.Picture>> by lazy {
        pages.flatMap { p ->
            val kept = ArrayList<FlowBlock.Picture>()
            for (pic in p.blocks.filterIsInstance<FlowBlock.Picture>().filter { keeps(p, it) }.sortedByDescending { area(it) }) {
                if (kept.none { covered(pic, it) }) kept += pic
            }
            p.blocks.filterIsInstance<FlowBlock.Picture>().filter { it in kept }.map { p.index to it }
        }
    }

    private fun area(pic: FlowBlock.Picture) = (pic.x1 - pic.x0) * (pic.y1 - pic.y0)

    /** Whether most of [pic] lies under (or over) [by]. */
    private fun covered(pic: FlowBlock.Picture, by: FlowBlock.Picture): Boolean {
        val w = minOf(pic.x1, by.x1) - maxOf(pic.x0, by.x0)
        val h = minOf(pic.y1, by.y1) - maxOf(pic.y0, by.y0)
        return w > 0f && h > 0f && w * h >= 0.85f * area(pic)
    }

    private fun keeps(page: FlowPage, pic: FlowBlock.Picture): Boolean {
        val w = pic.x1 - pic.x0
        val h = pic.y1 - pic.y0
        if (w < 36f || h < 36f) return false
        val share = w * h / (page.width * page.height).coerceAtLeast(1f)
        if (share < 0.01f) return false
        val letters = page.lines().sumOf { l -> if (l in furniture) 0 else l.text.count { it.isLetter() } }
        if (share > 0.6f && letters > 150) return false
        // a scan whose words were read and laid over it: the words stand for it, unless they are only a caption
        if (share > 0.5f && letters > 40 && TextLayer.hidden(page)) return false
        return true
    }

    // ---- running heads, feet and page numbers ----

    private fun findFurniture() {
        class Seen(val pages: HashSet<Int> = HashSet(), val lines: MutableList<FlowLine> = ArrayList())
        val seen = HashMap<String, Seen>()
        for (p in pages) {
            for (l in p.lines()) {
                if (!l.horizontal) { furniture += l; continue }
                if (!inMargin(p, l) || l.size > bodySize * 1.3f || l.text.length > 160) continue
                val t = l.text.trim()
                if (t.isEmpty()) continue
                if (isPageNumber(t)) { furniture += l; numbers += l; continue }
                val k = key(t)
                if (k.count { it.isLetter() } < 2) continue
                seen.getOrPut("${round(l.size)}|$k") { Seen() }.also { it.pages += p.index; it.lines += l }
            }
        }
        val few = pages.size <= 8
        for (s in seen.values) {
            if (s.pages.size < 3 && !(few && s.pages.size >= 2)) continue
            // a running head comes back every page or every other page; the same words at the top of each chapter's
            // first page ("Chapter 3") come back only once a chapter
            val near = s.pages.count { p -> (1..2).any { d -> (p - d) in s.pages || (p + d) in s.pages } }
            if (near * 2 >= s.pages.size) furniture += s.lines
        }
    }

    /** In the band along the top or bottom edge where running heads and page numbers go. */
    private fun inMargin(p: FlowPage, l: FlowLine): Boolean {
        val cy = (l.y0 + l.y1) / 2
        return cy < p.height * 0.12f || cy > p.height * 0.88f
    }

    // ---- paragraphs ----

    /** A paragraph's worth of runs of text, with what is known about how it was set. */
    private inner class Para(val page: Int, val lines: List<FlowLine>, val align: FlowAlign, column: Column) {
        val runs = ArrayList<FlowRun>()
        val size: Float
        val kind: ParaKind
        /** It begins with a first-line indent, so it is a paragraph of its own. */
        val indented: Boolean
        var note = false
        var firstOnPage = false
        /** Where it ends so far, as paragraphs broken by a page or column are joined up. */
        var lastPage = page
        var lastLine = lines.last()

        init {
            var weight = 0
            var total = 0f
            var bold = 0
            var mono = 0
            for (l in lines) for (s in l.spans) {
                val n = s.text.count { !it.isWhitespace() }
                if (n == 0 || isSup(s, l)) continue
                weight += n; total += s.size * n
                if (s.bold) bold += n
                if (s.mono) mono += n
            }
            size = if (weight > 0) total / weight else lines.first().size
            val text = lines.joinToString(" ") { it.text.trim() }
            val ratio = size / bodySize
            kind = when {
                weight > 0 && mono >= weight * 0.8f -> ParaKind.CODE
                ratio >= 1.9f && text.length <= 250 -> ParaKind.H1
                ratio >= 1.45f && text.length <= 250 -> ParaKind.H2
                ratio >= 1.18f && text.length <= 250 -> ParaKind.H3
                weight > 0 && bold >= weight * 0.9f && text.length <= 100 && lines.size <= 2 && ratio >= 0.95f &&
                    text.trimEnd().lastOrNull().let { it == null || it !in ".,;:" } -> ParaKind.H4
                ratio <= 0.88f -> ParaKind.SMALL
                else -> ParaKind.P
            }
            val first = lines.first()
            indented = if (lines.size > 1) first.x0 - lines.drop(1).minOf { it.x0 } > first.size * 0.8f
            else first.x0 - column.left > first.size * 0.8f && !column.centred(first)
        }

        val centred = align == FlowAlign.CENTER || (align == FlowAlign.UNKNOWN && lines.size <= 3 && lines.all { column.centred(it) })
        val right = align == FlowAlign.RIGHT || (align == FlowAlign.UNKNOWN && lines.size <= 3 && lines.all { column.flushRight(it) })

        val text get() = runs.joinToString("") { it.text }

        fun done() = FlowParagraph(kind, runs, centred, right, note)
    }

    /** Where the text of a page stands, for telling centred and flush-right lines. */
    private class Column(val left: Float, val right: Float) {
        val width get() = (right - left).coerceAtLeast(1f)
        fun centred(l: FlowLine): Boolean {
            val w = l.x1 - l.x0
            return w < width * 0.85f && abs((l.x0 + l.x1) / 2 - (left + right) / 2) < width * 0.05f && l.x0 - left > width * 0.06f
        }
        fun flushRight(l: FlowLine) = abs(l.x1 - right) < l.size && l.x0 - left > width * 0.3f
    }

    private fun column(p: FlowPage): Column {
        val body = p.lines().filter { it !in furniture && it.horizontal && abs(it.size - bodySize) < bodySize * 0.15f && it.text.length >= 30 }.toList()
        if (body.isEmpty()) return Column(p.width * 0.1f, p.width * 0.9f)
        val xs0 = body.map { it.x0 }.sorted()
        val xs1 = body.map { it.x1 }.sorted()
        return Column(xs0[xs0.size / 10], xs1[xs1.size - 1 - xs1.size / 10])
    }

    /** A small raised letter or number: a footnote mark or an exponent. */
    private fun isSup(s: FlowSpan, l: FlowLine) = s.size < l.size * 0.85f && s.baseline < l.baseline - l.size * 0.15f

    /**
     * The block's lines split into paragraphs: at a first-line indent (or, in a block of hanging indents, a line that
     * comes out further), at a blank line's worth of space, and where a line was broken on purpose before a new
     * sentence (the next line's first word would have fitted on it). Broken on purpose before a lower-case word, it
     * is a line of verse or an address, kept as a line break.
     */
    private fun split(b: FlowBlock.Text, lines: List<FlowLine>, column: Column): List<Pair<List<FlowLine>, Set<Int>>> {
        // each paragraph comes with the lines (by their index in it) that follow a line break kept as one
        if (lines.size <= 1) return listOf(lines to emptySet())
        // the measure: where justified lines end, or for ragged lines (verse) where the page's text ends
        val ends = lines.maxOf { it.x1 }
        val right = if (lines.count { abs(it.x1 - ends) < 1.5f } >= 2) ends else maxOf(ends, column.right)
        // hanging indents (a bibliography, an index): the first line comes out further than the rest
        val rest = lines.drop(1).map { it.x0 }.sorted()
        val hanging = lines.size >= 3 && lines.first().x0 < rest[rest.size / 2] - lines.first().size * 0.8f
        val base = if (hanging) rest[rest.size / 2] else lines.minOf { it.x0 }
        val out = ArrayList<Pair<MutableList<FlowLine>, MutableSet<Int>>>()
        out += mutableListOf(lines[0]) to HashSet()
        for (i in 1 until lines.size) {
            val prev = lines[i - 1]
            val cur = lines[i]
            val em = cur.size.coerceAtLeast(1f)
            if (cur.y0 < prev.y1 - em * 0.5f && cur.x0 >= prev.x1 - 1f) { out.last().first += cur; continue } // same row
            val gap = cur.y0 - prev.y1
            // lines of a program stay together, whatever they end with
            if (prev.spans.all { it.mono } && cur.spans.all { it.mono } && gap <= em * 0.9f) { out.last().first += cur; continue }
            val startsAgain = if (hanging) cur.x0 < base - em * 0.8f else cur.x0 - base > em * 0.8f && cur.x0 - base < em * 8f
            val onPurpose = b.align != FlowAlign.CENTER && fits(cur, prev, right)
            val newSentence = endsSentence(prev.text) || !startsLower(cur.text)
            when {
                gap > em * 0.9f || (startsAgain && b.align != FlowAlign.CENTER) || (onPurpose && newSentence) ->
                    out += mutableListOf(cur) to HashSet()
                b.align == FlowAlign.CENTER || onPurpose -> { out.last().second += out.last().first.size; out.last().first += cur }
                else -> out.last().first += cur
            }
        }
        return out
    }

    /** Whether the first word of [next] would have fitted at the end of [line]: the line was broken on purpose. */
    private fun fits(next: FlowLine, line: FlowLine, right: Float): Boolean {
        val t = next.text.trim()
        if (t.isEmpty()) return false
        val perChar = (next.x1 - next.x0) / next.text.length.coerceAtLeast(1)
        val word = t.takeWhile { !it.isWhitespace() }.length * perChar
        return line.x1 + word + next.size * 0.35f < right - next.size * 0.25f
    }

    private fun endsSentence(t: String) = t.trimEnd().lastOrNull()?.let { it in TERMINAL } ?: false
    private fun startsLower(t: String) = t.trimStart().firstOrNull()?.isLowerCase() ?: false

    /** Lines joined into runs: words broken over a line joined again, small raised letters kept raised. */
    private fun fill(p: Para, breaks: Set<Int>) {
        for ((i, l) in p.lines.withIndex()) {
            if (i > 0) join(p.runs, l.text, br = i in breaks || p.kind == ParaKind.CODE, page = p.page)
            var first = true
            for (s in l.spans) {
                val skip = if (first) s.text.length - s.text.trimStart().length else 0
                if (skip == s.text.length) continue
                first = false
                add(p.runs, p.page, s.text.substring(skip), if (s.at >= 0) s.at + skip else -1, s.bold, s.italic, isSup(s, l))
            }
            p.runs.lastOrNull()?.trimEnd()
        }
    }

    private fun add(runs: MutableList<FlowRun>, page: Int, t: String, at: Int, bold: Boolean, italic: Boolean, sup: Boolean) {
        val last = runs.lastOrNull()
        val run = if (last != null && !last.br && last.page == page && last.bold == bold && last.italic == italic && last.sup == sup) last
        else FlowRun(page, bold, italic, sup).also { runs += it }
        run.append(t, at)
    }

    /**
     * Gets [runs] ready for the text of a following line that begins with [next]: a word broken with a hyphen is
     * joined (unless the book writes it with the hyphen), otherwise a space or, between lines of verse, a line break.
     */
    private fun join(runs: MutableList<FlowRun>, next: CharSequence, br: Boolean, page: Int) {
        val last = runs.lastOrNull { it.length > 0 } ?: return
        last.trimEnd()
        val t = last.text
        val n = next.trimStart()
        if (br) { runs += FlowRun(page, false, false, false, br = true); return }
        val end = t.lastOrNull() ?: return
        val start = n.firstOrNull() ?: return
        if (end == SOFT_HYPHEN) { last.dropLast(); return }
        if ((end == '-' || end == '‐') && t.length >= 2 && t[t.length - 2].isLetter() && start.isLowerCase()) {
            val before = t.subSequence(0, t.length - 1).takeLastWhile { it.isLetter() || it == '-' }.toString().lowercase()
            val after = n.takeWhile { it.isLetter() || it == '-' }.toString().lowercase()
            val keep = "$before-$after" in hyphenated && "$before$after" !in words
            if (!keep) last.dropLast()
            return
        }
        if (isCjk(end) && isCjk(start)) return
        if (last.sup) runs += FlowRun(last.page, last.bold, last.italic, false).also { it.append(" ", -1) } else last.append(" ", -1)
    }

    /** Whether paragraph [next] goes on with [p], which a page or column break interrupted. */
    private fun goesOn(p: Para, next: Para): Boolean {
        if (p.kind != ParaKind.P || next.kind != ParaKind.P || p.note || next.note || p.centred || next.centred || p.right || next.right) return false
        if (abs(next.size - p.size) > p.size * 0.12f) return false
        val text = p.text.trimEnd()
        if (text.isEmpty() || p.runs.last().br) return false
        val end = text.last()
        val broken = (end == '-' || end == SOFT_HYPHEN) && text.length >= 2 && text[text.length - 2].isLetter()
        val first = next.lines.first()
        if (end in TERMINAL && !broken) return indents && next.firstOnPage && !next.indented
        val lower = startsLower(first.text)
        val newColumn = next.page == p.lastPage && first.y0 < p.lastLine.y0 - p.size
        return lower || broken || ((next.firstOnPage || newColumn) && !next.indented)
    }

    // ---- the flow ----

    /**
     * The book's text in reading order: paragraphs joined over pages and columns, with footnotes and pictures after
     * the paragraph they interrupt. Pictures are those worth keeping that [keep] also keeps. The first words (or
     * picture) of each page carry the anchor "p" + the page's index, unless they had to wait for a paragraph.
     */
    fun flow(keep: (page: Int, id: Int) -> Boolean = { _, _ -> true }): List<FlowItem> {
        val items = ArrayList<FlowItem>()
        val kept = pictures.map { (p, pic) -> p to pic.id }.toHashSet()
        var open: Para? = null
        val waiting = ArrayList<FlowItem>()
        fun close() {
            open?.let { items += it.done() }
            open = null
            items += waiting
            waiting.clear()
        }

        for (page in pages) {
            var anchor: String? = "p${page.index}"
            val column = column(page)
            val notesFrom = if (printed) notesFrom(page) else page.blocks.size
            var first = true
            for ((bi, b) in page.blocks.withIndex()) {
                when (b) {
                    is FlowBlock.Picture -> {
                        if ((page.index to b.id) !in kept || !keep(page.index, b.id)) continue
                        // a picture that waits for a paragraph to end would come after the page's text: it can't mark the page's beginning
                        if (open != null) waiting += FlowFigure(page.index, b, null)
                        else { items += FlowFigure(page.index, b, anchor); anchor = null }
                    }
                    is FlowBlock.Text -> {
                        val lines = b.lines.filter { it !in furniture && it.horizontal && it.text.isNotBlank() }
                        if (lines.isEmpty()) continue
                        for ((ls, breaks) in split(b, lines, column)) {
                            val p = Para(page.index, ls, b.align, column)
                            p.note = bi >= notesFrom && p.kind == ParaKind.SMALL
                            p.firstOnPage = first
                            first = false
                            fill(p, breaks)
                            if (p.runs.isEmpty()) continue
                            val o = open
                            if (!(p.note && o != null)) anchor?.let { p.runs.first().anchor = it; anchor = null }
                            when {
                                p.note -> if (o != null) waiting += p.done() else items += p.done()
                                o != null && goesOn(o, p) -> {
                                    join(o.runs, p.runs.first().text, br = false, page = o.runs.last().page)
                                    o.runs += p.runs
                                    o.lastPage = p.page
                                    o.lastLine = p.lines.last()
                                }
                                else -> { close(); open = p }
                            }
                        }
                    }
                }
            }
        }
        close()
        return items
    }

    // ---- writing ----

    /**
     * Writes the book as one XHTML document to [out], with [title]. Pictures are named by [picture] (their file next
     * to the document), or left out when it gives null. Each page's first words (or picture) carry the id "p" + the
     * page's index; the pages that have one are returned, in the document's order.
     */
    fun write(out: Appendable, title: String?, picture: (page: Int, id: Int) -> String?): List<Int> {
        val names = HashMap<Pair<Int, Int>, String>()
        val items = flow { p, id -> picture(p, id)?.also { names[p to id] = it } != null }
        val anchored = ArrayList<Int>()
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>")
        escape(out, title ?: "")
        out.append("</title><style>").append(CSS).append("</style></head><body>\n")
        for (item in items) when (item) {
            is FlowFigure -> {
                val id = item.anchor?.also { anchored += item.page }
                // shown at its size on the page, or narrower to fit
                val width = "%.0f".format(java.util.Locale.ROOT, item.picture.x1 - item.picture.x0)
                out.append("<div class=\"fig\"").append(id?.let { " id=\"$it\"" } ?: "").append("><img src=\"")
                    .append(attr(names.getValue(item.page to item.picture.id))).append("\" style=\"width:").append(width).append("pt\" alt=\"\"/></div>\n")
            }
            is FlowParagraph -> {
                for (r in item.runs) if (r.anchor != null) anchored += r.page
                writePara(out, item)
            }
        }
        out.append("</body></html>\n")
        return anchored
    }

    /** The index of the first of the page's last blocks that are footnotes: small type in the lower half, after the text. */
    private fun notesFrom(p: FlowPage): Int {
        var i = p.blocks.size
        while (i > 0) {
            val b = p.blocks[i - 1] as? FlowBlock.Text ?: break
            val lines = b.lines.filter { it !in furniture }
            if (lines.isEmpty()) { i--; continue }
            if (b.y0 < p.height * 0.5f || lines.maxOf { it.size } > bodySize * 0.88f) break
            i--
        }
        return i
    }

    private fun writePara(out: Appendable, p: FlowParagraph) {
        val (open, close) = when (p.kind) {
            ParaKind.H1 -> "h1" to "h1"
            ParaKind.H2 -> "h2" to "h2"
            ParaKind.H3 -> "h3" to "h3"
            ParaKind.H4 -> "h4" to "h4"
            ParaKind.CODE -> "pre class=\"code\"" to "pre"
            ParaKind.SMALL, ParaKind.P -> when {
                p.centred -> "div class=\"c${if (p.kind == ParaKind.SMALL) " small" else ""}\"" to "div"
                p.right -> "div class=\"r${if (p.kind == ParaKind.SMALL) " small" else ""}\"" to "div"
                p.note -> "p class=\"note\"" to "p"
                p.kind == ParaKind.SMALL -> "p class=\"small\"" to "p"
                else -> "p" to "p"
            }
        }
        out.append('<').append(if (p.kind.heading && p.centred) "$open class=\"c\"" else open).append('>')
        for (r in p.runs) {
            if (r.br) { out.append("<br/>"); continue }
            if (r.length == 0) continue
            if (r.sup) out.append("<sup>")
            if (r.bold && !p.kind.heading) out.append("<b>")
            if (r.italic) out.append("<i>")
            val anchor = r.anchor
            if (anchor != null) {
                // the page's first word carries its id
                val word = r.text.indexOfFirst { it.isWhitespace() }.let { if (it < 0) r.length else it }
                out.append("<span id=\"").append(anchor).append("\">")
                escape(out, r.text.subSequence(0, word))
                out.append("</span>")
                escape(out, r.text.subSequence(word, r.length))
            } else escape(out, r.text)
            if (r.italic) out.append("</i>")
            if (r.bold && !p.kind.heading) out.append("</b>")
            if (r.sup) out.append("</sup>")
        }
        out.append("</").append(close).append(">\n")
    }

    private fun attr(s: String) = buildString { escape(this, s) }

    companion object {
        /** Changes whenever the output does, so books reflowed before are reflowed again. */
        const val VERSION = 3

        private val WHITESPACE = Regex("\\s+")
        private const val SOFT_HYPHEN = '­'
        private const val TERMINAL = ".!?…:;\"”’»)]"

        /** The reflowed book's own styles; the reader's settings come on top. */
        const val CSS = "body{margin:0}" +
            "h1{font-size:1.7em;margin:1.2em 0 0.6em}h2{font-size:1.4em;margin:1em 0 0.5em}h3{font-size:1.18em;margin:0.9em 0 0.4em}" +
            "h4{font-size:1em;margin:0.8em 0 0.3em}.c{text-align:center}div.c,div.r{text-indent:0;margin:0 0 0.4em}" +
            "div.r{text-align:right}.small{font-size:0.88em}p.note{font-size:0.82em}" +
            "pre.code{font-family:monospace;white-space:pre-wrap;font-size:0.86em;margin:0.5em 0}" +
            "div.fig{text-align:center;text-indent:0;margin:0.6em 0}sup{font-size:0.7em;vertical-align:super}"

        private val PAGE_NUMBER = listOf(
            Regex("^[-–—\\[(\\s]*(\\d{1,4}|[ivxlc]{1,8})[-–—\\])\\s]*$", RegexOption.IGNORE_CASE),
            Regex("^(page|p\\.|pg\\.?|seite|pagina|página|strona|стр\\.?)\\s*\\d{1,4}(\\s*(of|/|di|de|von|sur|из|z)\\s*\\d{1,4})?$", RegexOption.IGNORE_CASE),
            Regex("^\\d{1,4}\\s*(/|of)\\s*\\d{1,4}$", RegexOption.IGNORE_CASE),
        )
        private val ROMAN = Regex("^m{0,3}(cm|cd|d?c{0,3})(xc|xl|l?x{0,3})(ix|iv|v?i{0,3})$")

        /** A page number by itself: "12", "– 12 –", "xiv", "Page 3 of 40". */
        fun isPageNumber(text: String): Boolean {
            val t = text.trim()
            if (t.isEmpty()) return false
            if (!PAGE_NUMBER.any { it.matches(t) }) return false
            val word = t.filter { it.isLetter() }.lowercase()
            // a Roman numeral that really is one (not "mix" or "dim")
            return t.any { it.isDigit() } || ROMAN.matches(word) || word.startsWith("p") || word.startsWith("s")
        }

        /**
         * A running head with what changes from page to page smoothed away: numbers and Roman numerals become marks,
         * case and punctuation go. "12   THE SILENT ORCHARD" and "48 The Silent Orchard" are the same.
         */
        fun key(text: String): String = text.lowercase()
            .replace(Regex("\\d+"), "#")
            .split(Regex("[^\\p{L}#]+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { if (ROMAN.matches(it)) "#" else it }

        private fun isCjk(c: Char): Boolean {
            val b = Character.UnicodeScript.of(c.code)
            return b == Character.UnicodeScript.HAN || b == Character.UnicodeScript.HIRAGANA || b == Character.UnicodeScript.KATAKANA
        }

        /** [s] as XML text: markup characters escaped and characters XML can't hold left out. */
        fun escape(out: Appendable, s: CharSequence) {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '&' -> out.append("&amp;")
                    c == '<' -> out.append("&lt;")
                    c == '>' -> out.append("&gt;")
                    c == '"' -> out.append("&quot;")
                    c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> { out.append(c).append(s[i + 1]); i++ }
                    c.isSurrogate() -> {}
                    c < ' ' && c != '\t' && c != '\n' && c != '\r' -> {}
                    c == '￾' || c == '￿' -> {}
                    else -> out.append(c)
                }
                i++
            }
        }
    }
}

/** Every line of the page's text. */
fun FlowPage.lines(): Sequence<FlowLine> = blocks.asSequence().filterIsInstance<FlowBlock.Text>().flatMap { it.lines }
