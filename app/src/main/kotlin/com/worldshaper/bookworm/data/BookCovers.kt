package com.worldshaper.bookworm.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.worldshaper.bookworm.core.cover.CoverFinder
import com.worldshaper.bookworm.core.meta.BookMeta
import com.worldshaper.bookworm.core.meta.EpubMeta
import com.worldshaper.bookworm.doc.Conversions
import com.worldshaper.bookworm.doc.MuBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Finds a book's own cover: the cover image an EPUB names, or else the first of its opening pages that is a picture.
 * Blank leaves are skipped, and a book that opens with text alone gets no image, so the library draws a generated
 * cover for it (see [CoverFinder]).
 */
object BookCovers {
    /** Width of the stored cover images, in pixels. */
    const val WIDTH = 420

    /** A cover found in the book: [page] is the page it shows, or [DECLARED] for the image an EPUB names. */
    class Found(val image: Bitmap, val page: Int)

    const val DECLARED = -1

    /** The metadata in an EPUB's package file, or null when [file] has none. */
    fun epubMeta(file: File): BookMeta? {
        val container = Conversions.zipEntry(file, "META-INF/container.xml")?.toString(Charsets.UTF_8) ?: return null
        val opfPath = EpubMeta.opfPath(container) ?: return null
        val opf = Conversions.zipEntry(file, opfPath)?.toString(Charsets.UTF_8) ?: return null
        return EpubMeta.parse(opf, opfPath)
    }

    /** The image an EPUB names as its cover, decoded about [WIDTH] wide, unless it is missing or blank. */
    fun declared(file: File, meta: BookMeta): Bitmap? {
        val bytes = meta.coverPath?.let { Conversions.zipEntry(file, it) } ?: return null
        val image = decodeScaled(bytes, WIDTH) ?: return null
        if (lookOf(image).kind == CoverFinder.Kind.BLANK) { image.recycle(); return null }
        return image
    }

    /**
     * The cover among the first pages of [book] (which has [pages] pages), or null when it opens with no picture.
     * Pages are drawn one at a time and the search stops at the first answer, so a book with a cover on its first
     * page costs a single page.
     */
    suspend fun find(book: MuBook, pages: Int): Found? {
        val looks = ArrayList<CoverFinder.Look>()
        for (i in 0 until minOf(pages, CoverFinder.PAGES)) {
            val image = runCatching { book.render(i, WIDTH) }.getOrElse { e ->
                Log.w("BookCovers", "page $i could not be drawn", e)
                return null
            }
            looks += withContext(Dispatchers.Default) { lookOf(image) }
            if (CoverFinder.choose(looks) == i) return Found(image, i)
            image.recycle()
        }
        return null
    }

    /** What [image] looks like, as if laid on white paper. */
    fun lookOf(image: Bitmap): CoverFinder.Look {
        val w = image.width
        val h = image.height
        val px = IntArray(w * h)
        image.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 255) continue
            // over white: each channel moves toward 255 by how see-through the pixel is
            fun over(v: Int) = (v * a + 255 * (255 - a)) / 255
            px[i] = (0xFF shl 24) or (over(c shr 16 and 0xFF) shl 16) or (over(c shr 8 and 0xFF) shl 8) or over(c and 0xFF)
        }
        return CoverFinder.look(px, w, h)
    }

    /** Decodes an image file's [bytes] at the smallest power-of-two scale that is still at least [width] wide. */
    fun decodeScaled(bytes: ByteArray, width: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
