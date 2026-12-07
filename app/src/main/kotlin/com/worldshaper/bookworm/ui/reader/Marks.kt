package com.worldshaper.bookworm.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.worldshaper.bookworm.data.AnnotationEntity
import com.worldshaper.bookworm.data.BookmarkEntity
import com.worldshaper.bookworm.data.MarkKind
import com.worldshaper.bookworm.doc.TocEntry
import java.text.DateFormat
import java.util.Date

val RibbonSilk = Color(0xFF8E2430)
val BookmarkBrass = Color(0xFFC49A45)

/** A silk ribbon with a forked tail, filling the canvas; [shadow] adds the shadow it casts on the page. */
fun DrawScope.drawRibbon(colour: Color, shadow: Boolean) {
    val w = size.width; val h = size.height
    val notch = w * 0.55f
    val path = Path().apply {
        moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, h); lineTo(w / 2f, h - notch); lineTo(0f, h); close()
    }
    if (shadow) translate(w * 0.12f, w * 0.10f) { drawPath(path, Color.Black.copy(alpha = 0.28f)) }
    drawPath(path, colour)
    // the sheen of silk: darker at the edges, a soft light down the middle
    drawPath(path, Brush.horizontalGradient(
        0f to Color.Black.copy(alpha = 0.30f), 0.35f to Color.White.copy(alpha = 0.10f),
        0.55f to Color.White.copy(alpha = 0.18f), 1f to Color.Black.copy(alpha = 0.35f),
    ))
    // a fold where it comes over the top of the page block
    drawRect(Color.Black.copy(alpha = 0.25f), topLeft = Offset.Zero, size = androidx.compose.ui.geometry.Size(w, w * 0.35f))
}

/** The progress ribbon hanging over the top of the page it marks. */
@Composable
fun RibbonOnPage(modifier: Modifier = Modifier) = Canvas(modifier.size(22.dp, 104.dp)) { drawRibbon(RibbonSilk, shadow = true) }

/** A short brass marker over a page that has named bookmarks. */
@Composable
fun BookmarkOnPage(modifier: Modifier = Modifier) = Canvas(modifier.size(16.dp, 46.dp)) { drawRibbon(BookmarkBrass, shadow = true) }

/** A small ribbon for labels and buttons. */
@Composable
fun RibbonGlyph(modifier: Modifier = Modifier, colour: Color = RibbonSilk) = Canvas(modifier.size(12.dp, 20.dp)) { drawRibbon(colour, shadow = false) }

