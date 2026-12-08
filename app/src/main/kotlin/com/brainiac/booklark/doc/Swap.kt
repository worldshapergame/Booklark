package com.brainiac.booklark.doc

import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.DefaultColorSpaces
import com.artifex.mupdf.fitz.Device
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Path
import com.artifex.mupdf.fitz.Pixmap
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.Shade
import com.artifex.mupdf.fitz.StrokeState
import com.artifex.mupdf.fitz.Text
import com.brainiac.booklark.vision.Raster
import kotlin.math.abs
import kotlin.math.hypot

/**
 * A picture on a page: its size in pixels and where it is drawn, [at] (the unit square onto the page, in points),
 * so the room it takes is [widthPt]×[heightPt]. [image] is MuPDF's, when the picture was found on the page (only
 * used on the book's thread).
 */
class PagePicture(val width: Int, val height: Int, val at: Matrix, val image: Image? = null) {
    val widthPt: Float get() = hypot(at.a, at.b)
    val heightPt: Float get() = hypot(at.c, at.d)

    /** The box the picture covers on the page, in points. */
    val box: PageBox
        get() {
            val xs = floatArrayOf(at.e, at.a + at.e, at.c + at.e, at.a + at.c + at.e)
            val ys = floatArrayOf(at.f, at.b + at.f, at.d + at.f, at.b + at.d + at.f)
            return PageBox(xs.min(), ys.min(), xs.max(), ys.max())
        }

    /** Whether a picture of [w]×[h] pixels drawn at [m] (in points) is this one. */
    fun isAt(w: Int, h: Int, m: Matrix): Boolean = w == width && h == height &&
        close(m.a, at.a) && close(m.b, at.b) && close(m.c, at.c) && close(m.d, at.d) && close(m.e, at.e) && close(m.f, at.f)

    private fun close(x: Float, y: Float) = abs(x - y) <= 0.05f + 0.001f * maxOf(abs(x), abs(y))
}

/** The pictures drawn in place of a page's own: asked for on the book's thread as page [index] is drawn. */
fun interface PictureSwaps {
    fun forPage(index: Int): List<Pair<PagePicture, Image>>
}

/** How a book's pages look now, as a key for drawing them: [of] a page changes when it looks different. */
class Looks internal constructor(internal val all: Int, internal val pages: Map<Int, Int>) {
    fun of(index: Int): Long = (all.toLong() shl 32) or (pages[index] ?: 0).toLong()
}

/**
 * [image]'s pixels as ARGB (straight, not premultiplied), turned into RGB from whatever colours it is in; null when
 * MuPDF can't (an image of alpha alone). Only on the book's thread.
 */
internal fun rasterOf(image: Image): Raster? {
    val pix = runCatching { image.toPixmap() }.getOrNull() ?: return null
    var rgb: Pixmap? = null
    try {
        val cs = pix.colorSpace ?: return null
        rgb = if (cs.isRGB) pix else pix.convertToColorSpace(ColorSpace.DeviceRGB, null, null, 0, true)
        val w = rgb.width
        val h = rgb.height
        val n = rgb.numberOfComponents
        val alpha = rgb.alpha
        if (n < 3 || w <= 0 || h <= 0) return null
        val stride = rgb.stride
        val s = rgb.samples
        val out = IntArray(w * h)
        for (y in 0 until h) {
            var i = y * stride
            var o = y * w
            for (x in 0 until w) {
                var r = s[i].toInt() and 0xFF
                var g = s[i + 1].toInt() and 0xFF
                var b = s[i + 2].toInt() and 0xFF
                val a = if (alpha) s[i + n - 1].toInt() and 0xFF else 255
                if (a in 1..254) {
                    // MuPDF keeps colours multiplied by their alpha
                    r = minOf(255, (r * 255 + a / 2) / a)
                    g = minOf(255, (g * 255 + a / 2) / a)
                    b = minOf(255, (b * 255 + a / 2) / a)
                }
                out[o++] = (a shl 24) or (r shl 16) or (g shl 8) or b
                i += n
            }
        }
        return Raster(w, h, out)
    } catch (e: RuntimeException) {
        return null
    } finally {
        if (rgb != null && rgb !== pix) rgb.destroy()
        pix.destroy()
    }
}

/** Lists the pictures a page draws, run with the identity matrix; stencils (image masks) are left out. */
class PictureCollector : Device() {
    val found = ArrayList<PagePicture>()

    override fun fillImage(img: Image, ctm: Matrix, alpha: Float, cp: Int) {
        val p = PagePicture(img.width, img.height, Matrix(ctm), img)
        // the same picture drawn twice in the same place is one picture
        if (found.none { it.isAt(p.width, p.height, p.at) }) found += p
    }

