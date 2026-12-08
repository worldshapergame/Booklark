package com.brainiac.booklark.vision

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.math.min

/**
 * ncnn (Tencent, BSD-3-Clause) in the app's native library `booklark_upscale`, running Real-ESRGAN's compact models:
 * on the phone's GPU through Vulkan when it has a usable one, else on its CPU.
 */
object Ncnn {
    private var loaded = false

    /** Loads the native library: [file] when given (a build for this machine, in tests), else the app's own. */
    @Synchronized
    fun load(file: File? = null) {
        if (loaded) return
        try {
            if (file != null) System.load(file.absolutePath) else System.loadLibrary("booklark_upscale")
        } catch (e: UnsatisfiedLinkError) {
            throw IOException("The picture enhancer couldn't be loaded", e)
        }
        loaded = true
    }

    /** The GPU pictures are made larger on, or null when it is the CPU. */
    @JvmStatic external fun gpu(): String?

    /** Loads a model ([param], ncnn's text, and its [weights]), on the GPU when [gpu] and there is one. Its handle. */
    @JvmStatic external fun open(param: ByteArray, weights: ByteArray, gpu: Boolean, threads: Int): Long

    @JvmStatic external fun onGpu(handle: Long): Boolean

    /** [width]×[height] ARGB pixels made the model's scale times larger, opaque. */
    @JvmStatic external fun run(handle: Long, argb: IntArray, width: Int, height: Int): IntArray

    @JvmStatic external fun close(handle: Long)
}

/** What makes one tile [Upscaler.SCALE] times larger: a model on ncnn, or in tests something plain. */
internal interface TileModel : Closeable {
    val onGpu: Boolean

    /** [width]×[height] ARGB pixels made [Upscaler.SCALE] times larger, opaque. */
    fun run(argb: IntArray, width: Int, height: Int): IntArray
}

/** A model on ncnn: on the GPU when asked and there is one, going on on the CPU if the GPU gives up. */
internal class NcnnModel(
    private val param: ByteArray,
    private val weights: ByteArray,
    gpu: Boolean,
    private val threads: Int,
) : TileModel {
    private var handle = Ncnn.open(param, weights, gpu, threads)

    override val onGpu: Boolean get() = handle != 0L && Ncnn.onGpu(handle)

    override fun run(argb: IntArray, width: Int, height: Int): IntArray {
        check(handle != 0L) { "Closed" }
        return try {
            Ncnn.run(handle, argb, width, height)
        } catch (e: IOException) {
            if (!Ncnn.onGpu(handle)) throw e
            // the GPU gave up (out of memory, a driver's fault): the CPU from here on
            Ncnn.close(handle)
            handle = 0L
            handle = Ncnn.open(param, weights, false, threads)
            Ncnn.run(handle, argb, width, height)
        }
    }

    override fun close() {
        if (handle != 0L) Ncnn.close(handle)
        handle = 0L
    }
}

/**
 * Makes pictures 2 or 4 times larger with one of Real-ESRGAN's compact models, in tiles cut with a margin of the
 * picture around them so no seam shows. Load [Ncnn] first. One picture at a time.
 */
class Upscaler internal constructor(val kind: Kind, private val model: TileModel, private val tile: Int = TILE) : Closeable {
    /** Which model: [FAITHFUL] keeps type and drawings as they were (letters, serifs); [SHARP] makes everything crisp. */
    enum class Kind(val file: String) { FAITHFUL("faithful"), SHARP("sharp") }

    init {
        require(tile >= 2 && tile % 2 == 0) { "Tiles are an even number of pixels" }
    }

    /** On the GPU, or the CPU. */
    val onGpu: Boolean get() = synchronized(this) { model.onGpu }

