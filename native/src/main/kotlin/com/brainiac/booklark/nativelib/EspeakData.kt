package com.brainiac.booklark.nativelib

import android.content.Context
import android.content.res.AssetManager
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * espeak-ng's data, which comes in the app's assets (`espeak-ng-data/`, made by the build from the submodule) and is
 * copied out to [dir], since espeak-ng reads files: what every voice needs, once, and a language's dictionaries when
 * one of its voices is first used. Data left by another version of the app is replaced.
 */
class EspeakData(private val assets: AssetManager, val dir: File) {
    constructor(context: Context) : this(context.assets, File(context.noBackupFilesDir, ASSETS))

    private val version: String by lazy { read(VERSION).toString(Charsets.UTF_8).trim() }

    /** The dictionaries each espeak-ng voice the app's Piper voices use needs ("it" to en_dict and it_dict). */
    val dictionaries: Map<String, List<String>> by lazy {
        val o = JSONObject(read(VOICES).toString(Charsets.UTF_8))
        o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> List(a.length()) { a.getString(it) } } }
    }

    /**
     * Makes [dir] ready for espeak-ng's [voice], and gives it. Throws IllegalArgumentException for a voice the app has no
     * data for, IOException when it can't be copied (no room).
     */
    @Synchronized
    fun ready(voice: String): File {
        val dicts = dictionaries[voice] ?: throw IllegalArgumentException("No espeak-ng data for $voice")
        val marker = File(dir, VERSION)
        if (runCatching { marker.readText().trim() }.getOrNull() != version) {
            dir.deleteRecursively()
            if (!dir.mkdirs()) throw IOException("Can't make $dir")
            copyTree("")
            // written last: until it is there, the next use starts again
            marker.writeText(version)
        }
        for (d in dicts) if (!File(dir, d).isFile) copy(d)
        return dir
    }

    /** Everything but the dictionaries and the build's own lists, keeping folders. */
    private fun copyTree(path: String) {
        for (name in assets.list(if (path.isEmpty()) ASSETS else "$ASSETS/$path").orEmpty()) {
            val p = if (path.isEmpty()) name else "$path/$name"
            if (path.isEmpty() && (name.endsWith("_dict") || name == VOICES || name == VERSION)) continue
            // a folder lists what is in it; a file lists nothing
            if (assets.list("$ASSETS/$p").orEmpty().isNotEmpty()) copyTree(p) else copy(p)
        }
    }

    private fun copy(path: String) {
        val to = File(dir, path)
        to.parentFile?.mkdirs()
        val part = File(to.path + ".part")
        assets.open("$ASSETS/$path").use { i -> part.outputStream().use { o -> i.copyTo(o) } }
        if (!part.renameTo(to)) throw IOException("Can't write $to")
    }

    private fun read(name: String): ByteArray = assets.open("$ASSETS/$name").use { it.readBytes() }

    companion object {
        const val ASSETS = "espeak-ng-data"
        private const val VOICES = "voices.json"
        private const val VERSION = "VERSION"
    }
}
