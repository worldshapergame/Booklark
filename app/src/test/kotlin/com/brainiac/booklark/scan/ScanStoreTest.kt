package com.brainiac.booklark.scan

import com.brainiac.booklark.core.scan.ScanSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Where scans are kept: the one being scanned, those being made into books, and those of books made. */
class ScanStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = ScanStore(File(tmp.root, "scans"))

    @Test fun theScanBeingMadeIsKeptAndReadBack() {
        val store = store()
        assertNull(store.load(store.draft))
        val s = ScanSession(language = "it").added("photo-1.jpg").added("photo-2.jpg")
        store.save(store.draft, s)
        assertEquals(s, store.load(store.draft))
        assertFalse(File(store.draft, "${ScanStore.SESSION}.tmp").exists())
    }

    @Test fun setAsideToBeMadeThenKeptWithItsBook() {
        val store = store()
        store.save(store.draft, ScanSession().added("photo-1.jpg"))
        File(store.draft, "photo-1.jpg").writeText("a photo")
        val aside = store.setAside()
        assertFalse("the next scan starts afresh", store.draft.exists())
        assertEquals(listOf(aside), store.leftAside())
        assertFalse(store.hasScan(5))

        val kept = store.belongsTo(aside, 5)
        assertEquals(store.ofBook(5), kept)
        assertTrue(store.hasScan(5))
        assertEquals("a photo", File(kept, "photo-1.jpg").readText())
        assertTrue(store.leftAside().isEmpty())
        // made again from where it is kept
        assertEquals(kept, store.belongsTo(kept, 5))
        assertTrue(store.hasScan(5))

        store.forget(5)
        assertFalse(store.hasScan(5))
        assertFalse(kept.exists())
    }

    @Test fun whatTheScanNoLongerHasIsLetGo() {
        val store = store()
        val dir = store.ofBook(3).apply { mkdirs() }
        var s = ScanSession().added("photo-1.jpg").added("photo-2.jpg")
        s = s.made(1, 0, 1, null, bent = false).made(2, 0, 2, null, bent = false)
        // photo 2 made again (turned), photo 1 taken out
        s = s.changed(2) { it.copy(turn = 1) }.made(2, 1, 2, null, bent = false).removed(1)
        val files = listOf("photo-1.jpg", "photo-2.jpg", "1.0.0.jpg", "1.0.0.json", "2.0.0.jpg", "2.0.1.jpg", "2.1.0.jpg", "2.1.1.jpg", "2.1.0.json",
            ScanStore.BEFORE, "something.tmp")
        for (f in files) File(dir, f).writeText(f)
        store.save(dir, s)
        store.tidy(dir, s)
        assertEquals(
            setOf("photo-2.jpg", "2.1.0.jpg", "2.1.1.jpg", "2.1.0.json", ScanStore.SESSION, ScanStore.BEFORE, "something.tmp"),
            dir.list()!!.toSet(),
        )
    }
}
