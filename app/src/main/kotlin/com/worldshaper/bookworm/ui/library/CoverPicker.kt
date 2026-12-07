package com.worldshaper.bookworm.ui.library

import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.worldshaper.bookworm.data.BookEntity
import com.worldshaper.bookworm.data.CoverMode
import com.worldshaper.bookworm.data.Storage
import com.worldshaper.bookworm.doc.MuBook
import kotlinx.coroutines.launch

/**
 * Chooses what [books] show as their cover: their own cover, a page picked from the book (one book only), or a
 * generated title cover. [onMode] applies a mode to all of them; [onPage] uses a page of the single book.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverDialog(
    books: List<BookEntity>, storage: Storage, defaultCover: CoverMode,
    onDismiss: () -> Unit, onMode: (CoverMode?) -> Unit, onPage: (Long, Int) -> Unit,
) {
    val book = books.firstOrNull() ?: return
    val single = books.size == 1
    val current = if (books.all { it.coverMode == book.coverMode }) book.coverMode ?: defaultCover else null
    var picking by remember { mutableStateOf(false) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column {
                TopAppBar(
                    navigationIcon = { IconButton(onDismiss) { Icon(Icons.Default.Close, "Close") } },
                    title = {
                        Column {
                            Text("Cover")
                            Text(if (single) book.title else "${books.size} books", style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                )
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CoverChoice("Book's cover", current == CoverMode.FIRST_PAGE, Modifier.weight(1f), { onMode(CoverMode.FIRST_PAGE) }) {
                        BookCover(book, storage.covers, Modifier.fillMaxWidth(), badges = false, mode = CoverMode.FIRST_PAGE)
                    }
                    if (single) CoverChoice("A page you choose", current == CoverMode.CHOSEN_PAGE || picking, Modifier.weight(1f), { picking = true }) {
                        if (book.pageCoverFile != null) BookCover(book, storage.covers, Modifier.fillMaxWidth(), badges = false, mode = CoverMode.CHOSEN_PAGE)
                        else Box(Modifier.fillMaxWidth().aspectRatio(COVER_RATIO).clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            Text("Pick a page", textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    CoverChoice("Title cover", current == CoverMode.TITLE, Modifier.weight(1f), { onMode(CoverMode.TITLE) }) {
                        BookCover(book, storage.covers, Modifier.fillMaxWidth(), badges = false, mode = CoverMode.TITLE)
                    }
                }
                if (books.any { it.coverMode != null }) {
                    TextButton({ onMode(null) }, Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Use the library setting (${if (defaultCover == CoverMode.TITLE) "title cover" else "book's cover"})")
                    }
                }
                if (single && picking) {
                    Spacer(Modifier.height(8.dp))
                    PagePicker(book, storage, Modifier.weight(1f)) { onPage(book.id, it) }
                } else if (single) {
                    Text(
                        "Tap “A page you choose” to pick any page of the book.",
                        Modifier.padding(24.dp).align(Alignment.CenterHorizontally),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverChoice(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit, preview: @Composable () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    Column(modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.border(BorderStroke(3.dp, ring), RoundedCornerShape(6.dp)).padding(6.dp)) { preview() }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

/** Every page of the book as a thumbnail, with a scrubber for long books. Tapping a page picks it. */
@Composable
private fun PagePicker(book: BookEntity, storage: Storage, modifier: Modifier, onPick: (Int) -> Unit) {
    val opened by produceState<Result<Pair<MuBook, Int>>?>(null, book.id) {
        var mu: MuBook? = null
        value = runCatching {
            val m = MuBook.open(storage, book).also { mu = it }
            m.layoutForThumbnails()
            m to m.pageCount()
        }
        awaitDispose { mu?.close() }
    }
    val result = opened
    if (result == null) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val pair = result.getOrNull()
    if (pair == null) {
        Text("The pages of this book can't be shown.", modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.error)
        return
    }
    val (mu, count) = pair
    val cache = remember(mu) { LruCache<Int, ImageBitmap>(48) }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = book.coverPage.coerceIn(0, (count - 1).coerceAtLeast(0)))
    val scope = rememberCoroutineScope()
    val first by remember { derivedStateOf { grid.firstVisibleItemIndex } }
    Column(modifier) {
        if (count > 12) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Page ${first + 1} of $count", Modifier.width(110.dp), style = MaterialTheme.typography.labelMedium)
                Slider(first.toFloat(), { scope.launch { grid.scrollToItem(it.toInt()) } }, valueRange = 0f..(count - 1).toFloat(), modifier = Modifier.weight(1f))
            }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(104.dp), state = grid, contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(count, key = { it }) { i -> PageThumb(mu, i, cache, chosen = book.pageCoverFile != null && book.coverPage == i) { onPick(i) } }
        }
    }
}

@Composable
private fun PageThumb(mu: MuBook, index: Int, cache: LruCache<Int, ImageBitmap>, chosen: Boolean, onClick: () -> Unit) {
    val image by produceState(cache.get(index), mu, index) {
        if (value == null) value = runCatching { mu.render(index, 220).asImageBitmap() }.getOrNull()?.also { cache.put(index, it) }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.7f)
                .border(BorderStroke(if (chosen) 3.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            val img = image
            if (img != null) Image(img, "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        Text("${index + 1}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp))
    }
}
