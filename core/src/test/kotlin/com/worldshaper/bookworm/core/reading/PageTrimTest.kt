package com.worldshaper.bookworm.core.reading

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class PageTrimTest {
    private val white = 0xFFFFFFFF.toInt()
    private val ink = 0xFF222222.toInt()

    private fun page(w: Int, h: Int, draw: (IntArray) -> Unit) = IntArray(w * h) { white }.also(draw)
    private fun IntArray.fill(w: Int, x0: Int, y0: Int, x1: Int, y1: Int, c: Int = ink) {
        for (y in y0 until y1) for (x in x0 until x1) this[y * w + x] = c
    }

    @Test fun aBlankPageHasNoInk() {
        assertNull(PageTrim.inkBox(page(40, 60) {}, 40, 60))
    }

    @Test fun findsTheTextBlock() {
        val p = page(100, 150) { it.fill(100, 20, 30, 80, 120) }
        assertContentEquals(intArrayOf(20, 30, 80, 120), PageTrim.inkBox(p, 100, 150))
    }

    @Test fun ignoresDustAndScannerEdges() {
        val p = page(100, 150) {
            it.fill(100, 20, 30, 80, 120)
            it[5 * 100 + 5] = ink // a speck
            it.fill(100, 0, 140, 100, 150) // the dark band along the bottom of a scan
            it.fill(100, 96, 0, 100, 150) // and down the right side
        }
        assertContentEquals(intArrayOf(20, 30, 80, 120), PageTrim.inkBox(p, 100, 150))
    }

    @Test fun pictureColourCountsAsInkEvenWhenLight() {
        val sky = 0xFFA8D8F8.toInt()
        val p = page(100, 150) { it.fill(100, 10, 10, 90, 50, sky) }
        assertContentEquals(intArrayOf(10, 10, 90, 50), PageTrim.inkBox(p, 100, 150))
    }
}
