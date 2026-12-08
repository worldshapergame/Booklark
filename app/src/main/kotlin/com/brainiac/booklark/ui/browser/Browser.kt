package com.brainiac.booklark.ui.browser

import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.core.meta.TitleGuess
import com.brainiac.booklark.core.sources.ArchiveLoans
import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.core.sources.CatalogException
import com.brainiac.booklark.core.sources.InternetArchive
import com.brainiac.booklark.core.sources.WebAddress
import com.brainiac.booklark.core.sources.WebFile
import com.brainiac.booklark.core.sources.WebRoute
import com.brainiac.booklark.data.Library
import com.brainiac.booklark.data.LoanEntity
import com.brainiac.booklark.sources.BookDownloads
import com.brainiac.booklark.sources.DownloadRequest
import com.brainiac.booklark.ui.library.MoveDialog
import com.brainiac.booklark.ui.sources.WebBookCover
import com.brainiac.booklark.ui.sources.fileSize
import com.brainiac.booklark.ui.sources.folderName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** What the browser shows: the start page, or a page with its address, title and how far it has loaded. */
@Stable
class BrowserState(start: String?) {
    /** The start page of book sites, instead of the page. */
    var home by mutableStateOf(start == null)
    var url by mutableStateOf(start.orEmpty())
    var title by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(1f)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)

    /** An archive.org book's page was shown: its pages may be in the cache, which is emptied when the browser closes. */
    var sawLoan = false

    val loading: Boolean get() = !home && progress < 1f

    /** The Internet Archive item the page is about, which can be added to Borrowed. */
    val item: String? get() = if (home) null else ArchiveLoans.itemOf(url)
}

/** A file a page offered: what it is, where it came from, and how large it says it is. */
data class Offer(val file: WebFile, val url: String, val userAgent: String?, val page: String?, val size: Long?)

/** The Add to Borrowed dialog's content: the book looked up, and any loan already kept for it. */
data class BorrowView(val item: String, val book: CatalogEntry? = null, val error: String? = null, val current: LoanEntity? = null) {
    val loading: Boolean get() = book == null && error == null
}

/** The book sites offered on the start page. */
data class BookSite(val name: String, val url: String, val about: String)

val BOOK_SITES = listOf(
    BookSite("Standard Ebooks", "https://standardebooks.org/ebooks", "Public-domain classics, carefully made, free"),
    BookSite("Project Gutenberg", "https://www.gutenberg.org/", "Over 75,000 free ebooks"),
    BookSite("Internet Archive", "https://archive.org/details/texts", "Free books to download, and books lent for an hour or two weeks"),
    BookSite("Open Library", "https://openlibrary.org/", "A page for every book; many lent by the Internet Archive"),
    BookSite("Wikisource", "https://wikisource.org/", "Public-domain texts in many languages"),
)

/**
 * Booklark's browser, over the whole screen: any site, with books it offers caught and downloaded into a folder of
 * the library, and archive.org's books kept in Borrowed. [start] is the page to open (null for the start page);
 * [note] is said above it, as for a loan that has ended.
 */
