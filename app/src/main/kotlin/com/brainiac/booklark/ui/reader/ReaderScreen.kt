package com.brainiac.booklark.ui.reader

import android.util.Log
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import com.brainiac.booklark.core.reading.History
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.awaitCancellation
import com.brainiac.booklark.core.reading.ReadingClock
import com.brainiac.booklark.core.reading.ReadingPace
import android.os.SystemClock
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.LocalDate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.ui.library.size
import com.brainiac.booklark.translation.PageTranslations
import com.brainiac.booklark.translation.Translations
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.runningFold
import com.brainiac.booklark.ui.library.VoicesDialog
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.ui.audiobook.AudiobooksDialog
import com.brainiac.booklark.ui.audiobook.MakeAudiobookDialog
import com.brainiac.booklark.core.format.BookFormat
import com.brainiac.booklark.core.reading.ReaderCss
import com.brainiac.booklark.core.reading.Spreads
import com.brainiac.booklark.core.reading.CustomFont
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.OpenableColumns
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.core.reading.ReadingPosition
import com.brainiac.booklark.core.reading.Ribbon
import com.brainiac.booklark.core.reading.TapAction
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.BookmarkEntity
import com.brainiac.booklark.data.ReaderPrefs
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.NotOnThisPhone
import com.brainiac.booklark.vision.Upscaler
import com.brainiac.booklark.enhance.CopyPlan
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.data.Storage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.widthIn
import com.brainiac.booklark.doc.PageBox
import com.brainiac.booklark.doc.TocEntry
import com.brainiac.booklark.ui.common.Art
import com.brainiac.booklark.ui.common.rememberArt
import com.brainiac.booklark.core.speech.LinkTo
import com.brainiac.booklark.core.speech.NoteLinks
import com.brainiac.booklark.doc.PageLink
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.Part
import com.brainiac.booklark.data.ListenPrefs
import com.brainiac.booklark.speech.Layout
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.speech.languageTag
import androidx.compose.material3.SnackbarDuration
import com.brainiac.booklark.core.text.PageText
import com.brainiac.booklark.doc.flowPage
import com.brainiac.booklark.speech.knownLanguageTag
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.combine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** How long after a page is turned by hand the voice leaves the pages alone. */
private const val FOLLOW_AFTER_TURN_MS = 8_000L
/** How long reading aloud's bar stays out after it was last touched, while all goes well. */
private const val LISTEN_BAR_MS = 5_000L
/** How long pages turned by hand must stay put before the voice goes to them (several turned at once: the last). */
private const val TURN_SETTLE_MS = 450L

/** How many pages after the one on show have their translation drawn over them ahead of time. */
private const val PAGES_AHEAD = 2

/** Opens the phone's text-to-speech settings, where engines and voices are installed. */
private fun openSpeechSettings(context: android.content.Context) {
    val tries = listOf(Intent("com.android.settings.TTS_SETTINGS"), Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA), Intent(Settings.ACTION_SETTINGS))
    for (i in tries) if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
}

/** Comics and pictures are always shown as they are, whatever the theme. */
private val naturalFormats = setOf(BookFormat.CBZ.name, BookFormat.CBR.name, BookFormat.CB7.name, BookFormat.CBT.name, BookFormat.IMAGE.name)

/** An open book, and what the reader keeps about it from one layout to the next. */
private class Session(val book: BookEntity, private val pdf: MuBook, translation: Translations.Choice? = null) {
    /** What is being read: the book as it is, a PDF's text reflowed, or the book translated. */
    var mu by mutableStateOf(pdf)
        private set
    private var reflowed: MuBook? = null
    /** The book as it is: its own pages, or a PDF's text reflowed ([mu] when it isn't shown translated). */
    private var base: MuBook = pdf
    /** A PDF (not a comic) whose text can be reflowed, and whether it is shown that way. */
    val canReflow = !pdf.reflowable && book.format !in naturalFormats
    var reflow by mutableStateOf(canReflow && book.reflow)
    /** How far reflowing has got, while it is being done (and nothing can be shown until it is). */
    var reflowing by mutableStateOf<Float?>(null)
        private set
    /** The pages around the reader's, reflowed by themselves, shown while the whole book is reflowed. */
    private var part: Reflowed.Part? = null
    /** Parts no longer shown, closed once nothing draws them. */
    private val retired = ArrayList<Reflowed.Part>()
    /** The whole book being reflowed in the background while a part of it is read. */
    var whole by mutableStateOf<Reflowed.Whole?>(null)
        private set
    var reflowProblem by mutableStateOf<String?>(null)
    /** Whether [mu] is the book as it is to be read (a book kept reflowed is first reflowed). */
    var ready by mutableStateOf(!reflow)
        private set

    /** The book shown translated, as this says (null: as it is). */
    var translation by mutableStateOf(translation)

    /** The book's own pages (a PDF, scan or comic shown as pages): the ones whose pictures are enhanced. */
    val original: MuBook get() = pdf
    /** The model the book's pictures are enhanced with as it is read, or null: they aren't. */
    var enhance by mutableStateOf<Upscaler.Kind?>(null)
    /** The book's pages are cleaned up as they are drawn: paper white, type dark and crisp. */
    var clean by mutableStateOf(false)
    /** Counts the times what was enhanced was forgotten: it is made again. */
    var enhanceEpoch by mutableIntStateOf(0)
    /** The translated books opened, and how each is translated; those no longer shown are closed once nothing draws them. */
    private val views = HashMap<MuBook, Translations.Choice>()
    private var shownView: MuBook? = null
    /** A translated book is being written or opened. */
    var translating by mutableStateOf(false)
    var translationProblem by mutableStateOf<String?>(null)
    /** Something is open over the page (a selection, a sheet, a dialog): a newer translation waits until it is put away. */
    var hold by mutableStateOf(false)
    /** Pages turned, counted: a newer translation is shown at a turn, so the page being read doesn't change under the eyes. */
    var turns by mutableIntStateOf(0)
    /** Reading aloud was asked for: it starts once the book is laid out anew (the newest copy of its translation). */
    var readAloudOnReturn = false
    /** When the copy of the translated book shown was written. */
    var shownWritten = 0L
    /** The job's problem already told. */
    var told: String? = null

    /** Where the reader is, in a form that finds the same text after a relayout. */
    var anchor: ReadingPosition? = ReadingPosition.parse(book.position)
    var ribbon: ReadingPosition? = ReadingPosition.parse(book.ribbon)
    /** Pages of this book turn right to left. */
    var rightToLeft by mutableStateOf(book.rightToLeft)
    private var version = 0

    private fun told(p: Float) { if (p >= 1f || p - (reflowing ?: 0f) >= 0.01f) reflowing = p }

    /**
     * Shows the PDF's pages, or its text reflowed: the whole book when that has been done, else the pages around the
     * reader's at once (the rest follows, see [follow]), or, when those have no text, the whole book once it is made.
     */
    suspend fun show(storage: Storage, scope: CoroutineScope, reflow: Boolean) {
        try {
            base = when {
                !reflow -> pdf
                reflowed != null -> reflowed!!
                part != null -> part!!.mu
                Reflowed.ready(storage, book) -> Reflowed.open(storage, book, pdf).also { reflowed = it }
                else -> {
                    reflowing = 0f
                    try {
                        // the book opens at its ribbon the first time, if it has one (see relayout)
                        val at = (if (version == 0) ribbon ?: anchor else anchor)?.page ?: 0
                        val p = Reflowed.openPart(storage, book, pdf, at, progress = ::told)
                        if (p != null) { part = p; p.mu }
                        else {
                            // nothing to read there yet (a cover, plates, or no text in the book at all): the whole book first
                            reflowing = 0f
                            Reflowed.whole(scope, storage, book).await(::told)
                            Reflowed.open(storage, book, pdf).also { reflowed = it }
                        }
                    } finally { reflowing = null }
                }
            }
            if (shownView == null) mu = base
        } finally { ready = true }
    }

    /**
     * While a part of the book is shown: the whole book is reflowed in the background and shown in its place at a page
     * turn (at once while it is read aloud, [voice]), keeping the place; reading on past the pages reflowed (or back
     * before them) reflows the pages there first.
     */
    suspend fun follow(storage: Storage, scope: CoroutineScope, voice: () -> Boolean) = coroutineScope {
        if (part == null) return@coroutineScope
        val w = Reflowed.whole(scope, storage, book)
        whole = w
        val count = pdf.pageCount()
        val ahead = launch {
            snapshotFlow { turns }.collect {
                val p = part ?: return@collect
                val at = anchor?.page ?: return@collect
                val near = (at >= p.pages.last - 1 && p.pages.last < count - 1) || (at <= p.pages.first && p.pages.first > 0)
                if (!near || !reflow) return@collect
                val next = Reflowed.openPart(storage, book, pdf, at, before = 3, after = 12) ?: return@collect
                if (!reflow || part !== p) { next.close(); return@collect }
                part = next
                retired += p
                base = next.mu
                if (shownView == null) mu = base
            }
        }
        try {
            w.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // the whole book couldn't be reflowed: the parts go on being read as they are
            whole = null
            ahead.join()
            return@coroutineScope
        }
        val full = Reflowed.open(storage, book, pdf)
        ahead.cancel()
        val t = turns
        if (!voice()) snapshotFlow { turns to voice() }.first { (n, v) -> n != t || v }
        if (!reflow) { full.close(); return@coroutineScope }
        reflowed = full
        part?.let { retired += it }
        part = null
        whole = null
        base = full
        if (shownView == null) mu = base
    }

    /** How [m] is translated, when it is a translated book. */
    fun shownAs(m: MuBook): Translations.Choice? = synchronized(views) { views[m] }

    /**
     * Shows the book translated as [choice] says, with what has been translated so far (written first if more has been
     * since it was last; not while a job translating it is [writing] it).
     */
    suspend fun showTranslated(translations: Translations, choice: Translations.Choice, writing: Boolean) {
        val view = translations.view(book, choice.target, choice.layout, whenStale = !writing)
        val m = MuBook.open(view.file, view.mime).also { it.origin = view.origin }
        shownWritten = view.file.lastModified()
        synchronized(views) { views[m] = choice }
        shownView = m
        mu = m
    }

    fun showOriginal() {
        shownView = null
        mu = base
    }

    /**
     * Whether the book shown as [choice] says is its own pages with the translation drawn over them (a PDF, scan or
     * comic shown as pages, translated), rather than its text translated and flowing.
     */
    fun drawsOver(choice: Translations.Choice) = choice.layout == Translator.Layout.TRANSLATED && !pdf.reflowable && !reflow

    /** Closes the translated books shown before [now] (laid out and drawn instead of them by now). */
    fun closeHidden(now: MuBook) {
        val gone = synchronized(views) { views.keys.filter { it !== now && it !== shownView }.onEach { views.remove(it) } }
        for (m in gone) { drawnPages.forget(m); m.close() }
        retired.filter { it.mu !== now && it.mu !== base }.forEach { retired.remove(it); drawnPages.forget(it.mu); it.close() }
    }

