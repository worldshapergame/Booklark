package com.brainiac.booklark.vision

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Enhances pictures with the real models on this machine's build of the library, when asked: BOOKLARK_UPSCALE names
 * the models' folder (`gradle :vision:test` with BOOKLARK_UPSCALE=1 builds both and passes them on). With BOOKLARK_OCR
 * too, the enhanced pages are read; with BOOKLARK_UPSCALE_OUT, the pictures are left there to look at.
 */
class UpscalerTest {
    @Test
    fun ncnnRunsTheModelsAsTheyWereMade() {
        // the single-precision copies, run by ncnn and by a plain forward pass here: the graph, the weights' order,
        // the pixel shuffle and the input added back all agree
        val fp32 = File(System.getenv("BOOKLARK_UPSCALE_FP32") ?: "")
        assumeTrue("No single-precision models", File(fp32, "faithful.param").isFile)
        val picture = picture(23, 17)
        for (kind in Upscaler.Kind.entries) {
            val param = File(fp32, kind.file + ".param").readText()
            val weights = File(fp32, kind.file + ".bin").readBytes()
            val expected = Reference(param, weights).run(picture)
            val found = Upscaler.open(param.toByteArray(), weights, kind, gpu = false).use { it.upscale(picture) }
            var worst = 0
            var sum = 0L
            for (i in expected.pixels.indices) for (shift in intArrayOf(16, 8, 0)) {
                val d = abs((expected.pixels[i] shr shift and 0xFF) - (found.pixels[i] shr shift and 0xFF))
                worst = maxOf(worst, d)
                sum += d
            }
            assertTrue(worst <= 1, "$kind: a level out by $worst")
            assertTrue(sum < expected.pixels.size * 3 / 50, "$kind: out by ${sum.toDouble() / expected.pixels.size / 3} on average")
        }
    }

    @Test
    fun poorScansOfTypeComeBackCloserThanSmoothlyEnlarged() {
        val font = Pages.font("DejaVuSerif.ttf", 50f)
        assumeTrue("No DejaVu Serif here", font != null)
        // a page set at 300 pixels an inch (12-point type), scanned at 75 and saved as a JPEG
        val drawn = Pages.page(OcrTest.ENGLISH, font!!, height = 1752)
        val page = drawn.picture
        val poor = jpeg(page.scaled(page.width / 4, page.height / 4), 0.75f)
        val smooth = bicubic(poor, 4)
        save("page-poor", poor)
        save("page-bicubic", smooth)
        val baseline = Ssim.of(page, smooth)
        val read = HashMap<String, Double>()
        for (kind in Upscaler.Kind.entries) {
            val (big, seconds) = timed { upscaler(kind).upscale(poor) }
            save("page-${kind.file}", big)
            val ssim = Ssim.of(page, big)
            println("$kind: SSIM $ssim against $baseline smoothly enlarged; ${"%.2f".format(seconds)} s for ${poor.width}×${poor.height}")
            assertTrue(ssim > baseline + 0.05, "$kind: SSIM $ssim, smoothly enlarged $baseline")
            if (ocr != null) read[kind.file] = Pages.errorRate(drawn.text, ocr!!.read(big, standUp = false).text)
        }
        ocr?.let {
            val before = Pages.errorRate(drawn.text, it.read(smooth, standUp = false).text)
            println("Letters read wrong: smoothly enlarged $before, enhanced $read")
            assertTrue(read.getValue("faithful") < 0.01, "faithful: ${read["faithful"]}")
            assertTrue(read.getValue("faithful") < before, "faithful ${read["faithful"]}, smoothly enlarged $before")
        }
    }

