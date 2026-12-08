package com.brainiac.booklark.translation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Layout
import com.brainiac.booklark.core.scan.ScannedPage
import com.brainiac.booklark.core.scan.ScannedWord
import com.brainiac.booklark.core.scan.Spot
import com.brainiac.booklark.core.text.FlowBlock
import com.brainiac.booklark.core.text.FlowLine
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.doc.PageBox
import com.brainiac.booklark.ui.reader.OverDrawing
import com.brainiac.booklark.ui.reader.OverPage
import com.brainiac.booklark.ui.reader.SetBlock
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * A fixed page made a page of a translated PDF: the page as drawn, with its translation drawn over it as the reader
 * shows it, and under that, invisibly, the translation's words where they stand (and the words left as they were),
 * so the copy can be searched, its text selected and read aloud.
 */
internal object PrintedCopy {
    /** Pages are drawn about 150 dots an inch, */
    const val PX_PER_PT = 150f / 72f

    /** and at most this many pixels along their longer side (a comic's page is about as many pixels as points). */
    const val MAX_SIDE = 2400

    const val QUALITY = 82

    /** How many pixels a point page [box] is drawn at. */
    fun scale(box: PageBox): Float = min(PX_PER_PT, MAX_SIDE / max(box.width, box.height))

    /**
     * [picture] (the page's [box], drawn white where it has nothing) with [over] drawn on it, made a PDF's page: the
     * picture as a JPEG, the page's size in points, and its words in reading order: [flow] says which paragraph comes
     * where (its points from the box's corner, as [over]'s are).
     */
    fun page(picture: Bitmap, box: PageBox, over: OverPage?, flow: FlowPage?): ScannedPage {
        val k = picture.width / box.width
        val set = over?.let { OverDrawing.set(it, picture, box) }.orEmpty()
        if (set.isNotEmpty()) OverDrawing.draw(Canvas(picture), set, -box.x0 * k, -box.y0 * k, k)
        val words = words(set, flow, over?.dx ?: box.x0, over?.dy ?: box.y0, box, k)
        val jpeg = ByteArrayOutputStream(1 shl 18).also { picture.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        return ScannedPage(jpeg, box.width, box.height, words)
    }

    /**
     * The page's words with their corners in the picture's pixels ([k] a point): in [flow]'s order, each paragraph of
     * [set] in its translation's words where the first of its lines comes, the other lines as they are.
     */
    fun words(set: List<SetBlock>, flow: FlowPage?, dx: Float, dy: Float, box: PageBox, k: Float): List<ScannedWord> {
        val out = ArrayList<ScannedWord>()
        val done = HashSet<SetBlock>()
        for (block in flow?.blocks.orEmpty()) {
            if (block !is FlowBlock.Text) continue
            for (line in block.lines) {
                if (!line.horizontal) continue
                val cx = (line.x0 + line.x1) / 2
                val cy = (line.y0 + line.y1) / 2
                val over = set.firstOrNull { val b = it.block; cx >= b.x0 && cx <= b.x1 && cy >= b.y0 && cy <= b.y1 }
                if (over == null) out += lineWords(line, dx, dy, box, k)
                else if (done.add(over)) out += translated(over, box, k)
            }
        }
        for (b in set) if (b !in done) out += translated(b, box, k)
        return out
    }

    /** [b]'s translation as words, each where it is drawn. */
    fun translated(b: SetBlock, box: PageBox, k: Float): List<ScannedWord> {
        val l = b.layout
        val text = l.text
        val paint = l.paint
        val s = OverDrawing.PX_PER_PT
        fun spot(x: Float, y: Float) = Spot((b.left + x / s - box.x0) * k, (b.top + y / s - box.y0) * k)
        val out = ArrayList<ScannedWord>()
        for (line in 0 until l.lineCount) {
            val start = l.getLineStart(line)
            val end = l.getLineEnd(line)
            val base = l.getLineBaseline(line).toFloat()
            val top = base + paint.ascent()
            val bottom = base + paint.descent()
            val rtl = l.getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT
            var i = start
            while (i < end) {
                while (i < end && text[i].isWhitespace()) i++
                if (i >= end) break
                var j = i
                while (j < end && !text[j].isWhitespace()) j++
                val a = l.getPrimaryHorizontal(i)
                val z = if (j < end) l.getPrimaryHorizontal(j) else if (rtl) l.getLineLeft(line) else l.getLineRight(line)
                var word = text.substring(i, j)
                // a word broken over the line's end is drawn with a hyphen, which the text then has too
                if (j == end && line < l.lineCount - 1 && brokenAt(text, end)) word += "-"
                val x0 = min(a, z)
                val x1 = max(a, z)
                out += ScannedWord(word, spot(x0, top), spot(x1, top), spot(x1, bottom), spot(x0, bottom), spaceAfter = j < end)
                i = j
            }
        }
        return out
    }

    /**
     * Whether a line ending at [at] broke a word: a letter each side, in a script that puts spaces between words
     * (Chinese, Japanese and Thai lines break between any two letters).
     */
    fun brokenAt(text: CharSequence, at: Int): Boolean {
        if (at <= 0 || at >= text.length) return false
        val before = Character.codePointBefore(text, at)
        val after = Character.codePointAt(text, at)
        return Character.isLetter(before) && Character.isLetter(after) && spaced(before) && spaced(after)
    }

    private fun spaced(c: Int) = when (Character.UnicodeScript.of(c)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.THAI, Character.UnicodeScript.LAO, Character.UnicodeScript.KHMER,
        Character.UnicodeScript.MYANMAR, Character.UnicodeScript.TIBETAN -> false
        else -> true
    }

    /** A line left as it was, its words spread along it by their letters (where each letter is isn't kept). */
    fun lineWords(line: FlowLine, dx: Float, dy: Float, box: PageBox, k: Float): List<ScannedWord> {
        val text = line.text
        val total = text.length.coerceAtLeast(1)
        val w = line.x1 - line.x0
        fun spot(x: Float, y: Float) = Spot((x + dx - box.x0) * k, (y + dy - box.y0) * k)
        val out = ArrayList<ScannedWord>()
        var i = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) break
            var j = i
            while (j < text.length && !text[j].isWhitespace()) j++
            val x0 = line.x0 + w * i / total
            val x1 = line.x0 + w * j / total
            out += ScannedWord(text.substring(i, j), spot(x0, line.y0), spot(x1, line.y0), spot(x1, line.y1), spot(x0, line.y1), spaceAfter = j < text.length)
            i = j
        }
        return out
    }
}