/** Names a new bookmark (anything you like) or renames or deletes an existing one. */
@Composable
fun BookmarkDialog(
    existing: BookmarkEntity?, suggested: String, page: Int, onDismiss: () -> Unit, onDelete: () -> Unit,
    onSave: (String) -> Unit,
) {
    val initial = existing?.name ?: suggested
    // the name starts selected, so typing replaces it
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { RibbonGlyph(Modifier.size(16.dp, 26.dp), BookmarkBrass) },
        title = { Text(if (existing == null) "Bookmark page ${page + 1}" else "Bookmark") },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.focusRequester(focus))
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton({ onSave(text.text.ifBlank { "Page ${page + 1}" }) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (existing != null) TextButton(onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** The table of contents and the bookmarks (with the progress ribbon first), in two tabs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentsSheet(
    toc: List<TocEntry>, bookmarks: List<BookmarkEntity>, markPages: Map<Long, Int>, ribbon: Int?, current: Int,
    onGo: (Int) -> Unit, onEdit: (BookmarkEntity) -> Unit, onDismiss: () -> Unit,
    notes: List<AnnotationEntity> = emptyList(), notePages: Map<Long, Int> = emptyMap(),
    onOpenNote: (AnnotationEntity) -> Unit = {}, onExport: () -> Unit = {},
) {
    ModalBottomSheet(onDismiss) {
        ContentsBody(toc, bookmarks, markPages, ribbon, current, onGo, onEdit, notes, notePages, onOpenNote, onExport)
    }
}

/** The contents sheet's tabs: the book's contents, its bookmarks, and the passages marked in it. */
@Composable
internal fun ContentsBody(
    toc: List<TocEntry>, bookmarks: List<BookmarkEntity>, markPages: Map<Long, Int>, ribbon: Int?, current: Int,
    onGo: (Int) -> Unit, onEdit: (BookmarkEntity) -> Unit,
    notes: List<AnnotationEntity>, notePages: Map<Long, Int>, onOpenNote: (AnnotationEntity) -> Unit, onExport: () -> Unit,
    startTab: Int? = null,
) {
    Column {
        var tab by rememberSaveable { mutableIntStateOf(startTab ?: if (toc.isEmpty()) 1 else 0) }
        PrimaryTabRow(tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Contents") })
            Tab(tab == 1, { tab = 1 }, text = { Text(if (bookmarks.isEmpty()) "Bookmarks" else "Bookmarks (${bookmarks.size})") })
            Tab(tab == 2, { tab = 2 }, text = { Text(if (notes.isEmpty()) "Notes" else "Notes (${notes.size})") })
        }
        if (tab == 2) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 160.dp)) {
                if (notes.isNotEmpty()) item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onExport) { Icon(Icons.Outlined.Share, null, Modifier.size(18.dp)); Text("  Export as Markdown") }
                    }
                }
                items(notes.sortedWith(compareBy({ notePages[it.id] ?: 0 }, { it.created })), key = { it.id }) { n ->
                    NoteRow(n, notePages[n.id] ?: 0, onGo, onOpenNote)
                }
                if (notes.isEmpty()) item {
                    Empty("Nothing marked yet. Press and hold a word on the page, drag over the passage, then pick a colour or add a note.")
                }
            }
        } else if (tab == 0) {
            if (toc.isEmpty()) Empty("This book has no table of contents.")
            else {
                val here = toc.indexOfLast { it.page in 0..current }.coerceAtLeast(0)
                LazyColumn(state = rememberLazyListState(here), modifier = Modifier.fillMaxWidth()) {
                    itemsIndexed(toc) { i, e ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = e.page >= 0) { onGo(e.page) }
                                .background(if (i == here) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .padding(start = (20 + 16 * e.depth).dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                e.title, Modifier.weight(1f),
                                style = if (e.depth == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                                color = if (i == here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            if (e.page >= 0) Text("${e.page + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        } else {
            val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 160.dp)) {
                if (ribbon != null) item {
                    MarkRow({ RibbonGlyph() }, "Progress ribbon", "page ${ribbon + 1} · the book opens here", null) { onGo(ribbon) }
                }
                items(bookmarks.sortedBy { markPages[it.id] ?: 0 }, key = { it.id }) { b ->
                    val page = markPages[b.id] ?: 0
                    MarkRow({ RibbonGlyph(colour = BookmarkBrass) }, b.name, "page ${page + 1} · ${dates.format(Date(b.created))}", { onEdit(b) }) { onGo(page) }
                }
                if (bookmarks.isEmpty()) item {
                    Empty("No bookmarks yet. Tap the bookmark button at the top of a page to add one, named however you like.")
                }
            }
        }
        Spacer(Modifier.padding(bottom = 24.dp))
    }
}

/** A marked passage in the notes list: its colour, its words, the note on it and its page. */
@Composable
private fun NoteRow(n: AnnotationEntity, page: Int, onGo: (Int) -> Unit, onOpen: (AnnotationEntity) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clickable { onGo(page) }.padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(Color(n.color)))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                "“${n.exact}”", fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                textDecoration = when (n.kind) {
                    MarkKind.UNDERLINE -> TextDecoration.Underline
                    MarkKind.STRIKE -> TextDecoration.LineThrough
                    else -> null
                },
            )
            if (!n.note.isNullOrBlank()) Text(
                n.note, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
            Text("page ${page + 1}", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton({ onOpen(n) }) { Icon(Icons.Outlined.Edit, "Change the mark or its note") }
    }
}

@Composable
private fun MarkRow(glyph: @Composable () -> Unit, title: String, detail: String, onEdit: (() -> Unit)?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { glyph() }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onEdit != null) IconButton(onEdit) { Icon(Icons.Outlined.Edit, "Rename or delete") }
    }
}

@Composable
private fun Empty(text: String) =
    Text(text, Modifier.fillMaxWidth().padding(28.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
