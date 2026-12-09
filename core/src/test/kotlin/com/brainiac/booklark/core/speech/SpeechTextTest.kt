package com.brainiac.booklark.core.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpeechTextTest {
    private fun sentences(text: String) = Sentences.split(text).map { text.substring(it.first, it.last + 1) }

    @Test
    fun sentencesEndWhereTheyEnd() {
        assertEquals(
            listOf("Mr. Smith met Dr. Jones at 5 p.m. on the corner.", "They talked."),
            sentences("Mr. Smith met Dr. Jones at 5 p.m. on the corner. They talked."),
        )
        assertEquals(listOf("J. R. R. Tolkien wrote it.", "Then he slept."), sentences("J. R. R. Tolkien wrote it. Then he slept."))
        assertEquals(listOf("He asked, “Why?”", "She laughed."), sentences("He asked, “Why?” She laughed."))
        assertEquals(listOf("So it goes... and on and on."), sentences("So it goes... and on and on."))
        assertEquals(listOf("The woods are lovely,", "dark and deep"), sentences("The woods are lovely,\ndark and deep"))
        assertEquals(listOf("今日は晴れです。", "明日も晴れ。"), sentences("今日は晴れです。明日も晴れ。"))
        assertEquals(listOf("It costs 3.50 euros, e.g. at the market.", "Fine."), sentences("It costs 3.50 euros, e.g. at the market. Fine."))
    }

    @Test
    fun aSentenceTooLongForOneBreathIsSaidInClauses() {
        val long = (1..12).joinToString(", ") { "and then the walk went on past field number $it" } + "."
        val parts = sentences(long)
        assertTrue(parts.size >= 3)
        assertTrue(parts.all { it.length <= Sentences.LONGEST })
        assertTrue(parts.dropLast(1).all { it.endsWith(",") })
        assertEquals(long, parts.joinToString(" "))
    }

    private fun spoken(text: String, heading: Boolean = false, titleCase: Boolean = false): String {
        val t = Traced()
        for ((i, c) in text.withIndex()) t.add(c, 0, i)
        return Speakable.of(t, heading, titleCase).toString()
    }

    @Test
    fun textIsPutTheWayItIsSaid() {
        assertEquals("Chapter 4: The Return", spoken("Chapter IV: The Return"))
        assertEquals("Part 1. Spring", spoken("Part I. Spring"))
        assertEquals("the best part I remember", spoken("the best part I remember"))
        assertEquals("Book mix", spoken("Book mix"))
        assertEquals("Глава 12", spoken("Глава XII"))
        assertEquals("See example.org for more.", spoken("See https://www.example.org/a/b?c=1 for more."))
        assertEquals("fine flowers", spoken("ﬁne ﬂowers"))
        assertEquals("7", spoken("VII", heading = true))
        assertEquals("14.", spoken("XIV.", heading = true))
        assertEquals("VII", spoken("VII"))
        assertEquals("Chapter 2 The Silent Orchard", spoken("CHAPTER II THE SILENT ORCHARD", heading = true, titleCase = true))
        assertEquals("A Quiet Morning", spoken("A QUIET MORNING", titleCase = true))
        assertEquals("Only NASA knows", spoken("Only NASA knows", titleCase = true))
        assertEquals("one two", spoken("one • two"))
        // a scan's misread marks aren't said
        assertEquals("Antipater, the governor", spoken("Antipater,^ the governor"))
        assertEquals("the cil war and anthing", spoken("the ci^^l war and an}thing"))
    }

    @Test
    fun spelledOutTextIsStillShownWhereItIs() {
        val t = Traced()
        val text = "See https://www.example.org/x now"
        for ((i, c) in text.withIndex()) t.add(c, 3, 100 + i)
        val u = Speakable.of(t).utterance("en", Part.TEXT, 0)
        assertEquals("See example.org now", u.text)
        // the site's name is shown over the whole address
        val w = u.text.indexOf("example")
        val spots = u.spots(w, w + "example.org".length)
        assertEquals(1, spots.size)
        assertEquals(104, spots[0].start)
        assertTrue(spots[0].end > 104 + 20)
    }

    private fun segments(languages: Languages, text: String) = languages.segments(text).map { "${it.language}: ${text.substring(it.start, it.end).trim()}" }

    @Test
    fun scriptsAndQuotationsTellTheLanguage() {
        val en = Languages("en", FakeGuesser)
        assertEquals(listOf("en: He said:", "fr: «Je ne sais pas, mon ami»", "en: and left."), segments(en, "He said: «Je ne sais pas, mon ami» and left."))
        // a passage in another language goes on in it for a short reply, but not for the book's own words
        assertEquals(listOf("fr: Il pleut, je ne sais pas."), segments(en, "Il pleut, je ne sais pas."))
        assertEquals(listOf("fr: Oui."), segments(en, "Oui."))
        assertEquals(listOf("en: She said nothing at all and left the room."), segments(en, "She said nothing at all and left the room."))
        assertEquals(listOf("en: Merci."), segments(en, "Merci."))
        // single foreign words don't change the voice
        assertEquals(listOf("en: He said ciao and left."), segments(Languages("en", FakeGuesser), "He said ciao and left."))
        // other scripts are other languages, without a guesser too
        val ru = Languages("ru")
        assertEquals(listOf("ru: Он сказал", "en: hello", "ru: и ушёл."), segments(ru, "Он сказал hello и ушёл."))
        assertEquals(listOf("en: The sign read", "ja: 東京へようこそ", "en: in red."), segments(Languages("en"), "The sign read 東京へようこそ in red."))
        assertEquals(listOf("zh: 我们走吧"), segments(Languages("en"), "我们走吧"))
        assertEquals(listOf("ja: 東京"), segments(Languages("ja"), "東京"))
        // numbers and dashes go with the words before them
        assertEquals(listOf("ru: Глава 12 —"), segments(ru, "Глава 12 —"))
    }
}
