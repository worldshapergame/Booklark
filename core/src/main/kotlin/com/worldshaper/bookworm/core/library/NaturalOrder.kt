package com.worldshaper.bookworm.core.library

import java.text.Normalizer

/**
 * Orders names the way people expect: case and accents ignored, and numbers by value,
 * so "Book 2" comes before "Book 10" and "Émile" sits with "Emile".
 */
object NaturalOrder : Comparator<String> {
    private val marks = Regex("\\p{Mn}+")

    private fun fold(s: String) = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

    override fun compare(a: String, b: String): Int {
        val x = fold(a)
        val y = fold(b)
        var i = 0
        var j = 0
        while (i < x.length && j < y.length) {
            val cx = x[i]
            val cy = y[j]
            if (cx.isDigit() && cy.isDigit()) {
                val si = i; while (i < x.length && x[i].isDigit()) i++
                val sj = j; while (j < y.length && y[j].isDigit()) j++
                val nx = x.substring(si, i).trimStart('0')
                val ny = y.substring(sj, j).trimStart('0')
                if (nx.length != ny.length) return nx.length - ny.length
                val c = nx.compareTo(ny)
                if (c != 0) return c
            } else {
                if (cx != cy) return cx.compareTo(cy)
                i++; j++
            }
        }
        val rest = (x.length - i) - (y.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }

    /** A sort key for titles that skips a leading article ("The Hobbit" files under H) in common languages. */
    fun titleKey(title: String): String {
        val t = title.trim()
        val m = Regex("^((the|a|an|il|lo|la|i|gli|le|les|der|die|das|el|los|las|un|une|uno|una)\\s+|l['’])", RegexOption.IGNORE_CASE).find(t)
        return if (m != null && m.range.last + 1 < t.length) t.substring(m.range.last + 1) else t
    }
}
