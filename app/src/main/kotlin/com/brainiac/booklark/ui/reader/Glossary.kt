package com.brainiac.booklark.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.translate.Term
import com.brainiac.booklark.translation.Translations
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A book's glossary for Gemini, into [target]: names and terms with how each is to be translated, kept the same all
 * through. Terms are added by hand or suggested by Gemini from the book's first pages ([onSuggest]); [onSave] keeps
 * them.
 */
@Composable
internal fun GlossaryDialog(
    target: String,
    terms: List<Term>,
    onSuggest: suspend () -> List<Term>,
    onSave: (List<Term>) -> Unit,
    onDismiss: () -> Unit,
) {
    val list = remember { mutableStateListOf(*terms.toTypedArray()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Glossary") },
        confirmButton = { TextButton({ onSave(list.toList()) }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        text = { GlossaryFields(target, list, onSuggest) },
    )
}

/** What [GlossaryDialog] shows: the terms in [list], which it changes, Gemini's suggestions and a new term's fields. */
@Composable
internal fun GlossaryFields(target: String, list: SnapshotStateList<Term>, onSuggest: suspend () -> List<Term>) {
    var term by remember { mutableStateOf("") }
    var translation by remember { mutableStateOf("") }
    var suggesting by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val name = Translations.name(target)
    fun known(t: String) = list.any { it.term.lowercase(Locale.ROOT) == t.trim().lowercase(Locale.ROOT) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Names and terms Gemini translates into $name the same way all through this book. Only those a " +
                "passage has are sent with it.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                {
                    suggesting = true
                    said = null
                    scope.launch {
                        try {
                            val found = onSuggest().filterNot { known(it.term) }
                            list.addAll(found)
                            said = if (found.isEmpty()) "Gemini found nothing new to add." else "Gemini added ${found.size}: change any you would translate otherwise."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            said = e.message ?: "Gemini couldn't be asked"
                        } finally {
                            suggesting = false
                        }
                    }
                },
                enabled = !suggesting,
            ) { Text("Suggest from the book") }
            if (suggesting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        said?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        HorizontalDivider()
        if (list.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodyMedium)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
            itemsIndexed(list, key = { i, t -> "$i:${t.term}" }) { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.term, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(t.translation, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    IconButton({ list.removeAt(i) }) { Icon(Icons.Outlined.Delete, "Delete ${t.term}") }
                }
            }
        }
        HorizontalDivider()
        OutlinedTextField(term, { term = it }, Modifier.fillMaxWidth(), label = { Text("Name or term in the book") }, singleLine = true)
        OutlinedTextField(translation, { translation = it }, Modifier.fillMaxWidth(), label = { Text("In $name") }, singleLine = true)
        TextButton(
            {
                list.removeAll { it.term.lowercase(Locale.ROOT) == term.trim().lowercase(Locale.ROOT) }
                list.add(Term(term.trim(), translation.trim()))
                term = ""
                translation = ""
            },
            enabled = term.isNotBlank() && translation.isNotBlank(),
        ) { Text("Add") }
    }
}
