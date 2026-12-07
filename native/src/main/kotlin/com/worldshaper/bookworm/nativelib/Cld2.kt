package com.worldshaper.bookworm.nativelib

/**
 * CLD2, Google's Compact Language Detector 2 (Apache-2.0): which language a text is in, worked out on the phone, for
 * 83 languages.
 */
object Cld2 {
    init {
        System.loadLibrary("bookworm_native")
    }

    /**
     * The languages in a text as BCP-47 tags, each with its share of the text's letters (0..1), likeliest first.
     * [reliable] is false when the text is too short or too mixed for CLD2 to be sure.
     */
    data class Result(val reliable: Boolean, val languages: List<Pair<String, Float>>)

    fun detect(text: String): Result {
        val raw = detectUtf8(text.toByteArray(Charsets.UTF_8))
        val reliable = raw.substringBefore('|') == "1"
        val languages = raw.substringAfter('|').split(',').mapNotNull { item ->
            val percent = item.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
            tag(item.substringBefore(':'))?.let { it to percent / 100f }
        }
        return Result(reliable, languages)
    }

    /** A CLD2 language code as a BCP-47 tag: CLD2 still uses a few withdrawn codes. Null for "unknown". */
    internal fun tag(code: String): String? = when {
        code.isEmpty() || code == "un" || code.startsWith("xx") -> null
        code == "iw" -> "he"
        code == "in" -> "id"
        code == "ji" -> "yi"
        code == "jw" -> "jv"
        else -> code
    }

    @JvmStatic
    private external fun detectUtf8(utf8: ByteArray): String
}