    /**
     * Lays [mu] out for a [width]×[height]-point text area (reflowable books only; pages of PDFs stay as they are)
     * and works out where to open: the ribbon or the last page the first time, the same text afterwards.
     */
    suspend fun relayout(mu: MuBook, width: Float, height: Float, em: Float, css: String?, publisherCss: Boolean): Laid {
        // its pages drawn before are other pages now
        if (mu.reflowable) drawnPages.forget(mu)
        mu.layout(width, height, em, css, publisherCss)
        val pages = mu.pageCount().coerceAtLeast(1)
        val ribbonPage = ribbon?.let { mu.pageOf(it) }?.coerceIn(0, pages - 1)
        val here = anchor?.let { mu.pageOf(it) }?.coerceIn(0, pages - 1)
        val start = if (version == 0) Ribbon.startPage(ribbonPage, here, pages) else here ?: 0
        val toc = runCatching { mu.outline() }.getOrDefault(emptyList())
        return Laid(++version, mu, pages, start, ribbonPage, toc, Layout(width, height, em, css, publisherCss))
    }

    /** [l], opening where the reader is now (it may have turned on while [l] was being made). */
    suspend fun startHere(l: Laid): Laid {
        val here = anchor?.let { l.mu.pageOf(it) }?.coerceIn(0, l.pages - 1) ?: return l
        return if (here == l.start) l else Laid(l.version, l.mu, l.pages, here, l.ribbon, l.toc, l.layout)
    }

    fun close() {
        drawnPages.clear()
        pdf.close()
        reflowed?.close()
        part?.close()
        retired.forEach { it.close() }
        synchronized(views) { views.keys.toList().also { views.clear() } }.forEach { it.close() }
    }
}

/** One layout of the book ([mu]: the book as it is or reflowed). */
private class Laid(
    val version: Int, val mu: MuBook, val pages: Int, val start: Int, val ribbon: Int?, val toc: List<TocEntry>,
    /** What it was laid out at, for the voice reading it aloud to lay its copy out the same. */
    val layout: Layout,
)

/** Where the text (or a PDF page) goes on the screen, in dp. */
private data class Frame(
    val left: Float, val top: Float, val width: Float, val height: Float, val bottomInset: Float,
    /** The whole reader's width, and whether two pages go side by side with [gutter] between them. */
    val fullWidth: Float = 0f, val twoUp: Boolean = false, val gutter: Float = 0f,
) {
    /**
     * For two pages side by side: the frame of the page on the left of the screen and of the one on the right, each
     * measured from the left edge of its own half of the screen.
     */
    fun halves(): Pair<Frame, Frame> {
        val w = (width - gutter) / 2
        return copy(width = w) to copy(left = left + w + gutter - fullWidth / 2, width = w)
    }

    /** The width pages are laid out at. */
    val pageWidth get() = if (twoUp) (width - gutter) / 2 else width
}

/**
 * The reader. A book opens at its progress ribbon when it has one, otherwise at the page you were last on.
 * Taps on the page turn it or show the controls, depending on the tap layout chosen.
 */
@Composable
fun ReaderScreen(graph: AppGraph, bookId: Long, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val prefs by graph.settings.reader.collectAsStateWithLifecycle(null)
    val theme = prefs?.theme ?: ReaderTheme.PAPER
    Box(Modifier.fillMaxSize().background(Color(theme.paper))) {
        val session by produceState<Result<Session>?>(null, bookId) {
            var mu: MuBook? = null
            var made: Session? = null
            value = runCatching {
                val book = graph.library.book(bookId) ?: error("This book is no longer in the library")
                val m = MuBook.open(graph.storage, book).also { mu = it }
                graph.library.opened(bookId)
                val translations = graph.translations
                // shown translated as last chosen, unless its original is being read aloud (opened from the voice's
                // notification, say): then as it is, this time, so the voice goes on
                val heard = graph.narrator.state.value?.takeIf { it.book == bookId }
                val translated = translations.choice(bookId)?.takeIf { c ->
                    translations.canTranslate(book) && (heard == null || heard.over == c.target)
                }
                Session(book, m, translated).also {
                    it.enhance = graph.enhancement.choice(bookId)
                    it.clean = graph.enhancement.cleans(bookId)
                    made = it
                }
            }
            awaitDispose { made?.close() ?: mu?.close() }
        }
        val p = prefs
        when (val r = session) {
            null -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color(theme.ink).copy(alpha = 0.4f))
            else -> r.fold(
                onSuccess = { if (p != null) Reader(graph, it, p, onClose) },
                onFailure = { e ->
                    Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (e is NotOnThisPhone) "This book isn't on this phone" else "This book couldn't be opened",
                            color = Color(theme.ink), style = MaterialTheme.typography.titleMedium)
                        Text(e.message ?: e.javaClass.simpleName, color = Color(theme.ink).copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                    }
                },
            )
        }
    }
}

@Composable
private fun Reader(graph: AppGraph, s: Session, prefs: ReaderPrefs, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var settingsTab by remember { mutableIntStateOf(0) }
    val fonts by graph.fonts.families.collectAsStateWithLifecycle()
    var fontNote by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val addFonts = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val problems = ArrayList<String>()
            var added: CustomFont? = null
            for (u in uris) {
                val name = displayName(context, u) ?: "That file"
                runCatching { graph.fonts.add(name) { context.contentResolver.openInputStream(u) } }
                    .onSuccess { added = it }.onFailure { problems += it.message ?: "$name couldn't be added" }
            }
            added?.let { f -> graph.settings.updateReader { it.copy(type = it.type.copy(customFont = f.id)) } }
            fontNote = problems.joinToString("\n").ifEmpty { null }
        }
    }
    // brightness follows the finger on the page's left edge, until the book is closed: the phone's own comes back then
    // (a brightness that stays is chosen in the settings' Brightness)
    var brightness by remember(prefs.brightness) { mutableFloatStateOf(prefs.brightness) }
    var adjusting by remember { mutableStateOf(false) }
    ReaderWindow(prefs.copy(brightness = brightness), chrome || settings)

    // a PDF's text reflowed, made the first time it is asked for
    LaunchedEffect(s.reflow) {
        if (!s.canReflow) return@LaunchedEffect
        try {
            s.show(graph.storage, graph.scope, s.reflow)
            if (s.reflow) s.follow(graph.storage, graph.scope) { graph.narrator.state.value?.let { it.book == s.book.id && it.playing } == true }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            s.reflowProblem = (e as? Reflowed.NoText)?.message ?: "The text couldn't be reflowed (${e.message ?: e.javaClass.simpleName})."
            s.reflow = false
            graph.library.setReflow(s.book.id, false)
        }
    }
    // the book translated: shown when chosen, and again as more of it is translated (at a page turn, or at once while
    // nothing of it was shown yet), keeping the place
    LaunchedEffect(s.translation, s.reflow) {
        val choice = s.translation ?: run { s.showOriginal(); return@LaunchedEffect }
        // its pages as they are, with the translation drawn over them (see Pages)
        if (s.drawsOver(choice)) { s.showOriginal(); return@LaunchedEffect }
        val translations = graph.translations
        // flowing text is translated in the background (not yet, when the pages had the translation drawn over them)
        val running = translations.jobs.value[s.book.id]?.let { it.target == choice.target && it.running } == true
        if (!running && !translations.finished(s.book, choice.target)) {
            translations.start(s.book, choice.target, s.anchor, graph.settings.modelsWifiOnly.first())
        }
        fun job() = translations.jobs.value[s.book.id]?.takeIf { it.target == choice.target }
        var shown = -1
        while (true) {
            snapshotFlow { s.hold }.first { !it }
            val version = job()?.version ?: 0
            s.translating = true
            try {
                // (the copy the voice reads is shown as it is, not written anew)
                val voiceReads = graph.narrator.state.value?.let { it.book == s.book.id && it.translated == choice } == true
                s.showTranslated(translations, choice, writing = voiceReads || job()?.running == true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                s.translationProblem = (e as? Reflowed.NoText)?.let { "This book's pages are pictures without text." }
                    ?: "The translation couldn't be shown (${e.message ?: e.javaClass.simpleName})."
                s.translation = null
                translations.choose(s.book.id, null)
                return@LaunchedEffect
            } finally {
                s.translating = false
            }
            shown = version
            val turns = s.turns
            // a newer copy: at a page turn; or, while the voice reads it, the copy the voice reads (so the pages are the same)
            combine(translations.jobs, snapshotFlow { s.turns }, graph.narrator.state) { jobs, t, l ->
                Triple(jobs[s.book.id]?.takeIf { it.target == choice.target }, t, l?.takeIf { it.book == s.book.id && it.translated == choice })
            }.first { (j, t, voice) ->
                if (voice != null) voice.written != null && voice.written != s.shownWritten
                else j != null && j.version != shown && (shown == 0 || t != turns || !j.running)
            }
        }
    }
    val reflow = s.mu.reflowable
    val tone = !reflow && prefs.toneFixedPages && s.book.format !in naturalFormats
    val ld = LocalLayoutDirection.current
    val cut = WindowInsets.displayCutout.asPaddingValues()
    val bars = if (prefs.fullScreen) PaddingValues(0.dp) else WindowInsets.systemBars.asPaddingValues()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val insetL = max(cut.calculateLeftPadding(ld).value, bars.calculateLeftPadding(ld).value)
        val insetR = max(cut.calculateRightPadding(ld).value, bars.calculateRightPadding(ld).value)
        val insetT = max(cut.calculateTopPadding().value, bars.calculateTopPadding().value)
        val insetB = max(cut.calculateBottomPadding().value, bars.calculateBottomPadding().value)
        val margin = if (reflow) prefs.margin.toFloat() else 0f
        val edge = if (reflow) max(margin * 0.8f, 14f) else 0f
        val top = insetT + edge
        val bottom = insetB + if (prefs.statusBar) 28f else edge
        val twoUp = prefs.spreads && prefs.turn.paged && Spreads.roomForTwo(maxWidth.value, maxHeight.value)
        val frame = Frame(
            left = insetL + margin, top = top,
            width = (maxWidth.value - insetL - insetR - 2 * margin).coerceAtLeast(80f),
            height = (maxHeight.value - top - bottom).coerceAtLeast(80f),
            bottomInset = insetB,
            fullWidth = maxWidth.value, twoUp = twoUp, gutter = if (!twoUp) 0f else if (reflow) max(2 * margin, 28f) else 0f,
        )

        val css = if (reflow) ReaderCss.build(prefs.type, prefs.theme, fonts.firstOrNull { it.id == prefs.type.customFont }) else null
        val em = prefs.type.size.toFloat()
        var laid by remember { mutableStateOf<Laid?>(null) }
        var busy by remember { mutableStateOf(false) }
        val density = LocalDensity.current
        LaunchedEffect(s.mu, s.ready, frame.pageWidth, frame.height, css, em, prefs.type.bookStyles) {
            if (!s.ready) return@LaunchedEffect
            if (laid != null) delay(120) // a burst of changes lays out once
            busy = true
            var l = s.relayout(s.mu, frame.pageWidth, frame.height, em, css, prefs.type.bookStyles)
            // a newer copy of the book in place of the one on show (the next part of its reflowed text, the whole of it,
            // more of its translation): the pages it opens at drawn first, so it comes in without a blank moment, at
            // the page the reader has got to meanwhile
            if (laid != null) {
                try {
                    warm(l, frame, density, prefs.theme, tone, prefs.trimMargins, s.book.format)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w("Reader", "the pages to come couldn't be drawn ahead", e)
                }
                l = s.startHere(l)
            }
            laid = l
            busy = false
            // translated books shown before this one: closed once nothing draws them any more
            delay(3000)
            s.closeHidden(l.mu)
        }

        val l = laid
        if (l == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color(prefs.theme.ink).copy(alpha = 0.4f))
        else key(l.version) {
            Pages(
                graph, s, l, prefs, frame, tone, chrome, onChrome = { chrome = it },
                onSettings = { tab -> settingsTab = tab; settings = true; chrome = false },
                onBrightness = { d ->
                    adjusting = true
                    brightness = ((if (brightness < 0f) 0.5f else brightness) + d).coerceIn(0.01f, 1f)
                },
                onBrightnessDone = { adjusting = false },
                onClose = onClose,
            )
        }
        s.reflowing?.let { p -> ReflowingCard(p, Modifier.align(Alignment.Center)) }
        s.whole?.let { w ->
            val p by w.progress.collectAsStateWithLifecycle()
            if (s.mu.origin?.window != null) ReflowingRest(p, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp))
        }
        if ((busy || s.translating) && l != null) CircularProgressIndicator(
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).size(18.dp),
            color = Color(prefs.theme.ink).copy(alpha = 0.5f), strokeWidth = 2.dp,
        )
        AnimatedVisibility(adjusting, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
            Surface(shape = RoundedCornerShape(20.dp), color = Chrome, contentColor = ChromeInk) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.LightMode, null)
                    Text("  ${(brightness.coerceAtLeast(0f) * 100).roundToInt()}%", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }

    s.translationProblem?.let { problem ->
        AlertDialog(
            onDismissRequest = { s.translationProblem = null },
            confirmButton = { TextButton({ s.translationProblem = null }) { Text("OK") } },
            title = { Text("The translation can't be shown") },
            text = { Text(problem) },
        )
    }
    s.reflowProblem?.let { problem ->
        AlertDialog(
            onDismissRequest = { s.reflowProblem = null },
            confirmButton = { TextButton({ s.reflowProblem = null }) { Text("OK") } },
            title = { Text("The text can't be reflowed") },
            text = { Text(problem) },
        )
    }
    // reading aloud's settings, in the Voice tab
    val listen by graph.settings.listen.collectAsStateWithLifecycle(ListenPrefs())
    val mods by graph.mods.entries.collectAsStateWithLifecycle()
    // a voice model downloaded or deleted changes the voices too
    val modelChanges by remember { graph.models.changes.runningFold(0) { n, _ -> n + 1 } }.collectAsStateWithLifecycle(0)
    var voiceModels by remember { mutableStateOf(false) }
    val voices by produceState<List<Voice>?>(null, settings, listen.online, mods, modelChanges) { value = null; if (settings) value = graph.narrator.voices(listen.online) }
    if (settings) ReaderSettingsSheet(
        prefs, reflow, onChange = { p -> scope.launch { graph.settings.updateReader { p } } }, onDismiss = { settings = false },
        startTab = settingsTab,
        voice = VoiceChoices(
            listen, graph.narrator.state.value?.takeIf { it.book == s.book.id }?.language ?: languageTag(s.book.language), voices,
            online = mods.any { it.running && it.voices && it.manifest.hosts.isNotEmpty() },
            onChange = { p -> scope.launch { graph.settings.updateListen { p } } },
            onPreview = { graph.narrator.preview(it) },
            onPhoneSettings = { openSpeechSettings(context) },
            onModels = { voiceModels = true },
        ),
        reflowText = if (s.canReflow) s.reflow else null,
        onReflowText = { on -> s.reflow = on; scope.launch { graph.library.setReflow(s.book.id, on) } },
        rightToLeft = s.rightToLeft,
        onRightToLeft = { rtl -> s.rightToLeft = rtl; scope.launch { graph.library.setRightToLeft(s.book.id, rtl) } },
        fonts = FontChoices(
            fonts, fontNote,
            onAdd = { fontNote = null; addFonts.launch(arrayOf("*/*")) },
            onRemove = { f ->
                scope.launch {
                    graph.fonts.remove(f.id)
                    graph.settings.updateReader { it.copy(type = it.type.copy(customFont = it.type.customFont.takeIf { id -> id != f.id })) }
                }
            },
        ),
    )
    if (voiceModels) VoicesDialog(graph) { voiceModels = false }
}

