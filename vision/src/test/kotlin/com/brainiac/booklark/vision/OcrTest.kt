package com.brainiac.booklark.vision

import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reads pages drawn with this machine's fonts with the real models, when they are here: BOOKLARK_OCR names a folder
 * holding the packs, each in a folder named by its id (`gradle :vision:fetchOcr -Pinto=dir`). Letting through a few
 * letters in a hundred wrong at most; with BOOKLARK_OCR_OUT, pictures of what was found are left there.
 */
class OcrTest {
    @Test
    fun readsAPage() {
        val drawn = Pages.page(ENGLISH, font("DejaVuSerif.ttf", 30f))
        val page = read("english", drawn.picture)
        assertEquals(0, page.turned)
        assertEquals(drawn.lines.size, page.lines.size, page.text)
        assertClose(drawn.text, page.text, 0.02)
    }

    @Test
    fun readsAccentedLetters() {
        val drawn = Pages.page(EUROPEAN, font("LiberationSans-Regular.ttf", 30f))
        assertClose(drawn.text, read("european", drawn.picture).text, 0.03)
    }

    @Test
    fun readsGreekWithItsOwnRecogniser() = with("ocr-el") { greek ->
        val drawn = Pages.page(GREEK, font("DejaVuSans.ttf", 30f))
        assertClose(drawn.text, read("greek", drawn.picture, greek).text, 0.03)
    }

    @Test
    fun readsRussianWithItsOwnRecogniser() = with("ocr-eslav") { russian ->
        val drawn = Pages.page(RUSSIAN, font("DejaVuSerif.ttf", 30f))
        assertClose(drawn.text, read("russian", drawn.picture, russian).text, 0.03)
        // the shapes of Cyrillic letters fool the orientation classifier more easily than Latin ones
        for (q in 1..3) {
            val page = read("russian-turned-$q", drawn.picture.turned(q), russian)
            assertEquals(Math.floorMod(-q, 4), page.turned, "a page turned $q quarters")
            assertClose(drawn.text, page.text, 0.03)
        }
    }

    @Test
    fun standsUpPagesLyingOnTheirSideOrUpsideDown() {
        val drawn = Pages.page(ENGLISH, font("DejaVuSerif.ttf", 30f))
        for (q in 1..3) {
            val page = read("turned-$q", drawn.picture.turned(q))
            assertEquals(Math.floorMod(-q, 4), page.turned, "a page turned $q quarters")
            assertClose(drawn.text, page.text, 0.02)
        }
    }

    @Test
    fun takesThePageAsItIsWhenAsked() {
        val drawn = Pages.page(ENGLISH, font("DejaVuSerif.ttf", 30f))
        val page = read("as-it-is", drawn.picture.turned(2), standUp = false)
        assertEquals(0, page.turned)
        assertTrue(Pages.errorRate(drawn.text, page.text) > 0.5, "an upside-down page left upside down reads as nonsense")
    }

    @Test
    fun readsColumnsOneAfterTheOther() {
        val drawn = Pages.page(ENGLISH + "\n" + ENGLISH, font("DejaVuSerif.ttf", 26f), columns = 2, title = "A Quiet Harbour")
        val page = read("columns", drawn.picture)
        assertClose(drawn.text, page.text, 0.03)
        assertEquals("A Quiet Harbour", page.lines.first().text)
    }

    @Test
    fun readsATiltedPage() {
        val drawn = Pages.page(ENGLISH, font("DejaVuSerif.ttf", 30f))
        val page = read("tilted", Pages.tilted(drawn.picture, 3.0))
        assertEquals(drawn.lines.size, page.lines.size, page.text)
        assertClose(drawn.text, page.text, 0.03)
    }

    @Test
    fun findsWhereEachWordIs() {
        val drawn = Pages.page(ENGLISH, font("DejaVuSerif.ttf", 30f))
        val page = read("words", drawn.picture)
        val found = page.lines.flatMap { it.words }
        val placed = drawn.words.count { (text, box) ->
            found.any { it.text == text && overlap(it.quad.bounds(), box) >= 0.5 }
        }
        assertTrue(placed >= drawn.words.size * 0.9, "$placed of ${drawn.words.size} words found where they are")
    }

