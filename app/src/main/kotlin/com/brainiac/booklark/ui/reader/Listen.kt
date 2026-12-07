package com.brainiac.booklark.ui.reader

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.SettingsVoice
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.brainiac.booklark.core.speech.NoteTime
import com.brainiac.booklark.core.speech.RunningText
import com.brainiac.booklark.data.ListenPrefs
import com.brainiac.booklark.speech.Listening
import com.brainiac.booklark.speech.Sleep
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.speech.languageName
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The [Placed.kind] of the sentence being read aloud. */
internal const val SAID_KIND = -3

/** The [Placed.kind] of the word being read aloud. */
internal const val SAYING_KIND = -4

/** The colour the voice's sentence and word are shown in. */
internal const val SaidColor = 0xFF5B9BD5.toInt()

/** "1.25×" */
internal fun speedText(speed: Float): String {
    val r = (speed * 100).roundToInt() / 100f
    val s = if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString().trimEnd('0')
    return "$s×"
}

/** What the sleep timer is set to, in words: "Stops in 12 min", "Stops at the end of the chapter". */
internal fun sleepText(sleep: Sleep?, now: Long): String? = when (sleep) {
    null -> null
    is Sleep.After -> {
        val left = ceil((sleep.until - now) / 60_000.0).toInt().coerceAtLeast(0)
        if (left <= 1) "Stops in a minute" else "Stops in $left min"
    }
    is Sleep.ChapterEnd -> "Stops at the end of the chapter"
}

/**
 * The bar over the page while a book is read aloud: back and on a sentence, pause, the speed, the sleep timer, the
 * voice's settings and stop. Under it, a word on what is happening when there is something to say.
 */