@Composable
fun BrowserDialog(
    graph: AppGraph, library: Library, startFolder: Long?, start: String?, note: String? = null,
    onClose: () -> Unit, onOpenBook: (Long) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { BrowserState(start?.let { WebAddress.secure(it) ?: it }) }
    var folder by remember { mutableStateOf(startFolder) }
    var shownNote by remember { mutableStateOf(note) }
    var offer by remember { mutableStateOf<Offer?>(null) }
    var outside by remember { mutableStateOf<String?>(null) }
    var choosingFolder by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var borrowing by remember { mutableStateOf<BorrowView?>(null) }
    var saving by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf(false) }
    val loans by graph.loans.all.collectAsStateWithLifecycle(emptyList())
    val saved by remember(saving) { saving?.let { graph.bookDownloads.of(it) } ?: flowOf(null) }.collectAsStateWithLifecycle(null)

    val view = remember {
        WebView(context).apply {
            SafeWebView.configure(this)
            webViewClient = BrowserClient(state, onOutside = { outside = it }, onGone = { gone = true })
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) { state.progress = newProgress / 100f }
                override fun onReceivedTitle(view: WebView, title: String?) { state.title = title }
            }
            setDownloadListener { url, userAgent, disposition, type, length ->
                offer = Offer(WebFile.of(url, disposition, type), url, userAgent, this.url, length.takeIf { it > 0 })
            }
            if (!state.home) loadUrl(state.url)
        }
    }
    DisposableEffect(view) {
        onDispose {
            // a borrowed book's pages are never kept: the cache goes with the browser
            if (state.sawLoan) view.clearCache(true)
            CookieManager.getInstance().flush()
            view.stopLoading()
            view.destroy()
        }
    }
    LaunchedEffect(gone) {
        if (gone) {
            Toast.makeText(context, "The page stopped working, so the browser closed", Toast.LENGTH_LONG).show()
            onClose()
        }
    }

    fun load(url: String) {
        state.home = false
        state.url = url
        view.loadUrl(url)
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false)) {
        BackHandler {
            when {
                !state.home && view.canGoBack() -> view.goBack()
                !state.home && start == null -> state.home = true
                else -> onClose()
            }
        }
        BrowserScreen(
            state, note = shownNote, saved = saved, loan = state.item?.let { i -> loans.firstOrNull { it.item == i } },
            onNote = { shownNote = null },
            onGo = { typed -> WebAddress.of(typed)?.let(::load) },
            onBack = { view.goBack() }, onForward = { view.goForward() },
            onReload = { if (state.loading) view.stopLoading() else view.reload() },
            onHome = { view.stopLoading(); state.home = true },
            onSite = { load(it.url) },
            onClose = onClose,
            onBorrow = {
                val item = state.item ?: return@BrowserScreen
                borrowing = BorrowView(item, current = loans.firstOrNull { it.item == item })
                scope.launch {
                    val found = try {
                        BorrowView(item, book = graph.loans.item(item), current = graph.loans.get(item))
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        BorrowView(item, error = (e as? CatalogException)?.message ?: "The Archive couldn't be reached: ${e.message ?: e.javaClass.simpleName}")
                    }
                    if (borrowing?.item == item) borrowing = found
                }
            },
            onOpenOutside = {
                if (!openInPhoneBrowser(context, state.url)) Toast.makeText(context, "No other browser on this phone", Toast.LENGTH_SHORT).show()
            },
            onClear = { clearing = true },
            onStopSaving = { saved?.let { graph.bookDownloads.stop(it.id) } },
            onSavedDone = { saving = null },
            onOpenBook = onOpenBook,
            covers = graph.webCovers,
        ) { modifier -> AndroidView({ view }, modifier) }

        offer?.let { o ->
            OfferDialog(
                o, folderName(library, folder),
                onFolder = { choosingFolder = true },
                onSave = { book ->
                    offer = null
                    val headers = buildMap {
                        o.userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
                        o.page?.takeIf { it.startsWith("https:") }?.let { put("Referer", it) }
                    }
                    graph.bookDownloads.start(
                        DownloadRequest(o.url, TitleGuess.fromFileName(book.name), format = book.format, folder = folder, headers = headers, browser = true),
                    )
                    saving = o.url
                },
                onOutside = {
                    offer = null
                    val url = if (o.file is WebFile.InPage) o.page ?: state.url else o.url
                    if (!openInPhoneBrowser(context, url)) Toast.makeText(context, "No other browser on this phone", Toast.LENGTH_SHORT).show()
                },
                onDismiss = { offer = null },
            )
        }
        if (choosingFolder) MoveDialog(library, emptySet(), { choosingFolder = false }, title = "Download into") { picked ->
            folder = picked; choosingFolder = false
        }
        outside?.let { url ->
            OutsideDialog(url, onOpen = {
                outside = null
                if (!openOutside(context, url) { fallback -> load(fallback) }) {
                    Toast.makeText(context, "No app on this phone opens it", Toast.LENGTH_SHORT).show()
                }
            }, onDismiss = { outside = null })
        }
        if (clearing) AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("Clear browsing data?") },
            text = { Text("Sign-ins, cookies, sites' saved data, the cache and the pages visited are forgotten. Books already downloaded stay in the library.") },
            confirmButton = {
                TextButton({ clearing = false; SafeWebView.clearAll(context, view); state.canBack = false; state.canForward = false }) { Text("Clear") }
            },
            dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } },
        )
        borrowing?.let { b ->
            BorrowDialog(
                b, covers = graph.webCovers,
                onAdd = { length ->
                    val book = b.book ?: return@BorrowDialog
                    borrowing = null
                    scope.launch { graph.loans.add(book, length) }
                },
                onRemove = { borrowing = null; scope.launch { graph.loans.remove(b.item) } },
                onDismiss = { borrowing = null },
            )
        }
    }
}

