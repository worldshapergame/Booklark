package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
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
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

/**
 * Enhancing a book's pictures as it is read, on the phone: a PDF page with a poorly scanned picture of type (72 ppi,
 * JPEG), a photograph-like picture, real text and a coloured bar. With the Faithful model the type picture is made
 * four times larger and drawn in place of the original, closer to the page as it was printed; the photograph is left
 * alone; the text and the bar are drawn exactly as before.
 */
@RunWith(AndroidJUnit4::class)
class EnhanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun picturesOfTypeAreDrawnSharperAndNothingElseChanges() = runBlocking {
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
            // the type picture: closer to the page as printed (drawn sharp at this size)
            val box = area(100f, 100f, 500f, 400f)
            val printed = Bitmap.createScaledBitmap(typePicture(TYPE_W * 4, TYPE_H * 4), box.width(), box.height(), true)
            val atPlace = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(printed, box.left.toFloat(), box.top.toFloat(), null) }
            val inner = android.graphics.Rect(box.left + 6, box.top + 6, box.right - 6, box.bottom - 6)
            val was = difference(plain, atPlace, inner)
            val now = difference(enhanced, atPlace, inner)
            Log.i(TAG, "away from the printed picture: %.2f as it was, %.2f enhanced".format(was, now))
            assertTrue("enhanced %.2f against %.2f".format(now, was), now < was * 0.9)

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

    /** Type set in a picture [w]×[h] pixels (the same lines at any size). */
    private fun typePicture(w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFFF6F2E8.toInt())
        val k = w / TYPE_W.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E1E1E.toInt(); typeface = Typeface.SERIF; textSize = 15f * k }
        var y = 28f * k
        for (line in LINES) {
            c.drawText(line, 14f * k, y, p)
            y += 22f * k
        }
        return b
    }

    /** One A4 page: the type picture at 72 ppi as a JPEG, a noisy photograph-like picture, a line of text and a bar. */
    private fun page(f: File): File {
        val jpeg = ByteArrayOutputStream().also { typePicture(TYPE_W, TYPE_H).compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
        val rnd = Random(7)
        val photo = Bitmap.createBitmap(180, 135, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val r = (x * 255 / width + rnd.nextInt(-40, 40)).coerceIn(0, 255)
                val g = (y * 255 / height + rnd.nextInt(-40, 40)).coerceIn(0, 255)
                val bl = ((x + y) * 128 / (width + height) + rnd.nextInt(-40, 40)).coerceIn(0, 255)
                setPixel(x, y, (0xFF shl 24) or (r shl 16) or (g shl 8) or bl)
            }
        }
        val png = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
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
        const val TYPE_W = 400
        const val TYPE_H = 300
        const val PAGE_H = 842f
        val LINES = listOf(
            "It was the best of times, it was the worst",
            "of times, it was the age of wisdom, it was",
            "the age of foolishness, it was the epoch of",
            "belief, it was the epoch of incredulity, it",
            "was the season of Light, it was the season",
            "of Darkness, it was the spring of hope, it",
            "was the winter of despair, we had everything",
            "before us, we had nothing before us, we were",
            "all going direct to Heaven, we were all going",
            "direct the other way.",
            "",
            "   A. Dickens, 1859",
        )
    }
}
