package com.brainiac.booklark

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.OutlineIterator
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFObject
import com.artifex.mupdf.fitz.Rect
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.enhance.CopyMaker
import com.brainiac.booklark.enhance.CopyPlan
import com.brainiac.booklark.enhance.Enhancement
import com.brainiac.booklark.vision.UpscalePlan
import com.brainiac.booklark.vision.Upscaler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Saving a copy of a book with its pictures enhanced, on the phone: a PDF keeps its text, links, contents and other
 * pictures, with the picture of type (drawn on two pages, one image) replaced once by its enhanced copy and the old
 * one gone; a comic becomes a CBZ whose page of type is enhanced and whose photograph is kept byte for byte; a book
 * with nothing worth enhancing says so instead of making a copy.
 */
@RunWith(AndroidJUnit4::class)
class EnhanceCopyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val storage = Storage(context)
    private val dir = File(context.cacheDir, "enhance-copy-test").apply { deleteRecursively(); mkdirs() }

    private fun book(f: File, format: String) = BookEntity(
        folderId = null, title = "Copy", format = format, fileName = f.name, openName = f.name, originalName = f.name,
        size = f.length(), contentHash = "enhance-copy-test-" + System.nanoTime(),
    )

    /** The copy of [f] as [kind] made with the Faithful model, and the book it was made of (to be forgotten). */
    private suspend fun copy(f: File, format: String, kind: CopyPlan.Kind): Pair<CopyMaker.Made, BookEntity> {
        val book = book(f, format)
        val enhancement = Enhancement(context, storage)
        MuBook.open(f, MuBook.mimeFor(null)).use { mu ->
            assertEquals(kind, enhancement.copyKind(book, mu))
            val pictures = enhancement.open(book, mu, Upscaler.Kind.FAITHFUL)
            try {
                val progress = ArrayList<Float>()
                val started = System.nanoTime()
                val made = CopyMaker(mu, pictures, dir).make(kind, f) { progress += it }
                Log.i(TAG, "${f.name} copied in %.2f s".format((System.nanoTime() - started) / 1e9))
                assertEquals(1f, progress.last(), 0f)
                assertTrue(progress.zipWithNext().all { (a, b) -> b >= a - 0.001f })
                return made to book
            } finally {
                pictures.close()
            }
        }
    }

    @Test fun aPdfKeepsEverythingButItsPictureOfType() = runBlocking<Unit> {
        val pdf = twoPages(File(dir, "scan.pdf"))
        val (made, book) = copy(pdf, "PDF", CopyPlan.Kind.PDF)
        try {
            // one image drawn on two pages: replaced once
            assertEquals(1, made.enhanced)
            val was = Document.openDocument(pdf.path).asPDF()
            val now = Document.openDocument(made.file.path).asPDF()
            try {
                assertEquals(2, now.countPages())
                for (i in 0 until 2) {
                    assertEquals("page ${i + 1}'s text", text(was, i), text(now, i))
                }
                assertEquals("https://example.org/dickens", now.loadPage(0).links.single().uri)
                assertEquals(listOf("A tale", "Its second page"), now.loadOutline().map { it.title })

                // the type four times larger, the photograph as it was, on both pages
                val pictures = images(now)
                assertTrue(pictures.toString(), (TYPE_W * 4 to TYPE_H * 4) in pictures)
                assertTrue(pictures.toString(), (180 to 135) in pictures)
                // and the old picture of type gone from the file
                assertTrue(pictures.toString(), (TYPE_W to TYPE_H) !in pictures)
                val res = { d: PDFDocument, i: Int -> d.findPage(i).getInheritable("Resources").get("XObject") }
                assertEquals(TYPE_W * 4, now.loadImage(res(now, 1).get("Im0")).width)
                assertEquals(180, now.loadImage(res(now, 0).get("Im1")).width)
            } finally {
                was.destroy()
                now.destroy()
            }

            // drawn: the text and the bar exactly as before, the picture sharper
            MuBook.open(pdf, "application/pdf").use { a ->
                MuBook.open(made.file, "application/pdf").use { b ->
                    val bounds = a.bounds(0)
                    val plain = a.renderArea(0, bounds, 2f, 0, 0, (bounds.width * 2).toInt(), (bounds.height * 2).toInt()).bitmap
                    val copied = b.renderArea(0, bounds, 2f, 0, 0, (bounds.width * 2).toInt(), (bounds.height * 2).toInt()).bitmap
                    for (r in listOf(android.graphics.Rect(180, 2 * 102, 820, 2 * 152), android.graphics.Rect(180, 2 * 172, 820, 2 * 212))) {
                        for (y in r.top until r.bottom) for (x in r.left until r.right) {
                            if (plain.getPixel(x, y) != copied.getPixel(x, y)) fail("($x, $y) changed")
                        }
                    }
                    val picture = android.graphics.Rect(2 * 100 + 8, 2 * 442 + 8, 2 * 500 - 8, 2 * 742 - 8)
                    var differ = 0
                    for (y in picture.top until picture.bottom step 2) for (x in picture.left until picture.right step 2) {
                        if (plain.getPixel(x, y) != copied.getPixel(x, y)) differ++
                    }
                    assertTrue("$differ pixels of the picture differ", differ > 1000)
                }
            }
            Log.i(TAG, "PDF: ${pdf.length()} bytes, copy ${made.file.length()}")
        } finally {
            made.file.delete()
            Enhancement.forget(storage, book)
        }
    }

    @Test fun aComicBecomesACbzWithItsPhotographKept() = runBlocking<Unit> {
        val photo = EnhanceFixtures.png(EnhanceFixtures.photo())
        val cbz = File(dir, "comic.cbz")
        ZipOutputStream(cbz.outputStream()).use { z ->
            for ((name, bytes) in listOf(
                "Tale/page10.png" to photo,
                "Tale/page2.jpg" to EnhanceFixtures.jpeg(EnhanceFixtures.typePicture()),
                "Tale/ComicInfo.xml" to "<ComicInfo><Title>A tale</Title></ComicInfo>".toByteArray(),
            )) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        val factor = MuBook.open(cbz, null).use { mu ->
            val p = mu.pictures(0).single()
            UpscalePlan.factor(p.width, p.height, p.widthPt, p.heightPt)
        }
        assertTrue("a page of type at $factor", factor > 1)
        val (made, book) = copy(cbz, "CBZ", CopyPlan.Kind.COMIC)
        try {
            assertEquals(1, made.enhanced)
            assertEquals("cbz", made.file.extension)
            ZipFile(made.file).use { z ->
                assertEquals(listOf("001.jpg", "002.png", "ComicInfo.xml"), z.entries().toList().map { it.name })
                val first = z.getInputStream(z.getEntry("001.jpg")).use { it.readBytes() }
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(first, 0, first.size, o)
                assertEquals(TYPE_W * factor, o.outWidth)
                assertEquals(TYPE_H * factor, o.outHeight)
                assertArrayEquals(photo, z.getInputStream(z.getEntry("002.png")).use { it.readBytes() })
                assertTrue(String(z.getInputStream(z.getEntry("ComicInfo.xml")).use { it.readBytes() }).contains("A tale"))
            }
            // and it reads as a comic of the same two pages
            MuBook.open(made.file, null).use { assertEquals(2, it.pageCount()) }
        } finally {
            made.file.delete()
            Enhancement.forget(storage, book)
        }
    }

    @Test fun nothingWorthEnhancingMakesNoCopy() = runBlocking<Unit> {
        val pdf = File(dir, "photo.pdf")
        val doc = PDFDocument()
        try {
            val res = doc.newDictionary()
            val xobjects = doc.newDictionary()
            xobjects.put("Im1", doc.addImage(Image(EnhanceFixtures.png(EnhanceFixtures.photo()))))
            res.put("XObject", xobjects)
            doc.insertPage(-1, doc.addPage(Rect(0f, 0f, 595f, 842f), 0, res, "q 180 0 0 135 110 455 cm /Im1 Do Q"))
            doc.save(pdf.path, "")
        } finally {
            doc.destroy()
        }
        var book: BookEntity? = null
        try {
            copy(pdf, "PDF", CopyPlan.Kind.PDF).also { book = it.second }
            fail("a copy was made")
        } catch (e: CopyMaker.NothingToEnhance) {
            assertTrue(e.message!!.contains("sharp enough"))
        } finally {
            book?.let { Enhancement.forget(storage, it) }
        }
        // nothing left behind
        assertTrue(dir.listFiles()!!.none { it.name.startsWith("enhanced-") })
    }

    private fun text(d: PDFDocument, i: Int): String {
        val page = d.loadPage(i)
        try {
            return page.toStructuredText().asText().trim()
        } finally {
            page.destroy()
        }
    }

    /** The size of every image in [d]'s file. */
    private fun images(d: PDFDocument): Set<Pair<Int, Int>> {
        val found = HashSet<Pair<Int, Int>>()
        for (n in 1 until d.countObjects()) {
            // a stream is known by its reference only
            val o: PDFObject = runCatching { d.newIndirect(n, 0) }.getOrNull() ?: continue
            if (o.isStream && o.get("Subtype")?.asName() == "Image") found += o.get("Width").asInteger() to o.get("Height").asInteger()
        }
        return found
    }

    /**
     * Two A4 pages: on the first, the type picture at 72 ppi as a JPEG, a photograph, a line of text with a link, a bar;
     * on the second, the same picture of type (the same image) and a line of text. Contents name both pages.
     */
    private fun twoPages(f: File): File {
        val doc = PDFDocument()
        try {
            val type = doc.addImage(Image(EnhanceFixtures.jpeg(EnhanceFixtures.typePicture())))
            val font = doc.addSimpleFont(Font("Times-Roman"), 0)
            fun resources(vararg pictures: Pair<String, PDFObject>) = doc.newDictionary().also { r ->
                val x = doc.newDictionary()
                for ((name, o) in pictures) x.put(name, o)
                r.put("XObject", x)
                r.put("Font", doc.newDictionary().also { it.put("F1", font) })
            }
            val first = resources("Im0" to type, "Im1" to doc.addImage(Image(EnhanceFixtures.png(EnhanceFixtures.photo()))))
            doc.insertPage(
                -1,
                doc.addPage(
                    Rect(0f, 0f, 595f, 842f), 0, first,
                    "q 400 0 0 300 100 100 cm /Im0 Do Q q 180 0 0 135 110 455 cm /Im1 Do Q " +
                        "BT /F1 30 Tf 100 700 Td (Enhanced pictures) Tj ET 0.1 0.3 0.8 rg 100 640 300 20 re f",
                ),
            )
            doc.insertPage(-1, doc.addPage(Rect(0f, 0f, 595f, 842f), 0, resources("Im0" to type), "q 400 0 0 300 100 100 cm /Im0 Do Q BT /F1 24 Tf 100 700 Td (The same picture) Tj ET"))
            val page = doc.loadPage(0)
            page.createLink(Rect(100f, 100f, 400f, 140f), "https://example.org/dickens")
            page.destroy()
            val outline = doc.outlineIterator()
            outline.insert(OutlineIterator.OutlineItem("A tale", "#page=1", false))
            outline.insert(OutlineIterator.OutlineItem("Its second page", "#page=2", false))
            outline.destroy()
            doc.save(f.path, "")
        } finally {
            doc.destroy()
        }
        return f
    }

    private companion object {
        const val TAG = "EnhanceCopyTest"
        const val TYPE_W = EnhanceFixtures.TYPE_W
        const val TYPE_H = EnhanceFixtures.TYPE_H
    }
}
