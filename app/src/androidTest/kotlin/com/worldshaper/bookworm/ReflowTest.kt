package com.worldshaper.bookworm

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.core.reading.ReadingPosition
import com.worldshaper.bookworm.core.text.Normalized
import com.worldshaper.bookworm.doc.MuBook
import com.worldshaper.bookworm.doc.Reflowed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On a real Android: a PDF's text reflowed like an EPUB, and its pages and the reflowed text answering to each other. */
@RunWith(AndroidJUnit4::class)
class ReflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookwormApp
    private val graph get() = app.graph

    @Test fun aPdfIsReflowedIntoFlowingText() = runBlocking<Unit> {
        val dir = File(app.cacheDir, "fixtures-reflow").apply { deleteRecursively(); mkdirs() }
        val made = Fixtures.printedPdf(File(dir, "printed.pdf"))
        assertTrue("the fixture breaks a paragraph over a page", made.across.isNotBlank())
        val id = graph.importer.importFile(made.file, "printed.pdf", null)!!
        val book = graph.library.book(id)!!
        MuBook.open(graph.storage, book).use { pdf ->
            assertFalse(pdf.reflowable)
            var done = 0f
            Reflowed.open(graph.storage, book, pdf) { done = it }.use { mu ->
                assertEquals(1f, done)
                assertTrue(mu.reflowable)
                assertTrue(Reflowed.ready(graph.storage, book))
                // a narrow page, so each page of the PDF takes more than one
                mu.layout(200f, 260f, 13f)
                val n = mu.pageCount()
                assertTrue("pages: $n", n > made.pages)
                val text = Normalized((0 until n).map { mu.text(it).text }.joinToString("\n")).text
                assertTrue(text.take(400), "Chapter One" in text)
                assertFalse("running heads are left out: ${text.take(400)}", "The Orchard ·" in text)
                assertFalse("page numbers are left out", Regex("– \\d –").containsMatchIn(text))
                assertTrue("the paragraph goes on over the page (${made.across})", made.across in text)
                assertTrue("the text of every page is there", "Sentence 1 of part 9" in text || "part 8" in text)

                // each PDF page's text begins on a page of the reflowed text, and that page answers to it
                var before = -1
                for (p in 0 until made.pages) {
                    val r = mu.pageOf(ReadingPosition(p))
                    assertTrue("page $p begins after page ${p - 1} ($r > $before)", r > before)
                    before = r
                    assertEquals(p, mu.originOf(r))
                    val pos = mu.positionOf(r)
                    assertEquals(p, pos.page)
                    assertEquals(r, mu.pageOf(ReadingPosition.parse(pos.format())!!))
                    // the same position in the PDF itself is that page
                    assertEquals(p, pdf.pageOf(pos))
                }
                // a picture comes along, and the contents come from the headings
                assertTrue(Reflowed.folder(graph.storage, book).listFiles().orEmpty().any { it.name.endsWith(".jpg") })
                assertTrue(mu.outline().any { it.title.contains("Chapter One") })
                // laid out again at another size, a place is found again by its words
                val mid = mu.positionOf(n / 2)
                mu.layout(320f, 480f, 11f)
                val again = mu.pageOf(mid)
                assertTrue(com.worldshaper.bookworm.core.text.Quotes.find(com.worldshaper.bookworm.core.text.TextQuote(mid.quote!!, "", ""), mu.text(again).text) != null)
            }
        }
        graph.library.deleteBooks(listOf(id))
        assertFalse("the reflowed text goes with the book", Reflowed.ready(graph.storage, book))
    }

    @Test fun aPdfOfScannedPagesHasNoTextToReflow() = runBlocking<Unit> {
        val dir = File(app.cacheDir, "fixtures-reflow-scan").apply { deleteRecursively(); mkdirs() }
        val made = Fixtures.printedPdf(File(dir, "scanned.pdf"), scanned = true)
        val id = graph.importer.importFile(made.file, "scanned.pdf", null)!!
        val book = graph.library.book(id)!!
        MuBook.open(graph.storage, book).use { pdf ->
            try {
                Reflowed.open(graph.storage, book, pdf).close()
                fail("a PDF of pictures was reflowed")
            } catch (_: Reflowed.NoText) {
            }
        }
        graph.library.deleteBooks(listOf(id))
    }
}
