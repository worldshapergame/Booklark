package com.brainiac.booklark.ui.library

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SnippetFolder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.data.LibraryPlace
import com.brainiac.booklark.data.LibraryPlaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/** Where the books are now: the place, its folder on the phone, and how many books there are and how large. */
class BooksWhere(val place: LibraryPlace, val books: Int, val bytes: Long)

/** Shows where the library's books are kept, and moves them to another place: inside Booklark, Documents or Download. */
@Composable
fun BooksPlaceDialog(graph: AppGraph, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val places = graph.libraryPlaces
    val moving by places.moving.collectAsStateWithLifecycle()
    val where by produceState<BooksWhere?>(null, moving == null) {
        value = withContext(Dispatchers.IO) {
            val books = graph.library.library.first().books
            BooksWhere(places.place, books.size, books.sumOf { graph.storage.book(it.fileName).length() })
        }
    }
    var asked by remember { mutableStateOf<LibraryPlace?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val to = asked ?: return@rememberLauncherForActivityResult
        if (granted) places.move(to)
        else Toast.makeText(context, "Without leave to use the phone's storage, the books stay inside Booklark", Toast.LENGTH_LONG).show()
    }
    BooksPlaceSheet(
        where, moving, folders = LibraryPlace.entries.associateWith { places.folderOf(it)?.path },
        onMove = { to ->
            if (to != LibraryPlace.INSIDE && places.needsLeave) {
                asked = to
                ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                places.move(to)
            }
        },
        onOpen = { openInFiles(context, it) },
        onDismiss = onDismiss,
    )
}

/**
 * The dialog's face: where the books are ([where], null while counting), the folder each place is on the phone, a
 * move under way, and the choice of another place.
 */
@Composable
fun BooksPlaceSheet(
    where: BooksWhere?, moving: LibraryPlaces.Moving?, folders: Map<LibraryPlace, String?>,
    onMove: (LibraryPlace) -> Unit, onOpen: (String) -> Unit, onDismiss: () -> Unit,
) {
    var chosen by remember { mutableStateOf<LibraryPlace?>(null) }
    val now = where?.place
    val pick = chosen ?: now
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Where your books are") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (where == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    val count = "${where.books} ${if (where.books == 1) "book" else "books"} (${if (where.bytes >= 1_000_000_000) "%.1f GB".format(where.bytes / 1e9) else size(where.bytes)})"
                    Text(
                        if (where.place == LibraryPlace.INSIDE) "Your $count are inside Booklark, where only it sees them."
                        else "Your $count are in ${where.place.label}, in folders as in your library. The Files app and a computer see them there.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    folders[where.place]?.let { path ->
                        Text(path, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton({ onOpen(path) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp)) {
                            Icon(Icons.Outlined.FolderOpen, null, Modifier.size(18.dp))
                            Text("  Open in Files")
                        }
                    }
                }
                if (moving != null) {
                    Text("Moving them to ${moving.to.label}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    LinearProgressIndicator({ if (moving.total == 0) 0f else moving.done.toFloat() / moving.total }, Modifier.fillMaxWidth())
                    Text("${moving.done} of ${moving.total}. They can be read meanwhile.", style = MaterialTheme.typography.bodySmall)
                } else if (where != null) {
                    Text("Keep them", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    PlaceChoice(Icons.Outlined.Lock, "Inside Booklark", "Only Booklark sees them, and they go if it is uninstalled", pick == LibraryPlace.INSIDE) { chosen = LibraryPlace.INSIDE }
                    PlaceChoice(Icons.Outlined.SnippetFolder, LibraryPlace.DOCUMENTS.label, "In the phone's Documents, seen by the Files app and a computer; they stay if Booklark is uninstalled", pick == LibraryPlace.DOCUMENTS) { chosen = LibraryPlace.DOCUMENTS }
                    PlaceChoice(Icons.Outlined.SnippetFolder, LibraryPlace.DOWNLOAD.label, "In the phone's Download folder, seen as Documents is", pick == LibraryPlace.DOWNLOAD) { chosen = LibraryPlace.DOWNLOAD }
                    if (pick != LibraryPlace.INSIDE) {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(top = 6.dp)) {
                            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Text(
                                    "Each library folder is a folder there, and each book is named by its title and author. Move, rename " +
                                        "and delete books in Booklark, which keeps the folders in step: it doesn't see what the Files app " +
                                        "changes. A book converted to be read (a CBR, a Word file) keeps its converted copy inside Booklark.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (moving == null && pick != null && pick != now) TextButton({ onMove(pick); chosen = null }) { Text("Move them") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

@Composable
private fun PlaceChoice(icon: ImageVector, name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null)
        Icon(icon, null, Modifier.padding(start = 6.dp).size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Opens the phone's Files app at [path]; where it won't, the path is copied to paste in a file manager. */
private fun openInFiles(context: Context, path: String) {
    val external = android.os.Environment.getExternalStorageDirectory().path
    val relative = File(path).path.removePrefix(external).trimStart('/')
    val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$relative")
    val opened = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!opened) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Booklark's books", path))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "The folder's path is copied: paste it in a file manager", Toast.LENGTH_LONG).show()
    }
}
