package com.brainiac.booklark.ui.scan

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.vision.AutoShutter
import java.io.File

/** Over the camera's picture: the page found (its corners in the screen's pixels; null: none), and the shutter's stage. */
class CameraView(val outline: List<Offset>?, val stage: AutoShutter.Stage, val steady: Float = 0f)

internal val Amber = Color(0xFFFFB300)
internal val Taken = Color(0xFF43A047)

/** What the camera screen says the shutter is at, in a few words. */
internal fun cameraHint(view: CameraView, auto: Boolean): String = when (view.stage) {
    AutoShutter.Stage.LOOKING -> "Looking for a page"
    AutoShutter.Stage.HOLD_STILL -> if (auto) "Hold still" else "Tap the button to take the page"
    AutoShutter.Stage.TAKE, AutoShutter.Stage.TAKEN -> "Taken: turn the page"
}

/**
 * Taking pages with the camera: its picture ([preview]) with the page found outlined (white while looked for, amber
 * as it is held still, filling green towards being taken), whether pages are taken by themselves, the torch, the
 * shutter, and the last page taken with how many there are (a tap shows them all).
 */
@Composable
internal fun CameraScreen(
    preview: @Composable () -> Unit,
    view: CameraView,
    auto: Boolean,
    torch: Boolean,
    last: File?,
    count: Int,
    taking: Boolean,
    /** Goes up by one with every photo taken: the screen flashes. */
    flash: Int,
    onAuto: (Boolean) -> Unit,
    onTorch: (Boolean) -> Unit,
    onShutter: () -> Unit,
    onPages: () -> Unit,
    onClose: () -> Unit,
) {
    val white = remember { Animatable(0f) }
    LaunchedEffect(flash) {
        if (flash > 0) {
            white.snapTo(0.7f)
            white.animateTo(0f, tween(260))
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        preview()
        Canvas(Modifier.fillMaxSize()) {
            val o = view.outline ?: return@Canvas
            if (o.size < 4) return@Canvas
            val path = Path().apply {
                moveTo(o[0].x, o[0].y)
                for (i in 1 until 4) lineTo(o[i].x, o[i].y)
                close()
            }
            val (stroke, fill) = when (view.stage) {
                AutoShutter.Stage.LOOKING -> Color.White.copy(alpha = 0.85f) to null
                AutoShutter.Stage.HOLD_STILL -> Amber to Taken.copy(alpha = 0.45f * view.steady.coerceIn(0f, 1f))
                AutoShutter.Stage.TAKE, AutoShutter.Stage.TAKEN -> Taken to Taken.copy(alpha = 0.25f)
            }
            fill?.let { drawPath(path, it) }
            drawPath(path, stroke, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round))
            for (p in o) drawCircle(stroke, 5.dp.toPx(), p)
        }
        Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = white.value)))

        // the top: leave, whether pages are taken by themselves, the torch
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClose) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            Text("Take by itself", color = Color.White, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(8.dp))
            Switch(auto, onAuto)
            IconButton({ onTorch(!torch) }) {
                Icon(if (torch) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff, if (torch) "Torch off" else "Torch on", tint = Color.White)
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(color = Color.Black.copy(alpha = 0.55f), contentColor = Color.White, shape = RoundedCornerShape(50)) {
                Text(cameraHint(view, auto), Modifier.padding(horizontal = 14.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.size(12.dp))
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // the last page taken, and how many
                Box(Modifier.weight(1f)) {
                    if (count > 0) Box(
                        Modifier.size(56.dp, 72.dp).clip(RoundedCornerShape(6.dp)).border(2.dp, Color.White, RoundedCornerShape(6.dp))
                            .clickable(onClick = onPages).semantics { contentDescription = "Show the pages" },
                    ) {
                        PageThumb(last, Modifier.fillMaxSize(), maxSide = 200)
                        Box(
                            Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) { Text("$count", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall) }
                    }
                }
                // the shutter
                Box(
                    Modifier.size(76.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(7.dp).clip(CircleShape)
                        .background(if (taking) Color.White.copy(alpha = 0.5f) else Color.White)
                        .clickable(enabled = !taking, onClick = onShutter)
                        .semantics { contentDescription = "Take the page" },
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (count > 0) TextButton(onPages) { Text("Done", color = Color.White, style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
    }
}

/** In place of the camera when it may not be used: why, asking again, or choosing photos instead. */
@Composable
internal fun NoCamera(refused: Boolean, onAsk: () -> Unit, onSettings: () -> Unit, onPhotos: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        IconButton(onClose, Modifier.statusBarsPadding().padding(4.dp)) { Icon(Icons.Default.Close, "Close") }
        Column(
            Modifier.align(Alignment.Center).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Scanning needs the camera", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(
                "Booklark uses the camera only while you scan pages, to find each page and take it. The photos stay on this phone." +
                    if (refused) " Allow the camera in Booklark's settings, or make the book from photos you've taken." else "",
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            )
            Button(if (refused) onSettings else onAsk) { Text(if (refused) "Open settings" else "Allow the camera") }
            OutlinedButton(onPhotos) {
                Icon(Icons.Outlined.PhotoLibrary, null)
                Spacer(Modifier.width(8.dp))
                Text("Choose photos instead")
            }
        }
    }
}
