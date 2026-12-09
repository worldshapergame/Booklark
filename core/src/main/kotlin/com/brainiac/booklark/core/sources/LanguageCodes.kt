package com.brainiac.booklark.core.sources

import java.util.Locale

/** Catalogues name languages every which way ("en", "eng", "fre", "English"): this gives the two-letter code. */
object LanguageCodes {
    /** ISO 639-2 bibliographic codes, which libraries use, where they differ from the terminology codes Java knows. */
    private val bibliographic = mapOf(
        "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh", "cze" to "cs", "dut" to "nl",
        "fre" to "fr", "geo" to "ka", "ger" to "de", "gre" to "el", "ice" to "is", "mac" to "mk", "mao" to "mi",
        "may" to "ms", "per" to "fa", "rum" to "ro", "slo" to "sk", "tib" to "bo", "wel" to "cy",
    )
    private val twoLetter: Set<String> by lazy { Locale.getISOLanguages().toSet() }
    private val byThree: Map<String, String> by lazy {
        Locale.getISOLanguages().mapNotNull { c -> runCatching { Locale.forLanguageTag(c).isO3Language }.getOrNull()?.let { it to c } }.toMap()
    }
    private val byName: Map<String, String> by lazy {
        Locale.getISOLanguages().associateBy { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH).lowercase() }
    }

    /**
     * Every way catalogues write [code] (an ISO 639-1 code): the bibliographic three-letter code libraries use first
     * ("fre"), then the terminology one ("fra") and the English name ("French").
     */
    fun names(code: String): List<String> {
        val locale = Locale.forLanguageTag(code)
        val three = runCatching { locale.isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }
        val biblio = bibliographic.entries.firstOrNull { it.value == code }?.key
        val name = locale.getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() && it != code }
        return listOfNotNull(biblio, three, name).distinct()
    }

    /** The three-letter code libraries use for [code] (MARC's: "fre" for French, "eng" for English). */
    fun marc(code: String): String = names(code).first().takeIf { it.length == 3 } ?: code

    /** The ISO 639-1 code for [s] where there is one; otherwise [s] as given (trimmed), or null when blank. */
    fun code(s: String?): String? {
        val given = s?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val t = given.lowercase()
        val head = t.substringBefore('-').substringBefore('_')
        if (head.length == 2 && head in twoLetter) return head
        if (head.length == 3) (bibliographic[head] ?: byThree[head])?.let { return it }
        return byName[t] ?: given
    }
}
