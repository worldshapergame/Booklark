package com.brainiac.booklark.ui.library

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.TableRows
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.DriveFolderUpload
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.HeartBroken
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.R
import com.brainiac.booklark.ui.audiobook.AudiobooksDialog
import com.brainiac.booklark.ui.scan.ScanBanner
import com.brainiac.booklark.ui.sources.DownloadBanner
import com.brainiac.booklark.ui.sources.FindBooksDialog
import com.brainiac.booklark.ui.browser.BorrowedRow
import com.brainiac.booklark.ui.browser.BrowserDialog
import com.brainiac.booklark.ui.browser.minuteClock
import com.brainiac.booklark.core.sources.ArchiveLoans
import com.brainiac.booklark.core.sources.InternetArchive
import com.brainiac.booklark.ui.scan.ScanDialog
import com.brainiac.booklark.ui.scan.ScanStart
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.Public
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.brainiac.booklark.ui.audiobook.MakeAudiobookDialog
import com.brainiac.booklark.data.BackupManifest
import com.brainiac.booklark.data.BackupState
import androidx.compose.ui.platform.LocalContext
import android.net.Uri
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.BookStatus
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.data.ImportState
import com.brainiac.booklark.data.LibrarySort
import com.brainiac.booklark.data.LibraryView
import com.brainiac.booklark.data.ShelfWood
import com.brainiac.booklark.data.ThemeMode
import com.brainiac.booklark.data.FolderEntity
import com.brainiac.booklark.data.LoanEntity
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private sealed interface LibDialog {
    data object NewFolder : LibDialog
    data class Rename(val id: Long, val name: String) : LibDialog
    data object Delete : LibDialog
    data object Move : LibDialog
    data object Cover : LibDialog
    data class Backup(val filesSize: Long?) : LibDialog
    data class Restore(val uri: Uri, val manifest: BackupManifest) : LibDialog
    /** A book whose file isn't on this phone was tapped. */
    data class Missing(val book: BookEntity) : LibDialog
}

