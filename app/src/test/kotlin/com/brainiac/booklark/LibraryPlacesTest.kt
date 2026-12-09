package com.brainiac.booklark

import androidx.test.core.app.ApplicationProvider
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.BookPlaces
import com.brainiac.booklark.data.FolderEntity
import com.brainiac.booklark.data.Library
import com.brainiac.booklark.data.LibraryPlace
import com.brainiac.booklark.data.LibraryPlaces
import com.brainiac.booklark.data.Storage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The library's books kept in a folder of the phone: moved there and back, and kept in step with the library. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryPlacesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun book(id: Long, folder: Long?, title: String, author: String?, ext: String, text: String) =
        BookEntity(
            id = id, folderId = folder, title = title, author = author, format = "EPUB",
            fileName = "hash$id.$ext", openName = "hash$id.$ext", originalName = "$title.$ext", size = text.length.toLong(), contentHash = "hash$id",
        )

    @Test fun booksGoToTheFolderChosenAndBack() = runBlocking {
        val storage = Storage(context)
        val phone = tmp.newFolder("phone")
        val places = LibraryPlaces(context, storage) { p -> p.shared?.let { File(phone, "$it/Booklark") } }
        val folders = listOf(FolderEntity(1, null, "Novels"), FolderEntity(2, 1, "Tolkien"))
        var books = listOf(
            book(10, 2, "The Hobbit", "J. R. R. Tolkien", "epub", "hobbit"),
            book(11, null, "Notes", null, "pdf", "notes"),
            // a converted book: the copy read from stays inside Booklark
            book(12, 1, "Comic", null, "cbr", "comic").copy(openName = "hash12.open.cbz"),
        )
        for (b in books) {
            storage.book(b.fileName).writeText(b.title)
            if (b.openName != b.fileName) storage.book(b.openName).writeText("open")
        }

        val failed = places.moveAll(Library(folders, books), LibraryPlace.DOCUMENTS)
        assertEquals(0, failed)
        val root = File(phone, "Documents/Booklark")
        val hobbit = File(root, "Novels/Tolkien/The Hobbit - J. R. R. Tolkien.epub")
        assertEquals("The Hobbit", hobbit.readText())
        assertEquals(hobbit, storage.book("hash10.epub"))
        assertEquals("Notes", File(root, "Notes.pdf").readText())
        assertEquals("Comic", File(root, "Novels/Comic.cbr").readText())
        assertFalse("moved, not copied", File(storage.books, "hash10.epub").exists())
        assertEquals(File(storage.books, "hash12.open.cbz"), storage.book("hash12.open.cbz"))
        assertEquals(LibraryPlace.DOCUMENTS, places.place)
        // the app starting again finds them where they are
        assertEquals(hobbit.path, BookPlaces(File(context.filesDir, "book-places.json")).file("hash10.epub")?.path)

        // a folder renamed, a book moved and renamed, one deleted, one added: the files follow
        val renamed = listOf(FolderEntity(1, null, "Fiction"), FolderEntity(2, 1, "Tolkien"))
        File(root, "Notes.pdf").delete()
        books = listOf(
            books[0],
            books[2].copy(folderId = null, title = "A Comic"),
            book(13, 2, "Silmarillion", "J. R. R. Tolkien", "epub", "silm"),
        )
        storage.book("hash13.epub").writeText("Silmarillion")
        places.arrange(Library(renamed, books))
        assertEquals("The Hobbit", File(root, "Fiction/Tolkien/The Hobbit - J. R. R. Tolkien.epub").readText())
        assertEquals("Silmarillion", File(root, "Fiction/Tolkien/Silmarillion - J. R. R. Tolkien.epub").readText())
        assertEquals("Comic", File(root, "A Comic.cbr").readText())
        assertFalse("the old folder is gone", File(root, "Novels").exists())
        assertNull("a deleted book is forgotten", storage.places.file("hash11.pdf"))

        // and back inside Booklark, the phone's folder gone with them
        places.moveAll(Library(renamed, books), LibraryPlace.INSIDE)
        assertEquals(File(storage.books, "hash10.epub"), storage.book("hash10.epub"))
        assertEquals("The Hobbit", storage.book("hash10.epub").readText())
        assertEquals("Comic", storage.book("hash12.cbr").readText())
        assertFalse(root.exists())
        assertTrue(storage.places.names().isEmpty())
        assertEquals(LibraryPlace.INSIDE, places.place)
    }

    @Test fun twoBooksSwappingNamesBothArrive() = runBlocking {
        val storage = Storage(context)
        val phone = tmp.newFolder("phone2")
        val places = LibraryPlaces(context, storage) { p -> p.shared?.let { File(phone, "$it/Booklark") } }
        val a = book(1, null, "A", null, "epub", "a")
        val b = book(2, null, "B", null, "epub", "b")
        storage.book(a.fileName).writeText("first")
        storage.book(b.fileName).writeText("second")
        places.moveAll(Library(emptyList(), listOf(a, b)), LibraryPlace.DOWNLOAD)
        val root = File(phone, "Download/Booklark")
        places.arrange(Library(emptyList(), listOf(a.copy(title = "B"), b.copy(title = "A"))))
        // the older book is named first; the other waits a round, then finds its name free
        assertEquals("first", storage.book(a.fileName).readText())
        assertEquals("second", storage.book(b.fileName).readText())
        assertEquals(setOf("A.epub", "B.epub"), root.list()!!.toSet())
        assertEquals("first", File(root, "B.epub").readText())
        assertEquals("second", File(root, "A.epub").readText())
    }
}
