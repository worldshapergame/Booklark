package com.brainiac.booklark.ui.sources

import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.core.sources.BookFile
import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.core.sources.CatalogException
import com.brainiac.booklark.core.sources.CatalogMix
import com.brainiac.booklark.core.sources.CatalogPage
import com.brainiac.booklark.core.sources.Opds
import com.brainiac.booklark.data.Library
import com.brainiac.booklark.sources.BookDownloads
import com.brainiac.booklark.sources.Catalog
import com.brainiac.booklark.sources.Catalogs
import com.brainiac.booklark.sources.DownloadRequest
import com.brainiac.booklark.ui.browser.BrowserDialog
import com.brainiac.booklark.ui.library.GeneratedCover
import com.brainiac.booklark.ui.library.MoveDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.Locale

/** What the Find books page shows. */
data class FindView(
    val catalogs: List<Catalog>,
    val catalog: Catalog,
    val query: String = "",
    val searchable: Boolean = true,
    val heading: String? = null,
    val entries: List<CatalogEntry> = emptyList(),
    val loading: Boolean = false,
    val more: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    /** Inside a section, with a way back. */
    val deep: Boolean = false,
)

/** A book shown in its sheet: as the list gave it, then whole once its page has come. */
data class BookView(
    val entry: CatalogEntry,
    val full: CatalogEntry? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** The catalogue it is from (for its sign-in when downloading). */
    val source: Catalog? = null,
) {
    val book get() = full ?: entry
}

/**
 * The page's working: which catalogue, what was searched, the lists opened (to go back through them), the book
 * whose sheet is open.
 */
class FindBooksModel(private val catalogs: Catalogs, private val scope: CoroutineScope) {
    /** A list on show, and the catalogue it is from ([Catalog.ALL] for a search of them all). */
    private class Shown(val heading: String?, val entries: List<CatalogEntry>, val next: String?, val source: Catalog)

    var catalog by mutableStateOf(Catalog.ALL); private set
    var query by mutableStateOf("")
    private var searchable by mutableStateOf(true)
    private var stack by mutableStateOf(listOf<Shown>())
    private var loading by mutableStateOf(false)
    private var loadingMore by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    var book by mutableStateOf<BookView?>(null)
    private var job: Job? = null
    private var again: (() -> Unit)? = null
    var started = false; private set

    fun view(list: List<Catalog>) = FindView(
        listOf(Catalog.ALL) + list, catalog, query, searchable, stack.lastOrNull()?.heading, stack.lastOrNull()?.entries.orEmpty(),
        loading, stack.lastOrNull()?.next != null, loadingMore, error, stack.size > 1,
    )

    val deep get() = stack.size > 1

    fun pick(c: Catalog) {
        started = true
        catalog = c
        query = ""
        searchable = catalogs.canSearch(c)
        stack = emptyList()
        // all of them start with what Gutenberg's readers download most, until something is searched
        if (c.kind == Catalog.Kind.ALL) load(replace = true, heading = "Most downloaded on Project Gutenberg", Catalog.GUTENBERG) { catalogs.start(Catalog.GUTENBERG) }
        else load(replace = true, heading = null, c) { catalogs.start(c) }
    }

    fun search() {
        val words = query.trim()
        if (words.isEmpty() || !searchable) return
        val c = catalog
        load(replace = true, heading = "Found for “$words”", c) { catalogs.search(c, words) }
    }

    /** The catalogue [entry] is from: the one it names (in a search of them all), else the list's. */
    private fun sourceOf(entry: CatalogEntry) = entry.source?.let(catalogs::get) ?: stack.lastOrNull()?.source ?: catalog

    fun open(entry: CatalogEntry) {
        val c = sourceOf(entry)
        if (catalogs.leadsToBook(c, entry)) return show(entry, c)
        val section = entry.section ?: return
        load(replace = false, heading = entry.title, c) { catalogs.page(c, section) }
    }

