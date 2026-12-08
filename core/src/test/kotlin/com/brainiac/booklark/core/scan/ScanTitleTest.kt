package com.brainiac.booklark.core.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A scanned book's title, from what was read on its first page; and the record of a scan. */
class ScanTitleTest {
    /** A line of words [height] tall whose tops are at [top], on a page 1000 tall. */
    private fun line(text: String, top: Float, height: Float, x: Float = 100f): RecognisedLine {
        var at = x
        return RecognisedLine(text.split(' ').map { w ->
            val width = w.length * height * 0.5f
            ScannedWord(w, Spot(at, top), Spot(at + width, top), Spot(at + width, top + height), Spot(at, top + height)).also { at += width + height * 0.3f }
        })
    }

    private val body = (0 until 20).map { line("the miller lived there with his wife and his two sons for many years", 420f + it * 24f, 16f) }

    @Test
    fun theLargestPrintAtTheTopIsTheTitle() {
        val page = listOf(line("12", 60f, 14f), line("The Orchard", 200f, 48f), line("Book", 256f, 47f), line("A novel", 330f, 22f)) + body
        assertEquals("The Orchard Book", ScanTitle.suggest(page, 1000f))
        // written in capitals: made as a title is
        assertEquals("The Orchard Book", ScanTitle.suggest(listOf(line("THE ORCHARD BOOK.", 200f, 48f)) + body, 1000f))
    }

    @Test
    fun aPageWithNothingStandingOutHasNone() {
        assertNull(ScanTitle.suggest(body, 1000f))
        // a running head and a page number, as small as the text, aren't titles; nor large print low on the page
        assertNull(ScanTitle.suggest(listOf(line("CHAPTER THREE · THE MILL", 40f, 16f), line("27", 40f, 16f, x = 800f)) + body, 1000f))
        assertNull(ScanTitle.suggest(body + line("The End", 900f, 48f), 1000f))
        // nor a large date
        assertNull(ScanTitle.suggest(listOf(line("1902 – 1988", 200f, 48f)) + body, 1000f))
        assertNull(ScanTitle.suggest(emptyList(), 1000f))
    }

    @Test
    fun aScanKeepsItsPhotosInOrderAndMakesThemAgainWhenChanged() {
        var s = ScanSession(language = "en").added("a.jpg").added("b.jpg").added("c.jpg", focal = 2900f)
        assertEquals(listOf(1, 2, 3), s.photos.map { it.id })
        assertEquals(2900f, s[3]?.focal)
        s = s.moved(3, 0)
        assertEquals(listOf("c.jpg", "a.jpg", "b.jpg"), s.photos.map { it.file })
        s = s.removed(1)
        assertEquals(listOf(3, 2), s.photos.map { it.id })
        // made into pages: one, and a spread into two
        s = s.made(3, 0, 1, listOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f), bent = false).made(2, 0, 2, null, bent = true)
        assertEquals(true, s.ready)
        assertEquals(listOf("3.0.0.jpg", "2.0.0.jpg", "2.0.1.jpg"), s.pages.map { (p, _, i) -> p.pageFile(i) })
        assertEquals(true, s[3]!!.found)
        // a change that makes no difference leaves it made; a turn makes it again
        assertEquals(s, s.changed(3) { it.copy(turn = 0) })
        s = s.changed(3) { it.copy(turn = 1) }
        assertEquals(1, s[3]!!.rev)
        assertEquals(0, s[3]!!.pages)
        assertEquals(false, s.ready)
        // what was made at the old revision no longer counts
        assertEquals(s, s.made(3, 0, 1, null, bent = false))
        // kept and read back
        val back = assertNotNull(ScanSession.fromJson(s.copy(title = "The Orchard Book", folder = 4).toJson()))
        assertEquals(s.copy(title = "The Orchard Book", folder = 4), back)
        assertEquals(4, back.added("d.jpg").photos.last().id)
        assertNull(ScanSession.fromJson("{not a scan"))
    }
}
