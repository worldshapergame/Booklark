package com.worldshaper.bookworm.ui.reader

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.SettingsVoice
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.worldshaper.bookworm.core.speech.NoteTime
import com.worldshaper.bookworm.core.speech.RunningText
import com.worldshaper.bookworm.data.ListenPrefs
import com.worldshaper.bookworm.speech.Listening
import com.worldshaper.bookworm.speech.Sleep
import com.worldshaper.bookworm.speech.Voice
import com.worldshaper.bookworm.speech.languageName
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
    onSleep: (Int?) -> Unit, onSleepChapter: () -> Unit, onVoice: () -> Unit, onStop: () -> Unit,
    modifier: Modifier = Modifier,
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
                IconButton(onStop, Modifier.size(44.dp)) { Icon(Icons.Default.Close, "Stop reading aloud") }
            }
            val line = when {
                listening.problem != null -> listening.problem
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
    val onChange: (ListenPrefs) -> Unit = {},
    val onPreview: (Voice) -> Unit = {},
    /** Opens the phone's own text-to-speech settings, where more voices can be installed. */
    val onPhoneSettings: () -> Unit = {},
)

/**
 * The Edge version the online voices are asked for as. Should the service stop answering one day because it wants a
 * newer Edge, the version can be changed here (edge-tts's changelog says which), with no new app.
 */
@Composable
private fun EdgeVersionRow(version: String, onChange: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { editing = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Edge version", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            version + if (version == ListenPrefs.EDGE_VERSION) " (built in)" else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (editing) {
        var text by remember { mutableStateOf(version) }
        val ok = ListenPrefs.validEdgeVersion(text)
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Edge version") },
            text = {
                Column {
                    Text(
                        "The online voices answer apps that say they are a recent Edge. If they stop answering, a newer version " +
                            "may help: edge-tts's releases name the one to use.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        text, { text = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                        isError = !ok, supportingText = { if (!ok) Text("Four numbers with dots: 143.0.3650.75") },
                    )
                }
            },
            confirmButton = { TextButton({ onChange(text.trim()); editing = false }, enabled = ok) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton({ onChange(ListenPrefs.EDGE_VERSION); editing = false }) { Text("Built in") }
                    TextButton({ editing = false }) { Text("Cancel") }
                }
            },
        )
    }
}

/** A voice's language as a key of [ListenPrefs.voices]: the language alone, whatever the region. */
private fun languageKey(tag: String) = Locale.forLanguageTag(tag).language.ifEmpty { tag }

/** The reading-aloud settings: speed and pitch, a voice for each language, what is read and what is shown. */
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

    Heading("Voices")
    SwitchRow(
        "Online voices first",
        "Microsoft Edge's natural voices when there is a connection; the phone's own otherwise",
        prefs.online,
    ) { v.onChange(prefs.copy(online = it)) }
    if (prefs.online) EdgeVersionRow(prefs.edgeVersion) { v.onChange(prefs.copy(edgeVersion = it)) }
    val all = v.voices
    if (all == null) Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text("  Finding the voices…", style = MaterialTheme.typography.bodyMedium)
    } else {
        val book = languageKey(v.bookLanguage)
        // the book's language first, then any with a voice chosen, then any added here
        val added = rememberSaveable(saver = listSaver<String>()) { mutableStateListOf() }
        val shown = (listOf(book) + prefs.voices.keys.map(::languageKey) + added).distinct()
        for (lang in shown) VoiceRow(lang, all.filter { languageKey(it.language) == lang }, prefs.voiceFor(lang), lang == book,
            onChoose = { key ->
                v.onChange(prefs.copy(voices = if (key == null) prefs.voices - lang else prefs.voices + (lang to key)))
            },
            onPreview = v.onPreview,
        )
        val others = all.map { languageKey(it.language) }.distinct().filter { it !in shown }.sortedBy { languageName(it) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (others.isNotEmpty()) Box {
                var open by remember { mutableStateOf(false) }
                TextButton({ open = true }) { Text("A voice for another language") }
                DropdownMenu(open, { open = false }) {
                    for (l in others) DropdownMenuItem({ Text(languageName(l)) }, { open = false; added += l })
                }
            }
            TextButton(v.onPhoneSettings) { Text("Get more voices") }
        }
        if (all.isEmpty()) Text(
            "The phone has no voices yet. Install a text-to-speech engine, or its voices, in the phone's settings.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
    Text(
        "Passages in another language are read by that language's voice, or by the book's voice when it is a multilingual one.",
        Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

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
        "Read with a soft chime and a slightly different tone, then the text goes on. The note's number isn't read.",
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

/** One language and its voice: chosen by hand, or the best there is ("Automatic"). */
@Composable
private fun VoiceRow(language: String, voices: List<Voice>, chosen: String?, book: Boolean, onChoose: (String?) -> Unit, onPreview: (Voice) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val picked = voices.firstOrNull { it.key == chosen }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(languageName(language) + if (book) " (the book's)" else "", style = MaterialTheme.typography.bodyLarge)
            Text(
                when {
                    voices.isEmpty() -> "No voice on this phone"
                    picked != null -> picked.label
                    else -> "Automatic: the best there is"
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            OutlinedButton({ open = true }, enabled = voices.isNotEmpty()) { Text("Choose") }
            DropdownMenu(open, { open = false }) {
                DropdownMenuItem({ Text("Automatic") }, { open = false; onChoose(null) })
                for (voice in voices) DropdownMenuItem(
                    { Text(voice.label + if (voice.online) " (online)" else "", maxLines = 2) },
                    { open = false; onChoose(voice.key); onPreview(voice) },
                    trailingIcon = {
                        IconButton({ onPreview(voice) }) { Icon(Icons.Outlined.PlayCircle, "Listen to ${voice.name}") }
                    },
                )
            }
        }
    }
}

/** A saver for a list of strings kept across configuration changes. */
private fun <T : Any> listSaver() = androidx.compose.runtime.saveable.listSaver<androidx.compose.runtime.snapshots.SnapshotStateList<T>, T>(
    save = { it.toList() }, restore = { mutableStateListOf<T>().apply { addAll(it) } },
)

/** A button for the reader's bottom bar: reads aloud from the page on show. */
@Composable
internal fun ReadAloudButton(onClick: () -> Unit) {
    IconButton(onClick) { Icon(Icons.Outlined.SettingsVoice, "Read aloud from this page", tint = ChromeInk) }
}
