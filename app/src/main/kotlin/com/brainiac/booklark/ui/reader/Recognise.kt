package com.brainiac.booklark.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.speech.languageName
import com.brainiac.booklark.ui.library.size
import com.brainiac.booklark.vision.OcrPacks
import com.brainiac.booklark.voices.ModelPack
import java.util.Locale

/** The languages whose text can be recognised, by their names in the phone's language. */
internal fun recognisedLanguages(): List<String> = OcrPacks.LANGUAGES.sortedBy { languageName(it).lowercase() }

/**
 * The language a book's pictures of text are first offered to be read in: what it was thought to be in, else the
 * book's own, else the phone's, as long as its text can be recognised.
 */
internal fun firstLanguage(asked: String?, book: String?): String {
    val can = OcrPacks.LANGUAGES
    fun code(t: String?) = t?.substringBefore('-')?.substringBefore('_')?.lowercase()
    return listOf(code(asked), code(book), Locale.getDefault().language).firstOrNull { it != null && it in can } ?: "en"
}

/**
 * Asked when reading aloud reaches a page that is a picture of text (a scanned book): which language the book is in,
 * and whether to download what recognises its text. [missing] says which models a language still needs.
 */
@Composable
internal fun RecognitionDialog(
    asked: String?, book: String?, wifiOnly: Boolean, missing: (String) -> List<ModelPack>,
    onRead: (String) -> Unit, onNotNow: () -> Unit,
) {
    var language by rememberSaveable { mutableStateOf(firstLanguage(asked, book)) }
    var choosing by remember { mutableStateOf(false) }
    val needs = remember(language) { missing(language) }
    val bytes = needs.sumOf { it.size }
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Its pages are pictures") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "This page is a picture of text, as in a scanned book. Booklark can recognise the text on this phone, " +
                        "a page or two ahead of the voice, and read that.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The book is in", style = MaterialTheme.typography.bodyMedium)
                    Box {
                        OutlinedButton({ choosing = true }) {
                            Text(languageName(language))
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        DropdownMenu(choosing, { choosing = false }, Modifier.heightIn(max = 360.dp)) {
                            for (l in recognisedLanguages()) DropdownMenuItem(
                                text = { Text(languageName(l)) },
                                onClick = { language = l; choosing = false },
                            )
                        }
                    }
                }
                Text(
                    if (bytes > 0) "That needs text recognition downloaded once: ${size(bytes)}" +
                        (if (wifiOnly) ", over Wi-Fi (as set in Voices and models)." else ".")
                    else "Text recognition is downloaded already.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { Button({ onRead(language) }) { Text(if (bytes > 0) "Download and read" else "Read") } },
        dismissButton = { TextButton(onNotNow) { Text("Not now") } },
    )
}

/**
 * What downloading [packs] has got to, in a few words, for the bar over the page ([what] is downloading); null when it
 * can't be said, or nothing is being downloaded.
 */
internal fun fetchingNote(states: List<VoiceModels.State?>, packs: List<ModelPack>, what: String = "text recognition"): String? {
    if (states.isEmpty() || states.any { it == null }) return null
    states.filterIsInstance<VoiceModels.State.Failed>().firstOrNull()?.let { return "${what.replaceFirstChar { it.uppercase() }} couldn't be downloaded: ${it.message}" }
    if (states.all { it is VoiceModels.State.Absent }) return null
    val total = packs.sumOf { it.size }
    val done = states.zip(packs).sumOf { (s, p) ->
        when (s) {
            is VoiceModels.State.Fetching -> s.done
            is VoiceModels.State.Waiting -> s.present
            is VoiceModels.State.Absent -> s.present
            is VoiceModels.State.Ready, VoiceModels.State.Timing -> p.size
            else -> 0L
        }
    }
    if (states.any { it is VoiceModels.State.Waiting && it.wifi } && states.none { it is VoiceModels.State.Fetching }) {
        return "Waiting for Wi-Fi to download $what (${size(total)})"
    }
    return "Downloading $what: ${size(done)} of ${size(total)}"
}
