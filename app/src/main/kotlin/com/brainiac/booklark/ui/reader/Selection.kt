package com.brainiac.booklark.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.data.AnnotationEntity
import com.brainiac.booklark.data.MarkKind
import kotlin.math.roundToInt

/** The colours a passage can be marked in. */
internal val MarkColors = listOf(
    0xFFF5C84C.toInt(), // yellow
    0xFF8BD17C.toInt(), // green
    0xFF7FB8F0.toInt(), // blue
    0xFFF29BC0.toInt(), // pink
    0xFFF3A55B.toInt(), // orange
)

/** The colour of the passage being selected. */
internal const val SelectionColor = 0xFF4FA3E0.toInt()

/** What a search found, shown on the page. */
internal const val FoundColor = 0xFFFF9E3D.toInt()

/** The [Placed.kind] of the passage being selected. */
internal const val SELECTION_KIND = -2

/** The [Placed.kind] of words a search found. */
internal const val FOUND_KIND = -1

/** Something to draw over a page's text: a mark, the selection, or a search hit. [rects] are in the page's points. */
internal class Placed(val id: Long?, val kind: Int, val color: Int, val rects: List<FloatArray>, val note: Boolean = false)

/** The passage being selected: characters [start]..[end] of page [page]'s text. */
internal data class Selected(val page: Int, val start: Int, val end: Int) {
    val range get() = minOf(start, end)..maxOf(start, end)
}

/**
 * From a page's points to pixels and back: the page drawn [scale] times its size with its corner ([x0], [y0]) at
 * ([left], [top]), then zoomed [zoom] times about [centre] and moved by [shift].
 */
internal class PageMap(
    val left: Float, val top: Float, val scale: Float, val x0: Float, val y0: Float,
    val zoom: Float = 1f, val centre: Offset = Offset.Zero, val shift: Offset = Offset.Zero,
) {
    fun toScreen(x: Float, y: Float): Offset {
        val p = Offset(left + (x - x0) * scale, top + (y - y0) * scale)
        return centre + (p - centre) * zoom + shift
    }

    fun toPage(o: Offset): Offset {
        val p = centre + (o - shift - centre) / zoom
        return Offset(x0 + (p.x - left) / scale, y0 + (p.y - top) / scale)
    }

    val pixelsPerPoint get() = scale * zoom
}

/**
 * Draws [marks] through [map]. Highlights under reflowable type are plain washes of colour; over a fixed page (a
 * picture of the page) they are multiplied in, like a marker, on light pages, and laid on lightly on dark ones.
 */
internal fun DrawScope.drawMarks(marks: List<Placed>, map: PageMap, overPicture: Boolean, dark: Boolean) {
    val line = 1.6.dp.toPx()
    for (m in marks) {
        val c = Color(m.color)
        for (r in m.rects) {
            val a = map.toScreen(r[0], r[1])
            val b = map.toScreen(r[2], r[3])
            when (m.kind) {
                MarkKind.UNDERLINE -> drawLine(c, Offset(a.x, b.y + line), Offset(b.x, b.y + line), strokeWidth = line)
                MarkKind.STRIKE -> drawLine(c.copy(alpha = 0.9f), Offset(a.x, (a.y + b.y) / 2), Offset(b.x, (a.y + b.y) / 2), strokeWidth = line)
                else -> {
                    val pad = 1.dp.toPx()
                    val tl = Offset(a.x - pad, a.y)
                    val size = Size(b.x - a.x + 2 * pad, b.y - a.y)
                    when {
                        m.kind == SELECTION_KIND -> drawRect(c.copy(alpha = 0.32f), tl, size)
                        // the sentence being read aloud is washed lightly, its word more (multiplied into a light picture
                        // of a page, so the print stays black)
                        m.kind == SAID_KIND || m.kind == SAYING_KIND -> {
                            val word = m.kind == SAYING_KIND
                            val corner = CornerRadius(if (word) 3.dp.toPx() else 0f)
                            if (overPicture && !dark) drawRoundRect(lerp(Color.White, c, if (word) 0.42f else 0.16f), tl, size, corner, blendMode = BlendMode.Multiply)
                            else drawRoundRect(c.copy(alpha = if (word) (if (dark) 0.5f else 0.36f) else (if (dark) 0.26f else 0.16f)), tl, size, corner)
                        }
                        !overPicture -> drawRect(c.copy(alpha = if (dark) 0.42f else 0.45f), tl, size)
                        dark -> drawRect(c.copy(alpha = 0.38f), tl, size)
                        else -> drawRect(c, tl, size, blendMode = BlendMode.Multiply)
                    }
                }
            }
        }
        // a small flag at the end of a passage with a note
        if (m.note && m.rects.isNotEmpty()) {
            val r = m.rects.last()
            val end = map.toScreen(r[2], r[1])
            val s = 5.dp.toPx()
            drawPath(Path().apply { moveTo(end.x, end.y); lineTo(end.x + s * 1.6f, end.y); lineTo(end.x, end.y + s * 1.6f); close() }, c.copy(alpha = 1f))
        }
    }
}

