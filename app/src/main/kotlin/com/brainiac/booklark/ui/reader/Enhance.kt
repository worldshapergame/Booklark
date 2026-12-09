package com.brainiac.booklark.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.artifex.mupdf.fitz.Matrix
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.PagePicture
import com.brainiac.booklark.enhance.BookPictures
import com.brainiac.booklark.enhance.CopyPlan
import com.brainiac.booklark.enhance.EnhanceCopyWorker
import com.brainiac.booklark.enhance.Enhancement
import com.brainiac.booklark.ui.library.size
import com.brainiac.booklark.vision.Upscaler
import kotlin.math.roundToInt

/** What the Enhance pages dialog shows. */
internal data class EnhanceState(
    /** The model the book's pictures are enhanced with as it is read, or null: they aren't. */
    val chosen: Upscaler.Kind?,
    /** What they are made on: the graphics chip's name, "" for the processor, null while that is found out. */
    val runsOn: String?,
    /** The library couldn't be loaded: nothing is enhanced on this phone. */
    val unavailable: Boolean = false,
    /** This page has pictures made larger, to be compared with how they were. */
    val canCompare: Boolean = false,
    /** The room this book's enhanced pictures take. */
    val stored: Long = 0,
    /** What a copy of the book with its pictures enhanced is made as; null: none can be. */
    val copyKind: CopyPlan.Kind? = null,
    /** Where copies are saved. */
    val copyPlace: String = "Downloads",
    /** How large the copy comes to at most, once worked out. */
    val estimate: Long? = null,
    /** The copy being made, or how the last one went. */
    val copy: Enhancement.Copy? = null,
    /** The pages are cleaned up as they are drawn. */
    val cleaned: Boolean = false,
    /** The model a copy is made with. */
    val copyModel: Upscaler.Kind = chosen ?: Upscaler.Kind.FAITHFUL,
)

/**
 * Reader ⋮ → Enhance pages: cleaning the pages up as they are drawn (instant), which model makes the book's small
 * pictures larger as it is read (or none), what it runs on, comparing this page with how it was, forgetting what was
 * made, and saving a copy of the book with all its pictures enhanced.
 */
@Composable
internal fun EnhanceDialog(
    state: EnhanceState,
    onChoose: (Upscaler.Kind?) -> Unit,
    onCompare: () -> Unit,
    onForget: () -> Unit,
    onDismiss: () -> Unit,
    onSaveCopy: () -> Unit = {},
    onStopCopy: () -> Unit = {},
    onClean: (Boolean) -> Unit = {},
    onCopyModel: (Upscaler.Kind) -> Unit = {},
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        icon = { Icon(Icons.Outlined.AutoFixHigh, null) },
        title = { Text("Enhance pages") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "All done on this phone; nothing is sent anywhere.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().toggleable(state.cleaned, role = Role.Switch, onValueChange = onClean),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Clean and sharpen", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Instant, on every page: yellowed or grey paper made white, the type darker and crisper. " +
                                "Photographs are left as they are.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(state.cleaned, null)
                }
                HorizontalDivider()
                Text("Make small pictures larger", style = MaterialTheme.typography.titleSmall)
                Text(
                    "With AI, a few pages ahead as you read: only pictures with too few pixels for the screen, as in " +
                        "low-resolution scans and comics. " + when {
                        state.unavailable -> "It can't run on this phone."
                        state.runsOn == null -> "Looking for the phone's graphics chip…"
                        state.runsOn.isEmpty() -> "It runs on this phone's processor: a page can take a while."
                        else -> "It runs on this phone's graphics chip, ${state.runsOn}."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.unavailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val can = !state.unavailable
                Choice("Off", "The pictures as they are", state.chosen == null, true) { onChoose(null) }
                Choice(
                    "Faithful", "Type, drawings and scans stay true to the original, only sharper. Photographs are left as they are.",
                    state.chosen == Upscaler.Kind.FAITHFUL, can,
                ) { onChoose(Upscaler.Kind.FAITHFUL) }
                Choice(
                    "Sharp", "Sharper still, and photographs too, though fine detail may be made up. Twice as slow.",
                    state.chosen == Upscaler.Kind.SHARP, can,
                ) { onChoose(Upscaler.Kind.SHARP) }
                if (state.canCompare || state.stored > 0) HorizontalDivider()
                if (state.canCompare) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("This page, before and after", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onCompare) { Text("Compare") }
                }
                if (state.stored > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Enhanced pictures kept", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${size(state.stored)} for this book; made again when needed",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onForget) { Text("Forget") }
                }
                if (state.copyKind != null && !state.unavailable) SaveCopy(state, onSaveCopy, onStopCopy, onCopyModel)
            }
        },
    )
}

