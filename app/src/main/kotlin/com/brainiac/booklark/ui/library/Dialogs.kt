package com.brainiac.booklark.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Library

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.focusRequester(focus))
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton({ if (text.text.isNotBlank()) onDone(text.text) }, enabled = text.text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/**
 * A book whose file isn't on this phone was tapped: the library came back from Google's backup, which leaves book files
 * out. Adding the same file again brings the book back in place.
 */
@Composable
fun MissingBookDialog(book: BookEntity, onDismiss: () -> Unit, onAdd: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.CloudOff, null) },
        title = { Text("“${book.title}” isn't on this phone") },
        text = {
            Text(
                "Its place, notes and bookmarks came back from a backup, but the book's file didn't: Google's backup " +
                    "leaves books out, as they're large. Add the same file again, from wherever it came from, and the " +
                    "book is back where it was."
            )
        },
        confirmButton = { TextButton(onAdd) { Text("Add the file") } },
        dismissButton = { TextButton(onDismiss) { Text("Not now") } },
    )
}

@Composable
fun DeleteDialog(books: Int, folders: Int, onDismiss: () -> Unit, onDelete: (withBooks: Boolean) -> Unit) {
    var withBooks by remember { mutableStateOf(false) }
    val what = listOfNotNull(
        books.takeIf { it > 0 }?.let { "$it ${if (it == 1) "book" else "books"}" },
        folders.takeIf { it > 0 }?.let { "$it ${if (it == 1) "folder" else "folders"}" },
    ).joinToString(" and ")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete $what?") },
        text = {
            Column {
                if (books > 0) Text("Deleted books are removed from this phone along with their notes and progress.")
                if (folders > 0) {
                    Row(Modifier.fillMaxWidth().clickable { withBooks = !withBooks }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(withBooks, { withBooks = it })
                        Text("Also delete the books inside. Otherwise they move up a level.")
                    }
                }
            }
        },
        confirmButton = { TextButton({ onDelete(withBooks) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Pick a folder to move things into. Folders being moved (and everything inside them) can't be chosen. */
@Composable
fun MoveDialog(library: Library, moving: Set<Long>, onDismiss: () -> Unit, title: String = "Move to", onPick: (Long?) -> Unit) {
    val rows = remember(library) {
        val out = ArrayList<Pair<Long, Int>>()
        fun walk(parent: Long?, depth: Int) {
            for (f in library.tree.childrenOf(parent)) { out += f.id to depth; walk(f.id, depth + 1) }
        }
        walk(null, 0)
        out
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    FolderRow("Library (top level)", 0, Icons.Outlined.LocalLibrary, true) { onPick(null) }
                }
                items(rows, key = { it.first }) { (id, depth) ->
                    val blocked = moving.any { library.tree.isWithin(id, it) }
                    FolderRow(library.tree[id]?.name ?: "", depth + 1, Icons.Outlined.Folder, !blocked) { onPick(id) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FolderRow(name: String, depth: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width((depth * 18).dp))
        Icon(icon, null, Modifier.size(20.dp), tint = if (enabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.width(10.dp))
        Text(name, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant)
    }
}