    fun more() {
        val top = stack.lastOrNull() ?: return
        val next = top.next ?: return
        if (loadingMore || loading) return
        val c = top.source
        loadingMore = true
        error = null
        again = { more() }
        job = scope.launch {
            try {
                val page = catalogs.page(c, next)
                val entries = if (c.kind == Catalog.Kind.ALL) CatalogMix.mix(listOf(page.entries), top.entries) else (top.entries + page.entries).distinctBy { it.id }
                if (stack.lastOrNull() === top) stack = stack.dropLast(1) + Shown(top.heading, entries, page.next, c)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error = message(e)
            } finally { loadingMore = false }
        }
    }

    /** Back one step: out of a section. False when there is nothing to go back from (the page closes). */
    fun back(): Boolean {
        if (stack.size <= 1) return false
        job?.cancel()
        loading = false; loadingMore = false; error = null
        stack = stack.dropLast(1)
        return true
    }

    fun retry() { again?.invoke() }

    fun show(entry: CatalogEntry, source: Catalog = sourceOf(entry)) {
        val complete = entry.isBook && entry.details == null && (entry.files.isNotEmpty() || entry.borrowable)
        book = BookView(entry, if (complete) entry else null, loading = !complete, source = source)
        if (complete) return
        scope.launch {
            book = try {
                BookView(entry, catalogs.details(source, entry), source = source)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                BookView(entry, error = message(e), source = source)
            }.takeIf { book?.entry == entry } ?: return@launch
        }
    }

