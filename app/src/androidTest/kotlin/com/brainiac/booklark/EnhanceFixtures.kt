package com.brainiac.booklark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** Pictures for the tests of enhancing: type poorly scanned, and a noisy photograph-like picture. */
internal object EnhanceFixtures {
    const val TYPE_W = 400
    const val TYPE_H = 300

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

    /**
     * Type set in a picture [w]×[h] pixels: the same lines at any size, each letter where it is at every other size
     * (letters placed between pixels and spaced as the font says, not fitted to this size's pixels), as a page is
     * printed once and scanned at one resolution or another.
     */
    fun typePicture(w: Int = TYPE_W, h: Int = TYPE_H): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFFF6F2E8.toInt())
        val k = w / TYPE_W.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = 0xFF1E1E1E.toInt(); typeface = Typeface.SERIF; textSize = 15f * k
        }
        var y = 28f * k
        for (line in LINES) {
            c.drawText(line, 14f * k, y, p)
            y += 22f * k
        }
        return b
    }

    /** A photograph-like picture: colours that vary smoothly, with grain. */
    fun photo(w: Int = 180, h: Int = 135): Bitmap {
        val rnd = Random(7)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val r = (x * 255 / width + rnd.nextInt(-40, 40)).coerceIn(0, 255)
                val g = (y * 255 / height + rnd.nextInt(-40, 40)).coerceIn(0, 255)
                val bl = ((x + y) * 128 / (width + height) + rnd.nextInt(-40, 40)).coerceIn(0, 255)
                setPixel(x, y, (0xFF shl 24) or (r shl 16) or (g shl 8) or bl)
            }
        }
    }

    fun jpeg(b: Bitmap, quality: Int = 75): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
