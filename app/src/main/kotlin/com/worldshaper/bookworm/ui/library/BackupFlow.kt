package com.worldshaper.bookworm.ui.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.worldshaper.bookworm.AppGraph
import com.worldshaper.bookworm.data.BackupManifest
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

/** The name a new backup file is offered under. */
fun backupFileName(today: LocalDate = LocalDate.now()) = "Bookworm backup $today.zip"

/** Writes a backup of everything to [uri], in the background; the library's banner tells how it goes. */
fun AppGraph.backUp(context: Context, uri: Uri, withFiles: Boolean) = scope.launch {
    backups.started(restoring = false)
    try {
        val out = try { context.contentResolver.openOutputStream(uri, "wt") } catch (_: FileNotFoundException) { null }
            ?: context.contentResolver.openOutputStream(uri, "w") ?: error("can't write there")
        val n = backups.write(out, withFiles)
        backups.finished("Backed up ${plural(n, "book")}" + if (withFiles) " with their files" else " (notes, places and settings)")
    } catch (e: Throwable) {
        Log.w("Backup", "backup failed", e)
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
        backups.finished("The backup failed: ${e.message ?: e.javaClass.simpleName}", failed = true)
    }
}

/** Reads what the backup at [uri] holds, or null when it isn't one. */
suspend fun AppGraph.peekBackup(context: Context, uri: Uri): BackupManifest? =
    runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()?.let { backups.peek(it) }

/** Brings back the backup at [uri], merged into the library, in the background. */
fun AppGraph.restore(context: Context, uri: Uri, withSettings: Boolean) = scope.launch {
    backups.started(restoring = true)
    try {
        val r = backups.restore(context.contentResolver.openInputStream(uri) ?: error("can't read it"), withSettings)
        backups.finished(listOfNotNull(
            "Added ${plural(r.added, "book")}",
            r.updated.takeIf { it > 0 }?.let { "brought ${plural(it, "book")} up to date" },
            r.marks.takeIf { it > 0 }?.let { plural(it, "mark") },
            r.bookmarks.takeIf { it > 0 }?.let { plural(it, "bookmark") },
            r.waiting.takeIf { it > 0 }?.let { "notes for ${plural(it, "book")} wait until you import ${if (it == 1) "it" else "them"}" },
        ).joinToString(" · "))
    } catch (e: Throwable) {
        Log.w("Backup", "restore failed", e)
        backups.finished("Couldn't bring it back: ${e.message ?: e.javaClass.simpleName}", failed = true)
    }
}

internal fun plural(n: Int, one: String) = "$n ${if (n == 1) one else one + "s"}"

/** Asks what goes into a backup: the book files too, or only what you did with them. */
@Composable
fun BackupDialog(books: Int, filesSize: Long?, onDismiss: () -> Unit, onBackUp: (withFiles: Boolean) -> Unit) {
    val context = LocalContext.current
    var withFiles by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Back up the library") },
        text = {
            Column {
                Choice(
                    withFiles, { withFiles = true }, "Everything, with the books",
                    "${plural(books, "book")}, covers, folders, notes, places, reading time and settings" +
                        (filesSize?.let { " · about ${Formatter.formatShortFileSize(context, it)}" } ?: ""),
                )
                Spacer(Modifier.height(8.dp))
                Choice(
                    !withFiles, { withFiles = false }, "Everything but the book files",
                    "A small file. Notes and places come back to each book when you import it again.",
                )
            }
        },
        confirmButton = { TextButton({ onBackUp(withFiles) }) { Text("Choose where") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Choice(selected: Boolean, onClick: () -> Unit, title: String, detail: String) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected, null, Modifier.padding(top = 2.dp, end = 12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Shows what a backup holds before bringing it back. */
@Composable
fun RestoreDialog(m: BackupManifest, onDismiss: () -> Unit, onRestore: (withSettings: Boolean) -> Unit) {
    var withSettings by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bring back this backup?") },
        text = {
            Column {
                Text("Made " + DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(m.made)), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                for (line in listOfNotNull(
                    plural(m.books.size, "book") + if (m.withFiles) ", with their files" else " (the book files aren't in it)",
                    plural(m.folders.size, "folder").takeIf { m.folders.isNotEmpty() },
                    (plural(m.marks, "mark") + if (m.notes > 0) ", ${m.notes} with notes" else "").takeIf { m.marks > 0 },
                    plural(m.bookmarks, "bookmark").takeIf { m.bookmarks > 0 },
                    "Reading on ${plural(m.days, "day")}".takeIf { m.days > 0 },
                )) Text("•  $line", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(10.dp))
                Text(
                    "It joins what is here: nothing is deleted, and books you already have keep their folder. Where you are in a book " +
                        "comes from whichever phone read it last.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (m.settings.isNotEmpty()) Row(
                    Modifier.fillMaxWidth().toggleable(withSettings, role = Role.Checkbox) { withSettings = it }.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(withSettings, null, Modifier.padding(end = 12.dp))
                    Text("Also use its settings", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton({ onRestore(withSettings && m.settings.isNotEmpty()) }) { Text("Bring back") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
