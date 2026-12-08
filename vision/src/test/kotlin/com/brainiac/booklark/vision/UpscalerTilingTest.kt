package com.brainiac.booklark.vision

import java.util.Random
import java.util.concurrent.CancellationException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Test

/** How [Upscaler] cuts pictures into tiles and puts them back, with plain stand-ins for the models. */
class UpscalerTilingTest {
    /**
     * Each new pixel the average of the old one and its eight neighbours (the edges repeated), plus a little that
     * tells the four new pixels from one old one apart: like a model, it looks around, though only one pixel away.
     */
    private class Blur : TileModel {
        var runs = 0
        override val onGpu = false

        override fun run(argb: IntArray, width: Int, height: Int): IntArray {
            runs++
            val s = Upscaler.SCALE
            val out = IntArray(width * height * s * s)
            for (y in 0 until height) for (x in 0 until width) {
                var r = 0; var g = 0; var b = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val p = argb[(y + dy).coerceIn(0, height - 1) * width + (x + dx).coerceIn(0, width - 1)]
                    r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF
                }
                for (j in 0 until s) for (i in 0 until s) {
                    out[(y * s + j) * width * s + x * s + i] = Raster.argb(r / 9f + i, g / 9f + j, b / 9f)
                }
            }
            return out
        }

        override fun close() {}
    }

    private fun picture(w: Int, h: Int, seed: Long = 1, alpha: (Int, Int) -> Int = { _, _ -> 255 }): Raster {
        val random = Random(seed)
        return Raster(w, h, IntArray(w * h) { (alpha(it % w, it / w) shl 24) or (random.nextInt() and 0xFFFFFF) })
    }

    @Test
    fun tilesPutTogetherAreThePictureMadeWhole() {
        val picture = picture(101, 75)
        val whole = Upscaler(Upscaler.Kind.FAITHFUL, Blur(), tile = 1000).upscale(picture)
        val model = Blur()
        val tiled = Upscaler(Upscaler.Kind.FAITHFUL, model, tile = 32).upscale(picture)
        assertEquals(4 * 3, model.runs, "4 tiles across, 3 down")
        assertEquals(404, tiled.width)
        assertEquals(300, tiled.height)
        assertContentEquals(whole.pixels, tiled.pixels)
    }

    @Test
    fun twiceAsLargeIsFourTimesHalved() {
        val picture = picture(70, 41)
        val four = Upscaler(Upscaler.Kind.FAITHFUL, Blur(), tile = 1000).upscale(picture)
        val two = Upscaler(Upscaler.Kind.FAITHFUL, Blur(), tile = 24).upscale(picture, factor = 2)
        assertEquals(140, two.width)
        assertEquals(82, two.height)
        for (y in 0 until two.height) for (x in 0 until two.width) {
            for (shift in intArrayOf(16, 8, 0)) {
                val sum = (0..1).sumOf { j -> (0..1).sumOf { i -> four[x * 2 + i, y * 2 + j] shr shift and 0xFF } }
                assertEquals((sum + 2) / 4, two[x, y] shr shift and 0xFF, "($x, $y)")
            }
        }
    }

    @Test
    fun transparencyIsMadeLargerApart() {
        // the left half clear, the right half solid: the models see colour only, and the edge between stays smooth
        val picture = picture(40, 20) { x, _ -> if (x < 20) 0 else 255 }
        val big = Upscaler(Upscaler.Kind.SHARP, Blur(), tile = 16).upscale(picture)
        assertEquals(0, big[10, 40] ushr 24)
        assertEquals(255, big[150, 40] ushr 24)
        val across = (70..90).map { big[it, 40] ushr 24 }
        assertTrue(across.zipWithNext().all { (a, b) -> b >= a }, "rising across the edge: $across")
        // an opaque picture stays opaque
        assertTrue(Upscaler(Upscaler.Kind.SHARP, Blur()).upscale(picture(30, 30)).pixels.all { it ushr 24 == 255 })
    }

    @Test
    fun stopsBetweenTilesWhenCancelled() {
        val model = Blur()
        val told = ArrayList<Float>()
        assertFailsWith<CancellationException> {
            Upscaler(Upscaler.Kind.FAITHFUL, model, tile = 16).upscale(picture(64, 64), cancelled = { model.runs == 3 }) { told += it }
        }
        assertEquals(3, model.runs)
        assertEquals(listOf(1 / 16f, 2 / 16f, 3 / 16f), told)
    }

    @Test
    fun onlyTwiceOrFourTimes() {
        val upscaler = Upscaler(Upscaler.Kind.FAITHFUL, Blur())
        assertFailsWith<IllegalArgumentException> { upscaler.upscale(picture(8, 8), factor = 3) }
        assertFailsWith<IllegalArgumentException> { Upscaler(Upscaler.Kind.FAITHFUL, Blur(), tile = 15) }
    }
}
