package com.brainiac.booklark.ui.scan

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.scan.ScanSession
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.ui.library.size
import java.io.File

/** A page as the review shows it: made from photo [photo] (its [page]th), or that photo itself while it is made. */
class Tile(val photo: Int, val page: Int, val file: File, val made: Boolean)

/** The scan's pages in order, each photo not made yet standing for its page(s) meanwhile. */
fun tiles(session: ScanSession, dir: File): List<Tile> = session.photos.flatMap { p ->
    if (p.pages == 0) listOf(Tile(p.id, 0, File(dir, p.file), false))
    else (0 until p.pages).map { Tile(p.id, it, File(dir, p.pageFile(it)), true) }
}

/**
 * The scan's pages, to be looked over before the book is made: each one a tap from being changed, more to be added
 * with the camera or from photos, and the book made. [before] pages were the book's already (when adding to one).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewScreen(
    tiles: List<Tile>,
    before: Int,
    adding: String?,
    /** How many pages curve, and the flattener's download (null: it is here, or no page curves). */
    curved: Int,
    flattener: VoiceModels.State?,
    flattenerSize: Long,
    onFlatten: () -> Unit,
    onPage: (Int) -> Unit,
    onCamera: () -> Unit,
    onPhotos: () -> Unit,
    onThrowAway: () -> Unit,
    onMake: () -> Unit,
    onClose: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    val added = tiles.size - before
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, "Close") } },
                title = {
                    Text(
                        when {
                            adding != null -> "$added new ${if (added == 1) "page" else "pages"}"
                            else -> "${tiles.size} ${if (tiles.size == 1) "page" else "pages"}"
                        },
                    )
                },
                actions = {
                    IconButton(onCamera) { Icon(Icons.Outlined.CameraAlt, "Take more pages") }
                    IconButton(onPhotos) { Icon(Icons.Outlined.PhotoLibrary, "Add photos") }
                    Box {
                        IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(more, { more = false }) {
                            DropdownMenuItem(
                                { Text(if (adding != null) "Throw the new pages away" else "Throw the scan away") },
                                { more = false; onThrowAway() },
                                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                    if (adding != null) Text("Adding to “$adding”", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                    Button(onMake, Modifier.fillMaxWidth(), enabled = tiles.isNotEmpty()) {
                        Text(if (adding != null) "Add the pages to the book" else "Make the book")
                    }
                }
            }
        },
    ) { pad ->
        if (tiles.isEmpty()) {
            Column(
                Modifier.padding(pad).fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text("No pages yet", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onCamera) { Text("Take pages") }
                    OutlinedButton(onPhotos) { Text("Choose photos") }
                }
            }
            return@Scaffold
        }
        LazyVerticalGrid(
            GridCells.Adaptive(104.dp),
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (curved > 0 && flattener != null) item(span = { GridItemSpan(maxLineSpan) }) {
                FlattenNote(curved, flattener, flattenerSize, onFlatten)
            }
            items(tiles.withIndex().toList(), key = { (_, t) -> "${t.photo}.${t.page}.${t.made}" }) { (i, t) ->
                PageTile(i + 1, t, isNew = i >= before, onClick = { onPage(t.photo) })
            }
        }
    }
}

@Composable
private fun PageTile(number: Int, tile: Tile, isNew: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.72f).clip(RoundedCornerShape(4.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                .background(Color.White).clickable(onClick = onClick)
                .semantics { contentDescription = "Page $number" },
        ) {
            PageThumb(tile.file, Modifier.fillMaxSize())
            if (!tile.made) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "$number", style = MaterialTheme.typography.labelMedium,
            color = if (isNew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Pages that curve, and page flattening that would make them flat: its download, as far as it has got. */
@Composable
internal fun FlattenNote(curved: Int, state: VoiceModels.State, bytes: Long, onDownload: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (curved == 1) "A page curves, near the spine perhaps." else "$curved pages curve, near the spine perhaps.",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "Page flattening makes curved pages flat, so their lines come out straight and read better. It is downloaded once.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (state) {
                is VoiceModels.State.Fetching -> {
                    LinearProgressIndicator({ (state.done.toFloat() / bytes).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    Text("Downloading: ${size(state.done)} of ${size(bytes)}", style = MaterialTheme.typography.bodySmall)
                }
                is VoiceModels.State.Waiting -> {
                    LinearProgressIndicator({ (state.present.toFloat() / bytes).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                    Text(if (state.wifi) "Waiting for Wi-Fi" else "Waiting for a connection", style = MaterialTheme.typography.bodySmall)
                }
                is VoiceModels.State.Failed -> {
                    Text(state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onDownload) { Text("Try again") }
                }
                is VoiceModels.State.Ready, VoiceModels.State.Timing -> Text("Flattening the pages", style = MaterialTheme.typography.bodySmall)
                is VoiceModels.State.Absent -> OutlinedButton(onDownload) { Text("Download page flattening (${size(bytes)})") }
            }
        }
    }
}

/** Asked before a scan's pages are left: kept for later, thrown away, or not left after all. */
@Composable
internal fun LeaveDialog(pages: Int, adding: Boolean, onKeep: () -> Unit, onThrowAway: () -> Unit, onStay: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onStay,
        title = { Text(if (adding) "Keep the new pages?" else "Keep the scan?") },
        text = {
            Text(
                if (adding) "The $pages new ${if (pages == 1) "page isn't" else "pages aren't"} in the book yet. Keep them to go on later, or throw them away."
                else "The book isn't made yet. Keep its $pages ${if (pages == 1) "page" else "pages"} to go on later, or throw them away.",
                textAlign = TextAlign.Start,
            )
        },
        confirmButton = { TextButton(onKeep) { Text("Keep for later") } },
        dismissButton = {
            Row {
                TextButton(onThrowAway) { Text("Throw away", color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.width(4.dp))
                TextButton(onStay) { Text("Cancel") }
            }
        },
    )
}