/** Follows links over https only, hands other apps' links over when asked, and closes when the page's process dies. */
private class BrowserClient(
    private val state: BrowserState,
    private val onOutside: (String) -> Unit,
    private val onGone: () -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        return when (val route = WebRoute.of(url)) {
            WebRoute.Stay -> false
            is WebRoute.Secure -> { if (request.isForMainFrame) view.loadUrl(route.url); true }
            is WebRoute.Outside -> { if (request.isForMainFrame) onOutside(route.url); true }
            WebRoute.Refuse -> true
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        // whatever brought it here (a form sent, a redirect), a page is never shown from the clear
        if (url.startsWith("http:", ignoreCase = true)) {
            view.stopLoading()
            WebAddress.secure(url)?.let { view.loadUrl(it) }
            return
        }
        state.url = url
        state.progress = 0.05f
    }

    override fun onPageFinished(view: WebView, url: String) {
        state.progress = 1f
        update(view, url)
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = update(view, url)

    private fun update(view: WebView, url: String) {
        if (!url.startsWith("http:", ignoreCase = true) && url != "about:blank") state.url = url
        state.canBack = view.canGoBack()
        state.canForward = view.canGoForward()
        if (ArchiveLoans.itemOf(url) != null) state.sawLoan = true
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onGone()
        return true
    }
}

/** The browser's face; [page] is where the web page is drawn. */
@Composable
fun BrowserScreen(
    state: BrowserState, note: String?, saved: BookDownloads.Download?, loan: LoanEntity?,
    onNote: () -> Unit, onGo: (String) -> Unit, onBack: () -> Unit, onForward: () -> Unit, onReload: () -> Unit,
    onHome: () -> Unit, onSite: (BookSite) -> Unit, onClose: () -> Unit, onBorrow: () -> Unit,
    onOpenOutside: () -> Unit, onClear: () -> Unit, onStopSaving: () -> Unit, onSavedDone: () -> Unit,
    onOpenBook: (Long) -> Unit, covers: ImageLoader?,
    page: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(4.dp))
                    AddressBar(state, onGo, onClose, onOpenOutside, onClear)
                    if (state.loading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth().height(2.dp))
                    else Spacer(Modifier.height(2.dp))
                }
            }
        },
        bottomBar = {
            BottomAppBar(
                actions = {
                    IconButton(onBack, enabled = state.canBack && !state.home) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    IconButton(onForward, enabled = state.canForward && !state.home) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward") }
                    IconButton(onHome, enabled = !state.home) { Icon(Icons.Outlined.Home, "Book sites") }
                    IconButton(onReload, enabled = !state.home) {
                        if (state.loading) Icon(Icons.Default.Close, "Stop") else Icon(Icons.Outlined.Refresh, "Reload")
                    }
                },
                floatingActionButton = {
                    if (state.item != null) FilledTonalButton(onBorrow) {
                        Icon(if (loan != null) Icons.Outlined.BookmarkAdded else Icons.Outlined.BookmarkAdd, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (loan != null) "In Borrowed" else "Add to Borrowed")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            note?.let { Notice(it, onNote) }
            saved?.let { SavedLine(it, onStopSaving, onSavedDone, onOpenBook) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                page(Modifier.fillMaxSize())
                if (state.home) StartPage(onSite, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
            }
        }
    }
}

@Composable
private fun AddressBar(state: BrowserState, onGo: (String) -> Unit, onClose: () -> Unit, onOpenOutside: () -> Unit, onClear: () -> Unit) {
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf<TextFieldValue?>(null) }
    var menu by remember { mutableStateOf(false) }
    val shown = if (state.home) "" else state.url
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.Default.Close, "Close the browser") }
        TextField(
            value = editing ?: TextFieldValue(shown.removePrefix("https://")),
            onValueChange = { editing = it },
            modifier = Modifier.weight(1f).onFocusChanged { f ->
                editing = if (f.isFocused) editing ?: TextFieldValue(shown, TextRange(0, shown.length)) else null
            },
            placeholder = { Text("Search or type an address", maxLines = 1) },
            leadingIcon = if (!state.home && editing == null) { { Icon(Icons.Outlined.Lock, "Secure connection", Modifier.size(16.dp)) } } else null,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = {
                val typed = editing?.text.orEmpty()
                focus.clearFocus()
                onGo(typed)
            }),
        )
        Box {
            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
            DropdownMenu(menu, { menu = false }) {
                if (!state.home) DropdownMenuItem(
                    { Text("Open in the phone's browser") }, { menu = false; onOpenOutside() },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                )
                DropdownMenuItem({ Text("Clear browsing data") }, { menu = false; onClear() }, leadingIcon = { Icon(Icons.Outlined.DeleteSweep, null) })
            }
        }
    }
}

