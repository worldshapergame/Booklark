package com.brainiac.booklark.speech

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.brainiac.booklark.core.reading.ReadingPosition
import com.brainiac.booklark.core.reading.Ribbon
import com.brainiac.booklark.core.speech.Heard
import com.brainiac.booklark.core.speech.LanguageGuesser
import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.NarrationSettings
import com.brainiac.booklark.core.speech.Part
import com.brainiac.booklark.core.speech.Spot
import com.brainiac.booklark.core.speech.Utterance
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.Normalized
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.LibraryRepository
import com.brainiac.booklark.data.ListenPrefs
import com.brainiac.booklark.data.SettingsStore
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.doc.TocEntry
import com.brainiac.booklark.mods.ModVoiceProvider
import com.brainiac.booklark.mods.Mods
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.PageTranslations
import com.brainiac.booklark.translation.Translations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** The size and type a reflowable book is laid out at: the reader's, so the voice's pages are the pages on screen. */
data class Layout(val width: Float, val height: Float, val em: Float, val css: String?, val bookStyles: Boolean)

/** A sleep timer: stop after some minutes, or where the chapter ends. */
sealed interface Sleep {
    /** Stop [minutes] after it was set, at [until] (the phone's clock since it started, in ms). */
    data class After(val minutes: Int, val until: Long) : Sleep

    /** Stop where the next chapter begins: page [page]. */
    data class ChapterEnd(val page: Int) : Sleep
}

/** What is being read aloud. */
data class Listening(
    val book: Long,
    val title: String,
    val author: String?,
    val playing: Boolean,
    /** Speech is still being made: nothing to hear yet. */
    val waiting: Boolean,
    val utterance: Utterance?,
    /** Where the sentence being said is, page by page: rectangles in the page's points. */
    val sentence: Map<Int, List<FloatArray>> = emptyMap(),
    /** Where the word being said is. */
    val word: Map<Int, List<FloatArray>> = emptyMap(),
    /** The page the voice is on. */
    val page: Int? = null,
    val sleep: Sleep? = null,
    /** Something worth saying about the voices (none for a language, the online ones out of reach). */
    val problem: String? = null,
    /** The book has been read to its end. */
    val ended: Boolean = false,
    /** A PDF read as its reflowed text (the pages are the reflowed text's). */
    val reflowed: Boolean = false,
    /** Paused for a moment for another sound (a call, a voice message): it carries on by itself after. */
    val held: Boolean = false,
    /** The book's language: what it says it is in, or what its first pages are in when it doesn't say. */
    val language: String? = null,
    /**
     * A page that is a picture of text was reached, and its text can't be recognised yet: the models for it aren't
     * here, or the book's language isn't known. The listener is asked.
     */
    val needs: Recognition.Needed? = null,
    /** The models [needs] are being downloaded; reading goes on once they are here. */
    val fetching: Boolean = false,
    /** The page (from 0) whose text is being recognised. */
    val recognising: Int? = null,
    /** Read from the book translated as this says: the pages are the translated book's. */
    val translated: Translations.Choice? = null,
    /** When the copy of the translated book the voice reads was written: the reader shows that one too. */
    val written: Long? = null,
    /** Read in the translation into this language drawn over the book's pages (they are the book's own). */
    val over: String? = null,
)

/**
 * Reads books aloud. The text comes from [Script] a little ahead of the voice, is made into speech by the engines
 * (online voices first when allowed, the phone's own when they can't be reached) a few sentences ahead, and is played
 * without gaps through one [AudioTrack]. Where the sound has got to tells which sentence and word are being said, for
 * the reader to show and follow. It goes on with the screen off and the reader closed; [ListenService] shows it in the
 * notification and on the lock screen and takes headset buttons.
 */
