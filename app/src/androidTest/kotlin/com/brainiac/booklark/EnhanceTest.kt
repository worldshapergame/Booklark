package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.Rect
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.enhance.Enhancement
import com.brainiac.booklark.vision.Upscaler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * Enhancing a book's pictures as it is read, on the phone: a PDF page with a poorly scanned picture of type (72 ppi,
 * JPEG), a photograph-like picture, real text and a coloured bar. With the Faithful model the type picture is made
 * four times larger and drawn in place of the original, closer to the page as it was printed; the photograph is left
 * alone; the text and the bar are drawn exactly as before.
 */
@RunWith(AndroidJUnit4::class)
class EnhanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun picturesOfTypeAreDrawnSharperAndNothingElseChanges() = runBlocking<Unit> {
        val dir = File(context.cacheDir, "enhance-test").apply { deleteRecursively(); mkdirs() }
        val pdf = page(File(dir, "scan.pdf"))
        val storage = Storage(context)
        val book = BookEntity(
            folderId = null, title = "Scan", format = "PDF", fileName = pdf.name, openName = pdf.name, originalName = pdf.name,
            size = pdf.length(), contentHash = "enhance-test-" + System.nanoTime(),
        )
        val enhancement = Enhancement(context, storage)
        MuBook.open(pdf, "application/pdf").use { mu ->
            val found = mu.pictures(0)
            assertEquals(2, found.size)
            val type = found.single { it.width == TYPE_W }
            assertEquals(400f, type.widthPt, 0.01f)
            assertEquals(300f, type.heightPt, 0.01f)

            val pictures = enhancement.open(book, mu, Upscaler.Kind.FAITHFUL)
            mu.swaps = pictures
            val before = mu.looks.value.of(0)
            val started = System.nanoTime()
            pictures.prepare(0)
            Log.i(TAG, "page enhanced on ${enhancement.runsOn()?.ifEmpty { "the CPU" }} in %.2f s".format((System.nanoTime() - started) / 1e9))
            assertNotEquals(before, mu.looks.value.of(0))

            // only the type picture was made larger (the photograph is left as it is with this model), four times
            val made = pictures.on(0)!!.pictures
            assertEquals(1, made.size)
            assertEquals(TYPE_W, made[0].w)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(File(pictures.pages.dir, made[0].file).path, opts)
            assertEquals(TYPE_W * 4, opts.outWidth)
            assertEquals(TYPE_H * 4, opts.outHeight)

            // the page drawn at 3 pixels a point, with and without the copy
            val bounds = mu.bounds(0)
            val scale = 3f
            val w = (bounds.width * scale).toInt()
            val h = (bounds.height * scale).toInt()
            val plain = mu.renderArea(0, bounds, scale, 0, 0, w, h, swapped = false).bitmap
            val enhanced = mu.renderArea(0, bounds, scale, 0, 0, w, h).bitmap

            // text, bar and photograph: the same pixels
            fun area(x0: Float, y0: Float, x1: Float, y1: Float) = android.graphics.Rect(
                (x0 * scale).toInt(), ((PAGE_H - y1) * scale).toInt(), (x1 * scale).toInt(), ((PAGE_H - y0) * scale).toInt(),
            )
            for (r in listOf(area(90f, 690f, 400f, 740f), area(90f, 630f, 410f, 670f), area(110f, 460f, 290f, 590f))) {
                assertEquals("$r unchanged", 0.0, difference(plain, enhanced, r), 0.0)
            }
            // the type picture: closer in its shapes to the page as printed (drawn sharp at this size). Likeness of
            // structure, not the pixels' mean difference, which a blur wins wherever a letter's edge is half a pixel out
            val box = area(100f, 100f, 500f, 400f)
            val printed = Bitmap.createScaledBitmap(EnhanceFixtures.typePicture(TYPE_W * 4, TYPE_H * 4), box.width(), box.height(), true)
            val atPlace = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(printed, box.left.toFloat(), box.top.toFloat(), null) }
            val inner = android.graphics.Rect(box.left + 6, box.top + 6, box.right - 6, box.bottom - 6)
            val was = likeness(plain, atPlace, inner)
            val now = likeness(enhanced, atPlace, inner)
            val on = enhancement.runsOn()?.ifEmpty { "the CPU" }
            Log.i(TAG, "likeness to the printed picture: %.3f as it was, %.3f enhanced (on %s)".format(was, now, on))
            assertTrue("enhanced %.3f against %.3f, on %s".format(now, was, on), now > was + 0.03)