@Composable
private fun Notice(text: String, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onDismiss) { Text("OK") }
        }
    }
}

/** The last book saved from a page: how far it has come, then where it went. */
@Composable
private fun SavedLine(d: BookDownloads.Download, onStop: () -> Unit, onDone: () -> Unit, onOpenBook: (Long) -> Unit) {
    val context = LocalContext.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val text = when (d.state) {
                    BookDownloads.Download.State.DONE -> "“${d.title}” is in your library"
                    BookDownloads.Download.State.FAILED -> "“${d.title}” wasn't downloaded" + (d.message?.let { ": $it" } ?: "")
                    else -> "Downloading “${d.title}”" + (if (d.total > 0) " · ${fileSize(context, d.done)} of ${fileSize(context, d.total)}" else "")
                }
                Text(
                    text, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = if (d.state == BookDownloads.Download.State.FAILED) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
                when (d.state) {
                    BookDownloads.Download.State.DONE -> {
                        d.book?.let { id -> TextButton({ onDone(); onOpenBook(id) }) { Text("Open") } }
                        IconButton(onDone) { Icon(Icons.Default.Close, "Hide") }
                    }
                    BookDownloads.Download.State.FAILED -> TextButton(onDone) { Text("OK") }
                    else -> TextButton(onStop) { Text("Stop") }
                }
            }
            if (d.state == BookDownloads.Download.State.RUNNING || d.state == BookDownloads.Download.State.WAITING) {
                if (d.total > 0) LinearProgressIndicator({ (d.done / d.total.toFloat()).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 4.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 4.dp))
            }
        }
    }
}

