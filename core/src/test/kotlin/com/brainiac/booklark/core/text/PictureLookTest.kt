package com.brainiac.booklark.core.text

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PictureLookTest {
    private val w = 300
    private val h = 400

    /** Yellowed paper, a little uneven, speckled with dust. */
    private fun paper(rnd: Random) = IntArray(w * h) {
        val v = 226 + rnd.nextInt(-6, 7)
        val dust = rnd.nextInt(5000) == 0
        if (dust) argb(90, 85, 70) else argb(v, v - 4, v - 22)
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun aBlankLeafIsNothingButPaper() {
        assertTrue(PictureLook.blank(paper(Random(1))))
    }

    @Test fun aFewLinesOfTypeAreSomething() {
        val px = paper(Random(2))
        // a caption: two lines of dark letters, a small part of the page
        for (line in 0 until 2) for (y in 300 + line * 14 until 308 + line * 14) for (x in 60 until 240) if ((x / 3) % 2 == 0) px[y * w + x] = argb(30, 28, 25)
        assertFalse(PictureLook.blank(px))
    }

    @Test fun aPaleDrawingIsSomething() {
        val px = paper(Random(3))
        for (y in 80 until 260) for (x in 50 until 250) if ((x + y) % 9 < 3) px[y * w + x] = argb(150, 140, 120)
        assertFalse(PictureLook.blank(px))
    }
}
