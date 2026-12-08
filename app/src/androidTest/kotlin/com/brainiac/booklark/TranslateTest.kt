package com.brainiac.booklark

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.translate.BergamotEngine
import com.brainiac.booklark.translate.BookTranslation
import com.brainiac.booklark.translate.Routing
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.Translations
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Translating on the phone: the English to Italian model is downloaded as the app downloads models (from Mozilla's
 * storage, unpacked and checked), loaded by the library built for the phone, and used on sentences and on a chapter.
 * How fast it goes here is logged (an emulator, so slower than a phone).
 */
@RunWith(AndroidJUnit4::class)
class TranslateTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BooklarkApp
    private val models get() = app.graph.models

    @Test fun englishBecomesItalianOnThePhone() = runBlocking<Unit> {
        val catalog = TranslationCatalog.BUILT_IN
        val pack = catalog.pack(catalog.model("en", "it")!!)
        assertEquals("the app knows the pack", pack, models.pack(pack.id))
        val started = System.nanoTime()
        models.downloader.fetch(pack, models.dir(pack))
        Log.i(TAG, "downloaded ${pack.download shr 20} MB in %.1f s".format((System.nanoTime() - started) / 1e9))
        assertTrue(models.installed(pack))
        BergamotEngine({ models.dir(catalog.pack(it)) }).use { engine ->
            val route = catalog.route("en", "it")!!
            val loading = System.nanoTime()
            val first = engine.translate(route, listOf("The cat is sleeping on the sofa."), html = false).single()
            Log.i(TAG, "loaded and translated in %.1f s: $first".format((System.nanoTime() - loading) / 1e9))
            assertTrue(first, first.contains("gatto", ignoreCase = true))

            val sentences = (1..50).map { "On day $it the old fisherman walked slowly to the harbour and looked at the grey sea." }
            val timed = System.nanoTime()
            val out = engine.translate(route, sentences, html = false)
            val seconds = (System.nanoTime() - timed) / 1e9
            val words = sentences.sumOf { it.split(' ').size }
            Log.i(TAG, "50 sentences ($words words) in %.1f s: %.0f words a second on ${BergamotEngine.defaultWorkers()} threads".format(seconds, words / seconds))
            assertEquals(50, out.size)
            assertTrue(out.first(), out.all { it.contains("mare", ignoreCase = true) })

            val chapter = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>1</title></head><body>
                <h1>The <i>first</i> chapter</h1><p>He opened the <b>door</b> and went out into the rain.</p></body></html>"""
            val doc = Translator(engine, Routing(catalog) { null }).translate(chapter, "it", "en")
            Log.i(TAG, doc.xhtml)
            assertEquals(2, doc.translated)
            // the whole page is still XML (an XML parser throws if not)
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(doc.xhtml)))
            val body = doc.xhtml.substringAfter("<body>").substringBefore("</body>")
            assertTrue(body, body.contains("<i>") && body.contains("<b>") && body.contains("pioggia", ignoreCase = true))
        }
    }

    /**
     * A whole English EPUB translated into Italian the way the reader has it done (its text opened, translated into
     * the book's cache, the translated book written), then opened in MuPDF: its pages are in Italian, side by side
     * they have both, and the picture of the first chapter is still drawn.
     */
    @Test fun anEnglishBookIsReadInItalian() = runBlocking<Unit> {
        val graph = app.graph
        val catalog = TranslationCatalog.BUILT_IN
        val pack = catalog.pack(catalog.model("en", "it")!!)
        models.downloader.fetch(pack, models.dir(pack))
        val dir = File(app.cacheDir, "translate-book").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(Fixtures.storyEpub(File(dir, "story.epub")), "story.epub", null)!!
        val book = graph.library.book(id)!!
        val translations = graph.translations
        try {
            assertEquals(Translations.Source.EPUB, translations.source(book))
            val started = System.nanoTime()
            val outcome = translations.open(book).use { o -> translations.translation(book, o, "it").translate(BookTranslation.Place(1)) }
            Log.i(TAG, "the book in %.1f s: $outcome".format((System.nanoTime() - started) / 1e9))
            assertTrue("$outcome", outcome.translated >= 5 && outcome.missing.isEmpty())

            for (layout in Translator.Layout.entries) {
                val view = translations.view(book, "it", layout)
                MuBook.open(view.file, view.mime).use { mu ->
                    mu.layout(360f, 560f, 11f)
                    val pages = mu.pageCount()
                    val text = buildString { for (i in 0 until pages) append(mu.text(i).text).append('\n') }
                    Log.i(TAG, "$layout: $text")
                    assertTrue(text, text.contains("mare", ignoreCase = true) && text.contains("pescatore", ignoreCase = true))
                    if (layout == Translator.Layout.SIDE_BY_SIDE) assertTrue(text, text.contains("The old fisherman walked slowly"))
                    else assertFalse(text, text.contains("The old fisherman walked slowly"))
                    var pictures = 0
                    for (i in 0 until pages) pictures += mu.renderFit(i, 360, 560).pictures.size
                    assertTrue("$layout keeps its picture", pictures >= 1)
                }
            }
            // the passage of a translated page is found back in the book
            val italian = MuBook.open(translations.view(book, "it", Translator.Layout.TRANSLATED).file, "application/epub+zip").use { mu ->
                mu.layout(360f, 560f, 11f)
                mu.text(0).text.lines().first { it.contains("pescatore", ignoreCase = true) }
            }
            val original = translations.original(book, "it", italian)
            assertEquals("The old fisherman walked slowly to the harbour.", original)
        } finally {
            graph.library.deleteBooks(listOf(id))
            dir.deleteRecursively()
        }
    }

    private companion object {
        const val TAG = "TranslateTest"
    }
}