private sealed interface MarkDialog {
    data class New(val page: Int, val suggested: String) : MarkDialog
    data class Edit(val bookmark: BookmarkEntity, val page: Int) : MarkDialog
}

/** Draws the pages [l] opens at into [PageCache], as [Pages] will draw them, so that they show at once. */
private suspend fun warm(l: Laid, frame: Frame, density: Density, theme: ReaderTheme, tone: Boolean, trimMargins: Boolean, format: String) {
    val fixed = !l.mu.reflowable
    val trim = fixed && trimMargins && format !in naturalFormats
    val spreads = Spreads(l.pages, double = frame.twoUp, coverAlone = fixed)
    // side by side, both halves are the same size
    val f = if (frame.twoUp) frame.halves().first else frame
    val w = with(density) { f.width.dp.roundToPx() }
    val h = with(density) { f.height.dp.roundToPx() }
    for (p in spreads.pagesOf(spreads.sheetOf(l.start))) drawnPages.draw(l.mu, p, w, h, theme, tone, fixed, trim)
}

/** Draws page [index] for the reader: reflowable type in the theme's ink, or a fixed page fitted and toned. */
internal suspend fun renderPage(mu: MuBook, index: Int, widthPx: Int, heightPx: Int, theme: ReaderTheme, tone: Boolean, box: PageBox? = null): ImageBitmap =
    if (mu.reflowable) mu.renderInk(index, widthPx).asImageBitmap()
    else mu.renderFit(index, widthPx, heightPx, box, clean = true).let { if (tone) PageTones.apply(it, theme) else it.bitmap }.asImageBitmap()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pages(
    graph: AppGraph, s: Session, laid: Laid, prefs: ReaderPrefs, frame: Frame, tone: Boolean, chrome: Boolean,
    onChrome: (Boolean) -> Unit, onSettings: (tab: Int) -> Unit, onBrightness: (Float) -> Unit, onBrightnessDone: () -> Unit, onClose: () -> Unit,
) {
    val mu = laid.mu
    val id = s.book.id
    val theme = prefs.theme
    // the book translated (its passages aren't marked, nor read aloud: the original is)
    val shownAs = s.shownAs(mu)
    val translatedNow = shownAs != null
    // or its pages as they are, with the translation drawn over them
    val overChoice = s.translation?.takeIf { !mu.reflowable && s.drawsOver(it) }
    // read aloud in that translation, page by page
    val overTarget = overChoice?.target
    // two pages side by side when there is room; printed books and comics keep the cover on its own, so the pages that
    // face each other in print face each other here
    val spreads = Spreads(laid.pages, double = frame.twoUp, coverAlone = !mu.reflowable)
    val turner = rememberTurner(laid.start, laid.pages, spreads)
    LaunchedEffect(spreads) { turner.use(spreads) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var sheet by remember { mutableStateOf(false) }
    var markDialog by remember { mutableStateOf<MarkDialog?>(null) }

    var ribbon by remember { mutableStateOf(laid.ribbon) }
    var follows by remember { mutableStateOf(s.book.ribbonFollows) }
    var offerMove by remember { mutableStateOf(false) }
    var declinedAt by remember { mutableStateOf<Int?>(null) }

    val bookmarks by graph.library.bookmarks(id).collectAsStateWithLifecycle(emptyList())
    val markPages by produceState(emptyMap<Long, Int>(), bookmarks) {
        value = bookmarks.associate { b -> b.id to (ReadingPosition.parse(b.position)?.let { mu.pageOf(it) } ?: 0) }
    }

    // highlights, notes, the passage being selected and search hits
    val spots = remember { PageSpots() }
    val notes by graph.library.annotations(id).collectAsStateWithLifecycle(emptyList())
    val notePages by produceState(emptyMap<Long, Int>(), notes) {
        value = notes.associate { n -> n.id to (ReadingPosition.parse(n.position)?.let { mu.pageOf(it) } ?: (n.progress * laid.pages).toInt()) }
    }
    val ann = remember { Annotator(graph.library, s.book, mu, laid.pages, scope, snackbar, spots) }
    val density0 = LocalDensity.current
    ann.page = { turner.page }
    ann.shown = { turner.shown }
    ann.paged = prefs.turn.paged
    ann.theme = theme
    ann.haptic = LocalHapticFeedback.current
    ann.slackPx = with(density0) { 10.dp.toPx() }
    ann.translated = shownAs?.target
    LaunchedEffect(notes, notePages, overChoice) {
        if (translatedNow || overChoice != null) { ann.onPages = emptyMap(); return@LaunchedEffect }
        snapshotFlow { turner.page }.collectLatest { ann.onPages = ann.places.around(it, notes, notePages) }
    }
    LaunchedEffect(ann) {
        snapshotFlow { turner.page }.collectLatest { p ->
            ann.links = ((p - 1)..(p + 1)).filter { it in 0 until laid.pages }.associateWith { runCatching { mu.links(it) }.getOrDefault(emptyList()) }
        }
    }
    // a selection belongs to its page: turning or scrolling away puts it down
    LaunchedEffect(ann) { snapshotFlow { turner.page }.collect { if (ann.selected?.page !in turner.shown) ann.clear() } }
    BackHandler(ann.selected != null || ann.found != null) { ann.clear(); ann.found = null }
    val press = remember { Press(start = ann::pressAt, drag = ann::pressDrag, end = ann::pressEnd) }

    suspend fun save(page: Int) {
        val pos = mu.positionOf(page)
        s.anchor = pos
        // a part of the book reflowed by itself: how far through the PDF's pages, not through the part's
        val part = mu.origin?.takeIf { it.window != null }
        if (part != null) {
            val at = ribbon?.let { mu.originOf(it) } ?: pos.page
            graph.library.savePosition(id, pos.format(), Ribbon.progress(null, at, part.pdfPages), part.pdfPages)
        } else graph.library.savePosition(id, pos.format(), Ribbon.progress(ribbon, page, laid.pages), laid.pages)
    }
    suspend fun storeRibbon(page: Int?) {
        val pos = page?.let { mu.positionOf(it) }
        s.ribbon = pos
        graph.library.setRibbon(id, pos?.format())
    }
    fun placeRibbon(page: Int?) {
        ribbon = page
        offerMove = false
        scope.launch { storeRibbon(page); save(turner.page) }
    }
    // fixed pages zoom; filling the width or zoomed in, taps and keys read down the page before turning it
    val fixed = !mu.reflowable
    val trim = fixed && prefs.trimMargins && s.book.format !in naturalFormats
    val density = LocalDensity.current
    // (not with two pages on screen: turn the phone upright to look closer)
    val zoom = if (fixed && !frame.twoUp) remember { Zoom(scope) } else null
    if (zoom != null) with(density) {
        zoom.frame = IntSize(frame.width.dp.roundToPx(), frame.height.dp.roundToPx())
        zoom.origin = Offset(frame.left.dp.toPx(), frame.top.dp.toPx())
        zoom.fitWidth = prefs.fitWidth
    }
    LaunchedEffect(zoom, prefs.fitWidth, trim) {
        if (zoom == null) return@LaunchedEffect
        var prev = turner.page
        zoom.show(prev, fromBehind = false)
        snapshotFlow { turner.page }.collect { cur -> if (cur != zoom.page) zoom.show(cur, fromBehind = cur < prev); prev = cur }
    }

    // reading aloud: the voice's sentence and word are shown on the page, and the pages follow it
    val narrator = graph.narrator
    val listening by narrator.state.collectAsStateWithLifecycle()
    val listen by graph.settings.listen.collectAsStateWithLifecycle(ListenPrefs())
    val reflowedNow = s.canReflow && mu.reflowable
    // (read from the same pages as these: a PDF's own, its text reflowed, or the book translated)
    val here = listening?.takeIf { it.book == id && it.reflowed == reflowedNow && it.translated == shownAs && it.over == overTarget }
    val modelsWifiOnly by graph.settings.modelsWifiOnly.collectAsStateWithLifecycle(true)
    // the download of text recognition reading waits for, as it goes
    val fetchingPacks = here?.takeIf { it.fetching }?.needs?.missing.orEmpty()
    val fetchNote by remember(fetchingPacks) {
        if (fetchingPacks.isEmpty()) flowOf(null)
        else combine(fetchingPacks.map { graph.models.state(it) }) { fetchingNote(it.toList(), fetchingPacks) }
    }.collectAsStateWithLifecycle(null)
    // pages that are pictures of text (scans): selected, marked and searched by the text recognised on them, which
    // is recognised when a word on one is pressed, asking first for the book's language and the models if need be
    var scanLanguage by remember { mutableStateOf(knownLanguageTag(s.book.language)) }
    var askRecognise by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(mu) {
        mu.pictureText = { i -> graph.recognition.keptText(s.book, i, scanLanguage) }
        onDispose { mu.pictureText = null }
    }
    suspend fun recogniseNow(index: Int, language: String): PageText? {
        val page = runCatching { mu.flowPage(index) }.getOrNull() ?: return null
        val telling = scope.launch { snackbar.showSnackbar("Recognising the text of this page…", duration = SnackbarDuration.Indefinite) }
        return try {
            runCatching { graph.recognition.recognised(s.book, mu, page, language) }.getOrNull() ?: return null
            mu.forgetText(index)
            runCatching { mu.text(index) }.getOrNull()
        } finally {
            telling.cancel()
        }
    }
    ann.recognise = recognise@{ index ->
        val page = runCatching { mu.flowPage(index) }.getOrNull()
        if (page == null || !graph.recognition.scanned(page)) {
            snackbar.showSnackbar("There is no text to select on this page")
            return@recognise null
        }
        val language = scanLanguage
        if (language == null || graph.recognition.missing(language).isNotEmpty()) {
            askRecognise = index
            return@recognise null
        }
        recogniseNow(index, language)
    }
    fun recogniseAsked(index: Int, language: String) = scope.launch {
        scanLanguage = language
        if (knownLanguageTag(s.book.language) == null) runCatching { graph.library.setLanguage(id, language) }
        val missing = graph.recognition.missing(language)
        if (missing.isNotEmpty()) {
            for (p in missing) graph.models.download(p, modelsWifiOnly)
            launch { snackbar.showSnackbar("Downloading text recognition: this page's text is recognised once it is here") }
            graph.models.installedIds().first { graph.recognition.missing(language).isEmpty() }
        }
        if (recogniseNow(index, language) != null) snackbar.showSnackbar("Its text is recognised: press and hold a word to select it")
        else snackbar.showSnackbar("Its text couldn't be recognised")
    }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var askedNotify by rememberSaveable { mutableStateOf(false) }
    fun readAloud(page: Int, char: Int) {
        // the book translated is read in the language it was translated into: from the newest copy of it, shown first
        // (the voice reads that one), from the same place once it is laid out
        if (shownAs != null && here == null) {
            val newest = runCatching { graph.translations.writtenAt(s.book, shownAs) }.getOrNull()
            if (newest != null && newest != s.shownWritten) {
                s.readAloudOnReturn = true
                scope.launch { runCatching { s.showTranslated(graph.translations, shownAs, writing = true) } }
                return
            }
        }
        // the notification, with its buttons and the lock screen's, needs leave on Android 13 and later
        if (Build.VERSION.SDK_INT >= 33 && !askedNotify &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askedNotify = true
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // (pages with the translation drawn over them are read in it, each from its start: their letters aren't the original's)
        val from = if (overTarget != null) 0 else char
        if (here != null) narrator.readFrom(page, from)
        else narrator.start(s.book, reflowedNow, if (mu.reflowable) laid.layout else null, Mark(page, from), shownAs, overTarget)
    }
    ann.onReadAloud = ::readAloud
    // laid out anew (another type size, or reflowed): the voice's copy of the book follows, and carries on where it was
    LaunchedEffect(laid) {
        if (s.readAloudOnReturn) { s.readAloudOnReturn = false; readAloud(turner.page, 0); return@LaunchedEffect }
        val l = narrator.state.value?.takeIf { it.book == id } ?: return@LaunchedEffect
        // shown otherwise (reflowed, translated, or as it is again): the voice reads that, from here
        if (l.reflowed != reflowedNow || l.translated != shownAs || l.over != overTarget) {
            narrator.start(s.book, reflowedNow, if (mu.reflowable) laid.layout else null, Mark(turner.page, 0), shownAs, overTarget)
        } else if (mu.reflowable) narrator.relayout(id, laid.layout)
    }
    // pages turned by hand: the voice doesn't turn them back for a while
    var turnedAt by remember { mutableLongStateOf(0L) }
    var following by remember { mutableStateOf(false) }
    // pages turned (or jumped to) by hand while listening: the voice goes there, once they have settled
    var handTurns by remember { mutableIntStateOf(0) }
    LaunchedEffect(handTurns) {
        if (handTurns == 0) return@LaunchedEffect
        delay(TURN_SETTLE_MS)
        turner.list?.let { l -> snapshotFlow { l.isScrollInProgress }.first { !it } }
        val l = narrator.state.value?.takeIf { it.book == id && it.reflowed == reflowedNow && it.translated == shownAs && it.over == overTarget } ?: return@LaunchedEffect
        // the voice's sentence on show (the voice turned to it, or it goes on over the page): it reads on
        val onShow = turner.list?.layoutInfo?.visibleItemsInfo?.map { it.index } ?: turner.shown
        val voiceOn = l.sentence.keys + listOfNotNull(l.page, l.utterance?.end?.page)
        if (voiceOn.any { it in onShow }) return@LaunchedEffect
        narrator.readFrom(turner.page, 0)
    }

    // jumps (not page turns) are remembered, to go back to where the reader was, like a browser
    val history = remember { History() }
    var historyVersion by remember { mutableIntStateOf(0) }
    var landed by remember { mutableStateOf<Int?>(null) }
    var goTo by remember { mutableStateOf(false) }
    // time spent reading, counted between page turns and kept day by day
    val clock = remember { ReadingClock() }
    val days by graph.library.readingDays(id).collectAsStateWithLifecycle(emptyList())
    var stats by remember { mutableStateOf(false) }
    var makeAudiobook by remember { mutableStateOf(false) }
    var audiobooks by remember { mutableStateOf(false) }
    fun flush() {
        val (ms, pages) = clock.take()
        if (ms > 0 || pages > 0) graph.scope.launch { graph.library.addReading(id, LocalDate.now().toEpochDay(), ms, pages) }
    }
    LifecycleStartEffect(clock) {
        clock.resume(SystemClock.elapsedRealtime())
        onStopOrDispose { clock.pause(SystemClock.elapsedRealtime()); flush() }
    }

    // translating: the book (in the background, from the page being read on), and passages selected
    val translations = graph.translations
    val canTranslate = remember { translations.canTranslate(s.book) }
    var translateAsked by remember { mutableStateOf(false) }
    var translateTo by remember { mutableStateOf<String?>(null) }
    val jobs by translations.jobs.collectAsStateWithLifecycle()
    val job = jobs[id]
    val copies by translations.copies.collectAsStateWithLifecycle()
    var selectionTranslated by remember { mutableStateOf<Translated?>(null) }
    var original by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var lookingUp by remember { mutableStateOf(false) }
    // a job that failed says so, once
    LaunchedEffect(job?.problem) {
        val problem = job?.problem ?: return@LaunchedEffect
        if (s.told == problem) return@LaunchedEffect
        s.told = problem
        snackbar.showSnackbar(problem)
    }
    fun translateSelection(text: String, from: String, to: String) {
        selectionTranslated = Translated.Working(text, from, to)
        scope.launch {
            val r = translations.translateText(text, from, to)
            if ((selectionTranslated as? Translated.Working)?.text == text) selectionTranslated = Translated.Done(text, from, to, r)
        }
    }
    fun otherApp(text: String) {
        if (!Sharing.translate(context, text)) scope.launch { snackbar.showSnackbar("No translation app is installed") }
    }
    // a passage is translated here, into the language books are translated into, when there are models for it
    ann.onTranslate = { text ->
        val to = translations.suggestedTarget(s.book)
        val from = translations.detect(text) ?: knownLanguageTag(s.book.language)
        when {
            from == null || Translations.sameLanguage(from, to) -> otherApp(text)
            // Gemini, with the reader's key, translates any language (the models here what it doesn't)
            translations.geminiTranslates -> translateSelection(text, from, to)
            translations.packs(from, to) == null -> otherApp(text)
            else -> translations.missing(from, to).let { missing ->
                if (missing.isEmpty()) translateSelection(text, from, to) else selectionTranslated = Translated.Needs(text, from, to, missing)
            }
        }
    }
    fun downloadThenTranslate(n: Translated.Needs) {
        for (p in n.missing) graph.models.download(p, modelsWifiOnly)
        selectionTranslated = Translated.Working(n.text, n.from, n.to)
        scope.launch {
            val states = combine(n.missing.map { graph.models.state(it) }) { it.toList() }
                .first { all -> all.all { it is VoiceModels.State.Ready } || all.any { it is VoiceModels.State.Failed } }
            if ((selectionTranslated as? Translated.Working)?.text != n.text) return@launch
            if (states.all { it is VoiceModels.State.Ready }) translateSelection(n.text, n.from, n.to)
            else selectionTranslated = Translated.Done(n.text, n.from, n.to, null)
        }
    }
    // a passage of the translated book: what it was
    ann.onOriginal = { text ->
        val target = shownAs?.target
        if (target != null) {
            original = text to null
            lookingUp = true
            scope.launch {
                val found = runCatching { translations.original(s.book, target, text) }.getOrNull()
                if (original?.first == text) { original = text to found; lookingUp = false }
            }
        }
    }

    // pages with the translation drawn over them (PDFs, scans and comics shown as pages): each page translated as it is
    // shown, and the next ones ahead; what a page couldn't have yet (models, its text recognised) is tried again once
    // there is more to go on
    val overPages = remember(overChoice, mu) { mutableStateMapOf<Int, PageTranslations.Page>() }
    val overDrawn = remember(overChoice, mu) { mutableStateMapOf<Int, OverPage>() }
    var overWorking by remember { mutableStateOf<Int?>(null) }
    val installedNow by remember { graph.models.installedIds() }.collectAsStateWithLifecycle(emptySet())
    LaunchedEffect(overChoice, mu, installedNow, scanLanguage) {
        val choice = overChoice ?: return@LaunchedEffect
        overPages.clear()
        // (the type of paragraphs whose own isn't known, recognised on pictures: serifs for books, not for comics)
        val serif = s.book.format !in naturalFormats
        snapshotFlow { turner.shown to turner.page }.collectLatest { (shown, page) ->
            val wanted = (shown + ((page + 1)..(page + PAGES_AHEAD))).distinct().filter { it in 0 until laid.pages }
            try {
                for (i in wanted) {
                    if (overPages[i] != null) continue
                    if (i in shown) overWorking = i
                    val p = try {
                        graph.pageTranslations.page(s.book, mu, i, choice.target, scanLanguage)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w("Reader", "page ${i + 1} wasn't translated", e)
                        null
                    } finally {
                        overWorking = null
                    }
                    if (p == null) continue
                    overPages[i] = p
                    if (p is PageTranslations.Page.Ready && overDrawn[i]?.blocks !== p.blocks) {
                        overDrawn[i] = OverPage(p.blocks, choice.target, serif, p.dx, p.dy)
                    }
                    // the pages ahead wait for whatever this one needs
                    if (p !is PageTranslations.Page.Ready) break
                }
            } finally {
                overWorking = null
            }
        }
    }
    // the translation drawn over the pages, or no longer, while the voice reads the book: it reads on as they are shown,
    // from the page it is on
    LaunchedEffect(overTarget) {
        val l = narrator.state.value?.takeIf { it.book == id && it.reflowed == reflowedNow && it.translated == shownAs } ?: return@LaunchedEffect
        if (l.over != overTarget) {
            narrator.start(s.book, reflowedNow, if (mu.reflowable) laid.layout else null, Mark(l.page ?: turner.page, 0), shownAs, overTarget)
        }
    }
    // a translated paragraph pressed: what it was
    ann.pressOver = if (overChoice == null) null else ({ index, x, y ->
        val d = overDrawn[index]
        val hit = d?.blocks?.firstOrNull { it.block.covers(x - d.dx, y - d.dy, slack = 2f) }
        if (hit != null) original = hit.translation to hit.block.text
        hit != null
    })
    // the book's pictures enhanced as it is read (its own pages only), drawn in place of the originals
    val enhancer = remember(s.enhance, s.enhanceEpoch, mu) {
        s.enhance?.takeIf { !mu.reflowable && mu === s.original }?.let { graph.enhancement.open(s.book, mu, it) }
    }
    // the book's own pages cleaned up as they are drawn
    LaunchedEffect(s.clean) { s.original.cleaned = s.clean }
    DisposableEffect(enhancer) {
        if (enhancer != null) mu.swaps = enhancer
        val job = enhancer?.start(scope)
        onDispose {
            job?.cancel()
            if (enhancer != null) {
                if (mu.swaps === enhancer) mu.swaps = null
                graph.scope.launch { runCatching { enhancer.close() } }
            }
        }
    }
    LaunchedEffect(enhancer) {
        val e = enhancer ?: return@LaunchedEffect
        snapshotFlow { turner.shown to turner.page }.collect { (shown, page) -> e.follow(shown, page, laid.pages) }
    }
    LaunchedEffect(enhancer) {
        val e = enhancer ?: return@LaunchedEffect
        e.problem.filterNotNull().collect { snackbar.showSnackbar(it); e.told() }
    }
    val enhancing by remember(enhancer) { enhancer?.working ?: flowOf(null) }.collectAsState(null)
    var enhanceAsked by remember { mutableStateOf(false) }
    var compareAsked by remember { mutableStateOf<Int?>(null) }

    // what the page on show is waiting for, said over it: the models downloading, or its text to be recognised
    val overHere = if (overChoice == null) null else overPages[turner.page]
    val overPacks = when (overHere) {
        is PageTranslations.Page.Needs -> overHere.missing
        is PageTranslations.Page.Picture -> overHere.missing
        else -> emptyList()
    }
    val overFetching by remember(overPacks) {
        if (overPacks.isEmpty()) flowOf(null)
        else combine(overPacks.map { graph.models.state(it) }) {
            fetchingNote(it.toList(), overPacks, if (overHere is PageTranslations.Page.Picture) "text recognition" else "the translation")
        }
    }.collectAsStateWithLifecycle(null)
    fun overRecognise(language: String) = scope.launch {
        scanLanguage = language
        if (knownLanguageTag(s.book.language) == null) runCatching { graph.library.setLanguage(id, language) }
        for (p in graph.recognition.missing(language)) graph.models.download(p, modelsWifiOnly)
    }

    // pages turning, or the book scrolling, by themselves
    var auto by remember { mutableStateOf(false) }
    var autoPaused by remember { mutableStateOf(false) }
    val autoProgress = remember { Animatable(0f) }

    fun go(page: Int) {
        val from = turner.page
        if (page != from) {
            history.jumped(from, page)
            landed = page
            historyVersion++
        }
        turner.jump(page)
    }
    fun back() {
        val to = history.back(turner.page) ?: return
        landed = null
        historyVersion++
        turner.jump(to)
    }
    fun forward() {
        val to = history.forward(turner.page) ?: return
        landed = to
        historyVersion++
        turner.jump(to)
    }
    // a footnote's mark linking to its note (a blue number): the note is shown here, rather than going to it
    var linkedNote by remember { mutableStateOf<ShownNote?>(null) }
    ann.onLink = { index, link ->
        val to = link.page
        if (to != null) scope.launch { linkedNote = noteLinkedFrom(mu, index, link, to) ?: run { go(to); null } }
        else if (link.uri != null) runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { scope.launch { snackbar.showSnackbar("No app can open ${link.uri}") } }
    }
    linkedNote?.let { n ->
        AlertDialog(
            onDismissRequest = { linkedNote = null },
            confirmButton = { TextButton({ linkedNote = null }) { Text("Close") } },
            dismissButton = { TextButton({ linkedNote = null; go(n.page) }) { Text("Go to the note") } },
            title = { Text("Note ${n.mark}") },
            text = { Text(n.text, Modifier.verticalScroll(rememberScrollState())) },
        )
    }
    fun turn(by: Int) {
        val z = zoom
        if (z != null && prefs.turn.paged && z.canStep(by)) { z.step(by); clock.read(SystemClock.elapsedRealtime(), page = false) }
        else turner.go(by)
    }

    // a newer translation waits while something is open over the page
    SideEffect {
        s.hold = ann.busy || ann.selecting || sheet || markDialog != null || goTo || stats || translateAsked || original != null ||
            selectionTranslated != null || linkedNote != null
    }

    PageKeys(enabled = !chrome && !sheet && markDialog == null && !ann.busy && !goTo, volumeKeys = prefs.volumeKeys, onForward = { turn(1) }, onBack = { turn(-1) })

    // remember where we are, and carry the ribbon along while reading on from it
    LaunchedEffect(turner) {
        var prev = turner.page
        var streak = 0
        snapshotFlow { turner.page }.collect { cur ->
            if (cur == prev) return@collect
            // one sheet on: one page, or two side by side, read through
            val on = turner.spreads.sheetOf(cur) - turner.spreads.sheetOf(prev) == 1 && cur > prev
            streak = if (on) streak + 1 else 0
            val r = ribbon
            if (r != null && follows) {
                val moved = Ribbon.follow(r, prev, cur)
                if (moved != r) { ribbon = moved; storeRibbon(moved) }
            }
            val now = ribbon
            offerMove = now != null && now != declinedAt && Ribbon.offerMove(now, cur, streak)
            clock.read(SystemClock.elapsedRealtime(), if (on) cur - prev else 0)
            flush()
            prev = cur
            if (!following) { turnedAt = SystemClock.elapsedRealtime(); handTurns++ }
            save(cur)
            s.turns++
        }
    }

    val current = turner.page
    val chapter = laid.toc.lastOrNull { it.page in 0..current }?.title
    val chapterEnd = laid.toc.firstOrNull { it.page > current }?.page
    val pace = remember(days) { ReadingPace.perPage(days.sumOf { it.millis }, days.sumOf { it.pages }) }
    val chapterLeft = if (chapterEnd != null || laid.toc.isNotEmpty()) (chapterEnd ?: laid.pages) - current - 1 else null
    // just after a jump, a way straight back (the system's back button too), until reading carries on from there
    val backTo = historyVersion.let { history.backTo } // read through the version, so a jump redraws this

    // turning by itself: wait out the page (a page turned by hand starts the wait again), then turn or read on down it
    LaunchedEffect(auto, autoPaused, prefs.autoSeconds, prefs.turn.paged, current) {
        if (!auto || autoPaused || !prefs.turn.paged) return@LaunchedEffect
        while (true) {
            autoProgress.snapTo(0f)
            autoProgress.animateTo(1f, tween(prefs.autoSeconds * 1000, easing = LinearEasing))
            val stepping = zoom?.canStep(1) == true
            if (!stepping && turner.atEnd) { auto = false; break }
            turn(1)
            if (!stepping) awaitCancellation() // the new page starts this over
        }
    }
    // scrolling by itself, a little every frame; a finger on the page wins
    LaunchedEffect(auto, autoPaused, prefs.autoSpeed, prefs.turn.paged) {
        if (!auto || autoPaused || prefs.turn.paged) return@LaunchedEffect
        val perSecond = prefs.autoSpeed * density.density
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val list = turner.list ?: continue
            if (!list.canScrollForward) { auto = false; break }
            if (!list.isScrollInProgress) list.dispatchRawDelta(perSecond * (now - last) / 1e9f)
            last = now
        }
    }
    // the voice going on to another page (or down a scrolled one): the pages go with it
    LaunchedEffect(here?.utterance, here?.page, listen.follow) {
        val l = here ?: return@LaunchedEffect
        val p = l.page ?: return@LaunchedEffect
        if (!listen.follow || !l.playing || ann.selected != null || chrome) return@LaunchedEffect
        if (SystemClock.elapsedRealtime() - turnedAt < FOLLOW_AFTER_TURN_MS) return@LaunchedEffect
        // a note that a mark links to, at the end of the chapter or the book: heard where it is cited, without going there
        if (l.utterance?.part == Part.NOTE && abs(p - turner.page) > 1) return@LaunchedEffect
        following = true
        try {
            val list = turner.list
            if (list == null) {
                if (p in turner.shown) return@LaunchedEffect
                // the next page turns as by hand; further, it is shown at once
                if (turner.spreads.sheetOf(p) == turner.spreads.sheetOf(turner.page) + 1) turner.go(1) else turner.jump(p)
                delay(700)
                return@LaunchedEffect
            }
            // scrolled: keep the sentence in view, a third of the way down
            val r = l.sentence[p]
            val top = r?.firstOrNull()?.let { spots.toWindow(p, it[0], it[1]) }
            val bottom = r?.lastOrNull()?.let { spots.toWindow(p, it[2], it[3]) }
            val areaTop = ann.overlay.toWindow(Offset.Zero)?.y
            val height = ann.overlay.height
            if (top == null || bottom == null || areaTop == null || height == null) { turner.jump(p); delay(300); return@LaunchedEffect }
            if (top.y < areaTop + height * 0.04f || bottom.y > areaTop + height * 0.86f) list.animateScrollBy(top.y - (areaTop + height * 0.3f))
        } finally {
            following = false
        }
    }

    val justJumped = landed != null && backTo != null && abs(current - landed!!) <= 2
    BackHandler(justJumped && ann.selected == null && ann.found == null) { back() }
    val marksHere = bookmarks.filter { markPages[it.id] == current }
    val paper = if (!theme.textured) null else rememberArt("paper" to theme to frame) {
        Art.paper(with(density) { (frame.width + frame.left * 2).dp.roundToPx() }, with(density) { (frame.height + frame.top + 40).dp.roundToPx() }, theme.paper)
    }.value
    val currentChrome by rememberUpdatedState(chrome)

    // reading aloud's bar: put away by its button, and by itself a while after it was last touched while all goes
    // well; back when reading starts or stops, when there is something to say, or on a tap of the page
    var listenShown by remember { mutableStateOf(true) }
    var listenTouched by remember { mutableLongStateOf(0L) }
    fun showListen() { listenShown = true; listenTouched = SystemClock.uptimeMillis() }
    val readingHere = here != null
    LaunchedEffect(readingHere, here?.playing) { if (readingHere) showListen() }
    val speaks = here != null && here.playing && here.problem == null && here.needs == null && !here.fetching &&
        here.recognising == null && here.utterance != null
    LaunchedEffect(listenShown, listenTouched, speaks) {
        if (listenShown && speaks) { delay(LISTEN_BAR_MS); listenShown = false }
    }
    LaunchedEffect(here?.problem, here?.needs) { if (here?.problem != null || here?.needs != null) showListen() }

    val tapLayout by rememberUpdatedState(prefs.tapLayout)
    val onTap: (Offset, IntSize) -> Unit = { o, sz ->
        if (currentChrome) { onChrome(false); if (here != null) showListen() }
        else if (ann.tap(o)) Unit
        else if (auto) autoPaused = !autoPaused // a tap pauses turning by itself, another carries on
        else when (tapLayout.action(o.x, o.y, sz.width.toFloat(), sz.height.toFloat())) {
            TapAction.BACK -> turn(-1)
            TapAction.FORWARD -> turn(1)
            // while reading aloud with its bar put away, the first tap brings the bar back, the next the controls
            TapAction.MENU -> if (here != null && !listenShown) showListen() else onChrome(true)
        }
    }
    val drawPaper = Modifier.drawBehind {
        val p = paper
        if (p != null) drawImage(p, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
        else drawRect(Color(theme.paper))
    }
    val marks: @Composable BoxScope.(Int) -> Unit = { index ->
        if (markPages.values.any { it == index }) BookmarkOnPage(Modifier.align(Alignment.TopStart).padding(start = 22.dp))
        if (ribbon == index) RibbonOnPage(Modifier.align(Alignment.TopEnd).padding(end = 26.dp))
    }

    // a book read right to left turns mirrored: the whole surface is flipped, and each page flipped back
    val rtl = s.rightToLeft
    val mirror = if (rtl) Modifier.graphicsLayer { scaleX = -1f } else Modifier
    Box(Modifier.fillMaxSize().then(ann.overlay.modifier)) {
        if (prefs.turn.paged) PageTurner(
            turner, prefs.turn, Color(theme.paper),
            Modifier.fillMaxSize().then(mirror).then(ann.surface.modifier)
                .turnGestures(turner, onTap, onEdge = onBrightness, onEdgeDone = onBrightnessDone, zoom = zoom, mirrored = rtl, press = press),
        ) { sheet ->
            @Composable
            fun BoxScope.onePage(index: Int, f: Frame, align: Float) {
                val placed = marksOn(mu, index, ann.onPages[index], ann.selected, ann.found, here?.sentence?.get(index), here?.word?.get(index))
                if (fixed) FixedPage(mu, index, f.left, f.top, f.width, f.height, theme, tone, trim, zoom, placed, spots, align, overDrawn[index])
                else PageImage(mu, index, f, theme, tone, placed, spots)
                marks(index)
            }
            if (!frame.twoUp) Box(Modifier.fillMaxSize().then(mirror).then(drawPaper)) { onePage(turner.spreads.firstPage(sheet), frame, 0f) }
            else Box(Modifier.fillMaxSize().then(drawPaper)) {
                val (left, right) = frame.halves()
                val (first, second) = turner.spreads.sides(sheet)
                TwoPages(first, second, rtl, Color(theme.ink), theme.dark) { index, onLeft ->
                    // each page against the spine
                    onePage(index, if (onLeft) left else right, if (onLeft) 1f else -1f)
                }
            }
        }
        else ScrollPages(
            turner, mu, frame, theme, tone, trim,
            Modifier.fillMaxSize().then(drawPaper).then(ann.surface.modifier).pointerInput(Unit) {
                detectTapGestures(onLongPress = { press.start(it); press.end() }) { onTap(it, size) }
            },
            spots, onScroll = { if (!ann.selecting) ann.clear(); if (!following) turnedAt = SystemClock.elapsedRealtime() },
            placed = { index -> marksOn(mu, index, ann.onPages[index], ann.selected, ann.found, here?.sentence?.get(index), here?.word?.get(index)) },
            overlay = marks,
            over = { overDrawn[it] },
        )

        SelectionLayer(ann)

        if (prefs.statusBar) StatusLine(
            Color(theme.ink), chapter, current, laid.pages,
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .padding(start = max(frame.left, 16f).dp, end = max(frame.left, 16f).dp, bottom = (frame.bottomInset + 8f).dp),
            left = if (pace == null || chapterLeft == null) null else ReadingPace.words(ReadingPace.left(chapterLeft, pace)),
        )

        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            ReaderTopBar(
                s.book.title, marksHere.isNotEmpty(), onClose, onContents = { sheet = true }, onSettings = { onSettings(0) },
                onSearch = { ann.searching = "" },
                onStats = { stats = true },
                onAudiobook = { makeAudiobook = true },
                autoLabel = if (prefs.turn.paged) "Turn pages by themselves" else "Scroll by itself",
                reflowText = if (s.canReflow && !translatedNow) s.reflow else null,
                onTranslate = if (canTranslate) ({ onChrome(false); translateAsked = true }) else null,
                onEnhance = if (!mu.reflowable && mu === s.original) ({ onChrome(false); enhanceAsked = true }) else null,
                onReflowText = { on -> s.reflow = on; scope.launch { graph.library.setReflow(id, on) } },
                onAuto = { auto = true; autoPaused = false; onChrome(false) },
                onBookmark = {
                    markDialog = marksHere.firstOrNull()?.let { MarkDialog.Edit(it, current) }
                        ?: MarkDialog.New(current, chapter ?: "Page ${current + 1}")
                },
                onCover = {
                    scope.launch {
                        val page = turner.page
                        val ok = runCatching { graph.library.usePageAsCover(id, page, mu.positionOf(page)) }.isSuccess
                        snackbar.showSnackbar(if (ok) "This page is now the cover" else "Couldn't make a cover from this page")
                    }
                },
            )
        }

        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            ReaderBottomBar(
                laid.pages, current, chapter, ribbon, markPages.values.toSet(), follows,
                onSeek = { go(it) }, onMoveRibbon = { placeRibbon(it) }, onPlaceRibbon = { placeRibbon(current) },
                onRemoveRibbon = { placeRibbon(null) },
                onFollows = { f -> follows = f; scope.launch { graph.library.setRibbonFollows(id, f) } },
                preview = { PagePreview(mu, it, theme, tone) },
                thumbs = if (!fixed) null else ({ ThumbStrip(laid.pages, current, rtl, onGo = { go(it) }) { PagePreview(mu, it, theme, tone) } }),
                onGoTo = { goTo = true },
                onReadAloud = { onChrome(false); if (here != null) narrator.stop() else readAloud(turner.page, 0) },
                readingAloud = here != null,
                backTo = backTo, forwardTo = historyVersion.let { history.forwardTo }, onBack = { back() }, onForward = { forward() },
            )
        }

        AnimatedVisibility(auto && !chrome, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 36.dp),
            enter = fadeIn(), exit = fadeOut()) {
            val scrolling = !prefs.turn.paged
            fun speed(faster: Boolean) = scope.launch {
                graph.settings.updateReader {
                    if (scrolling) it.copy(autoSpeed = autoStep(it.autoSpeed, true, faster))
                    else it.copy(autoSeconds = autoStep(it.autoSeconds, false, faster))
                }
            }
            AutoBar(
                scrolling, autoPaused, if (scrolling) prefs.autoSpeed else prefs.autoSeconds, progress = { autoProgress.value },
                onPause = { autoPaused = !autoPaused }, onSlower = { speed(false) }, onFaster = { speed(true) }, onStop = { auto = false },
            )
        }

        // reading aloud: its bar, while the controls are away
        AnimatedVisibility(here != null && listenShown && !chrome && !auto,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 34.dp),
            enter = fadeIn(), exit = fadeOut()) {
            val l = here ?: return@AnimatedVisibility
            fun touched() { listenTouched = SystemClock.uptimeMillis() }
            ListenBar(
                l, listen.speed,
                onToggle = { touched(); turnedAt = 0L; narrator.toggle() }, onSkip = { touched(); turnedAt = 0L; narrator.skip(it) },
                onSpeed = { v -> touched(); scope.launch { graph.settings.updateListen { it.copy(speed = v) } } },
                onSleep = { touched(); narrator.sleepAfter(it) }, onSleepChapter = { touched(); narrator.sleepAtChapterEnd() },
                onVoice = { onSettings(2) }, onHide = { listenShown = false },
                // any touch on the bar (a menu opening too) keeps it out a while longer
                modifier = Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); touched() } }
                },
                fetching = fetchNote,
            )
        }

        // a picture of text pressed to select a word on it: the same questions
        askRecognise?.let { index ->
            RecognitionDialog(
                scanLanguage, s.book.language, modelsWifiOnly, graph.recognition::missing,
                onRead = { askRecognise = null; if (overChoice != null) overRecognise(it) else recogniseAsked(index, it) },
                onNotNow = { askRecognise = null },
            )
        }

        // a page that is a picture of text: which language the book is in, and the download that recognises its text
        val needs = here?.needs
        if (needs != null && !here.fetching) {
            RecognitionDialog(
                needs.language, s.book.language, modelsWifiOnly, graph.recognition::missing,
                onRead = { narrator.recognise(it, modelsWifiOnly) }, onNotNow = { narrator.notNow() },
            )
        }

        // the book being translated: how far it has got; or, with the translation drawn over the pages, what the page
        // on show is waiting for
        val working = job?.takeIf { it.running }
        val chipAt = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 6.dp, start = 16.dp, end = 16.dp)
        if (working != null && !chrome) TranslatingChip(working, onClick = { translateAsked = true }, chipAt)
        else if (overChoice != null && !chrome) {
            val fetching = overFetching
            when {
                fetching != null -> PageChip(fetching, working = true, onClick = null, chipAt)
                overHere is PageTranslations.Page.Picture -> PageChip(
                    "This page is a picture of text: tap to have it read", working = false, onClick = { askRecognise = turner.page }, chipAt,
                )
                overHere is PageTranslations.Page.Needs -> PageChip(
                    "Translating it needs ${overHere.missing.joinToString(" and ") { it.name }} (${size(overHere.missing.sumOf { it.size })}): tap to download",
                    working = false, onClick = { overHere.missing.forEach { graph.models.download(it, modelsWifiOnly) } }, chipAt,
                )
                overWorking == turner.page -> PageChip("Translating this page…", working = true, onClick = { translateAsked = true }, chipAt)
            }
        }

        val enhancingHere = enhancing?.takeIf { it.page in turner.shown }
        if (enhancingHere != null && !chrome) EnhancingChip(
            enhancingHere.done, onClick = { enhanceAsked = true },
            Modifier.align(Alignment.TopCenter).statusBarsPadding()
                .padding(top = if (working != null || overChoice != null) 46.dp else 6.dp, start = 16.dp, end = 16.dp),
        )

        AnimatedVisibility(justJumped && !chrome && here == null, Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, bottom = 40.dp),
            enter = fadeIn(), exit = fadeOut()) {
            BackChip(backTo ?: 0, onBack = { back() })
        }

        // reading on somewhere ahead of the ribbon: offer to bring it along
        val r = ribbon
        AnimatedVisibility(offerMove && !chrome && r != null, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 40.dp),
            enter = fadeIn(), exit = fadeOut()) {
            MoveRibbonOffer(r ?: 0, onMove = { placeRibbon(turner.page) }, onDismiss = { offerMove = false; declinedAt = r })
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 150.dp))
    }

    if (sheet) ContentsSheet(
        laid.toc, bookmarks, markPages, ribbon, current,
        onGo = { sheet = false; onChrome(false); go(it) },
        onEdit = { b -> markDialog = MarkDialog.Edit(b, markPages[b.id] ?: 0) },
        onDismiss = { sheet = false },
        notes = notes, notePages = notePages,
        onOpenNote = { n -> ann.open = n },
        onExport = { ann.export(context, notes, notePages, laid.toc) },
    )
    AnnotationSheets(ann, mu, laid.pages, onGo = { onChrome(false); go(it) })
    if (enhanceAsked) {
        var runsOn by remember { mutableStateOf<String?>(null) }
        var unavailable by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { val r = graph.enhancement.runsOn(); if (r == null) unavailable = true else runsOn = r }
        var forgotten by remember { mutableIntStateOf(0) }
        val stored by produceState(0L, forgotten, enhancing) { value = graph.enhancement.size(s.book) }
        val pageLooks by mu.looks.collectAsState()
        val canCompare by produceState(false, enhancer, turner.page, pageLooks.of(turner.page), s.clean) {
            value = s.clean || enhancer?.on(turner.page)?.pictures?.isNotEmpty() == true
        }
        var copyModel by remember { mutableStateOf(s.enhance ?: Upscaler.Kind.FAITHFUL) }
        // a copy of the book with all its pictures enhanced: what it is, and how large with the model chosen
        val copyKind by produceState<CopyPlan.Kind?>(null, mu) { value = graph.enhancement.copyKind(s.book, mu) }
        val copyPlace by produceState("Downloads") { value = withContext(Dispatchers.IO) { graph.audiobooks.place.name() } }
        val estimate by produceState<Long?>(null, copyModel, copyKind, forgotten) {
            value = null
            if (copyKind != null) value = runCatching { graph.enhancement.estimate(s.book, mu, copyModel) }.getOrNull()
        }
        val enhancedCopies by graph.enhancement.copies.collectAsStateWithLifecycle()
        EnhanceDialog(
            EnhanceState(
                s.enhance, runsOn, unavailable, canCompare, stored, copyKind, copyPlace, estimate, enhancedCopies[id], s.clean, copyModel,
            ),
            onChoose = { k -> s.enhance = k; graph.enhancement.choose(id, k); if (k != null) copyModel = k },
            onClean = { on -> s.clean = on; graph.enhancement.setCleans(id, on) },
            onCopyModel = { copyModel = it },
            onCompare = { enhanceAsked = false; compareAsked = turner.page },
            onForget = { scope.launch { graph.enhancement.forget(s.book); forgotten++; s.enhanceEpoch++ } },
            onDismiss = { enhanceAsked = false; graph.enhancement.forgetCopy(id) },
            onSaveCopy = { val c = copyKind; if (c != null) graph.enhancement.saveCopy(s.book, copyModel, c) },
            onStopCopy = { graph.enhancement.stopCopy(id) },
        )
    }
    compareAsked?.let { index ->
        val e = enhancer
        CompareDialog(load = { w, h -> comparePictures(mu, e, index, w, h) }, onDismiss = { compareAsked = null })
    }
    if (translateAsked) {
        val target = translateTo ?: s.translation?.target ?: translations.suggestedTarget(s.book)
        val from = knownLanguageTag(s.book.language)
        val installed by remember { graph.models.installedIds() }.collectAsStateWithLifecycle(emptySet())
        val missing = remember(target, from, installed) { if (from == null) emptyList() else translations.packs(from, target)?.filterNot(graph.models::installed) }
        // a copy is of the book as it is shown, in the language it is shown in
        val shown = s.translation?.takeIf { it.target == target }
        val copyPlace by produceState("Downloads") { value = withContext(Dispatchers.IO) { graph.audiobooks.place.name() } }
        // Gemini, with the reader's key, when they gave one: it translates first
        val gemini by graph.gemini.state.collectAsStateWithLifecycle()
        val geminiName = gemini.takeIf { it.active }?.let { g -> g.models.firstOrNull { it.id == g.model }?.name ?: g.model }
        var glossaryOpen by remember { mutableStateOf(false) }
        var glossarySaved by remember { mutableIntStateOf(0) }
        val glossary = remember(target, glossarySaved, geminiName) { if (geminiName == null) 0 else translations.glossary(s.book, target).size }
        TranslateDialog(
            TranslateState(
                from, remember { translations.targets() }, target, s.translation, missing, modelsWifiOnly, job,
                overPages = !mu.reflowable && translations.overPages(s.book), flowing = translations.flowing(s.book),
                copyFormat = shown?.let { translations.copyFormat(s.book, s.drawsOver(it)) }, copyPlace = copyPlace, copy = copies[id],
                gemini = geminiName, glossary = glossary, geminiProblem = if (geminiName == null) null else translations.geminiProblem(),
            ),
            onTarget = { translateTo = it },
            onShow = { layout ->
                translateAsked = false
                translateTo = null
                if (layout == null) {
                    s.translation = null
                    translations.choose(id, null)
                } else {
                    val choice = Translations.Choice(target, layout)
                    translations.choose(id, choice)
                    s.translation = choice
                    // drawn over the pages as they are shown, which only needs the models; or translated from the page
                    // being read on, unless it is all translated already
                    if (s.drawsOver(choice)) { if (!translations.geminiTranslates) missing?.forEach { graph.models.download(it, modelsWifiOnly) } }
                    else if (!translations.finished(s.book, target)) scope.launch {
                        translations.start(s.book, target, mu.positionOf(turner.page), modelsWifiOnly)
                    }
                }
            },
            onStop = { translations.stop(id) },
            onDismiss = { translateAsked = false; translateTo = null; translations.forgetCopy(id) },
            onSaveCopy = { shown?.let { translations.saveCopy(s.book, it, s.drawsOver(it), scanLanguage, modelsWifiOnly) } },
            onStopCopy = { translations.stopCopy(id) },
            onGlossary = { glossaryOpen = true },
        )
        if (glossaryOpen) GlossaryDialog(
            target, remember(target) { translations.glossary(s.book, target) },
            onSuggest = { translations.suggestTerms(s.book, target) },
            onSave = { terms ->
                glossaryOpen = false
                translations.setGlossary(s.book, target, terms)
                glossarySaved++
                // a book shown in this language as flowing text is translated again where the terms changed
                val now = s.translation
                if (now != null && now.target == target && !s.drawsOver(now)) scope.launch {
                    translations.start(s.book, target, mu.positionOf(turner.page), modelsWifiOnly)
                }
            },
            onDismiss = { glossaryOpen = false },
        )
    }
    selectionTranslated?.let { t ->
        TranslatedDialog(
            t,
            onCopy = { Sharing.copy(context, it); selectionTranslated = null },
            onDownload = { (t as? Translated.Needs)?.let(::downloadThenTranslate) },
            onOtherApp = { otherApp(t.text); selectionTranslated = null },
            onDismiss = { selectionTranslated = null },
        )
    }
    original?.let { (selected, found) ->
        OriginalDialog(selected, found, lookingUp, onCopy = { Sharing.copy(context, it); original = null }, onDismiss = { original = null; lookingUp = false })
    }
    if (makeAudiobook) MakeAudiobookDialog(graph, s.book, onClose = { makeAudiobook = false }, onMade = { makeAudiobook = false; audiobooks = true })
    if (audiobooks) AudiobooksDialog(graph) { audiobooks = false }
    if (stats) StatsSheet(days, LocalDate.now().toEpochDay(), chapterLeft, laid.pages - current - 1, onDismiss = { stats = false })
    if (goTo) GoToDialog(laid.pages, current, onDismiss = { goTo = false }) { p -> goTo = false; onChrome(false); go(p) }

    when (val d = markDialog) {
        is MarkDialog.New -> BookmarkDialog(null, d.suggested, d.page, { markDialog = null }, {}) { name ->
            markDialog = null
            scope.launch {
                graph.library.addBookmark(id, name, mu.positionOf(d.page).format(), Ribbon.progress(null, d.page, laid.pages))
                snackbar.showSnackbar("Bookmarked “$name”")
            }
        }
        is MarkDialog.Edit -> BookmarkDialog(d.bookmark, d.bookmark.name, d.page, { markDialog = null },
            onDelete = { markDialog = null; scope.launch { graph.library.deleteBookmark(d.bookmark.id) } },
        ) { name -> markDialog = null; scope.launch { graph.library.renameBookmark(d.bookmark.id, name) } }
        null -> {}
    }
}

