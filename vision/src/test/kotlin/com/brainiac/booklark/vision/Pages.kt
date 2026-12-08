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

    /**
     * Where the corners of a [pw]×[ph] page (in any unit) lie in a [w]×[h] photo taken by a camera with a [focal]
     * length (in the photo's pixels), the page tilted away by [tilt] degrees and turned by [turn], filling most of it.
     */
    fun projected(pw: Double, ph: Double, tilt: Double, turn: Double, w: Int, h: Int, focal: Double): Quad {
        val a = Math.toRadians(turn)
        val t = Math.toRadians(tilt)
        val d = 1.9 * focal * maxOf(pw / w, ph / h)
        fun project(x0: Double, y0: Double): Point {
            val x1 = x0 * kotlin.math.cos(a) - y0 * kotlin.math.sin(a)
            val y1 = x0 * kotlin.math.sin(a) + y0 * kotlin.math.cos(a)
            val y2 = y1 * kotlin.math.cos(t)
            val z2 = y1 * kotlin.math.sin(t) + d
            return Point((focal * x1 / z2 + w / 2.0).toFloat(), (focal * y2 / z2 + h / 2.0).toFloat())
        }
        return PageFinder.clockwise(listOf(project(-pw / 2, -ph / 2), project(pw / 2, -ph / 2), project(pw / 2, ph / 2), project(-pw / 2, ph / 2)))
    }

    /**
     * [page] photographed lying on a table: its corners at [corners] in a [w]×[h] photo, the light falling off by
     * [dim] towards the left, with a little grain. The table is [table] at each pixel.
     */
    fun photo(page: Raster, corners: Quad, w: Int, h: Int, dim: Float = 0.3f, seed: Long = 1, table: (Int, Int) -> Int = ::wood): Raster {
        val toPage = Homography.between(
            corners.corners,
            listOf(Point(0f, 0f), Point(page.width.toFloat(), 0f), Point(page.width.toFloat(), page.height.toFloat()), Point(0f, page.height.toFloat())),
        )
        val random = java.util.Random(seed)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0f; var g = 0f; var b = 0f
            for (sy in 0 until 2) for (sx in 0 until 2) {
                val p = toPage.map(x + (sx + 0.5f) / 2, y + (sy + 0.5f) / 2)
                val c = if (p.x >= 0 && p.y >= 0 && p.x < page.width && p.y < page.height) page.sample(p.x - 0.5f, p.y - 0.5f) else table(x, y)
                r += c shr 16 and 0xFF; g += c shr 8 and 0xFF; b += c and 0xFF
            }
            val light = (1 - dim * (1 - x.toFloat() / w)) / 4
            val grain = random.nextGaussian().toFloat() * 3f
            out[y * w + x] = Raster.argb(r * light + grain, g * light + grain, b * light + grain)
        }
        return Raster(w, h, out)
    }

    /**
     * [page] photographed as a book's page lies open: curving up towards the spine on its left, which stands [lift]
     * of the page's width off the table, seen tilted away by [tilt] degrees by a camera with a [focal] length (in the
     * photo's pixels) from as far as fills most of a [w]×[h] photo. The page keeps its size along the curve, and the
     * curve is shaded as it turns from the light.
     */
    fun bent(page: Raster, w: Int, h: Int, focal: Double, lift: Double, tilt: Double = 15.0, seed: Long = 1, table: (Int, Int) -> Int = ::wood): Raster {
        val pw = page.width.toDouble()
        val ph = page.height.toDouble()
        // the curve across the page, (x, height) at each step, scaled so that it is as long as the page is wide
        val steps = 2000
        val xs = DoubleArray(steps + 1) { it * pw / steps }
        val zs = DoubleArray(steps + 1) { val t = 1 - xs[it] / pw; lift * pw * t * t * t }
        val along = DoubleArray(steps + 1)
        for (i in 1..steps) along[i] = along[i - 1] + kotlin.math.hypot(xs[i] - xs[i - 1], zs[i] - zs[i - 1])
        val k = pw / along[steps]
        fun curve(s: Double): Triple<Double, Double, Double> {
            // x, height and how steep, at s along the page
            val target = s / k
            var i = java.util.Arrays.binarySearch(along, target).let { if (it < 0) -it - 2 else it }.coerceIn(0, steps - 1)
            val f = ((target - along[i]) / (along[i + 1] - along[i])).coerceIn(0.0, 1.0)
            val slope = (zs[i + 1] - zs[i]) / (xs[i + 1] - xs[i])
            return Triple((xs[i] + f * (xs[i + 1] - xs[i])) * k, (zs[i] + f * (zs[i + 1] - zs[i])) * k, slope)
        }
        val t = Math.toRadians(tilt)
        val d = 1.9 * focal * maxOf(pw, ph) / h
        val cx = pw * k / 2
        val s2 = 2
        val bw = w * s2
        val bh = h * s2
        fun project(x: Double, y: Double, z: Double): Point {
            val y2 = (y - ph / 2) * kotlin.math.cos(t) + z * kotlin.math.sin(t)
            val z2 = (y - ph / 2) * kotlin.math.sin(t) - z * kotlin.math.cos(t) + d
            return Point(((focal * (x - cx) / z2 + w / 2.0) * s2).toFloat(), ((focal * y2 / z2 + h / 2.0) * s2).toFloat())
        }
        val buffer = IntArray(bw * bh) { table(it % bw / s2, it / bw / s2) }
        val cols = 96
        val rows = 64
        val shade = DoubleArray(cols)
        val grid = Array(cols + 1) { i -> curve(i * pw / cols) }
        for (i in 0 until cols) {
            val slope = grid[i].third
            shade[i] = 1 - 0.35 * (1 - 1 / kotlin.math.sqrt(1 + slope * slope))
        }
        // the far end of the page first, so that what is nearer is drawn over it
        for (j in 0 until rows) for (i in 0 until cols) {
            val y0 = j * ph / rows
            val y1 = (j + 1) * ph / rows
            val (xa, za, _) = grid[i]
            val (xb, zb, _) = grid[i + 1]
            val q = Quad(project(xa, y0, za), project(xb, y0, zb), project(xb, y1, zb), project(xa, y1, za))
            val toPage = Homography.between(
                q.corners,
                listOf(Point((i * pw / cols).toFloat(), y0.toFloat()), Point(((i + 1) * pw / cols).toFloat(), y0.toFloat()),
                    Point(((i + 1) * pw / cols).toFloat(), y1.toFloat()), Point((i * pw / cols).toFloat(), y1.toFloat())),
            )
            val b = q.bounds()
            for (py in maxOf(0, b.top.toInt()) until minOf(bh, kotlin.math.ceil(b.bottom).toInt() + 1)) {
                for (px in maxOf(0, b.left.toInt()) until minOf(bw, kotlin.math.ceil(b.right).toInt() + 1)) {
                    if (!q.contains(px + 0.5f, py + 0.5f)) continue
                    val p = toPage.map(px + 0.5f, py + 0.5f)
                    val c = page.sample(p.x - 0.5f, p.y - 0.5f)
                    val sh = shade[i].toFloat()
                    buffer[py * bw + px] = Raster.argb((c shr 16 and 0xFF) * sh, (c shr 8 and 0xFF) * sh, (c and 0xFF) * sh)
                }
            }
        }
        val random = java.util.Random(seed)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0f; var g = 0f; var bl = 0f
            for (sy in 0 until s2) for (sx in 0 until s2) {
                val c = buffer[(y * s2 + sy) * bw + x * s2 + sx]
                r += c shr 16 and 0xFF; g += c shr 8 and 0xFF; bl += c and 0xFF
            }
            val light = (1 - 0.2f * (1 - x.toFloat() / w)) / (s2 * s2)
            val grain = random.nextGaussian().toFloat() * 3f
            out[y * w + x] = Raster.argb(r * light + grain, g * light + grain, bl * light + grain)
        }
        return Raster(w, h, out)
    }

    /** A brown wooden table top, its grain running across. */
    fun wood(x: Int, y: Int): Int {
        val grain = 16 * kotlin.math.sin(y * 0.09 + 3 * kotlin.math.sin(x * 0.004)) + 7 * kotlin.math.sin(y * 0.31 + x * 0.002)
        return Raster.argb((118 + grain).toFloat(), (82 + grain * 0.8).toFloat(), (52 + grain * 0.6).toFloat())
    }

    /** A light grey desk, not much darker than paper. */
    fun desk(x: Int, y: Int): Int {
        val v = (178 + 6 * kotlin.math.sin(x * 0.013) * kotlin.math.cos(y * 0.011)).toFloat()
        return Raster.argb(v, v, v + 4)
    }

    /** [picture] with an ellipse of [argb] centred at ([cx], [cy]) painted over it: a thumb holding a page down. */
    fun blot(picture: Raster, cx: Float, cy: Float, rx: Float, ry: Float, argb: Int): Raster {
        val out = Raster(picture.width, picture.height, picture.pixels.copyOf())
        for (y in 0 until out.height) for (x in 0 until out.width) {
            val dx = (x + 0.5f - cx) / rx
            val dy = (y + 0.5f - cy) / ry
            if (dx * dx + dy * dy <= 1f) out[x, y] = argb
        }
        return out
    }

    /** [picture] written to [file] as a PNG, for a person to look at. */
    fun save(picture: Raster, file: File) {
        val image = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, picture.width, picture.height, picture.pixels, 0, picture.width)
        file.parentFile?.mkdirs()
        ImageIO.write(image, "png", file)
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
