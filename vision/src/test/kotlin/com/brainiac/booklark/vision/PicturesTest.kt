package com.brainiac.booklark.vision

import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.util.Random
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Telling type and drawings from photographs, and how much larger a book's pictures are made. */
class PicturesTest {
    private fun photo(name: String): Raster {
        val image = javaClass.getResourceAsStream("/photos/$name.jpg")!!.use { ImageIO.read(it) }
        return Raster(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width))
    }

    /** [picture] shrunk to a [factor]th and back, with grain, as a poor scan would have it. */
    private fun scanned(picture: Raster, factor: Int, seed: Long = 1): Raster {
        val random = Random(seed)
        val small = picture.scaled(picture.width / factor, picture.height / factor)
        return Raster(small.width, small.height, IntArray(small.pixels.size) {
            val p = small.pixels[it]
            val n = random.nextGaussian().toFloat() * 4f
            Raster.argb((p shr 16 and 0xFF) + n, (p shr 8 and 0xFF) + n, (p and 0xFF) + n)
        })
    }

    @Test
    fun pagesOfTypeAreTypeEvenWhenScannedPoorly() {
        val font = Pages.font("DejaVuSerif.ttf", 40f)
        assumeTrue("No DejaVu Serif here", font != null)
        val page = Pages.page(OcrTest.ENGLISH, font!!).picture
        assertEquals(Pictures.Kind.TYPE_OR_DRAWING, Pictures.kind(page))
        for (factor in intArrayOf(2, 4)) {
            val poor = scanned(page, factor)
            assertEquals(Pictures.Kind.TYPE_OR_DRAWING, Pictures.kind(poor), "shrunk $factor times: ${Pictures.flatness(poor)}")
        }
    }

    @Test
    fun drawingsAreDrawings() {
        // a comic's panel: flat colours, black lines
        val image = BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(250, 244, 220)
        g.fillRect(0, 0, 400, 300)
        g.color = Color(120, 190, 240)
        g.fillRect(0, 0, 400, 140)
        g.color = Color(90, 160, 70)
        g.fillRect(0, 210, 400, 90)
        g.color = Color(230, 70, 60)
        g.fill(Ellipse2D.Double(140.0, 90.0, 120.0, 140.0))
        g.color = Color.BLACK
        g.stroke = BasicStroke(5f)
        g.draw(Ellipse2D.Double(140.0, 90.0, 120.0, 140.0))
        g.drawRect(4, 4, 392, 292)
        g.dispose()
        val panel = Raster(400, 300, image.getRGB(0, 0, 400, 300, null, 0, 400))
        assertEquals(Pictures.Kind.TYPE_OR_DRAWING, Pictures.kind(panel), "${Pictures.flatness(panel)}")
        assertEquals(Pictures.Kind.TYPE_OR_DRAWING, Pictures.kind(scanned(panel, 2)))
    }

    @Test
    fun photographsArePhotographs() {
        // scikit-image's sample photographs (public domain and CC0, see photos/README.md)
        for (name in listOf("astronaut", "chelsea", "coffee")) {
            val picture = photo(name)
            assertEquals(Pictures.Kind.PHOTOGRAPH, Pictures.kind(picture), "$name: ${Pictures.flatness(picture)}")
        }
    }

    @Test
    fun picturesShortOfPixelsAreMadeLarger() {
        // a whole page (A4, 595×842 points) scanned at different resolutions (a pixel more, so it isn't just under)
        fun page(ppi: Int) = UpscalePlan.factor(595 * ppi / 72 + 1, 842 * ppi / 72 + 1, 595f, 842f)
        assertEquals(4, page(72))
        assertEquals(4, page(96))
        assertEquals(2, page(100))
        assertEquals(2, page(150))
        assertEquals(1, page(200))
        assertEquals(1, page(300))
        // short of pixels one way: stretched across
        assertEquals(2, UpscalePlan.factor(600, 1600, 300f, 400f))
        // so large the cap holds it back: twice, or not at all
        assertEquals(2, UpscalePlan.factor(1500, 2000, 1500f, 2000f))
        assertEquals(1, UpscalePlan.factor(3000, 2000, 3000f, 2000f))
        // rules, bullets and the like, and pictures not drawn at all
        assertEquals(1, UpscalePlan.factor(400, 4, 400f, 2f))
        assertEquals(1, UpscalePlan.factor(16, 16, 40f, 40f))
        assertEquals(1, UpscalePlan.factor(300, 300, 0f, 100f))
    }

    @Test
    fun theFaithfulModelLeavesPhotographsAlone() {
        assertTrue(UpscalePlan.worth(Upscaler.Kind.FAITHFUL, Pictures.Kind.TYPE_OR_DRAWING))
        assertFalse(UpscalePlan.worth(Upscaler.Kind.FAITHFUL, Pictures.Kind.PHOTOGRAPH))
        assertTrue(UpscalePlan.worth(Upscaler.Kind.SHARP, Pictures.Kind.PHOTOGRAPH))
        assertTrue(UpscalePlan.worth(Upscaler.Kind.SHARP, Pictures.Kind.TYPE_OR_DRAWING))
    }

    @Test
    fun aPictureUnderAFinerOneIsLeftAsItIs() {
        // a layered scan: the paper at 133 pixels to the inch, the type over it at 400
        val paper = UpscalePlan.Placed(0f, 0f, 595f, 842f, 133f)
        val type = UpscalePlan.Placed(0f, 0f, 595f, 842f, 400f)
        assertTrue(UpscalePlan.hidden(listOf(paper, type), 0))
        assertFalse(UpscalePlan.hidden(listOf(paper, type), 1))
        // the same two the other way round: the fine one is under, the coarse one shows
        assertFalse(UpscalePlan.hidden(listOf(type, paper), 0))
        // a picture beside another, or under one of about its own fineness, shows
        val plate = UpscalePlan.Placed(100f, 100f, 300f, 300f, 90f)
        assertFalse(UpscalePlan.hidden(listOf(plate, UpscalePlan.Placed(300f, 100f, 500f, 300f, 400f)), 0))
        assertFalse(UpscalePlan.hidden(listOf(plate, UpscalePlan.Placed(100f, 100f, 300f, 300f, 120f)), 0))
        // only half covered: it shows
        assertFalse(UpscalePlan.hidden(listOf(plate, UpscalePlan.Placed(100f, 100f, 300f, 200f, 400f)), 0))
    }
}
