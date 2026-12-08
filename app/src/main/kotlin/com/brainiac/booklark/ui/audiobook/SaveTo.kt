package com.brainiac.booklark.ui.audiobook

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.audiobook.AudiobookPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the place audiobooks go to is called ("Downloads", or the chosen folder's name), kept up to date. */
@Composable
fun placeName(place: AudiobookPlace): State<String> {
    val folder by place.folder.collectAsState()
    return produceState(if (folder == null) AudiobookPlace.DOWNLOADS else "", folder) {
        value = withContext(Dispatchers.IO) { place.name(folder) }
    }
}

/** "Saved to Downloads", with a button to choose another place. */
@Composable
fun SaveToRow(place: String, onChange: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Folder, null, Modifier.padding(end = 10.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Saved to $place", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        TextButton(onChange) { Text("Change") }
    }
}

/** Downloads, or a folder chosen with Android's folder picker. [folder] is the chosen folder's name, if one is. */
@Composable
fun PlaceDialog(downloads: Boolean, folder: String?, onDownloads: () -> Unit, onFolder: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save audiobooks to") },
        text = {
            Column {
                Option("Downloads", "The phone's Downloads folder, where file managers and players find them", downloads, onDownloads)
                Option(
                    if (!downloads && folder != null) folder else "A folder you choose",
                    if (!downloads) "Tap to choose another" else "Anywhere on the phone, a memory card, or a cloud drive's app",
                    !downloads, onFolder,
                )
                Text(
                    "Audiobooks already made stay where they are.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Done") } },
    )
}

@Composable
private fun Option(name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** While [open], the choice of where audiobooks go; a folder is picked with Android's folder picker. */
@Composable
fun PlaceChooser(place: AudiobookPlace, open: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val folder by place.folder.collectAsState()
    val name by placeName(place)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) runCatching { place.choose(tree) }.onFailure {
            Toast.makeText(context, "Booklark wasn't let write to that folder: choose another", Toast.LENGTH_LONG).show()
        }
    }
    if (open) PlaceDialog(
        downloads = folder == null, folder = folder?.let { name },
        onDownloads = { place.choose(null); onDone() },
        onFolder = { onDone(); pick.launch(folder) },
        onDismiss = onDone,
    )
}
