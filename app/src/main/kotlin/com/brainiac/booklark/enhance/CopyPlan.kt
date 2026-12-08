package com.brainiac.booklark.enhance

import com.artifex.mupdf.fitz.Matrix
import com.brainiac.booklark.core.library.NaturalOrder
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToLong

/**
 * What saving a copy of a book with its pictures enhanced makes, worked out without MuPDF or the phone: what the copy
 * is, roughly how large, and a comic's pages in order.
 */
object CopyPlan {
    /** What the copy of a book is. */
    enum class Kind(val extension: String, val label: String) {
        /** The book's own PDF, its pictures replaced and everything else (text, links, contents) kept. */
        PDF("pdf", "PDF"),

        /** A comic book: its pages' pictures in a zip, in order. */
        COMIC("cbz", "CBZ"),

        /** A single picture. */
        PICTURE("", "picture"),
    }

    /**
     * What the copy of a book of [format] read from [readable] (its own file, or what it was converted into on import)
     * is, with [pages] pages; null: no copy can be made of it (books of flowing text, XPS, SVG).
     */
    fun kindOf(format: String, readable: String, pages: Int = 2): Kind? = when {
        readable.substringAfterLast('.', "").equals("pdf", ignoreCase = true) -> Kind.PDF
        format in COMICS -> Kind.COMIC
        format == "IMAGE" -> if (pages == 1) Kind.PICTURE else Kind.COMIC
        else -> null
    }

    fun copyTitle(title: String) = "$title (enhanced)"

    /**
     * Roughly how many bytes a picture of [w]×[h] pixels made [factor] times larger takes as a JPEG (measured on type
     * and photographs: about 0.26 bytes a pixel twice as large, 0.16 four times; a little more is allowed for).
     */
    fun bytesFor(w: Int, h: Int, factor: Int): Long =
        (w.toDouble() * h * factor * factor * if (factor >= 4) 0.2 else 0.3).roundToLong()

    /**
     * How large the copy of a book of [original] bytes and [pages] pages comes to at most, from the bytes the pictures
     * enhanced on a few of its pages take ([sampled], one a page looked at).
     */
    fun estimate(original: Long, pages: Int, sampled: List<Long>): Long {
        if (sampled.isEmpty() || pages <= 0) return original
        return original + (sampled.sum().toDouble() / sampled.size * pages).roundToLong()
    }

    /** Which pages of a book of [pages] to look at to estimate its copy: up to [n] spread through it. */
    fun samples(pages: Int, n: Int = 8): List<Int> =
        if (pages <= n) (0 until pages).toList() else (0 until n).map { (it * (pages - 1).toLong() / (n - 1)).toInt() }.distinct()

    // ---- comics ----

    /** The pictures MuPDF shows as a comic's pages (by their endings). */
    private val PICTURES = setOf(
        "bmp", "gif", "hdp", "j2k", "jb2", "jbig2", "jp2", "jpeg", "jpg", "jpx", "jxr", "pam", "pbm", "pgm", "pkm",
        "png", "pnm", "ppm", "psd", "tif", "tiff", "wdp", "webp",
    )

    /** The entries of a comic's zip (or tar) holding its pages, in the order its pages are read. */
    fun pageEntries(names: List<String>): List<String> = names
        .filter { !it.endsWith("/") && it.substringAfterLast('.', "").lowercase() in PICTURES }
        .sortedWith(NaturalOrder)

    /** The comic's description for comic apps (ComicInfo.xml), kept in the copy. */
    fun isComicInfo(name: String) = name.substringAfterLast('/').equals("ComicInfo.xml", ignoreCase = true)

    /** What page [i] of [count] is called in a copy: numbered so any app reads them in order ("007.jpg"). */
    fun entryName(i: Int, count: Int, ext: String): String =
        (i + 1).toString().padStart(maxOf(3, count.toString().length), '0') + "." + ext.lowercase()

    /**
     * Writes a comic of [count] pages to [out], page after page as they are [add]ed, then any [extra] files (such as
     * ComicInfo.xml).
     */
    class ComicWriter(out: OutputStream, private val count: Int) : Closeable {
        private val zip = ZipOutputStream(out).apply { setLevel(0) }
        private var pages = 0

        /** The next page: a picture ending in [ext], read from [from]. */
        fun add(ext: String, from: InputStream) {
            // pictures are compressed already: kept as they are
            zip.putNextEntry(ZipEntry(entryName(pages++, count, ext)))
            from.copyTo(zip)
            zip.closeEntry()
        }

        fun extra(name: String, bytes: ByteArray) {
            zip.setLevel(6)
            zip.putNextEntry(ZipEntry(name.substringAfterLast('/')))
            zip.write(bytes)
            zip.closeEntry()
        }

        override fun close() = zip.close()
    }

    private val COMICS = setOf("CBZ", "CBR", "CB7", "CBT")

    // ---- PDF pages ----

    /**
     * Where the pictures of a PDF page's content go, as its operators are read: the current transformation (`cm`),
     * saved and restored (`q`, `Q`). [placed] is where a picture drawn now ends up on the page MuPDF shows (in points,
     * top down), as MuPDF's own drawing puts it, given the page's [page] transform.
     */
    class Placing(private val page: Matrix) {
        private var ctm = Matrix()
        private val saved = ArrayList<Matrix>()

        fun save() { saved += Matrix(ctm) }

        fun restore() { if (saved.isNotEmpty()) ctm = saved.removeAt(saved.size - 1) }

        /** `a b c d e f cm`: the new transformation comes before the current one. */
        fun transform(m: Matrix) { ctm = Matrix(m).concat(ctm) }

        /** The unit square of a picture drawn now, onto the page: PDF's pictures are stored bottom up, so turned over first. */
        fun placed(): Matrix = Matrix(1f, 0f, 0f, -1f, 0f, 1f).concat(ctm).concat(page)
    }
}
