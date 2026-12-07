package com.brainiac.booklark

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The launcher icon's layers as the phone draws them: inside the safe circle, and readable under every mask and as a themed icon. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class IconShots {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val size = 432

    private fun layer(id: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
        context.getDrawable(id)!!.mutate().apply { setBounds(0, 0, size, size) }.draw(Canvas(b))
    }

    /** How much of [b] is drawn outside the 66dp safe circle that every launcher mask keeps (a pixel's width of edge allowed). */
    private fun outsideSafeCircle(b: Bitmap): Int {
        val r = size * 33f / 108f + 1.5f
        var n = 0
        for (y in 0 until size) for (x in 0 until size) {
            val dx = x + 0.5f - size / 2f
            val dy = y + 0.5f - size / 2f
            if (dx * dx + dy * dy > r * r && Color.alpha(b.getPixel(x, y)) > 8) n++
        }
        return n
    }

    /** [layers] drawn in turn, cut to [mask]. */
    private fun masked(mask: Path, vararg layers: Bitmap): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { out ->
        val c = Canvas(out)
        c.drawPath(mask, Paint(Paint.ANTI_ALIAS_FLAG))
        val inside = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
        for (l in layers) c.drawBitmap(l, 0f, 0f, inside)
    }

    @Test fun launcherIcon() {
        val background = layer(R.drawable.ic_launcher_background)
        val foreground = layer(R.drawable.ic_launcher_foreground)
        val monochrome = layer(R.drawable.ic_launcher_monochrome)
        assertEquals("the art leaves the safe circle", 0, outsideSafeCircle(foreground))
        assertEquals("the themed art leaves the safe circle", 0, outsideSafeCircle(monochrome))
        assertTrue("the themed icon draws something", (0 until size).any { y -> (0 until size).any { x -> Color.alpha(monochrome.getPixel(x, y)) > 200 } })

        // the visible part is the middle 72 of 108dp: a circle, a rounded square and a squircle-ish shape
        val inset = size * 18f / 108f
        val view = RectF(inset, inset, size - inset, size - inset)
        val circle = Path().apply { addOval(view, Path.Direction.CW) }
        val rounded = Path().apply { addRoundRect(view, view.width() * 0.22f, view.width() * 0.22f, Path.Direction.CW) }
        val square = Path().apply { addRoundRect(view, view.width() * 0.08f, view.width() * 0.08f, Path.Direction.CW) }
        // a themed icon: the launcher fills the shape with a pale tone and tints the monochrome layer dark
        val pale = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFD7E8DC.toInt()) }
        val tinted = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { t ->
            Canvas(t).drawBitmap(monochrome, 0f, 0f, Paint().apply {
                colorFilter = android.graphics.PorterDuffColorFilter(0xFF1E4A36.toInt(), PorterDuff.Mode.SRC_IN)
            })
        }
        val shots = listOf(
            masked(circle, background, foreground), masked(rounded, background, foreground),
            masked(square, background, foreground), masked(circle, pale, tinted),
        )
        val sheet = Bitmap.createBitmap(size * shots.size, size, Bitmap.Config.ARGB_8888)
        Canvas(sheet).apply {
            drawColor(0xFFF4F1EA.toInt())
            shots.forEachIndexed { i, s -> drawBitmap(s, (i * size).toFloat(), 0f, null) }
        }
        File("build/shots").mkdirs()
        File("build/shots/launcher-icon.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
