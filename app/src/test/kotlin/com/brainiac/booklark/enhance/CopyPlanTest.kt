package com.brainiac.booklark.enhance

import com.artifex.mupdf.fitz.Matrix
import com.brainiac.booklark.doc.PagePicture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** What a copy of a book with its pictures enhanced is made as, its size, a comic's pages, and where PDF pictures go. */
class CopyPlanTest {
    @Test fun whatACopyIsMadeAs() {
        assertEquals(CopyPlan.Kind.PDF, CopyPlan.kindOf("PDF", "book.pdf"))
        // DjVu books are read as the PDF they were made into
        assertEquals(CopyPlan.Kind.PDF, CopyPlan.kindOf("DJVU", "book.djvu.pdf"))
        assertEquals(CopyPlan.Kind.COMIC, CopyPlan.kindOf("CBZ", "comic.cbz"))
        assertEquals(CopyPlan.Kind.COMIC, CopyPlan.kindOf("CBR", "comic.cbr.cbz"))
        assertEquals(CopyPlan.Kind.COMIC, CopyPlan.kindOf("CBT", "comic.cbt"))
        assertEquals(CopyPlan.Kind.PICTURE, CopyPlan.kindOf("IMAGE", "map.jpg", pages = 1))
        assertEquals(CopyPlan.Kind.COMIC, CopyPlan.kindOf("IMAGE", "pages.tiff", pages = 3))
        for ((format, name) in listOf("EPUB" to "b.epub", "XPS" to "b.xps", "SVG" to "b.svg", "FB2" to "b.fb2")) {
            assertNull(format, CopyPlan.kindOf(format, name))
        }
        assertEquals("Little Nemo (enhanced)", CopyPlan.copyTitle("Little Nemo"))
    }

    @Test fun aComicsPagesInReadingOrder() {
        val names = listOf(
            "Nemo/page10.jpg", "Nemo/page2.JPG", "Nemo/", "Nemo/ComicInfo.xml", "Nemo/page1.png", "Nemo/notes.txt",
            "Nemo/cover.webp", "__MACOSX/", "Nemo/page2b.jpeg",
        )
        assertEquals(
            listOf("Nemo/cover.webp", "Nemo/page1.png", "Nemo/page2.JPG", "Nemo/page2b.jpeg", "Nemo/page10.jpg"),
            CopyPlan.pageEntries(names),
        )
        assertTrue(CopyPlan.isComicInfo("Nemo/ComicInfo.xml"))
        assertTrue(CopyPlan.isComicInfo("comicinfo.XML"))
        assertFalse(CopyPlan.isComicInfo("Nemo/ComicInfo.xml.bak"))
    }

    @Test fun pagesAreNumberedSoAnyAppReadsThemInOrder() {
        assertEquals("001.jpg", CopyPlan.entryName(0, 9, "JPG"))
        assertEquals("120.png", CopyPlan.entryName(119, 120, "png"))
        assertEquals("0007.jpg", CopyPlan.entryName(6, 1200, "jpg"))
        assertEquals("1200.jpg", CopyPlan.entryName(1199, 1200, "jpg"))
    }

    @Test fun aComicIsWrittenPageAfterPage() {
        val out = ByteArrayOutputStream()
        CopyPlan.ComicWriter(out, 3).use { w ->
            w.add("jpg", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
            w.add("PNG", ByteArrayInputStream(byteArrayOf(4)))
            w.add("jpg", ByteArrayInputStream(byteArrayOf(5, 6)))
            w.extra("Nemo/ComicInfo.xml", "<ComicInfo/>".toByteArray())
        }
        val read = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z ->
            var e = z.nextEntry
            while (e != null) {
                read[e.name] = z.readBytes()
                e = z.nextEntry
            }
        }
        assertEquals(listOf("001.jpg", "002.png", "003.jpg", "ComicInfo.xml"), read.keys.toList())
        assertArrayEquals(byteArrayOf(1, 2, 3), read["001.jpg"])
        assertArrayEquals(byteArrayOf(4), read["002.png"])
        assertEquals("<ComicInfo/>", String(read.getValue("ComicInfo.xml")))
        // and read back in the same order as MuPDF reads comics
        assertEquals(listOf("001.jpg", "002.png", "003.jpg"), CopyPlan.pageEntries(read.keys.toList()))
    }

