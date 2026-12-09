package com.brainiac.booklark.core.text

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pages whose text is drawn invisibly over a picture of them: the words a scan was read as (an OCR layer, as the
 * Internet Archive's PDFs and scanners' have, and Booklark's own scans). Such a layer usually places every word on its
 * own, at whatever size gives it the width it has in the picture, in a stand-in font (Courier, GlyphLessFont). Read as
 * it is, a word much smaller than the one before it seems a long way off, so MuPDF takes the words of one line for
 * several lines; it ends paragraphs where a line's first letter happens to be small; and the stand-in font looks like a
 * typewriter's. [rebuild] puts the words back into the lines and paragraphs they were read from, at one size a line.
 */
object TextLayer {
    /** Whether most of [page]'s letters are drawn invisibly. */
    fun hidden(page: FlowPage): Boolean {
        var hidden = 0
        var all = 0
        for (l in page.lines()) for (s in l.spans) {
            val n = s.text.count { it.isLetterOrDigit() }
            all += n
            if (s.hidden) hidden += n
        }
        return hidden > 0 && hidden >= all * 0.6f
    }

    /**
     * [page] with its invisible text as lines (the words standing side by side on the page) in blocks of a paragraph
     * each (rows of one size, one under the next; a first-line indent, a blank line, a change of size or column
     * begins another), each line at one size and on one baseline. Sizes are made those of the type in the picture,
     * which the distance from one line to the next tells. Pictures of the whole page, which the words lie over, come
     * first. A page that is mostly visible text is left as it is.
     */
    fun rebuild(page: FlowPage): FlowPage {
        if (!hidden(page)) return page
        val pooled = ArrayList<FlowLine>()
        val out = ArrayList<FlowBlock>()
        var at = -1
        for (b in page.blocks) {
            if (b !is FlowBlock.Text || b.lines.none(::isHidden)) { out += b; continue }
            if (at < 0) at = out.size
            for (l in b.lines) if (isHidden(l)) pooled += l else out += FlowBlock.Text(listOf(l), b.align)
        }
        val blocks = blocks(rows(pooled))
        out.addAll(at.coerceIn(0, out.size), blocks)
        // the pictures of the whole page that the words lie over come first, wherever the page draws them
        val (under, rest) = out.partition { it is FlowBlock.Picture && (it.x1 - it.x0) * (it.y1 - it.y0) >= page.width * page.height * 0.5f }
        return FlowPage(page.index, page.width, page.height, under + rest, page.text)
    }

    private fun isHidden(l: FlowLine) = l.horizontal && l.spans.any { it.hidden && it.text.isNotBlank() }

    /**
     * A piece of a line as MuPDF gives it: a word or a few, with the size and baseline most of its letters have. In a
     * stand-in font whose letters are all as wide (Courier: 0.6 of its size), a word's size says how wide it is in the
     * picture; the type's own size is that width over how wide its letters are in a book's type (so a word in capitals,
     * which are wide, isn't taken for larger type, nor "ill" for smaller).
     */
    private class Piece(val line: FlowLine) {
        val letters = line.spans.sumOf { s -> s.text.count { !it.isWhitespace() } }
        val size = median(line.spans.map { typeSize(it) to weight(it) })
        val baseline = median(line.spans.map { it.baseline to weight(it) })
    }

    private fun typeSize(s: FlowSpan): Float {
        if (!s.mono) return s.size
        var n = 0
        var widths = 0
        for (c in s.text) if (!c.isWhitespace()) { n++; widths += width(c) }
        return if (widths == 0) s.size else s.size * 600f * n / widths
    }

    /** How wide [c] is in a book's type, in thousandths of its size (Times' widths, other letters like their kind). */
    private fun width(c: Char): Int = when {
        c in ' '..'~' -> WIDTHS[c - ' ']
        c.isLetter() -> java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD).first().let { b ->
            if (b in ' '..'~') WIDTHS[b - ' '] else if (c.isUpperCase()) 680 else if (c.isLowerCase()) 470 else 1000
        }
        else -> 500
    }

    private val WIDTHS = intArrayOf(
        250, 333, 408, 500, 500, 833, 778, 333, 333, 333, 500, 564, 250, 333, 250, 278, // space to /
        500, 500, 500, 500, 500, 500, 500, 500, 500, 500, 278, 278, 564, 564, 564, 444, // 0 to ?
        921, 722, 667, 667, 722, 611, 556, 722, 722, 333, 389, 722, 611, 889, 722, 722, // @ to O
        556, 722, 667, 556, 611, 722, 722, 944, 722, 722, 611, 333, 278, 333, 469, 500, // P to _
        333, 444, 500, 444, 500, 444, 333, 500, 500, 278, 278, 500, 278, 778, 500, 500, // ` to o
        500, 500, 333, 389, 278, 500, 500, 722, 500, 500, 444, 480, 200, 480, 541, // p to ~
    )

    /** A line of the page: pieces standing side by side. */
    private class Row(first: Piece) {
        val pieces = arrayListOf(first)
        var x0 = first.line.x0
        var y0 = first.line.y0
        var x1 = first.line.x1
        var y1 = first.line.y1
        var size = first.size
        var baseline = first.baseline
        val letters get() = pieces.sumOf { it.letters }
        val text get() = pieces.joinToString(" ") { it.line.text.trim() }

        fun add(p: Piece, level: Boolean = true) {
            pieces += p
            x0 = min(x0, p.line.x0); x1 = max(x1, p.line.x1)
            if (!level) return
            y0 = min(y0, p.line.y0); y1 = max(y1, p.line.y1)
            size = median(pieces.map { it.size to it.letters.coerceAtLeast(1) })
            baseline = median(pieces.map { it.baseline to it.letters.coerceAtLeast(1) })
        }

        val lettered get() = pieces.any { p -> p.line.text.any { it.isLetterOrDigit() } }

        /** Whether [p] stands on this line, to the right of what it has so far and not a column away. */
        fun takes(p: Piece): Boolean {
            val s = max(size, p.size).coerceAtLeast(1f)
            val overlap = min(y1, p.line.y1) - max(y0, p.line.y0)
            val level = overlap >= 0.5f * min(y1 - y0, p.line.y1 - p.line.y0) || abs(p.baseline - baseline) <= 0.3f * s
            val gap = p.line.x0 - x1
            return level && gap >= -0.5f * s && gap <= 2.2f * s
        }
    }

    /** The pieces put together into lines, in the order the page gives them. */
    private fun rows(pieces: List<FlowLine>): List<Row> {
        val rows = ArrayList<Row>()
        for (l in pieces) {
            if (l.text.isBlank()) continue
            val p = Piece(l)
            // (a piece may come a little out of order: a stop drawn after the next word)
            val row = (rows.size - 1 downTo maxOf(0, rows.size - 3)).firstNotNullOfOrNull { i -> rows[i].takeIf { it.takes(p) } }
            if (row != null) row.add(p) else rows += Row(p)
        }
        return rows
    }

    private fun blocks(all: List<Row>): List<FlowBlock.Text> {
        if (all.isEmpty()) return emptyList()
        // the size most of the page's text has, and how far apart its lines are
        val body = median(all.filter { it.letters >= 3 }.ifEmpty { all }.map { it.size to it.letters.coerceAtLeast(1) }).coerceAtLeast(1f)
        // a stop or a quote mark placed far above or below the text (as some layers place semicolons, at the top of
        // the page) goes back to the end of the line before it when it stands right after it, or is left out
        val words = all.filter { it.lettered }
        val top = words.minOfOrNull { it.y0 } ?: 0f
        val bottom = words.maxOfOrNull { it.y1 } ?: 0f
        val rows = ArrayList<Row>()
        for (r in all) {
            if (r.lettered || r.y1 >= top - body * 1.5f && r.y0 <= bottom + body * 1.5f) { rows += r; continue }
            val before = rows.lastOrNull() ?: continue
            if (r.x0 >= before.x1 - body * 0.5f && r.x0 <= before.x1 + body * 2f) r.pieces.forEach { before.add(it, level = false) }
        }
        val steps = rows.zipWithNext { a, b -> b.baseline - a.baseline to (min(a.x1, b.x1) > max(a.x0, b.x0)) }
            .filter { (d, side) -> side && d > body * 0.6f && d < body * 2.5f }.map { it.first }.sorted()
        val pitch = if (steps.size >= 2) steps[steps.size / 2] else body * 1.2f
        // the stand-in font's sizes only give words their widths; the type in the picture is about a line's distance
        // from the next less its leading
        val scale = if (steps.size >= 2) (pitch / 1.2f / body).coerceIn(0.6f, 1.6f) else 1f

        // where the page's text stands, to tell centred lines (headings, titles) from the paragraphs' lines
        val xs0 = rows.filter { it.lettered }.map { it.x0 }.sorted()
        val xs1 = rows.filter { it.lettered }.map { it.x1 }.sorted()
        val column = if (xs0.isEmpty()) 0f..0f else xs0[xs0.size / 10]..xs1[xs1.size - 1 - xs1.size / 10]
        val groups = ArrayList<MutableList<Row>>()
        for (r in rows) {
            val g = groups.lastOrNull()
            if (g != null && together(g, r, body, pitch, column)) g += r else groups += mutableListOf(r)
        }
        val bodySize = body * scale
        val middle = (column.start + column.endInclusive) / 2
        return groups.map { g ->
            // a heading's lines stand about the middle, one of them at least short of both edges
            val align = if (g.all { abs((it.x0 + it.x1) / 2 - middle) < body * 1.2f } && g.any { centred(it, body, column) }) FlowAlign.CENTER
            else FlowAlign.UNKNOWN
            var size = median(g.map { it.size to it.letters.coerceAtLeast(1) }) * scale
            // lines one under another say their type's size best by how far apart they are (notes are set closer)
            val own = g.zipWithNext { a, b -> b.baseline - a.baseline }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] / 1.2f }
            if (g.size >= 3 && own > size * 0.7f && own < size * 1.4f) size = own
            if (abs(size - bodySize) <= bodySize * 0.1f) size = bodySize
            FlowBlock.Text(g.map { line(it, size) }, align)
        }
    }

    /** Whether row [r] goes on the paragraph [g] has so far, on a page whose text stands in [column]. */
    private fun together(g: List<Row>, r: Row, body: Float, pitch: Float, column: ClosedFloatingPointRange<Float>): Boolean {
        val last = g.last()
        val left = g.minOf { it.x0 }
        val right = g.maxOf { it.x1 }
        if (r.x0 >= right || r.x1 <= left) return false
        val step = r.baseline - last.baseline
        if (step <= pitch * 0.4f || step > pitch * 1.5f) return false
        if (abs(r.size - last.size) > 0.18f * max(r.size, last.size)) return false
        // a heading over two lines stays together; centred lines (a heading, a title) stay together, and apart from
        // the text before and after them
        if (r.size > body * 1.12f && last.size > body * 1.12f) return true
        val c = centred(r, body, column)
        if (c != centred(last, body, column)) return false
        if (c) return true
        // a first-line indent begins a paragraph (the first line of this one may have been indented itself)
        val margin = if (g.size >= 2) g.drop(1).minOf { it.x0 } else g[0].x0
        val indent = r.x0 - margin
        return !(indent > body * 0.8f && indent < body * 8f)
    }

    /** Whether [x] stands in the middle of [column], short of both its edges. */
    private fun centred(x: Row, body: Float, column: ClosedFloatingPointRange<Float>) =
        x.x0 - column.start > body * 1.5f && column.endInclusive - x.x1 > body * 1.5f &&
            abs((x.x0 + x.x1) / 2 - (column.start + column.endInclusive) / 2) < body * 1.2f

    /** Row [r] as a line at [size], its spans on one baseline and its box that of type that size. */
    private fun line(r: Row, size: Float): FlowLine {
        val spans = ArrayList<FlowSpan>()
        for ((i, p) in r.pieces.withIndex()) {
            if (i > 0 && spans.lastOrNull()?.text?.lastOrNull()?.isWhitespace() != true && p.line.text.firstOrNull()?.isWhitespace() != true) {
                spans += FlowSpan(" ", size, r.baseline, hidden = true)
            }
            for (s in p.line.spans) spans += FlowSpan(s.text, size, r.baseline, at = s.at, hidden = s.hidden)
        }
        return FlowLine(spans, r.x0, r.baseline - size * 0.78f, r.x1, r.baseline + size * 0.24f)
    }

    private fun weight(s: FlowSpan) = s.text.count { !it.isWhitespace() }

    /** The value at the middle of [values] counted by their weights. */
    private fun median(values: List<Pair<Float, Int>>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sortedBy { it.first }
        val total = sorted.sumOf { it.second }
        if (total <= 0) return sorted[sorted.size / 2].first
        var seen = 0
        for ((v, w) in sorted) {
            seen += w
            if (seen * 2 >= total) return v
        }
        return sorted.last().first
    }
}
