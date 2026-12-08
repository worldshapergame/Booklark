package com.brainiac.booklark.translate

/**
 * The original of a passage selected in a translated book, from the book's runs translated and as they were
 * ([BookTranslation.pairs]): the run the passage is in, or the runs it goes over.
 */
object Originals {
    /** How much of a passage's start is looked for to find the run it starts in. */
    private const val HEAD = 12

    /** The most runs one passage is followed over. */
    private const val MAX_RUNS = 12

    /** The originals of the runs [selected] (translated text) is from, a blank line between them; null if none is found. */
    fun find(pairs: List<Pair<String, String>>, selected: String): String? {
        val s = squeeze(selected)
        if (s.isEmpty()) return null
        val translated = pairs.map { squeeze(it.first) }
        // within one run
        translated.indexOfFirst { it.contains(s) }.takeIf { it >= 0 }?.let { return pairs[it].second.trim() }
        // over several: the run whose end it starts with, then each run it goes on into
        var from = s
        repeat(3) {
            val found = over(translated, from)
            if (found != null) return found.joinToString("\n\n") { pairs[it].second.trim() }
            // its start may be words that aren't in the runs (a note's number): from its next word
            from = from.substringAfter(' ', "").ifEmpty { return null }
        }
        return null
    }

    /** The runs [s] goes over, starting part way through the first. */
    private fun over(translated: List<String>, s: String): List<Int>? {
        val head = s.take(HEAD)
        for ((i, t) in translated.withIndex()) {
            var at = t.indexOf(head)
            while (at >= 0) {
                val tail = t.substring(at)
                if (s.startsWith(tail)) return follow(translated, i, s, tail.length)
                at = t.indexOf(head, at + 1)
            }
        }
        return null
    }

    private fun follow(translated: List<String>, first: Int, s: String, matched: Int): List<Int> {
        val runs = arrayListOf(first)
        var pos = matched
        for (i in first + 1 until minOf(translated.size, first + MAX_RUNS)) {
            val t = translated[i]
            if (t.isEmpty()) continue
            val rest = s.substring(pos).trimStart()
            if (rest.isEmpty()) break
            when {
                rest.startsWith(t) -> { runs += i; pos = s.length - rest.length + t.length }
                t.startsWith(rest) || t.startsWith(rest.take(HEAD)) -> { runs += i; break }
                else -> break
            }
        }
        return runs
    }

    private val SPACE = Regex("\\s+")

    private fun squeeze(text: String) = SPACE.replace(text, " ").trim()
}
