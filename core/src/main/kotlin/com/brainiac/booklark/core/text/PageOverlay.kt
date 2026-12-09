package com.brainiac.booklark.core.text

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A paragraph of a fixed page (a PDF's, a scan's or a comic's) to be drawn over with its translation: where it stands
 * on the page, in points from its top left, the words to translate, and how its type is set, so that the translation
 * can be set alike in the same place.
 */
class OverlayBlock(
    val x0: Float, val y0: Float, val x1: Float, val y1: Float,
    /** Its words as one paragraph: the lines joined, words broken over a line's end mended. */
    val text: String,
    /** What is translated: [text], or [text] in sentence case when it is set in capitals. */
    val source: String,
    /** Set in capitals (as comics are lettered): its translation is put in capitals too. */
    val capitals: Boolean,
    /** The letters' usual size and the distance from one line to the next, in points. */
    val size: Float,
    val leading: Float,
    val lines: Int,
    val align: FlowAlign,
    val bold: Boolean,
    val italic: Boolean,
    /** Whether its letters have serifs; null when that isn't known (text recognised on a picture). */
    val serif: Boolean?,
) {
    val width get() = x1 - x0
    val height get() = y1 - y0

    /** Whether the point ([x], [y]) is on the block, give or take [slack] points. */
    fun covers(x: Float, y: Float, slack: Float = 0f) = x >= x0 - slack && x <= x1 + slack && y >= y0 - slack && y <= y1 + slack

    override fun toString() = "OverlayBlock($text)"
}

/**
 * Translations drawn over fixed pages: which of a page's text is drawn over, and how (the type's size fitted to the
 * room, the colours of the paper and the ink taken from the page as it is drawn).
 */
object PageOverlay {
    /**
     * [page]'s paragraphs to draw over, in its order: lines of one size standing together. Another column, a jump in
     * size or a gap between lines starts another; turned lines are left out, and so are blocks without letters (page
     * numbers, figures' numbers), which stay as they are.
     */
    fun blocks(page: FlowPage): List<OverlayBlock> {
        val out = ArrayList<OverlayBlock>()
        for (b in page.blocks) {
            if (b !is FlowBlock.Text) continue
            val lines = b.lines.filter { it.horizontal && it.text.any(Char::isLetterOrDigit) }
            var group = ArrayList<FlowLine>()
            for (l in lines) {
                val prev = group.lastOrNull()
                if (prev != null && apart(prev, l)) {
                    block(group, b.align, page.width)?.let(out::add)
                    group = ArrayList()
                }
                group += l
            }
            if (group.isNotEmpty()) block(group, b.align, page.width)?.let(out::add)
        }
        return out
    }

    /**
     * [page] as it is heard while its translation is drawn over it: each of its paragraphs ([blocks]) as its translation
     * in [translated] where it has one (in sentence case, when it is set in capitals), else as it is, its letters laid
     * over the paragraph's box row by row so that where the voice is on the page is known. Its pictures are kept.
     * With [both], each paragraph is heard as it is, then in its translation.
     */
    fun spoken(page: FlowPage, translated: Map<OverlayBlock, String>, both: Boolean = false): FlowPage {
        val text = PageTextBuilder()
        val out = ArrayList<FlowBlock>()
        for (b in blocks(page)) {
            val t = translated.entries.firstOrNull { (k, _) -> k.x0 == b.x0 && k.y0 == b.y0 && k.x1 == b.x1 && k.text == b.text }?.value
                ?.let { if (b.capitals) sentenceCase(it) else it }
            val heard = if (both && t != null) listOf(if (b.capitals) sentenceCase(b.text) else b.text, t) else listOf(t ?: b.text)
            for (h in heard) spoken(b, h.trim(), text, out)
        }
        out += page.blocks.filterIsInstance<FlowBlock.Picture>()
        return FlowPage(page.index, page.width, page.height, out, text.build())
    }

    /** [said] laid over [b]'s box row by row in [text], and its block added to [out]. */
    private fun spoken(b: OverlayBlock, said: String, text: PageTextBuilder, out: MutableList<FlowBlock>) {
        if (said.isEmpty()) return
        val at = text.length
        // the letters spread over the paragraph's rows, a row broken where a word ends
        val rows = b.lines.coerceAtLeast(1)
        val breaks = ArrayList<Int>()
        for (r in 1 until rows) {
            var i = (said.length.toLong() * r / rows).toInt().coerceAtLeast(breaks.lastOrNull() ?: 0)
            while (i < said.length && !said[i].isWhitespace()) i++
            breaks += i.coerceAtMost(said.length)
        }
        val starts = listOf(0) + breaks
        val ends = breaks + said.length
        val rowHeight = b.height / rows
        for (r in starts.indices) {
            val from = starts[r]
            val to = ends[r]
            val n = (to - from).coerceAtLeast(1)
            val top = b.y0 + r * rowHeight
            for (i in from until to) {
                val k = i - from
                val l = b.x0 + b.width * k / n
                text.char(said[i].code, l, top, b.x0 + b.width * (k + 1) / n, top + rowHeight)
            }
        }
        val line = FlowLine(listOf(FlowSpan(said, b.size, b.y1, bold = b.bold, italic = b.italic, at = at, serif = b.serif)), b.x0, b.y0, b.x1, b.y1)
        out += FlowBlock.Text(listOf(line), b.align)
        text.lineBreak()
    }

    /** Whether [next] begins another paragraph than [prev]'s: another size, another column, or a gap between them. */
    private fun apart(prev: FlowLine, next: FlowLine): Boolean {
        val size = max(prev.size, next.size).coerceAtLeast(1f)
        return abs(prev.size - next.size) > 0.2f * size ||
            next.x0 >= prev.x1 || next.x1 <= prev.x0 ||
            next.y0 - prev.y1 > 0.7f * size ||
            next.baseline <= prev.baseline
    }

    private fun block(lines: List<FlowLine>, given: FlowAlign, pageWidth: Float): OverlayBlock? {
        val text = join(lines.map { it.text })
        if (text.none(Char::isLetter)) return null
        var bold = 0
        var italic = 0
        var serif = 0
        var serifKnown = 0
        var letters = 0
        for (l in lines) for (s in l.spans) {
            val n = s.text.count { !it.isWhitespace() }
            letters += n
            if (s.bold) bold += n
            if (s.italic) italic += n
            s.serif?.let { serifKnown += n; if (it) serif += n }
        }
        val size = lines.map { it.size }.sorted()[lines.size / 2].coerceAtLeast(1f)
        val steps = lines.zipWithNext { a, b -> b.baseline - a.baseline }.filter { it > 0f }.sorted()
        val leading = (if (steps.isEmpty()) size * 1.2f else steps[steps.size / 2]).coerceIn(size * 0.9f, size * 3f)
        val caps = capitals(text)
        return OverlayBlock(
            lines.minOf { it.x0 }, lines.minOf { it.y0 }, lines.maxOf { it.x1 }, lines.maxOf { it.y1 },
            text, if (caps) sentenceCase(text) else text, caps, size, leading, lines.size,
            align(lines, given, pageWidth),
            bold = bold * 2 > letters, italic = italic * 2 > letters,
            serif = if (serifKnown * 2 > letters) serif * 2 > serifKnown else null,
        )
    }

    /**
     * Lines as one paragraph: a word broken over a line's end with a hyphen is joined up again (when the next line goes
     * on in small letters), and lines of Chinese, Japanese or Thai join without a space.
     */
    fun join(lines: List<String>): String {
        val sb = StringBuilder()
        for (raw in lines) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            if (sb.isNotEmpty()) {
                val last = sb.last()
                val first = l.first()
                // a hyphen ending a word: a word broken over the line when it goes on in small letters, else a
                // compound or a range ("Anglo-Saxon", "1990-2000") whose hyphen is kept
                val hyphen = (last == '-' || last == '\u2010') && sb.length >= 2 && sb[sb.length - 2].isLetterOrDigit()
                when {
                    last == '\u00AD' || hyphen && first.isLowerCase() -> sb.setLength(sb.length - 1)
                    hyphen && first.isLetterOrDigit() -> {}
                    unspaced(last) && unspaced(first) -> {}
                    else -> sb.append(' ')
                }
            }
            sb.append(l)
        }
        return sb.toString()
    }

    /** Letters of scripts written without spaces between words. */
    private fun unspaced(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI -> true
        else -> c in "。、，．！？：；（）「」『』"
    }

    /** Whether [text] is set in capitals: almost all of its (at least four) letters with a case are capitals. */
    fun capitals(text: String): Boolean {
        var upper = 0
        var cased = 0
        for (c in text) {
            if (c.isUpperCase()) { upper++; cased++ } else if (c.isLowerCase()) cased++
        }
        return cased >= 4 && upper >= cased * 0.85f
    }

    /** [text] in small letters, with a capital beginning each sentence: how a translator reads capitals best. */
    fun sentenceCase(text: String): String {
        val sb = StringBuilder(text.lowercase(Locale.ROOT))
        var start = true
        for (i in sb.indices) {
            val c = sb[i]
            when {
                start && c.isLetter() -> { sb[i] = c.uppercaseChar(); start = false }
                c == '.' || c == '!' || c == '?' || c == '…' -> start = true
                c.isLetterOrDigit() -> start = false
            }
        }
        return sb.toString()
    }

    /**
     * How [lines] are set: the edges lining up on the left, the right or both (justified, the last line aside), or their
     * middles lining up (centred). A line alone goes by [given] (the PDF's own idea, when it has one), else is taken as
     * centred when it stands in the middle of a page [pageWidth] wide.
     */
    fun align(lines: List<FlowLine>, given: FlowAlign = FlowAlign.UNKNOWN, pageWidth: Float = 0f): FlowAlign {
        if (lines.isEmpty()) return FlowAlign.LEFT
        val size = lines.map { it.size }.sorted()[lines.size / 2].coerceAtLeast(1f)
        val tol = 0.6f * size
        if (lines.size == 1) {
            if (given != FlowAlign.UNKNOWN) return given
            val l = lines[0]
            val middle = (l.x0 + l.x1) / 2
            return if (pageWidth > 0f && abs(middle - pageWidth / 2) < pageWidth * 0.04f && l.x1 - l.x0 < pageWidth * 0.8f) FlowAlign.CENTER
            else FlowAlign.LEFT
        }
        fun spread(v: List<Float>) = if (v.isEmpty()) 0f else v.max() - v.min()
        // (a first line may be indented)
        val lefts = (if (lines.size >= 3) lines.drop(1) else lines).map { it.x0 }
        val rights = lines.map { it.x1 }
        val left = spread(lefts) <= tol
        val justified = lines.size >= 3 && spread(rights.dropLast(1)) <= tol && lines.last().x1 < rights.dropLast(1).max() + tol
        return when {
            left && justified -> FlowAlign.JUSTIFY
            left -> FlowAlign.LEFT
            spread(rights) <= tol -> FlowAlign.RIGHT
            spread(lines.map { (it.x0 + it.x1) / 2 }) <= tol -> FlowAlign.CENTER
            given != FlowAlign.UNKNOWN -> given
            else -> FlowAlign.LEFT
        }
    }

    /**
     * The largest type size, from [size] down to [smallest], at which [fits] says the text fits (to a tenth of a
     * point); [smallest] when not even that does.
     */
    fun fit(size: Float, smallest: Float, fits: (Float) -> Boolean): Float {
        if (fits(size)) return size
        if (smallest >= size || !fits(smallest)) return min(smallest, size)
        var lo = smallest
        var hi = size
        while (hi - lo > 0.1f) {
            val mid = (lo + hi) / 2
            if (fits(mid)) lo = mid else hi = mid
        }
        return lo
    }

    /** The smallest a block of [size]-point type is shrunk to, to make room for a longer translation. */
    fun smallest(size: Float) = min(size, max(size * 0.45f, 4f))

    /** A block's colours: the [paper] around it, which covers it, and its [ink]; [flat] when the paper is one colour. */
    class Colours(val paper: Int, val ink: Int, val flat: Boolean)

    /**
     * The colours of the block in pixels [x0]..[x1] × [y0]..[y1] (ends excluded) of a drawn page ([pixels], ARGB,
     * [width] across): the paper is the commonest colour in a ring [ring] pixels wide around it (the block's own
     * pixels when there is no room around it), the ink the colour of the block's pixels furthest from it. An ink too
     * near the paper to read becomes near-black or near-white.
     */
    fun colours(pixels: IntArray, width: Int, height: Int, x0: Int, y0: Int, x1: Int, y1: Int, ring: Int): Colours {
        val bx0 = x0.coerceIn(0, width)
        val by0 = y0.coerceIn(0, height)
        val bx1 = x1.coerceIn(bx0, width)
        val by1 = y1.coerceIn(by0, height)
        val rx0 = (x0 - ring).coerceIn(0, width)
        val ry0 = (y0 - ring).coerceIn(0, height)
        val rx1 = (x1 + ring).coerceIn(rx0, width)
        val ry1 = (y1 + ring).coerceIn(ry0, height)
        // big blocks are sampled, not read pixel by pixel
        val step = max(1, sqrt((rx1 - rx0).toFloat() * (ry1 - ry0) / 60_000f).toInt())
        val count = IntArray(4096)
        val sums = LongArray(4096 * 3)
        var n = 0
        fun add(p: Int) {
            val q = bin(p)
            count[q]++
            sums[q * 3] += (p shr 16 and 0xFF).toLong()
            sums[q * 3 + 1] += (p shr 8 and 0xFF).toLong()
            sums[q * 3 + 2] += (p and 0xFF).toLong()
            n++
        }
        for (y in ry0 until ry1 step step) for (x in rx0 until rx1 step step) {
            if (x < bx0 || x >= bx1 || y < by0 || y >= by1) add(pixels[y * width + x])
        }
        if (n == 0) {
            // no room around it: the paper is the commonest colour within
            for (yy in by0 until by1 step step) for (xx in bx0 until bx1 step step) add(pixels[yy * width + xx])
        }
        if (n == 0) return Colours(WHITE, NEAR_BLACK, true)
        var mode = 0
        for (q in count.indices) if (count[q] > count[mode]) mode = q
        val c = count[mode].toLong()
        val paper = argb((sums[mode * 3] / c).toInt(), (sums[mode * 3 + 1] / c).toInt(), (sums[mode * 3 + 2] / c).toInt())
        val flat = count[mode] >= n * 0.45f
        // the ink: the block's pixels most unlike the paper
        val pr = paper shr 16 and 0xFF
        val pg = paper shr 8 and 0xFF
        val pb = paper and 0xFF
        var most = 0
        val inner = max(1, sqrt((bx1 - bx0).toFloat() * (by1 - by0) / 60_000f).toInt())
        for (yy in by0 until by1 step inner) for (xx in bx0 until bx1 step inner) {
            val p = pixels[yy * width + xx]
            most = max(most, abs((p shr 16 and 0xFF) - pr) + abs((p shr 8 and 0xFF) - pg) + abs((p and 0xFF) - pb))
        }
        val plain = if (luma(paper) > 128) NEAR_BLACK else NEAR_WHITE
        if (most < 60) return Colours(paper, plain, flat)
        // its hue from the pixels well away from the paper, its strength from the strokes' insides: edges are only
        // partly inked, and a speck alone mustn't set it
        var r = 0L
        var g = 0L
        var b = 0L
        var dSum = 0L
        val far = IntArray(766)
        var k = 0
        for (yy in by0 until by1 step inner) for (xx in bx0 until bx1 step inner) {
            val p = pixels[yy * width + xx]
            val d = abs((p shr 16 and 0xFF) - pr) + abs((p shr 8 and 0xFF) - pg) + abs((p and 0xFF) - pb)
            if (d >= most * 0.5f) {
                r += (p shr 16 and 0xFF) - pr; g += (p shr 8 and 0xFF) - pg; b += (p and 0xFF) - pb
                dSum += d; far[d]++; k++
            }
        }
        var strong = 765
        var seen = 0
        while (strong > 0 && seen + far[strong] <= k / 10) seen += far[strong--]
        val scale = strong.toFloat() * k / dSum
        fun channel(base: Int, sum: Long) = (base + sum.toFloat() / k * scale).roundToInt().coerceIn(0, 255)
        val ink = argb(channel(pr, r), channel(pg, g), channel(pb, b))
        return Colours(paper, if (abs(luma(ink) - luma(paper)) < 70) plain else ink, flat)
    }

    private fun bin(p: Int) = (p shr 20 and 0xF shl 8) or (p shr 12 and 0xF shl 4) or (p shr 4 and 0xF)

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** How light a colour looks, 0..255. */
    fun luma(c: Int) = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000

    private const val WHITE = 0xFFFFFFFF.toInt()
    const val NEAR_BLACK = 0xFF1A1A1A.toInt()
    const val NEAR_WHITE = 0xFFF2F2F2.toInt()
}
