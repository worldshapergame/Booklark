package com.brainiac.booklark.scan

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.brainiac.booklark.core.scan.ScanPhoto
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.vision.Flattener
import com.brainiac.booklark.vision.OcrPacks
import com.brainiac.booklark.vision.PagePrep
import com.brainiac.booklark.vision.Point
import com.brainiac.booklark.vision.Quad
import com.brainiac.booklark.vision.Raster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Makes the photos of a scan into its pages ([PagePrep]), one at a time on a thread of its own: each page kept as a
 * JPEG beside the photo, named for the photo's revision, so a page changed is made again and never mixed up with
 * what it was. Flattens bent pages when the flattener has been downloaded, letting go of it a while after.
 */
class Scanner(private val models: VoiceModels) {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "booklark-scan").apply { priority = Thread.NORM_PRIORITY - 1 } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val lock = Mutex()
    private var flattener: Flattener? = null
    private var idle: Job? = null

    /** What making a photo into its pages came to. */
    class Made(val pages: Int, val quad: List<Float>?, val bent: Boolean, val flattened: Boolean)

    /** Makes [photo] of the scan in [dir] into its pages, written beside it. */
    suspend fun make(dir: File, photo: ScanPhoto): Made = lock.withLock {
        withContext(thread) {
            val picture = decode(File(dir, photo.file), MAX_PHOTO)
            val (raster, scale) = picture
            val quad = photo.quad?.let { q -> Quad(Point(q[0], q[1]), Point(q[2], q[3]), Point(q[4], q[5]), Point(q[6], q[7])).scaled(scale, scale) }
            val bentAsked = photo.bent
            val flat = if (bentAsked != false && models.installed(OcrPacks.FLATTEN)) flattener() else null
            val made = try {
                PagePrep.prepare(
                    raster,
                    PagePrep.Options(
                        quad = quad, bent = bentAsked, turn = photo.turn, clean = photo.clean,
                        split = PagePrep.Split.valueOf(photo.split.name), focal = photo.focal?.times(scale),
                    ),
                    flat,
                )
            } finally {
                release()
            }
            for ((i, page) in made.pages.withIndex()) writeJpeg(page, File(dir, photo.pageFile(i)), QUALITY)
            val q = made.quad?.scaled(1 / scale, 1 / scale)?.corners?.flatMap { listOf(it.x, it.y) }
            Made(made.pages.size, q, made.bent, made.flattened)
        }
    }

    private fun flattener(): Flattener {
        idle?.cancel()
        return flattener ?: Flattener(models.dir(OcrPacks.FLATTEN), threads = 2).also { flattener = it }
    }

    /** The flattener holds about 60 MB: let go of a while after the last page. */
    private fun release() {
        idle?.cancel()
        idle = scope.launch {
            delay(IDLE_MS)
            lock.withLock {
                flattener?.close()
                flattener = null
            }
        }
    }

    companion object {
        /** Photos are looked at no larger than this on their longer side (a 12 MP photo is, about). */
        const val MAX_PHOTO = 4096
        const val QUALITY = 85
        private const val IDLE_MS = 90_000L

        /**
         * The photo in [file] as a [Raster], stood as its EXIF says, at most [maxSide] on its longer side (halved as
         * often as needed), and how much smaller than the photo it is (1: as large).
         */
        fun decode(file: File, maxSide: Int): Pair<Raster, Float> {
            val (bmp, scale) = bitmap(file, maxSide)
            try {
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                return Raster(bmp.width, bmp.height, pixels) to scale
            } finally {
                bmp.recycle()
            }
        }

        /** The photo in [file] as a bitmap, as [decode] has it. */
        fun bitmap(file: File, maxSide: Int): Pair<Bitmap, Float> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not a picture" }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
            val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: error("The picture couldn't be read")
            val turn = runCatching { ExifInterface(file.path).rotationDegrees }.getOrDefault(0)
            val bmp = if (turn == 0) decoded else {
                val m = Matrix().apply { postRotate(turn.toFloat()) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also { if (it != decoded) decoded.recycle() }
            }
            return bmp to 1f / sample
        }

        /** The size of the photo in [file], stood as its EXIF says. */
        fun size(file: File): Pair<Int, Int>? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val turn = runCatching { ExifInterface(file.path).rotationDegrees }.getOrDefault(0)
            return if (turn % 180 == 0) bounds.outWidth to bounds.outHeight else bounds.outHeight to bounds.outWidth
        }

        fun writeJpeg(picture: Raster, file: File, quality: Int) {
            val bmp = Bitmap.createBitmap(picture.pixels, picture.width, picture.height, Bitmap.Config.ARGB_8888)
            try {
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            } finally {
                bmp.recycle()
            }
        }
    }
}
