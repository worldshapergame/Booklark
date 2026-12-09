package com.brainiac.booklark.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.brainiac.booklark.core.text.FlowAlign
import com.brainiac.booklark.core.text.OverlayBlock
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.doc.PageBox
import com.brainiac.booklark.translation.PageTranslations
import java.util.Locale
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * A page's translation as it is drawn over the page: its paragraphs and their translations into [target], in points
 * from the page's corner ([dx], [dy] in the page's own points, where its box begins). [serif] is the type for
 * paragraphs whose own isn't known (recognised on a picture): serifs for books, none for comics.
 */
internal class OverPage(val blocks: List<PageTranslations.Over>, val target: String, val serif: Boolean, val dx: Float = 0f, val dy: Float = 0f)

/**
 * A paragraph made ready to draw: the box it covers in [paper] (in the page's points), and its translation set in
 * [layout], [OverDrawing.PX_PER_PT] pixels a point, to be drawn from ([left], [top]). [block] is the paragraph as
 * found on the page.
 */
internal class SetBlock(
    val x0: Float, val y0: Float, val x1: Float, val y1: Float, val paper: Int,
    val left: Float, val top: Float, val layout: StaticLayout, val size: Float, val block: OverlayBlock,
)

/** Setting a page's translation over it: each paragraph covered in its paper's colour and set again in its ink. */
internal object OverDrawing {
    /** The type is set this many pixels a point, and drawn scaled to the page's size on screen (so it stays sharp). */
    const val PX_PER_PT = 4f

    /**
     * Each page picture's translation as set over it last (the very picture: see [PageCache]), for as long as the
     * picture is kept anywhere.
     */
    private val kept = WeakHashMap<ImageBitmap, Triple<OverPage, PageBox, List<SetBlock>>>()

    /** [over] as it was set lately over [image], if it was. */
    fun lately(over: OverPage?, image: ImageBitmap?, box: PageBox?): List<SetBlock>? {
        if (over == null || image == null || box == null) return null
        val (o, b, set) = synchronized(kept) { kept[image] } ?: return null
        return set.takeIf { o === over && b == box }
    }

    fun keep(over: OverPage, image: ImageBitmap, box: PageBox, set: List<SetBlock>) {
        synchronized(kept) { kept[image] = Triple(over, box, set) }
    }

    /**
     * [over]'s paragraphs set to be drawn over [page], a picture of the page's [box] (in its points); their colours are
     * taken from the picture, so a page shown in a night theme gets the night's colours.
     */
    fun set(over: OverPage, page: Bitmap, box: PageBox): List<SetBlock> {
        val w = page.width
        val h = page.height
        val px = IntArray(w * h).also { page.getPixels(it, 0, w, 0, 0, w, h) }
        val k = w / box.width
        val locale = Locale.forLanguageTag(over.target)
        return over.blocks.mapNotNull { o ->
            val b = o.block
            val x0 = b.x0 + over.dx
            val y0 = b.y0 + over.dy
            val x1 = b.x1 + over.dx
            val y1 = b.y1 + over.dy
            if (x1 <= box.x0 || y1 <= box.y0 || x0 >= box.x1 || y0 >= box.y1) return@mapNotNull null
            val colours = PageOverlay.colours(
                px, w, h, ((x0 - box.x0) * k).toInt(), ((y0 - box.y0) * k).toInt(), ((x1 - box.x0) * k).toInt() + 1, ((y1 - box.y0) * k).toInt() + 1,
                ring = max(2, (b.size * 0.3f * k).toInt()),
            )
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
                color = colours.ink
                textLocale = locale
                typeface = Typeface.create(
                    if (b.serif ?: over.serif) Typeface.SERIF else Typeface.SANS_SERIF,
                    when {
                        b.bold && b.italic -> Typeface.BOLD_ITALIC
                        b.bold -> Typeface.BOLD
                        b.italic -> Typeface.ITALIC
                        else -> Typeface.NORMAL
                    },
                )
            }
            val width = (b.width * PX_PER_PT).toInt().coerceAtLeast(1)
            val room = (b.height + b.size * 0.3f) * PX_PER_PT
            fun layout(size: Float): StaticLayout {
                paint.textSize = size * PX_PER_PT
                // the lines as far apart as on the page, for the size
                val spacing = ((b.leading / b.size) / (paint.fontSpacing / paint.textSize)).coerceIn(0.8f, 1.8f)
                return StaticLayout.Builder.obtain(o.translation, 0, o.translation.length, paint, width)
                    .setAlignment(
                        when (b.align) {
                            FlowAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
                            FlowAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                            else -> Layout.Alignment.ALIGN_NORMAL
                        },
                    )
                    .setLineSpacing(0f, if (b.lines > 1) spacing else 1f)
                    .setIncludePad(false)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                    .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NORMAL)
                    .setJustificationMode(if (b.align == FlowAlign.JUSTIFY) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE)
                    .build()
            }
            val size = PageOverlay.fit(b.size, PageOverlay.smallest(b.size)) { layout(it).height <= room }
            val laid = layout(size)
            val tall = laid.height / PX_PER_PT
            // one line, or lines set about a middle: in the middle of the room, down as well as across
            val top = if (b.lines == 1 || b.align == FlowAlign.CENTER) y0 + (b.height - tall) / 2 else y0
            val pad = max(b.size * 0.12f, 0.6f)
            SetBlock(
                x0 - pad, minOf(y0, top) - pad, x1 + pad, max(y1, top + tall) + pad, colours.paper,
                x0, top, laid, size, b,
            )
        }
    }

    private val cover = Paint().apply { style = Paint.Style.FILL }

    /**
     * Draws [blocks] on [canvas], where the page's point (0, 0) is at ([x], [y]) and a point is [scale] pixels: first
     * every paragraph's cover, then the translations, so that no cover hides a neighbour's words.
     */
    fun draw(canvas: Canvas, blocks: List<SetBlock>, x: Float, y: Float, scale: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        for (b in blocks) {
            cover.color = b.paper
            canvas.drawRect(b.x0, b.y0, b.x1, b.y1, cover)
        }
        for (b in blocks) {
            canvas.save()
            canvas.translate(b.left, b.top)
            canvas.scale(1 / PX_PER_PT, 1 / PX_PER_PT)
            b.layout.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }
}

/**
 * [over] drawn over a fixed page: [image] is the page as drawn (of its [box]), [map] takes the page's points to the
 * screen, following zoom.
 */
@Composable
internal fun TranslatedOver(over: OverPage?, image: ImageBitmap?, box: PageBox?, map: () -> PageMap?) {
    // a page put on screen anew (its picture found among the pages drawn lately) has its translation over it at once
    val set by produceState(OverDrawing.lately(over, image, box), over, image, box) {
        val o = over
        val img = image
        val b = box
        value = if (o == null || img == null || b == null) null
        else OverDrawing.lately(o, img, b) ?: withContext(Dispatchers.Default) {
            runCatching { OverDrawing.set(o, img.asAndroidBitmap(), b) }.getOrNull()
        }?.also { OverDrawing.keep(o, img, b, it) }
    }
    val blocks = set?.takeIf { over != null && it.isNotEmpty() } ?: return
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val m = map() ?: return@Canvas
        // the page's point (0, 0) on screen: (x0, y0) of its box is at the map's corner
        val o = m.toScreen(0f, 0f)
        drawIntoCanvas { OverDrawing.draw(it.nativeCanvas, blocks, o.x, o.y, m.pixelsPerPoint) }
    }
}
