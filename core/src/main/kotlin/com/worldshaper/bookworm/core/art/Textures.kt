package com.worldshaper.bookworm.core.art

import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural surfaces for the library and for generated covers, as ARGB pixels (row by row).
 * The same arguments always give the same pixels.
 */
object Textures {
    /** Wood species for the shelves and the wall behind them. */
    enum class Wood(val light: Int, val dark: Int, val fibre: Int) {
        WALNUT(0xFF7A5234.toInt(), 0xFF3B2414.toInt(), 0xFF2A180C.toInt()),
        OAK(0xFFB98A55.toInt(), 0xFF7A5431.toInt(), 0xFF5C3D22.toInt()),
        MAPLE(0xFFE2C28F.toInt(), 0xFFBF9663.toInt(), 0xFFA27A4C.toInt()),
        EBONY(0xFF3A2C24.toInt(), 0xFF17110D.toInt(), 0xFF0C0806.toInt()),
    }

    /**
     * Planed wood with the grain running across ([width] is along the grain): growth rings bent by noise,
     * fine fibres, the odd knot, and a slight lengthwise colour drift.
     */
    fun wood(width: Int, height: Int, seed: Int, wood: Wood = Wood.WALNUT, ringScale: Float = 1f): IntArray {
        val n = Noise(seed)
        val out = IntArray(width * height)
        // knots: a few centres the grain flows around
        val knots = (0 until (width / 400 + 1)).map { k ->
            val h = (seed * 31 + k * 977) and 0x7fffffff
            Triple((h % width).toFloat(), height * (0.3f + 0.4f * ((h / width) % 100) / 100f), 4f + (h % 5))
        }
        for (y in 0 until height) for (x in 0 until width) {
            var yy = y.toFloat()
            for ((kx, ky, r) in knots) {
                val dx = (x - kx) / (r * 4f); val dy = (y - ky) / r
                val d2 = dx * dx + dy * dy
                if (d2 < 9f) yy += (ky - y) * 0.6f / (1f + d2) // rings bend around the knot
            }
            // long, nearly parallel grain: slow bends along the board, a little ripple across it
            val warp = n.fbm(x * 0.0012f, yy * 0.006f, 3) * 6f + n.noise(x * 0.006f, yy * 0.04f) * 0.8f
            val ring = (yy * 0.24f * ringScale + warp) * 2.2f
            val t = 0.5f + 0.5f * sin(ring)
            // wide pale earlywood, thin dark latewood lines
            val late = ((t - 0.8f) / 0.2f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
            val fibre = n.noise(x * 0.015f, y * 1.7f) * 0.5f + n.noise(x * 0.05f, y * 3.1f) * 0.25f
            val drift = n.fbm(x * 0.0015f + 40f, y * 0.012f, 2) * 0.18f
            var c = Rgb.mix(wood.light, wood.dark, 0.18f + late * 0.62f + drift + t * 0.12f)
            c = Rgb.mix(c, wood.fibre, (fibre * 0.5f + 0.05f).coerceIn(0f, 1f) * 0.45f)
            for ((kx, ky, r) in knots) {
                val dx = (x - kx) / (r * 1.6f); val dy = (y - ky) / r
                val d = sqrt(dx * dx + dy * dy)
                if (d < 1f) c = Rgb.mix(c, wood.fibre, (1f - d) * (1f - d) * 0.6f)
            }
            out[y * width + x] = c
        }
        return out
    }

    /** Book cloth: a fine square weave with uneven threads over a gently mottled base colour. */
    fun cloth(width: Int, height: Int, seed: Int, base: Int): IntArray {
        val n = Noise(seed)
        return IntArray(width * height) { i ->
            val x = i % width; val y = i / width
            val warpT = 0.5f + 0.5f * sin(x * 1.9f + n.noise(x * 0.05f, y * 0.4f) * 2f)
            val weftT = 0.5f + 0.5f * sin(y * 1.9f + n.noise(x * 0.4f, y * 0.05f) * 2f)
            val weave = if (((x / 2) + (y / 2)) % 2 == 0) warpT else weftT
            val mottle = n.fbm(x * 0.01f, y * 0.01f, 3) * 0.08f
            Rgb.shade(base, 0.86f + weave * 0.2f + mottle)
        }
    }

    /** Pebbled leather: cells of raised grain with darker creases between them, and soft wear. */
    fun leather(width: Int, height: Int, seed: Int, base: Int): IntArray {
        val n = Noise(seed)
        return IntArray(width * height) { i ->
            val x = i % width; val y = i / width
            val cell = n.cellular(x * 0.18f + n.noise(x * 0.05f, y * 0.05f), y * 0.18f)
            val crease = (cell * 1.6f).coerceIn(0f, 1f)
            val wear = n.fbm(x * 0.006f, y * 0.006f, 3) * 0.12f
            Rgb.shade(base, 1.08f - crease * 0.3f + wear)
        }
    }

    /** Linen: irregular slubbed threads both ways, lighter than cloth. */
    fun linen(width: Int, height: Int, seed: Int, base: Int): IntArray {
        val n = Noise(seed)
        return IntArray(width * height) { i ->
            val x = i % width; val y = i / width
            val h = n.noise(x * 0.02f, y * 1.1f) * 0.5f + n.noise(x * 0.9f, y * 0.03f) * 0.5f
            val slub = abs(n.noise(x * 0.03f + 7f, y * 0.6f)) * 0.25f
            Rgb.shade(Rgb.mix(base, 0xFFFFFFFF.toInt(), 0.08f), 0.95f + h * 0.18f + slub)
        }
    }

    /**
     * Laid paper for the reading page: faint mottling, a few long fibres and the fine chain lines of a mould,
     * kept very low in contrast so type stays crisp on it. Tiles horizontally only by chance, so draw it full size.
     */
    fun paper(width: Int, height: Int, seed: Int, base: Int): IntArray {
        val n = Noise(seed)
        return IntArray(width * height) { i ->
            val x = i % width; val y = i / width
            val cloud = n.fbm(x * 0.004f, y * 0.004f, 4) * 0.035f
            val grain = n.noise(x * 0.6f, y * 0.6f) * 0.012f
            val fibre = (abs(n.noise(x * 0.012f + 3f, y * 0.35f)) - 0.42f).coerceAtLeast(0f) * 0.09f
            val chain = (0.5f + 0.5f * sin(y * 0.55f + n.noise(x * 0.01f, y * 0.01f) * 3f)) * 0.006f
            Rgb.shade(base, 1f + cloud + grain - fibre - chain)
        }
    }

    /** Marbled endpaper: colours dragged into swirls by warped noise (the original look, which reads like green malachite). */
    fun marble(width: Int, height: Int, seed: Int, base: Int): IntArray {
        val n = Noise(seed)
        val c2 = Rgb.mix(base, 0xFFF2E6CC.toInt(), 0.75f)
        val c3 = Rgb.shade(base, 0.55f)
        return IntArray(width * height) { i ->
            val x = i % width * 0.012f; val y = i / width * 0.012f
            val qx = n.fbm(x, y, 4); val qy = n.fbm(x + 5.2f, y + 1.3f, 4)
            val v = n.fbm(x + 3.5f * qx, y + 3.5f * qy, 4)
            val bands = 0.5f + 0.5f * sin((v * 6f + x * 0.8f) * 3f)
            Rgb.mix(Rgb.mix(base, c2, bands), c3, (qx * 0.5f + 0.5f).coerceIn(0f, 1f) * 0.45f)
        }
    }
}
