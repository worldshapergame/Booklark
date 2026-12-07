package com.brainiac.booklark.vision

import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import kotlin.math.hypot
import kotlin.test.assertTrue

/**
 * A book's page photographed open, curving up towards the spine: barely curved, straightening is enough; curved as a
 * thick book's page is, it is taken for bent, and flattened it reads where straightened alone it doesn't. With the
 * real models, when BOOKLARK_OCR holds the flattener too.
 */
class FlattenerTest {
    @Test
    fun aBentPageIsFlattened() {
        val drawn = Pages.page(OcrTest.ENGLISH, Pages.font("DejaVuSerif.ttf", 30f).also { assumeTrue("No DejaVuSerif here", it != null) }!!)
        for ((name, lift, tilt) in listOf(Triple("gently", 0.08, 15.0), Triple("steeply", 0.16, 15.0), Triple("thick", 0.35, 35.0), Triple("thicker", 0.5, 40.0))) {
            val photo = Pages.bent(drawn.picture, W, H, FOCAL.toDouble(), lift, tilt)
            val found = PageFinder.find(photo)
            assertTrue(found != null, "the page is found ($name)")
            println("$name: its edges bow ${"%.1f".format(found.bow * 100)}% from straight")
            val quad = PageFinder.refine(photo, found.quad)
            val (w, h) = PageFinder.flatSize(quad, W, H, FOCAL)
            val straight = photo.warped(quad, w, h)
            val start = System.nanoTime()
            val flat = flattener.flatten(straight)
            println("$name: flattened ${straight.width}×${straight.height} to ${flat.width}×${flat.height} in ${(System.nanoTime() - start) / 1_000_000} ms")
            val before = Pages.errorRate(drawn.text, ocr.read(straight).text)
            val after = Pages.errorRate(drawn.text, ocr.read(flat).text)
            println("$name: ${"%.1f".format(before * 100)}% of the letters wrong straightened, ${"%.1f".format(after * 100)}% flattened")
            out?.let {
                Pages.save(photo, File(it, "bent-$name.png"))
                Pages.save(straight, File(it, "bent-$name-straightened.png"))
                Pages.save(flat, File(it, "bent-$name-flattened.png"))
            }
            if (lift < 0.2) {
                // barely curved: straightening is enough, and it isn't taken for bent
                assertTrue(!found.bent, "taken for bent ($name)")
                assertTrue(before <= 0.01, "straightened, ${"%.1f".format(before * 100)}% of the letters are wrong ($name)")
            } else {
                assertTrue(found.bent, "not taken for bent ($name)")
                assertTrue(after <= 0.05, "flattened, ${"%.1f".format(after * 100)}% of the letters are wrong ($name)")
                assertTrue(after < before, "flattening didn't help ($name)")
            }
        }
    }

    companion object {
        private val models = System.getenv("BOOKLARK_OCR")?.let(::File)
        private val out = System.getenv("BOOKLARK_OCR_OUT")?.let(::File)
        private lateinit var ocr: Ocr
        private lateinit var flattener: Flattener
        private const val W = 1500
        private const val H = 2000
        private val FOCAL = 0.6f * hypot(W.toFloat(), H.toFloat())

        @BeforeClass @JvmStatic
        fun open() {
            assumeTrue("BOOKLARK_OCR isn't set", models != null && File(models, "ocr-text/${OcrPacks.DETECTOR}").isFile)
            assumeTrue("No flattener in $models", File(models, "${OcrPacks.FLATTEN.id}/${OcrPacks.FLATTENER}").isFile)
            ocr = Ocr(File(models, "ocr-text"))
            flattener = Flattener(File(models, OcrPacks.FLATTEN.id))
        }

        @AfterClass @JvmStatic
        fun close() {
            if (::ocr.isInitialized) ocr.close()
            if (::flattener.isInitialized) flattener.close()
        }
    }
}
