package com.brainiac.booklark.vision

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Pages of text drawn with the machine's fonts, and what is on them, for the recognition tests. */
internal object Pages {
    /** A drawn page: its picture, its lines in reading order, and each word with where it was drawn. */
    class Drawn(val picture: Raster, val lines: List<String>, val words: List<Pair<String, Box>>) {
        val text: String get() = lines.joinToString("\n")
    }

    private val FONTS = listOf("/usr/share/fonts/truetype/dejavu", "/usr/share/fonts/truetype/liberation", "/usr/share/fonts/truetype/freefont")

    /** The font in [file] (looked for in the usual folders) at [size] pixels, or null when this machine hasn't it. */
    fun font(file: String, size: Float): Font? {
        val f = FONTS.map { File(it, file) }.firstOrNull { it.isFile } ?: return null
        return Font.createFont(Font.TRUETYPE_FONT, f).deriveFont(size)
    }

    /**
     * A white [width]×[height] page with [text] set in [font]: an optional [title] across the top, then the words
     * filling [columns] columns, line after line, a column full before the next begins.
     */
    fun page(text: String, font: Font, width: Int = 1240, height: Int = 1754, columns: Int = 1, title: String? = null, margin: Int = 110): Drawn {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.color = Color.WHITE
        g.fillRect(0, 0, width, height)
        g.color = Color(20, 20, 20)
        val lines = ArrayList<String>()
        val words = ArrayList<Pair<String, Box>>()
        var top = margin
        if (title != null) {
            val big = font.deriveFont(font.size2D * 1.6f)
            g.font = big
            val m = g.fontMetrics
            val x = (width - m.stringWidth(title)) / 2
            val base = top + m.ascent
            g.drawString(title, x, base)
            lines += title
            var wx = x
            for (w in title.split(' ')) {
                words += w to Box(wx.toFloat(), (base - m.ascent).toFloat(), (wx + m.stringWidth(w)).toFloat(), (base + m.descent).toFloat())
                wx += m.stringWidth("$w ")
            }
            top += (m.height * 2.2f).toInt()
        }
        g.font = font
        val m = g.fontMetrics
        val gap = 60
        val columnWidth = (width - 2 * margin - (columns - 1) * gap) / columns
        val step = (m.height * 1.45f).toInt()
        var column = 0
        var base = top + m.ascent
        var line = ArrayList<String>()
        fun flush() {
            if (line.isEmpty()) return
            if (base + m.descent > height - margin) {
                column++
                check(column < columns) { "The text doesn't fit on the page" }
                base = top + m.ascent
            }
            var x = margin + column * (columnWidth + gap)
            for (w in line) {
                g.drawString(w, x, base)
                words += w to Box(x.toFloat(), (base - m.ascent).toFloat(), (x + m.stringWidth(w)).toFloat(), (base + m.descent).toFloat())
                x += m.stringWidth("$w ")
            }
            lines += line.joinToString(" ")
            line = ArrayList()
            base += step
        }
        for (paragraph in text.split("\n")) {
            for (w in paragraph.split(' ').filter { it.isNotEmpty() }) {
                if (line.isNotEmpty() && m.stringWidth((line + w).joinToString(" ")) > columnWidth) flush()
                line += w
            }
            flush()
        }
        g.dispose()
        return Drawn(Raster(width, height, image.getRGB(0, 0, width, height, null, 0, width)), lines, words)
    }

    /** [picture] turned by [degrees] (any angle) about its middle, the corners filled white. */
    fun tilted(picture: Raster, degrees: Double): Raster {
        val image = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, picture.width, picture.height, picture.pixels, 0, picture.width)
        val out = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, out.width, out.height)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.rotate(Math.toRadians(degrees), picture.width / 2.0, picture.height / 2.0)
        g.drawImage(image, 0, 0, null)
        g.dispose()
        return Raster(out.width, out.height, out.getRGB(0, 0, out.width, out.height, null, 0, out.width))
    }

    /** [page] as found on [picture], drawn into [file] for a person to look at: lines in red, words in blue. */
    fun save(picture: Raster, page: OcrPage, file: File) {
        val image = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, picture.width, picture.height, picture.pixels, 0, picture.width)
        val g = image.createGraphics()
        g.stroke = BasicStroke(2f)
        fun draw(q: Quad) {
            val c = q.corners
            for (i in 0 until 4) g.drawLine(c[i].x.toInt(), c[i].y.toInt(), c[(i + 1) % 4].x.toInt(), c[(i + 1) % 4].y.toInt())
        }
        for ((n, l) in page.lines.withIndex()) {
            g.color = Color(40, 90, 220)
            l.words.forEach { draw(it.quad) }
            g.color = Color(220, 40, 40)
            draw(l.quad)
            g.fillOval(l.quad.tl.x.toInt() - 5, l.quad.tl.y.toInt() - 5, 10, 10)
            g.drawString("$n", l.quad.tl.x.toInt() - 30, l.quad.tl.y.toInt() + 12)
        }
        g.dispose()
        file.parentFile?.mkdirs()
        ImageIO.write(image, "png", file)
    }

    /** How many letters of [expected] were got wrong in [found] (left out, added or changed), as a share of it. */
    fun errorRate(expected: String, found: String): Double {
        val a = normal(expected).codePoints().toArray()
        val b = normal(found).codePoints().toArray()
        if (a.isEmpty()) return if (b.isEmpty()) 0.0 else 1.0
        var prev = IntArray(b.size + 1) { it }
        var cur = IntArray(b.size + 1)
        for (i in 1..a.size) {
            cur[0] = i
            for (j in 1..b.size) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.size].toDouble() / a.size
    }

    private fun normal(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
