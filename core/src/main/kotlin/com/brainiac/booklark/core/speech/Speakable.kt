package com.brainiac.booklark.core.speech

/**
 * Text put the way it should be said: ligatures written out, "Chapter IV" as "Chapter 4", web addresses as the
 * site's name, bullets, rules and the stray marks of a misread scan left out. Voices read numbers, dates and
 * abbreviations well by themselves.
 */
internal object Speakable {
    private val LIGATURES = mapOf('ﬀ' to "ff", 'ﬁ' to "fi", 'ﬂ' to "fl", 'ﬃ' to "ffi", 'ﬄ' to "ffl", 'ﬅ' to "st", 'ﬆ' to "st", 'Ꜳ' to "AA", 'ꜳ' to "aa")
    private val LIGATURE = Regex("[ﬀﬁﬂﬃﬄﬅﬆꜲꜳ]")

    /** Words a book's parts are numbered after, in the languages voices read most. */
    private const val PARTS = "chapter|part|book|volume|act|scene|canto|section|appendix|" +
        "chapitre|partie|livre|tome|acte|scène|capitolo|parte|libro|atto|scena|kapitel|teil|buch|band|akt|szene|" +
        "capítulo|acto|escena|глава|часть|книга|том|rozdział|część|księga|hoofdstuk|deel|boek|kapittel|bok|del|luku|osa|fejezet"
    // the word in any case, the numeral in capitals only ("Book mix" isn't Book 1009)
    // (word edges by letters, not \\b: Java's \\b only knows ASCII letters, Android's knows them all)
    private val NUMBERED = Regex("(?<![\\p{L}\\p{N}])((?iu:$PARTS))(\\s+)([IVXLCDM]{2,8}|[IVXLCDM](?=\\s*$|\\s*[.:,;—–-]))(?![\\p{L}\\p{N}])")
    private val ROMAN = Regex("^M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})$")
    private val ROMAN_HEADING = Regex("^([IVXLCDM]{1,8})\\.?$")

    private val ADDRESS = Regex("\\b(?:https?://|www\\.)[^\\s<>\"]+")
    private val CLUTTER = Regex("[•■□▪▫●○◆◇►▶‣⁃❧☙❦✦✧⁂]+|_{2,}|\\.{4,}|(?<=\\s)[|¦](?=\\s)")
    private val SPACES = Regex("[ \\t\\u00A0\\u2000-\\u200B\\u202F\\u205F]{2,}")
    /** Marks a scan's text is strewn with where its letters were misread (a caret for a raised mark, a brace for a y). */
    private val DEBRIS = Regex("[\\^{}\\\\~]+")

    /**
     * [t] put the way it should be said. A [heading] that is only a Roman numeral is said as a number; with [titleCase],
     * text all in capitals (running heads, many headings) is said in ordinary case, so voices don't spell it out.
     */
    fun of(t: Traced, heading: Boolean = false, titleCase: Boolean = false): Traced {
        var s = t
        if (LIGATURE.containsMatchIn(s.text)) s = s.replace(LIGATURE) { LIGATURES[it.value[0]] }
        if (heading) ROMAN_HEADING.matchEntire(s.text.trim())?.let { m ->
            roman(m.groupValues[1])?.let { n -> s = s.replace(Regex("[IVXLCDM]+")) { "$n" } }
        }
        s = s.replace(NUMBERED) { m -> roman(m.groupValues[3].uppercase())?.let { "${m.groupValues[1]}${m.groupValues[2]}$it" } }
        s = s.replace(ADDRESS) { m -> site(m.value) }
        s = s.replace(CLUTTER) { " " }
        s = s.replace(DEBRIS) { "" }
        s = s.replace(SPACES) { " " }
        if (titleCase && s.text.any { it.isLetter() } && s.text.none { it.isLowerCase() }) {
            s = s.replace(WORD) { m -> m.value.lowercase().replaceFirstChar { it.titlecase() }.takeIf { it.length == m.value.length } ?: m.value }
        }
        return s
    }

    private val WORD = Regex("\\p{L}{2,}")

    /** The value of Roman numeral [r], or null when it isn't one. */
    fun roman(r: String): Int? {
        if (r.isEmpty() || !ROMAN.matches(r)) return null
        val v = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000)
        var total = 0
        for (i in r.indices) {
            val a = v.getValue(r[i])
            val b = if (i + 1 < r.length) v.getValue(r[i + 1]) else 0
            total += if (a < b) -a else a
        }
        return total
    }

    /** A web address as the name of its site: "https://www.example.org/a/b?c" is "example.org". */
    private fun site(url: String): String {
        val host = url.removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/').substringBefore('?')
        return host.trimEnd('.', ',', ';', ':', ')')
    }
}
