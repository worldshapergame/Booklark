package com.brainiac.booklark.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.speech.languageName
import com.brainiac.booklark.vision.OcrPacks
import com.brainiac.booklark.voices.ModelPack

/** Where the Apache licence, under which PaddleOCR's models are shared, is in the app. */
const val APACHE_LICENCE = "licenses/Apache-2.0.txt"

/**
 * Text recognition on the Voices and models screen: the main models (Latin-alphabet languages, Chinese, Japanese),
 * and a recogniser for each other alphabet, each with its download.
 */
@Composable
internal fun OcrSection(
    state: @Composable (ModelPack) -> VoiceModels.State?,
    onDownload: (ModelPack) -> Unit,
    onStop: (ModelPack) -> Unit,
    onDelete: (ModelPack) -> Unit,
    onLicence: () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Text recognition", style = MaterialTheme.typography.titleLarge)
            Text("PaddleOCR's models, by PaddlePaddle · Apache-2.0 licence", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Reads the text of pages that are pictures (scanned books, PDFs of page images) and of pages you scan with " +
                    "the camera, on this phone, so that they can be searched and read aloud. Booklark asks for what a book " +
                    "needs when the voice reaches such a page, or when a scan is made into a book.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val main = OcrPacks.TEXT
            Text("${main.name} · ${size(main.size)}", style = MaterialTheme.typography.titleSmall)
            Text("Languages written in the Latin alphabet, Chinese and Japanese; needed for every language",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PackState(main, state(main), onDownload, onStop, onDelete)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            val flatten = OcrPacks.FLATTEN
            Text("Page flattening · ${size(flatten.size)}", style = MaterialTheme.typography.titleSmall)
            Text("Makes the curved pages of books scanned with the camera flat. PaddleOCR's UVDoc model, after the method of Verhoeven, Magne and Sorkine-Hornung",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PackState(flatten, state(flatten), onDownload, onStop, onDelete)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("Other alphabets", style = MaterialTheme.typography.titleMedium)
            for (s in OcrPacks.SCRIPTS) {
                val p = s.pack
                Text("${p.name} · ${size(p.size)}", style = MaterialTheme.typography.titleSmall)
                Text(s.languages.map(::languageName).sortedBy { it.lowercase() }.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PackState(p, state(p), onDownload, onStop, onDelete)
            }
            TextButton(onLicence) { Text("Licence") }
        }
    }
}

/** A model's download (text recognition, translation), or that it is here. */
@Composable
internal fun PackState(pack: ModelPack, state: VoiceModels.State?, onDownload: (ModelPack) -> Unit, onStop: (ModelPack) -> Unit, onDelete: (ModelPack) -> Unit) {
    val total = pack.download
    @Composable fun progress(done: Long) = LinearProgressIndicator({ (done.toFloat() / total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
    @Composable fun note(text: String, error: Boolean = false) = Text(text, style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    when (state) {
        null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        is VoiceModels.State.Absent -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.present > 0) {
                Button({ onDownload(pack) }) { Text("Go on") }
                note("Stopped at ${size(state.present)}")
            } else {
                OutlinedButton({ onDownload(pack) }) { Text("Download") }
            }
        }
        is VoiceModels.State.Waiting -> {
            progress(state.present)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                note(if (state.again) "The connection was lost: trying again soon" else if (state.wifi) "Waiting for Wi-Fi" else "Waiting for a connection")
                TextButton({ onStop(pack) }) { Text("Stop") }
            }
        }
        is VoiceModels.State.Fetching -> {
            progress(state.done)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                note("Downloading: ${size(state.done)} of ${size(state.total)}")
                TextButton({ onStop(pack) }) { Text("Stop") }
            }
        }
        VoiceModels.State.Timing, is VoiceModels.State.Ready -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            note("Downloaded")
            TextButton({ onDelete(pack) }) { Text("Delete") }
        }
        is VoiceModels.State.Failed -> {
            note(state.message, error = true)
            Button({ onDownload(pack) }) { Text("Try again") }
        }
    }
}
