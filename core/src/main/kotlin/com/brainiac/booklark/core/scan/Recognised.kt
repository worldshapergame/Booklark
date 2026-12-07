package com.brainiac.booklark.core.scan

import com.brainiac.booklark.core.text.FlowAlign
import com.brainiac.booklark.core.text.FlowBlock
import com.brainiac.booklark.core.text.FlowLine
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.FlowSpan
import com.brainiac.booklark.core.text.PageTextBuilder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A line of text recognised on a picture of a page: its words in reading order, placed in the page's points. */
data class RecognisedLine(val words: List<ScannedWord>)

/**
 * Text recognised on a picture of a page made into what reading aloud and reflowing take, as if the page had had the
 * text all along: lines grouped into blocks as they stand together on the page (a blank line, a new column or a
 * change of size starts another), the letters of each word spread evenly along it, so that what the voice is saying
 * can be shown on the picture.
 */
object Recognised {
    /** Page [index], [width]×[height] points, holding [lines] in reading order. */
    fun flowPage(index: Int, width: Float, height: Float, lines: List<RecognisedLine>): FlowPage {
        val placed = lines.filter { l -> l.words.any { it.text.isNotBlank() } }.map(::Placed)
        if (placed.isEmpty()) return FlowPage(index, width, height, emptyList())
        // the size most lines have: lines a little taller or shorter (capitals, descenders) are of it too, so that
        // only real headings and small print stand out
        val usual = placed.map { it.height }.sorted()[placed.size / 2]
        for (p in placed) p.size = (if (p.height in usual * 0.7f..usual * 1.35f) usual else p.height) / LINE_TO_FONT
        val text = PageTextBuilder()
        val blocks = ArrayList<FlowBlock>()
        var block = ArrayList<FlowLine>()
        var prev: Placed? = null
        for (p in placed) {
            val q = prev
            if (q != null && apart(q, p, usual)) {
                blocks += FlowBlock.Text(block, FlowAlign.UNKNOWN)
                block = ArrayList()
                text.lineBreak()
            }
            val at = text.length
            val words = p.line.words.filter { it.text.isNotBlank() }
            for ((i, w) in words.withIndex()) {
                val letters = w.text.trim().codePoints().toArray()
                for ((k, c) in letters.withIndex()) {
                    val a = k.toFloat() / letters.size
                    val b = (k + 1).toFloat() / letters.size
                    box(text, c, along(w, a, 0f), along(w, b, 0f), along(w, b, 1f), along(w, a, 1f))
                }
                if (i < words.size - 1) {
                    // the space between two words covers the gap between them
                    val n = words[i + 1]
                    box(text, ' '.code, w.tr, n.tl, n.bl, w.br)
                }
            }
            val said = words.joinToString(" ") { it.text.trim() }
            block += FlowLine(listOf(FlowSpan(said, p.size, p.baseline, at = at)), p.x0, p.y0, p.x1, p.y1)
            text.lineBreak()
            prev = p
        }
        if (block.isNotEmpty()) blocks += FlowBlock.Text(block, FlowAlign.UNKNOWN)
        return FlowPage(index, width, height, blocks, text.build())
    }

    /** A line's box is about this many times its letters' size (capitals and descenders reach beyond it). */
    private const val LINE_TO_FONT = 1.25f

    private class Placed(val line: RecognisedLine) {
        private val corners = line.words.flatMap { listOf(it.tl, it.tr, it.br, it.bl) }
        val x0 = corners.minOf { it.x }
        val y0 = corners.minOf { it.y }
        val x1 = corners.maxOf { it.x }
        val y1 = corners.maxOf { it.y }
        /** The height of its words across the line, which a slant doesn't add to as it does to the box. */
        val height: Float = line.words.map { (distance(it.tl, it.bl) + distance(it.tr, it.br)) / 2 }.sorted()[line.words.size / 2]
        /** Where the letters stand: a fifth of the way up from the bottom of the words. */
        val baseline: Float = Math.round((y1 - height * 0.2f) * 2) / 2f
        var size = 0f
    }

    /** Whether [b] (after [a] in reading order) begins another block: below a blank line, up in another column, or of another size. */
    private fun apart(a: Placed, b: Placed, usual: Float): Boolean {
        if (b.y0 < a.y0 - usual * 0.5f) return true
        if (b.y0 - a.y1 > usual * 0.9f) return true
        if (min(a.x1, b.x1) - max(a.x0, b.x0) <= 0f) return true
        return abs(a.size - b.size) > 0.2f * max(a.size, b.size)
    }

    /** The place [along] of the way along [w] and [down] of the way down it. */
    private fun along(w: ScannedWord, along: Float, down: Float): Spot {
        val top = Spot(w.tl.x + (w.tr.x - w.tl.x) * along, w.tl.y + (w.tr.y - w.tl.y) * along)
        val bottom = Spot(w.bl.x + (w.br.x - w.bl.x) * along, w.bl.y + (w.br.y - w.bl.y) * along)
        return Spot(top.x + (bottom.x - top.x) * down, top.y + (bottom.y - top.y) * down)
    }

    private fun box(text: PageTextBuilder, c: Int, a: Spot, b: Spot, d: Spot, e: Spot) {
        val l = minOf(a.x, b.x, d.x, e.x)
        val t = minOf(a.y, b.y, d.y, e.y)
        val r = maxOf(a.x, b.x, d.x, e.x)
        val bo = maxOf(a.y, b.y, d.y, e.y)
        text.char(c, l, t, max(r, l), max(bo, t))
    }

    private fun distance(a: Spot, b: Spot) = kotlin.math.hypot(a.x - b.x, a.y - b.y)
}
