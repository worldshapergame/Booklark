package com.brainiac.booklark.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.CopyWorker
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.translation.TranslateWorker
import com.brainiac.booklark.ui.library.size
import com.brainiac.booklark.voices.ModelPack

/** What the Translate dialog knows about the book and its translation into the language chosen. */
internal data class TranslateState(
    /** The book's language (a tag), when it is known. */
    val bookLanguage: String?,
    /** The languages it can be translated into (tags), and the one chosen. */
    val targets: List<String>,
    val target: String,
    /** How the book is shown now: translated into a language, laid out somehow, or (null) as it is. */
    val showing: Translations.Choice?,
    /** The models translating into [target] that aren't downloaded; null when there are none for the book's language. */
    val missing: List<ModelPack>?,
    val wifiOnly: Boolean,
    /** The job translating the book, when there is one. */
    val job: Translations.Progress?,
    /** The book is shown as pages, which keep their look with the translation drawn over them. */
    val overPages: Boolean = false,
    /** The book can be read translated as flowing text (side by side too); comics can't. */
    val flowing: Boolean = true,
    /** What a copy of the book as it is shown would be saved as ("EPUB", "PDF"…); null when it isn't shown translated into [target]. */
    val copyFormat: String? = null,
    /** Where copies are saved ("Downloads", or the folder chosen for audiobooks). */
    val copyPlace: String = "Downloads",
    /** The copy being made, or the last one made. */
    val copy: Translations.Copy? = null,
    /** The Gemini model translating first, with the reader's key (its name); null when the models here translate alone. */
    val gemini: String? = null,
    /** How many names and terms the book's glossary into [target] has (Gemini keeps to them). */
    val glossary: Int = 0,
    /** Why Gemini isn't asked for a while (it failed), when it isn't. */
    val geminiProblem: String? = null,
)

/**
 * Translate this book: into which language, and how to show it (translated, side by side, or as it is). What needs
 * downloading is said first; the translating goes on in the background, from the page being read.
 */
