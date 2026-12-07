package com.worldshaper.bookworm.mods

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * A mod as it comes: a `.bwmod` file, which is a zip with `mod.json`, `main.lua` and whatever else the mod reads (more
 * Lua files, data). Read whole into memory, with limits, so a bad file can't fill the phone or write outside the mod.
 */
class ModPackage(val manifest: Manifest, val files: Map<String, ByteArray>) {
    val size: Long get() = files.values.sumOf { it.size.toLong() }

    /** Writes the files into [dir] (made empty first). */
    fun writeTo(dir: File) {
        dir.deleteRecursively()
        for ((name, bytes) in files) {
            val f = File(dir, name)
            f.parentFile.mkdirs()
            f.writeBytes(bytes)
        }
    }

    companion object {
        const val MANIFEST = "mod.json"
        const val MAIN = "main.lua"
        const val MAX_BYTES = 20L * 1024 * 1024
        const val MAX_FILES = 500
        private val NAME = Regex("""[A-Za-z0-9_][A-Za-z0-9_.\- ]*(/[A-Za-z0-9_][A-Za-z0-9_.\- ]*)*""")

        /** A `.bwmod` from [input]. Throws [ModException] saying what's wrong with it. */
        fun read(input: InputStream): ModPackage {
            val files = LinkedHashMap<String, ByteArray>()
            var total = 0L
            try {
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        if (e.isDirectory) continue
                        val name = e.name
                        if (!NAME.matches(name) || name.split('/').any { it == "." || it == ".." || it.endsWith(".") }) {
                            throw ModException("It has a file with a name that isn't allowed: \"${name.take(80)}\"")
                        }
                        if (name in files) throw ModException("It has \"$name\" twice")
                        if (files.size >= MAX_FILES) throw ModException("It has more than $MAX_FILES files")
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) throw ModException("It's bigger than ${MAX_BYTES / 1024 / 1024} MB unpacked")
                            out.write(buffer, 0, n)
                        }
                        files[name] = out.toByteArray()
                    }
                }
            } catch (e: ModException) {
                throw e
            } catch (e: ZipException) {
                throw ModException("It isn't a mod: a .bwmod file is a zip", e)
            } catch (e: java.io.IOException) {
                throw ModException("It couldn't be read: ${e.message}", e)
            }
            return of(strip(files))
        }

        /** Reads an installed mod's files back from [dir]. */
        fun read(dir: File): ModPackage {
            val files = LinkedHashMap<String, ByteArray>()
            dir.walkTopDown().filter { it.isFile }.forEach { files[it.relativeTo(dir).invariantSeparatorsPath] = it.readBytes() }
            return of(files)
        }

        private fun of(files: Map<String, ByteArray>): ModPackage {
            if (files.isEmpty()) throw ModException("It isn't a mod: it's an empty zip")
            val manifest = files[MANIFEST]?.let(Manifest::parse) ?: throw ModException("It isn't a mod: there's no mod.json in it")
            if (MAIN !in files) throw ModException("It has no main.lua")
            return ModPackage(manifest, files)
        }

        /** A mod zipped as a folder (everything inside "my-mod/"): the folder taken away. */
        private fun strip(files: Map<String, ByteArray>): Map<String, ByteArray> {
            if (MANIFEST in files) return files
            val top = files.keys.map { it.substringBefore('/', "") }.toSet()
            if (top.size != 1 || top.single().isEmpty()) return files
            val prefix = top.single() + "/"
            return files.mapKeys { it.key.removePrefix(prefix) }
        }
    }
}
