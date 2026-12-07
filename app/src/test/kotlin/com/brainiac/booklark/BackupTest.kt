package com.brainiac.booklark

import com.brainiac.booklark.data.AnnotationEntity
import com.brainiac.booklark.data.AppDatabase
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Backups
import com.brainiac.booklark.data.FolderEntity
import com.brainiac.booklark.data.MarkKind
import com.brainiac.booklark.data.SettingsStore
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.data.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/** A backup taken on one phone and brought back on another, merged into what that one already has. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupTest {
    private val app = RuntimeEnvironment.getApplication()
    private val storage = Storage(app)
    private val settings = SettingsStore(app)
    private val dbs = ArrayList<AppDatabase>()

    private fun phone(name: String): Pair<AppDatabase, Backups> {
        val db = AppDatabase.inMemory(app).also(dbs::add)
        return db to Backups(db, storage, settings, File(app.filesDir, "waiting-$name.json").apply { delete() })
    }

    @After fun close() = dbs.forEach { it.close() }

    private fun wipeFiles() {
        storage.books.listFiles()?.forEach { it.delete() }
        storage.covers.listFiles()?.forEach { it.delete() }
    }

    private fun book(hash: String, file: String, folder: Long?, lastOpened: Long?, position: String?) = BookEntity(
        folderId = folder, title = "Book $hash", format = "EPUB", fileName = file, openName = file, originalName = file, size = 10,
        contentHash = hash, lastOpened = lastOpened, position = position, progress = 0.3f,
    )

    private fun mark(book: Long, exact: String, note: String?) = AnnotationEntity(
        bookId = book, position = "3", progress = 0.3f, exact = exact, prefix = "before ", suffix = " after",
        kind = MarkKind.HIGHLIGHT, color = 0x55FFEE00, note = note,
    )

    /** The first phone: a folder in a folder, a book with its file, a cover, a note, a bookmark and some reading; a second book. */
    private suspend fun firstPhone(): Pair<AppDatabase, Backups> {
        wipeFiles()
        val (db, backups) = phone("a")
        val classics = db.folders().insert(FolderEntity(parentId = null, name = "Classics"))
        val russian = db.folders().insert(FolderEntity(parentId = classics, name = "Russian"))
        storage.book("h1.epub").writeText("war and peace")
        storage.cover("h1.webp").writeText("cover")
        storage.book("h2.pdf").writeText("the second book")
        val one = db.books().insert(book("h1", "h1.epub", russian, 1_000, "5").copy(coverFile = "h1.webp"))
        val two = db.books().insert(book("h2", "h2.pdf", null, 2_000, "7"))
        db.annotations().insert(mark(one, "happy families", "the famous first line"))
        db.annotations().insert(mark(two, "second", null))
        db.bookmarks().insert(com.brainiac.booklark.data.BookmarkEntity(bookId = one, name = "Ball", position = "40", progress = 0.4f))
        db.reading().ensure(one, 20_000); db.reading().add(one, 20_000, 60_000, 3)
        return db to backups
    }

    private suspend fun Backups.bytes(withFiles: Boolean) = ByteArrayOutputStream().also { write(it, withFiles) }.toByteArray()

    @Test fun aBackupWithFilesBringsEverythingBackAndJoinsWhatIsThere() = runBlocking {
        val (_, a) = firstPhone()
        settings.setTheme(ThemeMode.DARK)
        val backup = a.bytes(withFiles = true)
        val entries = ZipInputStream(ByteArrayInputStream(backup)).use { z -> generateSequence { z.nextEntry?.name }.toList() }
        assertEquals("the list of what is in it comes first", Backups.MANIFEST, entries.first())
        assertEquals(setOf("books/h1.epub", "books/h2.pdf", "covers/h1.webp"), entries.drop(1).toSet())

        // the second phone already has a "Classics" folder, and the second book, read more recently there
        wipeFiles()
        settings.setTheme(ThemeMode.LIGHT)
        val (db, b) = phone("b")
        val classics = db.folders().insert(FolderEntity(parentId = null, name = "classics"))
        storage.book("h2.pdf").writeText("the second book")
        val two = db.books().insert(book("h2", "h2.pdf", classics, 9_000, "12"))

        val peek = b.peek(ByteArrayInputStream(backup))!!
        assertEquals(2, peek.books.size); assertEquals(2, peek.marks); assertEquals(1, peek.notes); assertEquals(1, peek.bookmarks)

        val r = b.restore(ByteArrayInputStream(backup), withSettings = true)
        assertEquals(1, r.added); assertEquals(1, r.updated); assertEquals(0, r.waiting)
        assertEquals(ThemeMode.DARK, settings.settings.first().themeMode)

        val folders = db.folders().allNow()
        assertEquals("the folder already there is used, its subfolder made", 2, folders.size)
        val russian = folders.single { it.name == "Russian" }
        assertEquals(classics, russian.parentId)

        val one = db.books().byHash("h1")!!
        assertEquals(russian.id, one.folderId)
        assertEquals("5", one.position)
        assertEquals("h1.webp", one.coverFile)
        assertEquals("war and peace", storage.book("h1.epub").readText())
        assertEquals(listOf("the famous first line"), db.annotations().ofNow(one.id).map { it.note })
        assertEquals(listOf("Ball"), db.bookmarks().ofNow(one.id).map { it.name })
        assertEquals(listOf(60_000L), db.reading().allNow().filter { it.bookId == one.id }.map { it.millis })

        val stillTwo = db.books().get(two)!!
        assertEquals("read later on this phone: its place stays", "12", stillTwo.position)
        assertEquals(classics, stillTwo.folderId)
        assertEquals(listOf("second"), db.annotations().ofNow(two).map { it.exact })

        // the same backup again changes nothing
        val again = b.restore(ByteArrayInputStream(backup), withSettings = false)
        assertEquals(0, again.added); assertEquals(0, again.marks); assertEquals(0, again.bookmarks)
        assertEquals(2, db.folders().allNow().size)
        assertEquals(3, db.annotations().allNow().size + db.bookmarks().allNow().size)
        assertEquals("reading is not counted twice", listOf(60_000L), db.reading().allNow().map { it.millis })
    }

    @Test fun notesWithoutTheirBooksWaitForThemToBeImported() = runBlocking {
        val (_, a) = firstPhone()
        val backup = a.bytes(withFiles = false)
        assertEquals(listOf(Backups.MANIFEST), ZipInputStream(ByteArrayInputStream(backup)).use { z -> generateSequence { z.nextEntry?.name }.toList() })

        wipeFiles()
        val (db, c) = phone("c")
        val r = c.restore(ByteArrayInputStream(backup), withSettings = false)
        assertEquals(0, r.added); assertEquals(2, r.waiting)
        assertTrue(db.books().allNow().isEmpty())
        assertEquals(2, c.waiting())

        // the first book is imported again: its notes, bookmark, reading and place come with it
        storage.book("h1.epub").writeText("war and peace")
        val id = db.books().insert(book("h1", "h1.epub", null, null, null))
        c.claim("h1", id)
        assertEquals(listOf("the famous first line"), db.annotations().ofNow(id).map { it.note })
        assertEquals(1, db.bookmarks().ofNow(id).size)
        assertEquals("5", db.books().get(id)!!.position)
        assertEquals(1, c.waiting())

        // a backup made now still carries the notes waiting for the other book
        val later = c.peek(ByteArrayInputStream(c.bytes(withFiles = false)))!!
        assertEquals(setOf("h1", "h2"), later.books.map { it.book.contentHash }.toSet())
    }

    @Test fun onlyPlainNamesComeOutOfABackup() {
        assertEquals("ab12.epub", Backups.safeName("ab12.epub"))
        for (bad in listOf("", "..", "../x", "a/b", "a\\b", "x\u0000")) assertNull(bad, Backups.safeName(bad))
    }

    @Test fun somethingElseIsNotTakenForABackup() = runBlocking {
        val (_, b) = phone("d")
        assertNull(b.peek(ByteArrayInputStream("not a zip".toByteArray())))
        val zip = ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { it.putNextEntry(java.util.zip.ZipEntry("other.txt")); it.write(1) }
        }.toByteArray()
        assertNull(b.peek(ByteArrayInputStream(zip)))
        assertNotNull(runCatching { b.restore(ByteArrayInputStream(zip), false) }.exceptionOrNull())
    }

    /** The app was called Bookworm before: a backup made then (its list named bookworm.json) still comes back. */
    @Test fun aBackupFromBeforeTheRenameComesBack() = runBlocking {
        val (_, a) = firstPhone()
        val now = a.bytes(withFiles = true)
        val old = ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { z ->
                ZipInputStream(ByteArrayInputStream(now)).use { src ->
                    while (true) {
                        val e = src.nextEntry ?: break
                        var bytes = src.readBytes()
                        val name = if (e.name == Backups.MANIFEST) "bookworm.json".also {
                            val text = bytes.toString(Charsets.UTF_8)
                            assertTrue(text.contains("\"app\":\"Booklark\""))
                            bytes = text.replace("\"app\":\"Booklark\"", "\"app\":\"Bookworm\"").toByteArray()
                        } else e.name
                        z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(bytes); z.closeEntry()
                    }
                }
            }
        }.toByteArray()

        wipeFiles()
        val (db, b) = phone("old")
        assertEquals("Bookworm", b.peek(ByteArrayInputStream(old))!!.app)
        val r = b.restore(ByteArrayInputStream(old), withSettings = false)
        assertEquals(2, r.added)
        assertEquals("war and peace", storage.book("h1.epub").readText())
        assertEquals(listOf("the famous first line"), db.annotations().ofNow(db.books().byHash("h1")!!.id).map { it.note })
    }
}
