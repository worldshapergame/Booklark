package com.brainiac.booklark.audiobook

import com.brainiac.booklark.core.audiobook.AudiobookText
import com.brainiac.booklark.core.audiobook.Chapter
import org.json.JSONArray
import org.json.JSONObject

/**
 * An audiobook that was made, as its note inside Booklark says: which book, how much of it, how long, its chapters,
 * the machine voice that reads it (and that voice's credit), so the words to share it with, and where it was saved.
 */
data class Audiobook(
    /** Its file's name. */
    val name: String,
    val book: Long,
    val title: String,
    val author: String?,
    /** What part of the book it is ("Chapters 3 to 5"), or null for the whole book. */
    val part: String?,
    val video: Boolean,
    val durationMs: Long,
    val chapters: List<Chapter>,
    /** The voice that read most of it ("Supertonic Female 1"). */
    val voice: String,
    val credit: String?,
    val language: String,
    val made: Long,
    val size: Long,
    /** Where it was saved (Downloads, or the folder chosen), or null when it is kept inside Booklark. */
    val uri: String? = null,
    /** What that place is called ("Downloads"). */
    val place: String? = null,
) {
    val mime: String get() = if (video) "video/mp4" else "audio/mp4"

    /** The title for YouTube (or any site): the book's, its author's, and the part. */
    val sharedTitle: String get() = AudiobookText.youTubeTitle(title, author, part)

    /** What to say about it where it is shared: what it is, the machine voice, its chapters (as YouTube reads them). */
    val description: String get() =
        AudiobookText.description(title, author, voice, AudiobookText.youTubeChapters(chapters, durationMs), credit)

    fun toJson(): String = JSONObject()
        .put("name", name).put("book", book).put("title", title).put("author", author).put("part", part)
        .put("video", video).put("durationMs", durationMs)
        .put("chapters", JSONArray(chapters.map { JSONObject().put("startMs", it.startMs).put("title", it.title) }))
        .put("voice", voice).put("credit", credit).put("language", language).put("made", made).put("size", size)
        .put("uri", uri).put("place", place)
        .toString(1)

    companion object {
        fun fromJson(text: String): Audiobook? = runCatching {
            val o = JSONObject(text)
            val cs = o.optJSONArray("chapters") ?: JSONArray()
            Audiobook(
                name = o.getString("name"), book = o.optLong("book"), title = o.getString("title"),
                author = o.optString("author").takeIf { o.has("author") && !o.isNull("author") && it.isNotEmpty() },
                part = o.optString("part").takeIf { o.has("part") && !o.isNull("part") && it.isNotEmpty() },
                video = o.optBoolean("video"), durationMs = o.optLong("durationMs"),
                chapters = (0 until cs.length()).map { i -> cs.getJSONObject(i).let { Chapter(it.getLong("startMs"), it.getString("title")) } },
                voice = o.optString("voice"),
                credit = o.optString("credit").takeIf { o.has("credit") && !o.isNull("credit") && it.isNotEmpty() },
                language = o.optString("language", "und"), made = o.optLong("made"), size = o.optLong("size"),
                uri = o.optString("uri").takeIf { o.has("uri") && !o.isNull("uri") && it.isNotEmpty() },
                place = o.optString("place").takeIf { o.has("place") && !o.isNull("place") && it.isNotEmpty() },
            )
        }.getOrNull()
    }
}