/** One page's picture, drawn into the frame: reflowable type fills it from the top, fixed pages sit centred. */
@Composable
private fun PageImage(mu: MuBook, index: Int, frame: Frame, theme: ReaderTheme, tone: Boolean, marks: List<Placed>, spots: PageSpots) {
    val density = LocalDensity.current
    val wPx = with(density) { frame.width.dp.roundToPx() }
    val hPx = with(density) { frame.height.dp.roundToPx() }
    val looks by mu.looks.collectAsState()
    val look = looks.of(index)
    // a page drawn lately (on screen before, or drawn ahead into a newer copy of the book) shows at once
    val image by produceState(drawnPages.image(mu, index, wPx, hPx, theme, tone, false, false, look), index, wPx, hPx, theme, tone, look) {
        drawnPages.image(mu, index, wPx, hPx, theme, tone, false, false, look)?.let { value = it; return@produceState }
        val since = drawnPages.generation(mu)
        value = runCatching { renderPage(mu, index, wPx, hPx, theme, tone) }.getOrNull()
            ?.also { drawnPages.keep(mu, index, wPx, hPx, theme, tone, false, false, look, since, it) }
    }
    val bounds by produceState<PageBox?>(null, index) { value = runCatching { mu.bounds(index) }.getOrNull() }
    val img = image
    // from the page's points to the frame's pixels: reflowable type starts at the top left, a fixed page is centred
    fun map(): PageMap? {
        val b = bounds ?: return null
        val i = img ?: return null
        val fit = minOf(wPx / i.width.toFloat(), hPx / i.height.toFloat())
        val dw = i.width * fit
        val dh = i.height * fit
        return if (mu.reflowable) PageMap(0f, 0f, dw / b.width, b.x0, b.y0)
        else PageMap((wPx - dw) / 2f, (hPx - dh) / 2f, dw / b.width, b.x0, b.y0)
    }
    Box(
        Modifier.offset(frame.left.dp, frame.top.dp).size(frame.width.dp, frame.height.dp).then(spots.spot(index, ::map))
            .drawWithContent {
                // marks go under reflowable type, like a highlighter on paper, and over a picture of a page
                val m = if (marks.isEmpty()) null else map()
                if (m != null && mu.reflowable) drawMarks(marks, m, overPicture = false, dark = theme.dark)
                drawContent()
                if (m != null && !mu.reflowable) drawMarks(marks, m, overPicture = true, dark = tone && theme.dark)
            },
    ) {
        if (img != null) Image(
            img, "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
            alignment = if (mu.reflowable) Alignment.TopStart else Alignment.Center,
        )
        else CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color(theme.ink).copy(alpha = 0.3f))
    }
}

