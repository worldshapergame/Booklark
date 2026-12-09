package com.brainiac.booklark.core.reading

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class PageCleanTest {
    private val w = 240
    private val h = 160

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    private fun r(c: Int) = c shr 16 and 0xFF
    private fun g(c: Int) = c shr 8 and 0xFF
    private fun b(c: Int) = c and 0xFF
    private fun luma(c: Int) = (r(c) * 299 + g(c) * 587 + b(c) * 114) / 1000

    /**
     * A scanned page: yellowed, uneven paper, and grey type (strokes two pixels wide, their edges soft as a scanner
     * leaves them) in rows.
     */
    private fun scan(): IntArray {
        val rnd = Random(5)
        val px = IntArray(w * h) { val n = rnd.nextInt(-5, 6); argb(232 + n, 221 + n, 186 + n) }
        for (row in 0 until 6) {
            val y0 = 20 + row * 22
            for (x in 20 until 220) {
                if ((x / 6) % 3 == 2) continue
                // a vertical stroke every few pixels, soft at its sides
                val inStroke = x % 6
                val ink = when (inStroke) { 1, 2 -> 1f; 0, 3 -> 0.5f; else -> 0f }
                if (ink == 0f) continue
                for (y in y0 until y0 + 12) {
                    val c = px[y * w + x]
                    fun mix(v: Int) = (v + (80 - v) * ink).toInt()
                    px[y * w + x] = argb(mix(r(c)), mix(g(c)), mix(b(c)))
                }
            }
        }
        return px
    }

    @Test fun thePaperComesOutWhite() {
        val px = scan()
        PageClean.apply(px, w, h)
        // a corner of bare paper
        for (y in 0 until 10) for (x in 0 until 10) {
            val c = px[y * w + x]
            assertTrue(r(c) >= 245 && g(c) >= 245 && b(c) >= 240, "paper ${r(c)},${g(c)},${b(c)}")
        }
    }

    @Test fun theTypeComesOutDarkAndItsEdgesSharper() {
        val before = scan()
        val px = before.copyOf()
        PageClean.apply(px, w, h)
        // the middle of a stroke: near black
        val mid = px[25 * w + 26]
        assertTrue(luma(mid) < 40, "stroke ${luma(mid)} (was ${luma(before[25 * w + 26])})")
        // the step from paper to stroke is steeper than it was
        fun step(a: IntArray) = abs(luma(a[25 * w + 24]) - luma(a[25 * w + 23]))
        assertTrue(step(px) > step(before), "edge ${step(px)} against ${step(before)}")
    }

    @Test fun aBlankLeafIsLeftAsItIs() {
        val rnd = Random(9)
        val px = IntArray(w * h) { val n = rnd.nextInt(-4, 5); argb(230 + n, 220 + n, 190 + n) }
        val before = px.copyOf()
        PageClean.apply(px, w, h)
        assertContentEquals(before, px)
    }

    @Test fun theTonesAreThePaper_sAndTheType_s() {
        val t = PageClean.tones(scan())
        assertTrue(abs(t.paperR - 232) <= 3 && abs(t.paperB - 186) <= 3, "paper ${t.paperR},${t.paperG},${t.paperB}")
        assertTrue(t.ink < 100, "ink ${t.ink}")
        assertTrue(t.hasInk)
    }
}
