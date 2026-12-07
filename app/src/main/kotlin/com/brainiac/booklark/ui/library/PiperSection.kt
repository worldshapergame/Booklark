package com.brainiac.booklark.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.speech.PiperVoices
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.voices.PiperCatalog
import com.brainiac.booklark.voices.PiperLicences
import com.brainiac.booklark.voices.PiperVoice
import java.util.Locale

/** A language's Piper voices, as the screen lists them: its name, and its voices with the suggested one first. */
internal class PiperLanguage(val language: String, val name: String, val voices: List<PiperVoice>)

/** The catalog's languages by name, each with its voices, the suggested one first and then the better before the worse. */
internal fun piperLanguages(catalog: PiperCatalog, locale: Locale = Locale.getDefault()): List<PiperLanguage> {
    val best = PiperVoices.recommended(catalog)
    return catalog.voices.groupBy { it.language }.map { (language, voices) ->
        val name = Locale.forLanguageTag(language.replace('_', '-')).getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
        val first = best.getValue(language)
        PiperLanguage(language, name, listOf(first) + voices.filter { it !== first }.sortedByDescending(PiperVoices::quality))
    }.sortedBy { it.name.lowercase(locale) }
}

/**
 * Piper's voices on the Voices and models screen: a row for each language, which opens ([open]) to its voices, each
 * downloaded on its own. [installed] are the ids of the voice packs downloaded; [state] gives a voice's download.
 */
@Composable
fun PiperSection(
    catalog: PiperCatalog,
    installed: Set<String>,
    open: String?,
    onOpen: (String?) -> Unit,
    state: @Composable (PiperVoice) -> VoiceModels.State?,
    onDownload: (PiperVoice) -> Unit = {},
    onStop: (PiperVoice) -> Unit = {},
    onDelete: (PiperVoice) -> Unit = {},
    onTime: (PiperVoice) -> Unit = {},
    onCredit: (PiperVoice) -> Unit = {},
) {
    val languages = remember(catalog) { piperLanguages(catalog) }
    val sizes = remember(catalog) { catalog.voices.map { it.size }.let { (it.minOrNull() ?: 0L) to (it.maxOrNull() ?: 0L) } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Piper voices", style = MaterialTheme.typography.titleLarge)
        Text(
            "Lighter voices in ${languages.size} languages, among them many Supertonic doesn't speak. Each is downloaded on " +
                "its own (${size(sizes.first)} to ${size(sizes.second)}). Where Supertonic speaks the language and is " +
                "downloaded, it reads instead, unless you choose a Piper voice.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("Made with Piper and espeak-ng (GPL 3.0) · each voice under its own licence", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (l in languages) {
            val here = l.voices.count { catalog.pack(it).id in installed }
            val isOpen = open == l.language
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(if (isOpen) null else l.language) }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(l.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        listOfNotNull(
                            if (l.voices.size == 1) "1 voice" else "${l.voices.size} voices",
                            if (here > 0) "$here downloaded" else null,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (here > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (isOpen) "Close" else "Open")
            }
            if (isOpen) for ((k, v) in l.voices.withIndex()) {
                PiperVoiceRow(catalog, v, suggested = k == 0 && l.voices.size > 1, state(v),
                    { onDownload(v) }, { onStop(v) }, { onDelete(v) }, { onTime(v) }, { onCredit(v) })
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun PiperVoiceRow(
    catalog: PiperCatalog,
    v: PiperVoice,
    suggested: Boolean,
    state: VoiceModels.State?,
    onDownload: () -> Unit,
    onStop: () -> Unit,
    onDelete: () -> Unit,
    onTime: () -> Unit,
    onCredit: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(PiperCatalog.title(v.name), style = MaterialTheme.typography.titleMedium)
            if (suggested) Text("Suggested", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            listOfNotNull(
                "${PiperVoices.qualityName(v.quality).replaceFirstChar { it.uppercase() }} quality",
                if (v.speakers.isNotEmpty()) "${minOf(v.speakers.size, PiperVoices.SPEAKERS)} speakers" else null,
                size(v.size),
                v.licences.map(PiperLicences::short).distinct().joinToString(" and "),
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModelState(catalog.pack(v), state, onDownload, onStop, onDelete, onTime)
        TextButton(onCredit) { Text("Licence and credit") }
    }
}
