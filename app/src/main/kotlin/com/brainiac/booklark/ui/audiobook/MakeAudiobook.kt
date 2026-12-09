package com.brainiac.booklark.ui.audiobook

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.audiobook.AudiobookMaker
import com.brainiac.booklark.audiobook.AudiobookRequest
import com.brainiac.booklark.audiobook.AudiobookSource
import com.brainiac.booklark.core.audiobook.Part
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.Translations

/**
 * What the dialog found in the book: its chapters, its page count, the voice that will read it, and (when it can be
 * translated) the languages it can be heard in.
 */
class BookToMake(
    val chapters: List<Part>, val pages: Int, val voice: String?, val speed: Float, val ranges: (Int, Int) -> IntRange,
    val translating: Translating? = null,
)

/**
 * The languages a book can be heard in besides its own [language]: translated into one of [targets] (the first, or
 * [suggested], offered), or both side by side. [reading] is how it is read now, which the audiobook follows unless
 * changed; [voiceOf] names the voice that reads a language.
 */
class Translating(
    val language: String?, val targets: List<String>, val suggested: String, val reading: Translations.Choice?,
    val voiceOf: suspend (String) -> String?,
)

/** How an audiobook is heard: as the book is written, translated, or each paragraph in both languages. */
enum class HeardIn { WRITTEN, TRANSLATED, BOTH }

/**
 * Makes an audiobook of [book]: as audio or as a video, the whole book or some of its chapters, read by the voice it
 * is listened to with. It is made in the background; [onMade] then shows the list of audiobooks.
 */
