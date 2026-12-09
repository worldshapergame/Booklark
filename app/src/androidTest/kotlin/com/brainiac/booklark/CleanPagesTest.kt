package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.Rect
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.enhance.BookPictures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Pages cleaned up as the reader draws them: a scanned page (yellowed paper, grey type, a photograph on it) comes out
 * with white paper and darker type, the photograph as it was, alike whole and in close-ups; and pictures hidden under a
 * finer one (the paper of a layered scan) aren't worth making larger.
 */
@RunWith(AndroidJUnit4::class)
class CleanPagesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun aScanIsCleanedUpAsItIsDrawn() = runBlocking<Unit> {
        val dir = File(context.cacheDir, "clean-test").apply { deleteRecursively(); mkdirs() }
        val pdf = scan(File(dir, "scan.pdf"))
        MuBook.open(pdf, "application/pdf").use { mu ->
            val bounds = mu.bounds(0)
            val scale = 2f
            val w = (bounds.width * scale).toInt()
            val h = (bounds.height * scale).toInt()
            val plain = mu.renderArea(0, bounds, scale, 0, 0, w, h).bitmap
            // asked for, but off for the book: as it is
            val off = mu.renderArea(0, bounds, scale, 0, 0, w, h, clean = true).bitmap
            assertEquals(0.0, difference(plain, off, android.graphics.Rect(0, 0, w, h)), 0.0)

            val before = mu.looks.value.of(0)
            mu.cleaned = true
            assertNotEquals(before, mu.looks.value.of(0))
            val clean = mu.renderArea(0, bounds, scale, 0, 0, w, h, clean = true).bitmap
            // the paper (a margin) white, where it was yellow
            val margin = android.graphics.Rect(20, 20, 120, 120)
            assertTrue("paper ${mean(plain, margin)}", mean(plain, margin).all { it < 240 })
            assertTrue("paper ${mean(clean, margin)}", mean(clean, margin).all { it >= 245 })
            // the type darker: its darkest pixels nearer black
            val type = android.graphics.Rect((60 * scale).toInt(), (80 * scale).toInt(), (540 * scale).toInt(), (200 * scale).toInt())
            assertTrue("type ${darkest(clean, type)} against ${darkest(plain, type)}", darkest(clean, type) < darkest(plain, type) - 30)
            // the photograph as it was
            val photo = android.graphics.Rect((110 * scale).toInt() + 4, (450 * scale).toInt() + 4, (290 * scale).toInt() - 4, (585 * scale).toInt() - 4)
            assertEquals(0.0, difference(plain, clean, photo), 0.0)
            // a close-up of the paper and type, alike: white paper there too
            val zoom = 4f
            val closeUp = mu.renderArea(0, bounds, zoom, (40 * zoom).toInt(), (60 * zoom).toInt(), 600, 400, clean = true).bitmap
            assertTrue("close-up paper ${mean(closeUp, android.graphics.Rect(0, 0, 60, 60))}", mean(closeUp, android.graphics.Rect(0, 0, 60, 60)).all { it >= 245 })
            // the page as it was, for comparing: not cleaned
            val unswapped = mu.renderArea(0, bounds, scale, 0, 0, w, h, swapped = false, clean = true).bitmap
            assertEquals(0.0, difference(plain, unswapped, android.graphics.Rect(0, 0, w, h)), 0.0)
        }
    }

    @Test fun thePaperOfALayeredScanIsNotMadeLarger() = runBlocking<Unit> {
        val dir = File(context.cacheDir, "clean-test-layers").apply { deleteRecursively(); mkdirs() }
        // the paper at 133 pixels to the inch, the type over it at 300 (letting the paper show through, as such scans do)
        val paper = Bitmap.createBitmap(1099, 1555, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE8DCB9.toInt()) }
        val type = Bitmap.createBitmap(2480, 3508, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).drawText("Layered", 300f, 600f, Paint().apply { textSize = 300f; color = 0xFF000000.toInt() })
        }
        fun pdf(f: File, layers: Boolean): File {
            val doc = PDFDocument()
            try {
                val resources = doc.newDictionary()
                val pictures = doc.newDictionary()
                pictures.put("Im0", doc.addImage(Image(EnhanceFixtures.jpeg(paper))))
                if (layers) pictures.put("Im1", doc.addImage(Image(EnhanceFixtures.png(type))))
                resources.put("XObject", pictures)
                val contents = "q 595 0 0 842 0 0 cm /Im0 Do Q" + if (layers) " q 595 0 0 842 0 0 cm /Im1 Do Q" else ""
                doc.insertPage(-1, doc.addPage(Rect(0f, 0f, 595f, 842f), 0, resources, contents))
                doc.save(f.path, "")
            } finally {
                doc.destroy()
            }
            return f
        }
        MuBook.open(pdf(File(dir, "layers.pdf"), true), "application/pdf").use { mu ->
            assertEquals(2, mu.pictures(0).size)
            assertTrue(BookPictures.wanted(mu.pictures(0)).isEmpty())
        }
        // the paper alone: it is what shows, and it is short of pixels
        MuBook.open(pdf(File(dir, "paper.pdf"), false), "application/pdf").use { mu ->
            assertEquals(listOf(2), BookPictures.wanted(mu.pictures(0)).map { it.second })
        }
    }

    /** An A4 page scanned at about 100 ppi as one picture: yellowed paper, grey type, and a photograph laid on it. */
    private fun scan(f: File): File {
        val w = 827
        val h = 1170
        val k = w / 595f
        val page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(page)
        c.drawColor(0xFFE6D9B5.toInt())
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6A5E4C.toInt(); typeface = Typeface.SERIF; textSize = 14f * k }
        var y = 100f
        for (line in listOf(
            "And it came to pass, when the elders were", "gathered together, that they spake one to",
            "another of the days that were past, and of", "the things which their fathers had told them",
            "in the land of their sojourning.",
        )) {
            c.drawText(line, 64f * k, y * k, ink)
            y += 22f
        }
        val photo = EnhanceFixtures.photo(250, 188)
        c.drawBitmap(photo, null, android.graphics.RectF(110f * k, 450f * k, 290f * k, 585f * k), null)
        val doc = PDFDocument()
        try {
            val resources = doc.newDictionary()
            val pictures = doc.newDictionary()
            pictures.put("Im0", doc.addImage(Image(EnhanceFixtures.jpeg(page, 92))))
            pictures.put("Im1", doc.addImage(Image(EnhanceFixtures.png(photo))))
            resources.put("XObject", pictures)
            // the photograph drawn again over its place in the scan, as a picture of its own
            val contents = "q 595 0 0 842 0 0 cm /Im0 Do Q q 180 0 0 135 110 ${842 - 585} cm /Im1 Do Q"
            doc.insertPage(-1, doc.addPage(Rect(0f, 0f, 595f, 842f), 0, resources, contents))
            doc.save(f.path, "")
        } finally {
            doc.destroy()
        }
        return f
    }

    private fun mean(b: Bitmap, r: android.graphics.Rect): List<Int> {
        var red = 0L; var green = 0L; var blue = 0L; var n = 0
        for (y in r.top until r.bottom) for (x in r.left until r.right) {
            val p = b.getPixel(x, y)
            red += p shr 16 and 0xFF; green += p shr 8 and 0xFF; blue += p and 0xFF; n++
        }
        return listOf((red / n).toInt(), (green / n).toInt(), (blue / n).toInt())
    }

    private fun darkest(b: Bitmap, r: android.graphics.Rect): Int {
        val lumas = ArrayList<Int>()
        for (y in r.top until r.bottom step 2) for (x in r.left until r.right step 2) {
            val p = b.getPixel(x, y)
            lumas += ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
        lumas.sort()
        return lumas[lumas.size / 200]
    }

    private fun difference(a: Bitmap, b: Bitmap, r: android.graphics.Rect): Double {
        var sum = 0L
        var n = 0
        for (y in r.top until r.bottom) for (x in r.left until r.right) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            sum += abs((p shr 16 and 0xFF) - (q shr 16 and 0xFF)) + abs((p shr 8 and 0xFF) - (q shr 8 and 0xFF)) + abs((p and 0xFF) - (q and 0xFF))
            n += 3
        }
        return sum.toDouble() / n
    }
}