/** Sites with books to start from, and what the browser does with what they offer. */
@Composable
fun StartPage(onSite: (BookSite) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier) {
        item {
            Text("Book sites", Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleLarge)
        }
        items(BOOK_SITES, key = { it.url }) { s ->
            ListItem(
                headlineContent = { Text(s.name) },
                supportingContent = { Text(s.about) },
                leadingContent = {
                    Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Text(s.name.take(1), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.titleMedium)
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { onSite(s) },
            )
        }
        item {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            Text(
                "Books a site offers are downloaded into the folder you choose. Pages are only opened over secure " +
                    "connections, and words typed in the address bar are searched for with DuckDuckGo. Sign-ins stay on " +
                    "this phone and out of its backups; ⋮ › Clear browsing data forgets them.\n\n" +
                    "On an Internet Archive book's page, Add to Borrowed keeps a book you borrowed there at the top " +
                    "of your library with the time its loan ends. It is read on archive.org; Booklark keeps no copy.",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A file a page offered: a book to save into a folder, or something Booklark doesn't keep. */
@Composable
fun OfferDialog(o: Offer, folder: String, onFolder: () -> Unit, onSave: (WebFile.Book) -> Unit, onOutside: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    when (val f = o.file) {
        is WebFile.Book -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Download this book?") },
            text = {
                Column {
                    Text("“${f.name}”" + (o.size?.let { " · " + fileSize(context, it) } ?: "") + " · ${f.format.label}")
                    Spacer(Modifier.height(12.dp))
                    Text("Into", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onFolder, Modifier.padding(top = 4.dp)) {
                        Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(folder, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            confirmButton = { TextButton({ onSave(f) }) { Text("Download") } },
            dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        )
        is WebFile.Other -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Not a book Booklark opens") },
            text = { Text("“${f.name}” isn't a kind of book Booklark reads, so it isn't kept here. The phone's browser can download it.") },
            confirmButton = { TextButton(onOutside) { Text("Open in the phone's browser") } },
            dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        )
        is WebFile.InPage -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("This file can't be saved here") },
            text = { Text("The page makes “${f.name}” itself, so there is no address to download it from. Try the page's other download links, or open the page in the phone's browser.") },
            confirmButton = { TextButton(onOutside) { Text("Open in the phone's browser") } },
            dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        )
    }
}

/** A page's link for another app (mail, a phone number, an app's store page): followed only when the reader agrees. */
@Composable
fun OutsideDialog(url: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val shown = if (url.startsWith("intent:", ignoreCase = true)) "a link for another app" else "“" + url.take(80) + (if (url.length > 80) "…" else "") + "”"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open in another app?") },
        text = { Text("The page wants to open $shown outside Booklark.") },
        confirmButton = { TextButton(onOpen) { Text("Open") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Keeps an archive.org book in Borrowed with the loan's length, or takes it out. */
@Composable
fun BorrowDialog(b: BorrowView, covers: ImageLoader?, onAdd: (Long) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var length by remember(b.current) {
        mutableLongStateOf(b.current?.let { if (it.until - it.added > ArchiveLoans.HOUR * 2) ArchiveLoans.FORTNIGHT else ArchiveLoans.HOUR } ?: ArchiveLoans.HOUR)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (b.current != null) "In Borrowed" else "Add to Borrowed") },
        text = {
            Column {
                when {
                    b.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Looking the book up…")
                    }
                    b.error != null -> Text(b.error, color = MaterialTheme.colorScheme.error)
                    else -> {
                        val book = b.book!!
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            WebBookCover(InternetArchive.coverOf(book.id), book.title, book.authors, covers, Modifier.width(48.dp).height(68.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                if (book.authors.isNotEmpty()) Text(
                                    book.authors.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text("The loan you took on this page", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for ((label, value) in listOf("1 hour" to ArchiveLoans.HOUR, "14 days" to ArchiveLoans.FORTNIGHT)) {
                            Row(
                                Modifier.fillMaxWidth().selectable(length == value, role = Role.RadioButton) { length = value }.padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(length == value, null)
                                Spacer(Modifier.width(8.dp))
                                Text(label)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Borrow the book on archive.org first. Booklark only keeps it at hand with the time its loan " +
                                "ends; it is read on archive.org, and nothing of it is stored on the phone.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onAdd(length) }, enabled = b.book != null) { Text(if (b.current != null) "Update" else "Add") }
        },
        dismissButton = {
            Row {
                if (b.current != null) TextButton(onRemove) { Text("Remove") }
                TextButton(onDismiss) { Text("Cancel") }
            }
        },
    )
}
