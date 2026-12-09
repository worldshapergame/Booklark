package com.brainiac.booklark.audiobook

import android.graphics.Bitmap
import android.graphics.RectF
import com.brainiac.booklark.core.audiobook.AudiobookText
import com.brainiac.booklark.core.audiobook.Avc
import com.brainiac.booklark.core.audiobook.Chapter
import com.brainiac.booklark.core.audiobook.Mp4Meta
import com.brainiac.booklark.core.audiobook.Mp4Writer
import com.brainiac.booklark.core.speech.Heard as Heard0
import com.brainiac.booklark.core.speech.LanguageGuesser
import com.brainiac.booklark.core.speech.Languages
import com.brainiac.booklark.core.speech.Mark
import com.brainiac.booklark.core.speech.NarrationSettings
import com.brainiac.booklark.core.speech.Part
import com.brainiac.booklark.core.speech.Utterance
import com.brainiac.booklark.core.text.FlowPage
import com.brainiac.booklark.core.text.PageOverlay
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.doc.PageBox
import com.brainiac.booklark.doc.Reflowed
import com.brainiac.booklark.doc.RenderedPage
import com.brainiac.booklark.speech.Narrator
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.Script
import com.brainiac.booklark.speech.Voice
import com.brainiac.booklark.speech.knownLanguageTag
import com.brainiac.booklark.translate.BookTranslation
import com.brainiac.booklark.translate.Translator
import com.brainiac.booklark.translation.PageTranslations
import com.brainiac.booklark.translation.Translations
import com.brainiac.booklark.ui.library.coverImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * How far an audiobook being made has got: through the pages chosen, the sound made so far, the chapter it is in; or,
 * before that, what is being got ready ([stage]: the book being translated, say).
 */
