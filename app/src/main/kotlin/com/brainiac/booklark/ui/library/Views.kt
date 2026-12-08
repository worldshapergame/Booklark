package com.brainiac.booklark.ui.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.ShelfWood
import com.brainiac.booklark.ui.common.Art
import com.brainiac.booklark.ui.common.rememberArt
import java.io.File
import kotlin.math.roundToInt

/** How one item is drawn and touched; the screen supplies it so all three views behave the same. */
typealias ItemSlot = @Composable (item: ShelfItem, modifier: Modifier) -> Unit

/** The item's picture: a cover or a folder, with the selection mark and the drop highlight. */
@Composable
fun ShelfThing(item: ShelfItem, coversDir: File, selected: Boolean, hover: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        when (item) {
            is ShelfItem.Book -> BookCover(item.book, coversDir, Modifier.fillMaxWidth())
            is ShelfItem.Folder -> FolderTile(item, coversDir, Modifier.fillMaxWidth(), hover = hover)
        }
        if (selected) {
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)))
            Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(22.dp).clip(CircleShape).background(Color.White))
        }
    }
}

/** Covers standing on wooden shelves against a panelled wall. */
@Composable
fun ShelfView(items: List<ShelfItem>, wood: ShelfWood, coverWidth: Dp, header: @Composable () -> Unit, slot: ItemSlot) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wallPx = with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) }
        val wall by rememberArt("wall" to wood to wallPx) { Art.wall(wallPx.width, wallPx.height, wood) }
        val side = 14.dp
        val gap = 14.dp
        val columns = ((maxWidth - side * 2 + gap) / (coverWidth + gap)).toInt().coerceAtLeast(2)
        val itemW = (maxWidth - side * 2 - gap * (columns - 1)) / columns
        val rows = items.chunked(columns)
        LazyColumn(
            Modifier.fillMaxSize().drawBehind {
                wall?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low) }
                    ?: drawRect(Color(0xFF2A1C12))
            },
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            item { header() }
            items(rows.size) { r ->
                Shelf(rows[r], wood, itemW, side, gap, r, slot)
            }
            if (rows.isEmpty()) item { Shelf(emptyList(), wood, itemW, side, gap, 0, slot) }
            // empty shelves below, so the case looks furnished
            items(maxOf(0, 3 - rows.size)) { r -> Shelf(emptyList(), wood, itemW, side, gap, rows.size + r + 1, slot) }
        }
    }
}

@Composable
private fun Shelf(row: List<ShelfItem>, wood: ShelfWood, itemW: Dp, side: Dp, gap: Dp, index: Int, slot: ItemSlot) {
    val itemH = itemW * 1.5f
    Box(Modifier.fillMaxWidth().height(itemH + 46.dp)) {
        Plank(wood, index, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(30.dp))
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = side, end = side, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom,
        ) {
            for (item in row) slot(item, Modifier.width(itemW))
        }
    }
}

/** A shelf board seen slightly from above: its top surface, its front edge, and its shadow on the wall. */
@Composable
private fun Plank(wood: ShelfWood, seed: Int, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val px = with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) }
        val grain by rememberArt("plank" to wood to px to seed) { Art.plank(px.width, px.height, wood, seed * 7919 + 13) }
        Canvas(Modifier.fillMaxSize()) {
            val top = size.height * 0.2f      // the top surface the books stand on
            val front = size.height * 0.55f   // the front edge
            val g = grain
            if (g != null) {
                drawImage(g, srcOffset = IntOffset.Zero, srcSize = IntSize(g.width, (g.height * 0.3f).toInt().coerceAtLeast(1)),
                    dstOffset = IntOffset(0, 0), dstSize = IntSize(size.width.roundToInt(), top.roundToInt()), filterQuality = FilterQuality.Low)
                drawImage(g, srcOffset = IntOffset(0, (g.height * 0.3f).toInt()), srcSize = IntSize(g.width, (g.height * 0.7f).toInt().coerceAtLeast(1)),
                    dstOffset = IntOffset(0, top.roundToInt()), dstSize = IntSize(size.width.roundToInt(), front.roundToInt()), filterQuality = FilterQuality.Low)
            } else {
                drawRect(Color(0xFF6B4A2E), size = Size(size.width, top + front))
            }
            // the top is lit, the front a little darker, with a bright arris between them
            drawRect(Color.White.copy(alpha = 0.10f), size = Size(size.width, top))
            drawRect(Color.Black.copy(alpha = 0.18f), Offset(0f, top), Size(size.width, front))
            drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, top), Offset(size.width, top), 1.5f)
            drawLine(Color.Black.copy(alpha = 0.5f), Offset(0f, top + front), Offset(size.width, top + front), 1.5f)
            // shadow cast on the wall below the board
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent), startY = top + front, endY = size.height),
                Offset(0f, top + front), Size(size.width, size.height - top - front))
        }
    }
}