@Composable
fun MakeAudiobookDialog(graph: AppGraph, book: BookEntity, onClose: () -> Unit, onMade: () -> Unit) {
    val context = LocalContext.current
    var source by remember { mutableStateOf<AudiobookSource?>(null) }
    val found by produceState<Result<BookToMake>?>(null, book.id) {
        value = runCatching {
            val src = AudiobookSource.open(graph.storage, book).also { source = it }
            val narrator = graph.narrator
            val language = narrator.bookLanguage(src.mu, book.language)
            val voice = narrator.readingVoice(language)
            val t = graph.translations
            val translating = if (t.canTranslate(book)) {
                val own = knownLanguageTag(book.language) ?: language
                Translating(
                    own, t.targets().filterNot { Translations.sameLanguage(it, own) }, t.suggestedTarget(book), t.choice(book.id),
                ) { narrator.readingVoice(it)?.let(AudiobookMaker::voiceName) }
            } else {
                null
            }
            BookToMake(src.chapters, src.pages, voice?.let(AudiobookMaker::voiceName), narrator.listenPrefs.speed, src::pagesOf, translating)
        }
    }
    DisposableEffect(book.id) { onDispose { source?.close() } }
    // the progress is shown in a notification, which needs leave on Android 13 and later; saving to Downloads needs it on 9 and older
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val place = graph.audiobooks.place
    val placeName by placeName(place)
    var choosing by remember { mutableStateOf(false) }
    PlaceChooser(place, choosing) { choosing = false }
    MakeAudiobookSheet(
        book.title, found, onClose = onClose,
        place = placeName, onChangePlace = { choosing = true },
        onMake = { video, first, last, translation ->
            val f = found?.getOrNull() ?: return@MakeAudiobookSheet
            val whole = first == null || last == null
            val pages = if (whole) 0 until f.pages else f.ranges(first!!, last!!)
            val part = if (whole) null else partName(f.chapters, first!!, last!!)
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (place.needsLeave) {
                // asked now, while it is being made; without it the audiobook stays inside Booklark
                ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            graph.audiobooks.make(
                AudiobookRequest(
                    book.id, book.title, pages.first, pages.last + 1, video, part,
                    target = translation?.target, bilingual = translation?.layout == Translator.Layout.SIDE_BY_SIDE,
                    chapters = if (whole) null else first!!..last!!, chapterCount = f.chapters.size, pages = f.pages,
                ),
            )
            onMade()
        },
    )
}

/** "Chapter 3", or "Chapter 3 to Chapter 5". */
fun partName(chapters: List<Part>, first: Int, last: Int): String =
    if (first == last) chapters[first].title else "${chapters[first].title} to ${chapters[last].title}"

/**
 * The dialog's face: the choices, and the rights to share what is made. [onMake] gets null chapters for the whole
 * book, and the translation to hear it in (null: as it is written).
 */
@Composable
fun MakeAudiobookSheet(
    title: String, found: Result<BookToMake>?, onClose: () -> Unit,
    place: String, onChangePlace: () -> Unit,
    onMake: (video: Boolean, first: Int?, last: Int?, translation: Translations.Choice?) -> Unit,
) {
    var video by rememberSaveable { mutableStateOf(false) }
    var some by rememberSaveable { mutableStateOf(false) }
    var first by rememberSaveable { mutableIntStateOf(0) }
    var last by rememberSaveable { mutableIntStateOf(0) }
    val f = found?.getOrNull()
    val tr = f?.translating
    // as the book is read now, until another is chosen
    var heardChosen by rememberSaveable { mutableStateOf<HeardIn?>(null) }
    var targetChosen by rememberSaveable { mutableStateOf<String?>(null) }
    val heardIn = heardChosen ?: when (tr?.reading?.layout) {
        Translator.Layout.TRANSLATED -> HeardIn.TRANSLATED
        Translator.Layout.SIDE_BY_SIDE -> HeardIn.BOTH
        null -> HeardIn.WRITTEN
    }
    val target = targetChosen ?: tr?.reading?.target?.takeIf { it in tr.targets } ?: tr?.suggested?.takeIf { it in tr.targets } ?: tr?.targets?.firstOrNull()
    val translation = if (tr == null || target == null || heardIn == HeardIn.WRITTEN) null else {
        Translations.Choice(target, if (heardIn == HeardIn.BOTH) Translator.Layout.SIDE_BY_SIDE else Translator.Layout.TRANSLATED)
    }
    val targetVoice by produceState<String?>(null, tr, target) { value = if (tr != null && target != null) tr.voiceOf(target) else null }
    val voice = when {
        f == null -> null
        translation == null -> f.voice
        heardIn == HeardIn.TRANSLATED -> targetVoice
        f.voice != null && targetVoice != null -> listOf(f.voice, targetVoice).distinct().joinToString(" and ")
        else -> null
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Make an audiobook") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Label("As")
                Choice("Audio", "An M4B audiobook, with its chapters and cover, for any audiobook player", !video) { video = false }
                Choice("Video", "An MP4 for YouTube showing each page as it is read, the sentence marked and written large beside it, with the chapter and page", video) { video = true }
                Label("How much")
                when {
                    found == null -> Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Looking through the book", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    f == null -> Text("The book couldn't be opened", color = MaterialTheme.colorScheme.error)
                    else -> {
                        Choice("The whole book", "${f.pages} pages", !some) { some = false }
                        if (f.chapters.size >= 2) {
                            Choice("Some chapters", "From one chapter to another", some) { some = true }
                            if (some) Column(Modifier.padding(start = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChapterPick("From", f.chapters, first) { first = it; if (last < it) last = it }
                                ChapterPick("To", f.chapters, last.coerceAtLeast(first)) { last = it; if (first > it) first = it }
                            }
                        } else {
                            Text("The book has no contents to choose chapters from.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 40.dp))
                        }
                    }
                }
                if (tr != null && target != null) {
                    Label("Language")
                    val own = tr.language?.let(Translations::name)
                    val into = Translations.name(target)
                    Choice("As written", own?.let { "In $it, as the book is" } ?: "In the book's own language", heardIn == HeardIn.WRITTEN) { heardChosen = HeardIn.WRITTEN }
                    Choice("Translated", "Read in $into, translated on this phone", heardIn == HeardIn.TRANSLATED) { heardChosen = HeardIn.TRANSLATED }
                    Choice("Both, side by side", "Each paragraph in ${own ?: "its own language"}, then in $into", heardIn == HeardIn.BOTH) { heardChosen = HeardIn.BOTH }
                    if (heardIn != HeardIn.WRITTEN) {
                        Column(Modifier.padding(start = 40.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LanguagePick(tr.targets, target) { targetChosen = it }
                            Text(
                                "The book is translated first, and the models it needs downloaded if they aren't here yet.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Label("Read by")
                Text(
                    when {
                        f == null -> "The voice you listen with"
                        voice == null && translation != null && heardIn == HeardIn.TRANSLATED ->
                            "No voice can read ${Translations.name(translation.target)} yet: choose one in Voices and models"
                        voice == null -> "No voice can read it yet: choose one in the Listen settings"
                        else -> "$voice, at ${"%.2f".format(f.speed).trimEnd('0').trimEnd('.')}×, as you listen. Change it in the reader's Listen settings."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                SaveToRow(place, onChangePlace, Modifier.padding(top = 6.dp))
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(top = 8.dp)) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            "Share audiobooks only of books you may: out of copyright, your own, or with the rights holder's leave. " +
                                "The file and its description say a machine voice reads it.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                Text(
                    "It is made in the background, which takes a while: a notification shows how far it has got.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                { if (some) onMake(video, first, last.coerceAtLeast(first), translation) else onMake(video, null, null, translation) },
                enabled = voice != null,
            ) { Text("Make") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun Label(text: String) {
    Text(text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Choice(name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LanguagePick(targets: List<String>, chosen: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth()) {
            Text("Into: ${Translations.name(chosen)}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 360.dp)) {
            targets.forEach { t -> DropdownMenuItem({ Text(Translations.name(t)) }, { open = false; onPick(t) }) }
        }
    }
}

@Composable
private fun ChapterPick(label: String, chapters: List<Part>, chosen: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth()) {
            Text("$label: ${chapters[chosen].title}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 360.dp)) {
            chapters.forEachIndexed { i, c ->
                DropdownMenuItem({ Text(c.title, maxLines = 2, overflow = TextOverflow.Ellipsis) }, { open = false; onPick(i) })
            }
        }
    }
}
