package com.brainiac.booklark.ui.common

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.brainiac.booklark.core.art.Textures
import com.brainiac.booklark.core.cover.CoverDesign
import com.brainiac.booklark.data.ShelfWood
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Procedural surfaces (wood, cover materials) as images, made off the main thread and kept in a small cache.
 * Sizes are in pixels; they are generated at half resolution and scaled up when drawn, which hides nothing
 * at shelf distance and keeps generation fast.
 */
object Art {
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** Forgets them all (the app has been in the background a while, and Android asked for memory back). */
    fun trim() = cache.evictAll()

    private fun bitmap(w: Int, h: Int, px: IntArray): ImageBitmap =
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()

    private suspend fun cached(key: String, make: () -> ImageBitmap): ImageBitmap {
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.Default) { make() }.also { cache.put(key, it) }
    }

    fun woodOf(w: ShelfWood) = Textures.Wood.valueOf(w.name)

    suspend fun plank(width: Int, height: Int, wood: ShelfWood, seed: Int): ImageBitmap {
        val w = (width / 2).coerceAtLeast(8); val h = (height / 2).coerceAtLeast(4)
        return cached("plank:$w:$h:$wood:$seed") { bitmap(w, h, Textures.wood(w, h, seed, woodOf(wood), ringScale = 1.6f)) }
    }

    /** The wall behind the shelves: vertical boards, darker than the shelves. */
    suspend fun wall(width: Int, height: Int, wood: ShelfWood): ImageBitmap {
        val w = (width / 3).coerceAtLeast(8); val h = (height / 3).coerceAtLeast(8)
        return cached("wall:$w:$h:$wood") {
            // boards run up and down: make the wood sideways and turn it
            val sideways = Textures.wood(h, w, 991, woodOf(wood), ringScale = 0.8f)
            val boardW = (w / 5).coerceAtLeast(12)
            val px = IntArray(w * h) { i ->
                val x = i % w; val y = i / w
                var c = sideways[x * h + y]
                val edge = x % boardW
                val f = when (edge) { 0 -> 0.45f; 1 -> 0.75f; boardW - 1 -> 0.85f; else -> 0.62f }
                com.brainiac.booklark.core.art.Rgb.shade(c, f)
            }
            bitmap(w, h, px)
        }
    }

    /** The reading page's paper for textured themes, at half resolution. */
    suspend fun paper(width: Int, height: Int, base: Int): ImageBitmap {
        val w = (width / 2).coerceAtLeast(8); val h = (height / 2).coerceAtLeast(8)
        return cached("paper:$w:$h:$base") { bitmap(w, h, Textures.paper(w, h, 17, base)) }
    }

    suspend fun coverMaterial(design: CoverDesign, width: Int, height: Int): ImageBitmap {
        val w = (width / 2).coerceAtLeast(8); val h = (height / 2).coerceAtLeast(8)
        return cached("cover:${design.material}:${design.base}:${design.grainSeed}:$w:$h") {
            val px = when (design.material) {
                CoverDesign.Material.CLOTH -> Textures.cloth(w, h, design.grainSeed, design.base)
                CoverDesign.Material.LEATHER -> Textures.leather(w, h, design.grainSeed, design.base)
                CoverDesign.Material.LINEN -> Textures.linen(w, h, design.grainSeed, design.base)
                CoverDesign.Material.MARBLED_PAPER -> Textures.marble(w, h, design.grainSeed, design.base)
            }
            bitmap(w, h, px)
        }
    }
}

@Composable
fun rememberArt(key: Any, make: suspend () -> ImageBitmap): State<ImageBitmap?> =
    produceState<ImageBitmap?>(null, key) { value = make() }
