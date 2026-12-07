package com.brainiac.booklark.vision

import java.io.Closeable
import java.io.File

/**
 * Flattens a photographed page that bends, as a book's pages do towards the spine, with UVDoc (PaddleOCR's text
 * image unwarping model, from the pack [OcrPacks.FLATTEN]). The model works out from a small copy how the page is
 * bent, then takes the picture itself back to flat, so what comes out is as sharp as what went in.
 *
 * Not safe to use from several threads at once.
 */
class Flattener(pack: File, threads: Int = Ocr.defaultThreads()) : Closeable {
    private val onnx = Onnx(threads)
    private val model: Model = try {
        onnx.open(File(pack, OcrPacks.FLATTENER))
    } catch (e: Throwable) {
        onnx.close()
        throw e
    }

    /** [page] (a photo cropped to a page, or a page already straightened) made flat, at most [maxSide] on its longer side. */
    fun flatten(page: Raster, maxSide: Int = MAX_SIDE): Raster {
        val input = page.fitted(maxSide, maxSide)
        val w = input.width
        val h = input.height
        val (out, shape) = model.run(planes(listOf(input), w, h, "RGB", ZERO, ONE), longArrayOf(1, 3, h.toLong(), w.toLong()))
        check(shape.size == 4 && shape[1] == 3L) { "The flattener gave back ${shape.toList()}" }
        val ow = shape[3].toInt()
        val oh = shape[2].toInt()
        val plane = ow * oh
        val pixels = IntArray(plane) { i -> Raster.argb(out[i] * 255f, out[plane + i] * 255f, out[2 * plane + i] * 255f) }
        return Raster(ow, oh, pixels)
    }

    override fun close() {
        model.close()
        onnx.close()
    }

    companion object {
        /** The size pages are flattened at on their longer side: about 270 dots an inch for A4, and under half a second. */
        const val MAX_SIDE = 3200

        private val ZERO = floatArrayOf(0f, 0f, 0f)
        private val ONE = floatArrayOf(1f, 1f, 1f)
    }
}