/**
 * The book as one long strip, scrolled with the finger. Reflowable pages join edge to edge so the text runs on;
 * fixed pages fill the width with a small gap between them.
 */
@Composable
private fun ScrollPages(
    turner: Turner, mu: MuBook, frame: Frame, theme: ReaderTheme, tone: Boolean, trim: Boolean, modifier: Modifier,
    spots: PageSpots, onScroll: () -> Unit, placed: @Composable (Int) -> List<Placed>,
    overlay: @Composable BoxScope.(Int) -> Unit,
    over: (Int) -> OverPage? = { null },
) {
    suspend fun box(index: Int) = if (trim) mu.trimmedBox(index) else mu.bounds(index)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = turner.page)
    DisposableEffect(list) {
        turner.list = list
        onDispose { if (turner.list === list) turner.list = null }
    }
    LaunchedEffect(list) {
        // the page counts as current once more than half of it is on screen
        snapshotFlow {
            val first = list.layoutInfo.visibleItemsInfo.firstOrNull()
            if (first == null) list.firstVisibleItemIndex
            else list.firstVisibleItemIndex + if (list.firstVisibleItemScrollOffset > first.size / 2) 1 else 0
        }.collect { turner.page = it.coerceIn(0, (turner.pages - 1).coerceAtLeast(0)) }
    }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (it) onScroll() } }
    val firstAspect by produceState(1.414f, mu, trim) {
        if (!mu.reflowable) value = runCatching { box(0).let { it.height / it.width } }.getOrDefault(1.414f)
    }
    LazyColumn(
        modifier, state = list,
        contentPadding = PaddingValues(top = frame.top.dp, bottom = (frame.bottomInset + 28f).dp),
        verticalArrangement = Arrangement.spacedBy(if (mu.reflowable) 0.dp else 8.dp),
    ) {
        items(turner.pages, key = { it }) { index ->
            val pageBox by produceState<PageBox?>(null, index, trim) {
                if (!mu.reflowable) value = runCatching { box(index) }.getOrNull()
            }
            val aspect = pageBox?.let { it.height / it.width } ?: firstAspect
            val height = if (mu.reflowable) frame.height else frame.width * aspect
            Box(Modifier.padding(start = frame.left.dp).size(frame.width.dp, height.dp)) {
                if (mu.reflowable || pageBox != null) ScrollPage(mu, index, frame.width, height, theme, tone, pageBox, placed(index), spots, over(index))
                overlay(index)
            }
        }
    }
}

