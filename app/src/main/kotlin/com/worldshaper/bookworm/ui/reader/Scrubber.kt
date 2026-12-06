package com.worldshaper.bookworm.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/**
 * The whole book as a track: drag or tap it to go to a page. Named bookmarks are brass ticks above the track
 * and the progress ribbon hangs below it, where it can be dragged to any page. While dragging, a preview of the
 * page under the finger floats above.
 */
@Composable
fun BookScrubber(
    pages: Int, current: Int, ribbon: Int?, marks: Collection<Int>,
    ink: Color, accent: Color,
    onSeek: (Int) -> Unit, onMoveRibbon: (Int) -> Unit,
    preview: @Composable (page: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pages <= 0) return
    var seeking by remember { mutableStateOf<Int?>(null) }
    var dragging by remember { mutableStateOf<Int?>(null) }
    val seek by rememberUpdatedState(onSeek)
    val moveRibbon by rememberUpdatedState(onMoveRibbon)
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().height(62.dp).zIndex(1f)) {
        val pad = with(density) { 16.dp.toPx() }
        val full = constraints.maxWidth.toFloat()
        val track = (full - 2 * pad).coerceAtLeast(1f)
        val trackY = with(density) { 20.dp.toPx() }
        fun xOf(p: Int) = pad + track * (if (pages <= 1) 0f else p / (pages - 1f))
        fun pageAt(x: Float) = (((x - pad) / track) * (pages - 1)).roundToInt().coerceIn(0, pages - 1)

        Canvas(
            Modifier.fillMaxWidth().height(40.dp)
                .pointerInput(pages, full) { detectTapGestures { seek(pageAt(it.x)) } }
                .pointerInput(pages, full) {
                    detectHorizontalDragGestures(
                        onDragStart = { seeking = pageAt(it.x) },
                        onDragEnd = { seeking?.let { seek(it) }; seeking = null },
                        onDragCancel = { seeking = null },
                    ) { change, _ -> change.consume(); seeking = pageAt(change.position.x) }
                },
        ) {
            val shown = seeking ?: current
            val thick = 4.dp.toPx()
            drawLine(ink.copy(alpha = 0.25f), Offset(pad, trackY), Offset(pad + track, trackY), thick, StrokeCap.Round)
            drawLine(accent, Offset(pad, trackY), Offset(xOf(shown), trackY), thick, StrokeCap.Round)
            for (m in marks) {
                val x = xOf(m)
                drawLine(BookmarkBrass, Offset(x, trackY - 12.dp.toPx()), Offset(x, trackY - 4.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
            }
            drawCircle(accent, 9.dp.toPx(), Offset(xOf(shown), trackY))
            drawCircle(Color.White.copy(alpha = 0.85f), 3.dp.toPx(), Offset(xOf(shown), trackY))
        }

        if (ribbon != null) {
            val at = dragging ?: ribbon
            val handleW = with(density) { 36.dp.toPx() }
            Box(
                Modifier
                    .offset { IntOffset((xOf(at) - handleW / 2).roundToInt(), (trackY + 2.dp.toPx()).roundToInt()) }
                    .size(36.dp, 40.dp)
                    .testTag("ribbon-handle")
                    .pointerInput(pages, full, ribbon) {
                        var x = 0f
                        detectDragGestures(
                            onDragStart = { x = xOf(ribbon); dragging = ribbon },
                            onDragEnd = { dragging?.let { if (it != ribbon) moveRibbon(it) }; dragging = null },
                            onDragCancel = { dragging = null },
                        ) { change, delta -> change.consume(); x += delta.x; dragging = pageAt(x) }
                    },
                contentAlignment = Alignment.TopCenter,
            ) {
                RibbonGlyph(Modifier.size(14.dp, 30.dp))
            }
        }

        val bubble = dragging ?: seeking
        if (bubble != null) {
            val w = with(density) { 104.dp.toPx() }
            val h = with(density) { 178.dp.toPx() }
            Column(
                Modifier
                    .floating { IntOffset((xOf(bubble) - w / 2).coerceIn(0f, full - w).roundToInt(), (-h).roundToInt()) }
                    .width(104.dp)
                    .shadow(10.dp, RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(134.dp).background(Color.White)) { preview(bubble) }
                Text(
                    if (dragging != null) "Ribbon → ${bubble + 1}" else "Page ${bubble + 1}",
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** Measures without the parent's size limits and takes no space, drawn at [at] (for bubbles that float outside). */
private fun Modifier.floating(at: () -> IntOffset) = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity))
    layout(0, 0) { val o = at(); p.place(o.x, o.y) }
}
