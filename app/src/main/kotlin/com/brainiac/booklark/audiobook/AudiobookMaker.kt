package com.brainiac.booklark.audiobook

import android.graphics.Bitmap
import com.brainiac.booklark.core.audiobook.AudiobookText
import com.brainiac.booklark.core.audiobook.Avc
import com.brainiac.booklark.core.audiobook.Chapter
import com.brainiac.booklark.core.audiobook.Mp4Meta
import com.brainiac.booklark.core.audiobook.Mp4Writer
import com.brainiac.booklark.core.speech.Heard
import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.NarrationSettings
import com.brainiac.booklark.core.speech.Part
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.Script
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.ui.library.coverImage
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext

/** How far an audiobook being made has got: through the pages chosen, the sound made so far, the chapter it is in. */
data class MakingProgress(val fraction: Float, val heardMs: Long, val chapter: String?)

/** An audiobook made: how long it is, its chapters, and the voice that read most of it (with its credit). */
class MadeAudiobook(val durationMs: Long, val chapters: List<Chapter>, val voice: String, val credit: String?, val language: String)

/** The book could not be made into an audiobook, for the reason said. */
class AudiobookException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Reads pages of a book aloud into a file, as listening to it would: the same voice, speed, notes and running heads.
 * The sound becomes AAC in an M4B audiobook with the book's chapters and cover, or, for a video, goes with a card for
 * each chapter in an MP4 that YouTube takes.
 */
class AudiobookMaker(private val narrator: Narrator, private val storage: Storage, private val recognition: Recognition) {
    suspend fun make(
        book: BookEntity, from: Int, until: Int, video: Boolean, part: String?, out: File,
        progress: suspend (MakingProgress) -> Unit,
    ): MadeAudiobook {
        val src = try {
            AudiobookSource.open(storage, book)
        } catch (e: Exception) {
            throw AudiobookException("The book couldn't be opened", e)
        }
        src.use { return make(src, from.coerceIn(0, src.pages - 1), until.coerceIn(from + 1, src.pages), video, part, out, progress) }
    }

