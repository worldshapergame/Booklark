package com.worldshaper.bookworm.ui.library

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.remember

/** Where things can be dropped: a folder, or the top level of the library (null). */
data class DropTarget(val folder: Long?)

/**
 * Long-press-and-drag of books and folders onto folders and breadcrumbs. Items and targets report
 * their bounds in root coordinates; the dragged picture follows the finger at [pointer].
 */
@Stable
class DragDropState {
    var dragging by mutableStateOf<List<ShelfItem>>(emptyList())
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set
    var hover by mutableStateOf<DropTarget?>(null)
        private set
    /** Where in the dragged picture the finger holds it. */
    var grab by mutableStateOf(Offset.Zero)
        private set
    val targets = mutableStateMapOf<DropTarget, Rect>()
    private var travelled = 0f
    private var invalid: Set<Long> = emptySet()

    val active get() = dragging.isNotEmpty()

    fun start(items: List<ShelfItem>, at: Offset, grabAt: Offset, forbidden: Set<Long>) {
        dragging = items; pointer = at; grab = grabAt; travelled = 0f; invalid = forbidden; hover = null
    }

    fun move(by: Offset) {
        pointer += by
        travelled += by.getDistance()
        hover = targets.entries.firstOrNull { (t, r) -> r.contains(pointer) && (t.folder == null || t.folder !in invalid) }?.key
    }

    /** Ends the drag: the target it was dropped on (if any), and whether it really moved (else it was a long press). */
    fun end(): Pair<DropTarget?, Boolean> {
        val r = hover to (travelled > 24f)
        dragging = emptyList(); hover = null
        return r
    }

    fun cancel() { dragging = emptyList(); hover = null }
}

/** Marks a composable as a place to drop on. */
fun Modifier.dropTarget(state: DragDropState, target: DropTarget): Modifier =
    onGloballyPositioned { state.targets[target] = it.boundsInRoot() }

/**
 * Tap to open, long press to select, long press and drag to move. [items] gives what a drag carries
 * (the whole selection when this item is part of it); [forbidden] the folders it may not be dropped into.
 */
fun Modifier.shelfGestures(
    state: DragDropState,
    key: Any,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    items: () -> List<ShelfItem>,
    forbidden: () -> Set<Long>,
    onDrop: (List<ShelfItem>, DropTarget) -> Unit,
): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    var bounds = remember { Rect.Zero }
    this
        .onGloballyPositioned { bounds = it.boundsInRoot() }
        .pointerInput(key) { detectTapGestures(onTap = { onTap() }) }
        .pointerInput(key) {
            detectDragGesturesAfterLongPress(
                onDragStart = { local ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    state.start(items(), bounds.topLeft + local, local, forbidden())
                },
                onDrag = { change, amount -> change.consume(); state.move(amount) },
                onDragEnd = {
                    val carried = state.dragging
                    val (target, moved) = state.end()
                    if (!moved) onLongPress() else if (target != null) onDrop(carried, target)
                },
                onDragCancel = { state.cancel() },
            )
        }
}
