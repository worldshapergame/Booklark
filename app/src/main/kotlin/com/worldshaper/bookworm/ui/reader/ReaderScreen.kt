package com.worldshaper.bookworm.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worldshaper.bookworm.AppGraph
import com.worldshaper.bookworm.core.reading.ReadingPosition
import com.worldshaper.bookworm.core.reading.Ribbon
import com.worldshaper.bookworm.data.BookEntity
import com.worldshaper.bookworm.data.BookmarkEntity
import com.worldshaper.bookworm.doc.MuBook
import com.worldshaper.bookworm.doc.TocEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Paper = Color(0xFFF7F1E3)
private val Desk = Color(0xFF2A2420)
private val Chrome = Color(0xF01F1915)
private val ChromeInk = Color(0xFFF1E6CC)
private val ChromeAccent = Color(0xFF8FD3AE)

/** A book opened for reading, laid out for this screen. */
private class OpenBook(val book: BookEntity, val mu: MuBook, val pages: Int, val start: Int, val ribbon: Int?, val toc: List<TocEntry>)

/**
 * The reader. A book opens at its progress ribbon when it has one, otherwise at the page you were last on.
 * Tap the left or right third to turn the page and the middle for the controls.
 */
@Composable
fun ReaderScreen(graph: AppGraph, bookId: Long, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    BoxWithConstraints(Modifier.fillMaxSize().background(Desk)) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        // reflowable books are laid out in dp-sized "points", so text has the same physical size on every screen
        val pageW = maxWidth.value; val pageH = maxHeight.value
        val opened by produceState<Result<OpenBook>?>(null, bookId, pageW, pageH) {
            var mu: MuBook? = null
            value = runCatching {
                val book = graph.library.book(bookId) ?: error("This book is no longer in the library")
                val m = MuBook.open(graph.storage, book).also { mu = it }
                m.layout(pageW, pageH, 17f)
                val pages = m.pageCount()
                val ribbon = ReadingPosition.parse(book.ribbon)?.let { m.pageOf(it) }?.coerceIn(0, (pages - 1).coerceAtLeast(0))
                val last = ReadingPosition.parse(book.position)?.let { m.pageOf(it) }
                graph.library.opened(bookId)
                OpenBook(book, m, pages, Ribbon.startPage(ribbon, last, pages), ribbon, runCatching { m.outline() }.getOrDefault(emptyList()))
            }
            awaitDispose { mu?.close() }
        }
        when (val r = opened) {
            null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            else -> r.fold(
                onSuccess = { Pages(graph, it, widthPx, onClose) },
                onFailure = { e ->
                    Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("This book couldn't be opened", color = Color.White, style = MaterialTheme.typography.titleMedium)
                        Text(e.message ?: e.javaClass.simpleName, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                    }
                },
            )
        }
    }
}

private sealed interface MarkDialog {
    data class New(val page: Int, val suggested: String) : MarkDialog
    data class Edit(val bookmark: BookmarkEntity, val page: Int) : MarkDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pages(graph: AppGraph, open: OpenBook, widthPx: Int, onClose: () -> Unit) {
    val mu = open.mu
    val id = open.book.id
    val pager = rememberPagerState(initialPage = open.start) { open.pages }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var chrome by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    var markDialog by remember { mutableStateOf<MarkDialog?>(null) }

    var ribbon by remember { mutableStateOf(open.ribbon) }
    var follows by remember { mutableStateOf(open.book.ribbonFollows) }
    var offerMove by remember { mutableStateOf(false) }
    var declinedAt by remember { mutableStateOf<Int?>(null) }

    val bookmarks by graph.library.bookmarks(id).collectAsStateWithLifecycle(emptyList())
    val markPages by produceState(emptyMap<Long, Int>(), bookmarks) {
        value = bookmarks.associate { b -> b.id to (ReadingPosition.parse(b.position)?.let { mu.pageOf(it) } ?: 0) }
    }

    suspend fun save(page: Int) {
        graph.library.savePosition(id, mu.positionOf(page).format(), Ribbon.progress(ribbon, page, open.pages), open.pages)
    }
    fun placeRibbon(page: Int?) {
        ribbon = page
        offerMove = false
        scope.launch {
            graph.library.setRibbon(id, page?.let { mu.positionOf(it).format() })
            save(pager.currentPage)
        }
    }
    fun go(page: Int) = scope.launch { pager.scrollToPage(page.coerceIn(0, open.pages - 1)) }