    private fun load(replace: Boolean, heading: String?, source: Catalog, fetch: suspend () -> CatalogPage?) {
        job?.cancel()
        loading = true
        error = null
        again = { load(replace, heading, source, fetch) }
        job = scope.launch {
            try {
                val page = fetch()
                // a section that is a single book (a short entry's whole one) opens as that book
                val single = page?.takeIf { !replace && it.title == null }?.let { Opds.singleBook(it) }
                when {
                    single != null -> book = BookView(single, single, source = source)
                    page == null -> stack = emptyList()
                    else -> {
                        val shown = Shown(heading ?: page.title, page.entries, page.next, source)
                        stack = if (replace) listOf(shown) else stack + shown
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error = message(e)
            } finally { loading = false }
        }
    }

    private fun message(e: Exception) = (e as? CatalogException)?.message ?: "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
}

/** Find books, over the whole screen: the catalogues, their lists and searches, and a book's sheet to download it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindBooksDialog(graph: AppGraph, library: Library, startFolder: Long?, onClose: () -> Unit, onOpenBook: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val model = remember { FindBooksModel(graph.catalogs, scope) }
    val list by graph.catalogs.list.collectAsStateWithLifecycle()
    var folder by remember { mutableStateOf(startFolder) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Catalog?>(null) }
    var choosingFolder by remember { mutableStateOf(false) }
    // a book's page on its site (to borrow it, or see it there), in Booklark's browser
    var web by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (!model.started) model.pick(model.catalog) }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler(model.deep) { model.back() }
        FindBooksScreen(
            model.view(list), covers = graph.webCovers,
            onClose = onClose, onBack = { model.back() }, onPick = model::pick, onRemove = { removing = it },
            onQuery = { model.query = it }, onSearch = model::search, onOpen = model::open, onMore = model::more,
            onRetry = model::retry, onAdd = { adding = true },
        )
        model.book?.let { b ->
            val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet({ model.book = null }, sheetState = sheet) {
                var chosen by remember(b.book.id) { mutableIntStateOf(0) }
                val file = b.book.files.getOrNull(chosen)
                val download by remember(file?.url) { file?.let { graph.bookDownloads.of(it.url) } ?: flowOf(null) }.collectAsStateWithLifecycle(null)
                BookSheet(
                    b, chosen, { chosen = it }, download, folderName(library, folder), covers = graph.webCovers,
                    onFolder = { choosingFolder = true },
                    onDownload = {
                        val f = file ?: return@BookSheet
                        graph.bookDownloads.start(DownloadRequest(f.url, b.book.title, b.book.authors, b.book.language, f.format, folder, (b.source ?: model.catalog).id))
                    },
                    onStop = { download?.let { graph.bookDownloads.stop(it.id) } },
                    onOpenBook = { id -> model.book = null; onOpenBook(id) },
                    onWeb = { url -> web = url },
                    onRetry = { model.show(b.entry, b.source ?: model.catalog) },
                )
            }
        }
        if (adding) AddCatalogDialog(
            onDismiss = { adding = false },
            onAdd = { url, user, password ->
                val c = graph.catalogs.add(url, user, password)
                adding = false
                model.pick(c)
            },
        )
        removing?.let { c ->
            AlertDialog(
                onDismissRequest = { removing = null },
                title = { Text("Remove ${c.name}?") },
                text = { Text("Its address" + (if (c.user != null) " and sign-in are" else " is") + " forgotten. Books downloaded from it stay in the library.") },
                confirmButton = {
                    TextButton({
                        removing = null
                        scope.launch { graph.catalogs.remove(c); if (model.catalog.id == c.id) model.pick(Catalog.ALL) }
                    }) { Text("Remove") }
                },
                dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
            )
        }
        if (choosingFolder) MoveDialog(library, emptySet(), { choosingFolder = false }, title = "Download into") { picked ->
            folder = picked; choosingFolder = false
        }
        web?.let { url ->
            BrowserDialog(graph, library, folder, url, onClose = { web = null }) { id -> web = null; model.book = null; onOpenBook(id) }
        }
    }
}

internal fun folderName(library: Library, folder: Long?): String =
    if (folder == null) "Library" else library.tree.pathTo(folder).joinToString(" › ") { it.name }.ifEmpty { "Library" }

/** The page's face: the catalogues as chips, the search field, and the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindBooksScreen(
    view: FindView, covers: ImageLoader?,
    onClose: () -> Unit, onBack: () -> Unit, onPick: (Catalog) -> Unit, onRemove: (Catalog) -> Unit,
    onQuery: (String) -> Unit, onSearch: () -> Unit, onOpen: (CatalogEntry) -> Unit, onMore: () -> Unit,
    onRetry: () -> Unit, onAdd: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(if (view.deep) view.heading ?: view.catalog.name else "Find books", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (view.deep) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    else IconButton(onClose) { Icon(Icons.Default.Close, "Close") }
                },
                actions = { IconButton(onAdd) { Icon(Icons.Outlined.Add, "Add a catalogue") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(view.catalogs, key = { it.id }) { c ->
                    FilterChip(
                        selected = c.id == view.catalog.id, onClick = { onPick(c) }, label = { Text(c.name) },
                        trailingIcon = if (c.own && c.id == view.catalog.id) {
                            { Icon(Icons.Default.Close, "Remove ${c.name}", Modifier.size(18.dp).clickable { onRemove(c) }) }
                        } else null,
                    )
                }
                item { AssistChip(onAdd, { Text("Add a catalogue") }, leadingIcon = { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)) }) }
            }
            if (view.searchable) OutlinedTextField(
                view.query, onQuery, Modifier.fillMaxWidth().padding(16.dp, 4.dp, 16.dp, 8.dp),
                placeholder = { Text(if (view.catalog.kind == Catalog.Kind.ALL) "Search every catalogue" else "Search ${view.catalog.name}") }, singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = if (view.query.isNotEmpty()) { { IconButton({ onQuery("") }) { Icon(Icons.Default.Close, "Clear") } } } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            ) else Note(notSearchable(view.catalog))
            if (view.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                if (!view.deep && view.heading != null && view.entries.isNotEmpty()) item {
                    Text(view.heading, Modifier.padding(16.dp, 8.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                view.error?.takeIf { view.entries.isEmpty() || !view.loadingMore }?.let { e -> if (view.entries.isEmpty()) item { Problem(e, onRetry) } }
                if (view.entries.isEmpty() && !view.loading && view.error == null) item { Empty(view) }
                itemsIndexed(view.entries, key = { i, e -> "$i:${e.id}" }) { i, e ->
                    // a search of them all says where each book is from
                    val from = e.source?.takeIf { view.catalog.kind == Catalog.Kind.ALL }?.let { id -> view.catalogs.firstOrNull { it.id == id }?.name }
                    if (e.isBook || e.details != null) BookRow(e, covers, from) { onOpen(e) } else SectionRow(e, covers, from) { onOpen(e) }
                    if (i == view.entries.lastIndex && view.more && view.error == null) LaunchedEffect(view.entries.size) { onMore() }
                }
                if (view.loadingMore) item {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
                }
                if (view.entries.isNotEmpty() && view.error != null) item { Problem(view.error, onRetry) }
            }
        }
    }
}

private fun notSearchable(c: Catalog) = when (c.kind) {
    Catalog.Kind.STANDARD_EBOOKS -> "Searching Standard Ebooks is for its patrons: add its catalogue with your patron e-mail (+). Its newest books are here for everyone."
    else -> "This catalogue doesn't say how to search it: browse its sections."
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(16.dp, 4.dp, 16.dp, 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Empty(view: FindView) {
    val (title, text) = when {
        view.heading?.startsWith("Found for") == true -> "Nothing found" to "Try fewer words, or another catalogue."
        view.catalog.kind == Catalog.Kind.ALL -> "Search every catalogue" to
            "Project Gutenberg, the Internet Archive, Open Library and catalogues you add, searched at once."
        view.catalog.kind == Catalog.Kind.ARCHIVE -> "Search the Internet Archive" to
            "Free books and old scans anyone may download, by title or author. Books it only lends are on its own site."
        view.catalog.kind == Catalog.Kind.OPEN_LIBRARY -> "Search Open Library" to
            "Books with a copy to read: free ones download from the Internet Archive, lent ones are borrowed on archive.org."
        else -> "Nothing here" to "This list is empty."
    }
    Column(Modifier.fillMaxWidth().padding(24.dp, 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Problem(message: String, onRetry: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp, 12.dp, 8.dp, 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, null, Modifier.padding(end = 8.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            TextButton(onRetry, Modifier.align(Alignment.End)) { Text("Try again") }
        }
    }
}

@Composable
private fun BookRow(e: CatalogEntry, covers: ImageLoader?, from: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                if (e.authors.isNotEmpty()) Text(e.authors.joinToString(", "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(e.year?.toString(), languageName(e.language), if (e.borrowable) "Lent" else null, from)
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        leadingContent = { WebBookCover(e.thumbnail ?: e.cover, e.title, e.authors, covers, Modifier.width(48.dp).height(72.dp)) },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun SectionRow(e: CatalogEntry, covers: ImageLoader?, from: String?, onClick: () -> Unit) {
    val text: (@Composable () -> Unit)? = e.summary?.let { s -> { Text(s, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
        ?: e.authors.takeIf { it.isNotEmpty() }?.let { a -> { Text(a.joinToString(", "), maxLines = 1) } }
    ListItem(
        headlineContent = { Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (from == null) text else {
            {
                Column {
                    text?.invoke()
                    Text(from, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        leadingContent = {
            if (e.thumbnail != null) WebBookCover(e.thumbnail, e.title, e.authors, covers, Modifier.width(48.dp).height(72.dp))
            else Icon(Icons.Outlined.Folder, null, Modifier.size(28.dp))
        },
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
    HorizontalDivider(Modifier.padding(start = 72.dp))
}

/** A cover from the web; a plain book shape while it comes, and one made like the library's when there is none. */
@Composable
internal fun WebBookCover(url: String?, title: String, authors: List<String>, covers: ImageLoader?, modifier: Modifier) {
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.clip(RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
        if (url == null || covers == null || failed) GeneratedCover(title, authors.firstOrNull(), Modifier.fillMaxSize())
        else {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.secondaryContainer) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Outlined.MenuBook, null, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
            }
            AsyncImage(url, title, covers, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { failed = true })
        }
    }
}