@Composable
private fun ScrollPage(
    mu: MuBook, index: Int, width: Float, height: Float, theme: ReaderTheme, tone: Boolean, box: PageBox?,
    marks: List<Placed>, spots: PageSpots, over: OverPage? = null,
) {
    val density = LocalDensity.current
    val wPx = with(density) { width.dp.roundToPx() }
    val hPx = with(density) { height.dp.roundToPx() }
    val looks by mu.looks.collectAsState()
    val image by produceState<ImageBitmap?>(null, index, wPx, hPx, theme, tone, box, looks.of(index)) {
        value = runCatching { renderPage(mu, index, wPx, hPx, theme, tone, box) }.getOrNull()
    }
    val bounds by produceState(box, index, box) { if (box == null) value = runCatching { mu.bounds(index) }.getOrNull() }
    val img = image
    fun map(): PageMap? {
        val b = bounds ?: return null
        val i = img ?: return null
        val fit = minOf(wPx / i.width.toFloat(), hPx / i.height.toFloat())
        return PageMap(0f, 0f, i.width * fit / b.width, b.x0, b.y0)
    }
    Box(
        Modifier.fillMaxSize().then(spots.spot(index, ::map)).drawWithContent {
            val m = if (marks.isEmpty()) null else map()
            if (m != null && mu.reflowable) drawMarks(marks, m, overPicture = false, dark = theme.dark)
            drawContent()
            if (m != null && !mu.reflowable) drawMarks(marks, m, overPicture = true, dark = tone && theme.dark)
        },
    ) {
        if (img != null) Image(img, "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit, alignment = Alignment.TopStart)
        TranslatedOver(over, img, bounds, ::map)
    }
}

/** The name a picked file goes by, if the app it comes from says. */
internal fun displayName(context: android.content.Context, uri: android.net.Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()

/**
 * Two pages side by side, each in its own half with the fold between them. The [first] page is on the left, or on the
 * right in a book read right to left, whose surface is drawn flipped (each page is flipped back here). [page] draws a
 * page in its half, told whether that half is on the left of the screen.
 */
@Composable
internal fun TwoPages(first: Int?, second: Int?, rtl: Boolean, ink: Color, dark: Boolean, page: @Composable BoxScope.(index: Int, onLeft: Boolean) -> Unit) {
    val mirror = if (rtl) Modifier.graphicsLayer { scaleX = -1f } else Modifier
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().then(mirror)) { if (first != null) page(first, !rtl) }
            Box(Modifier.weight(1f).fillMaxHeight().then(mirror)) { if (second != null) page(second, rtl) }
        }
        Spine(ink, dark, Modifier.align(Alignment.Center))
    }
}

