package com.worldshaper.bookworm.core.text

import kotlin.test.Test
import kotlin.test.assertEquals

class PageTextTest {
    /** Two lines of monospaced text, 10 points a letter, lines 20 points apart. */
    private fun page(vararg lines: String): PageText {
        val b = PageTextBuilder()
        lines.forEachIndexed { row, line ->
            line.forEachIndexed { col, c -> b.char(c.code, col * 10f, row * 20f, col * 10f + 10, row * 20f + 16) }
            b.lineBreak()
        }
        return b.build()
    }

    @Test fun aTouchFindsTheLetterUnderIt() {
        val p = page("hello world", "second line")
        assertEquals(p.text.indexOf("world") + 1, p.indexAt(15f + 60f, 8f))
        assertEquals(p.text.indexOf("second"), p.indexAt(3f, 25f))
    }

    @Test fun aTouchBesideTheTextPicksTheNearestLetterOnThatLine() {
        val p = page("short", "a much longer line")
        assertEquals(p.text.indexOf('t'), p.indexAt(300f, 6f)) // far right of "short": its last letter
        assertEquals(p.text.indexOf("a much"), p.indexAt(-40f, 30f))
    }

    @Test fun aSelectionOverTwoLinesIsTwoRectangles() {
        val p = page("hello world", "second line")
        val r = p.rects(p.text.indexOf("world")..p.text.indexOf("second") + 5)
        assertEquals(2, r.size)
        assertEquals(listOf(60f, 0f, 110f, 16f), r[0].toList())
        assertEquals(listOf(0f, 20f, 60f, 36f), r[1].toList())
    }

    @Test fun lettersOutsideTheBasicPlaneKeepTheirPlace() {
        val b = PageTextBuilder()
        b.char(0x1D11E, 0f, 0f, 10f, 10f) // a musical symbol: two UTF-16 units
        b.char('a'.code, 10f, 0f, 20f, 10f)
        val p = b.build()
        assertEquals(3, p.text.length)
        assertEquals(10f, p.left(2))
    }
}
