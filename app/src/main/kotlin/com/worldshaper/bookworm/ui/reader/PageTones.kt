package com.worldshaper.bookworm.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import com.worldshaper.bookworm.core.reading.PagePicture
import com.worldshaper.bookworm.core.reading.PageTone
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.doc.RenderedPage

/** Fixed-layout pages (PDF, XPS, scans) in the reader's theme. */
object PageTones {
    /**
     * [page] recoloured for [theme]: type and line art take the theme's colours, photographs are put back as they
     * were. Returns the page's own bitmap when the theme shows pages as they are.
     */
    fun apply(page: RenderedPage, theme: ReaderTheme): Bitmap {
        val matrix = PageTone.matrix(theme) ?: return page.bitmap
        val src = page.bitmap
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) })
        for (r in page.pictures) {
            val area = Rect(r)
            if (!area.intersect(0, 0, src.width, src.height) || area.width() < 8 || area.height() < 8) continue
            if (PagePicture.isPhoto(sample(src, area))) canvas.drawBitmap(src, area, area, null)
        }
        src.recycle()
        return out
    }

    /** Up to 32×32 pixels spread evenly over [r]. */
    private fun sample(b: Bitmap, r: Rect): IntArray {
        val nx = minOf(32, r.width()); val ny = minOf(32, r.height())
        return IntArray(nx * ny) { i -> b.getPixel(r.left + (i % nx) * r.width() / nx, r.top + (i / nx) * r.height() / ny) }
    }
}
