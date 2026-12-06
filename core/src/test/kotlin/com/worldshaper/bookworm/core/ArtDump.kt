package com.worldshaper.bookworm.core

import com.worldshaper.bookworm.core.art.Rgb
import com.worldshaper.bookworm.core.art.Textures
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** Writes the procedural textures as PNGs for a look by eye (only when -DartDir=... is given). */
class ArtDump {
    @Test fun dump() {
        val dir = System.getProperty("artDir")?.takeIf { it.isNotEmpty() }?.let(::File) ?: return
        dir.mkdirs()
        fun save(name: String, w: Int, h: Int, px: IntArray) {
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
            img.setRGB(0, 0, w, h, px, 0, w)
            ImageIO.write(img, "png", File(dir, "$name.png"))
            val l = px.map { Rgb.luma(it) }
            println("$name spread=${l.max() - l.min()} mean=${l.average()}")
        }
        for (w in Textures.Wood.entries) save("wood_${w.name.lowercase()}", 720, 90, Textures.wood(720, 90, 11, w))
        save("cloth", 240, 360, Textures.cloth(240, 360, 5, 0xFF1F2F4F.toInt()))
        save("leather", 240, 360, Textures.leather(240, 360, 5, 0xFF6B1E23.toInt()))
        save("linen", 240, 360, Textures.linen(240, 360, 5, 0xFF8A6A2A.toInt()))
        save("marble", 240, 360, Textures.marble(240, 360, 5, 0xFF24452F.toInt()))
    }
}