    // remember where we are, and carry the ribbon along while reading on from it
    LaunchedEffect(pager) {
        var prev = pager.settledPage
        var streak = 0
        snapshotFlow { pager.settledPage }.collect { cur ->
            if (cur == prev) return@collect
            streak = if (cur == prev + 1) streak + 1 else 0
            val r = ribbon
            if (r != null && follows) {
                val moved = Ribbon.follow(r, prev, cur)
                if (moved != r) { ribbon = moved; graph.library.setRibbon(id, mu.positionOf(moved).format()) }
            }
            val now = ribbon
            offerMove = now != null && now != declinedAt && Ribbon.offerMove(now, cur, streak)
            prev = cur
            save(cur)
        }
    }

    val current = pager.currentPage
    val chapter = open.toc.lastOrNull { it.page in 0..current }?.title
    val marksHere = bookmarks.filter { markPages[it.id] == current }

    Box(Modifier.fillMaxSize()) {
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { it }) { index ->
            val page by produceState<ImageBitmap?>(null, index, widthPx) {
                value = runCatching { mu.render(index, widthPx).asImageBitmap() }.getOrNull()
            }
            Box(
                Modifier.fillMaxSize().background(if (mu.reflowable) Paper else Desk)
                    .pointerInput(Unit) {
                        detectTapGestures { o ->
                            val third = size.width / 3f
                            when {
                                chrome -> chrome = false
                                o.x < third -> scope.launch { pager.animateScrollToPage((pager.currentPage - 1).coerceAtLeast(0)) }
                                o.x > 2 * third -> scope.launch { pager.animateScrollToPage((pager.currentPage + 1).coerceAtMost(open.pages - 1)) }
                                else -> chrome = true
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val img = page
                if (img != null) Image(img, "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else CircularProgressIndicator(color = Color.Gray)
                if (markPages.values.any { it == index }) BookmarkOnPage(Modifier.align(Alignment.TopStart).padding(start = 22.dp))
                if (ribbon == index) RibbonOnPage(Modifier.align(Alignment.TopEnd).padding(end = 26.dp))
            }
        }

        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            ReaderTopBar(
                open.book.title, marksHere.isNotEmpty(), onClose, onContents = { sheet = true },
                onBookmark = {
                    markDialog = marksHere.firstOrNull()?.let { MarkDialog.Edit(it, current) }
                        ?: MarkDialog.New(current, chapter ?: "Page ${current + 1}")
                },
                onCover = {
                    scope.launch {
                        val page = pager.currentPage
                        val ok = runCatching { graph.library.usePageAsCover(id, page, mu.positionOf(page).mark) }.isSuccess
                        snackbar.showSnackbar(if (ok) "This page is now the cover" else "Couldn't make a cover from this page")
                    }
                },
            )
        }

        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            ReaderBottomBar(
                open.pages, current, chapter, ribbon, markPages.values.toSet(), follows,
                onSeek = { go(it) }, onMoveRibbon = { placeRibbon(it) }, onPlaceRibbon = { placeRibbon(current) },
                onRemoveRibbon = { placeRibbon(null) },
                onFollows = { f -> follows = f; scope.launch { graph.library.setRibbonFollows(id, f) } },
                preview = { PagePreview(mu, it) },
            )
        }

        // reading on somewhere ahead of the ribbon: offer to bring it along
        val r = ribbon
        AnimatedVisibility(offerMove && !chrome && r != null, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
            enter = fadeIn(), exit = fadeOut()) {
            MoveRibbonOffer(r ?: 0, onMove = { placeRibbon(pager.currentPage) }, onDismiss = { offerMove = false; declinedAt = r })
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 150.dp))
    }

    if (sheet) ContentsSheet(
        open.toc, bookmarks, markPages, ribbon, current,
        onGo = { sheet = false; chrome = false; go(it) },
        onEdit = { b -> markDialog = MarkDialog.Edit(b, markPages[b.id] ?: 0) },
        onDismiss = { sheet = false },
    )

