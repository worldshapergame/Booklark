package com.brainiac.booklark.ui.audiobook

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.audiobook.Audiobook
import com.brainiac.booklark.audiobook.AudiobookJob
import com.brainiac.booklark.core.audiobook.AudiobookText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** The YouTube app, which takes a video shared to it into its upload screen. */
const val YOUTUBE = "com.google.android.youtube"

/** The audiobooks made and those being made, over the whole screen. */
@Composable
fun AudiobooksDialog(graph: AppGraph, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val books = graph.audiobooks
    val made by books.made.collectAsStateWithLifecycle(emptyList())
    val jobs by books.jobs.collectAsStateWithLifecycle(emptyList())
    var saving by remember { mutableStateOf<Audiobook?>(null) }
    var deleting by remember { mutableStateOf<Audiobook?>(null) }
    var uploading by remember { mutableStateOf<Audiobook?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val place by placeName(books.place)
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val a = saving ?: return@rememberLauncherForActivityResult
        saving = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out -> books.open(a)!!.use { it.copyTo(out, 1 shl 16) } } != null
                }.getOrDefault(false)
            }
            Toast.makeText(context, if (ok) "Saved" else "It couldn't be saved there", Toast.LENGTH_SHORT).show()
        }
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        AudiobooksScreen(
            made, jobs, onClose = onClose,
            place = place, onChangePlace = { choosing = true },
            onStop = books::stop, onDismiss = books::dismiss,
            onPlay = { a -> open(context, books.shared(a), a.mime) },
            onShare = { a ->
                val send = Intent(Intent.ACTION_SEND).setType(a.mime).putExtra(Intent.EXTRA_STREAM, books.shared(a))
                    .putExtra(Intent.EXTRA_SUBJECT, a.sharedTitle).putExtra(Intent.EXTRA_TITLE, a.sharedTitle)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onSave = { a -> saving = a; save.launch(a.name) },
            onUpload = { uploading = it },
            onDelete = { deleting = it },
        )
        uploading?.let { a ->
            YouTubeDialog(
                a, onCopy = { label, text -> copy(context, label, text) },
                onOpen = { uploading = null; toYouTube(context, a, books.shared(a)) },
                onDismiss = { uploading = null },
            )
        }
        deleting?.let { a ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Delete this ${if (a.video) "video" else "audiobook"}?") },
                text = { Text("${a.sharedTitle}, ${size(context, a.size)}, ${where(a)}. Copies saved or shared elsewhere stay.") },
                confirmButton = { TextButton({ deleting = null; scope.launch(Dispatchers.IO) { books.delete(a) } }) { Text("Delete") } },
                dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
            )
        }
        PlaceChooser(books.place, choosing) { choosing = false }
    }
}

/** Where it is: "in Downloads", "in Audiobooks" (a folder chosen), or kept inside Booklark. */
fun where(a: Audiobook): String = a.place?.let { "in $it" } ?: "kept in Booklark"

