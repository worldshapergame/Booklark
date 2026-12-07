package com.worldshaper.bookworm.ui.reader

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.worldshaper.bookworm.core.reading.ReaderTheme
import com.worldshaper.bookworm.doc.MuBook
import kotlinx.coroutines.delay

internal val Chrome = Color(0xF81F1915)
internal val ChromeInk = Color(0xFFF1E6CC)
internal val ChromeAccent = Color(0xFF8FD3AE)

/** The reader's top bar: back, title, contents and bookmarks, look and controls, this page's bookmark, more. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTopBar(
    title: String, pageHasBookmark: Boolean, onClose: () -> Unit, onContents: () -> Unit, onSettings: () -> Unit,
    onBookmark: () -> Unit, onCover: () -> Unit, onSearch: () -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        modifier = Modifier.background(Chrome).statusBarsPadding(),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, titleContentColor = ChromeInk,
            navigationIconContentColor = ChromeInk, actionIconContentColor = ChromeInk),
        navigationIcon = { IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the library") } },
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        actions = {
            IconButton(onSearch) { Icon(Icons.Default.Search, "Search the book") }
            IconButton(onContents) { Icon(Icons.AutoMirrored.Filled.List, "Contents, bookmarks and notes") }
            IconButton(onSettings) { Icon(Icons.Default.TextFields, "Look and controls") }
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
    thumbs: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().background(Chrome).navigationBarsPadding().padding(top = 8.dp, bottom = 4.dp)) {
        thumbs?.invoke()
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

/** Small pictures of the pages, for PDFs, scans and comics; the one on show is outlined. [reverse] for books read right to left. */
@Composable
internal fun ThumbStrip(pages: Int, current: Int, reverse: Boolean, onGo: (Int) -> Unit, thumb: @Composable (Int) -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    LazyRow(
        Modifier.fillMaxWidth().height(92.dp).padding(bottom = 6.dp), state = list, reverseLayout = reverse,
        contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(pages, key = { it }) { i ->
            val here = i == current
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(50.dp, 68.dp).clip(RoundedCornerShape(3.dp))
                        .border(if (here) 2.dp else 0.5.dp, if (here) ChromeAccent else ChromeInk.copy(alpha = 0.3f), RoundedCornerShape(3.dp))
                        .clickable { onGo(i) },
                ) { thumb(i) }
                Text("${i + 1}", color = if (here) ChromeAccent else ChromeInk.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
            }
        }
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

/** A small render of a page for the scrubber's bubble, in the reader's theme. */
@Composable
internal fun PagePreview(mu: MuBook, page: Int, theme: ReaderTheme, tone: Boolean) {
    val image by produceState<ImageBitmap?>(null, page, theme, tone) {
        delay(60) // while the finger is moving fast, don't queue up a render for every page passed
        value = runCatching { renderPage(mu, page, 200, 300, theme, tone) }.getOrNull()
    }
    Box(Modifier.fillMaxSize().background(Color(theme.paper))) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}
