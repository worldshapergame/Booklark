package com.brainiac.booklark.translation

import android.content.Context
import android.os.SystemClock
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.brainiac.booklark.Trimmable
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.reading.ReadingPosition
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.Origin
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.nativelib.Cld2
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.translate.BergamotEngine
import com.brainiac.booklark.translate.BookText
import com.brainiac.booklark.translate.BookTranslation
import com.brainiac.booklark.translate.Engine
import com.brainiac.booklark.translate.GeminiRemote
import com.brainiac.booklark.translate.EpubText
import com.brainiac.booklark.translate.OneDocument
import com.brainiac.booklark.translate.Originals
import com.brainiac.booklark.translate.Remote
import com.brainiac.booklark.translate.Route
import com.brainiac.booklark.translate.Routing
import com.brainiac.booklark.translate.TranslationCache
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.translate.Term
import com.brainiac.booklark.translate.TranslationModel
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.voices.ModelPack
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Books translated on the phone, with Firefox's models: the engine (loaded when first needed and let go when unused),
 * each book's translations kept so nothing is translated twice, the translated books the reader shows, which one each
 * book is read in, and the jobs translating them ([TranslateWorker]).
 */
class Translations(
    private val context: Context,
    val models: VoiceModels,
    private val storage: Storage,
    private val scope: CoroutineScope,
    /** The reader's own Gemini key, when they gave one: then Gemini translates first, the models here what it doesn't. */
    val gemini: GeminiSettings,
) : Trimmable {
    val catalog: TranslationCatalog get() = models.translations
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    // ---- the engine ----

    private val engineLock = Any()
    private var engine: BergamotEngine? = null
    private var active = 0
    private var idle: Job? = null
    private var used = 0L

    /** Bergamot, shared: loaded on the first translation, closed a while after the last (its models hold memory). */
    val engineShared: Engine = object : Engine {
        override fun translate(route: Route, texts: List<String>, html: Boolean): List<String> {
            val e = synchronized(engineLock) {
                idle?.cancel()
                idle = null
                active++
                engine ?: try {
                    BergamotEngine({ models.dir(catalog.pack(it)) }).also { engine = it }
                } catch (t: Throwable) {
                    active--
                    throw t
                }
            }
            try {
                return e.translate(route, texts, html)
            } finally {
                synchronized(engineLock) {
                    used = SystemClock.elapsedRealtime()
                    if (--active == 0) idle = scope.launch {
                        delay(IDLE_MS)
                        synchronized(engineLock) { if (active == 0) { engine?.close(); engine = null } }
                    }
                }
            }
        }
    }

    override fun trim() {
        synchronized(engineLock) {
            if (engine != null && active == 0 && Trimmable.rested(used)) {
                idle?.cancel()
                idle = null
                engine?.close()
                engine = null
            }
        }
    }

    fun installed(model: TranslationModel) = models.installed(catalog.pack(model))

    /** Each run's language as CLD2 tells it, when it is sure. */
    fun routing(): Routing = Routing(catalog) { text -> detect(text) }

    /** The language of [text] as CLD2 tells it (a BCP-47 tag), when it is sure. */
    fun detect(text: String): String? = runCatching { Cld2.detect(text) }.getOrNull()?.takeIf { it.reliable }?.languages?.firstOrNull()?.first

    /** The models that translate from [from] into [to] (both BCP-47 tags): null when there are none. */
    fun packs(from: String, to: String): List<ModelPack>? = catalog.route(from, to)?.models?.map(catalog::pack)

    /** Those of [packs] that aren't downloaded. */
    fun missing(from: String, to: String): List<ModelPack> = packs(from, to).orEmpty().filterNot(models::installed)

    /** The languages books can be translated into, as tags: the phone's first, then by name. */
    fun targets(): List<String> {
        val phone = phoneTarget()
        return catalog.targets.sortedBy { name(it).lowercase(Locale.ROOT) }.sortedBy { if (it == phone) 0 else 1 }
    }

    /** The phone's language, when books can be translated into it. */
    fun phoneTarget(): String? = catalog.targets.firstOrNull { sameLanguage(it, Locale.getDefault().toLanguageTag()) }

    /** The language to offer for [book]: the last one chosen, or the phone's, or English (not the book's own). */
    fun suggestedTarget(book: BookEntity): String {
        val own = knownLanguageTag(book.language)
        val choices = listOfNotNull(choice(book.id)?.target, lastTarget, phoneTarget(), TranslationCatalog.ENGLISH, "es")
        return choices.firstOrNull { own == null || !sameLanguage(it, own) } ?: TranslationCatalog.ENGLISH
    }

    // ---- what is read, book by book ----

    /** A book shown translated: into [target], laid out as [layout]. */
    data class Choice(val target: String, val layout: Translator.Layout)

    /** How [book] is read: translated as [Choice] says, or (null) as it is. */
    fun choice(book: Long): Choice? {
        val v = prefs.getString(VIEW + book, null) ?: return null
        val layout = runCatching { Translator.Layout.valueOf(v.substringAfter(':')) }.getOrNull() ?: return null
        return Choice(v.substringBefore(':'), layout)
    }

    fun choose(book: Long, choice: Choice?) {
        prefs.edit().apply {
            if (choice == null) remove(VIEW + book) else { putString(VIEW + book, "${choice.target}:${choice.layout.name}"); putString(LAST, choice.target) }
        }.apply()
    }

    /** The language a book was last translated into. */
    val lastTarget: String? get() = prefs.getString(LAST, null)

    // ---- each book's translations ----

    /** What a book's translation is made from: the EPUB itself, its one document, or its text reflowed. */
    enum class Source { EPUB, DOCUMENT, REFLOWED_PAGES, REFLOWED }

    fun source(book: BookEntity): Source? {
        val format = BookFormat.entries.firstOrNull { it.name == book.format } ?: return null
        val name = book.openName.lowercase(Locale.ROOT)
        return when {
            name.endsWith(".epub") || name.endsWith(".kepub") -> Source.EPUB
            format == BookFormat.HTML || (format == BookFormat.FB2 && name.endsWith(".fb2")) -> Source.DOCUMENT
            format in PICTURES -> null
            format.fixedLayout -> Source.REFLOWED_PAGES
            else -> Source.REFLOWED
        }
    }

    /** Whether [book] can be read translated as flowing text: translated, or side by side. */
    fun flowing(book: BookEntity) = source(book) != null

    /** Whether [book]'s pages stay as they are with their translation drawn over them: PDFs, scans, comics. */
    fun overPages(book: BookEntity): Boolean =
        BookFormat.entries.firstOrNull { it.name == book.format }?.let { it.fixedLayout || it in PICTURES } == true

    fun canTranslate(book: BookEntity) = flowing(book) || overPages(book)

    /** A book's text, ready to translate, and where its translated books go. */
    class Opened(val text: BookText, val origin: Origin?, val dir: File, val extension: String) : AutoCloseable {
        override fun close() = text.close()
    }

    /**
     * [book]'s text: the EPUB or document itself, or for other books their text reflowed (done first if it wasn't,
     * with [progress] told how far it got). Throws [Reflowed.NoText] when its pages have no text.
     */
    suspend fun open(book: BookEntity, progress: (Float) -> Unit = {}): Opened = withContext(Dispatchers.IO) {
        val folder = folder(storage, book).apply { mkdirs() }
        when (source(book)) {
            Source.EPUB -> Opened(EpubText(storage.book(book.openName)), null, folder, "epub")
            Source.DOCUMENT -> storage.book(book.openName).let { f -> Opened(OneDocument(f), null, folder, f.extension.lowercase(Locale.ROOT)) }
            Source.REFLOWED_PAGES, Source.REFLOWED -> {
                val mu = MuBook.open(storage, book)
                try {
                    // a book laid out for the screen is reflowed from pages of one size, kept the same so it is done once
                    if (mu.reflowable) mu.layout(REFLOW_WIDTH, REFLOW_HEIGHT, REFLOW_EM)
                    val origin = Reflowed.prepare(storage, book, mu, progress).takeIf { source(book) == Source.REFLOWED_PAGES }
                    val dir = Reflowed.folder(storage, book)
                    Opened(OneDocument(File(dir, Reflowed.XHTML)), origin, dir, "xhtml")
                } finally {
                    mu.close()
                }
            }
            null -> error("This book can't be translated")
        }
    }

    private val caches = LinkedHashMap<String, TranslationCache>(8, 0.75f, true)

    /** [book]'s translations into [target], kept as they are made (one file a language). */
    @Synchronized
    fun cache(book: BookEntity, target: String): TranslationCache {
        val file = cacheFile(book, target)
        caches[file.path]?.let { return it }
        val c = TranslationCache(file)
        caches[file.path] = c
        while (caches.size > 4) caches.entries.first().let { (k, v) -> v.close(); caches.remove(k) }
        return c
    }

    private fun cacheFile(book: BookEntity, target: String) = File(folder(storage, book), "$target.cache")

    fun translator(book: BookEntity, target: String) =
        Translator(engineShared, routing(), cache(book, target), installed = ::installed, remote = remote(book, target))

    fun translation(book: BookEntity, opened: Opened, target: String) =
        BookTranslation(opened.text, translator(book, target), target, knownLanguageTag(book.language))

    /** A translated book made to be read: its file, how its pages answer to the book's (reflowed PDFs), how to open it. */
    class View(val file: File, val origin: Origin?, val mime: String?)

    private val writing = ConcurrentHashMap<Long, Mutex>()

    /** [book]'s pairs of runs translated and as they were, as last written, by target. */
    private val pairs = ConcurrentHashMap<String, List<Pair<String, String>>>()

    /**
     * [book] translated into [target] as [layout] says, with what has been translated so far: written again when
     * more was translated since and [whenStale] (a job translating it writes it as it goes), or whatever when [fresh].
     */
    suspend fun view(
        book: BookEntity, target: String, layout: Translator.Layout, opened: Opened? = null, fresh: Boolean = false, whenStale: Boolean = true,
    ): View =
        writing.getOrPut(book.id) { Mutex() }.withLock {
            withContext(Dispatchers.IO) {
                val o = opened ?: open(book)
                try {
                    val file = File(o.dir, "translated-$target-${layout.name.lowercase(Locale.ROOT)}.${o.extension}")
                    val cache = cacheFile(book, target)
                    val stale = whenStale && cache.isFile && cache.lastModified() > file.lastModified()
                    if (fresh || !file.isFile || stale) {
                        val written = translation(book, o, target).write(file, layout)
                        pairs[book.id.toString() + ":" + target] = written.pairs
                    }
                    View(file, o.origin, MIME[o.extension])
                } finally {
                    if (opened == null) o.close()
                }
            }
        }

    /**
     * When [book] translated as [choice] says was last written (as [view] writes it); null when it hasn't been. The
     * reader and the voice reading it aloud show the same copy of it.
     */
    fun writtenAt(book: BookEntity, choice: Choice): Long? {
        val dir = when (source(book)) {
            Source.EPUB, Source.DOCUMENT -> folder(storage, book)
            Source.REFLOWED_PAGES, Source.REFLOWED -> Reflowed.folder(storage, book)
            null -> return null
        }
        val stem = "translated-${choice.target}-${choice.layout.name.lowercase(Locale.ROOT)}."
        return dir.listFiles { f -> f.name.startsWith(stem) && f.extension.isNotEmpty() && !f.name.endsWith(".part") }
            ?.maxOfOrNull { it.lastModified() }
    }

    /** The original of [selected], a passage of [book] read translated into [target]; null when it isn't found. */
    suspend fun original(book: BookEntity, target: String, selected: String): String? = withContext(Dispatchers.Default) {
        val key = book.id.toString() + ":" + target
        val known = pairs[key] ?: open(book).use { o -> translation(book, o, target).pairs() }.also { pairs[key] = it }
        Originals.find(known, selected)
    }

    /**
     * [text] translated from [from] into [to] with the models here (a passage selected while reading); null when it
     * couldn't be.
     */
    suspend fun translateText(text: String, from: String, to: String): String? = withContext(Dispatchers.Default) {
        val t = Translator(engineShared, Routing(catalog) { null }, installed = ::installed, remote = remote(null, to))
        runCatching { t.translateTexts(listOf(text), to, from).translations.single() }.getOrNull()
    }

    // ---- Gemini ----

    /** Gemini let go after failing with the settings of [version]: not asked again until [until] (or they change). */
    private class Down(val version: Int, val until: Long, val why: String)

    @Volatile private var down: Down? = null

    /** Why Gemini last stopped translating (the key refused, its limit reached…), while it isn't asked again. */
    fun geminiProblem(): String? =
        down?.takeIf { it.version == gemini.state.value.version && System.currentTimeMillis() < it.until }?.why

    /** Whether Gemini translates books now (set up, and not let go for a while after failing). */
    val geminiTranslates: Boolean get() = gemini.active && geminiProblem() == null

    /**
     * The translator off the phone for [book] into [target]: Gemini with the book's glossary, asked first, when it is
     * set up; when it isn't (or was let go for a while), only what it translated of the book before, read from the
     * book's translations. Null when there is neither.
     */
    fun remote(book: BookEntity?, target: String): Remote? {
        val s = gemini.state.value
        val glossary = book?.let { glossary(it, target) }.orEmpty()
        if (s.active) {
            val model = s.model ?: return null
            book?.let { usedGemini(it, target, model) }
            val client = if (geminiProblem() == null) gemini.client() else null
            val remote = GeminiRemote(client, model, glossary)
            return if (client == null) remote else Watched(remote, s.version)
        }
        val model = book?.let { geminiUsed(it, target) } ?: return null
        return GeminiRemote(null, model, glossary)
    }

    /** Gemini, let go for a while when it fails (each page or book asking it again would wait for it again). */
    private inner class Watched(private val inner: GeminiRemote, private val version: Int) : Remote by inner {
        override fun translate(texts: List<String>, from: String?, to: String, html: Boolean, before: List<String>): List<String?> =
            try {
                inner.translate(texts, from, to, html, before)
            } catch (e: java.io.IOException) {
                down = Down(version, System.currentTimeMillis() + DOWN_MS, e.message ?: e.javaClass.simpleName)
                throw e
            }
    }

    private fun geminiFile(book: BookEntity, target: String) = File(folder(storage, book), "$target.gemini")

    /** The Gemini model that translated [book] into [target] last, when one did. */
    private fun geminiUsed(book: BookEntity, target: String): String? =
        runCatching { geminiFile(book, target).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()

    private fun usedGemini(book: BookEntity, target: String, model: String) {
        if (geminiUsed(book, target) == model) return
        runCatching { geminiFile(book, target).apply { parentFile?.mkdirs() }.writeText(model) }
    }

    private fun glossaryFile(book: BookEntity, target: String) = File(folder(storage, book), "$target.glossary.json")

    /** [book]'s names and terms and how Gemini is to translate them into [target]. */
    fun glossary(book: BookEntity, target: String): List<Term> = runCatching {
        glossaryFile(book, target).takeIf { it.isFile }?.readText()?.let { GLOSSARY.decodeFromString<List<Term>>(it) }
    }.getOrNull().orEmpty()

    fun setGlossary(book: BookEntity, target: String, terms: List<Term>) {
        val clean = terms.map { Term(it.term.trim(), it.translation.trim()) }.filter { it.term.isNotEmpty() && it.translation.isNotEmpty() }
            .distinctBy { it.term.lowercase(Locale.ROOT) }
        val file = glossaryFile(book, target)
        if (clean.isEmpty()) { file.delete(); return }
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeText(GLOSSARY.encodeToString(clean))
        if (!part.renameTo(file)) part.delete()
    }

    /** Names and terms for [book]'s glossary into [target], as Gemini finds them in its first pages. */
    suspend fun suggestTerms(book: BookEntity, target: String): List<Term> = withContext(Dispatchers.IO) {
        val client = gemini.client() ?: throw java.io.IOException("Give Booklark your Gemini key first, in Voices and models")
        val model = gemini.state.value.model ?: throw java.io.IOException("Choose a Gemini model first, in Voices and models")
        val sample = open(book).use { BookTranslation.sample(it.text, SAMPLE) }
        GeminiRemote(client, model).suggest(sample, knownLanguageTag(book.language), target)
    }

    /**
     * What [book] into [target] is translated with now: the models here, or Gemini with its model and the book's
     * glossary. A book translated all through with one isn't with another.
     */
    fun engineId(book: BookEntity, target: String): String {
        val s = gemini.state.value
        val model = s.model
        return if (s.active && model != null) GeminiRemote(null, model, glossary(book, target)).id else MODELS
    }

    // ---- the jobs ----

    /** What a job translating a book is doing. */
    enum class Phase { WAITING, DOWNLOADING, PREPARING, TRANSLATING, SAVING, DONE, FAILED }

    /**
     * A book being translated into [target]: what is being done, the [share] done, and [version], which goes up each
     * time its translated book is written anew (the reader then shows the new one).
     */
    data class Progress(
        val book: Long, val target: String, val phase: Phase, val share: Float = 0f, val version: Int = 0, val problem: String? = null,
        /** Something to know about how it went (Gemini stopped, and the models here went on). */
        val note: String? = null,
    ) {
        val running get() = phase != Phase.DONE && phase != Phase.FAILED
    }

    private val _jobs = MutableStateFlow<Map<Long, Progress>>(emptyMap())
    val jobs: StateFlow<Map<Long, Progress>> = _jobs

    internal fun report(p: Progress) = _jobs.update { it + (p.book to p) }

    internal fun bump(book: Long) = _jobs.update { m -> m[book]?.let { m + (book to it.copy(version = it.version + 1)) } ?: m }

    /**
     * Whether [book] has been translated into [target] all through, with the models it has now, and with Gemini (its
     * model and the book's glossary as they are now) when Gemini translates books.
     */
    fun finished(book: BookEntity, target: String): Boolean {
        val lines = File(folder(storage, book), "$target.done").takeIf { it.isFile }?.let { runCatching { it.readLines() }.getOrNull() } ?: return false
        if (lines.firstOrNull() != catalog.generated) return false
        return !geminiTranslates || lines.getOrNull(1) == engineId(book, target)
    }

    /** Marks [book] translated into [target] all through, with [engine] ([engineId], or [MODELS] when Gemini wasn't). */
    internal fun markFinished(book: BookEntity, target: String, engine: String) =
        runCatching { File(folder(storage, book), "$target.done").writeText(catalog.generated + "\n" + engine) }

    /**
     * Translates [book] into [target] in the background, from the reader's place [at] on, downloading the models it
     * needs (over Wi-Fi only when [wifiOnly]). A job already translating it into [target] goes on as it is.
     */
    fun start(book: BookEntity, target: String, at: ReadingPosition?, wifiOnly: Boolean) {
        val now = _jobs.value[book.id]
        if (now != null && now.target == target && now.running) return
        report(Progress(book.id, target, Phase.WAITING))
        val request = OneTimeWorkRequestBuilder<TranslateWorker>()
            .setInputData(
                workDataOf(
                    TranslateWorker.BOOK to book.id, TranslateWorker.TARGET to target, TranslateWorker.WIFI to wifiOnly,
                    TranslateWorker.PAGE to (at?.page ?: 0), TranslateWorker.CHAPTER to (at?.chapter ?: -1),
                    TranslateWorker.ALONG to (at?.along ?: -1f),
                ),
            )
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(book.id), ExistingWorkPolicy.REPLACE, request)
    }

    fun stop(book: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(book))
        _jobs.update { it - book }
    }

    /** Downloads [packs] (over Wi-Fi only when [wifiOnly]) and waits for them; false when one couldn't be. */
    suspend fun fetch(packs: List<ModelPack>, wifiOnly: Boolean): Boolean {
        if (packs.isEmpty()) return true
        for (p in packs) models.download(p, wifiOnly)
        val states = combine(packs.map { models.state(it) }) { it.toList() }
            .first { s -> s.all { it is VoiceModels.State.Ready } || s.any { it is VoiceModels.State.Failed } }
        return states.none { it is VoiceModels.State.Failed }
    }

    // ---- translated copies ----

    /**
     * A translated copy of a book being made ([CopyWorker]), as [format] ("EPUB", "PDF"…): what is being done, the
     * [share] done, and once it is, its file's [name], the [place] it was saved in (null: only in the library) and the
     * book it [made] in the library.
     */
    data class Copy(
        val book: Long, val target: String, val format: String, val phase: Phase, val share: Float = 0f,
        val problem: String? = null, val name: String? = null, val place: String? = null, val made: Long? = null,
    ) {
        val running get() = phase != Phase.DONE && phase != Phase.FAILED
    }

    private val _copies = MutableStateFlow<Map<Long, Copy>>(emptyMap())
    val copies: StateFlow<Map<Long, Copy>> = _copies

    internal fun report(c: Copy) = _copies.update { it + (c.book to c) }

    /**
     * What a copy of [book] translated is saved as: with its [pages] (drawn over), a PDF; else an EPUB, or a FictionBook
     * or web page as the book is.
     */
    fun copyFormat(book: BookEntity, pages: Boolean): String = when {
        pages -> "PDF"
        source(book) == Source.DOCUMENT -> book.openName.substringAfterLast('.').lowercase(Locale.ROOT).let { if (it == "htm") "html" else it }.uppercase(Locale.ROOT)
        else -> "EPUB"
    }

    /**
     * Makes a copy of [book] translated as [choice] says, all through, in the background: its [pages] with their
     * translation drawn over them (a PDF; pictures of text read as [scanLanguage]), or as flowing text. It is saved
     * where audiobooks go and added to the library beside the book.
     */
    fun saveCopy(book: BookEntity, choice: Choice, pages: Boolean, scanLanguage: String?, wifiOnly: Boolean) {
        val now = _copies.value[book.id]
        if (now != null && now.running) return
        report(Copy(book.id, choice.target, copyFormat(book, pages), Phase.WAITING))
        val request = OneTimeWorkRequestBuilder<CopyWorker>()
            .setInputData(
                workDataOf(
                    CopyWorker.BOOK to book.id, CopyWorker.TARGET to choice.target, CopyWorker.LAYOUT to choice.layout.name,
                    CopyWorker.PAGES to pages, CopyWorker.SCAN_LANGUAGE to scanLanguage, CopyWorker.WIFI to wifiOnly,
                ),
            )
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(copyName(book.id), ExistingWorkPolicy.KEEP, request)
    }

    fun stopCopy(book: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(copyName(book))
        _copies.update { it - book }
    }

    /** Forgets how the last copy of [book] went (once it is said). */
    fun forgetCopy(book: Long) = _copies.update { m -> if (m[book]?.running == false) m - book else m }

    companion object {
        const val TAG = "translate"
        private const val PREFS = "translations"
        private const val VIEW = "view."
        private const val LAST = "last"
        private const val IDLE_MS = 120_000L

        /** How long Gemini isn't asked after failing, unless its settings change. */
        private const val DOWN_MS = 10 * 60_000L

        /** How much of a book Gemini reads to suggest its names and terms. */
        private const val SAMPLE = 24_000

        /** A book translated with the models on the phone alone. */
        const val MODELS = "models"

        private val GLOSSARY = Json { ignoreUnknownKeys = true; prettyPrint = true }

        /** The page a book laid out for the screen is reflowed from, in points, and its type size. */
        private const val REFLOW_WIDTH = 540f
        private const val REFLOW_HEIGHT = 820f
        private const val REFLOW_EM = 11f

        private val PICTURES = setOf(BookFormat.CBZ, BookFormat.CBT, BookFormat.CBR, BookFormat.CB7, BookFormat.IMAGE, BookFormat.SVG)
        private val MIME = mapOf("epub" to "application/epub+zip", "xhtml" to "application/xhtml+xml", "fb2" to "application/x-fictionbook", "html" to "text/html", "htm" to "text/html")

        fun workName(book: Long) = "translate:$book"

        fun copyName(book: Long) = "translated-copy:$book"

        /** Where [book]'s translations are kept. */
        fun folder(storage: Storage, book: BookEntity) = File(storage.translations, book.contentHash.take(24))

        /** Forgets [book]'s translations, as when it leaves the library or its file is replaced. */
        fun forget(storage: Storage, book: BookEntity) {
            folder(storage, book).deleteRecursively()
        }

        /** [tag]'s language in English, as the catalog names it ("Italian", "Chinese (Traditional)"). */
        fun name(tag: String): String = TranslationCatalog.codes(tag).firstOrNull()?.let(TranslationCatalog::name) ?: tag

        fun sameLanguage(a: String, b: String): Boolean {
            val x = TranslationCatalog.codes(a)
            val y = TranslationCatalog.codes(b)
            return x.isNotEmpty() && y.isNotEmpty() && x.first() == y.first()
        }
    }
}