/** A size that never breaks between its number and its unit. */
internal fun fileSize(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes).replace(' ', '\u00A0')

private fun languageName(code: String?): String? = code?.takeIf { it.isNotBlank() }?.let { c ->
    Locale.forLanguageTag(c).getDisplayLanguage(Locale.getDefault()).takeIf { it.isNotBlank() && it != c }?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: c
}

/** A book's sheet: what it is, its files to choose from, and downloading it into a folder. */
@Composable
fun BookSheet(
    view: BookView, chosen: Int, onChoose: (Int) -> Unit, download: BookDownloads.Download?, folder: String, covers: ImageLoader?,
    onFolder: () -> Unit, onDownload: () -> Unit, onStop: () -> Unit, onOpenBook: (Long) -> Unit, onWeb: (String) -> Unit, onRetry: () -> Unit,
) {
    val context = LocalContext.current
    val b = view.book
    Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 24.dp)) {
        Row {
            WebBookCover(b.cover ?: b.thumbnail, b.title, b.authors, covers, Modifier.width(96.dp).height(144.dp))
            Column(Modifier.padding(start = 16.dp).weight(1f)) {
                Text(b.title, style = MaterialTheme.typography.titleLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (b.authors.isNotEmpty()) Text(b.authors.joinToString(", "), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val facts = listOfNotNull(b.year?.toString(), languageName(b.language))
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        when {
            view.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 20.dp))
            view.error != null -> Problem(view.error, onRetry)
            b.borrowable -> {
                Text(
                    "The Internet Archive lends this book: it is borrowed and read on archive.org, with a free account there. Booklark never keeps a copy; once you have borrowed it, Add to Borrowed on its page keeps it at the top of your library.",
                    Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium,
                )
                b.page?.let { p -> Button({ onWeb(p) }, Modifier.padding(top = 12.dp)) { Text("Borrow on archive.org") } }
            }
            b.files.isEmpty() -> Text("There is no file of it that Booklark opens.", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodyMedium)
            else -> {
                Text("Download", Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
                b.files.forEachIndexed { i, f -> FileRow(context, f, i == chosen) { onChoose(i) } }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Folder, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Into $folder", Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onFolder) { Text("Change") }
                }
                DownloadState(context, download, onDownload, onStop, onOpenBook)
            }
        }
        b.summary?.takeIf { !view.loading }?.let { s ->
            Text(s, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodyMedium)
        }
        b.page?.takeIf { !b.borrowable && !view.loading }?.let { p ->
            TextButton({ onWeb(p) }, Modifier.padding(top = 8.dp)) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.padding(end = 6.dp).size(18.dp))
                Text("Its page on the web")
            }
        }
    }
}

