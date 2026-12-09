package com.brainiac.booklark.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Where the library's book files are kept: inside Booklark, or in a folder of the phone others see. */
enum class LibraryPlace(val label: String, val shared: String?) {
    INSIDE("Inside Booklark", null),
    DOCUMENTS("Documents › Booklark", "Documents"),
    DOWNLOAD("Download › Booklark", "Download"),
}

/**
 * Which stored book files are outside Booklark, and where: each by its stored name (as [Storage.book] is asked for
 * it), at its own path (under [root], the folder of the phone chosen, once the books are all moved there). Kept in a
 * small file read when the app starts, so a book is found from the first moment.
 */
class BookPlaces(private val file: File) {
    @Serializable
    private data class Saved(val place: String = LibraryPlace.INSIDE.name, val root: String? = null, val books: Map<String, String> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true }
    private val paths = ConcurrentHashMap<String, String>()

    /** Where books are kept, or (while they are being moved) being taken. */
    @Volatile var place: LibraryPlace = LibraryPlace.INSIDE
        private set

    /** The folder of the phone books are kept in, when they are outside Booklark. */
    @Volatile var root: File? = null
        private set

    init {
        val saved = runCatching { json.decodeFromString<Saved>(file.readText()) }.getOrNull()
        if (saved != null) {
            place = runCatching { LibraryPlace.valueOf(saved.place) }.getOrDefault(LibraryPlace.INSIDE)
            root = saved.root?.let(::File)
            paths.putAll(saved.books)
        }
    }

    /** The file of the book stored as [name], when it is outside Booklark. */
    fun file(name: String): File? = paths[name]?.let(::File)

    /** The names of the books outside Booklark. */
    fun names(): Set<String> = paths.keys.toSet()

    /** The book stored as [name] is at [file] now, or (null) inside Booklark. */
    @Synchronized fun set(name: String, file: File?) {
        if (file == null) paths.remove(name) else paths[name] = file.path
        save()
    }

    @Synchronized fun setPlace(place: LibraryPlace, root: File?) {
        this.place = place
        this.root = root
        save()
    }

    private fun save() {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(Saved.serializer(), Saved(place.name, root?.path, HashMap(paths))))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
