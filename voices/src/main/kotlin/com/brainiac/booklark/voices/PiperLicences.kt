package com.brainiac.booklark.voices

/**
 * Whether a Piper voice may be offered in an app that is sold, judged from its model card (`MODEL_CARD` in
 * rhasspy/piper-voices). The judgement is cautious: a voice is offered only when its card names a licence that allows
 * commercial use and names nothing that doesn't, and when the voice it was finetuned from (if any) passes too, since
 * a finetuned voice still carries what it learnt from its base.
 */
object PiperLicences {
    /**
     * What a card says: its [licences] (every line that names one), the sentence saying what it was finetuned from
     * ([base], null when trained from scratch) and whether the licences allow selling ([allowed], with [why] not).
     */
    data class Card(val licences: List<String>, val base: String?, val allowed: Boolean, val why: String)

    private val LICENCE_LINE = Regex("""^\s*(?:[*-]\s*)?\**licen[cs]e\**\s*:\**\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)
    private val LICENCE_HEADING = Regex("""^\s*#+\s*licen[cs]e\s*$""", RegexOption.IGNORE_CASE)
    /**
     * "Finetuned from the rdh base model ...", "Finetuned for 150 epochs from ..." or "**Base model:** ...": what the
     * voice was trained on top of. ("A voice finetuned from it" speaks of other voices, made from this one.)
     */
    private val BASE = listOf(
        Regex("""(?:fine[- ]?tuned|warm[- ]?started|initiali[sz]ed)\b[^.]*?\bfrom\s+(?!it\b|this\b)(.+)""", RegexOption.IGNORE_CASE),
        Regex("""^\W*base model\W*:\W*(.+)""", RegexOption.IGNORE_CASE),
    )

    /** Licences that keep a voice out: not for selling, unclear, or with use restrictions of their own to pass on. */
    private val REFUSED = Regex(
        """\bnc\b|-nc\b|by-nc|non-?commercial|blizzard|all rights reserved|unknown|^\W*none\b|see url|see dataset|""" +
            """see licen|see the|indictts|iitm|\brail\b|rail-|data-?baker|research|no licen|not licen|personal use""",
        RegexOption.IGNORE_CASE,
    )

    /** Licences that allow selling: public domain, Creative Commons Attribution (and ShareAlike), and open licences. */
    private val ALLOWED = Regex(
        """\bcc0\b|public domain|creativecommons\.org/(?:licenses/by(?:-sa)?/|publicdomain)|\bcc[- ]?by\b|""" +
            """creative commons attribution|^\W*attribution(?:-sharealike)? \d|apache|\bmit\b|unlicense|\ba?gpl""",
        RegexOption.IGNORE_CASE,
    )

    /** What [card] (a `MODEL_CARD`) says. */
    fun read(card: String): Card {
        val lines = card.lines()
        val licences = ArrayList<String>()
        for ((i, line) in lines.withIndex()) {
            val named = LICENCE_LINE.find(line)
            if (named != null) licences += named.groupValues[1].trim()
            else if (LICENCE_HEADING.matches(line)) lines.drop(i + 1).firstOrNull { it.isNotBlank() }?.let { licences += it.trim() }
        }
        val base = lines.firstNotNullOfOrNull { line -> BASE.firstNotNullOfOrNull { it.find(line)?.groupValues?.get(1)?.trim() } }
        val why = judge(licences)
        return Card(licences, base, why.isEmpty(), why)
    }

    /** Why [licences] keep a voice out, or "" when they allow selling it. */
    fun judge(licences: List<String>): String = when {
        licences.isEmpty() -> "names no licence"
        else -> licences.firstOrNull { REFUSED.containsMatchIn(it) }?.let { "licence: $it" }
            ?: licences.firstOrNull { !ALLOWED.containsMatchIn(it) }?.let { "licence not known to allow selling: $it" }
            ?: ""
    }

    /** A licence as named on a card ("Attribution-ShareAlike 4.0 International") in short ("CC BY-SA 4.0"). */
    fun short(licence: String): String {
        val l = licence.lowercase()
        val version = Regex("""\b(\d\.\d)\b""").find(l)?.groupValues?.get(1)
        fun cc(kind: String) = listOfNotNull(kind, version).joinToString(" ")
        return when {
            Regex("""\bcc0\b|publicdomain/zero""").containsMatchIn(l) -> "CC0"
            "public domain" in l -> "Public domain"
            "unlicense" in l -> "Unlicense"
            Regex("""\bagpl""").containsMatchIn(l) -> "AGPL 3.0"
            Regex("""\bgpl""").containsMatchIn(l) -> "GPL"
            "apache" in l -> "Apache 2.0"
            Regex("""\bmit\b""").containsMatchIn(l) -> "MIT"
            Regex("""sharealike|by-sa|\bcc[- ]by[- ]sa\b""").containsMatchIn(l) -> cc("CC BY-SA")
            Regex("""\bcc[- ]?by\b|creative commons attribution|creativecommons\.org/licenses/by/|^\W*attribution""").containsMatchIn(l) -> cc("CC BY")
            else -> licence.trim()
        }
    }
}
