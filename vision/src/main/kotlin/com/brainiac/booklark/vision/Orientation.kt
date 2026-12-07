package com.brainiac.booklark.vision

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/** Which way up a picture is, as the classifier saw it, and how sure it is (0 to 1). */
internal data class Turn(val quarters: Int, val confidence: Float)

/**
 * Tells which way up a page is (upright, or turned a quarter, half or three quarters) with PaddlePaddle's PP-LCNet
 * document orientation classifier.
 */
internal class Orientation(private val page: Model) : AutoCloseable {

    /**
     * How many quarter turns clockwise [picture] needs to stand upright. The classifier looks at the middle of the
     * page, shrunk so its shorter side is 256 pixels.
     */
    fun ofPage(picture: Raster): Turn {
        val s = 256.0 / minOf(picture.width, picture.height)
        val small = picture.scaled(max(SIDE, (picture.width * s).roundToInt()), max(SIDE, (picture.height * s).roundToInt()))
        val middle = small.cropped((small.width - SIDE) / 2, (small.height - SIDE) / 2, SIDE, SIDE)
        val (scores, _) = page.run(planes(listOf(middle), SIDE, SIDE, "RGB", IMAGENET_MEAN, IMAGENET_STD), longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong()))
        val p = softmaxIfNeeded(scores)
        val k = p.indices.maxBy { p[it] }
        // the labels are the angle to turn the picture by against the clock to stand it up
        return Turn(Math.floorMod(-k, 4), p[k])
    }

    override fun close() = page.close()

    private fun softmaxIfNeeded(v: FloatArray): FloatArray {
        if (v.all { it >= 0f } && v.sum() in 0.98f..1.02f) return v
        val m = v.max()
        val e = v.map { exp((it - m).toDouble()) }
        val s = e.sum()
        return FloatArray(v.size) { (e[it] / s).toFloat() }
    }

    private companion object {
        const val SIDE = 224
    }
}