/** What can be done with a selected passage. */
internal enum class SelectionAction(val label: String, val icon: ImageVector) {
    UNDERLINE("Underline", Icons.Outlined.FormatUnderlined),
    STRIKE("Strike through", Icons.Outlined.FormatStrikethrough),
    NOTE("Note", Icons.Outlined.EditNote),
    COPY("Copy", Icons.Outlined.ContentCopy),
    SHARE("Share", Icons.Outlined.Share),
    QUOTE_IMAGE("Share as a picture", Icons.Outlined.Image),
    DEFINE("Dictionary", Icons.AutoMirrored.Outlined.MenuBook),
    WIKIPEDIA("Wikipedia", Icons.Outlined.Language),
    TRANSLATE("Translate", Icons.Outlined.Translate),
    SEARCH("Search the book", Icons.Outlined.Search),
    READ_ALOUD("Read aloud from here", Icons.Outlined.RecordVoiceOver),
    ORIGINAL("The original", Icons.Outlined.Compare),
}

/**
 * The bar over a selection: a colour marks the passage, the rest act on it. In a book shown [translated], passages
 * aren't marked or read aloud (they are the book's own words that are), and the original of one can be looked up.
 */
@Composable
internal fun SelectionBar(onColor: (Int) -> Unit, onAction: (SelectionAction) -> Unit, modifier: Modifier = Modifier, translated: Boolean = false) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = Chrome, contentColor = ChromeInk, shadowElevation = 8.dp) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
            if (!translated) Row(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                for (c in MarkColors) Box(
                    Modifier.size(28.dp).clip(CircleShape).background(Color(c)).border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                        .clickable { onColor(c) },
                )
                Spacer(Modifier.width(2.dp))
                for (a in listOf(SelectionAction.UNDERLINE, SelectionAction.STRIKE, SelectionAction.NOTE)) BarIcon(a, onAction)
            }
            Row {
                val actions = if (translated) listOf(SelectionAction.ORIGINAL, SelectionAction.COPY, SelectionAction.SHARE, SelectionAction.QUOTE_IMAGE,
                    SelectionAction.DEFINE, SelectionAction.WIKIPEDIA, SelectionAction.SEARCH)
                else listOf(SelectionAction.COPY, SelectionAction.SHARE, SelectionAction.QUOTE_IMAGE, SelectionAction.DEFINE,
                    SelectionAction.WIKIPEDIA, SelectionAction.TRANSLATE, SelectionAction.SEARCH, SelectionAction.READ_ALOUD)
                for (a in actions) BarIcon(a, onAction)
            }
        }
    }
}

@Composable
private fun BarIcon(a: SelectionAction, onAction: (SelectionAction) -> Unit) {
    IconButton({ onAction(a) }, Modifier.size(40.dp)) { Icon(a.icon, a.label, Modifier.size(21.dp)) }
}