    @Test
    fun noSeamsBetweenTiles() {
        val font = Pages.font("DejaVuSans.ttf", 12f)
        assumeTrue("No DejaVu Sans here", font != null)
        val picture = Pages.page(OcrTest.ENGLISH, font!!, width = 400, height = 400, margin = 10).picture
        for (kind in Upscaler.Kind.entries) {
            val param = File(models, kind.file + ".param").readBytes()
            val weights = File(models, kind.file + ".bin").readBytes()
            fun cut(tile: Int) = Upscaler(kind, NcnnModel(param, weights, false, Ocr.defaultThreads()), tile).use { it.upscale(picture) }
            val whole = cut(1000)
            val tiled = cut(64)
            var worst = 0
            var sum = 0L
            for (i in whole.pixels.indices) for (shift in intArrayOf(16, 8, 0)) {
                val d = abs((whole.pixels[i] shr shift and 0xFF) - (tiled.pixels[i] shr shift and 0xFF))
                worst = maxOf(worst, d)
                sum += d
            }
            val mean = sum.toDouble() / whole.pixels.size / 3
            println("$kind: tiles of 64 against one: out by $worst at most, $mean on average")
            assertTrue(worst <= 12 && mean < 0.05, "$kind: $worst at most, $mean on average")
        }
    }

    @Test
    fun twiceAsLargeAndTransparent() {
        val picture = picture(50, 30) { x, _ -> if (x < 25) 0 else 255 }
        val big = upscaler(Upscaler.Kind.FAITHFUL).upscale(picture, factor = 2)
        assertEquals(100, big.width)
        assertEquals(60, big.height)
        assertEquals(0, big[10, 30] ushr 24)
        assertEquals(255, big[90, 30] ushr 24)
    }

    @Test
    fun goesOnWithoutAGpu() {
        val gpu = Ncnn.gpu()
        println("GPU: ${gpu ?: "none"}")
        Upscaler.open(models, Upscaler.Kind.FAITHFUL, gpu = true).use { upscaler ->
            assertEquals(gpu != null, upscaler.onGpu)
            assertEquals(Upscaler.SCALE * 20, upscaler.upscale(picture(20, 20)).width)
        }
        Upscaler.open(models, Upscaler.Kind.FAITHFUL, gpu = false).use { assertFalse(it.onGpu) }
    }

    @Test
    fun damagedModelsAreRefused() {
        val param = File(models, "faithful.param").readBytes()
        val weights = File(models, "faithful.bin").readBytes()
        assertFailsWith<IOException> { Upscaler.open(weights, weights, Upscaler.Kind.FAITHFUL, gpu = false) }
        assertFailsWith<IOException> { Upscaler.open(param, weights.copyOf(weights.size - 100), Upscaler.Kind.FAITHFUL, gpu = false) }
        assertFailsWith<IOException> { Upscaler.open(param, weights + ByteArray(8), Upscaler.Kind.FAITHFUL, gpu = false) }
        // the graph without its output
        val lines = String(param).lines().filterNot { it.startsWith("BinaryOp") }.toMutableList()
        lines[1] = lines[1].split(' ').joinToString(" ") { (it.toInt() - 1).toString() }
        val cut = lines.joinToString("\n").toByteArray()
        Upscaler.open(cut, weights, Upscaler.Kind.FAITHFUL, gpu = false).use { upscaler ->
            assertFailsWith<IOException> { upscaler.upscale(picture(8, 8)) }
        }
    }

    @Test
    fun timed() {
        val picture = picture(512, 512)
        for (kind in Upscaler.Kind.entries) {
            val upscaler = upscaler(kind)
            upscaler.upscale(picture(64, 64))
            val (_, seconds) = timed { upscaler.upscale(picture) }
            println("$kind: ${"%.1f".format(seconds / 0.262144)} s a megapixel on ${Ocr.defaultThreads()} CPU threads here")
        }
    }

    private fun upscaler(kind: Upscaler.Kind) = open.getOrPut(kind) { Upscaler.open(models, kind, gpu = false) }

