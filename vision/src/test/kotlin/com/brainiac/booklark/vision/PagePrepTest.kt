package com.brainiac.booklark.vision

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.exp
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Photos made into a scanned book's pages: a page on a table comes out at its own shape with white paper, a spread as
 * two pages, turned when asked. With BOOKLARK_OCR, what comes out is read back.
 */
class PagePrepTest {
    private val font by lazy { Pages.font("DejaVuSerif.ttf", 30f).also { assumeTrue("No DejaVuSerif here", it != null) }!! }
    private val drawn by lazy { Pages.page(OcrTest.ENGLISH, font) }
    private val out = System.getenv("BOOKLARK_OCR_OUT")?.let(::File)
    private val focal = 0.6 * kotlin.math.hypot(1500.0, 2000.0)
    /** An A4 page seen by a camera from a slant, a little turned. */
    private val corners = Pages.projected(210.0, 297.0, 30.0, 8.0, 1500, 2000, focal)

    private fun lum(c: Int) = (0.299 * (c shr 16 and 0xFF) + 0.587 * (c shr 8 and 0xFF) + 0.114 * (c and 0xFF))

    /** How light the paper is: the lightest tenth of the page's pixels, on average. */
    private fun paper(r: Raster): Double {
        val l = r.pixels.map(::lum).sorted()
        return l.subList(l.size * 9 / 10, l.size).average()
    }

    @Test
    fun aPageOnATableComesOutAtItsShapeAndWhite() {
        val photo = Pages.photo(drawn.picture, corners, 1500, 2000, dim = 0.45f)
        val made = PagePrep.prepare(photo, PagePrep.Options(focal = focal.toFloat()))
        assertNotNull(made.quad)
        val page = made.pages.single()
        out?.let { Pages.save(page, File(it, "prep-page.png")) }
        val shape = page.width.toDouble() / page.height
        println("${page.width}×${page.height}, paper ${"%.0f".format(paper(page))} (in the photo ${"%.0f".format(paper(photo))})")
        assertEquals(1240.0 / 1754, shape, 0.02)
        // from the photos (no focal length known), worked out from the page itself
        val guessed = PagePrep.prepare(photo).pages.single()
        assertEquals(1240.0 / 1754, guessed.width.toDouble() / guessed.height, 0.05)
        assertTrue(page.height <= PagePrep.MAX_SIDE)
        // the light evened: the paper white all over, the left as the right
        val left = page.cropped(0, 0, page.width / 6, page.height)
        val right = page.cropped(page.width * 5 / 6, 0, page.width / 6, page.height)
        assertTrue(paper(left) > 235 && paper(right) > 235, "paper ${paper(left)} on the left, ${paper(right)} on the right")
        // its own colours kept when asked: the left side still in shadow
        val kept = PagePrep.prepare(photo, PagePrep.Options(clean = false)).pages.single()
        assertTrue(paper(kept.cropped(0, 0, kept.width / 6, kept.height)) < 200)
        // turned a quarter
        val turned = PagePrep.prepare(photo, PagePrep.Options(quad = made.quad, turn = 1, focal = focal.toFloat())).pages.single()
        assertEquals(page.height, turned.width)
        assertEquals(page.width, turned.height)
        // read back
        ocr?.let { o ->
            val rate = Pages.errorRate(drawn.text, o.read(page).text)
            println("${"%.2f".format(rate * 100)}% of the letters wrong")
            assertTrue(rate < 0.01, "${rate * 100}% of the letters wrong")
        }
    }

    @Test
    fun aSpreadComesOutAsTwoPages() {
        val left = drawn.picture
        val right = Pages.page(OcrTest.ENGLISH.lines().reversed().joinToString("\n"), font).picture
        val w = left.width + right.width
        val h = left.height
        val spread = Raster(w, h, IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val c = if (x < left.width) left[x, y] else right[x - left.width, y]
            val s = 1 - 0.35f * exp(-((x - left.width) / (0.03f * w)).let { it * it })
            Raster.argb((c shr 16 and 0xFF) * s, (c shr 8 and 0xFF) * s, (c and 0xFF) * s)
        })
        val f = 0.6 * kotlin.math.hypot(2000.0, 1500.0)
        val photo = Pages.photo(spread, Pages.projected(420.0, 297.0, 25.0, -4.0, 2000, 1500, f), 2000, 1500)
        out?.let { Pages.save(photo, File(it, "prep-spread-photo.png")) }
        val made = PagePrep.prepare(photo, PagePrep.Options(focal = f.toFloat()))
        out?.let { made.pages.forEachIndexed { i, p -> Pages.save(p, File(it, "prep-spread-$i.png")) } }
        assertEquals(2, made.pages.size)
        for (p in made.pages) assertEquals(1240.0 / 1754, p.width.toDouble() / p.height, 0.03)
        // or kept whole
        assertEquals(1, PagePrep.prepare(photo, PagePrep.Options(quad = made.quad, split = PagePrep.Split.ONE)).pages.size)
        // and a single page split in two only when asked
        val single = Pages.photo(drawn.picture, corners, 1500, 2000)
        assertEquals(1, PagePrep.prepare(single).pages.size)
        assertEquals(2, PagePrep.prepare(single, PagePrep.Options(split = PagePrep.Split.TWO)).pages.size)
    }

    @Test
    fun aPictureWithNoPageInItIsTakenWhole() {
        // a page photographed so close that no table shows: all of it is the page
        val made = PagePrep.prepare(drawn.picture)
        val page = made.pages.single()
        assertEquals(drawn.picture.width.toDouble(), page.width.toDouble(), drawn.picture.width * 0.01)
        assertEquals(drawn.picture.height.toDouble(), page.height.toDouble(), drawn.picture.height * 0.01)
        // a picture of something else altogether: kept as it is
        val wood = Raster(800, 600, IntArray(800 * 600) { i -> Pages.wood(i % 800, i / 800) })
        val kept = PagePrep.prepare(wood, PagePrep.Options(clean = false))
        assertNull(kept.quad)
        assertEquals(800, kept.pages.single().width)
    }

    companion object {
        private val models = System.getenv("BOOKLARK_OCR")?.let(::File)
        private val ocr: Ocr? by lazy {
            models?.takeIf { File(it, "ocr-text/${OcrPacks.DETECTOR}").isFile }?.let { Ocr(File(it, "ocr-text")) }
        }
    }
}