    /**
     * [picture] made [factor] (2 or 4) times larger. [cancelled] is asked between tiles (a CancellationException
     * then), and [progress] told how much is done. Transparency is made larger apart, smoothly: the models see colour
     * only.
     */
    @Synchronized
    fun upscale(picture: Raster, factor: Int = SCALE, cancelled: () -> Boolean = { false }, progress: (Float) -> Unit = {}): Raster {
        require(factor == 2 || factor == SCALE) { "Only 2 or $SCALE times larger, not $factor" }
        val w = picture.width
        val h = picture.height
        val ow = w * factor
        val oh = h * factor
        val out = IntArray(ow * oh)
        val tiles = ((w + tile - 1) / tile) * ((h + tile - 1) / tile)
        var done = 0
        for (y0 in 0 until h step tile) {
            for (x0 in 0 until w step tile) {
                if (cancelled()) throw CancellationException("Stopped")
                val x1 = min(w, x0 + tile)
                val y1 = min(h, y0 + tile)
                // the tile with a margin around it, so its edges are made from what is really there
                val px0 = maxOf(0, x0 - PAD)
                val py0 = maxOf(0, y0 - PAD)
                val pw = min(w, x1 + PAD) - px0
                val ph = min(h, y1 + PAD) - py0
                val part = IntArray(pw * ph)
                for (y in 0 until ph) System.arraycopy(picture.pixels, (py0 + y) * w + px0, part, y * pw, pw)
                val big = model.run(part, pw, ph)
                check(big.size == pw * ph * SCALE * SCALE) { "The model gave ${big.size} pixels for a ${pw}×$ph tile" }
                val bw = pw * SCALE
                // its middle, at the size wanted: as it came, or each 2×2 averaged into one for twice as large
                for (y in (y0 - py0) * factor until (y1 - py0) * factor) {
                    val row = (py0 * factor + y) * ow + px0 * factor
                    if (factor == SCALE) {
                        val from = (x0 - px0) * SCALE
                        System.arraycopy(big, y * bw + from, out, row + from, (x1 - x0) * SCALE)
                    } else {
                        for (x in (x0 - px0) * factor until (x1 - px0) * factor) out[row + x] = average(big, bw, x * 2, y * 2)
                    }
                }
                done++
                progress(done.toFloat() / tiles)
            }
        }
        if (picture.pixels.any { it ushr 24 != 0xFF }) {
            // transparency: the alpha channel as a grey picture, made larger smoothly, put back
            val alpha = Raster(w, h, IntArray(w * h) { val a = picture.pixels[it] ushr 24; (0xFF shl 24) or (a shl 16) or (a shl 8) or a })
                .scaled(ow, oh).pixels
            for (i in out.indices) out[i] = (out[i] and 0xFFFFFF) or ((alpha[i] and 0xFF) shl 24)
        }
        return Raster(ow, oh, out)
    }

    @Synchronized
    override fun close() = model.close()

    companion object {
        /** How much larger the models make pictures. */
        const val SCALE = 4

        /** The tile's side and the margin of picture around it, in the picture's pixels. */
        const val TILE = 192
        const val PAD = 16

        /** The model [kind] from [dir] (its `<kind>.param` and `.bin`), on the GPU when [gpu] and there is one. */
        fun open(dir: File, kind: Kind, gpu: Boolean = true, threads: Int = Ocr.defaultThreads()): Upscaler =
            open(File(dir, kind.file + ".param").readBytes(), File(dir, kind.file + ".bin").readBytes(), kind, gpu, threads)

        fun open(param: ByteArray, weights: ByteArray, kind: Kind, gpu: Boolean = true, threads: Int = Ocr.defaultThreads()): Upscaler =
            Upscaler(kind, NcnnModel(param, weights, gpu, threads))

        private fun average(p: IntArray, w: Int, x: Int, y: Int): Int {
            val a = p[y * w + x]
            val b = p[y * w + x + 1]
            val c = p[(y + 1) * w + x]
            val d = p[(y + 1) * w + x + 1]
            fun ch(s: Int) = ((a shr s and 0xFF) + (b shr s and 0xFF) + (c shr s and 0xFF) + (d shr s and 0xFF) + 2) / 4
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}
