package com.brainiac.booklark.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.translate.Gemini

/** What the Gemini card shows: the settings, and a key being checked or refused. */
internal data class GeminiCardState(
    val hasKey: Boolean,
    val on: Boolean,
    val model: String?,
    val models: List<Gemini.Model>,
    val checking: Boolean = false,
    val problem: String? = null,
)

/**
 * Gemini on the Voices and models screen: the reader's own key (checked, then sealed on the phone), the model, and
 * whether books are translated with it. Without a key, Gemini is never contacted.
 */
@Composable
internal fun GeminiCard(
    state: GeminiCardState,
    onSave: (String) -> Unit,
    onModel: (String) -> Unit,
    onOn: (Boolean) -> Unit,
    onForget: () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Gemini, with your own key", style = MaterialTheme.typography.titleLarge)
            Text("Optional · Google's Gemini API", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "With your key, Gemini translates books first, a section at a time with each book's glossary, and the " +
                    "models on this phone translate what it doesn't. The text of the books you translate is then sent to " +
                    "Google under your key's terms. Without a key nothing is sent.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!state.hasKey) {
                var key by remember { mutableStateOf("") }
                OutlinedTextField(
                    key, { key = it.trim() }, Modifier.fillMaxWidth(),
                    label = { Text("Gemini API key") }, singleLine = true, enabled = !state.checking,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                )
                Text(
                    "Make one at aistudio.google.com. It is kept sealed on this phone and left out of backups.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button({ onSave(key) }, enabled = key.isNotEmpty() && !state.checking) { Text("Save and check") }
                    if (state.checking) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Asking Gemini…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                Text("Your key is saved, sealed on this phone.", style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Model", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    var picking by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton({ picking = true }, enabled = state.models.isNotEmpty()) {
                            Text(state.models.firstOrNull { it.id == state.model }?.name ?: state.model ?: "None")
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        DropdownMenu(picking, { picking = false }, Modifier.heightIn(max = 360.dp)) {
                            val suggested = Gemini.suggested(state.models)
                            for (m in state.models) DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(m.name)
                                        Text(m.id + if (m == suggested) " · suggested" else "", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                                onClick = { picking = false; onModel(m.id) },
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Translate books with Gemini", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (state.on) "Books you translate are sent to Google" else "Only the models on this phone translate",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(state.on, onOn)
                }
                TextButton(onForget) { Text("Forget the key") }
            }
            state.problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        }
    }
}