data class MakingProgress(val fraction: Float, val heardMs: Long, val chapter: String?, val stage: String? = null)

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
class AudiobookMaker(
    private val narrator: Narrator, private val storage: Storage, private val recognition: Recognition,
    private val translations: Translations, private val pageTranslations: PageTranslations,
) {
    /**
     * Makes pages [from] until [until] of [book] (of the [pages] it has; its chapters [chapters] of the [chapterCount]
     * in its contents, when chosen by chapter) into [out]. With
     * [translation], it is heard translated as that says: in the language it is translated into, or side by side,
     * each paragraph in its own language and then in the other; the book is translated first where it hasn't been
     * (downloading the models, over Wi-Fi only when [wifiOnly]).
     */
    suspend fun make(
        book: BookEntity, from: Int, until: Int, video: Boolean, part: String?, out: File,
        translation: Translations.Choice? = null, chapters: IntRange? = null, chapterCount: Int = 0, pages: Int = 0, wifiOnly: Boolean = true,
        progress: suspend (MakingProgress) -> Unit,
    ): MadeAudiobook {
        val heard = try {
            if (translation == null) asWritten(book) else translated(book, translation, wifiOnly, progress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AudiobookException) {
            throw e
        } catch (e: Reflowed.NoText) {
            throw AudiobookException("This book's pages are pictures without text to translate", e)
        } catch (e: Exception) {
            throw AudiobookException("The book couldn't be opened", e)
        }
        heard.src.use { src ->
            // a book translated as flowing text has pages of its own: the chapters chosen are found in it, or else the same share of it
            var first = from
            var end = until
            if (heard.relaid && pages > 0) {
                val chosen = chapters?.takeIf { src.chapters.size == chapterCount }?.let { src.pagesOf(it.first, it.last) }
                if (chosen != null) {
                    first = chosen.first
                    end = chosen.last + 1
                } else {
                    first = (from.toLong() * src.pages / pages).toInt()
                    end = if (until >= pages) src.pages else (until.toLong() * src.pages / pages).toInt()
                }
            }
            val start = first.coerceIn(0, src.pages - 1)
            return make(heard, start, end.coerceIn(start + 1, src.pages), video, part, out, progress)
        }
    }

    /**
     * What is heard: the book [src] opened as ([relaid]: a translation of it with pages of its own), the [language] it
     * is in, telling paragraphs' languages apart or not, its pages as heard.
     */
    private class Heard(
        val src: AudiobookSource, val language: String, val guesser: LanguageGuesser?, val pictures: Script.Pictures?, val relaid: Boolean = false,
    )

    private suspend fun asWritten(book: BookEntity): Heard {
        val src = AudiobookSource.open(storage, book)
        // pages that are pictures, in the language the book is known to be in
        return Heard(src, narrator.bookLanguage(src.mu, book.language), narrator.languageGuesser, recognition.pictures(book, src.mu, { knownLanguageTag(book.language) }))
    }

    /**
     * [book] as heard translated as [choice] says: books of flowing text (and PDFs with text, reflowed) translated all
     * through and read from their translation; books of pages without text of their own (comics, scans) read page by
     * page in the translation drawn over them.
     */
    private suspend fun translated(book: BookEntity, choice: Translations.Choice, wifiOnly: Boolean, progress: suspend (MakingProgress) -> Unit): Heard {
        val target = choice.target
        val both = choice.layout == Translator.Layout.SIDE_BY_SIDE
        suspend fun stage(text: String, share: Float = 0f) = progress(MakingProgress(share, 0, null, stage = text))
        val flowing = translations.flowing(book)
        if (flowing) {
            stage("Getting its text ready")
            val opened = try {
                translations.open(book)
            } catch (e: Reflowed.NoText) {
                null
            }
            if (opened != null) opened.use { o ->
                val language = knownLanguageTag(book.language) ?: translations.detect(BookTranslation.sample(o.text))
                val known = book.copy(language = language ?: book.language)
                if (!translations.geminiTranslates && language != null) models(language, target, wifiOnly)
                stage("Translating it into ${Translations.name(target)}")
                val share = MutableStateFlow(0f)
                val t = translations.translation(known, o, target)
                val job = coroutineContext
                val outcome = coroutineScope {
                    val told = launch { share.collect { stage("Translating it into ${Translations.name(target)}", it) } }
                    try {
                        withContext(Dispatchers.Default) {
                            t.translate(BookTranslation.Place(0), progress = { done, _ -> share.value = done }, cancelled = { !job.isActive })
                        }
                    } finally {
                        told.cancel()
                    }
                }
                if (outcome.translated == 0 && outcome.runs > 0) {
                    val from = (outcome.unsupported.firstOrNull() ?: language)?.let(Translations::name)
                    throw AudiobookException(
                        when {
                            outcome.missing.isNotEmpty() -> "The translation models couldn't be downloaded"
                            from != null && outcome.unsupported.isNotEmpty() -> "There are no models to translate $from into ${Translations.name(target)}"
                            else -> "It is in ${Translations.name(target)} already"
                        },
                    )
                }
                if (outcome.missing.isEmpty()) {
                    val gemini = translations.geminiTranslates && outcome.remoteProblem == null
                    translations.markFinished(known, target, if (gemini) translations.engineId(known, target) else Translations.MODELS)
                }
                val view = translations.view(known, target, choice.layout, opened = o, fresh = true)
                val src = AudiobookSource.of(book, MuBook.open(view.file, view.mime))
                return Heard(src, if (both) language ?: target else target, if (both) narrator.paragraphGuesser else narrator.languageGuesser, null, relaid = true)
            }
        }
        // pages: each heard in the translation drawn over it
        val src = AudiobookSource.open(storage, book)
        try {
            val language = knownLanguageTag(book.language)
            if (language != null && !translations.geminiTranslates) models(language, target, wifiOnly)
            val pictures = Script.Pictures { page -> overPage(book, src, page, target, language, both, wifiOnly) }
            return Heard(src, if (both) language ?: target else target, if (both) narrator.paragraphGuesser else narrator.languageGuesser, pictures)
        } catch (e: Throwable) {
            src.close()
            throw e
        }
    }

    /** The models that translate [from] into [to], downloaded when they aren't here. */
    private suspend fun models(from: String, to: String, wifiOnly: Boolean) {
        if (Translations.sameLanguage(from, to)) return
        val packs = translations.packs(from, to)
            ?: throw AudiobookException("There are no models to translate ${Translations.name(from)} into ${Translations.name(to)}")
        if (!translations.fetch(packs.filterNot(translations.models::installed), wifiOnly)) {
            throw AudiobookException("The translation models couldn't be downloaded")
        }
    }

    /** Page [page] of [src] as heard in its translation into [target] (after the original, with [both]). */
    private suspend fun overPage(
        book: BookEntity, src: AudiobookSource, page: FlowPage, target: String, language: String?, both: Boolean, wifiOnly: Boolean,
    ): FlowPage {
        repeat(2) {
            when (val t = pageTranslations.page(book, src.mu, page.index, target, language)) {
                is PageTranslations.Page.Ready -> return PageOverlay.spoken(t.flow ?: page, t.blocks.associate { it.block to it.translation }, both)
                is PageTranslations.Page.Needs -> if (!translations.fetch(t.missing, wifiOnly)) throw AudiobookException("The translation models couldn't be downloaded")
                is PageTranslations.Page.Picture -> {
                    if (t.language == null) throw AudiobookException("Its pages are pictures of text in a language that isn't known: set the book's language first")
                    if (!translations.fetch(t.missing, wifiOnly)) throw AudiobookException("Text recognition couldn't be downloaded")
                }
            }
        }
        throw AudiobookException("Page ${page.index + 1} couldn't be translated")
    }

    private suspend fun make(
        heard: Heard, from: Int, until: Int, video: Boolean, part: String?, out: File,
        progress: suspend (MakingProgress) -> Unit,
    ): MadeAudiobook {
        val src = heard.src
        val book = src.book
        val language = heard.language
        val prefs = narrator.listenPrefs
        val script = Script(
            src.mu, printed = !src.mu.reflowable, NarrationSettings(prefs.running, prefs.notes),
            Languages(language, heard.guesser), Heard0(), Mark(from, 0), heard.pictures,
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