class Narrator(
    context: Context,
    private val library: LibraryRepository,
    private val storage: Storage,
    settings: SettingsStore,
    private val mods: Mods,
    private val models: VoiceModels,
    private val supertonic: SupertonicVoices,
    private val piper: PiperVoices,
    private val recognition: Recognition,
    private val translations: Translations,
    private val pageTranslations: PageTranslations,
) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<Listening?>(null)
    val state: StateFlow<Listening?> = _state

    val system = SystemVoices(app)
    @Volatile private var prefs = ListenPrefs()
    private val guesser = PhoneLanguageGuesser()

    /** The mods' voices, an engine for each mod that adds some; made again when the mods change. */
    @Volatile private var modEngines: Pair<List<ModVoiceProvider>, List<ModVoices>> = emptyList<ModVoiceProvider>() to emptyList()

    private fun modEngines(): List<ModVoices> {
        val now = mods.voiceProviders()
        val (was, engines) = modEngines
        if (was === now) return engines
        return now.map(::ModVoices).also { modEngines = now to it }
    }

    /**
     * The engines to use, the preferred first: the mods' online voices when allowed, then mods' voices that need no
     * connection, then Supertonic's (when downloaded), then Piper's (those downloaded), then the phone's own.
     */
    private suspend fun engines(online: Boolean = prefs.online): List<SpeechEngine> {
        mods.ready()
        val m = modEngines()
        return m.filter { online && it.online } + m.filter { !it.online } + supertonic + piper + system
    }
    private val backoff = Backoff(SystemClock::elapsedRealtime)

    /** The book being listened to, opened for the voice on its own (the reader has its own copy). */
    private class Open(
        val entity: BookEntity, var mu: MuBook, val reflowed: Boolean, val printed: Boolean, var layout: Layout?, var language: String,
        /** Read translated as this says, from a copy of the translated book written at [written], the job's [version] of it. */
        val translated: Translations.Choice? = null,
        /** Read in the translation into this language drawn over its pages. */
        val over: String? = null,
    ) {
        var written = 0L
        var version = 0
        /** When that copy was opened (the clock since the phone started). */
        var openedAt = 0L
        /** A newer copy is to be read from, once the sentence being heard has been said. */
        @Volatile var newer = false
        /** The language its pages that are pictures are recognised in: the book's, when it is known. */
        var scanLanguage: String? = knownLanguageTag(entity.language)
        var toc: List<TocEntry> = emptyList()
        var pages = 1
        var ribbon: Int? = null
    }

    private var open: Open? = null
    private val lock = Mutex()
    private var heard = Heard()
    private var run: Job? = null
    private val output = Output()
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "booklark-voice").apply { priority = Thread.MAX_PRIORITY } }.asCoroutineDispatcher()

    /** Speech written out, and where in the sound it is. */
    private class Placed(val u: Utterance, val start: Long, val words: List<WordAt>) {
        @Volatile var end = Long.MAX_VALUE
    }

    private val placed = Collections.synchronizedList(ArrayList<Placed>())
    private var shown: Placed? = null
    private var shownWord: WordAt? = null
    private var savedPage = -1
    private var resumeOnFocus = false

    init {
        scope.launch {
            var first = true
            settings.listen.collect { p ->
                val old = prefs
                prefs = p
                // what changes the speech already made: make it again from what is being said
                if (old.online != p.online) for (e in modEngines()) backoff.forget(e.id)
                if (!first && (old.speed != p.speed || old.pitch != p.pitch || old.running != p.running || old.notes != p.notes ||
                        old.voice != p.voice || old.detect != p.detect || old.online != p.online)) restartHere()
                first = false
            }
        }
        // a mod added, turned off or set differently: its voices are found again, and it is given another chance
        scope.launch {
            mods.changes.collect {
                voiceLists = emptyMap()
                for (e in mods.voiceProviders()) backoff.forget(e.id)
            }
        }
        // a voice model downloaded, deleted or timed: the same
        scope.launch {
            models.changes.collect { id ->
                voiceLists = emptyMap()
                backoff.forget(supertonic.id)
                backoff.forget(piper.id)
                if (!supertonic.usable()) supertonic.close()
                piper.changed(id)
                readOnIfRecognisable()
            }
        }
    }

    // ---- what the reader and the media session ask for ----

    /**
     * Starts reading [book] aloud from [from] (a letter of a page, as the reader has its pages: laid out at [layout] for
     * a reflowable book, [reflowed] when a PDF is shown as flowing text, [translated] when the book is shown translated:
     * then it is the translated book that is read, in the language it was translated into; [over] when the
     * translation into that language is drawn over the pages: then each page is read in its translation).
     */
    fun start(book: BookEntity, reflowed: Boolean, layout: Layout?, from: Mark, translated: Translations.Choice? = null, over: String? = null) {
        scope.launch {
            lock.withLock {
                voiceLists = emptyMap()
                val o = openBook(book, reflowed, layout, translated, over) ?: return@withLock
                heard = Heard()
                _state.value = Listening(
                    book.id, book.title, book.author, playing = true, waiting = true, utterance = null,
                    sleep = _state.value?.takeIf { it.book == book.id }?.sleep, reflowed = reflowed, language = o.language,
                    translated = translated, written = o.written.takeIf { translated != null }, over = over,
                )
                begin(o, from)
            }
            // the media session's service: it goes to the foreground (the notification) once the voice is heard
            runCatching { app.startService(Intent(app, ListenService::class.java)) }
        }
    }

    fun play() {
        val s = _state.value ?: return
        if (s.playing) return
        // stopped at a page whose text couldn't be recognised: try it again (which asks again, if it still can't be)
        stuckAt?.let { at ->
            stuckAt = null
            _state.value = s.copy(playing = true, needs = null, fetching = false, problem = null)
            scope.launch { lock.withLock { open?.let { begin(it, at) } } }
            return
        }
        // read to the end: again from the beginning
        if (s.ended) { _state.value = s.copy(ended = false, playing = true); scope.launch { lock.withLock { open?.let { begin(it, Mark(0, 0)) } } }; return }
        if (!focus()) { _state.value = s.copy(problem = NO_SPEAKER); return }
        output.play()
        _state.value = s.copy(playing = true, held = false, problem = s.problem.takeIf { it != NO_SPEAKER })
        awake(true)
    }

    fun pause() {
        val s = _state.value ?: return
        output.pause()
        resumeOnFocus = false
        _state.value = s.copy(playing = false, held = false)
        awake(false)
    }

    /**
     * Another sound needs the speaker for a moment (a call, a voice message): wait, still awake and in the
     * notification, and carry on once it is done.
     */
    private fun hold() {
        val s = _state.value ?: return
        if (!s.playing) return
        output.pause()
        resumeOnFocus = true
        _state.value = s.copy(playing = false, held = true)
    }

    fun toggle() = if (_state.value?.playing == true) pause() else play()

    /** Stops reading aloud and lets the book go. */
    fun stop() {
        scope.launch {
            lock.withLock {
                run?.cancelAndJoin()
                run = null
                output.release()
                placed.clear()
                shown = null
                open?.mu?.close()
                open = null
                script = null
                stuckAt = null
                _state.value = null
                awake(false)
                unfocus()
                slept = null
                sleepWatch(null)
            }
        }
    }

    /** Goes [by] sentences on (or back). */
    fun skip(by: Int) {
        scope.launch {
            lock.withLock {
                val o = open ?: return@withLock
                val now = shown ?: synchronized(placed) { placed.firstOrNull() } ?: return@withLock
                // sentences of the text: notes and running heads stand elsewhere on the page
                fun text(u: Utterance) = u.part == Part.TEXT || u.part == Part.HEADING
                val to = if (by >= 0) {
                    val after = synchronized(placed) { placed.filter { it.start > now.start }.map { it.u } }.filter(::text)
                    after.getOrNull(by - 1)?.at ?: now.u.end?.let { Mark(it.page, it.char + 1) }
                } else {
                    val before = synchronized(history) { history.filter(::text) }
                    val i = before.indexOfLast { it === now.u }.takeIf { it >= 0 } ?: before.size
                    before.getOrNull(i + by)?.at
                }
                begin(o, to ?: now.u.at ?: return@withLock)
            }
        }
    }

    /**
     * Goes on to the start of the next page, or back to the start of the one before ([by] pages; the notification's
     * buttons): the reader's pages follow.
     */
    fun page(by: Int) {
        scope.launch {
            lock.withLock {
                val o = open ?: return@withLock
                // the page the voice is on (a sentence can go on over the page)
                val now = _state.value?.page ?: shown?.u?.at?.page ?: return@withLock
                val to = (now + by).coerceIn(0, o.pages - 1)
                if (to == now && by > 0) return@withLock
                begin(o, Mark(to, 0))
            }
        }
    }

    /** Reads on from letter [char] of page [page] (where the reader asked to be read from). */
    fun readFrom(page: Int, char: Int) {
        scope.launch { lock.withLock { open?.let { begin(it, Mark(page, char)) } } }
    }

    /** The reader laid [book] out again (another size of type): the voice's pages follow, and it carries on where it was. */
    fun relayout(book: Long, layout: Layout) {
        scope.launch {
            lock.withLock {
                val o = open?.takeIf { it.entity.id == book && it.mu.reflowable && it.layout != layout } ?: return@withLock
                val u = shown?.u
                val before = u?.at?.let { runCatching { o.mu.positionOf(it.page) }.getOrNull() }
                // nothing more is made from the old pages
                run?.cancelAndJoin()
                lay(o, layout)
                if (u == null || before == null) return@withLock
                begin(o, find(o, u, o.mu.pageOf(before)))
            }
        }
    }

    fun sleepAfter(minutes: Int?) {
        val s = _state.value ?: return
        val sleep = minutes?.let { Sleep.After(it, SystemClock.elapsedRealtime() + it * 60_000L) }
        _state.value = s.copy(sleep = sleep)
        output.volume(1f)
        sleepWatch(sleep)
    }

    fun sleepAtChapterEnd() {
        val s = _state.value ?: return
        val o = open ?: return
        val here = s.page ?: return
        val next = o.toc.map { it.page }.filter { it > here }.minOrNull() ?: o.pages
        _state.value = s.copy(sleep = Sleep.ChapterEnd(next))
        sleepWatch(null)
    }

    /** Every voice there is to choose from, of every engine (the online ones too when [online]). */
    suspend fun voices(online: Boolean = prefs.online): List<Voice> = engines(online).flatMap { runCatching { voices(it) }.getOrDefault(emptyList()) }

    private var sampling: Job? = null

    /** Lets [voice] be heard: it says its own language's name, in that language. */
    fun preview(voice: Voice) {
        sampling?.cancel()
        sampling = scope.launch {
            val engine = engines(true).firstOrNull { it.id == voice.engine } ?: return@launch
            val locale = java.util.Locale.forLanguageTag(voice.language)
            val words = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }.ifBlank { voice.name }
            val sound = runCatching { engine.say(words, voice, prefs.speed, prefs.pitch) }.getOrNull() ?: return@launch
            if (sound.pcm.isEmpty()) return@launch
            val t = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sound.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(sound.pcm.size * 2)
                .build()
            try {
                t.write(sound.pcm, 0, sound.pcm.size)
                t.play()
                delay(sound.pcm.size * 1000L / sound.rate + 200)
            } finally {
                runCatching { t.stop() }
                t.release()
            }
        }
    }

    // ---- the book ----

    private suspend fun openBook(
        book: BookEntity, reflowed: Boolean, layout: Layout?, translated: Translations.Choice? = null, over: String? = null,
    ): Open? {
        open?.let { o ->
            if (o.entity.id == book.id && o.reflowed == reflowed && o.translated == translated && o.over == over) {
                if (layout != null && o.mu.reflowable && o.layout != layout) lay(o, layout)
                return o
            }
        }
        run?.cancelAndJoin()
        output.release()
        placed.clear()
        open?.mu?.close()
        open = null
        var view: Translations.View? = null
        val mu = try {
            if (translated != null) {
                view = translations.view(book, translated.target, translated.layout, whenStale = !writing(book, translated))
                MuBook.open(view.file, view.mime).also { it.origin = view.origin }
            } else {
                val m = MuBook.open(storage, book)
                if (!reflowed) m else try { Reflowed.open(storage, book, m) } finally { m.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.value = Listening(book.id, book.title, book.author, playing = false, waiting = false, utterance = null, problem = "The book couldn't be opened to read aloud")
            return null
        }
        val known = knownLanguageTag(book.language)
        val o = Open(book, mu, reflowed, printed = !mu.reflowable, layout = null, language = known ?: languageTag(null), translated = translated, over = over)
        if (view != null) copied(o, view)
        if (mu.reflowable) lay(o, layout ?: Layout(360f, 600f, 16f, null, true)) else refresh(o)
        // translated, it is in the language it was translated into (side by side, in both: each paragraph is heard in
        // its own); a book that doesn't say which language it is in: the language of its first pages, not the phone's
        if (translated?.layout == Translator.Layout.TRANSLATED) o.language = translated.target
        else if (over != null) o.language = over
        else if (known == null) guessLanguage(o.mu, o.pages)?.let { o.language = it }
        open = o
        return o
    }

    /** [o] now reads from [view], the translated book as written then. */
    private fun copied(o: Open, view: Translations.View) {
        o.written = view.file.lastModified()
        o.version = translations.jobs.value[o.entity.id]?.takeIf { it.target == o.translated?.target }?.version ?: 0
        o.openedAt = SystemClock.elapsedRealtime()
        o.newer = false
    }

    /** A job is translating [book] as [choice] says, writing its translated book as it goes. */
    private fun writing(book: BookEntity, choice: Translations.Choice) =
        translations.jobs.value[book.id]?.let { it.target == choice.target && it.running } == true

    /**
     * When the book being read translated is written anew (a job translating it writes it as it goes), the voice reads
     * on from the newer copy: once the job is done, or every few minutes until then, so that it doesn't come to parts
     * its copy has untranslated; each time once the sentence being heard has been said.
     */
    private suspend fun watchTranslation(o: Open) {
        val choice = o.translated ?: return
        while (true) {
            delay(WATCH_MS)
            val written = translations.writtenAt(o.entity, choice) ?: continue
            if (written == o.written) continue
            if (!writing(o.entity, choice) || SystemClock.elapsedRealtime() - o.openedAt >= SWAP_EVERY_MS) {
                o.newer = true
                return
            }
        }
    }

    /** Reads on from a newer copy of [o]'s translated book, from [u] (the sentence just begun) on. */
    private suspend fun swap(o: Open, u: Utterance) {
        val choice = o.translated ?: return
        if (open !== o) return
        val before = u.at?.let { runCatching { o.mu.positionOf(it.page) }.getOrNull() }
        val fresh = try {
            val view = translations.view(o.entity, choice.target, choice.layout, whenStale = !writing(o.entity, choice))
            MuBook.open(view.file, view.mime).also { it.origin = view.origin } to view
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "a newer copy of the translated book couldn't be opened", e)
            o.newer = false
            return
        }
        run?.cancelAndJoin()
        val old = o.mu
        o.mu = fresh.first
        copied(o, fresh.second)
        o.layout?.takeIf { o.mu.reflowable }?.let { lay(o, it) } ?: refresh(o)
        old.close()
        _state.value = _state.value?.copy(written = o.written)
        val near = if (before != null) o.mu.pageOf(before) else (_state.value?.page ?: 0).coerceIn(0, o.pages - 1)
        begin(o, find(o, u, near))
    }

    /** The language most of the first [pages] of [mu] are in; null when they have too little text to tell. */
    private suspend fun guessLanguage(mu: MuBook, pages: Int): String? {
        val text = StringBuilder()
        for (p in 0 until minOf(pages, GUESS_PAGES)) {
            val t = runCatching { mu.text(p, keep = false) }.getOrNull() ?: continue
            text.append(t.text).append('\n')
            if (text.length >= GUESS_LETTERS) break
        }
        if (text.count { it.isLetter() } < 60) return null
        return guesser.guess(text.toString()).firstOrNull()?.takeIf { it.second >= 0.5f && it.first != "und" }?.first
    }

    private suspend fun lay(o: Open, layout: Layout) {
        o.layout = layout
        o.mu.layout(layout.width, layout.height, layout.em, layout.css, layout.bookStyles)
        refresh(o)
    }

    private suspend fun refresh(o: Open) {
        o.pages = o.mu.pageCount().coerceAtLeast(1)
        o.toc = runCatching { o.mu.outline() }.getOrDefault(emptyList())
        o.ribbon = ReadingPosition.parse(o.entity.ribbon)?.let { runCatching { o.mu.pageOf(it) }.getOrNull() }
    }

    /** Where utterance [u] is in the book as laid out now, looking around page [near]. */
    private suspend fun find(o: Open, u: Utterance, near: Int): Mark {
        val words = Normalized(u.text).text.take(30)
        for (p in listOf(near, near - 1, near + 1, near + 2).filter { it in 0 until o.pages }) {
            val t = runCatching { o.mu.text(p, keep = false) }.getOrNull() ?: continue
            val n = Normalized(t.text)
            val i = n.text.indexOf(words)
            if (i >= 0) return Mark(p, n.map[i])
        }
        return Mark(near, 0)
    }

    // ---- making speech and playing it ----

    /** What was said, latest last, to go back to. */
    private val history = ArrayList<Utterance>()

    private suspend fun restartHere() {
        lock.withLock {
            val o = open ?: return
            val at = shown?.u?.at ?: return
            begin(o, at)
        }
    }

    /** (Re)starts reading [o] from [from]: what was made ahead and not heard is thrown away. */
    private suspend fun begin(o: Open, from: Mark) {
        run?.cancelAndJoin()
        output.reset()
        placed.clear()
        shown = null
        shownWord = null
        heard.rewind(from)
        val playing = _state.value?.playing ?: true
        if (playing && !focus()) {
            _state.value = _state.value?.copy(playing = false, problem = NO_SPEAKER)
        }
        stuckAt = null
        _state.value = _state.value?.copy(
            waiting = true, ended = false, problem = _state.value?.problem?.takeIf { it == NO_SPEAKER },
            needs = null, fetching = false, recognising = null,
        )
        val made = Channel<Spoken>(AHEAD)
        run = scope.launch {
            launch { make(o, from, made) }
            launch(writer) { play(made) }
            if (o.translated != null) launch { watchTranslation(o) }
            follow(o)
        }
        if (_state.value?.playing == true) { output.play(); awake(true) }
    }

    private class Spoken(val u: Utterance, val sound: Sound, val chime: Boolean)

    /** The text being read: its pages' text is where the letters being said are counted. */
    @Volatile private var script: Script? = null

    private suspend fun make(o: Open, from: Mark, out: Channel<Spoken>) {
        val settings = NarrationSettings(prefs.running, prefs.notes)
        // other languages told apart only when asked to; other alphabets always
        val languages = Languages(o.language, if (prefs.detect || o.translated?.layout == Translator.Layout.SIDE_BY_SIDE) guesser else null)
        val recognised = recognition.pictures(o.entity, o.mu, { o.scanLanguage }) { page ->
            _state.value = _state.value?.copy(recognising = page)
        }
        // the translation drawn over the pages: each page heard in it
        val pictures = o.over?.let { target -> Script.Pictures { page -> overPage(o, page, target, recognised) } } ?: recognised
        val script = Script(o.mu, o.printed, settings, languages, heard, from, pictures).also { this.script = it }
        var last: Part? = null
        var said = 0
        try {
            while (true) {
                val batch = try {
                    script.more()
                } catch (e: Recognition.Needed) {
                    // what was made before it is still heard; then the listener is asked
                    stuckAt = Mark(e.page, 0)
                    _state.value = _state.value?.copy(needs = e, fetching = false, recognising = null)
                    return
                } ?: break
                for (u in batch) {
                    coroutineContext.ensureActive()
                    val sound = speak(u, o) ?: continue
                    out.send(Spoken(u, sound, chime = u.part == Part.NOTE && last != Part.NOTE))
                    last = u.part
                    said++
                }
            }
            if (said == 0) problem(NOTHING_TO_READ)
        } finally {
            out.close()
        }
    }

    /**
     * [page] as heard in its translation into [target], as the reader draws it over the page (a page that is a picture
     * of text recognised first). A page whose translation models aren't here yet is read as it is.
     */
    private suspend fun overPage(o: Open, page: FlowPage, target: String, recognised: Script.Pictures): FlowPage {
        if (o.scanLanguage != null) _state.value = _state.value?.copy(recognising = null)
        return when (val t = pageTranslations.page(o.entity, o.mu, page.index, target, o.scanLanguage)) {
            is PageTranslations.Page.Ready -> PageOverlay.spoken(t.flow ?: page, t.blocks.associate { it.block to it.translation })
            is PageTranslations.Page.Picture -> throw Recognition.Needed(page.index, t.language, t.missing)
            is PageTranslations.Page.Needs -> recognised.of(page)
        }
    }

    /** Where reading stopped at a page whose text couldn't be recognised, to go on from. */
    @Volatile private var stuckAt: Mark? = null

    /**
     * The listener has said which [language] the book is in (or kept the one it was thought to be in), and that the
     * models to recognise its text are to be downloaded ([wifiOnly]: over Wi-Fi only) when they aren't here; once
     * they are, reading goes on where it stopped. A book that didn't say which language it is in is known to be in
     * [language] from now on.
     */
    fun recognise(language: String, wifiOnly: Boolean) {
        scope.launch {
            lock.withLock {
                val o = open ?: return@withLock
                o.scanLanguage = language
                if (knownLanguageTag(o.entity.language) == null) {
                    o.language = language
                    runCatching { library.setLanguage(o.entity.id, language) }
                }
                val missing = recognition.missing(language)
                if (missing.isEmpty()) {
                    readOnNow(o)
                } else {
                    for (p in missing) models.download(p, wifiOnly)
                    val page = stuckAt?.page ?: _state.value?.needs?.page ?: 0
                    _state.value = _state.value?.copy(
                        needs = Recognition.Needed(page, language, missing), fetching = true, playing = false, problem = null, language = o.language,
                    )
                }
            }
        }
    }

    /** The listener would rather not have the text recognised now: reading stops there, until play is pressed again. */
    fun notNow() {
        val s = _state.value ?: return
        _state.value = s.copy(needs = null, fetching = false, playing = false, waiting = false, problem = PICTURES)
    }

    /** Models came: when they were what the page that stopped reading needed, reading goes on there. */
    private fun readOnIfRecognisable() {
        val s = _state.value ?: return
        if (s.needs == null || !s.fetching) return
        scope.launch {
            lock.withLock {
                val o = open ?: return@withLock
                val language = o.scanLanguage ?: return@withLock
                if (recognition.missing(language).isEmpty() && _state.value?.fetching == true) readOnNow(o)
            }
        }
    }

    private suspend fun readOnNow(o: Open) {
        val at = stuckAt ?: Mark(_state.value?.needs?.page ?: 0, 0)
        stuckAt = null
        _state.value = _state.value?.copy(needs = null, fetching = false, playing = true, problem = null, language = o.language)
        begin(o, at)
    }

    /** [u] as speech: the chosen voice, or its twin in [u]'s language, or another that speaks it, or the book's language's. */
    private suspend fun speak(u: Utterance, o: Open): Sound? = voiced(u, o.language, ::told)?.sound

    /** What a voice said, and which voice it was. */
    class Said(val sound: Sound, val voice: Voice)

    /**
     * [u] as speech for something other than listening (an audiobook), said as listening would say it: the same voice,
     * speed and pitch. [report] hears of voices that failed, and null when online voices can be reached again.
     */
    suspend fun say(u: Utterance, bookLanguage: String, report: (String?) -> Unit): Said? = voiced(u, bookLanguage, report)

    /** The voice of the book the voice reads ("Female 1 (Supertonic)"), as it would be chosen now for [language]. */
    suspend fun readingVoice(language: String): Voice? {
        val lists = engines().filter { backoff.ready(it.id) }.map { runCatching { voices(it) }.getOrDefault(emptyList()) }
        return candidates(lists, language, language, prefs.voice).firstOrNull()
    }

    /** The language of [mu]'s first pages, for a book that doesn't say ([declared] unknown); else the phone's. */
    suspend fun bookLanguage(mu: MuBook, declared: String?): String =
        knownLanguageTag(declared) ?: guessLanguage(mu, mu.pageCount().coerceAtLeast(1)) ?: languageTag(null)

    /** Who made [voice] and under which licence, to say where speech made with it is shared. */
    suspend fun credit(voice: Voice): String? = engines().firstOrNull { it.id == voice.engine }?.credit(voice)

    /** The settings the voice reads with now. */
    val listenPrefs: ListenPrefs get() = prefs

    /** The guesser that tells languages apart, when the settings ask for it. */
    val languageGuesser: LanguageGuesser? get() = if (prefs.detect) guesser else null

    /** Tells each paragraph's language, whatever the settings say: for books heard in two languages. */
    val paragraphGuesser: LanguageGuesser get() = guesser

    private fun told(p: String?) {
        if (p != null) problem(p) else if (_state.value?.problem == OFFLINE) problem(null)
    }

    private suspend fun voiced(u: Utterance, bookLanguage: String, report: (String?) -> Unit): Said? {
        // notes in a slightly different tone, so they are heard as an aside
        val pitch = prefs.pitch * if (u.part == Part.NOTE) 0.93f else 1f
        val speed = prefs.speed * if (u.part == Part.NOTE) 1.04f else 1f
        val engines = engines()
        val usable = engines.filter { backoff.ready(it.id) }
        val lists = usable.map { e ->
            val v = runCatching { voices(e) }.getOrDefault(emptyList())
            // an online engine with no voices can't be reached: leave it alone for a while
            if (v.isEmpty() && e.online) down(e, report)
            v
        }
        val voices = candidates(lists, u.language, bookLanguage, prefs.voice)
        if (voices.isNotEmpty() && !sameLanguage(voices.first().language, u.language) && !voices.first().multilingual) {
            report("No voice for ${languageName(u.language)}: read with the ${languageName(voices.first().language)} one")
        }
        for (voice in voices) {
            val engine = engines.firstOrNull { it.id == voice.engine } ?: continue
            if (!backoff.ready(engine.id)) continue
            try {
                val sound = engine.say(u.text, voice, speed, pitch)
                if (backoff.worked(engine.id) && engine.online) report(null)
                return Said(sound, voice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpeechUnavailable) {
                if (e.engineDown) down(engine, report) else report("${e.message ?: "A voice failed"}; trying another")
            } catch (e: Throwable) {
                report("${e.message ?: "A voice failed"}; trying another")
            }
        }
        report("No voice could read ${languageName(u.language)}")
        return null
    }

    /** [engine] can't be reached: it is left alone for a while (and said so, the first time). */
    private fun down(engine: SpeechEngine, report: (String?) -> Unit) {
        if (backoff.failed(engine.id) && engine.online) report(OFFLINE)
    }

    @Volatile private var voiceLists: Map<String, List<Voice>> = emptyMap()

    private suspend fun voices(engine: SpeechEngine): List<Voice> =
        voiceLists[engine.id] ?: engine.voices().also { if (it.isNotEmpty()) voiceLists = voiceLists + (engine.id to it) }

    private fun problem(p: String?) {
        _state.value = _state.value?.copy(problem = p)
    }

    /** Writes speech out as it comes (on the voice's own thread; writing waits while the sound plays). */
    private suspend fun play(made: Channel<Spoken>) {
        for (s in made) {
            coroutineContext.ensureActive()
            output.prepare(s.sound.rate)
            val rate = output.rate
            if (s.chime) output.write(chime(rate))
            val pcm = if (s.sound.rate == rate) s.sound.pcm else resample(s.sound.pcm, s.sound.rate, rate)
            val scale = rate.toDouble() / s.sound.rate
            val p = Placed(s.u, output.written, s.sound.words.map { it.copy(frame = (it.frame * scale).toInt()) })
            placed += p
            output.write(pcm)
            output.write(ShortArray(s.u.pauseAfter * rate / 1000))
            p.end = output.written
        }
        output.finished = true
    }

    /** Follows the sound: which sentence and word are being heard, the page, the sleep timer, the end. */
    private suspend fun follow(o: Open) {
        while (coroutineContext.isActive) {
            delay(40)
            val head = output.head()
            val now = synchronized(placed) {
                // what was heard long ago isn't needed
                while (placed.size > 1 && placed[0].end < head - output.rate * 2) placed.removeAt(0)
                placed.lastOrNull { it.start <= head }
            }
            if (now != null && head < now.end) {
                val w = now.words.lastOrNull { now.start + it.frame <= head }
                if (now !== shown || w != shownWord) {
                    if (now !== shown) synchronized(history) {
                        history += now.u
                        if (history.size > 300) history.subList(0, 100).clear()
                    }
                    // a sentence begun, and a newer copy of the translated book to read on from: from it
                    if (now !== shown && o.newer) {
                        o.newer = false
                        scope.launch { lock.withLock { swap(o, now.u) } }
                    }
                    shown = now
                    shownWord = w
                    show(o, now, w)
                }
            }
            val ended = output.finished && synchronized(placed) { placed.isEmpty() || head >= placed.last().end }
            if (ended) {
                // stopped at a page that is a picture, rather than at the end
                val asking = stuckAt != null
                _state.value = _state.value?.copy(playing = false, ended = !asking, waiting = false)
                awake(false)
                return
            }
            sleeping(now?.u)
        }
    }

    private suspend fun show(o: Open, p: Placed, w: WordAt?) {
        val u = p.u
        val sentence = u.spots()
        val word = if (w != null && prefs.words) u.spots(w.start, w.end) else emptyList()
        val spot = (word.firstOrNull() ?: sentence.firstOrNull())?.page
        val before = _state.value?.page
        // a note at the end of the chapter or the book, read where a link cites it: the voice stays on the citing page
        val page = if (u.part == Part.NOTE && spot != null && before != null && abs(spot - before) > 1) before else spot
        _state.value = _state.value?.copy(
            utterance = u, waiting = false,
            sentence = rects(o, sentence), word = rects(o, word), page = page ?: _state.value?.page,
        )
        // reading on keeps the place, as reading with the eyes does
        if (page != null && page != savedPage) {
            savedPage = page
            scope.launch {
                runCatching {
                    val pos = o.mu.positionOf(page)
                    library.savePosition(o.entity.id, pos.format(), Ribbon.progress(o.ribbon, page, o.pages), o.pages)
                }
            }
        }
    }

    private suspend fun rects(o: Open, spots: List<Spot>): Map<Int, List<FloatArray>> {
        val out = HashMap<Int, MutableList<FloatArray>>()
        for (s in spots) {
            val t = runCatching { script?.text(s.page) ?: o.mu.text(s.page) }.getOrNull() ?: continue
            out.getOrPut(s.page) { ArrayList() } += t.rects(s.start until s.end)
        }
        return out
    }

    // ---- sleep timer ----

    private fun sleeping(u: Utterance?) {
        val s = _state.value ?: return
        when (val sleep = s.sleep) {
            is Sleep.After -> {
                val left = sleep.until - SystemClock.elapsedRealtime()
                // the last seconds fade away
                if (left in 1..FADE_MS) output.volume(left.toFloat() / FADE_MS)
                if (left <= 0) {
                    pause()
                    output.volume(1f)
                    val now = sleep to SystemClock.elapsedRealtime()
                    slept = now
                    _state.value = _state.value?.copy(sleep = null)
                    // shaking the phone a little later carries on; after that, no more listening for it
                    scope.launch { delay(SHAKE_WINDOW_MS); if (slept === now) { slept = null; sleepWatch(null) } }
                }
            }
            is Sleep.ChapterEnd -> {
                // a note read from the end of the book hasn't got there
                if (u?.part == Part.NOTE) return
                val page = u?.at?.page ?: return
                if (page >= sleep.page) { pause(); _state.value = _state.value?.copy(sleep = null) }
            }
            null -> {}
        }
    }

    /** The timer that stopped the voice, and when: a shake soon after sets it again and carries on. */
    private var slept: Pair<Sleep.After, Long>? = null
    private var shaking: SensorEventListener? = null

    private fun sleepWatch(sleep: Sleep?) {
        val sensors = app.getSystemService(SensorManager::class.java) ?: return
        if (sleep !is Sleep.After) {
            if (slept == null) { shaking?.let { sensors.unregisterListener(it) }; shaking = null }
            return
        }
        if (shaking != null) return
        val l = object : SensorEventListener {
            private var lastShake = 0L
            override fun onSensorChanged(e: SensorEvent) {
                val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
                if (g < 2.3f) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastShake < 1500) return
                lastShake = now
                val s = _state.value ?: return
                val running = s.sleep as? Sleep.After
                val stopped = slept?.takeIf { now - it.second < SHAKE_WINDOW_MS }?.first
                when {
                    // near the end: more time
                    running != null && running.until - now < SHAKE_WINDOW_MS -> { sleepAfter(running.minutes) }
                    // just stopped by the timer: carry on, with the timer again
                    stopped != null -> { slept = null; sleepAfter(stopped.minutes); play() }
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        val acc = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors.registerListener(l, acc, SensorManager.SENSOR_DELAY_UI)
        shaking = l
    }

    // ---- the phone: sound focus, headphones, staying awake ----

    private val audio = app.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var focusRequest: AudioFocusRequest? = null

    /**
     * Asks for the speaker. Another app's notification sound, or a map's directions, only lower the voice while they
     * play (the phone doesn't do it by itself for speech); a call or a voice message holds it, and it carries on after.
     * Another app playing for good (music, a video) pauses it.
     */
    private fun focus(): Boolean {
        val r = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { change -> focusChanged(change) }
            .build().also { focusRequest = it }
        noisy(true)
        return audio.requestAudioFocus(r) != AudioManager.AUDIOFOCUS_REQUEST_FAILED
    }

    private fun focusChanged(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { output.duck(false); pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> hold()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> output.duck(true)
            AudioManager.AUDIOFOCUS_GAIN -> {
                output.duck(false)
                if (resumeOnFocus) { resumeOnFocus = false; play() }
            }
        }
    }

    private fun unfocus() {
        focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        noisy(false)
    }

    /** Headphones pulled out: pause, rather than read out loud to the room. */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause() }
    }
    private var noisyOn = false

    private fun noisy(on: Boolean) {
        if (on == noisyOn) return
        noisyOn = on
        if (on) ContextCompat.registerReceiver(app, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        else runCatching { app.unregisterReceiver(noisyReceiver) }
    }

    private val wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "booklark:reading-aloud").apply { setReferenceCounted(false) }

    private fun awake(on: Boolean) {
        if (on) wake.acquire(4 * 60 * 60 * 1000L) else if (wake.isHeld) wake.release()
    }

    /** The sound going out: one track, fed speech and the silences after it. */
    private inner class Output {
        private var track: AudioTrack? = null
        var rate = 24_000
            private set
        @Volatile var written = 0L
            private set
        @Volatile var finished = false
        private var volume = 1f
        /** Lowered while another app's sound plays over it. */
        private var duck = 1f
        private val wantPlaying = MutableStateFlow(false)

        fun prepare(r: Int) {
            if (track != null) return
            rate = r
            val min = AudioTrack.getMinBufferSize(r, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(r).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(min, r / 3 * 2))
                .build().also { t ->
                    t.setVolume(volume * duck)
                    if (wantPlaying.value) t.play()
                }
        }

        /**
         * Writes [pcm], waiting while the track is full and while it is paused. (Not with a blocking write, which
         * nothing could interrupt while the track is paused.)
         */
        suspend fun write(pcm: ShortArray) {
            val t = track ?: return
            var i = 0
            while (i < pcm.size) {
                coroutineContext.ensureActive()
                if (!wantPlaying.value) wantPlaying.first { it }
                val w = t.write(pcm, i, minOf(CHUNK, pcm.size - i), AudioTrack.WRITE_NON_BLOCKING)
                if (w < 0) return
                i += w
                written += w
                if (w == 0) delay(15)
            }
        }

        /** Frames heard so far. */
        fun head(): Long = track?.playbackHeadPosition?.toLong()?.and(0xFFFFFFFFL) ?: 0L

        fun play() { wantPlaying.value = true; track?.play() }
        fun pause() { wantPlaying.value = false; track?.pause() }

        /** Back to nothing written: what is queued is thrown away (with the track, so its count starts again too). */
        fun reset() {
            track?.let { runCatching { it.pause(); it.flush(); it.release() } }
            track = null
            written = 0
            finished = false
        }

        fun volume(v: Float) { volume = v; track?.setVolume(v * duck) }

        fun duck(on: Boolean) { duck = if (on) DUCKED else 1f; track?.setVolume(volume * duck) }

        fun release() {
            track?.let { runCatching { it.pause(); it.flush(); it.release() } }
            track = null
            written = 0
            finished = false
            wantPlaying.value = false
        }
    }

    companion object {
        const val NOTHING_TO_READ = "There's no text to read from here to the end of the book"
        const val PICTURES = "Its pages are pictures: their text needs recognising to be read aloud"

        /** Utterances made ahead of the one being heard. */
        const val AHEAD = 6
        const val OFFLINE = "Online voices out of reach: reading with the phone's own"
        /** The phone wouldn't let the voice be heard now (another app has the speaker, or Booklark isn't on screen). */
        const val NO_SPEAKER = "The phone won't let the voice be heard just now: press play to try again"
        private const val CHUNK = 2048
        private const val FADE_MS = 12_000L
        private const val SHAKE_WINDOW_MS = 60_000L
        /** How loud the voice stays under another app's sound. */
        private const val DUCKED = 0.25f
        /** A book that names no language: its first pages, up to this much text, tell which it is in. */
        private const val GUESS_PAGES = 40
        private const val GUESS_LETTERS = 6000
        /** While a job translates the book read translated, how often the voice takes up a newer copy of it at most. */
        private const val SWAP_EVERY_MS = 120_000L
        /** How often it looks for a newer copy. */
        private const val WATCH_MS = 10_000L
        private const val TAG = "Narrator"

        /** A soft two-note chime, before a footnote. */
        fun chime(rate: Int): ShortArray {
            val note = rate * 9 / 100
            val out = ShortArray(note * 2 + rate / 10)
            for ((k, f) in listOf(880.0, 1174.66).withIndex()) {
                for (i in 0 until note) {
                    val env = sin(PI * i / note)
                    out[k * note + i] = (sin(2 * PI * f * i / rate) * env * 4200).toInt().toShort()
                }
            }
            return out
        }

        /** [pcm] at rate [from] as rate [to], by cubic interpolation. */
        fun resample(pcm: ShortArray, from: Int, to: Int): ShortArray {
            if (pcm.isEmpty() || from == to) return pcm
            val n = (pcm.size.toLong() * to / from).toInt()
            val out = ShortArray(n)
            val step = from.toDouble() / to
            for (i in 0 until n) {
                val x = i * step
                val k = x.toInt()
                val t = x - k
                fun s(j: Int) = pcm[j.coerceIn(0, pcm.size - 1)].toDouble()
                val p0 = s(k - 1); val p1 = s(k); val p2 = s(k + 1); val p3 = s(k + 2)
                // Catmull-Rom
                val v = p1 + 0.5 * t * (p2 - p0 + t * (2 * p0 - 5 * p1 + 4 * p2 - p3 + t * (3 * (p1 - p2) + p3 - p0)))
                out[i] = v.toInt().coerceIn(-32768, 32767).toShort()
            }
            return out
        }

        /** Whether [pcm] has sound in it, not only silence. */
        fun audible(pcm: ShortArray): Boolean = pcm.any { abs(it.toInt()) > 800 }
    }
}
