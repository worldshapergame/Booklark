package com.worldshaper.bookworm.core.cover

import kotlin.math.abs

/**
 * The look of a generated cover for a book that has none: a bound-book material, a colour from real
 * bookbinding cloths and leathers, an ornament and a type style. It is chosen from the title and author,
 * so the same book always gets the same cover. Drawing it is the app's job.
 */
data class CoverDesign(
    val material: Material,
    /** Base colour (0xAARRGGBB). */
    val base: Int,
    /** Colour of the lettering and ornament (gold or silver foil, or ink). */
    val foil: Int,
    val ornament: Ornament,
    val serif: Boolean,
    /** Seed for the material's grain, so it is the same every time. */
    val grainSeed: Int,
) {
    enum class Material { CLOTH, LEATHER, LINEN, MARBLED_PAPER }
    enum class Ornament { DOUBLE_FRAME, BANDS, CORNERS, CENTRE_RULE, PLAIN }

    companion object {
        // Colours of real bookbinding cloth and leather: oxblood, navy, forest, ochre, slate, tobacco...
        private val bases = intArrayOf(
            0xFF6B1E23.toInt(), 0xFF1F2F4F.toInt(), 0xFF24452F.toInt(), 0xFF8A6A2A.toInt(),
            0xFF3E4A52.toInt(), 0xFF5A3A24.toInt(), 0xFF2E2440.toInt(), 0xFF7A4A3A.toInt(),
            0xFF1E3E44.toInt(), 0xFF4F2A1E.toInt(), 0xFF6E5B3A.toInt(), 0xFF2B2B2B.toInt(),
        )
        private const val GOLD = 0xFFD8B56A.toInt()
        private const val SILVER = 0xFFD9DCE0.toInt()
        private const val CREAM = 0xFFF1E6CC.toInt()

        fun forBook(title: String, author: String?): CoverDesign {
            val h = stableHash("${title.trim().lowercase()}|${author?.trim()?.lowercase().orEmpty()}")
            fun pick(n: Int, shift: Int) = abs((h ushr shift) % n)
            val material = Material.entries[pick(Material.entries.size, 3)]
            val base = bases[pick(bases.size, 7)]
            val foil = when (pick(3, 13)) { 0 -> SILVER; 1 -> CREAM; else -> GOLD }
            return CoverDesign(material, base, foil, Ornament.entries[pick(Ornament.entries.size, 17)], pick(4, 21) != 0, h)
        }

        /** A hash that is the same on every device and run (String.hashCode is too, but this mixes better). */
        fun stableHash(s: String): Int {
            var x = 0x811C9DC5.toInt()
            for (ch in s) { x = x xor ch.code; x *= 0x01000193 }
            x = x xor (x ushr 15); x *= 0x2C1B3C6D; x = x xor (x ushr 12)
            return x and 0x7fffffff
        }

        /**
         * Breaks [text] into at most [maxLines] lines no wider than [width], measuring with [measure].
         * Words longer than a line are kept whole (the caller then shrinks the type). Returns null when it does not fit.
         */
        fun wrap(text: String, width: Float, maxLines: Int, measure: (String) -> Float): List<String>? {
            val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return emptyList()
            val lines = ArrayList<String>()
            var cur = ""
            for (w in words) {
                val tryLine = if (cur.isEmpty()) w else "$cur $w"
                if (cur.isEmpty() || measure(tryLine) <= width) cur = tryLine
                else { lines.add(cur); cur = w }
            }
            lines.add(cur)
            if (lines.size > maxLines || lines.any { measure(it) > width }) return null
            return lines
        }
    }
}
