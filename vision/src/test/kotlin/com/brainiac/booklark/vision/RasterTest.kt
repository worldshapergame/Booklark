package com.brainiac.booklark.vision

import org.junit.Test
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RasterTest {
    private fun grey(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun numbered(w: Int, h: Int) = Raster(w, h, IntArray(w * h) { grey(it % 256) })

    @Test
    fun fourQuarterTurnsComeBackRound() {
        val r = numbered(7, 4)
        val once = r.turned(1)
        assertEquals(4, once.width)
        assertEquals(7, once.height)
        // the top left corner goes to the top right
        assertEquals(r[0, 0], once[3, 0])
        assertEquals(r[6, 3], r.turned(2)[0, 0])
        assertEquals(r[6, 0], r.turned(3)[0, 0])
        assertTrue(r.pixels.contentEquals(r.turned(1).turned(1).turned(1).turned(1).pixels))
        assertTrue(r.turned(-1).pixels.contentEquals(r.turned(3).pixels))
    }

    @Test
    fun shrinkingAveragesAndKeepsTheBrightness() {
        val stripes = Raster(8, 2, IntArray(16) { if (it % 2 == 0) grey(0) else grey(200) })
        val half = stripes.scaled(4, 1)
        half.pixels.forEach { assertEquals(100, it and 0xFF) }
        val grown = Raster(2, 1, intArrayOf(grey(0), grey(200))).scaled(4, 1)
        assertEquals(listOf(0, 50, 150, 200), grown.pixels.map { it and 0xFF })
    }

    @Test
    fun warpingAnUprightBoxIsCroppingIt() {
        val r = numbered(20, 10)
        val w = r.warped(Quad.of(Box(5f, 2f, 15f, 8f)), 10, 6)
        val c = r.cropped(5, 2, 10, 6)
        assertTrue(w.pixels.contentEquals(c.pixels), "${w.pixels.map { it and 0xFF }} vs ${c.pixels.map { it and 0xFF }}")
    }

    @Test
    fun luminanceWeighsGreenMost() {
        val r = Raster(3, 1, intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt()))
        assertEquals(listOf(76, 150, 29), r.luminance().toList())
    }

    @Test
    fun placesOnAPageStoodUpAreFoundInThePictureGiven() {
        val w = 5
        val h = 3
        val picture = Raster(w, h, IntArray(w * h) { it })
        for (q in 0 until 4) {
            val turned = picture.turned(q)
            val page = OcrPage(turned.width, turned.height, q, emptyList())
            for (y in 0 until turned.height) for (x in 0 until turned.width) {
                // the middle of each pixel of the page stood up is the middle of the same pixel in the picture
                val p = page.inPicture(Point(x + 0.5f, y + 0.5f))
                assertEquals(turned[x, y], picture[(p.x - 0.5f).roundToInt(), (p.y - 0.5f).roundToInt()], "turned $q at ($x, $y)")
            }
        }
    }
}
