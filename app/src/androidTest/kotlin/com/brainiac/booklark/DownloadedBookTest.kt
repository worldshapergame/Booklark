package com.brainiac.booklark

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.sources.BookLinks
import com.brainiac.booklark.sources.BookDownloader
import com.brainiac.booklark.sources.DownloadedBooks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * On a real Android: a downloaded book goes into the chosen folder, with the catalogue's title, author and language
 * where the file has none of its own, and its own where it has them; the same book again is the one already there;
 * a file that isn't a book is refused, saying so.
 */
@RunWith(AndroidJUnit4::class)
class DownloadedBookTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val graph get() = app.graph
    private val dir = File(app.cacheDir, "downloaded-test").apply { mkdirs() }

    /** A PDF with no title of its own, different every run (so no other test's import is found instead). */
    private fun pdf(f: File): File {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(300, 450, 1).create())
        page.canvas.drawText("A downloaded page, ${System.nanoTime()}", 20f, 60f, Paint().apply { textSize = 14f })
        doc.finishPage(page)
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    @Test fun aDownloadTakesTheCataloguesWordsWhereTheFileHasNone() = runBlocking {
        val folder = graph.library.createFolder(null, "Downloaded ${System.nanoTime()}")
        val title = "The Orchard Book: Part One"
        val name = BookLinks.fileName("https://books.example/dl?id=4", BookFormat.PDF, null, title)
        val file = pdf(File(dir, "1.part"))
        val copy = File(dir, "copy.pdf").also { file.copyTo(it, overwrite = true) }
        val id = DownloadedBooks.add(graph.importer, graph.library, file, name, title, listOf("Ada Lane", "Tom Reed"), "it", folder)
        val book = graph.library.book(id)!!
        assertEquals(folder, book.folderId)
        assertEquals(title, book.title)
        assertEquals("Ada Lane, Tom Reed", book.author)
        assertEquals("it", book.language)
        assertEquals(BookFormat.PDF.name, book.format)

        val again = DownloadedBooks.add(graph.importer, graph.library, copy, name, title, emptyList(), null, null)
        assertEquals("the same file again is the book already there", id, again)
        assertEquals(folder, graph.library.book(again)!!.folderId)
    }

    @Test fun aBooksOwnWordsAreKept() = runBlocking {
        // the fixture EPUB says it is The Silent Orchard by Maren Holt, in English
        val epub = Fixtures.all(dir).getValue("epub")
        val id = DownloadedBooks.add(graph.importer, graph.library, epub, "Something Else.epub", "Something Else", listOf("Someone"), "fr", null)
        val book = graph.library.book(id)!!
        assertEquals("The Silent Orchard", book.title)
        assertEquals("Maren Holt", book.author)
        assertEquals("en", book.language)
    }

    @Test fun aFileThatIsNotABookIsRefused() = runBlocking {
        val junk = File(dir, "junk.part").apply { writeBytes(ByteArray(4096) { (it * 31).toByte() }) }
        val e = runCatching {
            runBlocking { DownloadedBooks.add(graph.importer, graph.library, junk, "junk.bin", "Junk", emptyList(), null, null) }
        }.exceptionOrNull()
        assertTrue(e.toString(), e is BookDownloader.Refused && e.lasting && e.message!!.startsWith("Booklark couldn't open the file it downloaded"))
    }
}