    when (val d = markDialog) {
        is MarkDialog.New -> BookmarkDialog(null, d.suggested, d.page, { markDialog = null }, {}) { name ->
            markDialog = null
            scope.launch {
                graph.library.addBookmark(id, name, mu.positionOf(d.page).format(), Ribbon.progress(null, d.page, open.pages))
                snackbar.showSnackbar("Bookmarked “$name”")
            }
        }
        is MarkDialog.Edit -> BookmarkDialog(d.bookmark, d.bookmark.name, d.page, { markDialog = null },
            onDelete = { markDialog = null; scope.launch { graph.library.deleteBookmark(d.bookmark.id) } },
        ) { name -> markDialog = null; scope.launch { graph.library.renameBookmark(d.bookmark.id, name) } }
        null -> {}
    }
}

/** The reader's top bar: back, title, contents and bookmarks, this page's bookmark, more. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTopBar(
    title: String, pageHasBookmark: Boolean, onClose: () -> Unit, onContents: () -> Unit, onBookmark: () -> Unit, onCover: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        modifier = Modifier.background(Chrome).statusBarsPadding(),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, titleContentColor = ChromeInk,
            navigationIconContentColor = ChromeInk, actionIconContentColor = ChromeInk),
        navigationIcon = { IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the library") } },
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        actions = {
            IconButton(onContents) { Icon(Icons.AutoMirrored.Filled.List, "Contents and bookmarks") }
            IconButton(onBookmark) {
                if (pageHasBookmark) Icon(Icons.Default.Bookmark, "Edit this page's bookmark", tint = BookmarkBrass)
                else Icon(Icons.Default.BookmarkBorder, "Add a bookmark")
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Use this page as the cover") }, { menu = false; onCover() }, leadingIcon = { Icon(Icons.Outlined.Image, null) })
                }
            }
        },
    )
}

/** The reader's bottom panel: where you are, the book's track with bookmarks and the ribbon, and the ribbon's controls. */
@Composable
internal fun ReaderBottomBar(
    pages: Int, current: Int, chapter: String?, ribbon: Int?, marks: Set<Int>, follows: Boolean,
    onSeek: (Int) -> Unit, onMoveRibbon: (Int) -> Unit, onPlaceRibbon: () -> Unit, onRemoveRibbon: () -> Unit,
    onFollows: (Boolean) -> Unit, preview: @Composable (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Chrome).navigationBarsPadding().padding(top = 8.dp, bottom = 4.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${current + 1} / $pages", color = ChromeInk, style = MaterialTheme.typography.labelLarge)
            if (chapter != null) Text(
                chapter, Modifier.weight(1f).padding(start = 12.dp), color = ChromeInk.copy(alpha = 0.7f),
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        BookScrubber(pages, current, ribbon, marks, ChromeInk, ChromeAccent, onSeek = onSeek, onMoveRibbon = onMoveRibbon, preview = preview)
        RibbonBar(ribbon, current, follows, onPlace = onPlaceRibbon, onGo = onSeek, onRemove = onRemoveRibbon, onFollows = onFollows)
    }
}

/** "Ribbon is on page N — Move it here", shown while reading on ahead of the ribbon. */
@Composable
internal fun MoveRibbonOffer(ribbon: Int, onMove: () -> Unit, onDismiss: () -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = Chrome, contentColor = ChromeInk, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RibbonGlyph()
            Text("Ribbon is on page ${ribbon + 1}", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelLarge)
            TextButton(onMove) { Text("Move it here", color = ChromeAccent) }
            IconButton(onDismiss) { Icon(Icons.Default.Close, "Not now", Modifier.size(18.dp)) }
        }
    }
}

/** The ribbon's controls under the scrubber: place it, jump to it, bring it here, let it follow, take it out. */
@Composable
private fun RibbonBar(
    ribbon: Int?, current: Int, follows: Boolean,
    onPlace: () -> Unit, onGo: (Int) -> Unit, onRemove: () -> Unit, onFollows: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        RibbonGlyph(Modifier.padding(start = 4.dp))
        if (ribbon == null) {
            TextButton(onPlace) { Text("Place the progress ribbon here", color = ChromeInk) }
            return@Row
        }
        Text(
            if (ribbon == current) "Ribbon is on this page" else "Ribbon on page ${ribbon + 1}",
            Modifier.weight(1f).padding(start = 6.dp), color = ChromeInk, style = MaterialTheme.typography.labelLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (ribbon != current) {
            TextButton({ onGo(ribbon) }) { Text("Go to it", color = ChromeAccent) }
            TextButton(onPlace) { Text("Move here", color = ChromeAccent) }
        }
        var more by remember { mutableStateOf(false) }
        Box {
            IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "Ribbon options", tint = ChromeInk) }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem(
                    { Column { Text("Moves on as I read"); Text("Turning on from its page carries it along", style = MaterialTheme.typography.bodySmall) } },
                    { onFollows(!follows) },
                    trailingIcon = { Checkbox(follows, { onFollows(it) }) },
                )
                HorizontalDivider()
                DropdownMenuItem({ Text("Take the ribbon out") }, { more = false; onRemove() })
            }
        }
        Spacer(Modifier.width(2.dp))
    }
}

/** A small render of a page for the scrubber's bubble. */
@Composable
internal fun PagePreview(mu: MuBook, page: Int) {
    val image by produceState<ImageBitmap?>(null, page) {
        delay(60) // while the finger is moving fast, don't queue up a render for every page passed
        value = runCatching { mu.render(page, 200).asImageBitmap() }.getOrNull()
    }
    image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
}