@Composable
private fun FileRow(context: Context, f: BookFile, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(f.format?.label, f.size?.let { fileSize(context, it) }).joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
            f.label?.takeIf { it != f.format?.label }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun DownloadState(context: Context, d: BookDownloads.Download?, onDownload: () -> Unit, onStop: () -> Unit, onOpenBook: (Long) -> Unit) {
    when (d?.state) {
        BookDownloads.Download.State.WAITING, BookDownloads.Download.State.RUNNING -> Column(Modifier.padding(top = 8.dp)) {
            if (d.total > 0) LinearProgressIndicator({ (d.done / d.total.toFloat()).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (d.state == BookDownloads.Download.State.WAITING) "Waiting for a connection"
                    else listOfNotNull("Downloading", fileSize(context, d.done).takeIf { d.done > 0 },
                        d.total.takeIf { it > 0 }?.let { "of " + fileSize(context, it) }).joinToString(" "),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onStop) { Text("Stop") }
            }
        }
        BookDownloads.Download.State.DONE -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("In the library", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            d.book?.let { id -> Button({ onOpenBook(id) }) { Text("Open") } }
        }
        BookDownloads.Download.State.FAILED -> Column(Modifier.padding(top = 8.dp)) {
            Text(d.message ?: "The download didn't finish", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onDownload, Modifier.padding(top = 8.dp)) { Text("Try again") }
        }
        null -> Button(onDownload, Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Icon(Icons.Outlined.Download, null, Modifier.padding(end = 8.dp))
            Text("Download")
        }
    }
}

/** Adding an OPDS catalogue: its address, and a user name and password when it asks for them. */
@Composable
fun AddCatalogDialog(onDismiss: () -> Unit, onAdd: suspend (String, String?, String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        title = { Text("Add a catalogue") },
        text = {
            AddCatalogFields(address, { address = it; error = null }, user, { user = it }, password, { password = it }, checking, error) {
                address = Catalog.STANDARD_EBOOKS_OPDS; error = null
            }
        },
        confirmButton = {
            TextButton(
                {
                    checking = true; error = null
                    scope.launch {
                        try { onAdd(address, user.ifBlank { null }, password.ifBlank { null }) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                            error = (e as? CatalogException)?.message ?: "It couldn't be read: ${e.message ?: e.javaClass.simpleName}"
                        } finally { checking = false }
                    }
                },
                enabled = address.isNotBlank() && !checking,
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onDismiss, enabled = !checking) { Text("Cancel") } },
    )
}

/** The add dialog's fields, apart (screenshots draw them in a card: a dialog's window doesn't settle there). */
@Composable
fun AddCatalogFields(
    address: String, onAddress: (String) -> Unit, user: String, onUser: (String) -> Unit, password: String, onPassword: (String) -> Unit,
    checking: Boolean, error: String?, onStandardEbooks: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "An OPDS catalogue: a library's, a book site's, or your own server's (Calibre, Kavita, Komga…).",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            address, onAddress, Modifier.fillMaxWidth(), label = { Text("Address") }, placeholder = { Text("https://…") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), enabled = !checking,
        )
        OutlinedTextField(user, onUser, Modifier.fillMaxWidth(), label = { Text("User name (if it asks)") }, singleLine = true, enabled = !checking)
        OutlinedTextField(
            password, onPassword, Modifier.fillMaxWidth(), label = { Text("Password (if it asks)") }, singleLine = true, enabled = !checking,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Text(
            "The password is kept sealed on this phone and sent only to the catalogue's own site.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onStandardEbooks, enabled = !checking) { Text("Standard Ebooks, for patrons (your e-mail as the user name)") }
        if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** Books being downloaded, and downloads that failed, at the top of the library. */
@Composable
fun DownloadBanner(downloads: List<BookDownloads.Download>, container: androidx.compose.ui.graphics.Color, content: androidx.compose.ui.graphics.Color, onStop: (java.util.UUID) -> Unit, onDismiss: (java.util.UUID) -> Unit) {
    val context = LocalContext.current
    androidx.compose.animation.AnimatedVisibility(downloads.isNotEmpty()) {
        Surface(color = container, contentColor = content) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                for (d in downloads.take(3)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val failed = d.state == BookDownloads.Download.State.FAILED
                        Text(
                            if (failed) "“${d.title}” wasn't downloaded" + (d.message?.let { ": $it" } ?: "")
                            else "Downloading “${d.title}”" + (if (d.total > 0) " · ${fileSize(context, d.done)} of ${fileSize(context, d.total)}" else ""),
                            Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                            color = if (failed) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified,
                        )
                        if (failed) TextButton({ onDismiss(d.id) }) { Text("OK") } else TextButton({ onStop(d.id) }) { Text("Stop") }
                    }
                    if (d.state != BookDownloads.Download.State.FAILED) {
                        if (d.total > 0) LinearProgressIndicator({ (d.done / d.total.toFloat()).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(bottom = 6.dp))
                        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 6.dp))
                    }
                }
            }
        }
    }
}
