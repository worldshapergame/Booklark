package com.brainiac.booklark.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.core.text.Normalized
import com.brainiac.booklark.core.text.NoteItem
import com.brainiac.booklark.core.text.NotesExport
import com.brainiac.booklark.core.text.PageText
import com.brainiac.booklark.core.text.Quotes
import com.brainiac.booklark.core.text.TextQuote
import com.brainiac.booklark.data.AnnotationEntity
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.LibraryRepository
import com.brainiac.booklark.data.MarkKind
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.PageLink
import com.brainiac.booklark.doc.TocEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** A note being written: on a passage about to be marked, or on a mark already made. */
internal sealed interface NoteTarget {
    val quote: String
    val note: String?

    data class New(val page: Int, val text: TextQuote, val color: Int) : NoteTarget {
        override val quote get() = text.exact
        override val note: String? get() = null
    }

    data class Existing(val mark: AnnotationEntity) : NoteTarget {
        override val quote get() = mark.exact
        override val note get() = mark.note
    }
}

/**
 * Selecting and marking passages in the reader. A long press picks the word under the finger and dragging on (or
 * moving the handles) takes in more; the bar over the selection marks it or acts on it. A tap on a mark opens it.
 */
@Stable
internal class Annotator(
    private val library: LibraryRepository,
    private val book: BookEntity,
    private val mu: MuBook,
    private val pages: Int,
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
    val spots: PageSpots,
) {
    /** The page being read, and whether pages turn one at a time (rather than scroll). */
    var page: () -> Int = { 0 }
    /** The pages on show (two when they are side by side). */
    var shown: () -> List<Int> = { listOf(page()) }
    var paged = true
    var theme = ReaderTheme.DAY
    var haptic: HapticFeedback? = null
    /** How far off a mark a tap may land and still open it, in pixels. */
    var slackPx = 16f

    /** The surface the fingers touch, and the layer the handles and bar are laid out on. */
    val surface = Where()
    val overlay = Where()

    val places = MarkPlaces(mu, pages)

    var selected by mutableStateOf<Selected?>(null)
        private set
    var selText by mutableStateOf<PageText?>(null)
        private set
    /** A finger is on the page or a handle: the bar waits until it is lifted. */
    var selecting by mutableStateOf(false)
        private set
    var found by mutableStateOf<FoundOn?>(null)
    var lookup by mutableStateOf<Pair<LookupKind, String>?>(null)
    var searching by mutableStateOf<String?>(null)
    var note by mutableStateOf<NoteTarget?>(null)
    var open by mutableStateOf<AnnotationEntity?>(null)
    var onPages by mutableStateOf<Map<Int, List<MarkOnPage>>>(emptyMap())
    /** The links on the pages around the one being read, and what to do when one is tapped. */
    var links: Map<Int, List<PageLink>> = emptyMap()
    /** A link on page [index] tapped. */
    var onLink: (index: Int, link: PageLink) -> Unit = { _, _ -> }
    /**
     * Page `index` has no text of its own: its text recognised, when the page is a picture of text and that can be
     * done now, else null (having said why, or asked for what recognising it needs).
     */
    var recognise: suspend (index: Int) -> PageText? = { snackbar.showSnackbar(NO_TEXT); null }
    /** Reads the book aloud from letter `char` of page `page`. */
    var onReadAloud: (page: Int, char: Int) -> Unit = { _, _ -> }
    /** The book is shown translated into this language (a tag): its passages aren't marked, their originals are shown. */
    var translated: String? = null
    /** A passage to translate here, on the phone; null hands it to another app. */
    var onTranslate: ((String) -> Unit)? = null
    /** A passage of the translated book whose original is wanted. */
    var onOriginal: (String) -> Unit = {}
    /**
     * A long press at ([x], [y]) on page [index] (in its points) where a translation may be drawn over the page: true
     * when it was on a translated paragraph, which then shows its original instead of starting a selection.
     */
    var pressOver: ((index: Int, x: Float, y: Float) -> Boolean)? = null
    var lastColor = MarkColors[0]

    /** The end of the selection that stays put while the other is moved. */
    private var anchor: IntRange? = null

    /** Something of this is in front of the page, so keys shouldn't turn it. */
    val busy get() = selected != null || open != null || searching != null || lookup != null || note != null

    /** The book's language as a two-letter code, for dictionaries and Wikipedia. */
    val language: String get() = twoLetter(translated ?: book.language) ?: Locale.getDefault().language

    fun clear() {
        selected = null
        selText = null
        anchor = null
        selecting = false
    }

    private fun pageAt(window: Offset): Int? {
        if (!paged) return spots.pageAt(window)
        val on = shown()
        // pages turned past are drawn too (hidden), so only the pages on show are asked
        return if (on.size <= 1) on.firstOrNull() ?: page() else on.firstOrNull { spots.covers(it, window) } ?: on.first()
    }

    /** A long press at [local] on the surface: select the word there. */
    fun pressAt(local: Offset) {
        val w = surface.toWindow(local) ?: return
        val index = pageAt(w) ?: return
        // a paragraph with its translation drawn over it: what it says, rather than a selection of what is under it
        val over = pressOver
        if (over != null) spots.toPage(index, w)?.let { p ->
            if (over(index, p.x, p.y)) { haptic?.performHapticFeedback(HapticFeedbackType.LongPress); return }
        }
        selecting = true
        scope.launch {
            var text = runCatching { mu.text(index) }.getOrNull()
            val p = spots.toPage(index, w)
            if (text == null || p == null) { selecting = false; snackbar.showSnackbar(NO_TEXT); return@launch }
            // a page that is a picture of text, as in a scan: its text recognised first
            if (text.text.isBlank()) text = recognise(index)
            if (text == null || text.text.isBlank()) { selecting = false; return@launch }
            val i = text.indexAt(p.x, p.y)
            if (i == null || !near(text, i, p)) { selecting = false; return@launch }
            val word = Quotes.wordAt(text.text, i, Locale.forLanguageTag(language))
            haptic?.performHapticFeedback(HapticFeedbackType.LongPress)
            anchor = word
            selText = text
            selected = Selected(index, word.first, word.last)
        }
    }

    /** The finger, still down after the long press, moved to [local]: take in the words up to there. */
    fun pressDrag(local: Offset) {
        surface.toWindow(local)?.let(::extendTo)
    }

    fun pressEnd() {
        selecting = false
    }

    /** A handle dragged to [at] on the overlay: the other end of the selection stays where it is. */
    fun handleDrag(start: Boolean, at: Offset) {
        val sel = selected ?: return
        if (!selecting) {
            selecting = true
            val r = sel.range
            anchor = if (start) r.last..r.last else r.first..r.first
        }
        overlay.toWindow(at)?.let(::extendTo)
    }

    private fun extendTo(window: Offset) {
        val sel = selected ?: return
        val text = selText ?: return
        val a = anchor ?: return
        val p = spots.toPage(sel.page, window) ?: return
        val j = text.indexAt(p.x, p.y) ?: return
        val word = Quotes.wordAt(text.text, j, Locale.forLanguageTag(language))
        val next = if (j < a.first) Selected(sel.page, word.first, a.last) else Selected(sel.page, a.first, word.last)
        if (next != sel) {
            selected = next
            haptic?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    /** Close enough to letter [i] to mean it: within a line or so, not out on a picture or in the margin. */
    private fun near(text: PageText, i: Int, p: Offset): Boolean {
        val h = (text.bottom(i) - text.top(i)).coerceAtLeast(4f)
        val dx = max(0f, max(text.left(i) - p.x, p.x - text.right(i)))
        val dy = max(0f, max(text.top(i) - p.y, p.y - text.bottom(i)))
        return dx <= h * 4 && dy <= h * 1.5f
    }

    /** A tap at [local] on the surface. True when it was used up: it put a selection away, followed a link or opened a mark. */
    fun tap(local: Offset): Boolean {
        if (selected != null) { clear(); return true }
        found = null // a search's words stay on the page until it's touched
        val w = surface.toWindow(local) ?: return false
        val index = pageAt(w) ?: return false
        val p = spots.toPage(index, w) ?: return false
        val slack = slackPx / spots.pixelsPerPoint(index)
        // a link first (a footnote's mark may sit inside a marked passage), then a mark
        links[index]?.firstOrNull { it.covers(p.x, p.y, slack) }?.let { onLink(index, it); return true }
        val hit = onPages[index]?.lastOrNull { it.covers(p.x, p.y, slack) } ?: return false
        open = hit.mark
        return true
    }

    /** The selected words, on one line. */
    private fun selectedText(): String? {
        val sel = selected ?: return null
        val t = selText ?: return null
        val r = sel.range
        if (r.first < 0 || r.last >= t.text.length) return null
        return Normalized(t.text.substring(r.first, r.last + 1)).text.trim()
    }

    private fun quote(): Pair<Int, TextQuote>? {
        val sel = selected ?: return null
        val t = selText ?: return null
        val r = sel.range
        if (r.first < 0 || r.last >= t.text.length) return null
        return sel.page to Quotes.make(t.text, r.first, r.last + 1)
    }

    /** Marks the selection as [kind] in [color]. */
    fun mark(kind: Int, color: Int) {
        val (index, q) = quote() ?: return
        clear()
        save(index, q, kind, color, null)
    }

    private fun save(index: Int, q: TextQuote, kind: Int, color: Int, text: String?) = scope.launch {
        library.addAnnotation(
            AnnotationEntity(
                bookId = book.id, position = mu.positionOf(index).format(), progress = index / pages.coerceAtLeast(1).toFloat(),
                exact = q.exact, prefix = q.prefix, suffix = q.suffix, kind = kind, color = color, note = text?.takeIf { it.isNotBlank() },
            ),
        )
    }

    fun act(action: SelectionAction, context: Context) {
        val text = selectedText() ?: return
        when (action) {
            SelectionAction.UNDERLINE -> mark(MarkKind.UNDERLINE, MarkColors[2])
            SelectionAction.STRIKE -> mark(MarkKind.STRIKE, MarkColors[3])
            SelectionAction.NOTE -> {
                val (index, q) = quote() ?: return
                note = NoteTarget.New(index, q, lastColor)
                clear()
            }
            SelectionAction.COPY -> {
                Sharing.copy(context, text)
                clear()
                // newer Androids say so themselves
                if (Build.VERSION.SDK_INT < 33) scope.launch { snackbar.showSnackbar("Copied") }
            }
            SelectionAction.SHARE -> { Sharing.text(context, Sharing.quote(text, book.title, book.author)); clear() }
            SelectionAction.QUOTE_IMAGE -> { sharePicture(context, text); clear() }
            SelectionAction.DEFINE -> { lookup = LookupKind.DICTIONARY to text; clear() }
            SelectionAction.WIKIPEDIA -> { lookup = LookupKind.WIKIPEDIA to text; clear() }
            SelectionAction.TRANSLATE -> {
                clear()
                val here = onTranslate
                if (here != null) here(text)
                else if (!Sharing.translate(context, text)) scope.launch { snackbar.showSnackbar("No translation app is installed") }
            }
            SelectionAction.ORIGINAL -> { clear(); onOriginal(text) }
            SelectionAction.SEARCH -> { searching = text; clear() }
            SelectionAction.READ_ALOUD -> { selected?.let { onReadAloud(it.page, it.range.first) }; clear() }
        }
    }

    fun shareMark(context: Context, mark: AnnotationEntity) {
        val text = Sharing.quote(mark.exact, book.title, book.author) + (mark.note?.takeIf { it.isNotBlank() }?.let { "\n\n$it" } ?: "")
        Sharing.text(context, text)
    }

    fun sharePicture(context: Context, text: String) {
        scope.launch {
            val file = runCatching {
                withContext(Dispatchers.Default) {
                    val bmp = Sharing.quotePicture(text, book.title, book.author, theme)
                    Sharing.sharedFile(context, "quote.png").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                }
            }.getOrNull()
            if (file != null) Sharing.file(context, file, "image/png") else snackbar.showSnackbar("Couldn't make the picture")
        }
    }

    fun saveNote(target: NoteTarget, text: String) {
        note = null
        when (target) {
            is NoteTarget.New -> save(target.page, target.text, MarkKind.HIGHLIGHT, target.color, text)
            is NoteTarget.Existing -> scope.launch { library.updateAnnotation(target.mark.copy(note = text.takeIf { it.isNotBlank() })) }
        }
    }

    fun change(mark: AnnotationEntity) {
        open = mark
        scope.launch { library.updateAnnotation(mark) }
    }

    fun remove(mark: AnnotationEntity) {
        open = null
        scope.launch {
            library.deleteAnnotation(mark.id)
            if (snackbar.showSnackbar("Mark removed", "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                library.addAnnotation(mark)
            }
        }
    }

    /** Sends all the book's marks and notes, by chapter, as a Markdown file. */
    fun export(context: Context, marks: List<AnnotationEntity>, markPages: Map<Long, Int>, toc: List<TocEntry>) {
        scope.launch {
            val items = marks.sortedWith(compareBy({ markPages[it.id] ?: 0 }, { it.created })).map { m ->
                val p = markPages[m.id] ?: 0
                NoteItem(m.exact, m.note, p, toc.lastOrNull { it.page in 0..p }?.title)
            }
            val md = NotesExport.markdown(book.title, book.author, items)
            val name = book.title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(60).ifBlank { "Book" }
            val file = withContext(Dispatchers.IO) { Sharing.sharedFile(context, "$name - notes.md").apply { writeText(md) } }
            Sharing.file(context, file, "text/markdown")
        }
    }

    /** Where the point ([x], [y]) of page [index] is on the overlay. */
    fun onScreen(index: Int, x: Float, y: Float): Offset? = spots.toWindow(index, x, y)?.let(overlay::fromWindow)

    private companion object {
        fun twoLetter(code: String?): String? {
            val c = code?.substringBefore('-')?.substringBefore('_')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            if (c.length == 2) return c
            return Locale.getAvailableLocales().firstOrNull { runCatching { it.isO3Language }.getOrNull() == c }?.language ?: c
        }
    }
}

/** The handles at the ends of the selection, and the bar over it once the finger is lifted. */
@Composable
internal fun SelectionLayer(a: Annotator) {
    val sel = a.selected ?: return
    val text = a.selText ?: return
    val rects = remember(sel, text) { text.rects(sel.range) }
    if (rects.isEmpty()) return
    val first = rects.first()
    val last = rects.last()
    val startAt = a.onScreen(sel.page, first[0], first[3]) ?: return
    val endAt = a.onScreen(sel.page, last[2], last[3]) ?: return
    val top = a.onScreen(sel.page, first[0], first[1])?.y ?: startAt.y
    val context = LocalContext.current
    val density = LocalDensity.current

    SelectionHandle(startAt, start = true, onDrag = { a.handleDrag(true, it) }, onDone = a::pressEnd)
    SelectionHandle(endAt, start = false, onDrag = { a.handleDrag(false, it) }, onDone = a::pressEnd)

    if (!a.selecting) {
        var barSize by remember { mutableStateOf(IntSize.Zero) }
        val gap = with(density) { 14.dp.toPx() }
        val handle = with(density) { 24.dp.toPx() }
        val safeTop = WindowInsets.statusBars.getTop(density).toFloat()
        val area = a.overlay.coords?.size ?: IntSize.Zero
        SelectionBar(
            onColor = { c -> a.lastColor = c; a.mark(com.brainiac.booklark.data.MarkKind.HIGHLIGHT, c) },
            onAction = { a.act(it, context) },
            translated = a.translated != null,
            modifier = Modifier
                .offset {
                    // above the passage when there is room, otherwise under it (and its handles)
                    val above = top - gap - barSize.height
                    val y = if (above > safeTop) above else endAt.y + handle + gap
                    IntOffset(
                        ((area.width - barSize.width) / 2).coerceAtLeast(0),
                        y.coerceIn(0f, (area.height - barSize.height).coerceAtLeast(0).toFloat()).roundToInt(),
                    )
                }
                .onSizeChanged { barSize = it },
        )
    }
}

/** The sheets and dialogs that come out of marking: search, lookups, notes, and a mark tapped on. */
@Composable
internal fun AnnotationSheets(a: Annotator, mu: MuBook, pages: Int, onGo: (Int) -> Unit) {
    val context = LocalContext.current
    a.searching?.let { initial ->
        SearchSheet(mu, pages, initial, onPick = { page, query ->
            a.searching = null
            a.found = FoundOn(page, query)
            onGo(page)
        }, onDismiss = { a.searching = null })
    }
    a.lookup?.let { (kind, text) -> LookupSheet(kind, text, a.language, onDismiss = { a.lookup = null }) }
    a.note?.let { t -> NoteDialog(t.quote, t.note, onDismiss = { a.note = null }, onSave = { a.saveNote(t, it) }) }
    a.open?.let { m ->
        MarkSheet(
            m, onChange = a::change,
            onNote = { a.open = null; a.note = NoteTarget.Existing(m) },
            onShare = { a.shareMark(context, m) },
            onPicture = { a.sharePicture(context, m.exact) },
            onDelete = { a.remove(m) },
            onDismiss = { a.open = null },
        )
    }
}

private const val NO_TEXT = "There is no text to select on this page"
