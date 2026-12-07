package com.brainiac.booklark.core.audiobook

/** A part of the book's contents: its title, the page it begins on, and how deep it is (0 for the top). */
data class Part(val title: String, val page: Int, val depth: Int)

/**
 * The words around an audiobook: its chapters, where they begin, and what to say about it where it is shared
 * (YouTube's title and description, the file's own comment).
 */
object AudiobookText {
    /** YouTube's longest title and description. */
    const val TITLE_MAX = 100
    const val DESCRIPTION_MAX = 5000
    /** YouTube shows chapters from a description only when there are three or more, each 10 seconds or longer. */
    const val MIN_CHAPTERS = 3
    const val MIN_CHAPTER_MS = 10_000L

    /**
     * The parts of the contents that make chapters, from page [from] until page [until]: the top level, or the level
     * below when the top has only one part there (a book whose contents are all under its title).
     */
    fun chapterParts(contents: List<Part>, from: Int, until: Int): List<Part> {
        val inRange = contents.filter { it.page in from until until && it.title.isNotBlank() }
        if (inRange.isEmpty()) return emptyList()
        val levels = inRange.map { it.depth }.distinct().sorted()
        val top = inRange.filter { it.depth == levels.first() }
        val use = if (top.size < 2 && levels.size > 1) inRange.filter { it.depth == levels[1] } else top
        return use.sortedBy { it.page }.distinctBy { it.page }
    }

    /** "2:03", or "1:02:03" past an hour: how YouTube writes a time. */
    fun timestamp(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = s / 60 % 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /**
     * The chapters as YouTube takes them: the first at 0:00, none shorter than 10 seconds (a short one joins the one
     * before), whole seconds. Null when that leaves fewer than three.
     */
    fun youTubeChapters(chapters: List<Chapter>, totalMs: Long): List<Chapter>? {
        val sorted = chapters.sortedBy { it.startMs }.map { it.copy(startMs = it.startMs / 1000 * 1000, title = clean(it.title)) }
        if (sorted.isEmpty()) return null
        val out = ArrayList<Chapter>()
        for (c in sorted) {
            val start = if (out.isEmpty()) 0L else c.startMs
            val last = out.lastOrNull()
            // too soon after the one before: that one is too short, and this one takes its place
            if (last != null && start - last.startMs < MIN_CHAPTER_MS) { out[out.size - 1] = c.copy(startMs = last.startMs); continue }
            out += c.copy(startMs = start)
        }
        // the last one too short: it joins the one before
        while (out.size > 1 && totalMs - out.last().startMs < MIN_CHAPTER_MS) out.removeAt(out.size - 1)
        return out.takeIf { it.size >= MIN_CHAPTERS }
    }

    /** The video's title: the book's and its author's, as long as YouTube allows. */
    fun youTubeTitle(title: String, author: String?, part: String? = null): String {
        val t = listOfNotNull(clean(title), part?.let(::clean)).joinToString(": ")
        val full = if (author.isNullOrBlank()) "$t (audiobook)" else "$t, by ${clean(author)} (audiobook)"
        return if (full.length <= TITLE_MAX) full else t.take(TITLE_MAX - 1).trimEnd() + "…"
    }

    /** What the narration is: a machine's voice, which the voice's licence may require to be said. */
    fun disclosure(voice: String): String = "Read aloud by a machine voice ($voice), not by a person. Made with Booklark."

    /**
     * The video's description: what it is, who wrote it and which machine voice reads it, its chapters as YouTube
     * shows them (when there are enough), and [credits] (the voice's licence and makers). Within YouTube's length.
     */
    fun description(title: String, author: String?, voice: String, chapters: List<Chapter>?, credits: String?): String {
        val head = buildString {
            append(clean(title))
            if (!author.isNullOrBlank()) append(", by ").append(clean(author))
            append(".\n\n").append(disclosure(clean(voice))).append('\n')
        }
        val tail = credits?.takeIf { it.isNotBlank() }?.let { "\n" + clean(it) + "\n" } ?: ""
        val room = DESCRIPTION_MAX - head.length - tail.length
        val list = chapters?.let { cs ->
            val lines = ArrayList<String>()
            var used = "\nChapters\n".length
            for (c in cs) {
                val line = "${timestamp(c.startMs)} ${clean(c.title).take(80)}"
                if (used + line.length + 1 > room) break
                lines += line
                used += line.length + 1
            }
            // a list cut short loses YouTube's chapters; better none than wrong ones
            if (lines.size == cs.size) "\nChapters\n" + lines.joinToString("\n") + "\n" else ""
        } ?: ""
        return (head + list + tail).take(DESCRIPTION_MAX).trimEnd()
    }

    /** No angle brackets (YouTube refuses them) and no line breaks in a name. */
    private fun clean(s: String) = s.replace('<', '‹').replace('>', '›').replace(Regex("[\\r\\t]"), " ").trim()
}
