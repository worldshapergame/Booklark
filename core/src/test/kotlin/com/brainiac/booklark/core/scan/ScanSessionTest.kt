package com.brainiac.booklark.core.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSessionTest {
    private fun three() = ScanSession(language = "en").added("a.jpg").added("b.jpg", focal = 3000f).added("c.jpg")

    @Test fun photosAreAddedInOrderEachWithItsOwnId() {
        val s = three()
        assertEquals(listOf(1, 2, 3), s.photos.map { it.id })
        assertEquals(listOf("a.jpg", "b.jpg", "c.jpg"), s.photos.map { it.file })
        assertEquals(3000f, s[2]!!.focal)
        // an id taken away isn't given again
        assertEquals(4, s.removed(3).added("d.jpg").photos.last().id)
        assertFalse(s.ready)
    }

    @Test fun pagesComeFromMadePhotosInTheirOrder() {
        var s = three()
        s = s.made(1, 0, 1, listOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f), bent = false)
        s = s.made(2, 0, 2, null, bent = true)
        assertEquals(listOf(1 to 0, 2 to 0, 2 to 1), s.pages.map { (p, _, i) -> p.id to i })
        assertFalse(s.ready)
        s = s.made(3, 0, 1, null, bent = false)
        assertTrue(s.ready)
        assertTrue("found, not set by hand", s[1]!!.found)
        assertEquals("1.0.0.jpg", s[1]!!.pageFile(0))
        assertEquals("2.0.1.json", s[2]!!.textFile(1))
    }

    @Test fun aChangeMakesThePhotoAgainUnderAnotherNameButNoChangeDoesNot() {
        var s = three().made(1, 0, 1, null, bent = false)
        // already clean: nothing to make again
        assertEquals(s, s.changed(1) { it.copy(clean = true) })
        s = s.changed(1) { it.copy(turn = 1) }
        val p = s[1]!!
        assertEquals(1, p.rev)
        assertEquals(0, p.pages)
        assertEquals("1.1.0.jpg", p.pageFile(0))
        // what was made at the old revision comes too late, and is let go of
        assertEquals(0, s.made(1, 0, 1, null, bent = false)[1]!!.pages)
        assertEquals(1, s.made(1, 1, 1, null, bent = false)[1]!!.pages)
    }

    @Test fun cornersSetByHandStayWhenMadeAgain() {
        val q = listOf(1f, 2f, 30f, 2f, 30f, 40f, 1f, 40f)
        var s = three().changed(1) { it.copy(quad = q, found = false) }
        s = s.made(1, s[1]!!.rev, 1, listOf(0f, 0f, 9f, 0f, 9f, 9f, 0f, 9f), bent = false)
        assertEquals(q, s[1]!!.quad)
        assertFalse(s[1]!!.found)
        // found again: the corners found are kept
        s = s.changed(1) { it.copy(quad = null) }
        s = s.made(1, s[1]!!.rev, 1, listOf(0f, 0f, 9f, 0f, 9f, 9f, 0f, 9f), bent = false)
        assertEquals(9f, s[1]!!.quad!![2])
        assertTrue(s[1]!!.found)
    }

    @Test fun curvedPagesAreMadeFlatOnceTheFlattenerComes() {
        var s = three().made(1, 0, 1, null, bent = true).made(2, 0, 1, null, bent = false).made(3, 0, 1, null, bent = true, flattened = true)
        assertEquals(listOf(1), s.curved.map { it.id })
        s = s.again(1)
        assertEquals(0, s[1]!!.pages)
        assertTrue(s.curved.isEmpty())
        s = s.made(1, 1, 1, null, bent = true, flattened = true)
        assertTrue(s[1]!!.flat)
        assertTrue(s.curved.isEmpty())
    }

    @Test fun photosMove() {
        val s = three()
        assertEquals(listOf(2, 1, 3), s.moved(2, 0).photos.map { it.id })
        assertEquals(listOf(2, 3, 1), s.moved(1, 2).photos.map { it.id })
        assertEquals(listOf(2, 3, 1), s.moved(1, 99).photos.map { it.id })
        assertSame(s, s.moved(9, 0))
    }

    @Test fun keptAsJsonAndReadBack() {
        val s = three().made(2, 0, 2, listOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f), bent = true)
            .changed(3) { it.copy(split = ScanPhoto.Split.TWO, clean = false) }
            .copy(title = "Field notes", folder = 7, book = 12)
        val back = ScanSession.fromJson(s.toJson())
        assertEquals(s, back)
        // a photo added after reading back takes the next id
        assertEquals(4, back!!.added("d.jpg").photos.last().id)
        assertNull(ScanSession.fromJson("{not json"))
        assertNull(ScanSession.fromJson(s.toJson().replace("\"version\":1", "\"version\":99")))
        assertNotEquals(s, s.removed(1))
    }
}