            // the swap holds whatever the zoom and the part of the page drawn (a close-up of the picture's corner)
            val close = mu.renderArea(0, bounds, 6f, (100 * 6), ((PAGE_H - 400) * 6).toInt(), 400, 300).bitmap
            val closePlain = mu.renderArea(0, bounds, 6f, (100 * 6), ((PAGE_H - 400) * 6).toInt(), 400, 300, swapped = false).bitmap
            assertTrue(difference(close, closePlain, android.graphics.Rect(0, 0, 400, 300)) > 1.0)

            // recorded as done, so it isn't done again
            assertTrue(pictures.pages.done(0))
            pictures.close()
            mu.swaps = null
        }
        Enhancement.forget(storage, book)
    }

    /**
     * The structural likeness (SSIM) of [a]'s and [b]'s brightness in [r], averaged over 8×8 windows 4 pixels apart:
     * 1 for the same picture, lower as shapes differ.
     */
    private fun likeness(a: Bitmap, b: Bitmap, r: android.graphics.Rect): Double {
        fun light(bitmap: Bitmap): DoubleArray {
            val px = IntArray(r.width() * r.height())
            bitmap.getPixels(px, 0, r.width(), r.left, r.top, r.width(), r.height())
            return DoubleArray(px.size) { val p = px[it]; ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000.0 }
        }
        val la = light(a)
        val lb = light(b)
        val c1 = (0.01 * 255) * (0.01 * 255)
        val c2 = (0.03 * 255) * (0.03 * 255)
        var total = 0.0
        var count = 0
        for (y0 in 0..r.height() - 8 step 4) for (x0 in 0..r.width() - 8 step 4) {
            var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
            for (y in y0 until y0 + 8) for (x in x0 until x0 + 8) {
                val p = la[y * r.width() + x]
                val q = lb[y * r.width() + x]
                sa += p; sb += q; saa += p * p; sbb += q * q; sab += p * q
            }
            val ma = sa / 64
            val mb = sb / 64
            val va = saa / 64 - ma * ma
            val vb = sbb / 64 - mb * mb
            val cov = sab / 64 - ma * mb
            total += (2 * ma * mb + c1) * (2 * cov + c2) / ((ma * ma + mb * mb + c1) * (va + vb + c2))
            count++
        }
        return total / count
    }

    /** Mean difference of the pixels of [a] and [b] in [r], over the three colours. */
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

    /** One A4 page: the type picture at 72 ppi as a JPEG, a noisy photograph-like picture, a line of text and a bar. */
    private fun page(f: File): File {
        val jpeg = EnhanceFixtures.jpeg(EnhanceFixtures.typePicture(TYPE_W, TYPE_H))
        val png = EnhanceFixtures.png(EnhanceFixtures.photo())
        val doc = PDFDocument()
        try {
            val resources = doc.newDictionary()
            val pictures = doc.newDictionary()
            pictures.put("Im0", doc.addImage(Image(jpeg)))
            pictures.put("Im1", doc.addImage(Image(png)))
            resources.put("XObject", pictures)
            val fonts = doc.newDictionary()
            fonts.put("F1", doc.addSimpleFont(Font("Times-Roman"), 0))
            resources.put("Font", fonts)
            val contents = "q 400 0 0 300 100 100 cm /Im0 Do Q " +
                "q 180 0 0 135 110 455 cm /Im1 Do Q " +
                "BT /F1 30 Tf 100 700 Td (Enhanced pictures) Tj ET " +
                "0.1 0.3 0.8 rg 100 640 300 20 re f"
            doc.insertPage(-1, doc.addPage(Rect(0f, 0f, 595f, PAGE_H), 0, resources, contents))
            doc.save(f.path, "")
        } finally {
            doc.destroy()
        }
        return f
    }

    private companion object {
        const val TAG = "EnhanceTest"
        const val TYPE_W = EnhanceFixtures.TYPE_W
        const val TYPE_H = EnhanceFixtures.TYPE_H
        const val PAGE_H = 842f
    }
}
