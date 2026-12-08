package com.brainiac.booklark.translation

import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.OverlayBlock
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.flowPage
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.voices.ModelPack
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Fixed pages (PDFs, scans, comics) translated where they stand: each page's paragraphs ([PageOverlay]) with their
 * translations, made when the page is shown and kept for the last few pages. The translations themselves are kept with
 * the book's others ([Translations.cache]), so a page is translated once.
 */
class PageTranslations(private val translations: Translations, private val recognition: Recognition) {
    /** A page translated, or why it isn't yet. */
    sealed interface Page {
        /**
         * Each paragraph with its translation; paragraphs that stay as they are (already in the language) left out.
         * The paragraphs' points are from the corner of the page's box, which is at ([dx], [dy]) in the page's own.
         * [flow] is the page's text they were found in (as recognised, for a picture of text).
         */
        data class Ready(val blocks: List<Over>, val dx: Float = 0f, val dy: Float = 0f, val flow: FlowPage? = null) : Page

        /** The models in [missing] would translate it. */
        data class Needs(val missing: List<ModelPack>) : Page

        /**
         * The page is a picture of text, whose text is recognised first: with [missing] downloaded, in the book's
         * [language] (null while it isn't known).
         */
        data class Picture(val language: String?, val missing: List<ModelPack>) : Page
    }

    /** A paragraph of the page and its [translation] (in capitals when the paragraph is). */
    class Over(val block: OverlayBlock, val translation: String)

    private val kept = object : LinkedHashMap<String, Page.Ready>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Page.Ready>?) = size > KEPT
    }

    /**
     * Page [index] of [book] (open in [mu], as pages) translated into [target]. A page that is a picture of text is
     * read first, as [scanLanguage] says (what was read of it before, in any language, does).
     */
    suspend fun page(book: BookEntity, mu: MuBook, index: Int, target: String, scanLanguage: String?): Page {
        // (with what it is translated with: a page translated by the models alone isn't Gemini's)
        val key = "${book.id}:$target:$index:" + translations.engineId(book, target)
        synchronized(kept) { kept[key] }?.let { return it }
        var flow = mu.flowPage(index)
        if (recognition.scanned(flow)) {
            flow = recognition.kept(book, flow) ?: run {
                val missing = scanLanguage?.let(recognition::missing).orEmpty()
                if (scanLanguage == null || missing.isNotEmpty()) return Page.Picture(scanLanguage, missing)
                recognition.recognised(book, mu, flow, scanLanguage)
            }
        }
        val blocks = PageOverlay.blocks(flow)
        val job = coroutineContext.job
        val texts = if (blocks.isEmpty()) null else withContext(Dispatchers.Default) {
            translations.translator(book, target).translateTexts(
                blocks.map { it.source }, target, knownLanguageTag(book.language), cancelled = { !job.isActive },
            )
        }
        val locale = Locale.forLanguageTag(target)
        val over = blocks.indices.mapNotNull { i ->
            texts?.translations?.get(i)?.takeIf { it.isNotBlank() }?.let { t -> Over(blocks[i], if (blocks[i].capitals) t.uppercase(locale) else t) }
        }
        val missing = texts?.missing.orEmpty().map(translations.catalog::pack).filterNot(translations.models::installed)
        if (over.isEmpty() && missing.isNotEmpty()) return Page.Needs(missing)
        val box = mu.bounds(index)
        // with models still missing for some of its paragraphs, it is translated again once they are here
        return Page.Ready(over, box.x0, box.y0, flow).also { if (missing.isEmpty()) synchronized(kept) { kept[key] = it } }
    }

    private companion object {
        /** How many pages' translations are kept at hand. */
        const val KEPT = 12
    }
}