    /** [test] with a reader using the recogniser of the pack [id] as well, when that pack is here. */
    private fun with(id: String, test: (Ocr) -> Unit) {
        val dir = File(models, id)
        assumeTrue("No $id pack in $models", File(dir, OcrPacks.RECOGNIZER).isFile)
        Ocr(File(models, "ocr-text"), dir).use(test)
    }

    private fun read(name: String, picture: Raster, with: Ocr = ocr, standUp: Boolean = true): OcrPage {
        val start = System.nanoTime()
        val page = with.read(picture, standUp)
        println("$name: ${page.lines.size} lines in ${(System.nanoTime() - start) / 1_000_000} ms")
        out?.let { Pages.save(picture.turned(page.turned), page, File(it, "$name.png")) }
        return page
    }

    private fun assertClose(expected: String, found: String, most: Double) {
        val rate = Pages.errorRate(expected, found)
        assertTrue(rate <= most, "${"%.1f".format(rate * 100)}% of the letters wrong:\n$found\n--- expected ---\n$expected")
    }

    private fun font(file: String, size: Float) = Pages.font(file, size).also { assumeTrue("No $file here", it != null) }!!

    /** How much of the smaller of [a] and [b] the two share. */
    private fun overlap(a: Box, b: Box): Double {
        val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (w <= 0 || h <= 0) return 0.0
        return (w * h).toDouble() / minOf(a.width * a.height, b.width * b.height)
    }

    companion object {
        private val models = System.getenv("BOOKLARK_OCR")?.let(::File)
        private val out = System.getenv("BOOKLARK_OCR_OUT")?.let(::File)
        private lateinit var ocr: Ocr

        @BeforeClass @JvmStatic
        fun open() {
            assumeTrue("BOOKLARK_OCR isn't set", models != null && File(models, "ocr-text/${OcrPacks.DETECTOR}").isFile)
            ocr = Ocr(File(models, "ocr-text"))
        }

        @AfterClass @JvmStatic
        fun close() {
            if (::ocr.isInitialized) ocr.close()
        }

        val ENGLISH = """
            The lighthouse keeper rose before the sun, as he had every morning for thirty-one years. He climbed the narrow stairs with a lamp in one hand and a cup of tea in the other, counting the steps out of habit rather than need. At the top he wiped the salt from the glass, checked the wick, and looked out over the grey water.
            Nothing moved on the horizon. The fishing boats had not yet left the harbour, and the gulls were still asleep on the rocks below. He wrote the date in his logbook: 14 March 1987, wind from the north-east, visibility good. Then he sat down to wait for the morning ferry, which was, as always, a little late.
        """.trimIndent()

        val EUROPEAN = """
            Où est la gare ? Je voudrais un café crème et deux croissants, s'il vous plaît.
            Die Straße führt über die Brücke zum Schloss; dort gibt es Äpfel, Öl und Käse.
            Perché non andiamo al mare? È già tardi, ma la città è ancora piena di gente.
            ¿Dónde está la estación? Mañana saldremos temprano hacia Córdoba.
            Väsen, fjärd och sjö: så börjar en svensk berättelse om livet på ön.
        """.trimIndent()

        val GREEK = """
            Η θάλασσα ήταν ήρεμη το πρωί, και οι ψαράδες ετοίμαζαν τα δίχτυα τους στο λιμάνι.
            Το απόγευμα φύσηξε δυνατός άνεμος από τον βορρά και τα κύματα έφτασαν ως τον δρόμο.
        """.trimIndent()

        val RUSSIAN = """
            Утром над рекой стоял густой туман, и лодки медленно выходили из гавани.
            К полудню солнце разогнало облака, и город снова ожил.
        """.trimIndent()
    }
}
