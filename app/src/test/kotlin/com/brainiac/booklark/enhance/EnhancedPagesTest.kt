package com.brainiac.booklark.enhance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The record of a book's pictures made larger: pages done, their files, and the room kept within a limit. */
class EnhancedPagesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val at = listOf(400f, 0f, 0f, 300f, 50f, 60f)

    private fun picture(pages: EnhancedPages, index: Int, n: Int, bytes: Int): EnhancedPages.Picture {
        val f = pages.file(index, n, "jpg")
        f.writeBytes(ByteArray(bytes))
        return EnhancedPages.Picture(100, 75, at, f.name)
    }

    @Test fun aPageDoneIsReadBack() {
        val pages = EnhancedPages(File(tmp.root, "book/faithful"))
        assertFalse(pages.done(3))
        assertNull(pages.page(3))
        pages.save(3, EnhancedPages.Page(listOf(picture(pages, 3, 0, 10))))
        assertTrue(pages.done(3))
        val back = pages.page(3)
        assertNotNull(back)
        assertEquals(1, back!!.pictures.size)
        assertEquals(EnhancedPages.Picture(100, 75, at, "p3-0.jpg"), back.pictures[0])
        assertEquals(10L + File(pages.dir, "p3.json").length(), pages.size())
    }

    @Test fun aPageWithNothingWorthDoingIsDoneToo() {
        val pages = EnhancedPages(File(tmp.root, "book/sharp"))
        pages.save(0, EnhancedPages.Page(emptyList()))
        assertTrue(pages.done(0))
        assertEquals(emptyList<EnhancedPages.Picture>(), pages.page(0)!!.pictures)
    }

    @Test fun aPageWhosePictureIsGoneIsDoneAgain() {
        val pages = EnhancedPages(File(tmp.root, "book/faithful"))
        pages.save(7, EnhancedPages.Page(listOf(picture(pages, 7, 0, 10), picture(pages, 7, 1, 10))))
        File(pages.dir, "p7-1.jpg").delete()
        assertNull(pages.page(7))
        assertFalse(pages.done(7))
        assertFalse(File(pages.dir, "p7-0.jpg").exists())
    }

    @Test fun pagesDoneAgainDropTheirOldPictures() {
        val pages = EnhancedPages(File(tmp.root, "book/faithful"))
        pages.save(1, EnhancedPages.Page(listOf(picture(pages, 1, 0, 10), picture(pages, 1, 1, 10))))
        // and page 10's files aren't page 1's
        pages.save(10, EnhancedPages.Page(listOf(picture(pages, 10, 0, 10))))
        pages.save(1, EnhancedPages.Page(listOf(picture(pages, 1, 0, 10))))
        assertFalse(File(pages.dir, "p1-1.jpg").exists())
        assertTrue(File(pages.dir, "p10-0.jpg").exists())
        assertNotNull(pages.page(10))
    }

    @Test fun aDamagedRecordIsForgotten() {
        val pages = EnhancedPages(File(tmp.root, "book/faithful"))
        pages.dir.mkdirs()
        File(pages.dir, "p2.json").writeText("{not json")
        assertNull(pages.page(2))
        assertFalse(pages.done(2))
    }

    @Test fun roomIsMadeFromThePagesUsedLongestAgo() {
        val a = EnhancedPages(File(tmp.root, "aaaa/faithful"))
        val b = EnhancedPages(File(tmp.root, "bbbb/sharp"))
        var t = 1_000_000_000_000L
        fun done(pages: EnhancedPages, index: Int) {
            pages.save(index, EnhancedPages.Page(listOf(picture(pages, index, 0, 1000))))
            File(pages.dir, "p$index.json").setLastModified(t)
            t += 60_000
        }
        done(a, 0) // oldest
        done(b, 0)
        done(a, 1)
        done(b, 1) // newest
        // a half-written picture with no record counts as old
        File(a.dir, "p9-0.jpg.tmp").writeBytes(ByteArray(500))
        val record = File(a.dir, "p0.json").length()
        // room for about two pages and a half: the stray file, the oldest page and the next go, but b's page 0 is
        // being read and stays, so a's page 1 goes instead
        EnhancedPages.trim(tmp.root, 2 * (1000 + record) + 600) { dir, page -> dir == b.dir && page == 0 }
        assertFalse(File(a.dir, "p9-0.jpg.tmp").exists())
        assertFalse(a.done(0))
        assertTrue(b.done(0))
        assertFalse(a.done(1))
        assertTrue(b.done(1))
        // a's folder is empty now and gone, with its book's
        assertFalse(File(tmp.root, "aaaa").exists())
    }

    @Test fun nothingGoesWithinTheLimit() {
        val a = EnhancedPages(File(tmp.root, "aaaa/faithful"))
        a.save(0, EnhancedPages.Page(listOf(picture(a, 0, 0, 1000))))
        EnhancedPages.trim(tmp.root, 1_000_000)
        assertTrue(a.done(0))
        assertNotNull(a.page(0))
    }
}
