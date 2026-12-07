package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.cover.CoverFinder
import com.worldshaper.bookworm.core.cover.CoverFinder.Kind
import com.worldshaper.bookworm.core.cover.CoverFinder.Look
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pages drawn the way MuPDF draws a thumbnail (420 pixels wide), and which of them is a book's cover. */
class CoverFinderTest {
    private val w = 420
    private val h = 600

    private class Page(val w: Int, val h: Int, paper: Int) {
        val px = IntArray(w * h) { paper }
        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, c: Int) {
            for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(h)) for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(w)) px[y * w + x] = c
        }
        fun noise(amount: Int, rnd: Random) {
            for (i in px.indices) {
                val c = px[i]
                fun ch(s: Int) = (((c shr s) and 0xFF) + rnd.nextInt(-amount, amount + 1)).coerceIn(0, 255)
                px[i] = (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
        /** Lines of body text: letters a few pixels tall with 1-pixel strokes, about a quarter of each line inked. */
        fun text(x0: Int, y0: Int, x1: Int, y1: Int, ink: Int, rnd: Random, lineGap: Int = 12) {
            var y = y0
            while (y + 8 < y1) {
                var x = x0
                val end = x1 - rnd.nextInt(0, 60)
                while (x < end) {
                    val word = rnd.nextInt(2, 9)
                    repeat(word) {
                        if (x + 4 < end) {
                            rect(x, y + 2, x + 1, y + 8, ink)                       // stem
                            if (rnd.nextBoolean()) rect(x, y + 2, x + 4, y + 3, ink) // top
                            if (rnd.nextBoolean()) rect(x, y + 7, x + 4, y + 8, ink) // foot
                            if (rnd.nextInt(3) == 0) rect(x + 3, y + 2, x + 4, y + 8, ink)
                        }
                        x += 5
                    }
                    x += 4
                }
                y += lineGap
            }
        }
        fun look() = CoverFinder.look(px, w, h)
    }

    private val white = 0xFFFFFF
    private val black = 0x101010

    @Test fun aBlankPageIsBlank() {
        assertEquals(Kind.BLANK, Page(w, h, white).look().kind)
        val numbered = Page(w, h, white).apply { rect(205, 560, 212, 568, black) }  // just a page number
        assertEquals(Kind.BLANK, numbered.look().kind)
        val scanned = Page(w, h, 0xE6E1D2).apply { noise(6, Random(1)); rect(0, 0, 14, h, 0x303030) }  // grey paper, scanner edge
        assertEquals(Kind.BLANK, scanned.look().kind)
    }

    @Test fun printIsText() {
        val rnd = Random(2)
        val body = Page(w, h, white).apply { text(40, 50, 380, 560, black, rnd) }
        assertEquals(Kind.TEXT, body.look().kind, "body text: ${body.look()}")
        // a title page: a big bold title, the author, the publisher at the foot
        val title = Page(w, h, white).apply {
            var x = 70
            repeat(9) { rect(x, 150, x + 6, 190, black); rect(x, 150, x + 24, 156, black); x += 32 }
            text(150, 240, 270, 255, black, rnd)
            text(170, 520, 250, 535, black, rnd)
        }
        assertEquals(Kind.TEXT, title.look().kind, "title page: ${title.look()}")
        // a scan: tinted, speckled paper, a dark band where the scanner's lid was, slightly heavier type
        val scan = Page(w, h, 0xE1DCCD).apply { text(40, 50, 380, 560, 0x2A2A2A, rnd, lineGap = 11); rect(0, 0, 16, h, 0x222222); noise(10, rnd) }
        assertEquals(Kind.TEXT, scan.look().kind, "scanned text: ${scan.look()}")
        // an old book's brown paper
        val old = Page(w, h, 0xC8B48C).apply { text(40, 50, 380, 560, 0x3A3020, rnd); noise(8, rnd) }
        assertEquals(Kind.TEXT, old.look().kind, "old paper: ${old.look()}")
    }

    @Test fun picturesAreCovers() {
        val rnd = Random(3)
        // a photo filling most of a white cover, with the title above it
        val photo = Page(w, h, white).apply {
            for (y in 120 until 560) for (x in 30 until 390) px[y * w + x] = (rnd.nextInt(40, 200) shl 16) or (rnd.nextInt(60, 180) shl 8) or rnd.nextInt(30, 160)
            text(100, 40, 320, 80, black, rnd)
        }
        val p = photo.look()
        assertEquals(Kind.PICTURE, p.kind)
        assertTrue(p.picture >= CoverFinder.FULL_PAGE, "the photo fills the page: $p")
        // a cloth-bound cover: dark blue, a gold title
        val cloth = Page(w, h, 0x1E2A4A).apply { rect(100, 200, 320, 240, 0xD4AF37); noise(5, rnd) }
        assertEquals(Look(Kind.PICTURE, 1f), cloth.look())
        // a figure in the middle of the text: a picture, but not one filling the page
        val figure = Page(w, h, white).apply {
            text(40, 50, 380, 560, black, rnd)
            rect(110, 220, 310, 380, white)
            for (i in 0 until 5) rect(130 + i * 36, 370 - (i + 1) * 28, 155 + i * 36, 370, listOf(0xD03030, 0x3070D0, 0x30A050)[i % 3])
        }
        val f = figure.look()
        assertEquals(Kind.PICTURE, f.kind, "figure: $f")
        assertTrue(f.picture < CoverFinder.FULL_PAGE, "the figure doesn't fill the page: $f")
    }

    @Test fun choosingTheCover() {
        val blank = Look(Kind.BLANK, 0f)
        val text = Look(Kind.TEXT, 0.01f)
        val cover = Look(Kind.PICTURE, 0.8f)
        val figure = Look(Kind.PICTURE, 0.12f)
        assertEquals(0, CoverFinder.choose(listOf(cover, text)))
        assertEquals(2, CoverFinder.choose(listOf(blank, blank, cover)), "blank leaves before the cover are passed over")
        assertEquals(0, CoverFinder.choose(listOf(figure, text)), "the first printed page has a picture: the cover")
        assertNull(CoverFinder.choose(listOf(text, text, text, text, text, text)), "all text: no cover of its own")
        assertNull(CoverFinder.choose(listOf(blank, text, figure, text)), "a figure after the text isn't a cover")
        assertEquals(1, CoverFinder.choose(listOf(text, cover)), "a library's notice, then the scanned cover")
        assertNull(CoverFinder.choose(List(CoverFinder.PAGES) { blank } + cover), "only the first pages are looked at")
        assertNull(CoverFinder.choose(emptyList()))
    }

    @Test fun theAnswerForTheFirstPagesStands() {
        // the importer stops at the first answer: adding pages never changes it
        val kinds = listOf(Look(Kind.BLANK, 0f), Look(Kind.TEXT, 0f), Look(Kind.PICTURE, 0.1f), Look(Kind.PICTURE, 0.9f))
        val rnd = Random(4)
        repeat(2000) {
            val seq = List(rnd.nextInt(0, 9)) { kinds[rnd.nextInt(kinds.size)] }
            val full = CoverFinder.choose(seq)
            for (n in 0..seq.size) {
                val early = CoverFinder.choose(seq.take(n))
                if (early != null) assertEquals(full, early, "$seq, first $n")
            }
        }
    }
}
