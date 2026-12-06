package com.worldshaper.bookworm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worldshaper.bookworm.core.reading.ReaderCss
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.core.reading.TypeSettings
import com.worldshaper.bookworm.doc.MuBook
import com.worldshaper.bookworm.ui.reader.PageTones
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Reading themes drawn by MuPDF on a real Android: type in the theme's ink, PDFs recoloured around their photos. */
@RunWith(AndroidJUnit4::class)
class ThemesTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BookwormApp

    private fun near(a: Int, b: Int, tol: Int = 12) =
        abs(Color.red(a) - Color.red(b)) <= tol && abs(Color.green(a) - Color.green(b)) <= tol && abs(Color.blue(a) - Color.blue(b)) <= tol

    @Test fun reflowableTypeComesOutInInkOnATransparentPage() = runBlocking {
        val dir = File(app.cacheDir, "fixtures-themes").apply { deleteRecursively(); mkdirs() }
        val epub = Fixtures.all(dir).getValue("epub")
        val theme = ReaderTheme.NIGHT
        MuBook.open(epub, "application/epub+zip").use { mu ->
            mu.layout(360f, 640f, 16f, ReaderCss.build(TypeSettings(), theme))
            val page = mu.renderInk(1, 360)
            assertEquals("the page itself is transparent, so the reader's paper shows", 0, Color.alpha(page.getPixel(2, 2)))
            var inked = 0
            for (y in 0 until page.height step 3) for (x in 0 until page.width step 3) {
                val p = page.getPixel(x, y)
                if (Color.alpha(p) > 230 && near(p, theme.ink, 30)) inked++
            }
            assertTrue("type is drawn in the theme's ink ($inked samples)", inked > 50)
        }
    }

    @Test fun darkThemeRecoloursPdfButKeepsPhotos() = runBlocking {
        val f = File(app.cacheDir, "photo.pdf")
        val doc = PdfDocument()
        val p = doc.startPage(PdfDocument.PageInfo.Builder(300, 400, 1).create())
        p.canvas.drawText("A caption under a photograph", 30f, 40f, Paint().apply { textSize = 14f })
        val photo = Bitmap.createBitmap(200, 150, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).drawRect(0f, 0f, 200f, 150f, Paint().apply {
                shader = LinearGradient(0f, 0f, 200f, 150f, Color.rgb(200, 60, 40), Color.rgb(40, 90, 200), Shader.TileMode.CLAMP)
            })
        }
        p.canvas.drawBitmap(photo, 50f, 120f, null)
        doc.finishPage(p)
        f.outputStream().use { doc.writeTo(it) }
        doc.close()

        val theme = ReaderTheme.NIGHT
        MuBook.open(f, "application/pdf").use { mu ->
            val rendered = mu.renderFit(0, 600, 800)
            assertTrue("the photo is found on the page", rendered.pictures.isNotEmpty())
            val r = rendered.pictures.first()
            val cx = r.centerX(); val cy = r.centerY()
            val before = rendered.bitmap.getPixel(cx, cy)
            val toned = PageTones.apply(rendered, theme)
            assertTrue("the paper takes the theme's colour", near(toned.getPixel(4, 4), theme.paper))
            assertTrue("the photo is left as it was", near(toned.getPixel(cx, cy), before, 6))
        }
    }
}
