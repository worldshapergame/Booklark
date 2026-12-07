package com.brainiac.booklark.audiobook

import android.graphics.Bitmap
import android.graphics.RectF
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
import com.brainiac.booklark.core.speech.Utterance
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.PageBox
import com.brainiac.booklark.doc.RenderedPage
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.Script
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.ui.library.coverImage
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/** How far an audiobook being made has got: through the pages chosen, the sound made so far, the chapter it is in. */
data class MakingProgress(val fraction: Float, val heardMs: Long, val chapter: String?)

/** An audiobook made: how long it is, its chapters, and the voice that read most of it (with its credit). */
class MadeAudiobook(val durationMs: Long, val chapters: List<Chapter>, val voice: String, val credit: String?, val language: String)

/** The book could not be made into an audiobook, for the reason said. */
class AudiobookException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Reads pages of a book aloud into a file, as listening to it would: the same voice, speed, notes and running heads.
 * The sound becomes AAC in an M4B audiobook with the book's chapters and cover, or, for a video, goes with pictures
 * in an MP4 that YouTube takes: a card with the cover first, then each page as it is read, the sentence being said
 * marked on it and written large beside it, with the chapter and the page, so it can be read as well as heard.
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
            var drawn: RenderedPage? = null
            try {
                aac = AacEncoder(RATE, BITRATE) { e ->
                    val t = audioTrack ?: mp4.audio(RATE, 1, aac!!.config, BITRATE).also { audioTrack = it }
                    t.write(e.data, duration = AAC_FRAME)
                }
                // the video: each picture kept until the next one's time is known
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
                // what is shown from when it is given on, given again each second until the next
                var frame: Yuv? = null
                var lastUs = -1L
                var tickMs = 0L
                fun put(us: Long) {
                    val enc = avc ?: return
                    val f = frame ?: return
                    if (us > lastUs) { enc.write(f, us); lastUs = us }
                }
                fun hold(untilMs: Long) {
                    if (frame == null) return
                    while (tickMs < untilMs) { put(tickMs * 1000); tickMs += 1000 }
                }
                fun show(b: Bitmap, atMs: Long) {
                    hold(atMs)
                    frame = Yuv.of(b)
                    b.recycle()
                    put(atMs * 1000)
                }
                // the page being read, drawn once for all its sentences
                var shownPage = -1
                var drawnBox: PageBox? = null
                suspend fun pagePicture(u: Utterance, voice: String): Bitmap {
                    val at = u.at?.page
                    val index = when {
                        at == null -> shownPage.coerceAtLeast(from)
                        // a note at the end of the chapter or the book: heard where it is cited, which stays in view
                        u.part == Part.NOTE && shownPage >= 0 && abs(at - shownPage) > 1 -> shownPage
                        else -> at
                    }
                    if (index != shownPage || drawn == null) {
                        drawn?.bitmap?.recycle()
                        drawn = src.mu.renderFit(index, Cards.PAGE_WIDTH, Cards.PAGE_HEIGHT)
                        drawnBox = src.mu.bounds(index)
                        shownPage = index
                    }
                    val d = drawn!!
                    val box = drawnBox!!
                    val scale = minOf(Cards.PAGE_WIDTH / box.width, Cards.PAGE_HEIGHT / box.height)
                    val text = script.text(index)
                    val marks = u.spots().filter { it.page == index }.flatMap { text.rects(it.start until it.end) }.map { r ->
                        RectF((r[0] - box.x0) * scale, (r[1] - box.y0) * scale, (r[2] - box.x0) * scale, (r[3] - box.y0) * scale)
                    }
                    return Cards.page(
                        d.bitmap, marks, book.title, chapters.lastOrNull()?.title ?: part, u.text.trim(), u.part == Part.NOTE,
                        "Page ${index + 1} of ${src.pages}", (index + 1f) / src.pages, voice,
                    )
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
                        val at = u.at?.page
                        // a note read where a link cites it may stand at the end of the book: reading hasn't got there
                        if (at != null && !(u.part == Part.NOTE && abs(at - page) > 1)) page = at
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
                        if (avc != null) {
                            val voice = voiceName(s.voice)
                            if (said == 1) {
                                // the video begins with the book's card, a moment before the voice
                                show(Cards.card(cover, book.title, book.author, chapters.lastOrNull()?.title ?: part, voice), samples * 1000 / RATE)
                                val quiet = ShortArray(INTRO_MS * RATE / 1000)
                                aac.write(quiet)
                                samples += quiet.size
                            }
                            show(pagePicture(u, voice), samples * 1000 / RATE)
                        }
                        if (u.part == Part.NOTE && last != Part.NOTE) { aac.write(CHIME); samples += CHIME.size }
                        aac.write(pcm)
                        val pause = ShortArray(u.pauseAfter * RATE / 1000)
                        aac.write(pause)
                        samples += pcm.size + pause.size
                        last = u.part
                        val v = s.voice
                        voices[v.key] = v to ((voices[v.key]?.second ?: 0L) + pcm.size)
                        progress(MakingProgress(((page - from + 1f) / (until - from)).coerceIn(0f, 1f), samples * 1000 / RATE, chapters.lastOrNull()?.title))
                    }
                }
                if (said == 0) throw AudiobookException(problem ?: if (failed > 0) "No voice could read the book" else "There are no words to read on those pages")
                aac.finish()
                val totalMs = samples * 1000 / RATE
                avc?.let { enc ->
                    hold(totalMs)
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
                drawn?.bitmap?.recycle()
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
        /** How long a video shows the book's card before the voice begins. */
        private const val INTRO_MS = 2500
        private val CHIME = Narrator.chime(RATE)

        /** "Supertonic Female 1" for "Female 1 (Supertonic)": the engine first, as a credit reads. */
        fun voiceName(v: Voice): String {
            val m = Regex("^(.*) \\(([^()]*)\\)$").find(v.name) ?: return v.name
            return "${m.groupValues[2]} ${m.groupValues[1]}"
        }
    }
}
