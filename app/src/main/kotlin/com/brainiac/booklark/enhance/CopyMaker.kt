package com.brainiac.booklark.enhance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.artifex.mupdf.fitz.Matrix
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.PagePicture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarFile
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

/**
 * Makes a copy of a book with all its pictures enhanced, page after page, using what was enhanced already as it was
 * read: [mu] is the book open, [pictures] its pictures enhanced with the model chosen, [scratch] where files are made.
 * A PDF keeps everything but its pictures ([PdfCopy]); a comic becomes a CBZ of its pages, those not enhanced kept as
 * they were in the book; a single picture comes out as that picture.
 */
internal class CopyMaker(private val mu: MuBook, private val pictures: BookPictures, private val scratch: File) {
    /** The copy made: its file, and how many of its pictures were enhanced. */
    class Made(val file: File, val enhanced: Int)

    /** Nothing in the book was worth enhancing with the model chosen. */
    class NothingToEnhance : Exception("None of its pictures needed enhancing: they are sharp enough already")

    /** Pictures needed enhancing, but none of them made it into the copy; [why] says what went wrong first. */
    class NotMade(why: String) : Exception("Its pictures couldn't be enhanced for the copy ($why)")

    /** Pages whose pictures couldn't be enhanced (too large for the phone's memory, say), kept as they were. */
    var skipped = 0
        private set

    /** Why the first page kept as it was couldn't be enhanced. */
    private var failure: String? = null

    /** The copy of the book [source] (its readable file) as [kind], telling [progress] (0..1) as it goes. */
    suspend fun make(kind: CopyPlan.Kind, source: File, progress: (Float) -> Unit): Made = when (kind) {
        CopyPlan.Kind.PDF -> pdf(source, progress)
        CopyPlan.Kind.COMIC -> comic(source, single = false, progress)
        CopyPlan.Kind.PICTURE -> comic(source, single = true, progress)
    }

    // ---- page after page ----

    /** Runs [page] on each of [count] pages with its pictures enhanced, the page held from being trimmed meanwhile. */
    private suspend fun eachPage(count: Int, progress: (Float) -> Unit, page: suspend (Int, List<Pair<PagePicture, File>>) -> Unit) =
        coroutineScope {
            val at = AtomicInteger(0)
            // how far the page being enhanced has got
            val watch = launch { pictures.working.collect { w -> if (w != null) progress(((at.get() + w.done) / count).coerceIn(0f, 1f)) } }
            try {
                for (i in 0 until count) {
                    ensureActive()
                    at.set(i)
                    pictures.holding = i
                    page(i, enhanced(i))
                    progress((i + 1f) / count)
                }
            } finally {
                pictures.holding = null
                watch.cancel()
            }
        }

    /** Page [i]'s pictures enhanced (made now if they weren't), each where it is drawn and its file. */
    private suspend fun enhanced(i: Int): List<Pair<PagePicture, File>> {
        if (!withContext(Dispatchers.IO) { pictures.pages.done(i) }) {
            try {
                pictures.prepare(i)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                throw e
            } catch (e: OutOfMemoryError) {
                skipped++
                if (failure == null) failure = "page ${i + 1}: too large for the phone's memory"
                return emptyList()
            } catch (e: Exception) {
                Log.w(Enhancement.TAG, "page ${i + 1} wasn't enhanced for the copy", e)
                skipped++
                if (failure == null) failure = "page ${i + 1}: ${e.message ?: e.javaClass.simpleName}"
                return emptyList()
            }
        }
        val page = withContext(Dispatchers.IO) { pictures.pages.page(i) } ?: return emptyList()
        return page.pictures.map { p ->
            PagePicture(p.w, p.h, Matrix(p.at[0], p.at[1], p.at[2], p.at[3], p.at[4], p.at[5])) to File(pictures.pages.dir, p.file)
        }
    }

    // ---- PDFs ----