    override fun close() {}
    override fun fillPath(path: Path, evenOdd: Boolean, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) {}
    override fun strokePath(path: Path, stroke: StrokeState, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) {}
    override fun clipPath(path: Path, evenOdd: Boolean, ctm: Matrix) {}
    override fun clipStrokePath(path: Path, stroke: StrokeState, ctm: Matrix) {}
    override fun fillText(text: Text, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) {}
    override fun strokeText(text: Text, stroke: StrokeState, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) {}
    override fun clipText(text: Text, ctm: Matrix) {}
    override fun clipStrokeText(text: Text, stroke: StrokeState, ctm: Matrix) {}
    override fun ignoreText(text: Text, ctm: Matrix) {}
    override fun fillShade(shd: Shade, ctm: Matrix, alpha: Float, cp: Int) {}
    override fun fillImageMask(img: Image, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) {}
    override fun clipImageMask(img: Image, ctm: Matrix) {}
    override fun popClip() {}
    override fun beginMask(area: Rect, luminosity: Boolean, cs: ColorSpace?, bc: FloatArray?, cp: Int) {}
    override fun endMask() {}
    override fun beginGroup(area: Rect, cs: ColorSpace?, isolated: Boolean, knockout: Boolean, blendmode: Int, alpha: Float) {}
    override fun endGroup() {}
    override fun beginTile(area: Rect, view: Rect, xstep: Float, ystep: Float, ctm: Matrix, id: Int, docId: Int): Int = 0
    override fun endTile() {}
    override fun renderFlags(set: Int, clear: Int) {}
    override fun setDefaultColorSpaces(dcs: DefaultColorSpaces?) {}
    override fun beginLayer(name: String?) {}
    override fun endLayer() {}
    override fun beginStructure(standard: Int, raw: String?, idx: Int) {}
    override fun endStructure() {}
    override fun beginMetatext(meta: Int, text: String?) {}
    override fun endMetatext() {}
}

/**
 * Draws a page through [to] as it is, but for its pictures: one found among [swaps] (by its pixels and where it is
 * drawn: the page is drawn scaled by [scale] and moved by ([dx], [dy])) is drawn as the picture swapped for it, in the
 * same place (pictures fill the unit square whatever their pixels). Text, drawings, clips, masks and the order things
 * are drawn in stay exactly as they were.
 */
class SwapDevice(
    private val to: Device,
    private val swaps: List<Pair<PagePicture, Image>>,
    private val scale: Float,
    private val dx: Float,
    private val dy: Float,
) : Device() {
    override fun fillImage(img: Image, ctm: Matrix, alpha: Float, cp: Int) {
        // where it is on the page, in points
        val page = Matrix(ctm.a / scale, ctm.b / scale, ctm.c / scale, ctm.d / scale, (ctm.e - dx) / scale, (ctm.f - dy) / scale)
        val swap = swaps.firstOrNull { it.first.isAt(img.width, img.height, page) }?.second
        to.fillImage(swap ?: img, ctm, alpha, cp)
    }

    // the device drawn on is closed by whoever made it
    override fun close() {}
    override fun fillPath(path: Path, evenOdd: Boolean, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) =
        to.fillPath(path, evenOdd, ctm, cs, color, alpha, cp)
    override fun strokePath(path: Path, stroke: StrokeState, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) =
        to.strokePath(path, stroke, ctm, cs, color, alpha, cp)
    override fun clipPath(path: Path, evenOdd: Boolean, ctm: Matrix) = to.clipPath(path, evenOdd, ctm)
    override fun clipStrokePath(path: Path, stroke: StrokeState, ctm: Matrix) = to.clipStrokePath(path, stroke, ctm)
    override fun fillText(text: Text, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) =
        to.fillText(text, ctm, cs, color, alpha, cp)
    override fun strokeText(text: Text, stroke: StrokeState, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) =
        to.strokeText(text, stroke, ctm, cs, color, alpha, cp)
    override fun clipText(text: Text, ctm: Matrix) = to.clipText(text, ctm)
    override fun clipStrokeText(text: Text, stroke: StrokeState, ctm: Matrix) = to.clipStrokeText(text, stroke, ctm)
    override fun ignoreText(text: Text, ctm: Matrix) = to.ignoreText(text, ctm)
    override fun fillShade(shd: Shade, ctm: Matrix, alpha: Float, cp: Int) = to.fillShade(shd, ctm, alpha, cp)
    override fun fillImageMask(img: Image, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) =
        to.fillImageMask(img, ctm, cs, color, alpha, cp)
    override fun clipImageMask(img: Image, ctm: Matrix) = to.clipImageMask(img, ctm)
    override fun popClip() = to.popClip()
    override fun beginMask(area: Rect, luminosity: Boolean, cs: ColorSpace?, bc: FloatArray?, cp: Int) = to.beginMask(area, luminosity, cs, bc, cp)
    override fun endMask() = to.endMask()
    override fun beginGroup(area: Rect, cs: ColorSpace?, isolated: Boolean, knockout: Boolean, blendmode: Int, alpha: Float) =
        to.beginGroup(area, cs, isolated, knockout, blendmode, alpha)
    override fun endGroup() = to.endGroup()
    override fun beginTile(area: Rect, view: Rect, xstep: Float, ystep: Float, ctm: Matrix, id: Int, docId: Int): Int =
        to.beginTile(area, view, xstep, ystep, ctm, id, docId)
    override fun endTile() = to.endTile()
    override fun renderFlags(set: Int, clear: Int) = to.renderFlags(set, clear)
    override fun setDefaultColorSpaces(dcs: DefaultColorSpaces?) = to.setDefaultColorSpaces(dcs)
    override fun beginLayer(name: String?) = to.beginLayer(name)
    override fun endLayer() = to.endLayer()
    override fun beginStructure(standard: Int, raw: String?, idx: Int) = to.beginStructure(standard, raw, idx)
    override fun endStructure() = to.endStructure()
    override fun beginMetatext(meta: Int, text: String?) = to.beginMetatext(meta, text)
    override fun endMetatext() = to.endMetatext()
}