private val ShelfBar = Color(0xFF1A120C)
private val ShelfInk = Color(0xFFF1E6CC)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(model: LibraryModel, graph: AppGraph, onOpenBook: (Long) -> Unit) {
    val ui by model.ui.collectAsStateWithLifecycle()
    val missing by model.missing.collectAsStateWithLifecycle()
    val imports by graph.importer.state.collectAsStateWithLifecycle()
    val backing by graph.backups.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val message by model.message.collectAsStateWithLifecycle()
    val drag = remember { DragDropState() }
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<LibDialog?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var about by rememberSaveable { mutableStateOf(false) }
    var mods by rememberSaveable { mutableStateOf(false) }
    var voices by rememberSaveable { mutableStateOf(false) }
    var booksPlace by rememberSaveable { mutableStateOf(false) }
    var audiobooks by rememberSaveable { mutableStateOf(false) }
    var audiobookOf by rememberSaveable { mutableStateOf<Long?>(null) }
    var scanning by rememberSaveable { mutableStateOf<ScanStart?>(null) }
    var scanningBook by rememberSaveable { mutableStateOf<Long?>(null) }
    var finding by rememberSaveable { mutableStateOf(false) }
    // the browser open at an address ("" for its page of book sites), with a note above it
    var browsing by rememberSaveable { mutableStateOf<String?>(null) }
    var browsingNote by rememberSaveable { mutableStateOf<String?>(null) }
    var unborrowing by remember { mutableStateOf<LoanEntity?>(null) }
    val loans by graph.loans.all.collectAsStateWithLifecycle(emptyList())
    val now = minuteClock()
    val downloads by remember { graph.bookDownloads.showing() }.collectAsStateWithLifecycle(emptyList())
    val makingScans by remember { graph.scans.making() }.collectAsStateWithLifecycle(emptyList())
    // a single book selected that was made by scanning, and isn't being made now: pages can be added to it
    val oneBook = (ui.selection.singleOrNull() as? ItemKey.BookKey)?.id
    val scannedBook by produceState<Long?>(null, oneBook) {
        value = oneBook?.takeIf { withContext(Dispatchers.IO) { graph.scans.store.hasScan(it) } }
    }
    val snackbar = remember { SnackbarHostState() }
    val coversDir = graph.storage.covers
    val shelf = ui.settings.libraryView == LibraryView.SHELF && !searching
    val coverWidth = (92 * ui.settings.coverScale / 100).dp

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { graph.importer.importUris(it, ui.folder) }
    // the book whose file is being picked again (it isn't on this phone)
    var fileFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val pickFileFor = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = fileFor
        fileFor = null
        if (uri != null && id != null) graph.importer.bringBack(id, uri)
    }
    fun openBook(b: BookEntity) = if (b.id in missing) dialog = LibDialog.Missing(b) else onOpenBook(b.id)
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { u -> graph.importer.importTree(u, ui.folder) } }
    var backupWithFiles by rememberSaveable { mutableStateOf(true) }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let { graph.backUp(context, it, backupWithFiles) }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { u -> scope.launch {
            val m = graph.peekBackup(context, u)
            if (m == null) snackbar.showSnackbar("That file isn't a Booklark backup") else dialog = LibDialog.Restore(u, m)
        } }
    }

    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); model.message.value = null } }

    BackHandler(enabled = ui.selection.isNotEmpty() || searching || ui.folder != null) {
        when {
            ui.selection.isNotEmpty() -> model.clearSelection()
            searching -> { searching = false; model.setQuery("") }
            else -> model.up()
        }
    }

    fun selectedFolders() = ui.selection.filterIsInstance<ItemKey.FolderKey>().map { it.id }.toSet()

    val slot: ItemSlot = { item, mod ->
        val folderId = (item as? ShelfItem.Folder)?.folder?.id
        if (folderId != null) DisposableEffect(folderId) { onDispose { drag.targets.remove(DropTarget(folderId)) } }
        ShelfThing(
            item, coversDir, selected = item.key in ui.selection,
            hover = folderId != null && drag.hover == DropTarget(folderId),
            modifier = mod
                .then(if (folderId != null) Modifier.dropTarget(drag, DropTarget(folderId)) else Modifier)
                .graphicsLayer { alpha = if (drag.dragging.any { it.key == item.key }) 0.35f else 1f }
                .shelfGestures(
                    drag, item.key,
                    onTap = {
                        if (ui.selection.isNotEmpty()) model.toggle(item.key)
                        else when (item) {
                            is ShelfItem.Folder -> model.open(item.folder.id)
                            is ShelfItem.Book -> openBook(item.book)
                        }
                    },
                    onLongPress = { model.select(item.key) },
                    items = { if (item.key in ui.selection) ui.items.filter { it.key in ui.selection } else listOf(item) },
                    forbidden = {
                        val carried = if (item.key in ui.selection) selectedFolders() else setOfNotNull(folderId)
                        carried.flatMap { ui.library.tree.subtree(it) }.toSet()
                    },
                    onDrop = { carried, target -> model.move(carried.map { it.key }, target.folder) },
                ),
        )
    }

    val header: @Composable () -> Unit = {
        Column {
            // never zero-height: the list anchors on its first item, so a growing header stays in view
            Spacer(Modifier.height(1.dp))
            ContinueReading(ui.reading, coversDir, ::openBook, onShelf = shelf)
            if (ui.folder == null && !searching) BorrowedRow(
                loans, now, graph.webCovers, onShelf = shelf,
                onOpen = { loan ->
                    if (loan.until > now) {
                        browsingNote = null
                        browsing = ArchiveLoans.readerOf(loan.item)
                    } else {
                        browsingNote = "The loan of “${loan.title}” has ended. Borrow it again here, then add it to Borrowed once more."
                        browsing = InternetArchive.pageOf(loan.item)
                    }
                },
                onRemove = { unborrowing = it },
            )
            if (ui.loaded && ui.items.isEmpty() && ui.query.isBlank()) EmptyShelf(shelf, ui.folder == null, { pickFiles.launch(arrayOf("*/*")) }, { pickFolder.launch(null) })
            if (ui.query.isNotBlank() && ui.items.isEmpty()) Text("No books match “${ui.query}”", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    CompositionLocalProvider(LocalDefaultCover provides ui.settings.defaultCover, LocalMissingBooks provides missing) { Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                if (ui.selection.isNotEmpty()) SelectionBar(
                    count = ui.selection.size,
                    oneFolder = ui.selection.singleOrNull() as? ItemKey.FolderKey,
                    onClose = model::clearSelection, onAll = model::selectAll,
                    onMove = { dialog = LibDialog.Move }, onDelete = { dialog = LibDialog.Delete },
                    hasBooks = ui.selection.any { it is ItemKey.BookKey },
                    onFavorite = { model.setFavorite(ui.selection, it) },
                    onStatus = { model.setStatus(ui.selection, it) },
                    onCover = { dialog = LibDialog.Cover },
                    onRename = { k -> ui.library.tree[k.id]?.let { dialog = LibDialog.Rename(it.id, it.name) } },
                    onAudiobook = (ui.selection.singleOrNull() as? ItemKey.BookKey)?.let { k -> { audiobookOf = k.id } },
                    onAddPages = scannedBook?.takeIf { id -> makingScans.none { it.book == id } }?.let { id ->
                        { scanningBook = id; scanning = ScanStart.CAMERA; model.clearSelection() }
                    },
                ) else LibraryBar(
                    title = ui.path.lastOrNull()?.name ?: "Booklark",
                    inFolder = ui.folder != null, shelf = shelf, searching = searching, query = ui.query,
                    view = ui.settings.libraryView, sort = ui.settings.librarySort, defaultCover = ui.settings.defaultCover,
                    onBack = { model.up() },
                    onSearch = { searching = it; if (!it) model.setQuery("") }, onQuery = model::setQuery,
                    onView = { v -> scope.launch { graph.settings.setView(v) } },
                    onSort = { s -> scope.launch { graph.settings.setSort(s) } },
                    onWood = { w -> scope.launch { graph.settings.setWood(w) } },
                    onTheme = { t -> scope.launch { graph.settings.setTheme(t) } },
                    onCoverScale = { c -> scope.launch { graph.settings.setCoverScale(c) } },
                    onDefaultCover = { c -> scope.launch { graph.settings.setDefaultCover(c) } },
                    onBackup = {
                        dialog = LibDialog.Backup(null)
                        scope.launch { val size = graph.backups.filesSize(); if (dialog is LibDialog.Backup) dialog = LibDialog.Backup(size) }
                    },
                    onRestore = { openBackup.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    onAbout = { about = true },
                    onMods = { mods = true },
                    onVoices = { voices = true },
                    onAudiobooks = { audiobooks = true },
                    onPlace = { booksPlace = true },
                )
            },
            floatingActionButton = {
                if (ui.selection.isEmpty() && !searching) AddButton(
                    onFiles = { pickFiles.launch(arrayOf("*/*")) },
                    onFolder = { pickFolder.launch(null) },
                    onNewFolder = { dialog = LibDialog.NewFolder },
                    onScan = { scanningBook = null; scanning = ScanStart.CAMERA },
                    onPhotos = { scanningBook = null; scanning = ScanStart.PHOTOS },
                    onFind = { finding = true },
                    onBrowse = { browsingNote = null; browsing = "" },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = if (shelf) ShelfBar else MaterialTheme.colorScheme.background,
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (!searching) Breadcrumbs(ui.path, drag, shelf, model::open)
                ImportBanner(imports, shelf, graph.importer::clearFinished)
                BackupBanner(backing, shelf, graph.backups::clearFinished)
                ScanBanner(
                    makingScans,
                    container = if (shelf) Color(0xFF2B1E14) else MaterialTheme.colorScheme.surfaceContainerHigh,
                    content = if (shelf) ShelfInk else MaterialTheme.colorScheme.onSurface,
                )
                DownloadBanner(
                    downloads,
                    container = if (shelf) Color(0xFF2B1E14) else MaterialTheme.colorScheme.surfaceContainerHigh,
                    content = if (shelf) ShelfInk else MaterialTheme.colorScheme.onSurface,
                    onStop = graph.bookDownloads::stop, onDismiss = graph.bookDownloads::dismiss,
                )
                when {
                    searching -> ListView(ui.items, header, slot)
                    ui.settings.libraryView == LibraryView.SHELF -> ShelfView(ui.items, ui.settings.shelfWood, coverWidth, header, slot)
                    ui.settings.libraryView == LibraryView.GRID -> GridView(ui.items, coverWidth, header, slot)
                    else -> ListView(ui.items, header, slot)
                }
            }
        }
        DragPreview(drag, coversDir)
    } }

    if (about) AboutDialog { about = false }
    if (mods) ModsDialog(graph) { mods = false }
    if (voices) VoicesDialog(graph) { voices = false }
    if (booksPlace) BooksPlaceDialog(graph) { booksPlace = false }
    if (audiobooks) AudiobooksDialog(graph) { audiobooks = false }
    if (finding) FindBooksDialog(graph, ui.library, ui.folder, { finding = false }) { id -> finding = false; onOpenBook(id) }
    browsing?.let { start ->
        BrowserDialog(graph, ui.library, ui.folder, start.ifEmpty { null }, browsingNote, onClose = { browsing = null; browsingNote = null }) { id ->
            browsing = null; browsingNote = null; onOpenBook(id)
        }
    }
    unborrowing?.let { loan ->
        AlertDialog(
            onDismissRequest = { unborrowing = null },
            title = { Text("Take “${loan.title}” out of Borrowed?") },
            text = { Text("It only leaves this list. A loan that hasn't ended is returned on the book's page on archive.org.") },
            confirmButton = { TextButton({ unborrowing = null; scope.launch { graph.loans.remove(loan.item) } }) { Text("Take out") } },
            dismissButton = { TextButton({ unborrowing = null }) { Text("Cancel") } },
        )
    }
    scanning?.let { start ->
        ScanDialog(graph, ui.library, scanningBook, start, ui.folder) { scanning = null; scanningBook = null }
    }
    audiobookOf?.let { id ->
        val book by produceState<BookEntity?>(null, id) { value = graph.library.book(id) }
        book?.let { b -> MakeAudiobookDialog(graph, b, onClose = { audiobookOf = null }, onMade = { audiobookOf = null; model.clearSelection(); audiobooks = true }) }
    }
    when (val d = dialog) {
        LibDialog.NewFolder -> NameDialog("New folder", "", "Create", { dialog = null }) { model.newFolder(it); dialog = null }
        is LibDialog.Rename -> NameDialog("Rename folder", d.name, "Rename", { dialog = null }) { model.renameFolder(d.id, it); dialog = null; model.clearSelection() }
        LibDialog.Delete -> DeleteDialog(
            ui.selection.count { it is ItemKey.BookKey }, ui.selection.count { it is ItemKey.FolderKey }, { dialog = null },
        ) { withBooks -> model.delete(ui.selection, withBooks); dialog = null }
        LibDialog.Move -> MoveDialog(ui.library, selectedFolders(), { dialog = null }) { target -> model.move(ui.selection, target); dialog = null }
        LibDialog.Cover -> CoverDialog(
            ui.items.filterIsInstance<ShelfItem.Book>().map { it.book }.filter { ItemKey.BookKey(it.id) in ui.selection },
            graph.storage, ui.settings.defaultCover, { dialog = null },
            onMode = { mode -> model.setCoverMode(ui.selection, mode); dialog = null },
            onPage = { id, page -> model.usePageAsCover(id, page); dialog = null },
        )
        is LibDialog.Backup -> BackupDialog(ui.library.books.size, d.filesSize, { dialog = null }) { withFiles ->
            dialog = null
            backupWithFiles = withFiles
            saveBackup.launch(backupFileName())
        }
        is LibDialog.Restore -> RestoreDialog(d.manifest, { dialog = null }) { withSettings ->
            dialog = null
            graph.restore(context, d.uri, withSettings)
        }
        is LibDialog.Missing -> MissingBookDialog(d.book, { dialog = null }) {
            dialog = null
            fileFor = d.book.id
            pickFileFor.launch(arrayOf("*/*"))
        }
        null -> {}
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryBar(
    title: String, inFolder: Boolean, shelf: Boolean, searching: Boolean, query: String,
    view: LibraryView, sort: LibrarySort, defaultCover: CoverMode,
    onBack: () -> Unit, onSearch: (Boolean) -> Unit, onQuery: (String) -> Unit,
    onView: (LibraryView) -> Unit, onSort: (LibrarySort) -> Unit, onWood: (ShelfWood) -> Unit,
    onTheme: (ThemeMode) -> Unit, onCoverScale: (Int) -> Unit, onDefaultCover: (CoverMode) -> Unit,
    onBackup: () -> Unit = {}, onRestore: () -> Unit = {}, onAbout: () -> Unit = {}, onMods: () -> Unit = {},
    onVoices: () -> Unit = {}, onAudiobooks: () -> Unit = {}, onPlace: () -> Unit = {},
) {
    var sortMenu by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val colors = if (shelf) TopAppBarDefaults.topAppBarColors(containerColor = ShelfBar, titleContentColor = ShelfInk,
        navigationIconContentColor = ShelfInk, actionIconContentColor = ShelfInk) else TopAppBarDefaults.topAppBarColors()
    TopAppBar(
        colors = colors,
        navigationIcon = {
            when {
                searching -> IconButton({ onSearch(false) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close search") }
                inFolder -> IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up") }
                else -> Icon(painterResource(R.drawable.ic_booklark_mark), null, Modifier.padding(horizontal = 12.dp).size(28.dp))
            }
        },
        title = {
            if (searching) TextField(
                query, onQuery, placeholder = { Text("Title, author or series") }, singleLine = true,
                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent),
                modifier = Modifier.fillMaxWidth(),
            ) else Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        actions = {
            if (!searching) {
                IconButton({ onSearch(true) }) { Icon(Icons.Default.Search, "Search") }
                val next = LibraryView.entries[(view.ordinal + 1) % LibraryView.entries.size]
                IconButton({ onView(next) }) {
                    Icon(when (next) { LibraryView.SHELF -> Icons.Default.TableRows; LibraryView.GRID -> Icons.Default.GridView; LibraryView.LIST -> Icons.AutoMirrored.Filled.ViewList }, "Show as ${next.name.lowercase()}")
                }
                Box {
                    IconButton({ sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        for (s in LibrarySort.entries) DropdownMenuItem(
                            text = { Text((if (s == sort) "✓ " else "    ") + when (s) {
                                LibrarySort.RECENT -> "Recently read"; LibrarySort.TITLE -> "Title"; LibrarySort.AUTHOR -> "Author and series"
                                LibrarySort.ADDED -> "Recently added"; LibrarySort.PROGRESS -> "Progress"
                            }) },
                            onClick = { onSort(s); sortMenu = false },
                        )
                    }
                }
                Box {
                    IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(more, { more = false }) {
                        Text("Shelf wood", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                        for (w in ShelfWood.entries) DropdownMenuItem({ Text(w.name.lowercase().replaceFirstChar { it.uppercase() }) }, { onWood(w); more = false })
                        HorizontalDivider()
                        Text("Covers", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                        for ((label, v) in listOf("Small" to 80, "Medium" to 100, "Large" to 130)) DropdownMenuItem({ Text(label) }, { onCoverScale(v); more = false })
                        for ((label, m) in listOf("Show the book's cover" to CoverMode.FIRST_PAGE, "Show a title cover" to CoverMode.TITLE))
                            DropdownMenuItem({ Text((if (m == defaultCover) "✓ " else "    ") + label) }, { onDefaultCover(m); more = false })
                        HorizontalDivider()
                        Text("Theme", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                        for (t in ThemeMode.entries) DropdownMenuItem({ Text(when (t) { ThemeMode.SYSTEM -> "Like the phone"; ThemeMode.LIGHT -> "Light"; ThemeMode.DARK -> "Dark" }) }, { onTheme(t); more = false })
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Back up everything") }, { more = false; onBackup() }, leadingIcon = { Icon(Icons.Outlined.Backup, null) })
                        DropdownMenuItem({ Text("Bring back a backup") }, { more = false; onRestore() }, leadingIcon = { Icon(Icons.Outlined.Restore, null) })
                        DropdownMenuItem({ Text("Where books are kept") }, { more = false; onPlace() }, leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) })
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Audiobooks") }, { more = false; onAudiobooks() }, leadingIcon = { Icon(Icons.Outlined.Headphones, null) })
                        DropdownMenuItem({ Text("Voices and models") }, { more = false; onVoices() }, leadingIcon = { Icon(Icons.Outlined.RecordVoiceOver, null) })
                        DropdownMenuItem({ Text("Mods") }, { more = false; onMods() }, leadingIcon = { Icon(Icons.Outlined.Extension, null) })
                        DropdownMenuItem({ Text("About Booklark") }, { more = false; onAbout() }, leadingIcon = { Icon(Icons.Outlined.Info, null) })
                    }
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(
    count: Int, oneFolder: ItemKey.FolderKey?, hasBooks: Boolean, onClose: () -> Unit, onAll: () -> Unit, onMove: () -> Unit,
    onDelete: () -> Unit, onFavorite: (Boolean) -> Unit, onStatus: (Int) -> Unit, onCover: () -> Unit, onRename: (ItemKey.FolderKey) -> Unit,
    /** Set when a single book is selected. */
    onAudiobook: (() -> Unit)? = null,
    /** Set when a single book made by scanning is selected. */
    onAddPages: (() -> Unit)? = null,
) {
    var more by remember { mutableStateOf(false) }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, "Done") } },
        title = { Text("$count selected") },
        actions = {
            IconButton(onAll) { Icon(Icons.Default.SelectAll, "Select all") }
            IconButton(onMove) { Icon(Icons.AutoMirrored.Filled.DriveFileMove, "Move") }
            IconButton(onDelete) { Icon(Icons.Default.Delete, "Delete") }
            Box {
                IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(more, { more = false }) {
                    val close = { more = false }
                    if (oneFolder != null) MenuItem("Rename", Icons.Default.Edit, close) { onRename(oneFolder) }
                    if (hasBooks) {
                        MenuItem("Cover…", Icons.Outlined.Image, close, onCover)
                        MenuItem("Add to favourites", Icons.Default.FavoriteBorder, close) { onFavorite(true) }
                        MenuItem("Remove from favourites", Icons.Outlined.HeartBroken, close) { onFavorite(false) }
                        MenuItem("Mark as finished", Icons.Default.DoneAll, close) { onStatus(BookStatus.FINISHED) }
                        MenuItem("Mark as unread", Icons.Outlined.MarkEmailUnread, close) { onStatus(BookStatus.NEW) }
                    }
                    onAudiobook?.let { MenuItem("Make an audiobook", Icons.Outlined.Headphones, close, it) }
                    onAddPages?.let { MenuItem("Add scanned pages", Icons.Outlined.DocumentScanner, close, it) }
                }
            }
        },
    )
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, close: () -> Unit, action: () -> Unit) =
    DropdownMenuItem({ Text(label) }, { close(); action() }, leadingIcon = { Icon(icon, null) })

/** Library › Fiction › Fantasy: tap to go there, or drop things on it to move them there. */
@Composable
private fun Breadcrumbs(path: List<FolderEntity>, drag: DragDropState, shelf: Boolean, onOpen: (Long?) -> Unit) {
    if (path.isEmpty() && !drag.active) return
    val ink = if (shelf) ShelfInk else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().background(if (shelf) ShelfBar else MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val crumbs = listOf<Pair<Long?, String>>(null to "Library") + path.map { it.id to it.name }
        crumbs.forEachIndexed { i, (id, name) ->
            val target = DropTarget(id)
            DisposableEffect(target) { onDispose { drag.targets.remove(target) } }
            val hover = drag.hover == target
            Text(
                name,
                modifier = Modifier.dropTarget(drag, target).clip(RoundedCornerShape(12.dp))
                    .background(if (hover) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else Color.Transparent)
                    .clickable { onOpen(id) }.padding(horizontal = 10.dp, vertical = 6.dp),
                color = if (i == crumbs.lastIndex) ink else ink.copy(alpha = 0.7f),
                style = MaterialTheme.typography.labelLarge,
            )
            if (i < crumbs.lastIndex) Text("›", color = ink.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun AddButton(onFiles: () -> Unit, onFolder: () -> Unit, onNewFolder: () -> Unit, onScan: () -> Unit, onPhotos: () -> Unit, onFind: () -> Unit, onBrowse: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton({ open = true }, containerColor = MaterialTheme.colorScheme.secondaryContainer) { Icon(Icons.Default.Add, "Add") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Find books") }, { open = false; onFind() }, leadingIcon = { Icon(Icons.Outlined.TravelExplore, null) })
            DropdownMenuItem({ Text("Browse book sites") }, { open = false; onBrowse() }, leadingIcon = { Icon(Icons.Outlined.Public, null) })
            DropdownMenuItem({ Text("Import books") }, { open = false; onFiles() }, leadingIcon = { Icon(Icons.Outlined.FileOpen, null) })
            DropdownMenuItem({ Text("Import a folder with its subfolders") }, { open = false; onFolder() }, leadingIcon = { Icon(Icons.Outlined.DriveFolderUpload, null) })
            DropdownMenuItem({ Text("Scan pages with the camera") }, { open = false; onScan() }, leadingIcon = { Icon(Icons.Outlined.DocumentScanner, null) })
            DropdownMenuItem({ Text("Make a book from photos") }, { open = false; onPhotos() }, leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) })
            DropdownMenuItem({ Text("New folder") }, { open = false; onNewFolder() }, leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) })
        }
    }
}

@Composable
private fun ImportBanner(s: ImportState, shelf: Boolean, onDismiss: () -> Unit) {
    AnimatedVisibility(s.running || s.done > 0) {
        Surface(color = if (shelf) Color(0xFF2B1E14) else MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = if (shelf) ShelfInk else MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (s.running) {
                    Text("Importing ${s.done + 1} of ${s.total}" + (s.current?.let { " · $it" } ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator({ if (s.total == 0) 0f else s.done / s.total.toFloat() }, Modifier.fillMaxWidth())
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(listOfNotNull(
                            "Added ${s.added} ${if (s.added == 1) "book" else "books"}".takeIf { s.added > 0 || s.restored == 0 },
                            s.restored.takeIf { it > 0 }?.let { "$it brought back" },
                            s.duplicates.takeIf { it > 0 }?.let { "$it already in the library" },
                            s.failed.size.takeIf { it > 0 }?.let { "$it could not be read" },
                        ).joinToString(" · "), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onDismiss) { Text("OK") }
                    }
                    for (f in s.failed.take(3)) Text(f, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun BackupBanner(s: BackupState, shelf: Boolean, onDismiss: () -> Unit) {
    AnimatedVisibility(s.running || s.result != null) {
        Surface(color = if (shelf) Color(0xFF2B1E14) else MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = if (shelf) ShelfInk else MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                if (s.running) {
                    Text(
                        (if (s.restoring) "Bringing back the backup" else "Backing up") + if (s.total > 0) " · ${s.done} of ${s.total} files" else "",
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (s.total > 0) LinearProgressIndicator({ s.done / s.total.toFloat() }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.result.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = if (s.failed) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                    TextButton(onDismiss) { Text("OK") }
                }
            }
        }
    }
}

@Composable
private fun EmptyShelf(shelf: Boolean, top: Boolean, onFiles: () -> Unit, onFolder: () -> Unit) {
    val ink = if (shelf) ShelfInk else MaterialTheme.colorScheme.onBackground
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (top) "Your shelves are empty" else "This folder is empty", style = MaterialTheme.typography.titleLarge, color = ink)
        Spacer(Modifier.height(6.dp))
        Text("Add PDF, EPUB, MOBI, FB2, DjVu, comics, Office files and more.", style = MaterialTheme.typography.bodyMedium, color = ink.copy(alpha = 0.75f))
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onFiles) { Text("Import books") }
            OutlinedButton(onFolder) { Text("Import a folder", color = ink) }
        }
    }
}

/** What is being dragged, following the finger. */
@Composable
private fun DragPreview(drag: DragDropState, coversDir: File) {
    val first = drag.dragging.firstOrNull() ?: return
    val density = LocalDensity.current
    val w = 88.dp
    Box(
        Modifier.offset { IntOffset((drag.pointer.x - drag.grab.x).roundToInt(), (drag.pointer.y - drag.grab.y).roundToInt()) }
            .width(w).graphicsLayer { scaleX = 1.08f; scaleY = 1.08f; rotationZ = -3f; alpha = 0.92f },
    ) {
        ShelfThing(first, coversDir, selected = false, hover = false, modifier = Modifier.fillMaxWidth())
        if (drag.dragging.size > 1) {
            Box(Modifier.align(Alignment.TopEnd).offset(8.dp, (-8).dp).size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center) {
                Text("${drag.dragging.size}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    density.hashCode()
}
