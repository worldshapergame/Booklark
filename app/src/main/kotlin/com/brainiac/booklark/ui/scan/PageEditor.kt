package com.brainiac.booklark.ui.scan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.scan.ScanPhoto
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One photo's page (or two), to be changed: its corners set by hand, turned, cleaned or left as it was, split into
 * two pages or not, moved, or taken out. Each change makes the page again at once, shown as it comes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageEditor(
    photo: ScanPhoto,
    pages: List<File>,
    /** The number of its first page in the book. */
    number: Int,
    /** Where the photo is among them all, and how many there are. */
    place: Int,
    photos: Int,
    onCorners: () -> Unit,
    onTurn: (Int) -> Unit,
    onClean: (Boolean) -> Unit,
    onSplit: (ScanPhoto.Split) -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val two = photo.split == ScanPhoto.Split.TWO || (photo.split == ScanPhoto.Split.AUTO && photo.pages == 2)
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the pages") } },
                title = { Text(if (photo.pages == 2) "Pages $number and ${number + 1}" else "Page $number") },
                actions = {
                    IconButton({ onMove(-1) }, enabled = place > 0) { Icon(Icons.Outlined.ChevronLeft, "Move it earlier") }
                    IconButton({ onMove(1) }, enabled = place < photos - 1) { Icon(Icons.Outlined.ChevronRight, "Move it later") }
                    IconButton(onDelete) { Icon(Icons.Outlined.Delete, "Take this page out") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Tool(Icons.Outlined.Crop, "Corners", onClick = onCorners)
                    Tool(Icons.AutoMirrored.Outlined.RotateLeft, "Turn left") { onTurn(-1) }
                    Tool(Icons.AutoMirrored.Outlined.RotateRight, "Turn right") { onTurn(1) }
                    Tool(Icons.Outlined.AutoFixHigh, if (photo.clean) "Cleaned" else "As taken", selected = photo.clean) { onClean(!photo.clean) }
                    Tool(Icons.AutoMirrored.Outlined.MenuBook, "Two pages", selected = two) {
                        onSplit(if (two) ScanPhoto.Split.ONE else ScanPhoto.Split.TWO)
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(16.dp), contentAlignment = Alignment.Center) {
            if (photo.pages == 0 || pages.isEmpty()) {
                CircularProgressIndicator()
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    for ((i, f) in pages.withIndex()) {
                        PageThumb(f, Modifier.weight(1f).fillMaxSize(), maxSide = 1400, description = "Page ${number + i}")
                    }
                }
            }
        }
    }
}

@Composable
private fun Tool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    TextButton(onClick, enabled = enabled, modifier = Modifier.widthIn(min = 72.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
            ) { Icon(icon, null, tint = tint) }
            Spacer(Modifier.height(2.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
        }
    }
}