/** Saving a copy of the book with all its pictures enhanced: what it is, how large, how it is going, where it went. */
@Composable
private fun SaveCopy(state: EnhanceState, onSave: () -> Unit, onStop: () -> Unit, onModel: (Upscaler.Kind) -> Unit) {
    val copy = state.copy
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Save an enhanced copy", style = MaterialTheme.typography.bodyLarge)
            Text(
                when (state.copyKind) {
                    CopyPlan.Kind.PDF -> "A PDF with all its pictures enhanced, its text, links and contents as they are"
                    CopyPlan.Kind.COMIC -> "A comic book (CBZ) of its pages with their pictures enhanced"
                    else -> "The picture enhanced"
                } + ", saved in ${state.copyPlace} and put in your library. " + when {
                    state.estimate == null -> "Working out its size…"
                    state.estimate == 0L -> "Its pictures are sharp enough already."
                    else -> "Up to about ${size(state.estimate)}."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (copy?.running != true) TextButton(onSave) { Text("Save") }
    }
    if (copy?.running != true) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("With", style = MaterialTheme.typography.bodyMedium)
        for (k in listOf(Upscaler.Kind.FAITHFUL, Upscaler.Kind.SHARP)) FilterChip(
            state.copyModel == k, { onModel(k) },
            { Text(if (k == Upscaler.Kind.FAITHFUL) "Faithful" else "Sharp") },
        )
    }
    when {
        copy == null -> {}
        copy.phase == Enhancement.Phase.FAILED ->
            Text(copy.problem ?: "The copy couldn't be made", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        copy.phase == Enhancement.Phase.DONE -> Text(
            "Saved as “${copy.name}”" + (copy.place?.let { " in $it" } ?: "") + ", and put in your library.",
            style = MaterialTheme.typography.bodyMedium,
        )
        else -> {
            if (copy.phase == Enhancement.Phase.ENHANCING) LinearProgressIndicator({ copy.share }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(EnhanceCopyWorker.phaseText(copy.phase, copy.share), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onStop) { Text("Stop") }
            }
        }
    }
}

@Composable
private fun Choice(label: String, detail: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, enabled = enabled)
        Column(Modifier.padding(start = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Over the page while its pictures are being enhanced: how far it has got. A tap opens the dialog. */
@Composable
internal fun EnhancingChip(done: Float, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.clickable(onClick = onClick), shape = RoundedCornerShape(16.dp), color = Chrome, contentColor = ChromeInk) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (done > 0f) CircularProgressIndicator({ done }, Modifier.size(14.dp), color = ChromeInk, strokeWidth = 2.dp)
            else CircularProgressIndicator(Modifier.size(14.dp), color = ChromeInk, strokeWidth = 2.dp)
            Icon(Icons.Outlined.AutoFixHigh, null, Modifier.padding(start = 8.dp).size(16.dp))
            Text(
                "Enhancing this page's pictures" + if (done > 0f) " · ${(done * 100).roundToInt()}%" else "…",
                Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A page's picture before and after, filling the screen: what is left of the divider as it was, what is right of it
 * enhanced. The divider follows the finger. [load] draws both for a view of the size given, in pixels.
 */
@Composable
internal fun CompareDialog(load: suspend (width: Int, height: Int) -> Pair<ImageBitmap, ImageBitmap>?, onDismiss: () -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val density = LocalDensity.current
            val w = with(density) { maxWidth.roundToPx() }
            val h = with(density) { maxHeight.roundToPx() }
            val shots by produceState<Result<Pair<ImageBitmap, ImageBitmap>?>?>(null, w, h) { value = runCatching { load(w, h) } }
            var split by remember { mutableFloatStateOf(0.5f) }
            val pair = shots?.getOrNull()
            when {
                shots == null -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
                pair == null -> Text(
                    "Nothing on this page has been enhanced yet", Modifier.align(Alignment.Center).padding(32.dp),
                    color = Color.White, style = MaterialTheme.typography.bodyLarge,
                )
                else -> {
                    val (before, after) = pair
                    Canvas(
                        Modifier.fillMaxSize().semantics { contentDescription = "Before and after, split at ${(split * 100).roundToInt()}%" }
                            .pointerInput(Unit) {
                                detectDragGestures(onDragStart = { split = (it.x / size.width).coerceIn(0f, 1f) }) { change, _ ->
                                    split = (change.position.x / size.width).coerceIn(0f, 1f)
                                }
                            },
                    ) {
                        val at = IntOffset(((size.width - after.width) / 2).roundToInt(), ((size.height - after.height) / 2).roundToInt())
                        val sz = IntSize(after.width, after.height)
                        drawImage(after, dstOffset = at, dstSize = sz)
                        val x = size.width * split
                        clipRect(right = x) { drawImage(before, dstOffset = at, dstSize = sz) }
                        // the divider, with a knob to take hold of
                        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                        drawCircle(Color.White, 14.dp.toPx(), Offset(x, size.height / 2))
                        drawCircle(Color.Black.copy(alpha = 0.5f), 10.dp.toPx(), Offset(x, size.height / 2))
                    }
                    Label("Before", Modifier.align(Alignment.BottomStart))
                    Label("Enhanced", Modifier.align(Alignment.BottomEnd))
                }
            }
            IconButton(onDismiss, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape)) {
                Icon(Icons.Default.Close, "Close", tint = Color.White)
            }
        }
    }
}

@Composable
private fun Label(text: String, modifier: Modifier) {
    Text(
        text, modifier.navigationBarsPadding().padding(16.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = Color.White, style = MaterialTheme.typography.labelLarge,
    )
}

/**
 * The largest enhanced picture on page [index], drawn [width]×[height] pixels about its middle as it was and as it
 * is now, at two screen pixels to each of the original's pixels so the difference shows; when none is (only the
 * page's clean-up is on), the page's middle at twice the size it fits. Null if neither changes the page.
 */
internal suspend fun comparePictures(mu: MuBook, pictures: BookPictures?, index: Int, width: Int, height: Int): Pair<ImageBitmap, ImageBitmap>? {
    val done = pictures?.on(index)?.pictures.orEmpty().map { p ->
        PagePicture(p.w, p.h, Matrix(p.at[0], p.at[1], p.at[2], p.at[3], p.at[4], p.at[5]))
    }
    val page = mu.bounds(index)
    val fit = minOf(width / page.width, height / page.height)
    val p = done.maxByOrNull { it.widthPt * it.heightPt }
    if (p == null && !mu.cleaned) return null
    val scale = if (p == null) fit * 2f else maxOf(fit, 2f * p.width / p.widthPt.coerceAtLeast(1f))
    val box = p?.box ?: page
    val x = (((box.x0 + box.x1) / 2 - page.x0) * scale - width / 2f).roundToInt()
    val y = (((box.y0 + box.y1) / 2 - page.y0) * scale - height / 2f).roundToInt()
    val before = mu.renderArea(index, page, scale, x, y, width, height, swapped = false).bitmap
    val after = mu.renderArea(index, page, scale, x, y, width, height, swapped = true, clean = true).bitmap
    return before.asImageBitmap() to after.asImageBitmap()
}
