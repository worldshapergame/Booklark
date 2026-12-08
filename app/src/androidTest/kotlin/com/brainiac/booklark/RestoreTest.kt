package com.brainiac.booklark

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.core.reading.ReadingPosition
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.NotOnThisPhone
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * After Google's backup brought the library back without its book files (it leaves them out): the book says it isn't
 * on this phone, and adding the same file again, or another copy, puts it back in place with its place and bookmarks.
 */
@RunWith(AndroidJUnit4::class)
class RestoreTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph

    /** A comic of three pictures, made unlike any other test's (its own hash), so it is a new book of the library. */
    private fun comic(f: File): File {
        ZipOutputStream(f.outputStream()).use { z ->
            for (i in 1..3) { z.putNextEntry(ZipEntry("page$i.png")); z.write(Fixtures.png(i)); z.closeEntry() }
            z.putNextEntry(ZipEntry("ComicInfo.xml"))
            z.write("<ComicInfo><Notes>${javaClass.simpleName} ${System.nanoTime()}</Notes></ComicInfo>".toByteArray())
            z.closeEntry()
        }
        return f
    }

    /** A text book of its own (its own hash). */
    private fun text(f: File): File = f.apply { writeText("The Orchard\n\nIt was a quiet morning.\n\n${javaClass.simpleName} ${System.nanoTime()}\n") }

    /** What happens to a library restored from Google's backup: the files aren't there. */
    private fun lose(id: Long) = runBlocking {
        val b = graph.library.book(id)!!
        graph.storage.book(b.fileName).delete()
        graph.storage.book(b.openName).delete()
        b.coverFile?.let { graph.storage.cover(it).delete() }
    }

    @Test fun theSameFileBringsTheBookBack() = runBlocking {
        val dir = File(app.cacheDir, "restore-same").apply { deleteRecursively(); mkdirs() }
        val cbz = comic(File(dir, "kept.cbz"))
        val id = graph.importer.importFile(cbz, "kept.cbz", null)!!
        graph.library.savePosition(id, ReadingPosition(1).format(), 0.5f, 3)
        graph.library.addBookmark(id, "the place", ReadingPosition(2).format(), 0.7f)
        val before = graph.library.book(id)!!

        lose(id)
        assertFalse(graph.storage.hasFile(before))
        try { MuBook.open(graph.storage, before).close(); fail("opened a book without its file") } catch (_: NotOnThisPhone) {}

        assertEquals("the same book, not a new one", id, graph.importer.importFile(cbz, "kept again.cbz", null))
        assertEquals(1, graph.importer.state.value.restored)
        assertEquals(0, graph.importer.state.value.duplicates)
        val after = graph.library.book(id)!!
        assertTrue(graph.storage.hasFile(after))
        if (before.coverFile != null) assertTrue("the cover is made again", graph.storage.cover(after.coverFile!!).length() > 0)
        assertEquals(before.position, after.position)
        assertEquals(0.5f, after.progress, 0f)
        assertEquals(before.title, after.title)
        assertEquals("the place", graph.library.bookmarks(id).first().single().name)
        MuBook.open(graph.storage, after).use { assertEquals(before.pageCount, it.pageCount()) }

        // now that it is here, the same file is a duplicate again
        assertEquals(id, graph.importer.importFile(cbz, "kept.cbz", null))
        assertEquals(1, graph.importer.state.value.duplicates)
    }

    @Test fun anotherCopyTakesItsPlace() = runBlocking {
        val dir = File(app.cacheDir, "restore-other").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(comic(File(dir, "first copy.cbz")), "first copy.cbz", null)!!
        graph.library.addBookmark(id, "kept", ReadingPosition(0).format(), 0.1f)
        val before = graph.library.book(id)!!
        val other = text(File(dir, "other copy.txt"))
        lose(id)

        graph.importer.bringBack(id, Uri.fromFile(other)).join()
        val after = graph.library.book(id)!!
        assertEquals(1, graph.importer.state.value.restored)
        assertNotEquals(before.contentHash, after.contentHash)
        assertEquals("TXT", after.format)
        assertEquals(before.title, after.title)
        assertEquals("kept", graph.library.bookmarks(id).first().single().name)
        MuBook.open(graph.storage, after).use { assertTrue(it.pageCount() > 0) }
    }

    @Test fun anotherBookOfTheLibraryIsRefused() = runBlocking {
        val dir = File(app.cacheDir, "restore-refused").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(comic(File(dir, "lost.cbz")), "lost.cbz", null)!!
        val elsewhere = text(File(dir, "another book.txt"))
        val otherId = graph.importer.importFile(elsewhere, "another book.txt", null)!!
        assertNotEquals(id, otherId)
        lose(id)

        graph.importer.bringBack(id, Uri.fromFile(elsewhere)).join()
        val s = graph.importer.state.value
        assertEquals(0, s.restored)
        assertTrue(s.failed.single(), s.failed.single().contains("in the library already"))
        assertFalse("still not on this phone", graph.storage.hasFile(graph.library.book(id)!!))
        assertTrue("the other book keeps its file", graph.storage.hasFile(graph.library.book(otherId)!!))
    }
}