    private suspend fun make(
        src: AudiobookSource, from: Int, until: Int, video: Boolean, part: String?, out: File,
        progress: suspend (MakingProgress) -> Unit,
    ): MadeAudiobook {
        val book = src.book
        val language = narrator.bookLanguage(src.mu, book.language)
        val prefs = narrator.listenPrefs
        val script = Script(
            src.mu, printed = !src.mu.reflowable, NarrationSettings(prefs.running, prefs.notes),
            Languages(language, narrator.languageGuesser), Heard(), Mark(from, 0),
            // pages that are pictures, in the language the book is known to be in
            recognition.pictures(book, src.mu, { knownLanguageTag(book.language) }),
        )
        val parts = AudiobookText.chapterParts(src.contents, from, until)
        val cover = Cards.cover(coverImage(book, book.coverMode ?: CoverMode.FIRST_PAGE)?.let(storage::cover), book.title, book.author)
        val chapters = ArrayList<Chapter>()
        val voices = LinkedHashMap<String, Pair<Voice, Long>>()
        var problem: String? = null
        var samples = 0L
        var nextPart = 0
        var page = from
        var said = 0
        var failed = 0

        Mp4Writer(out, video).use { mp4 ->
            var audioTrack: Mp4Writer.Audio? = null
            var aac: AacEncoder? = null
            var avc: AvcEncoder? = null
            try {
                aac = AacEncoder(RATE, BITRATE) { e ->
                    val t = audioTrack ?: mp4.audio(RATE, 1, aac!!.config, BITRATE).also { audioTrack = it }
                    t.write(e.data, duration = AAC_FRAME)
                }
                // the video: a card a second, changed when the chapter does; each picture kept until the next one's time is known
                var videoTrack: Mp4Writer.Video? = null
                var held: Encoded? = null
                fun picture(e: Encoded?, endUs: Long) {
                    val h = held
                    if (h != null) {
                        val t = videoTrack ?: mp4.video(Cards.WIDTH, Cards.HEIGHT, avc!!.sps ?: throw AudiobookException("The phone's video encoder said nothing of its settings"),
                            avc!!.pps ?: throw AudiobookException("The phone's video encoder said nothing of its settings")).also { videoTrack = it }
                        val end = e?.timeUs ?: endUs
                        t.write(Avc.frame(Avc.units(h.data)), duration = ((end - h.timeUs) / 1000).toInt().coerceAtLeast(1), sync = h.key)
                    }
                    held = e
                }
                if (video) avc = AvcEncoder(Cards.WIDTH, Cards.HEIGHT) { e -> picture(e, 0) }
                var frames = 0L
                var shown = -2
                var card: Yuv? = null
                val reader = { voices.values.maxByOrNull { it.second }?.first?.let { voiceName(it) } ?: "Booklark" }
                fun pictures(untilMs: Long) {
                    val enc = avc ?: return
                    while (frames * 1000 < untilMs) {
                        val ms = frames * 1000
                        val k = chapters.indexOfLast { it.startMs <= ms }
                        if (k != shown || card == null) {
                            val b = Cards.card(cover, book.title, book.author, chapters.getOrNull(k)?.title ?: part, reader())
                            card = Yuv.of(b)
                            b.recycle()
                            shown = k
                        }
                        enc.write(card!!, ms * 1000)
                        frames++
                    }
                }

                var last: Part? = null
                read@ while (true) {
                    val batch = try {
                        script.more()
                    } catch (e: Recognition.Needed) {
                        throw AudiobookException(
                            "Its pages are pictures of text, which need recognising first: read it aloud in the reader, " +
                                "which asks for what that needs", e,
                        )
                    } ?: break
                    for (u in batch) {
                        coroutineContext.ensureActive()
                        page = u.at?.page ?: page
                        if (page >= until) break@read
                        // the chapters that begin by here begin now; of several at once, the last is the one heard
                        while (nextPart < parts.size && parts[nextPart].page <= page) {
                            val c = Chapter(samples * 1000 / RATE, parts[nextPart].title)
                            if (chapters.lastOrNull()?.startMs == c.startMs) chapters[chapters.size - 1] = c else chapters += c
                            nextPart++
                        }
                        val s = narrator.say(u, language) { p -> if (p != null) problem = p }
                        if (s == null) { failed++; continue }
                        said++
                        val sound = s.sound
                        val pcm = if (sound.rate == RATE) sound.pcm else Narrator.resample(sound.pcm, sound.rate, RATE)
                        if (u.part == Part.NOTE && last != Part.NOTE) { aac.write(CHIME); samples += CHIME.size }
                        aac.write(pcm)
                        val pause = ShortArray(u.pauseAfter * RATE / 1000)
                        aac.write(pause)
                        samples += pcm.size + pause.size
                        last = u.part
                        val v = s.voice
                        voices[v.key] = v to ((voices[v.key]?.second ?: 0L) + pcm.size)
                        pictures(samples * 1000 / RATE)
                        progress(MakingProgress(((page - from + 1f) / (until - from)).coerceIn(0f, 1f), samples * 1000 / RATE, chapters.lastOrNull()?.title))
                    }
                }
                if (said == 0) throw AudiobookException(problem ?: if (failed > 0) "No voice could read the book" else "There are no words to read on those pages")
                aac.finish()
                val totalMs = samples * 1000 / RATE
                avc?.let { enc ->
                    pictures(totalMs)
                    enc.finish()
                    picture(null, totalMs * 1000)
                }
                val (voice, credit) = voices.values.maxByOrNull { it.second }!!.first.let { voiceName(it) to narrator.credit(it) }
                val title = listOfNotNull(book.title, part).joinToString(": ")
                val chapterList = chapters.toList()
                mp4.finish(
                    Mp4Meta(
                        title = title, author = book.author, album = book.title, genre = "Audiobook",
                        comment = AudiobookText.disclosure(voice),
                        description = AudiobookText.description(book.title, book.author, voice, AudiobookText.youTubeChapters(chapterList, totalMs), credit),
                        tool = "Booklark", cover = Cards.jpeg(scaled(cover, 1000)), language = language, audiobook = !video,
                    ),
                    chapterList,
                )
                return MadeAudiobook(totalMs, chapterList.ifEmpty { listOf(Chapter(0, title)) }.mapIndexed { i, c -> if (i == 0) c.copy(startMs = 0) else c }, voice, credit, language)
            } finally {
                runCatching { aac?.close() }
                runCatching { avc?.close() }
                cover.recycle()
            }
        }
    }

    private fun scaled(b: Bitmap, maxHeight: Int): Bitmap =
        if (b.height <= maxHeight) b else Bitmap.createScaledBitmap(b, (b.width.toLong() * maxHeight / b.height).toInt().coerceAtLeast(1), maxHeight, true)

    companion object {
        const val RATE = 44_100
        const val BITRATE = 96_000
        private const val AAC_FRAME = 1024
        private val CHIME = Narrator.chime(RATE)

        /** "Supertonic Female 1" for "Female 1 (Supertonic)": the engine first, as a credit reads. */
        fun voiceName(v: Voice): String {
            val m = Regex("^(.*) \\(([^()]*)\\)$").find(v.name) ?: return v.name
            return "${m.groupValues[2]} ${m.groupValues[1]}"
        }
    }
}
