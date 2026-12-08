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
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.voices.ModelPack
import java.util.Locale

/** Where the Mozilla Public Licence, under which Firefox's translation models are shared, is in the app. */
const val MPL_LICENCE = "licenses/MPL-2.0.txt"

/** A language books can be translated from or into, with its model into English and its model out of it. */
internal data class TranslationLanguage(val code: String, val name: String, val into: ModelPack?, val outOf: ModelPack?) {
    val packs get() = listOfNotNull(into, outOf)

    companion object {
        /** Every language of [catalog] but English, by name. */
        fun all(catalog: TranslationCatalog): List<TranslationLanguage> {
            val codes = catalog.models.flatMap { listOf(it.from, it.to) }.filter { it != TranslationCatalog.ENGLISH }.distinct()
            return codes.map { c ->
                TranslationLanguage(
                    c, TranslationCatalog.name(c),
                    catalog.model(c, TranslationCatalog.ENGLISH)?.let(catalog::pack),
                    catalog.model(TranslationCatalog.ENGLISH, c)?.let(catalog::pack),
                )
            }.sortedBy { it.name.lowercase(Locale.ROOT) }
        }
    }
}

/**
 * Translation on the Voices and models screen: each language's two models (into English and out of it), opened with a
 * tap, each with its download. Books are translated between two other languages through English, with both.
 */
@Composable
internal fun TranslationSection(
    catalog: TranslationCatalog,
    installed: Set<String>,
    open: String?,
    onOpen: (String?) -> Unit,
    state: @Composable (ModelPack) -> VoiceModels.State?,
    onDownload: (ModelPack) -> Unit,
    onStop: (ModelPack) -> Unit,
    onDelete: (ModelPack) -> Unit,
    onLicence: () -> Unit,
) {
    val languages = remember(catalog) { TranslationLanguage.all(catalog) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Translation", style = MaterialTheme.typography.titleLarge)
            Text("Firefox Translations models, by Mozilla · MPL-2.0 licence", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "These models translate books, and passages you select, on this phone: they send nothing anywhere. Each language has a " +
                    "model into English and one out of it; between two other languages a book goes through English, with " +
                    "both. Booklark asks for what a book needs when you translate it.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val here = languages.filter { l -> l.packs.any { it.id in installed } }
            if (here.isNotEmpty()) Text(
                "Downloaded: " + here.joinToString(", ") { it.name },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (l in languages) {
                val key = KEY + l.code
                val opened = open == key
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(if (opened) null else key) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(l.name, style = MaterialTheme.typography.titleSmall)
                        val got = l.packs.filter { it.id in installed }
                        Text(
                            when {
                                got.size == l.packs.size -> "Downloaded"
                                got.isNotEmpty() -> "${direction(l, got.single())} downloaded"
                                l.packs.size == 1 -> "${direction(l, l.packs.single())} only · ${size(l.packs.single().size)}"
                                else -> size(l.packs.sumOf { it.size }) + " for both"
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(if (opened) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (opened) "Close" else "Open")
                }
                if (opened) Column(Modifier.padding(start = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in l.packs) {
                        Text("${direction(l, p)} · ${size(p.size)}", style = MaterialTheme.typography.bodyMedium)
                        PackState(p, state(p), onDownload, onStop, onDelete)
                    }
                }
            }
            TextButton(onLicence) { Text("Licence") }
        }
    }
}

/** Which way [pack] translates: "Italian → English" or "English → Italian". */
private fun direction(l: TranslationLanguage, pack: ModelPack) =
    if (pack == l.into) "${l.name} → English" else "English → ${l.name}"

private const val KEY = "translation:"
