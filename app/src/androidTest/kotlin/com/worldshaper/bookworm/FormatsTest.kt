package com.worldshaper.bookworm

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.core.reading.ReadingPosition
import com.worldshaper.bookworm.data.CoverMode
import com.worldshaper.bookworm.doc.Conversions
import com.worldshaper.bookworm.doc.MuBook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/** On a real Android (the emulator in CI): every format imports, opens in MuPDF and draws a page. */
@RunWith(AndroidJUnit4::class)
class FormatsTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookwormApp
    private val graph get() = app.graph

    private fun Bitmap.isBlank(): Boolean {
        val first = getPixel(0, 0)
        for (y in 0 until height step 7) for (x in 0 until width step 7) if (getPixel(x, y) != first) return false
        return true
    }

    @Test fun everyFormatImportsOpensAndRenders() = runBlocking {
        val dir = File(app.cacheDir, "fixtures").apply { deleteRecursively(); mkdirs() }
        val problems = mutableListOf<String>()
        for ((kind, file) in Fixtures.all(dir)) {
            val id = graph.importer.importFile(file, file.name, null)
            if (id == null) { problems += "$kind: import failed (${graph.importer.state.value.failed.lastOrNull()})"; continue }
            val book = graph.library.book(id)!!
            try {
                MuBook.open(graph.storage, book).use { mu ->
                    mu.layout(360f, 640f, 16f)
                    val pages = mu.pageCount()
                    if (pages < 1) problems += "$kind: no pages"
                    else if (mu.render(0, 360).isBlank()) problems += "$kind: first page is blank"
                }
            } catch (e: Throwable) {
                problems += "$kind: ${e.javaClass.simpleName}: ${e.message}"
            }
            println("format $kind -> \"${book.title}\" by ${book.author}, ${book.pageCount} pages, cover ${book.coverFile}")
        }
        assertTrue("Formats with problems:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun cbrPagesKeepTheirOrder() {
        val dir = File(app.cacheDir, "fixtures-cbr").apply { deleteRecursively(); mkdirs() }
        val cbz = File(dir, "out.cbz")
        Conversions.cbrToCbz(Fixtures.all(dir).getValue("cbr"), cbz)
        ZipFile(cbz).use { zip ->
            val names = zip.entries().toList().map { it.name }
            // the note and the folder are left out; page1, page2, page10 in that order
            assertEquals(listOf("00000.png", "00001.png", "00002.png"), names)
            names.forEachIndexed { i, name -> assertArrayEquals(Fixtures.png(i + 1), zip.getInputStream(zip.getEntry(name)).readBytes()) }
        }
    }

    @Test fun opensByTypeWhenTheNameDoesNotSay() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-noname").apply { deleteRecursively(); mkdirs() }
        val pdf = Fixtures.all(dir).getValue("pdf")
        val nameless = File(dir, "download.bin").also { pdf.copyTo(it) }
        MuBook.open(nameless, "application/pdf").use { mu ->
            assertTrue(mu.pageCount() >= 1)
            assertTrue(!mu.render(0, 200).isBlank())
        }
    }

    @Test fun epubMetadataAndCover() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-epub").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(Fixtures.all(dir).getValue("epub"), "whatever.epub", null)!!
        val book = graph.library.book(id)!!
        assertEquals("The Silent Orchard", book.title)
        assertEquals("Maren Holt", book.author)
        assertNotNull(book.coverFile)
        assertTrue(graph.storage.cover(book.coverFile!!).length() > 0)
    }

    @Test fun pageCoverBookmarksAndRibbon() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-marks").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(Fixtures.all(dir).getValue("pdf"), "marks.pdf", null)!!

        graph.library.usePageAsCover(id, 2)
        var book = graph.library.book(id)!!
        assertEquals(CoverMode.CHOSEN_PAGE, book.coverMode)
        assertEquals(2, book.coverPage)
        assertTrue(graph.storage.cover(book.pageCoverFile!!).length() > 0)

        graph.library.addBookmark(id, "the green square", ReadingPosition(1).format(), 0.5f)
        val marks = graph.library.bookmarks(id).first()
        assertEquals(listOf("the green square"), marks.map { it.name })
        graph.library.renameBookmark(marks[0].id, "renamed ✓")
        assertEquals("renamed ✓", graph.library.bookmarks(id).first()[0].name)

        graph.library.setRibbon(id, ReadingPosition(2).format())
        book = graph.library.book(id)!!
        assertEquals(2, ReadingPosition.parse(book.ribbon)?.page)

        graph.library.deleteBooks(listOf(id))
        assertTrue("bookmarks go with their book", graph.library.bookmarks(id).first().isEmpty())
    }
}