/**
 * Setting a page's corners by hand on its photo ([picture], [scale] of the photo's size): four handles to drag, with
 * a magnifier under the finger so a corner can be put exactly on the page's. [quad] is where they are now (x, y of the
 * top left, top right, bottom right and bottom left, in the photo's pixels; null: a little in from the photo's edges).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CornersEditor(
    picture: ImageBitmap?,
    scale: Float,
    quad: List<Float>?,
    onDone: (List<Float>?) -> Unit,
    onCancel: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onCancel) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Cancel") } },
                title = { Text("Corners") },
            )
        },
        containerColor = Color.Black,
    ) { pad ->
        if (picture == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        // the corners in the picture's pixels
        var corners by remember(picture, quad) {
            mutableStateOf(
                quad?.chunked(2)?.map { Offset(it[0] * scale, it[1] * scale) } ?: run {
                    val w = picture.width.toFloat()
                    val h = picture.height.toFloat()
                    listOf(Offset(w * 0.08f, h * 0.08f), Offset(w * 0.92f, h * 0.08f), Offset(w * 0.92f, h * 0.92f), Offset(w * 0.08f, h * 0.92f))
                },
            )
        }
        Column(Modifier.padding(pad).fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(20.dp)) {
                val density = LocalDensity.current
                val boxW = with(density) { maxWidth.toPx() }
                val boxH = with(density) { maxHeight.toPx() }
                val fit = min(boxW / picture.width, boxH / picture.height)
                val shown = Size(picture.width * fit, picture.height * fit)
                val origin = Offset((boxW - shown.width) / 2, (boxH - shown.height) / 2)
                fun toScreen(p: Offset) = origin + p * fit
                fun toPicture(p: Offset) = Offset(
                    ((p.x - origin.x) / fit).coerceIn(0f, picture.width.toFloat()),
                    ((p.y - origin.y) / fit).coerceIn(0f, picture.height.toFloat()),
                )
                var held by remember { mutableStateOf(-1) }
                val reach = with(density) { 48.dp.toPx() }
                val loupe = with(density) { 56.dp.toPx() }
                Canvas(
                    Modifier.fillMaxSize().semantics { contentDescription = "The photo, with the page's corners to drag" }.pointerInput(picture, fit) {
                        detectDragGestures(
                            onDragStart = { at ->
                                val near = corners.withIndex().minByOrNull { (_, c) -> (toScreen(c) - at).getDistance() }
                                held = if (near != null && (toScreen(near.value) - at).getDistance() <= reach) near.index else -1
                            },
                            onDragEnd = { held = -1 },
                            onDragCancel = { held = -1 },
                            onDrag = { change, by ->
                                if (held >= 0) {
                                    change.consume()
                                    corners = corners.toMutableList().also { it[held] = toPicture(toScreen(it[held]) + by) }
                                }
                            },
                        )
                    },
                ) {
                    drawImage(picture, srcOffset = IntOffset.Zero, srcSize = IntSize(picture.width, picture.height),
                        dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()), dstSize = IntSize(shown.width.roundToInt(), shown.height.roundToInt()))
                    val s = corners.map(::toScreen)
                    val outline = Path().apply { moveTo(s[0].x, s[0].y); for (i in 1 until 4) lineTo(s[i].x, s[i].y); close() }
                    // the photo outside the page, dimmed
                    val outside = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(Rect(origin, shown))
                        addPath(outline)
                    }
                    drawPath(outside, Color.Black.copy(alpha = 0.45f))
                    drawPath(outline, Amber, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
                    for ((i, c) in s.withIndex()) {
                        drawCircle(Color.White, (if (i == held) 13 else 11).dp.toPx(), c)
                        drawCircle(Amber, (if (i == held) 9 else 7).dp.toPx(), c)
                    }
                    // the magnifier: the corner held, larger, above the finger (below it near the top)
                    if (held >= 0) {
                        val c = s[held]
                        val zoom = 2.5f
                        val at = Offset(c.x, if (c.y - loupe * 2.2f > 0) c.y - loupe * 1.8f else c.y + loupe * 1.8f)
                        val circle = Path().apply { addOval(Rect(at, loupe)) }
                        clipPath(circle) {
                            drawRect(Color.Black, Offset(at.x - loupe, at.y - loupe), Size(loupe * 2, loupe * 2))
                            val k = fit * zoom
                            val o = at - corners[held] * k
                            drawImage(picture, srcOffset = IntOffset.Zero, srcSize = IntSize(picture.width, picture.height),
                                dstOffset = IntOffset(o.x.roundToInt(), o.y.roundToInt()),
                                dstSize = IntSize((picture.width * k).roundToInt(), (picture.height * k).roundToInt()))
                            val sk = corners.map { at + (it - corners[held]) * k }
                            val zoomed = Path().apply { moveTo(sk[0].x, sk[0].y); for (i in 1 until 4) lineTo(sk[i].x, sk[i].y); close() }
                            drawPath(zoomed, Amber, style = Stroke(2.dp.toPx()))
                        }
                        drawCircle(Color.White, loupe, at, style = Stroke(2.dp.toPx()))
                        drawLine(Color.White, at - Offset(8.dp.toPx(), 0f), at + Offset(8.dp.toPx(), 0f), 1.dp.toPx())
                        drawLine(Color.White, at - Offset(0f, 8.dp.toPx()), at + Offset(0f, 8.dp.toPx()), 1.dp.toPx())
                    }
                }
            }
            Surface(color = Color.Black, contentColor = Color.White) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton({ onDone(null) }) { Text("Find the page", color = Color.White) }
                    TextButton({
                        corners = listOf(Offset(0f, 0f), Offset(picture.width.toFloat(), 0f),
                            Offset(picture.width.toFloat(), picture.height.toFloat()), Offset(0f, picture.height.toFloat()))
                    }) { Text("Whole photo", color = Color.White) }
                    Spacer(Modifier.weight(1f))
                    TextButton({ onDone(corners.flatMap { listOf(it.x / scale, it.y / scale) }) }) { Text("Done", color = Amber) }
                }
            }
        }
    }
}
