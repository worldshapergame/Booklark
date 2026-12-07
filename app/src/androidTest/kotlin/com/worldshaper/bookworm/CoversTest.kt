package com.worldshaper.bookworm

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On a real Android: a book's cover is its first picture, past blank leaves; a book of text alone gets none. */
@RunWith(AndroidJUnit4::class)
class CoversTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookwormApp
    private val graph get() = app.graph
    private val dir = File(app.cacheDir, "fixtures-covers").apply { mkdirs() }

    private enum class Page { BLANK, TEXT, COVER, FIGURE }

    private val words = "the orchard stood still in the early light and the rows of trees ran down to the river".split(' ')

    /** A PDF whose pages are drawn as [pages] say: nothing, a page of print, a full-page picture, or print with a small figure. */
    private fun pdf(name: String, vararg pages: Page): File {
        val doc = PdfDocument()
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; typeface = Typeface.SERIF }
        for ((i, kind) in pages.withIndex()) {
            val p = doc.startPage(PdfDocument.PageInfo.Builder(300, 450, i + 1).create())
            val c = p.canvas
            fun print(from: Float, to: Float) {
                var y = from
                var n = i * 7
                while (y < to) {
                    val line = StringBuilder()
                    while (body.measureText(line.toString()) < 220f) line.append(words[n++ % words.size]).append(' ')
                    c.drawText(line.toString().trim(), 36f, y, body)
                    y += 14f
                }
            }
            when (kind) {
                Page.BLANK -> {}
                Page.TEXT -> print(50f, 410f)
                Page.COVER -> {
                    c.drawColor(Color.rgb(47, 74, 107))
                    c.drawCircle(150f, 200f, 90f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(222, 170, 60) })
                    c.drawText("THE ORCHARD", 70f, 380f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f; color = Color.WHITE })
                }
                Page.FIGURE -> {
                    print(50f, 300f)
                    c.drawRect(110f, 320f, 190f, 400f, Paint().apply { color = Color.rgb(160, 60, 50) })
                }
            }
            doc.finishPage(p)
        }
        val f = File(dir, name)
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    private suspend fun import(f: File) = graph.library.book(graph.importer.importFile(f, f.name, null)!!)!!

    /** The middle of a stored cover image, as a colour. */
    private fun middleOf(cover: String): Int {
        val b = BitmapFactory.decodeFile(graph.storage.cover(cover).path)
        return b.getPixel(b.width / 2, (b.height * 200f / 450f).toInt())
    }

    private fun near(c: Int, r: Int, g: Int, b: Int) =
        Math.abs(Color.red(c) - r) < 30 && Math.abs(Color.green(c) - g) < 30 && Math.abs(Color.blue(c) - b) < 30

    @Test fun aCoverOnTheFirstPageIsKept() = runBlocking {
        val book = import(pdf("first.pdf", Page.COVER, Page.TEXT, Page.TEXT))
        assertNotNull(book.coverFile)
        assertTrue(near(middleOf(book.coverFile!!), 222, 170, 60))
    }

    @Test fun blankLeavesArePassedOver() = runBlocking {
        val book = import(pdf("blank-first.pdf", Page.BLANK, Page.BLANK, Page.COVER, Page.TEXT))
        assertNotNull("the picture after two blank leaves is the cover", book.coverFile)
        assertTrue("the cover shows the picture, not a blank leaf", near(middleOf(book.coverFile!!), 222, 170, 60))
    }

    @Test fun aBookOfTextGetsAGeneratedCover() = runBlocking {
        assertNull(import(pdf("text.pdf", Page.BLANK, Page.TEXT, Page.TEXT, Page.TEXT, Page.TEXT, Page.TEXT, Page.TEXT)).coverFile)
        // a figure in the text is not a cover
        assertNull(import(pdf("figure.pdf", Page.TEXT, Page.FIGURE, Page.TEXT)).coverFile)
        // a plain-text book has nothing but print
        val txt = File(dir, "plain.txt").apply { writeText(("The Orchard\n\n" + words.joinToString(" ").repeat(40) + "\n\n").repeat(4)) }
        assertNull(import(txt).coverFile)
    }

    @Test fun aCoverAfterATitlePageCounts() = runBlocking {
        val book = import(pdf("notice.pdf", Page.TEXT, Page.COVER, Page.TEXT))
        assertNotNull("a full-page picture after a notice is the cover", book.coverFile)
        assertTrue(near(middleOf(book.coverFile!!), 222, 170, 60))
    }

    @Test fun booksImportedBeforeAreLookedAtAgain() = runBlocking {
        // as an older version stored it: the first page, a blank leaf, as the cover
        val withCover = import(pdf("old-blank-first.pdf", Page.BLANK, Page.COVER, Page.TEXT))
        val textOnly = import(pdf("old-text.pdf", Page.TEXT, Page.TEXT, Page.TEXT))
        val coverFirst = import(pdf("old-cover-first.pdf", Page.COVER, Page.TEXT))
        val old = mutableMapOf<Long, String>()
        for (b in listOf(withCover, textOnly)) {
            val name = "${b.contentHash.take(20)}.webp"
            graph.storage.cover(name).writeBytes(byteArrayOf(1, 2, 3))
            app.graph.db.books().setCoverFile(b.id, name)
            old[b.id] = name
        }
        graph.library.findCoversAgain()

        val fixed = graph.library.book(withCover.id)!!
        assertNotNull(fixed.coverFile)
        assertTrue(near(middleOf(fixed.coverFile!!), 222, 170, 60))
        assertTrue("the old image is removed", !graph.storage.cover(old.getValue(withCover.id)).exists())

        assertNull(graph.library.book(textOnly.id)!!.coverFile)
        assertTrue(!graph.storage.cover(old.getValue(textOnly.id)).exists())

        assertEquals("a cover already on the first page stays as it was", coverFirst.coverFile, graph.library.book(coverFirst.id)!!.coverFile)
    }
}
