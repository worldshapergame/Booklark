package com.brainiac.booklark.ui.scan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.speech.languageName
import com.brainiac.booklark.ui.library.size
import com.brainiac.booklark.ui.reader.recognisedLanguages

/**
 * Making the book from the scan: what it is called (suggested by its first page when that can be read now, else when
 * the book is made), the folder it goes in, and the language its text is in, with what reading it needs downloaded.
 * [adding] is the book's title when pages are added to one: it keeps its folder.
 */
@Composable
internal fun MakeBookDialog(
    adding: String?,
    pages: Int,
    title: String,
    onTitle: (String) -> Unit,
    suggesting: Boolean,
    folder: String,
    onFolder: () -> Unit,
    language: String,
    onLanguage: (String) -> Unit,
    missingBytes: Long,
    wifiOnly: Boolean,
    onMake: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (adding != null) "Add the pages" else "Make the book") },
        text = {
            MakeBookFields(adding, pages, title, onTitle, suggesting, folder, onFolder, language, onLanguage, missingBytes, wifiOnly)
        },
        confirmButton = { Button(onMake) { Text(if (adding != null) "Add them" else "Make the book") } },
        dismissButton = { TextButton(onDismiss) { Text("Not yet") } },
    )
}

/** What [MakeBookDialog] asks: the title, the folder, the language, and what reading it needs downloaded. */
@Composable
internal fun MakeBookFields(
    adding: String?,
    pages: Int,
    title: String,
    onTitle: (String) -> Unit,
    suggesting: Boolean,
    folder: String,
    onFolder: () -> Unit,
    language: String,
    onLanguage: (String) -> Unit,
    missingBytes: Long,
    wifiOnly: Boolean,
) {
    var choosing by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (adding != null) "$pages ${if (pages == 1) "page" else "pages"} in all. The book's text is read again only on pages that are new or changed."
            else "$pages ${if (pages == 1) "page" else "pages"}. Their text is read on this phone, so the book can be searched and read aloud.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            title, onTitle, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Title") },
            placeholder = { Text(if (suggesting) "Reading the first page…" else "From its first page") },
            trailingIcon = if (suggesting) ({ CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }) else null,
            supportingText = when {
                suggesting -> ({ Text("Reading the first page for its title…") })
                title.isBlank() -> ({ Text("Left empty, its first page gives it one") })
                else -> null
            },
        )
        if (adding == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Put it in", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onFolder) {
                Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp))
                Text(" $folder", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Its text is in", style = MaterialTheme.typography.bodyMedium)
            Box {
                OutlinedButton({ choosing = true }) {
                    Text(languageName(language))
                    Icon(Icons.Default.ArrowDropDown, null)
                }
                DropdownMenu(choosing, { choosing = false }, Modifier.heightIn(max = 360.dp)) {
                    for (l in recognisedLanguages()) DropdownMenuItem(
                        text = { Text(languageName(l)) },
                        onClick = { onLanguage(l); choosing = false },
                    )
                }
            }
        }
        if (missingBytes > 0) Text(
            "Reading it needs text recognition downloaded once: ${size(missingBytes)}" +
                (if (wifiOnly) ", over Wi-Fi (as set in Voices and models)." else "."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "It is made in the background: you can go on reading meanwhile.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