/** A handle at one end of a selection, dragged to move that end. [at] is the bottom of the line, in pixels. */
@Composable
internal fun SelectionHandle(at: Offset, start: Boolean, onDrag: (Offset) -> Unit, onDone: () -> Unit) {
    val density = LocalDensity.current
    val size = 22.dp
    val sizePx = with(density) { size.toPx() }
    var pos by remember { mutableStateOf(at) }
    // the drag outlives recompositions: it reads where the handle is now and who to tell
    val here by rememberUpdatedState(at)
    val drag by rememberUpdatedState(onDrag)
    val done by rememberUpdatedState(onDone)
    Box(
        Modifier.offset { IntOffset((at.x - if (start) sizePx else 0f).roundToInt(), at.y.roundToInt()) }.size(size)
            .pointerInput(start) {
                detectDragGestures(
                    onDragStart = { pos = here },
                    onDragEnd = { done() },
                    onDragCancel = { done() },
                ) { change, drag ->
                    change.consume()
                    pos += drag
                    // aim a little above the handle, at the line it hangs from
                    drag(Offset(pos.x, pos.y - sizePx * 0.6f))
                }
            },
    ) {
        Box(
            Modifier.size(size).background(
                Color(SelectionColor),
                if (start) RoundedCornerShape(topStart = 11.dp, bottomStart = 11.dp, bottomEnd = 11.dp)
                else RoundedCornerShape(topEnd = 11.dp, bottomStart = 11.dp, bottomEnd = 11.dp),
            ),
        )
    }
}

/** A marked passage tapped on: change its colour or kind, write a note, share it or take the mark away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarkSheet(
    mark: AnnotationEntity,
    onChange: (AnnotationEntity) -> Unit, onNote: () -> Unit, onShare: () -> Unit, onPicture: () -> Unit, onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismiss) {
        MarkSheetContent(mark, onChange, onNote, onShare, onPicture, onDelete)
    }
}

@Composable
internal fun MarkSheetContent(
    mark: AnnotationEntity,
    onChange: (AnnotationEntity) -> Unit, onNote: () -> Unit, onShare: () -> Unit, onPicture: () -> Unit, onDelete: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
        Row {
            Box(Modifier.width(4.dp).height(56.dp).background(Color(mark.color)))
            Text(
                "“${mark.exact}”", Modifier.padding(start = 12.dp), fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!mark.note.isNullOrBlank()) Text(
            mark.note, Modifier.padding(top = 12.dp).clickable(onClick = onNote), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            for (c in MarkColors) Box(
                Modifier.size(32.dp).clip(CircleShape).background(Color(c)).clickable { onChange(mark.copy(color = c)) },
                contentAlignment = Alignment.Center,
            ) { if (c == mark.color) Icon(Icons.Default.Check, "Chosen", tint = Color.Black.copy(alpha = 0.7f), modifier = Modifier.size(18.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindButton("Highlight", mark.kind == MarkKind.HIGHLIGHT) { onChange(mark.copy(kind = MarkKind.HIGHLIGHT)) }
            KindButton("Underline", mark.kind == MarkKind.UNDERLINE) { onChange(mark.copy(kind = MarkKind.UNDERLINE)) }
            KindButton("Strike", mark.kind == MarkKind.STRIKE) { onChange(mark.copy(kind = MarkKind.STRIKE)) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onNote) { Icon(Icons.Outlined.EditNote, null); Text(if (mark.note.isNullOrBlank()) "  Add a note" else "  Edit the note") }
            TextButton(onShare) { Icon(Icons.Outlined.Share, null); Text("  Share") }
            TextButton(onPicture) { Icon(Icons.Outlined.Image, null); Text("  Picture") }
        }
        TextButton(onDelete) {
            Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
            Text("  Remove the mark", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun KindButton(label: String, chosen: Boolean, onClick: () -> Unit) {
    TextButton(onClick) {
        Text(label, color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Writing or changing the note on a passage. */
@Composable
internal fun NoteDialog(quote: String, note: String?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Note") },
        text = {
            Column {
                Text("“$quote”", fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 3)
            }
        },
        confirmButton = { TextButton({ onSave(text.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