    @Test fun howLargeACopyComesTo() {
        // a picture 400×300 made four times larger: about 0.2 bytes a pixel as a JPEG
        assertEquals(384_000L, CopyPlan.bytesFor(400, 300, 4))
        assertEquals(144_000L, CopyPlan.bytesFor(400, 300, 2))
        // the book as it is, and its pages' pictures as the pages looked at have them
        assertEquals(1_000 + 200L * 10, CopyPlan.estimate(1_000, 10, listOf(100, 300)))
        assertEquals(1_000L, CopyPlan.estimate(1_000, 10, emptyList()))
        assertEquals(listOf(0, 1, 2), CopyPlan.samples(3))
        val spread = CopyPlan.samples(300)
        assertEquals(8, spread.size)
        assertEquals(0, spread.first())
        assertEquals(299, spread.last())
        assertEquals(spread.sorted().distinct(), spread)
    }

    @Test fun wherePdfPicturesAreDrawn() {
        // an A4 page as MuPDF shows it: PDF's y upwards turned top down
        val placing = CopyPlan.Placing(Matrix(1f, 0f, 0f, -1f, 0f, 842f))
        placing.save()
        placing.transform(Matrix(400f, 0f, 0f, 300f, 100f, 100f))
        // a picture 300 points high standing 100 points above the page's foot: its top 442 points down
        val at = placing.placed()
        assertMatrix(Matrix(400f, 0f, 0f, 300f, 100f, 442f), at)
        assertTrue(PagePicture(400, 300, Matrix(400f, 0f, 0f, 300f, 100f, 442f)).isAt(400, 300, at))
        assertFalse(PagePicture(400, 300, Matrix(400f, 0f, 0f, 300f, 100f, 400f)).isAt(400, 300, at))
        placing.restore()

        // transformations come one inside the other: the later one first
        placing.save()
        placing.transform(Matrix(2f, 0f, 0f, 2f, 0f, 0f))
        placing.transform(Matrix(100f, 0f, 0f, 50f, 10f, 20f))
        // 100×50 at (10, 20), all twice as large: 200×100 at (20, 40) from the foot, so its top 842 - 140 points down
        assertMatrix(Matrix(200f, 0f, 0f, 100f, 20f, 702f), placing.placed())
        placing.restore()
        // restored: drawn now, a picture fills the unit square at the page's foot
        assertMatrix(Matrix(1f, 0f, 0f, 1f, 0f, 841f), placing.placed())
        // more restores than saves are ignored, as MuPDF does
        placing.restore()
        assertMatrix(Matrix(1f, 0f, 0f, 1f, 0f, 841f), placing.placed())
    }

    @Test fun picturesOnATurnedPage() {
        // a page shown turned a quarter: PDF's (x, y) shown at (842 - y, x)
        val placing = CopyPlan.Placing(Matrix(0f, 1f, -1f, 0f, 842f, 0f))
        placing.transform(Matrix(400f, 0f, 0f, 300f, 100f, 100f))
        // the picture's top left corner (PDF's (100, 400)) shown at (442, 100), its width going down, its height across
        assertMatrix(Matrix(0f, 400f, 300f, 0f, 442f, 100f), placing.placed())
    }

    private fun assertMatrix(expected: Matrix, actual: Matrix) {
        val e = floatArrayOf(expected.a, expected.b, expected.c, expected.d, expected.e, expected.f)
        val a = floatArrayOf(actual.a, actual.b, actual.c, actual.d, actual.e, actual.f)
        assertArrayEquals("$expected against $actual", e, a, 0.001f)
    }
}
