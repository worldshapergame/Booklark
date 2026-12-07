package com.brainiac.booklark.vision

import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals

class ReadingOrderTest {
    private fun line(x: Float, y: Float, w: Float, h: Float = 30f) = Quad.of(Box(x, y, x + w, y + h))

    @Test
    fun aColumnIsReadDown() {
        val lines = (0 until 6).map { line(100f, 100f + it * 45f, if (it == 5) 300f else 900f) }.shuffled(java.util.Random(1))
        val order = ReadingOrder.of(lines)
        assertEquals(lines.sortedBy { it.tl.y }, order.map { lines[it] })
    }

    @Test
    fun columnsAreReadOneAfterTheOther() {
        val title = line(300f, 50f, 500f, 50f)
        val left = (0 until 8).map { line(100f, 150f + it * 45f, 450f) }
        val right = (0 until 8).map { line(620f, 150f + it * 45f, 450f) }
        // a footnote across both columns
        val foot = line(100f, 600f, 970f)
        val all = listOf(title) + left + right + foot
        val order = ReadingOrder.of(all.shuffled(java.util.Random(2)).also { shuffled ->
            assertEquals(all, ReadingOrder.of(shuffled).map { shuffled[it] })
        })
        assertEquals(all.size, order.size)
    }

    @Test
    fun columnsWhoseLinesDontLineUpAreStillColumns() {
        val left = (0 until 8).map { line(100f, 150f + it * 45f, 450f) }
        val right = (0 until 7).map { line(620f, 170f + it * 51f, 450f) }
        val all = left + right
        val shuffled = all.shuffled(java.util.Random(3))
        assertEquals(all, ReadingOrder.of(shuffled).map { shuffled[it] })
    }

    @Test
    fun aRowWithAPageNumberIsReadAlong() {
        val head = line(100f, 50f, 300f)
        val number = line(1000f, 50f, 40f)
        val body = (0 until 4).map { line(100f, 120f + it * 45f, 940f) }
        val all = listOf(head, number) + body
        val shuffled = all.reversed()
        assertEquals(all, ReadingOrder.of(shuffled).map { shuffled[it] })
    }

    @Test
    fun aRightAlignedLineBeforeALeftAlignedOneStaysBeforeIt() {
        val all = listOf(line(100f, 100f, 900f), line(700f, 145f, 300f), line(100f, 190f, 250f), line(100f, 235f, 900f))
        assertEquals(listOf(0, 1, 2, 3), ReadingOrder.of(all))
    }

    @Test
    fun aSlantedPageIsReadAsIfStraight() {
        val a = Math.toRadians(4.0)
        val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val lines = (0 until 10).map { i -> line(100f, 100f + i * 40f, 1000f).map { p -> Point(p.x * c - p.y * s, p.x * s + p.y * c) } }
        // turned, each line's start is higher than the end of the one above it
        assertEquals((0 until 10).toList(), ReadingOrder.of(lines.reversed()).map { 9 - it })
    }

    @Test
    fun verticalWritingIsReadFromTheRight() {
        val columns = (0 until 5).map { i -> line(800f - i * 60f, 100f, 40f, 600f).startingLater(1) }
        val shuffled = columns.shuffled(java.util.Random(4))
        assertEquals(columns, ReadingOrder.of(shuffled, shuffled.map { true }).map { shuffled[it] })
    }
}