@Composable
internal fun TranslateDialog(
    state: TranslateState,
    onTarget: (String) -> Unit,
    onShow: (Translator.Layout?) -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
    onSaveCopy: () -> Unit = {},
    onStopCopy: () -> Unit = {},
    onGlossary: () -> Unit = {},
) {
    var picking by remember { mutableStateOf(false) }
    val target = state.target
    val job = state.job?.takeIf { it.target == target }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        icon = { Icon(Icons.Outlined.Translate, null) },
        title = { Text("Translate this book") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Into", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    Box {
                        OutlinedButton({ picking = true }) {
                            Text(Translations.name(target))
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        DropdownMenu(picking, { picking = false }, Modifier.heightIn(max = 360.dp)) {
                            for (t in state.targets) DropdownMenuItem({ Text(Translations.name(t)) }, { picking = false; onTarget(t) })
                        }
                    }
                }
                val from = state.bookLanguage?.let(Translations::name)
                if (state.gemini != null) {
                    Text(
                        "With Gemini (${state.gemini}) and your key: the book's text is sent to Google, a section at a " +
                            "time, from ${from ?: "the language each paragraph is in"}. The models on this phone translate " +
                            "what it doesn't" + (if (state.missing.isNullOrEmpty()) "." else ", downloaded when needed."),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.geminiProblem?.let {
                        Text("$it For now the models on this phone translate.", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Glossary", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (state.glossary == 0) "Names and terms to translate the same way all through"
                                else "${state.glossary} ${if (state.glossary == 1) "name or term" else "names and terms"} kept the same all through",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onGlossary) { Text("Edit") }
                    }
                } else Text(
                    when {
                        state.missing == null && from != null -> "There are no models to translate $from into ${Translations.name(target)}."
                        state.missing.isNullOrEmpty() && from == null ->
                            "Each paragraph is translated from the language it is in, on this phone: nothing is sent anywhere."
                        state.missing.isNullOrEmpty() -> "From $from, on this phone: nothing is sent anywhere."
                        else -> "From ${from ?: "the book's language"}, on this phone. It needs " +
                            state.missing.joinToString(" and ") { it.name } + " downloaded once (${size(state.missing.sumOf { it.size })})" +
                            if (state.wifiOnly) ", over Wi-Fi." else "."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.missing == null && from != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (job != null) {
                    if (job.phase == Translations.Phase.FAILED) {
                        Text(job.problem ?: "It couldn't be translated", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    } else {
                        if (job.phase == Translations.Phase.DONE) job.note?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (job.phase == Translations.Phase.TRANSLATING) LinearProgressIndicator({ job.share }, Modifier.fillMaxWidth())
                        else if (job.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(TranslateWorker.phaseText(job.phase, job.share), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            if (job.running) TextButton(onStop) { Text("Stop") }
                        }
                    }
                }
                HorizontalDivider()
                val can = state.missing != null || state.bookLanguage == null || state.gemini != null
                val shown = state.showing?.takeIf { it.target == target }?.layout
                val name = Translations.name(target)
                Choice(
                    "Translated", if (state.overPages) "Its pages in $name, the translation drawn over them" else "The book in $name",
                    shown == Translator.Layout.TRANSLATED && state.showing != null, can,
                ) {
                    onShow(Translator.Layout.TRANSLATED)
                }
                if (state.flowing) Choice(
                    "Side by side", "Each paragraph with its translation under it" + if (state.overPages) ", as flowing text" else "",
                    shown == Translator.Layout.SIDE_BY_SIDE && state.showing != null, can,
                ) {
                    onShow(Translator.Layout.SIDE_BY_SIDE)
                }
                Choice("Original", "The book as it is", state.showing == null, true) { onShow(null) }
                // a copy of the book as it is shown, when it is shown in this language
                state.copyFormat?.takeIf { state.showing?.target == target }?.let { format -> SaveCopy(state, format, onSaveCopy, onStopCopy) }
            }
        },
    )
}

/** Saving a copy of the book as it is shown translated: where it goes, how it is going, and where it went. */
@Composable
private fun SaveCopy(state: TranslateState, format: String, onSave: () -> Unit, onStop: () -> Unit) {
    val copy = state.copy?.takeIf { it.target == state.target }
    val name = Translations.name(state.target)
    val a = if (format.first() in "AEFHILMNORSX") "An" else "A"
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Save a copy", style = MaterialTheme.typography.bodyLarge)
            Text(
                if (format == "PDF") "$a $format of its pages with the translation drawn over them, saved in ${state.copyPlace} and put in your library"
                else "$a $format of the book in $name" + (if (state.showing?.layout == Translator.Layout.SIDE_BY_SIDE) ", side by side" else "") +
                    ", saved in ${state.copyPlace} and put in your library",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (copy?.running != true) TextButton(onSave) { Text("Save") }
    }
    when {
        copy == null -> {}
        copy.phase == Translations.Phase.FAILED ->
            Text(copy.problem ?: "The copy couldn't be made", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        copy.phase == Translations.Phase.DONE -> Text(
            "Saved as “${copy.name}”" + (copy.place?.let { " in $it" } ?: "") + ", and put in your library.",
            style = MaterialTheme.typography.bodyMedium,
        )
        else -> {
            if (copy.phase == Translations.Phase.TRANSLATING) LinearProgressIndicator({ copy.share }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(CopyWorker.phaseText(copy.phase, copy.share, format == "PDF"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onStop) { Text("Stop") }
            }
        }
    }
}

@Composable
private fun Choice(label: String, detail: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null, enabled = enabled)
        Column(Modifier.padding(start = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Over a page shown with its translation drawn over it: what the page is waiting for ([working] while it is being
 * done), and what a tap does about it.
 */
@Composable
internal fun PageChip(text: String, working: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    Surface(
        modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(16.dp), color = Chrome, contentColor = ChromeInk,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (working) CircularProgressIndicator(Modifier.size(14.dp), color = ChromeInk, strokeWidth = 2.dp)
            else Icon(Icons.Outlined.Translate, null, Modifier.size(16.dp))
            Text(text, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Over the page while the book is being translated: how far it has got. A tap opens the Translate dialog. */
@Composable
internal fun TranslatingChip(job: Translations.Progress, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.clickable(onClick = onClick), shape = RoundedCornerShape(16.dp), color = Chrome, contentColor = ChromeInk) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (job.phase == Translations.Phase.TRANSLATING) CircularProgressIndicator({ job.share }, Modifier.size(14.dp), color = ChromeInk, strokeWidth = 2.dp)
            else CircularProgressIndicator(Modifier.size(14.dp), color = ChromeInk, strokeWidth = 2.dp)
            Text(
                "  ${Translations.name(job.target)} · ${TranslateWorker.phaseText(job.phase, job.share)}",
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A passage selected while reading, translated with the models on the phone. */
internal sealed interface Translated {
    val text: String
    /** Being translated from [from] into [to] (tags). */
    data class Working(override val text: String, val from: String, val to: String) : Translated
    data class Done(override val text: String, val from: String, val to: String, val translation: String?) : Translated
    /** The models it needs aren't here: [missing] would translate it. */
    data class Needs(override val text: String, val from: String, val to: String, val missing: List<ModelPack>) : Translated
}

/** A selected passage's translation; another app is offered too, when there is one. */
@Composable
internal fun TranslatedDialog(
    t: Translated,
    onCopy: (String) -> Unit,
    onDownload: (List<ModelPack>) -> Unit,
    onOtherApp: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val (from, to) = when (t) {
        is Translated.Working -> t.from to t.to
        is Translated.Done -> t.from to t.to
        is Translated.Needs -> t.from to t.to
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${Translations.name(from)} → ${Translations.name(to)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(t.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis)
                when (t) {
                    is Translated.Working -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    is Translated.Done -> SelectionContainer {
                        Text(t.translation ?: "It couldn't be translated.", style = MaterialTheme.typography.bodyLarge)
                    }
                    is Translated.Needs -> Text(
                        "Translating here, on this phone, needs ${t.missing.joinToString(" and ") { it.name }} downloaded once " +
                            "(${size(t.missing.sumOf { it.size })}).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            when (t) {
                is Translated.Done -> t.translation?.let { tr -> TextButton({ onCopy(tr) }) { Text("Copy") } } ?: TextButton(onDismiss) { Text("Close") }
                is Translated.Needs -> TextButton({ onDownload(t.missing) }) { Text("Download") }
                is Translated.Working -> TextButton(onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            Row {
                onOtherApp?.let { TextButton(it) { Text("Other app") } }
                if (t !is Translated.Working) TextButton(onDismiss) { Text(if (t is Translated.Done && t.translation != null) "Close" else "Not now") }
            }
        },
    )
}

/** What a passage of a translated book was in the book: [original] (null while it is looked for), or not found. */
@Composable
internal fun OriginalDialog(selected: String, original: String?, looking: Boolean, onCopy: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("The original") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(selected, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
                when {
                    looking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    original == null -> Text("This passage wasn't found in the translation: it may not be translated yet.", style = MaterialTheme.typography.bodyMedium)
                    else -> SelectionContainer { Text(original, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        },
        confirmButton = {
            if (original != null) TextButton({ onCopy(original) }) { Text("Copy") } else TextButton(onDismiss) { Text("Close") }
        },
        dismissButton = { if (original != null) TextButton(onDismiss) { Text("Close") } },
    )
}
