package com.brainiac.booklark

import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.data.LibraryPlace
import com.brainiac.booklark.doc.MuBook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The library kept in the phone's Documents folder, where the Files app sees it: the books go there in their folders
 * (as Android lets an app keep its own files there without any permission), open from there, follow the library's
 * changes, and come back inside Booklark.
 */
@RunWith(AndroidJUnit4::class)
class BooksPlaceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph

    @Test fun booksKeptInDocuments() = runBlocking<Unit> {
        val dir = File(app.cacheDir, "books-place").apply { deleteRecursively(); mkdirs() }
        val folder = graph.library.createFolder(null, "Place test ${System.nanoTime() % 100000}")
        val id = graph.importer.importFile(Fixtures.storyEpub(File(dir, "story.epub")), "story.epub", folder)!!
        val places = graph.libraryPlaces
        val root = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Booklark")
        try {
            val failed = places.moveAll(graph.library.library.first(), LibraryPlace.DOCUMENTS)
            assertEquals("every book moved", 0, failed)
            val book = graph.library.book(id)!!
            val file = graph.storage.book(book.fileName)
            val folderName = graph.library.library.first().tree[folder]!!.name
            assertEquals(File(root, folderName).path, file.parentFile!!.path)
            assertTrue("${file.name} is in Documents", file.isFile && file.name.endsWith(".epub"))
            assertTrue(graph.storage.hasFile(book))
            MuBook.open(graph.storage, book).use { mu -> assertTrue(mu.pageCount() > 0) }

            // renamed in Booklark, the file follows
            graph.library.update(book.copy(title = "Renamed Story"))
            places.arrange(graph.library.library.first())
            val renamed = graph.storage.book(book.fileName)
            assertTrue(renamed.path, renamed.name.startsWith("Renamed Story") && renamed.isFile)
            assertFalse(file.exists())
        } finally {
            places.moveAll(graph.library.library.first(), LibraryPlace.INSIDE)
            graph.library.deleteBooks(listOf(id))
            graph.library.deleteFolders(listOf(folder), keepBooks = false)
            dir.deleteRecursively()
        }
        val back = graph.library.library.first().books
        assertTrue("all inside Booklark again", back.all { graph.storage.book(it.fileName).path.startsWith(app.filesDir.path) })
        assertEquals(LibraryPlace.INSIDE, places.place)
    }
}
