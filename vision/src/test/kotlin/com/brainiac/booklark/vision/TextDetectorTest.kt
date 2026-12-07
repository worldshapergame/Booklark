package com.brainiac.booklark.vision

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextDetectorTest {
    /** A map of [w]×[h] with the shrunk text areas the model would mark at [boxes]. */
    private fun map(w: Int, h: Int, vararg boxes: IntArray): FloatArray {
        val m = FloatArray(w * h)
        for ((x0, y0, x1, y1) in boxes) for (y in y0..y1) for (x in x0..x1) m[y * w + x] = 0.9f
        return m
    }

    @Test
    fun markedAreasBecomeBoxesGrownBackOut() {
        // two lines, 101×9 and 51×9 pixels of marked centre, in a map of a picture twice the size
        val prob = map(160, 64, intArrayOf(20, 10, 120, 18), intArrayOf(20, 40, 70, 48))
        val boxes = TextDetector.boxes(prob, 160, 64, 320, 128).sortedBy { it.tl.y }
        assertEquals(2, boxes.size)
        // grown on every side by area × 1.4 / perimeter: 100×8 → 5.09; 50×8 → 4.83
        val first = boxes[0].bounds()
        assertEquals((20 - 5.09f) * 2, first.left, 1.5f)
        assertEquals((120 + 5.09f) * 2, first.right, 1.5f)
        assertEquals((10 - 5.09f) * 2, first.top, 1.5f)
        assertEquals((18 + 5.09f) * 2, first.bottom, 1.5f)
        assertEquals((70 + 4.83f) * 2, boxes[1].bounds().right, 1.5f)
    }

    @Test
    fun specksAndFaintAreasAreNotText() {
        val prob = map(100, 50, intArrayOf(10, 10, 11, 11))
        // a wide area the model is only a little sure of
        for (y in 30..40) for (x in 10..90) prob[y * 100 + x] = 0.3f
        assertTrue(TextDetector.boxes(prob, 100, 50, 100, 50).isEmpty())
    }

    @Test
    fun patchesTouchingAtACornerAreOne() {
        val m = FloatArray(16)
        m[0] = 1f; m[5] = 1f; m[15] = 1f
        val patches = Patches.of(m, 4, 4, 0.5f).toList()
        assertEquals(2, patches.size)
        assertEquals(setOf(Point(0f, 0f), Point(1f, 1f)), patches[0].toSet())
    }
}
