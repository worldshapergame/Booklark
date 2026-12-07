package com.brainiac.booklark.audiobook

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.brainiac.booklark.core.art.Textures
import com.brainiac.booklark.core.cover.CoverDesign
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The pictures of an audiobook: its cover (the book's own, or a binding made for it like the library's), and what a
 * video shows: a card with the cover, the title and author and that a machine voice reads it, then the pages as they
 * are read, the sentence being said marked on the page and written large beside it, with the chapter and the page.
 */
internal object Cards {
    const val WIDTH = 1920
    const val HEIGHT = 1080
    /** The card was drawn for 1280×720: its sizes, times this. */
    private const val S = HEIGHT / 720f

    /** The book's cover image at most [maxHeight] tall, or one made for it from its title and author. */
    fun cover(image: File?, title: String, author: String?, maxHeight: Int = 1200): Bitmap {
        image?.takeIf { it.isFile }?.let { f ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= maxHeight) sample *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.let { b ->
                if (b.height <= maxHeight) return b
                val w = (b.width.toLong() * maxHeight / b.height).toInt().coerceAtLeast(1)
                return Bitmap.createScaledBitmap(b, w, maxHeight, true).also { if (it !== b) b.recycle() }
            }
        }
        return madeCover(title, author, maxHeight * 2 / 3, maxHeight)
    }

    /** A cloth, leather, linen or marbled binding with the title in foil: the book's own design, as in the library. */
    fun madeCover(title: String, author: String?, width: Int, height: Int): Bitmap {
        val d = CoverDesign.forBook(title, author)
        val w = width / 2; val h = height / 2
        val px = when (d.material) {
            CoverDesign.Material.CLOTH -> Textures.cloth(w, h, d.grainSeed, d.base)
            CoverDesign.Material.LEATHER -> Textures.leather(w, h, d.grainSeed, d.base)
            CoverDesign.Material.LINEN -> Textures.linen(w, h, d.grainSeed, d.base)
            CoverDesign.Material.MARBLED_PAPER -> Textures.marble(w, h, d.grainSeed, d.base)
        }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val material = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        c.drawBitmap(material, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        material.recycle()
        val foil = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = d.foil; style = Paint.Style.STROKE; strokeWidth = width * 0.012f }
        c.drawRect(width * 0.07f, height * 0.05f, width * 0.93f, height * 0.95f, foil)
        val face = Typeface.create(if (d.serif) Typeface.SERIF else Typeface.SANS_SERIF, Typeface.BOLD)
        val inner = (width * 0.72f).toInt()
        val t = text(title, face, width * 0.1f, d.foil, inner, 5, Layout.Alignment.ALIGN_CENTER)
        val a = author?.takeIf { it.isNotBlank() }?.let { text(it, Typeface.create(face, Typeface.NORMAL), width * 0.06f, d.foil, inner, 2, Layout.Alignment.ALIGN_CENTER) }
        val total = t.height + (a?.let { it.height + height * 0.05f } ?: 0f).toInt()
        var y = (height - total) / 2f
        c.save(); c.translate((width - inner) / 2f, y); t.draw(c); c.restore()
        y += t.height + height * 0.05f
        a?.let { c.save(); c.translate((width - inner) / 2f, y); it.draw(c); c.restore() }
        return out
    }

    /** A video's picture: the cover, the book's title and author, [chapter] when there is one, and who reads it. */
    fun card(cover: Bitmap, title: String, author: String?, chapter: String?, voice: String): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), INK_DEEP, INK, Shader.TileMode.CLAMP)
        })
        // the cover, standing on the left with a soft shadow
        val coverH = 560f * S
        val coverW = coverH * cover.width / cover.height.coerceAtLeast(1)
        val left = 90f * S
        val top = (HEIGHT - coverH) / 2
        val shade = Paint(Paint.ANTI_ALIAS_FLAG)
        for (k in 1..6) {
            shade.color = (0x12 shl 24)
            c.drawRoundRect(RectF(left - k * 2 * S + 6 * S, top - k * 2 * S + 10 * S, left + coverW + k * 2 * S + 6 * S, top + coverH + k * 2 * S + 10 * S), (8f + k) * S, (8f + k) * S, shade)
        }
        c.drawBitmap(cover, null, RectF(left, top, left + coverW, top + coverH), Paint(Paint.FILTER_BITMAP_FLAG))
        // the words on the right
        val x = left + coverW + 72f * S
        val width = (WIDTH - x - 90f * S).toInt()
        val serif = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        val sans = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        class Block(val text: StaticLayout, val after: Float, val ruled: Boolean = false)
        val blocks = listOfNotNull(
            Block(text("AUDIOBOOK", Typeface.create(sans, Typeface.BOLD), 24f * S, FOIL, width, 1, spacing = 0.18f), 22f * S),
            Block(text(title, serif, 60f * S, PAPER, width, 3), 14f * S),
            author?.takeIf { it.isNotBlank() }?.let { Block(text(it, sans, 34f * S, PAPER_DIM, width, 2), 34f * S) },
            chapter?.takeIf { it.isNotBlank() }?.let { Block(text(it, Typeface.create(Typeface.SERIF, Typeface.ITALIC), 40f * S, PAPER, width, 3), 0f, ruled = true) },
        )
        val rule = 40f * S
        val height = blocks.sumOf { (it.text.height + it.after + if (it.ruled) rule else 0f).toDouble() }.toFloat()
        var y = ((HEIGHT - height) / 2).coerceAtLeast(60f * S)
        val foil = Paint().apply { color = FOIL }
        for (b in blocks) {
            if (b.ruled) {
                c.drawRect(x, y, x + 120f * S, y + 3f * S, foil)
                y += rule
            }
            c.save(); c.translate(x, y); b.text.draw(c); c.restore()
            y += b.text.height + b.after
        }
        // the voice, said on screen as well as in the description
        val foot = text("Read by a machine voice: $voice", sans, 22f * S, PAPER_FAINT, width, 2)
        c.save(); c.translate(x, HEIGHT - 70f * S - foot.height); foot.draw(c); c.restore()
        return out
    }

    /** How large a page is drawn in a video's picture, at most: the height, and three fifths of the width. */
    const val PAGE_HEIGHT = HEIGHT - 2 * 28
    const val PAGE_WIDTH = WIDTH * 3 / 5

    /**
     * A video's picture while [page] (drawn at most [PAGE_WIDTH]×[PAGE_HEIGHT]) is read: the page on the left with
     * [marks] (where the sentence being said is on it, in the drawn page's pixels) marked as with a highlighter; on
     * the right the book and the [chapter], what is being [said] in large type ([note]: a footnote's), and [where]
     * the page is in the book, [through] its length, with who reads it.
     */
    fun page(
        page: Bitmap, marks: List<RectF>, book: String, chapter: String?, said: String, note: Boolean,
        where: String, through: Float, voice: String,
    ): Bitmap {
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), INK_DEEP, INK, Shader.TileMode.CLAMP)
        })
        // the page, as tall as the picture
        val fit = minOf(PAGE_WIDTH / page.width.toFloat(), PAGE_HEIGHT / page.height.toFloat())
        val pw = page.width * fit
        val ph = page.height * fit
        val left = 56f
        val top = (HEIGHT - ph) / 2
        val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14 shl 24 }
        for (k in 1..5) c.drawRect(left - k * 2 + 6, top - k * 2 + 8, left + pw + k * 2 + 6, top + ph + k * 2 + 8, shade)
        c.drawBitmap(page, null, RectF(left, top, left + pw, top + ph), Paint(Paint.FILTER_BITMAP_FLAG))
        // the sentence, marked over the type: the ink stays dark, the paper under it goes yellow
        val marker = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HIGHLIGHT; xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) }
        for (r in marks) {
            val pad = 2f
            c.drawRoundRect(RectF(left + r.left * fit - pad, top + r.top * fit - pad, left + r.right * fit + pad, top + r.bottom * fit + pad), 4f, 4f, marker)
        }
        // beside it: the book and the chapter at the top, the page at the foot, what is said between
        val x = left + pw + 80f
        val width = (WIDTH - x - 96f).toInt()
        val sans = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val head = listOfNotNull(
            text(book.uppercase(), Typeface.create(sans, Typeface.BOLD), 26f, FOIL, width, 1, spacing = 0.14f),
            chapter?.takeIf { it.isNotBlank() && it != book }?.let { text(it, Typeface.create(Typeface.SERIF, Typeface.ITALIC), 46f, PAPER, width, 2) },
        )
        var y = 84f
        for ((i, t) in head.withIndex()) {
            c.save(); c.translate(x, y); t.draw(c); c.restore()
            y += t.height + if (i == 0) 14f else 0f
        }
        val headEnd = y
        val foot = text("Read by a machine voice: $voice", sans, 24f, PAPER_FAINT, width, 2)
        val footTop = HEIGHT - 72f - foot.height
        c.save(); c.translate(x, footTop); foot.draw(c); c.restore()
        // where in the book: the page, and a line as long as the book with how far it has got
        val barY = footTop - 36f
        c.drawRect(x, barY, x + width, barY + 4f, Paint().apply { color = PAPER_FAINT and 0x60FFFFFF })
        c.drawRect(x, barY, x + width * through.coerceIn(0f, 1f), barY + 4f, Paint().apply { color = FOIL })
        val place = text(where, Typeface.create(sans, Typeface.BOLD), 32f, PAPER_DIM, width, 1)
        val placeTop = barY - 22f - place.height
        c.save(); c.translate(x, placeTop); place.draw(c); c.restore()
        // what is said, as large as fits
        val label = if (note) text("NOTE", Typeface.create(sans, Typeface.BOLD), 24f, FOIL, width, 1, spacing = 0.18f) else null
        val room = placeTop - headEnd - 120f - (label?.let { it.height + 18f } ?: 0f)
        var size = 64f
        var body = text(said, Typeface.SERIF, size, PAPER, width, 40)
        while (body.height > room && size > 32f) {
            size -= 4f
            body = text(said, Typeface.SERIF, size, PAPER, width, 40)
        }
        if (body.height > room) body = text(said, Typeface.SERIF, size, PAPER, width, (room / (size * 1.25f)).toInt().coerceAtLeast(1))
        val total = body.height + (label?.let { it.height + 18f } ?: 0f)
        var by = headEnd + 60f + (room - total).coerceAtLeast(0f) / 2
        label?.let { c.save(); c.translate(x, by); it.draw(c); c.restore(); by += it.height + 18f }
        c.save(); c.translate(x, by); body.draw(c); c.restore()
        return out
    }

    fun jpeg(b: Bitmap, quality: Int = 88): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    private fun text(
        s: String, face: Typeface, size: Float, color: Int, width: Int, lines: Int,
        align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, spacing: Float = 0f,
    ): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = size; this.color = color; letterSpacing = spacing }
        return StaticLayout.Builder.obtain(s, 0, s.length, paint, width.coerceAtLeast(1))
            .setAlignment(align)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 1.08f)
            .build()
    }

    private const val INK = 0xFF2A231D.toInt()
    private const val INK_DEEP = 0xFF171310.toInt()
    private const val PAPER = 0xFFF4EDE1.toInt()
    private const val PAPER_DIM = 0xFFCBBFAE.toInt()
    private const val PAPER_FAINT = 0xFF9E9282.toInt()
    private const val FOIL = 0xFFD8B56A.toInt()
    /** A highlighter's yellow, laid over the page so the type stays dark. */
    private const val HIGHLIGHT = 0xFFFFE27A.toInt()
}