    private fun picture(w: Int, h: Int, seed: Long = 1, alpha: (Int, Int) -> Int = { _, _ -> 255 }): Raster {
        // smooth shapes with grain, more like a picture than noise is
        val random = Random(seed)
        return Raster(w, h, IntArray(w * h) {
            val x = it % w
            val y = it / w
            val n = random.nextGaussian().toFloat() * 6
            val c = Raster.argb(128 + 100 * kotlin.math.sin(x / 3f) + n, 128 + 90 * kotlin.math.cos(y / 4f) + n, ((x * 7 + y * 3) % 256).toFloat())
            (alpha(x, y) shl 24) or (c and 0xFFFFFF)
        })
    }

    private fun jpeg(picture: Raster, quality: Float): Raster {
        val image = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, picture.width, picture.height, picture.pixels, 0, picture.width)
        val bytes = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        ImageIO.createImageOutputStream(bytes).use { out ->
            writer.output = out
            val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = quality }
            writer.write(null, IIOImage(image, null, null), param)
        }
        writer.dispose()
        val back = ImageIO.read(ByteArrayInputStream(bytes.toByteArray()))
        return Raster(back.width, back.height, back.getRGB(0, 0, back.width, back.height, null, 0, back.width))
    }

    private fun bicubic(picture: Raster, factor: Int): Raster {
        val image = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, picture.width, picture.height, picture.pixels, 0, picture.width)
        val w = picture.width * factor
        val h = picture.height * factor
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.drawImage(image, 0, 0, w, h, null)
        g.dispose()
        return Raster(w, h, out.getRGB(0, 0, w, h, null, 0, w))
    }

    private fun save(name: String, picture: Raster) {
        val dir = out ?: return
        dir.mkdirs()
        val image = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, picture.width, picture.height, picture.pixels, 0, picture.width)
        ImageIO.write(image, "png", File(dir, "$name.png"))
    }

    private fun <T> timed(block: () -> T): Pair<T, Double> {
        val start = System.nanoTime()
        val result = block()
        return result to (System.nanoTime() - start) / 1e9
    }

    /** Real-ESRGAN's compact network run plainly from ncnn's files in single precision: what ncnn ought to give. */
    private class Reference(param: String, weights: ByteArray) {
        private class Conv(val out: Int, val inp: Int, val w: FloatArray, val bias: FloatArray, val slopes: FloatArray?)

        private val convs = ArrayList<Conv>()
        private var scale = 0

        init {
            val data = ByteBuffer.wrap(weights).order(ByteOrder.LITTLE_ENDIAN)
            fun floats(n: Int) = FloatArray(n) { data.float }
            var channels = 3
            for (line in param.lines().drop(2).filter { it.isNotBlank() }) {
                val parts = line.split(Regex("\\s+"))
                val values = parts.filter { '=' in it }.associate { it.substringBefore('=').toInt() to it.substringAfter('=') }
                when (parts[0]) {
                    "Convolution" -> {
                        val out = values.getValue(0).toInt()
                        assertEquals("3", values[1])
                        assertEquals(0, data.int, "single precision")
                        convs += Conv(out, channels, floats(values.getValue(6).toInt()), floats(out), null)
                        channels = out
                    }
                    "PReLU" -> {
                        val last = convs.removeAt(convs.size - 1)
                        convs += Conv(last.out, last.inp, last.w, last.bias, floats(values.getValue(0).toInt()))
                    }
                    "PixelShuffle" -> scale = values.getValue(0).toInt()
                }
            }
            assertFalse(data.hasRemaining(), "every weight used")
        }

        fun run(picture: Raster): Raster {
            val w = picture.width
            val h = picture.height
            var x = FloatArray(3 * w * h)
            for (i in 0 until w * h) {
                val p = picture.pixels[i]
                x[i] = (p shr 16 and 0xFF) / 255f
                x[w * h + i] = (p shr 8 and 0xFF) / 255f
                x[2 * w * h + i] = (p and 0xFF) / 255f
            }
            val input = x
            for (c in convs) x = conv(c, x, w, h)
            val s = scale
            val ow = w * s
            val out = IntArray(ow * h * s)
            for (y in 0 until h * s) for (xx in 0 until ow) {
                val levels = IntArray(3) { ch ->
                    // PyTorch's pixel shuffle: channel ch·s² + (y mod s)·s + (x mod s); plus the input, repeated
                    val v = x[((ch * s * s + (y % s) * s + xx % s) * h + y / s) * w + xx / s] + input[(ch * h + y / s) * w + xx / s]
                    (v * 255f + 0.5f).coerceIn(0f, 255f).toInt()
                }
                out[y * ow + xx] = (0xFF shl 24) or (levels[0] shl 16) or (levels[1] shl 8) or levels[2]
            }
            return Raster(ow, h * s, out)
        }

        private fun conv(c: Conv, x: FloatArray, w: Int, h: Int): FloatArray {
            val n = w * h
            val out = FloatArray(c.out * n)
            for (o in 0 until c.out) {
                val base = o * n
                java.util.Arrays.fill(out, base, base + n, c.bias[o])
                for (i in 0 until c.inp) for (ky in 0 until 3) for (kx in 0 until 3) {
                    val k = c.w[((o * c.inp + i) * 3 + ky) * 3 + kx]
                    for (y in maxOf(0, 1 - ky) until minOf(h, h + 1 - ky)) {
                        val from = i * n + (y + ky - 1) * w + kx - 1
                        val to = base + y * w
                        for (xx in maxOf(0, 1 - kx) until minOf(w, w + 1 - kx)) out[to + xx] += k * x[from + xx]
                    }
                }
                c.slopes?.let { a -> for (j in base until base + n) if (out[j] < 0f) out[j] *= a[o] }
            }
            return out
        }
    }

    /** The structural likeness of two pictures' brightness (SSIM), averaged over 8×8 windows a few pixels apart. */
    private object Ssim {
        fun of(a: Raster, b: Raster): Double {
            assertEquals(a.width, b.width)
            assertEquals(a.height, b.height)
            val la = a.luminance()
            val lb = b.luminance()
            val c1 = (0.01 * 255) * (0.01 * 255)
            val c2 = (0.03 * 255) * (0.03 * 255)
            var total = 0.0
            var count = 0
            for (y0 in 0..a.height - 8 step 4) for (x0 in 0..a.width - 8 step 4) {
                var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
                for (y in y0 until y0 + 8) for (x in x0 until x0 + 8) {
                    val p = la[y * a.width + x].toDouble()
                    val q = lb[y * a.width + x].toDouble()
                    sa += p; sb += q; saa += p * p; sbb += q * q; sab += p * q
                }
                val ma = sa / 64
                val mb = sb / 64
                val va = saa / 64 - ma * ma
                val vb = sbb / 64 - mb * mb
                val cov = sab / 64 - ma * mb
                total += (2 * ma * mb + c1) * (2 * cov + c2) / ((ma * ma + mb * mb + c1) * (va + vb + c2))
                count++
            }
            return (total / count * 1000).roundToInt() / 1000.0
        }
    }

    companion object {
        private val models = File(System.getenv("BOOKLARK_UPSCALE") ?: "")
        private val out = System.getenv("BOOKLARK_UPSCALE_OUT")?.let(::File)
        private val open = HashMap<Upscaler.Kind, Upscaler>()
        private var ocr: Ocr? = null

        @BeforeClass @JvmStatic
        fun load() {
            assumeTrue("BOOKLARK_UPSCALE isn't set", File(models, "faithful.param").isFile)
            Ncnn.load(System.getenv("BOOKLARK_UPSCALE_LIB")?.let(::File))
            val text = System.getenv("BOOKLARK_OCR")?.let { File(it, "ocr-text") }
            if (text != null && File(text, OcrPacks.DETECTOR).isFile) ocr = Ocr(text)
        }

        @org.junit.AfterClass @JvmStatic
        fun close() {
            open.values.forEach { it.close() }
            open.clear()
            ocr?.close()
        }
    }
}