    private suspend fun pdf(source: File, progress: (Float) -> Unit): Made {
        val stamp = System.nanoTime()
        val work = File(scratch, "enhanced-$stamp.work.pdf")
        val out = File(scratch, "enhanced-$stamp.pdf")
        // MuPDF lets one thread at a time use a document
        val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "booklark-enhanced-copy") }.asCoroutineDispatcher()
        try {
            withContext(Dispatchers.IO) { source.copyTo(work, overwrite = true) }
            val copy = withContext(thread) { PdfCopy(work) }
            try {
                eachPage(mu.pageCount(), progress) { i, made -> withContext(thread) { copy.put(i, made) } }
                if (copy.count == 0) throw (copy.problem ?: failure)?.let(::NotMade) ?: NothingToEnhance()
                withContext(thread) { copy.finish(out) }
                return Made(out, copy.count)
            } finally {
                withContext(NonCancellable + thread) { copy.close() }
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            work.delete()
            File(work.path + ".whole").delete()
            thread.close()
        }
    }

    // ---- comics and pictures ----

    private suspend fun comic(source: File, single: Boolean, progress: (Float) -> Unit): Made {
        val stamp = System.nanoTime()
        val count = mu.pageCount()
        val originals = withContext(Dispatchers.IO) { Originals.open(source, single) }
        var enhanced = 0
        var picture: File? = null
        val out = File(scratch, "enhanced-$stamp.cbz")
        try {
            val writer = if (single) null else CopyPlan.ComicWriter(out.outputStream().buffered(1 shl 16), count)
            try {
                eachPage(count, progress) { i, made ->
                    val (file, better) = comicPage(i, made, originals?.takeIf { it.names.size == count })
                    if (better) enhanced++
                    if (writer == null) picture = file
                    else try {
                        withContext(Dispatchers.IO) { file.inputStream().use { writer.add(file.extension, it) } }
                    } finally {
                        file.delete()
                    }
                }
                originals?.info?.let { writer?.extra("ComicInfo.xml", it) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { writer?.close() }
            }
            if (enhanced == 0) throw failure?.let(::NotMade) ?: NothingToEnhance()
            return Made(picture ?: out, enhanced)
        } catch (e: Throwable) {
            out.delete()
            picture?.delete()
            throw e
        } finally {
            if (single) out.delete()
            originals?.close()
        }
    }

    /**
     * Page [i] of a comic as a picture file for the copy, and whether it was enhanced: its enhanced picture ([made]), or
     * else the page as it is in the book ([originals], when it is the picture MuPDF shows), or else drawn anew.
     */
    private suspend fun comicPage(i: Int, made: List<Pair<PagePicture, File>>, originals: Originals?): Pair<File, Boolean> {
        val shown = mu.pictures(i).maxByOrNull { it.width.toLong() * it.height }
        val turn = shown?.let { p -> mu.run { p.image?.orientation ?: 0 } } ?: 0
        val stamp = System.nanoTime()
        made.maxByOrNull { it.first.width.toLong() * it.first.height }?.second?.let { f ->
            return withContext(Dispatchers.IO) { upright(f, turn, File(scratch, "enhanced-page-$stamp.${f.extension}")) } to true
        }
        if (originals != null && shown != null) {
            val bytes = withContext(Dispatchers.IO) { runCatching { originals.bytes(i) }.getOrNull() }
            if (bytes != null && sizeOf(bytes) == shown.width to shown.height) {
                val ext = originals.names[i].substringAfterLast('.', "jpg").lowercase()
                return withContext(Dispatchers.IO) { File(scratch, "enhanced-page-$stamp.$ext").also { it.writeBytes(bytes) } } to false
            }
        }
        // drawn anew: the page's picture as MuPDF has it, or the whole page
        val raster = shown?.let { mu.pixels(it) }
        val opaque = raster?.pixels?.all { it ushr 24 == 0xFF } ?: true
        val bitmap = raster?.let { r -> turned(Bitmap.createBitmap(r.pixels, r.width, r.height, Bitmap.Config.ARGB_8888), turn) }
            ?: mu.bounds(i).let { b -> mu.renderFit(i, (b.width * 2).toInt(), (b.height * 2).toInt(), swapped = false).bitmap }
        return withContext(Dispatchers.IO) {
            try {
                File(scratch, "enhanced-page-$stamp.${if (opaque) "jpg" else "png"}").also { f ->
                    f.outputStream().buffered().use { bitmap.compress(if (opaque) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 92, it) }
                }
            } finally {
                bitmap.recycle()
            }
        } to false
    }

    /** [file] as [out], turned upright as its page shows it when the original picture said to turn it ([turn], EXIF's). */
    private fun upright(file: File, turn: Int, out: File): File {
        if (turn <= 1 || turn > 8) return file.copyTo(out, overwrite = true)
        val decoded = BitmapFactory.decodeFile(file.path) ?: error("${file.name} can't be read")
        val b = turned(decoded, turn)
        try {
            out.outputStream().buffered().use {
                b.compress(if (file.extension == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it)
            }
        } finally {
            b.recycle()
        }
        return out
    }

    /** The size of the picture in [bytes], or null when the phone can't tell. */
    private fun sizeOf(bytes: ByteArray): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }

    /** The pages of a comic's file as they are in it, in reading order, with its ComicInfo.xml ([info]). */
    private class Originals(val names: List<String>, val info: ByteArray?, private val read: (String) -> ByteArray, private val closer: Closeable?) : Closeable {
        fun bytes(i: Int): ByteArray = read(names[i])

        override fun close() { runCatching { closer?.close() } }

        companion object {
            /** [file]'s pages ([single]: it is one picture); null when they can't be read from it. */
            fun open(file: File, single: Boolean): Originals? = runCatching {
                if (single) return Originals(listOf(file.name), null, { file.readBytes() }, null)
                val zip = file.inputStream().use { s -> s.read() == 'P'.code && s.read() == 'K'.code }
                if (zip) {
                    val z = ZipFile(file)
                    val all = z.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
                    val info = all.firstOrNull(CopyPlan::isComicInfo)?.let { n -> z.getInputStream(z.getEntry(n)).use { it.readBytes() } }
                    Originals(CopyPlan.pageEntries(all), info, { n -> z.getInputStream(z.getEntry(n)).use { it.readBytes() } }, z)
                } else {
                    val t = TarFile(file)
                    val entries = t.entries.filter { !it.isDirectory }.associateBy { it.name }
                    val info = entries.keys.firstOrNull(CopyPlan::isComicInfo)?.let { n -> t.getInputStream(entries.getValue(n)).use { it.readBytes() } }
                    Originals(CopyPlan.pageEntries(entries.keys.toList()), info, { n -> t.getInputStream(entries.getValue(n)).use { it.readBytes() } }, t)
                }
            }.onFailure { Log.w(Enhancement.TAG, "the comic's pages can't be read as they are", it) }.getOrNull()
        }
    }

    companion object {
        /** [b] turned as EXIF's [turn] (2–8) says, as phones and MuPDF show it; [b] is let go when a new one is made. */
        fun turned(b: Bitmap, turn: Int): Bitmap {
            val m = android.graphics.Matrix()
            when (turn) {
                2 -> m.setScale(-1f, 1f)
                3 -> m.setRotate(180f)
                4 -> m.setScale(1f, -1f)
                5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }
                6 -> m.setRotate(90f)
                7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
                8 -> m.setRotate(-90f)
                else -> return b
            }
            return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() }
        }
    }
}