/** The list's face: what is being made (with its progress and a button to stop it), then what was made. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudiobooksScreen(
    made: List<Audiobook>, jobs: List<AudiobookJob>, onClose: () -> Unit,
    place: String, onChangePlace: () -> Unit,
    onStop: (UUID) -> Unit, onDismiss: (UUID) -> Unit,
    onPlay: (Audiobook) -> Unit, onShare: (Audiobook) -> Unit, onSave: (Audiobook) -> Unit,
    onUpload: (Audiobook) -> Unit, onDelete: (Audiobook) -> Unit,
) {
    val context = LocalContext.current
    Scaffold(
        topBar = { TopAppBar(title = { Text("Audiobooks") }, navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, "Close") } }) },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SaveToRow(place, onChangePlace) }
            if (made.isEmpty() && jobs.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Headphones, null, Modifier.padding(bottom = 8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("No audiobooks yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Select a book in the library (or open it), then ⋮ › Make an audiobook.",
                        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(jobs, key = { it.id }) { j -> JobCard(j, onStop, onDismiss) }
            items(made, key = { it.name }) { a ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp, 14.dp, 8.dp, 6.dp)) {
                        Text(listOfNotNull(a.title, a.part).joinToString(": "), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        a.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                        Text(
                            listOfNotNull(
                                if (a.video) "Video" else "Audio", duration(a.durationMs), size(context, a.size),
                                a.chapters.size.takeIf { it > 1 }?.let { "$it chapters" },
                            ).joinToString(" · "),
                            Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                        )
                        Text(where(a).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Read by ${a.voice}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(Modifier.padding(top = 4.dp)) {
                            Action(Icons.Outlined.PlayArrow, "Play") { onPlay(a) }
                            if (a.video) Action(Icons.Outlined.Upload, "Upload to YouTube") { onUpload(a) }
                            Action(Icons.Outlined.Share, "Share") { onShare(a) }
                            Action(Icons.Outlined.SaveAlt, "Save a copy") { onSave(a) }
                            Action(Icons.Outlined.Delete, "Delete") { onDelete(a) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JobCard(j: AudiobookJob, onStop: (UUID) -> Unit, onDismiss: (UUID) -> Unit) {
    val kind = if (j.video) "video" else "audiobook"
    Surface(color = if (j.state == AudiobookJob.State.FAILED) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp, 14.dp, 8.dp, 6.dp)) {
            when (j.state) {
                AudiobookJob.State.FAILED -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.WarningAmber, null, Modifier.padding(end = 8.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
                        Text("The $kind of ${j.title} wasn't made", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    j.message?.let { Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
                    TextButton({ onDismiss(j.id) }, Modifier.align(Alignment.End)) { Text("OK") }
                }
                else -> {
                    val making = j.state == AudiobookJob.State.MAKING
                    Text(if (making) "Making the $kind of ${j.title}" else "Waiting to make the $kind of ${j.title}",
                        style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (making) {
                        LinearProgressIndicator({ j.progress }, Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp))
                        Text(
                            (j.stage?.let { listOf(it, "${(j.progress * 100).toInt()}%") }
                                ?: listOfNotNull("${(j.progress * 100).toInt()}%", AudiobookText.timestamp(j.heardMs) + " made", j.chapter)).joinToString(" · "),
                            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text("After the one being made", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton({ onStop(j.id) }, Modifier.align(Alignment.End)) { Text("Stop") }
                }
            }
        }
    }
}

@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick) {
        Icon(icon, null, Modifier.padding(end = 6.dp))
        Text(label)
    }
}

/**
 * Before YouTube opens: its title and description to copy (the YouTube app may not take them from Booklark, so the
 * description is also put on the clipboard as it opens).
 */
@Composable
fun YouTubeDialog(a: Audiobook, onCopy: (String, String) -> Unit, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val title = a.sharedTitle
    val description = a.description
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Upload to YouTube") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "YouTube opens with the video, to upload from your account. If it leaves the title or description empty, " +
                        "paste them in: the description is copied when YouTube opens.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Copyable("Title", title) { onCopy("Title", title) }
                Copyable("Description", description, lines = 8) { onCopy("Description", description) }
                Text(
                    "The description says a machine voice reads it, as the voice's licence asks. Upload only books you may share.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onOpen) { Text("Open YouTube") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Copyable(label: String, text: String, lines: Int = 2, onCopy: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(text, Modifier.heightIn(max = (lines * 20).dp), style = MaterialTheme.typography.bodySmall, maxLines = lines, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onCopy, Modifier.width(44.dp)) { Icon(Icons.Outlined.ContentCopy, "Copy the ${label.lowercase()}") }
        }
    }
}

private fun copy(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}

private fun open(context: Context, uri: Uri, mime: String) {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(view)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app on this phone plays it: share it, or save it where a player finds it", Toast.LENGTH_LONG).show()
    }
}

/**
 * The video to the YouTube app's upload screen, with its title and description offered (YouTube decides what it
 * takes) and the description on the clipboard. Without YouTube, to any app that takes a video.
 */
private fun toYouTube(context: Context, a: Audiobook, uri: Uri) {
    val description = a.description
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Description", description))
    val send = Intent(Intent.ACTION_SEND).setType("video/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TITLE, a.sharedTitle)
        .putExtra(Intent.EXTRA_SUBJECT, a.sharedTitle)
        .putExtra(Intent.EXTRA_TEXT, description)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    send.clipData = ClipData.newRawUri(a.sharedTitle, uri)
    try {
        context.startActivity(Intent(send).setPackage(YOUTUBE))
        Toast.makeText(context, "The description is copied: paste it if YouTube's box is empty", Toast.LENGTH_LONG).show()
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "The YouTube app isn't here: choose where to send the video", Toast.LENGTH_LONG).show()
        context.startActivity(Intent.createChooser(send, "Upload the video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun duration(ms: Long): String {
    val m = (ms + 30_000) / 60_000
    return when {
        ms < 60_000 -> "${ms / 1000} s"
        m < 60 -> "$m min"
        else -> "${m / 60} h ${m % 60} min"
    }
}

private fun size(context: Context, bytes: Long) = Formatter.formatShortFileSize(context, bytes)