/** The fold between two pages side by side: a soft shadow down the middle. */
@Composable
private fun Spine(ink: Color, dark: Boolean, modifier: Modifier) {
    val shade = (if (dark) Color.Black else ink).copy(alpha = if (dark) 0.35f else 0.10f)
    Box(modifier.fillMaxHeight().width(36.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, shade, Color.Transparent))))
}

/** Shown while a PDF's text is being reflowed, which takes a while the first time. */
@Composable
internal fun ReflowingCard(progress: Float, modifier: Modifier = Modifier) {
    Surface(modifier.padding(32.dp).widthIn(max = 360.dp), shape = RoundedCornerShape(16.dp), color = Chrome, contentColor = ChromeInk) {
        Column(Modifier.padding(20.dp)) {
            Text("Reflowing the text", style = MaterialTheme.typography.titleMedium)
            Text(
                "Laying the PDF out like an ebook, without its running heads and page numbers: the pages around yours first.",
                Modifier.padding(top = 4.dp, bottom = 14.dp), style = MaterialTheme.typography.bodySmall, color = ChromeInk.copy(alpha = 0.75f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator({ progress }, Modifier.weight(1f), color = ChromeInk, trackColor = ChromeInk.copy(alpha = 0.2f))
                Text("  ${(progress * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Shown while the pages around the reader's are read and the rest of the book is still being reflowed. */
@Composable
internal fun ReflowingRest(progress: Float, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(50), color = Chrome.copy(alpha = 0.85f), contentColor = ChromeInk) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator({ progress }, Modifier.size(14.dp), color = ChromeInk, trackColor = ChromeInk.copy(alpha = 0.25f), strokeWidth = 2.dp)
            Text("  Reflowing the rest of the book · ${(progress * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** A note shown where its mark is: its [mark], its [text], and the [page] it stands on. */
private class ShownNote(val mark: String, val text: String, val page: Int)

/** The note that [link] on page [index] is the mark of, when it is one: a mark's few letters going to a note. */
private suspend fun noteLinkedFrom(mu: MuBook, index: Int, link: PageLink, to: Int): ShownNote? = try {
    val l = LinkTo(link.box.x0, link.box.y0, link.box.x1, link.box.y1, to, link.y)
    val m = NoteLinks.marks(mu.flowPage(index), listOf(l)).firstOrNull()
    val n = m?.let { NoteLinks.note(it.mark, mu.flowPage(to), link.y, printed = !mu.reflowable) }
    n?.let { ShownNote(m.mark, it.paragraphs.joinToString("\n\n") { p -> p.text.filter { c -> c !in "↩↑⤴" }.trim() }, to) }
} catch (e: CancellationException) {
    throw e
} catch (_: Throwable) {
    null
}
