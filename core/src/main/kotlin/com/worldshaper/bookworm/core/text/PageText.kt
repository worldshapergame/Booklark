package com.worldshaper.bookworm.core.text

import kotlin.math.max
import kotlin.math.min

/**
 * A page's text and where each character sits on the page, in points: four numbers per character (left, top, right,
 * bottom). Line and paragraph breaks are '\n' and have no place (NaN).
 */
class PageText(val text: String, private val boxes: FloatArray) {
    init { require(boxes.size == text.length * 4) { "one box per character" } }

    fun placed(i: Int) = !boxes[i * 4].isNaN()

    fun left(i: Int) = boxes[i * 4]
    fun top(i: Int) = boxes[i * 4 + 1]
    fun right(i: Int) = boxes[i * 4 + 2]
    fun bottom(i: Int) = boxes[i * 4 + 3]

    /** The character at ([x], [y]), or the closest one, favouring the line the point is on. Null for an empty page. */
    fun indexAt(x: Float, y: Float): Int? {
        // the nearest line first, then the nearest letter along it
        var lineDy = Float.MAX_VALUE
        for (i in text.indices) if (placed(i)) lineDy = min(lineDy, dy(i, y))
        if (lineDy == Float.MAX_VALUE) return null
        var best = -1
        var bestDx = Float.MAX_VALUE
        for (i in text.indices) {
            if (!placed(i) || dy(i, y) > lineDy + 0.5f) continue
            val dx = max(0f, max(left(i) - x, x - right(i)))
            if (dx < bestDx) { bestDx = dx; best = i }
        }
        return best
    }

    private fun dy(i: Int, y: Float) = max(0f, max(top(i) - y, y - bottom(i)))

    /** Rectangles covering the characters of [range], one per line: `[left, top, right, bottom]`. */
    fun rects(range: IntRange): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        var cur: FloatArray? = null
        for (i in range) {
            if (i !in text.indices) continue
            if (!placed(i)) { cur = null; continue }
            val c = cur
            // a new line when the text jumps back to the left or moves down past the line
            if (c != null && (left(i) < c[2] - (c[3] - c[1]) || top(i) >= c[3] - 0.25f * (c[3] - c[1]))) cur = null
            val r = cur
            if (r == null) {
                cur = floatArrayOf(left(i), top(i), right(i), bottom(i)).also { out += it }
            } else {
                r[0] = min(r[0], left(i)); r[1] = min(r[1], top(i)); r[2] = max(r[2], right(i)); r[3] = max(r[3], bottom(i))
            }
        }
        return out
    }

    companion object {
        val EMPTY = PageText("", FloatArray(0))
    }
}

/** Builds a [PageText] character by character. */
class PageTextBuilder {
    private val sb = StringBuilder()
    private var boxes = FloatArray(1024)

    /** How many characters there are so far: where the next one goes. */
    val length get() = sb.length

    private fun box(l: Float, t: Float, r: Float, b: Float) {
        val n = (sb.length - 1) * 4
        if (n + 4 > boxes.size) boxes = boxes.copyOf(boxes.size * 2)
        boxes[n] = l; boxes[n + 1] = t; boxes[n + 2] = r; boxes[n + 3] = b
    }

    fun char(codePoint: Int, l: Float, t: Float, r: Float, b: Float) {
        for (ch in Character.toChars(codePoint)) { sb.append(ch); box(l, t, r, b) }
    }

    /** The end of a line or a paragraph. */
    fun lineBreak() {
        if (sb.isEmpty() || sb.last() == '\n') return
        sb.append('\n'); box(Float.NaN, Float.NaN, Float.NaN, Float.NaN)
    }

    fun build(): PageText = PageText(sb.toString(), boxes.copyOf(sb.length * 4))
}