@Composable
internal fun ListenBar(
    listening: Listening, speed: Float,
    onToggle: () -> Unit, onSkip: (Int) -> Unit, onSpeed: (Float) -> Unit,
    onSleep: (Int?) -> Unit, onSleepChapter: () -> Unit, onVoice: () -> Unit,
    /** Puts the bar away: reading goes on (stopping is in the reader's controls and the notification). */
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    /** What the download of text recognition has got to, while reading waits for it. */
    fetching: String? = null,
) {
    val now by produceState(SystemClock.elapsedRealtime(), listening.sleep) {
        while (listening.sleep is Sleep.After) { value = SystemClock.elapsedRealtime(); delay(1000) }
    }
    Surface(modifier, shape = RoundedCornerShape(26.dp), color = Chrome, contentColor = ChromeInk, shadowElevation = 6.dp) {
        Column(Modifier.width(IntrinsicSize.Max)) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ onSkip(-1) }, Modifier.size(44.dp)) { Icon(Icons.Default.SkipPrevious, "Previous sentence") }
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onToggle), contentAlignment = Alignment.Center) {
                    if (listening.playing && listening.waiting) CircularProgressIndicator(Modifier.size(40.dp), color = ChromeAccent, strokeWidth = 2.dp)
                    Icon(
                        if (listening.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (listening.playing) "Pause" else "Read on", Modifier.size(30.dp),
                    )
                }
                IconButton({ onSkip(1) }, Modifier.size(44.dp)) { Icon(Icons.Default.SkipNext, "Next sentence") }
                SpeedButton(speed, onSpeed)
                SleepButton(listening.sleep != null, onSleep, onSleepChapter)
                IconButton(onVoice, Modifier.size(44.dp)) { Icon(Icons.Outlined.RecordVoiceOver, "Voices and reading aloud") }
                IconButton(onHide, Modifier.size(44.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Hide these controls") }
            }
            val line = when {
                listening.problem != null -> listening.problem
                listening.fetching -> fetching ?: "Downloading text recognition: reading goes on once it is here"
                listening.recognising != null && listening.utterance == null -> "Recognising the text of page ${listening.recognising + 1}…"
                listening.needs != null -> "This page is a picture of text"
                listening.ended -> "Read to the end of the book"
                listening.waiting && listening.playing && listening.utterance == null -> "Getting the voice ready…"
                else -> sleepText(listening.sleep, now)
            }
            if (line != null) Text(
                line, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = ChromeInk.copy(alpha = 0.75f), textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val SpeedPresets = listOf(0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f)

@Composable
private fun SpeedButton(speed: Float, onSpeed: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, Modifier.widthIn(min = 56.dp)) {
            Text(speedText(speed), color = ChromeInk, style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(open, { open = false }) {
            var moving by remember(speed) { mutableFloatStateOf(speed) }
            Column(Modifier.width(280.dp).padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("Speed  ${speedText(moving)}", style = MaterialTheme.typography.titleSmall)
                Slider(
                    moving, { moving = (it * 20).roundToInt() / 20f },
                    valueRange = ListenPrefs.MIN_SPEED..ListenPrefs.MAX_SPEED, onValueChangeFinished = { onSpeed(moving) },
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in SpeedPresets) FilterChip(p == speed, { onSpeed(p); open = false }, label = { Text(speedText(p)) })
                }
            }
        }
    }
}

private val SleepMinutes = listOf(5, 10, 15, 20, 30, 45, 60, 90)

@Composable
private fun SleepButton(set: Boolean, onSleep: (Int?) -> Unit, onSleepChapter: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, Modifier.size(44.dp)) {
            Icon(Icons.Outlined.Bedtime, if (set) "Sleep timer (set)" else "Sleep timer", tint = if (set) ChromeAccent else ChromeInk)
        }
        DropdownMenu(open, { open = false }) {
            Text(
                "Stop reading aloud…", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            if (set) DropdownMenuItem({ Text("Don't stop: timer off") }, { open = false; onSleep(null) })
            for (m in SleepMinutes) DropdownMenuItem({ Text(if (m < 60) "In $m minutes" else if (m == 60) "In an hour" else "In ${m / 60.0} hours".replace(".0", "")) }, { open = false; onSleep(m) })
            DropdownMenuItem({ Text("At the end of the chapter") }, { open = false; onSleepChapter() })
            HorizontalDivider()
            Text(
                "It fades out at the end. Shake the phone then, or just after, for more time.",
                Modifier.widthIn(max = 260.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Voices to choose from and what choosing does, for the Voice tab of the reader's settings. */
class VoiceChoices(
    val prefs: ListenPrefs,
    /** The book's language, whose voice comes first. */
    val bookLanguage: String,
    /** Every voice there is, or null while they are being found. */
    val voices: List<Voice>?,
    /** Whether a mod adds voices that need the internet (they can be put first, or left out). */
    val online: Boolean = false,
    val onChange: (ListenPrefs) -> Unit = {},
    val onPreview: (Voice) -> Unit = {},
    /** Opens the phone's own text-to-speech settings, where more voices can be installed. */
    val onPhoneSettings: () -> Unit = {},
    /** Opens Voices and models, where voices that speak on the phone are downloaded. */
    val onModels: () -> Unit = {},
)

/** A voice's language, whatever the region: voices are chosen a language at a time. */
private fun languageKey(tag: String) = Locale.forLanguageTag(tag).language.ifEmpty { tag }

/** The reading-aloud settings: speed and pitch, the voice, what is read and what is shown. */
@Composable
internal fun VoiceTab(v: VoiceChoices) {
    val prefs = v.prefs
    Heading("Speed and pitch")
    LabelledSlider("Speed", speedText(prefs.speed), prefs.speed, ListenPrefs.MIN_SPEED..ListenPrefs.MAX_SPEED, 0) {
        v.onChange(prefs.copy(speed = (it * 20).roundToInt() / 20f))
    }
    LabelledSlider("Pitch", "%.2f".format(prefs.pitch), prefs.pitch, 0.5f..2f, 0) {
        v.onChange(prefs.copy(pitch = (it * 20).roundToInt() / 20f))
    }
    Text(
        "Downloaded voices keep their own pitch.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Heading("Voice")
    // only when a mod adds voices that need the internet
    if (v.online) SwitchRow(
        "Online voices first",
        "Your mods' voices when there is a connection; the phone's own otherwise",
        prefs.online,
    ) { v.onChange(prefs.copy(online = it)) }
    val all = v.voices
    if (all == null) Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text("  Finding the voices…", style = MaterialTheme.typography.bodyMedium)
    } else {
        val chosen = all.firstOrNull { it.key == prefs.voice }
        var picking by rememberSaveable { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Reads every book", style = MaterialTheme.typography.bodyLarge)
                Text(
                    when {
                        all.isEmpty() -> "No voice on this phone"
                        chosen != null -> chosen.label
                        prefs.voice != null -> "The chosen voice isn't on this phone now: the best there is"
                        else -> "Automatic: the best for each book"
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton({ picking = true }, enabled = all.isNotEmpty()) { Text("Choose") }
        }
        if (picking) VoicePicker(all, v.bookLanguage, prefs.voice, onChoose = { v.onChange(prefs.copy(voice = it)) }, onPreview = v.onPreview, onDone = { picking = false })
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(v.onModels) { Text("Download voices") }
            TextButton(v.onPhoneSettings) { Text("The phone's voices") }
        }
        if (all.isEmpty()) Text(
            "The phone has no voices yet. Install a text-to-speech engine, or its voices, in the phone's settings.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
    Text(
        "Where it can't speak a book's language, the same voice in that language reads it (a downloaded Supertonic voice " +
            "speaks all of its languages), or else the best there is.",
        Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SwitchRow(
        "Recognise other languages",
        "Read a passage in another language, like a French quote in an English book, with a voice of that language. " +
            "Greek, Japanese and other alphabets always are.",
        prefs.detect,
    ) { v.onChange(prefs.copy(detect = it)) }

    Heading("While reading aloud")
    SwitchRow("Show the word being said", "As well as the sentence", prefs.words) { v.onChange(prefs.copy(words = it)) }
    SwitchRow("Turn the pages with the voice", "Unless you have just turned them yourself", prefs.follow) { v.onChange(prefs.copy(follow = it)) }

    Heading("Running heads")
    Text(
        "The book's title or the chapter's, repeated at the top of the pages of a PDF. Page numbers are never read.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ChipRow(RunningText.entries, prefs.running, { it.label }) { v.onChange(prefs.copy(running = it)) }

    Heading("Footnotes")
    Text(
        "Read with a soft chime and a slightly different tone, then the text goes on. The note's number isn't read. " +
            "Notes reached by a link from their number, at the end of the chapter or the book, are read there too, and not again where they stand.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ChipRow(NoteTime.entries, prefs.notes, { it.label }) { v.onChange(prefs.copy(notes = it)) }
}

internal val RunningText.label get() = when (this) {
    RunningText.ONCE -> "Read once"
    RunningText.NEVER -> "Never read"
    RunningText.ALWAYS -> "Read on every page"
}

internal val NoteTime.label get() = when (this) {
    NoteTime.AFTER_WORD -> "After their word"
    NoteTime.AFTER_SENTENCE -> "After the sentence"
    NoteTime.AFTER_PARAGRAPH -> "After the paragraph"
    NoteTime.SKIP -> "Not read"
}

@Composable
private fun <T> ChipRow(all: List<T>, chosen: T, label: (T) -> String, onChoose: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in all) FilterChip(t == chosen, { onChoose(t) }, label = { Text(label(t)) })
    }
}

/**
 * Every voice, a language at a time (the book's first), to choose the one that reads every book, or "Automatic" for
 * the best there is. Choosing one lets it be heard.
 */
@Composable
private fun VoicePicker(voices: List<Voice>, bookLanguage: String, chosen: String?, onChoose: (String?) -> Unit, onPreview: (Voice) -> Unit, onDone: () -> Unit) {
    val book = languageKey(bookLanguage)
    val languages = remember(voices, book) {
        val keys = voices.map { languageKey(it.language) }.distinct()
        listOfNotNull(book.takeIf { it in keys }) + keys.filter { it != book }.sortedBy { languageName(it) }
    }
    var language by rememberSaveable { mutableStateOf(voices.firstOrNull { it.key == chosen }?.let { languageKey(it.language) } ?: languages.firstOrNull()) }
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onDone) { Text("Done") } },
        title = { Text("The voice that reads") },
        text = {
            Column {
                Box {
                    var open by remember { mutableStateOf(false) }
                    OutlinedButton({ open = true }) {
                        Text(language?.let { languageName(it) + if (it == book) " (the book's)" else "" } ?: "")
                        Icon(Icons.Filled.ArrowDropDown, null)
                    }
                    DropdownMenu(open, { open = false }) {
                        for (l in languages) DropdownMenuItem({ Text(languageName(l) + if (l == book) " (the book's)" else "") }, { open = false; language = l })
                    }
                }
                LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                    item(key = "automatic") { VoiceChoice("Automatic", "The best for each book", chosen == null, { onChoose(null) }) }
                    items(voices.filter { languageKey(it.language) == language }, key = { it.key }) { voice ->
                        val region = Locale.forLanguageTag(voice.language).getDisplayCountry(Locale.getDefault())
                        VoiceChoice(
                            voice.name, listOf(region, if (voice.online) "online" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                            voice.key == chosen, { onChoose(voice.key); onPreview(voice) },
                        ) { IconButton({ onPreview(voice) }) { Icon(Icons.Outlined.PlayCircle, "Listen to ${voice.name}") } }
                    }
                }
            }
        },
    )
}

@Composable
private fun VoiceChoice(name: String, detail: String, selected: Boolean, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** A button for the reader's bottom bar: reads aloud from the page on show. */
@Composable
internal fun ReadAloudButton(onClick: () -> Unit, reading: Boolean = false) {
    IconButton(onClick) {
        if (reading) Icon(Icons.Outlined.StopCircle, "Stop reading aloud", tint = ChromeInk)
        else Icon(Icons.Outlined.SettingsVoice, "Read aloud from this page", tint = ChromeInk)
    }
}
