package com.brainiac.booklark

import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.audiobook.languageLabel
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.scan.ScanMaker
import com.brainiac.booklark.translate.BergamotEngine
import com.brainiac.booklark.translate.BookTranslation
import com.brainiac.booklark.translate.Routing
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.PageTranslations
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.ui.reader.OverDrawing
import com.brainiac.booklark.ui.reader.OverPage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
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

    /**
     * A PDF's page translated where it stands: its paragraphs found, translated into Italian with the real model, and
     * set over the page as drawn, each inside the page, covered in the page's white and set in its black ink. The
     * page's number, with no words, is left as it is.
     */
    @Test fun aPdfPageIsTranslatedOverIt() = runBlocking<Unit> {
        val graph = app.graph
        val catalog = TranslationCatalog.BUILT_IN
        val pack = catalog.pack(catalog.model("en", "it")!!)
        models.downloader.fetch(pack, models.dir(pack))
        val dir = File(app.cacheDir, "translate-pages").apply { deleteRecursively(); mkdirs() }
        val made = Fixtures.printedPdf(File(dir, "printed.pdf"))
        val id = graph.importer.importFile(made.file, "printed.pdf", null)!!
        graph.library.setLanguage(id, "en")
        val book = graph.library.book(id)!!
        try {
            assertTrue(graph.translations.overPages(book))
            MuBook.open(made.file, "application/pdf").use { mu ->
                val started = System.nanoTime()
                val page = graph.pageTranslations.page(book, mu, 0, "it", null)
                Log.i(TAG, "a page in %.1f s".format((System.nanoTime() - started) / 1e9))
                assertTrue("$page", page is PageTranslations.Page.Ready)
                val ready = page as PageTranslations.Page.Ready
                val italian = ready.blocks.joinToString("\n") { it.translation }
                Log.i(TAG, italian)
                val things = listOf("frutteto", "fiume", "lanterna", "prato", "porto", "camino", "salice", "ciottol", "cardo", "rame", "cancello")
                assertTrue(italian, italian.contains("parte", ignoreCase = true) && things.count { italian.contains(it, ignoreCase = true) } >= 3)
                assertFalse(italian, italian.contains("tells of the"))
                assertTrue(ready.blocks.none { it.block.text.contains('–') && it.block.text.none(Char::isLetter) })
                val box = mu.bounds(0)
                for (o in ready.blocks) {
                    val b = o.block
                    assertTrue("${b.text} inside the page", b.x0 >= 0f && b.y0 >= 0f && b.x1 <= box.width && b.y1 <= box.height)
                }
                // the same page again comes from memory
                assertSame(page, graph.pageTranslations.page(book, mu, 0, "it", null))

                val drawn = mu.renderFit(0, 600, 900).bitmap
                val set = OverDrawing.set(OverPage(ready.blocks, "it", serif = true, ready.dx, ready.dy), drawn, box)
                assertEquals(ready.blocks.size, set.size)
                for (s in set) {
                    assertTrue(Integer.toHexString(s.paper), PageOverlay.luma(s.paper) > 240)
                    assertTrue(Integer.toHexString(s.layout.paint.color), PageOverlay.luma(s.layout.paint.color) < 60)
                    assertTrue("${s.size}", s.size > 0f && s.size <= 18.5f)
                }
            }
        } finally {
            graph.library.deleteBooks(listOf(id))
            dir.deleteRecursively()
        }
    }

    /**
     * Copies saved translated: an EPUB's, the book in Italian as an EPUB, and a PDF's, its pages with the translation
     * drawn over them; each saved in Downloads and put in the library beside the book, in Italian, with its Italian
     * words as its text (the PDF's under its pictures, as MuPDF reads them).
     */
    @Test fun translatedCopiesAreSavedAndPutInTheLibrary() = runBlocking<Unit> {
        val graph = app.graph
        val catalog = TranslationCatalog.BUILT_IN
        val pack = catalog.pack(catalog.model("en", "it")!!)
        models.downloader.fetch(pack, models.dir(pack))
        val dir = File(app.cacheDir, "translate-copies").apply { deleteRecursively(); mkdirs() }
        val folder = graph.library.createFolder(null, "Copies")
        val story = graph.importer.importFile(Fixtures.storyEpub(File(dir, "story.epub")), "story.epub", folder)!!
        val printed = graph.importer.importFile(Fixtures.printedPdf(File(dir, "printed.pdf")).file, "printed.pdf", folder)!!
        graph.library.setLanguage(printed, "en")
        val made = ArrayList<Translations.Copy>()
        try {
            for ((id, pages) in listOf(story to false, printed to true)) {
                val book = graph.library.book(id)!!
                val started = System.nanoTime()
                graph.translations.saveCopy(book, Translations.Choice("it", Translator.Layout.TRANSLATED), pages, null, wifiOnly = false)
                val copy = withTimeoutOrNull(300_000) { graph.translations.copies.first { it[id]?.running == false } }?.get(id)
                Log.i(TAG, "the copy in %.1f s: $copy".format((System.nanoTime() - started) / 1e9))
                assertNotNull("not made in time", copy)
                made += copy!!
                assertEquals(copy.problem, Translations.Phase.DONE, copy.phase)
                assertEquals(if (pages) "PDF" else "EPUB", copy.format)
                assertEquals(ScanMaker.fileName("${book.title} (Italian)") + if (pages) ".pdf" else ".epub", copy.name)
                if (android.os.Build.VERSION.SDK_INT >= 29) assertEquals("Downloads", copy.place)
                val it = graph.library.book(copy.made!!)!!
                assertEquals("${book.title} (Italian)", it.title)
                assertEquals("it", it.language)
                assertEquals("beside the book", folder, it.folderId)
                MuBook.open(graph.storage, it).use { mu ->
                    if (mu.reflowable) mu.layout(360f, 560f, 11f)
                    val text = buildString { for (i in 0 until mu.pageCount()) append(mu.text(i).text).append('\n') }
                    Log.i(TAG, "${copy.name}: $text")
                    if (pages) {
                        assertEquals(graph.library.book(id)!!.pageCount, mu.pageCount())
                        val things = listOf("frutteto", "fiume", "lanterna", "prato", "porto", "camino", "salice", "ciottol", "cardo", "rame", "cancello")
                        assertTrue(text, text.contains("parte", ignoreCase = true) && things.count { t -> text.contains(t, ignoreCase = true) } >= 3)
                        assertFalse(text, text.contains("tells of the"))
                    } else {
                        assertTrue(text, text.contains("pescatore", ignoreCase = true))
                        assertFalse(text, text.contains("The old fisherman walked slowly"))
                        assertEquals("The Grey Sea (Italian)", mu.metaNow("info:Title"))
                    }
                }
            }
        } finally {
            graph.library.deleteBooks(listOfNotNull(story, printed) + made.mapNotNull { it.made })
            graph.library.deleteFolders(listOf(folder), keepBooks = false)
            if (android.os.Build.VERSION.SDK_INT >= 29) for (c in made) c.name?.let { name ->
                app.contentResolver.delete(
                    android.provider.MediaStore.Downloads.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name),
                )
            }
            dir.deleteRecursively()
        }
    }

    /**
     * A book read translated is read aloud translated: in Italian, with the Italian voice, from the translated book's
     * pages (the copy of it the reader shows); side by side, each paragraph in its own language's voice; and a PDF with
     * the translation drawn over its pages, in that translation.
     */
    @Test fun aTranslatedBookIsReadAloudInItsLanguage() = runBlocking<Unit> {
        val graph = app.graph
        val catalog = TranslationCatalog.BUILT_IN
        val pack = catalog.pack(catalog.model("en", "it")!!)
        models.downloader.fetch(pack, models.dir(pack))
        val mods = graph.mods
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(Fixtures.humMod(msPerLetter = 10, languages = listOf("en", "it")))))
        val before = graph.settings.listen.first()
        graph.settings.updateListen { it.copy(voice = "hum:hum", detect = false) }
        val dir = File(app.cacheDir, "translate-aloud").apply { deleteRecursively(); mkdirs() }
        val id = graph.importer.importFile(Fixtures.storyEpub(File(dir, "story.epub")), "story.epub", null)!!
        val book = graph.library.book(id)!!
        val translations = graph.translations
        translations.open(book).use { o -> translations.translation(book, o, "it").translate(BookTranslation.Place(0)) }
        // every book in the library before the app is shown, as NarratorTest does: twice the emulator's renderer died
        // (its host process, segfaulting) as a book was imported under the library on screen while the voice changed books
        val printed = Fixtures.printedPdf(File(dir, "printed.pdf"))
        val pdfId = graph.importer.importFile(printed.file, "printed.pdf", null)!!
        graph.library.setLanguage(pdfId, "en")
        val pdf = graph.library.book(pdfId)!!
        // the speaker is given to an app on screen
        val shown = ActivityScenario.launch(MainActivity::class.java)
        try {
            Log.i(TAG, "reading the translation")
            val translated = Translations.Choice("it", Translator.Layout.TRANSLATED)
            graph.narrator.start(book, reflowed = false, layout = null, Mark(0, 0), translated)
            val heard = listen(id) { said -> said.any { it.second.contains("pescatore", ignoreCase = true) } }
            Log.i(TAG, "translated: $heard")
            val l = graph.narrator.state.value!!
            assertEquals(translated, l.translated)
            assertEquals("it", l.language)
            assertEquals(translations.writtenAt(book, translated), l.written)
            assertTrue("$heard", heard.all { it.first == "it" })
            assertFalse("$heard", heard.any { it.second.contains("fisherman") })

            Log.i(TAG, "reading side by side")
            val both = Translations.Choice("it", Translator.Layout.SIDE_BY_SIDE)
            graph.narrator.start(book, reflowed = false, layout = null, Mark(0, 0), both)
            val mixed = listen(id) { said -> said.any { it.first == "en" } && said.any { it.first == "it" } && said.size >= 4 }
            Log.i(TAG, "side by side: $mixed")
            assertTrue("$mixed", mixed.any { it.first == "en" && it.second.contains("fisherman") })
            assertTrue("$mixed", mixed.any { it.first == "it" && it.second.contains("pescatore", ignoreCase = true) })

            // a PDF with the translation drawn over its pages: each page heard in it, in Italian, the pages its own
            Log.i(TAG, "reading a PDF in the translation drawn over it")
            graph.narrator.start(pdf, reflowed = false, layout = null, Mark(0, 0), over = "it")
            val over = listen(pdfId) { said -> said.size >= 2 }
            Log.i(TAG, "drawn over: $over")
            val o = graph.narrator.state.value!!
            assertEquals("it", o.over)
            assertEquals("it", o.language)
            assertTrue("$over", over.all { it.first == "it" })
            val things = listOf("frutteto", "fiume", "lanterna", "prato", "porto", "camino", "salice", "ciottol", "cardo", "rame", "cancello", "parte")
            assertTrue("$over", over.any { (_, t) -> things.any { t.contains(it, ignoreCase = true) } })
            assertFalse("$over", over.any { it.second.contains("tells of the") })
        } finally {
            graph.narrator.stop()
            withTimeoutOrNull(5_000) { graph.narrator.state.first { it == null } }
            graph.library.deleteBooks(listOf(id, pdfId))
            graph.settings.updateListen { before }
            mods.remove("hum")
            dir.deleteRecursively()
            shown.close()
        }
    }

    @Test fun audiobooksAreMadeInTheLanguageChosen() = runBlocking<Unit> {
        val graph = app.graph
        val catalog = TranslationCatalog.BUILT_IN
        val pack = catalog.pack(catalog.model("en", "it")!!)
        models.downloader.fetch(pack, models.dir(pack))
        val mods = graph.mods
        mods.ready()
        mods.install(mods.open(ByteArrayInputStream(Fixtures.humMod(msPerLetter = 2, languages = listOf("en", "it")))))
        val before = graph.settings.listen.first()
        graph.settings.updateListen { it.copy(voice = "hum:hum", detect = false) }
        val dir = File(app.cacheDir, "translate-audiobook").apply { deleteRecursively(); mkdirs() }
        var pdfId: Long? = null
        val id = graph.importer.importFile(Fixtures.storyEpub(File(dir, "story.epub")), "story.epub", null)!!
        try {
            val book = graph.library.book(id)!!
            val stages = ArrayList<String>()
            fun make(b: com.brainiac.booklark.data.BookEntity, choice: Translations.Choice?, name: String) = runBlocking {
                graph.audiobookMaker.make(b, 0, Int.MAX_VALUE, false, null, File(dir, name), translation = choice) { p -> p.stage?.let { if (stages.lastOrNull() != it) stages += it } }
            }
            // translated all through first, then read in Italian
            val italian = make(book, Translations.Choice("it", Translator.Layout.TRANSLATED), "it.m4b")
            Log.i(TAG, "translated audiobook: ${italian.durationMs} ms, ${italian.chapters.map { it.title }}, stages $stages")
            assertEquals("it", italian.language)
            assertTrue(italian.durationMs > 1_000)
            assertTrue("$stages", stages.any { it.startsWith("Translating it into Italian") })
            // side by side: the book's own language, and each paragraph heard twice
            val both = make(book, Translations.Choice("it", Translator.Layout.SIDE_BY_SIDE), "both.m4b")
            assertEquals("en", both.language)
            assertTrue("both languages take longer: ${both.durationMs} against ${italian.durationMs}", both.durationMs > italian.durationMs * 3 / 2)

            // a PDF: each page heard in the translation drawn over it
            val printed = Fixtures.printedPdf(File(dir, "printed.pdf"))
            pdfId = graph.importer.importFile(printed.file, "printed.pdf", null)!!
            graph.library.setLanguage(pdfId, "en")
            val pdf = make(graph.library.book(pdfId)!!, Translations.Choice("it", Translator.Layout.TRANSLATED), "pdf.m4b")
            assertEquals("it", pdf.language)
            assertTrue(pdf.durationMs > 500)
            assertEquals("(Italian)", languageLabel("it", false, "en"))
            assertEquals("(English and Italian)", languageLabel("it", true, "en"))
        } finally {
            graph.library.deleteBooks(listOfNotNull(id, pdfId))
            graph.settings.updateListen { before }
            mods.remove("hum")
            dir.deleteRecursively()
        }
    }

    /** What is said aloud from [book] (language and text of each sentence) until [enough], within a minute. */
    private suspend fun listen(book: Long, enough: (List<Pair<String, String>>) -> Boolean): List<Pair<String, String>> {
        val said = ArrayList<Pair<String, String>>()
        val done = withTimeoutOrNull(60_000) {
            app.graph.narrator.state.first { l ->
                val u = l?.takeIf { it.book == book }?.utterance
                if (u != null && said.lastOrNull()?.second != u.text) said += u.language to u.text
                enough(said)
            }
        }
        assertNotNull("not enough said: $said (${app.graph.narrator.state.value})", done)
        return said
    }

    private companion object {
        const val TAG = "TranslateTest"
    }
}