/** Covers in a grid with their titles under them. */
@Composable
fun GridView(items: List<ShelfItem>, coverWidth: Dp, header: @Composable () -> Unit, slot: ItemSlot) {
    LazyVerticalGrid(
        GridCells.Adaptive(coverWidth + 8.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        items(items, key = { it.key.toString() }) { item ->
            Column {
                slot(item, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                when (item) {
                    is ShelfItem.Book -> {
                        Text(item.book.title, style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Serif),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        item.book.author?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    is ShelfItem.Folder -> {}  // the folder's own label already names it
                }
            }
        }
    }
}

/** One row per item with its details. */
@Composable
fun ListView(items: List<ShelfItem>, header: @Composable () -> Unit, slot: ItemSlot) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item { header() }
        items(items, key = { it.key.toString() }) { item ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                slot(item, Modifier.width(52.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    when (item) {
                        is ShelfItem.Book -> {
                            val b = item.book
                            Text(b.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(b.author, b.series?.let { s -> b.seriesIndex?.let { "$s #${fmtIndex(it)}" } ?: s }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(details(b), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                if (b.progress > 0f) {
                                    Spacer(Modifier.width(8.dp))
                                    LinearProgressIndicator({ b.progress }, Modifier.width(60.dp).height(3.dp).clip(CircleShape))
                                    Spacer(Modifier.width(6.dp))
                                    Text("${(b.progress * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                }
                            }
                            item.where?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            if (b.id in LocalMissingBooks.current) Text("Not on this phone: add its file again", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                        is ShelfItem.Folder -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.width(6.dp))
                                Text(item.folder.name, style = MaterialTheme.typography.titleSmall)
                            }
                            Text("${item.count} books" + if (item.subfolders > 0) " · ${item.subfolders} folders" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(start = 82.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

private fun fmtIndex(f: Float) = if (f == f.toInt().toFloat()) f.toInt().toString() else f.toString()

private fun details(b: BookEntity): String {
    val size = when {
        b.size >= 1 shl 20 -> "%.1f MB".format(b.size / 1048576f)
        else -> "${(b.size / 1024).coerceAtLeast(1)} KB"
    }
    return listOfNotNull(b.format, if (b.pageCount > 0) "${b.pageCount} p." else null, size).joinToString(" · ")
}

/** Books being read, large, at the top of the library. */
@Composable
fun ContinueReading(books: List<BookEntity>, coversDir: File, onOpen: (BookEntity) -> Unit, onShelf: Boolean) {
    if (books.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        Text("Continue reading", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.titleMedium, color = if (onShelf) Color(0xFFF1E6CC) else MaterialTheme.colorScheme.onBackground)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(books, key = { it.id }) { b ->
                Column(Modifier.width(112.dp)) {
                    BookCover(b, coversDir, Modifier.fillMaxWidth().clickableNoRipple { onOpen(b) })
                    Spacer(Modifier.height(6.dp))
                    Text("${(b.progress * 100).roundToInt()}% · ${b.title}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall, color = if (onShelf) Color(0xFFE9DCC4) else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.pointerInput(onClick) { detectTapGestures { onClick() } }
