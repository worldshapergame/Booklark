package com.brainiac.booklark.ui.reader

import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import com.brainiac.booklark.core.reading.GoTo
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
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Headphones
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
import com.brainiac.booklark.core.reading.ReaderTheme
import com.brainiac.booklark.doc.MuBook
import kotlinx.coroutines.delay

internal val Chrome = Color(0xF81F1915)
internal val ChromeInk = Color(0xFFF1E6CC)
internal val ChromeAccent = Color(0xFF8FD3AE)

/** The reader's top bar: back, title, contents and bookmarks, look and controls, this page's bookmark, more. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTopBar(
    title: String, pageHasBookmark: Boolean, onClose: () -> Unit, onContents: () -> Unit, onSettings: () -> Unit,
    onBookmark: () -> Unit, onCover: () -> Unit, onSearch: () -> Unit = {}, onStats: () -> Unit = {},
    autoLabel: String = "Turn pages by themselves", onAuto: () -> Unit = {},
    /** For a PDF: whether its text is shown reflowed (null for books that can't be). */
    reflowText: Boolean? = null, onReflowText: (Boolean) -> Unit = {},
    onAudiobook: () -> Unit = {},
    /** Translating the book, for books that can be (null for the rest). */
    onTranslate: (() -> Unit)? = null,
    /** Enhancing the book's pictures, for books shown as pages (null for the rest). */
    onEnhance: (() -> Unit)? = null,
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
                    if (reflowText != null) DropdownMenuItem(
                        { Text(if (reflowText) "Show the pages" else "Reflow the text") }, { menu = false; onReflowText(!reflowText) },
                        leadingIcon = { Icon(if (reflowText) Icons.Outlined.Description else Icons.AutoMirrored.Outlined.WrapText, null) },
                    )
                    if (onTranslate != null) DropdownMenuItem(
                        { Text("Translate…") }, { menu = false; onTranslate() }, leadingIcon = { Icon(Icons.Outlined.Translate, null) },
                    )
                    if (onEnhance != null) DropdownMenuItem(
                        { Text("Enhance pictures…") }, { menu = false; onEnhance() }, leadingIcon = { Icon(Icons.Outlined.AutoFixHigh, null) },
                    )
                    DropdownMenuItem({ Text(autoLabel) }, { menu = false; onAuto() }, leadingIcon = { Icon(Icons.Outlined.Timer, null) })
                    DropdownMenuItem({ Text("Reading statistics") }, { menu = false; onStats() }, leadingIcon = { Icon(Icons.Outlined.BarChart, null) })
                    DropdownMenuItem({ Text("Use this page as the cover") }, { menu = false; onCover() }, leadingIcon = { Icon(Icons.Outlined.Image, null) })
                    DropdownMenuItem({ Text("Make an audiobook") }, { menu = false; onAudiobook() }, leadingIcon = { Icon(Icons.Outlined.Headphones, null) })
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
    onGoTo: () -> Unit = {},
    backTo: Int? = null, forwardTo: Int? = null, onBack: () -> Unit = {}, onForward: () -> Unit = {},
    onReadAloud: (() -> Unit)? = null,
    /** The book is being read aloud: the button stops it. */
    readingAloud: Boolean = false,
) {
    Column(Modifier.fillMaxWidth().background(Chrome).navigationBarsPadding().padding(top = 8.dp, bottom = 4.dp)) {
        thumbs?.invoke()
        Row(Modifier.padding(horizontal = 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            // where you are; tapped, it asks for a page or a percentage to go to
            Text(
                "${current + 1} / $pages", Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onGoTo)
                    .border(1.dp, ChromeInk.copy(alpha = 0.25f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                color = ChromeInk, style = MaterialTheme.typography.labelLarge,
            )
            Text(
                chapter.orEmpty(), Modifier.weight(1f).padding(start = 12.dp), color = ChromeInk.copy(alpha = 0.7f),
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            // back and forward through the jumps made, like a browser
            if (backTo != null || forwardTo != null) {
                IconButton(onBack, enabled = backTo != null) {
                    Icon(Icons.AutoMirrored.Filled.Undo, if (backTo != null) "Back to page ${backTo + 1}" else "Back", tint = ChromeInk.copy(alpha = if (backTo != null) 1f else 0.3f))
                }
                IconButton(onForward, enabled = forwardTo != null) {
                    Icon(Icons.AutoMirrored.Filled.Redo, if (forwardTo != null) "Forward to page ${forwardTo + 1}" else "Forward", tint = ChromeInk.copy(alpha = if (forwardTo != null) 1f else 0.3f))
                }
            }
            onReadAloud?.let { ReadAloudButton(it, readingAloud) }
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

/** The steps the seconds a page go up and down by. */
private val AutoSteps = listOf(5, 8, 10, 15, 20, 25, 30, 40, 50, 60, 75, 90, 120, 150, 180, 240, 300)

/** One step slower or faster: seconds a page when [scrolling] is false, dp a second when it is true. */
internal fun autoStep(value: Int, scrolling: Boolean, faster: Boolean): Int =
    if (scrolling) {
        val by = if (value < 40) 4 else 10
        (value + if (faster) by else -by).coerceIn(4, 200)
    } else {
        if (faster) AutoSteps.lastOrNull { it < value } ?: AutoSteps.first()
        else AutoSteps.firstOrNull { it > value } ?: AutoSteps.last()
    }

/**
 * The controls while pages turn, or the book scrolls, by themselves: pause, slower, faster, stop. Turning pages, a
 * line along the bottom fills up until the next turn.
 */
@Composable
internal fun AutoBar(
    scrolling: Boolean, paused: Boolean, value: Int, progress: () -> Float,
    onPause: () -> Unit, onSlower: () -> Unit, onFaster: () -> Unit, onStop: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(24.dp), color = Chrome, contentColor = ChromeInk, shadowElevation = 6.dp) {
        Column(Modifier.width(IntrinsicSize.Max)) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onPause) { Icon(if (paused) Icons.Default.PlayArrow else Icons.Default.Pause, if (paused) "Carry on" else "Pause") }
                IconButton(onSlower) { Icon(Icons.Default.Remove, "Slower") }
                Text(
                    if (scrolling) "Speed $value" else "$value s a page", Modifier.widthIn(min = 84.dp),
                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                )
                IconButton(onFaster) { Icon(Icons.Default.Add, "Faster") }
                IconButton(onStop) { Icon(Icons.Default.Close, "Stop") }
            }
            if (!scrolling) Box(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 6.dp).height(2.dp)
                    .drawBehind {
                        drawRect(ChromeInk.copy(alpha = 0.18f))
                        drawRect(ChromeAccent, size = Size(size.width * progress().coerceIn(0f, 1f), size.height))
                    },
            )
        }
    }
}

/** "Back to page N", for a moment after following a link or jumping somewhere. */
@Composable
internal fun BackChip(page: Int, onBack: () -> Unit) {
    Surface(onClick = onBack, shape = RoundedCornerShape(20.dp), color = Chrome, contentColor = ChromeInk, shadowElevation = 6.dp) {
        Row(Modifier.padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(18.dp))
            Text("Back to page ${page + 1}", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Asks where to go: a page, or how far through the book. */
@Composable
internal fun GoToDialog(pages: Int, current: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val target = GoTo.parse(text, pages)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to") },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                placeholder = { Text("${current + 1}") },
                supportingText = {
                    Text(
                        when {
                            text.isBlank() -> "A page from 1 to $pages, or how far in, like 45%"
                            target == null -> "There is no such page"
                            else -> "Page ${target + 1} of $pages"
                        },
                    )
                },
                isError = text.isNotBlank() && target == null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { target?.let(onGo) }),
            )
        },
        confirmButton = { TextButton({ target?.let(onGo) }, enabled = target != null) { Text("Go") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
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
