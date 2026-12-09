package com.brainiac.booklark.core.sources

import com.brainiac.booklark.core.format.BookFormat
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

/** What a filter looks at in a book. */
enum class Facet { AUTHOR, GENRE, LANGUAGE, YEAR, PAGES, SIZE, FORMAT, ACCESS, RATING }

/**
 * Kinds of books, as catalogues' subjects name them: a book is of a kind when one of its subjects has one of the
 * kind's [words] (as whole words), and none of the words it must not have in that same subject ("Science fiction"
 * isn't science).
 */
@Serializable
enum class Genre(val label: String, val words: List<String>, val not: List<String> = emptyList()) {
    FANTASY("Fantasy", listOf("fantasy")),
    SCIENCE_FICTION("Science fiction", listOf("science fiction")),
    MYSTERY("Mystery & crime", listOf("mystery", "detective", "crime")),
    THRILLER("Thriller", listOf("thriller", "suspense", "spy stories")),
    ROMANCE("Romance", listOf("romance", "love stories")),
    HORROR("Horror", listOf("horror", "ghost stories")),
    ADVENTURE("Adventure", listOf("adventure")),
    HUMOUR("Humour", listOf("humor", "humour", "humorous")),
    HISTORICAL("Historical fiction", listOf("historical fiction")),
    SHORT_STORIES("Short stories", listOf("short stories")),
    POETRY("Poetry", listOf("poetry", "poems")),
    PLAYS("Plays", listOf("drama", "plays")),
    CHILDREN("Children's", listOf("juvenile", "children")),
    COMICS("Comics", listOf("comics", "comic books", "graphic novels")),
    MYTHS("Myths & tales", listOf("mythology", "folklore", "fairy tales", "legends")),
    WAR("War", listOf("war")),
    BIOGRAPHY("Biography", listOf("biography", "autobiography", "memoirs")),
    HISTORY("History", listOf("history"), not = listOf("natural history", "historical fiction")),
    PHILOSOPHY("Philosophy", listOf("philosophy")),
    RELIGION("Religion", listOf("religion", "bible", "theology")),
    PSYCHOLOGY("Psychology", listOf("psychology")),
    SOCIETY("Politics & society", listOf("politics", "political science", "sociology", "economics")),
    SCIENCE("Science", listOf("science", "physics", "chemistry", "biology", "astronomy", "mathematics"), not = listOf("science fiction")),
    NATURE("Nature & animals", listOf("nature", "animals", "natural history", "botany", "zoology")),
    TRAVEL("Travel", listOf("travel", "voyages")),
    ART("Art", listOf("art", "painting", "architecture")),
    MUSIC("Music", listOf("music")),
    COOKING("Cooking", listOf("cooking", "cookery", "recipes")),
    HEALTH("Health", listOf("health", "medicine")),
    BUSINESS("Business", listOf("business", "finance", "management")),
    LANGUAGES("Languages", listOf("grammar", "dictionaries", "language and languages", "readers")),
    COMPUTERS("Computers", listOf("computers", "programming", "computer science")),
    SPORTS("Sports & games", listOf("sports", "games", "chess")),
    ESSAYS("Essays & letters", listOf("essays", "letters", "correspondence"));

    private val pattern by lazy { Regex(words.joinToString("|", "\\b(", ")\\b") { Regex.escape(it) }) }

    /** Whether one of [subjects] (made [BookFilter.plain]) is of this kind. */
    fun inAny(subjects: List<String>): Boolean = subjects.any { s -> pattern.containsMatchIn(s) && not.none { it in s } }
}

/** The kinds of file a reader may want, as Booklark opens them. */
@Serializable
enum class FormatKind(val label: String, val formats: Set<BookFormat>) {
    EPUB("EPUB", setOf(BookFormat.EPUB)),
    PDF("PDF", setOf(BookFormat.PDF)),
    KINDLE("Kindle", setOf(BookFormat.MOBI, BookFormat.AZW3)),
    FB2("FB2", setOf(BookFormat.FB2)),
    COMICS("Comics", setOf(BookFormat.CBZ, BookFormat.CBR, BookFormat.CB7, BookFormat.CBT)),
    DJVU("DjVu", setOf(BookFormat.DJVU)),
    DOCUMENTS("Text & documents", setOf(BookFormat.TXT, BookFormat.RTF, BookFormat.DOCX, BookFormat.ODT, BookFormat.XPS)),
}

/** How the book is had: downloaded to keep, or borrowed on the library's own site. */
@Serializable
enum class Access { ANY, DOWNLOAD, BORROW }

/** The ways a list of books can be put in order. */
@Serializable
enum class Order(val label: String) {
    POPULAR("Most popular"),
    RATED("Best rated"),
    NEWEST("Newest"),
    OLDEST("Oldest"),
    TITLE("Title A–Z"),
    AUTHOR("Author A–Z"),
    MOST_PAGES("Most pages"),
    FEWEST_PAGES("Fewest pages"),
    LARGEST("Largest file"),
    SMALLEST("Smallest file"),
    ADDED("Recently added");

    /** The order that undoes this one (only one of the two is kept). */
    val opposite: Order?
        get() = when (this) {
            NEWEST -> OLDEST; OLDEST -> NEWEST
            MOST_PAGES -> FEWEST_PAGES; FEWEST_PAGES -> MOST_PAGES
            LARGEST -> SMALLEST; SMALLEST -> LARGEST
            else -> null
        }
}

/**
 * What a reader is looking for, beyond the words searched: any of these together, each one narrowing the list, and
 * the orders the list is put in, the first mattering most. A catalogue that can do a part itself is asked to (so it
 * searches all its books, not only those shown); the rest is done here with what each book's entry says, and a book
 * whose entry doesn't say is held apart as unsure.
 */
@Serializable
data class BookFilter(
    /** Words of an author's name, all of them. */
    val author: String = "",
    /** Any of these kinds. */
    val genres: Set<Genre> = emptySet(),
    /** Any of these languages (ISO 639-1 codes). */
    val languages: Set<String> = emptySet(),
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val pagesFrom: Int? = null,
    val pagesTo: Int? = null,
    /** The download's size, in bytes. */
    val sizeFrom: Long? = null,
    val sizeTo: Long? = null,
    /** Any of these kinds of file. */
    val formats: Set<FormatKind> = emptySet(),
    val access: Access = Access.ANY,
    /** Readers' rating, at least this many stars. */
    val stars: Int? = null,
    /** The orders the list is put in, the first mattering most. */
    val order: List<Order> = emptyList(),
) {
    /** The parts that narrow the list. */
    val facets: Set<Facet>
        get() = buildSet {
            if (author.isNotBlank()) add(Facet.AUTHOR)
            if (genres.isNotEmpty()) add(Facet.GENRE)
            if (languages.isNotEmpty()) add(Facet.LANGUAGE)
            if (yearFrom != null || yearTo != null) add(Facet.YEAR)
            if (pagesFrom != null || pagesTo != null) add(Facet.PAGES)
            if (sizeFrom != null || sizeTo != null) add(Facet.SIZE)
            if (formats.isNotEmpty()) add(Facet.FORMAT)
            if (access != Access.ANY) add(Facet.ACCESS)
            if (stars != null) add(Facet.RATING)
        }

    /** Nothing narrows the list. */
    val isEmpty get() = facets.isEmpty()

    /** Nothing narrows the list and nothing orders it: the catalogue's own list. */
    val isDefault get() = isEmpty && order.isEmpty()

    /** Something here is worth asking a catalogue for even with no words searched. */
    val browses get() = !isDefault

    /** This filter without [facet]. */
    fun without(facet: Facet): BookFilter = when (facet) {
        Facet.AUTHOR -> copy(author = "")
        Facet.GENRE -> copy(genres = emptySet())
        Facet.LANGUAGE -> copy(languages = emptySet())
        Facet.YEAR -> copy(yearFrom = null, yearTo = null)
        Facet.PAGES -> copy(pagesFrom = null, pagesTo = null)
        Facet.SIZE -> copy(sizeFrom = null, sizeTo = null)
        Facet.FORMAT -> copy(formats = emptySet())
        Facet.ACCESS -> copy(access = Access.ANY)
        Facet.RATING -> copy(stars = null)
    }

    /** [o] added after the orders there (its opposite dropped), or taken away when it is there already. */
    fun toggle(o: Order): BookFilter =
        if (o in order) copy(order = order - o) else copy(order = order.filter { it != o.opposite } + o)

    /** How a book stands: [Verdict.out] when it is known not to match; else the parts its entry doesn't say. */
    data class Verdict(val out: Boolean, val unknown: Set<Facet>) {
        val matches get() = !out && unknown.isEmpty()
    }

    fun verdict(e: CatalogEntry): Verdict {
        val unknown = HashSet<Facet>()
        val wanted = facets
        fun pass(f: Facet, value: () -> Boolean?): Boolean {
            if (f !in wanted || f in e.checked) return true
            val v = value() ?: run { unknown += f; return true }
            return v
        }
        val ok = pass(Facet.ACCESS) { if (access == Access.BORROW) e.borrowable else !e.borrowable } &&
            pass(Facet.AUTHOR) { authorMatches(e) } &&
            pass(Facet.LANGUAGE) { e.language?.let { LanguageCodes.code(it) in languages } } &&
            pass(Facet.YEAR) { e.year?.let { inRange(it.toLong(), yearFrom?.toLong(), yearTo?.toLong()) } } &&
            pass(Facet.PAGES) { e.pages?.let { inRange(it.toLong(), pagesFrom?.toLong(), pagesTo?.toLong()) } } &&
            pass(Facet.RATING) { e.rating?.let { it >= stars!! - 0.05 } } &&
            pass(Facet.GENRE) { if (e.subjects.isEmpty()) null else plainSubjects(e).let { s -> genres.any { it.inAny(s) } } } &&
            pass(Facet.FORMAT) { formatsOf(e)?.let { have -> formats.any { k -> k.formats.any { it in have } } } } &&
            pass(Facet.SIZE) { if (e.borrowable) false else sizeOf(e)?.let { inRange(it, sizeFrom, sizeTo) } }
        return Verdict(!ok, if (ok) unknown else emptySet())
    }

    private fun authorMatches(e: CatalogEntry): Boolean? {
        if (e.authors.isEmpty()) return null
        val words = plain(author).split(' ').filter { it.isNotEmpty() }
        return e.authors.any { a -> val name = plain(a); words.all { it in name } }
    }

    /** The size of the file that would be downloaded: the best one of the kinds wanted (or the best of all). */
    fun sizeOf(e: CatalogEntry): Long? {
        val files = if (formats.isEmpty()) e.files else e.files.filter { f -> formats.any { f.format in it.formats } }
        return files.firstOrNull()?.size
    }

    /**
     * The list in this filter's orders, each deciding only where the ones before it tie; books whose entry doesn't say
     * go after those that do, in the order they came. "Most popular" is each catalogue's own order (the counts of
     * different catalogues don't compare), so it keeps the list as it came.
     */
    fun sort(entries: List<CatalogEntry>): List<CatalogEntry> {
        val keys = order.mapNotNull { comparator(it) }
        if (keys.isEmpty()) return entries
        return entries.sortedWith(keys.reduce { a, b -> a.then(b) })
    }

    private fun comparator(o: Order): Comparator<CatalogEntry>? = when (o) {
        Order.POPULAR -> null
        Order.RATED -> by(true) { e -> e.rating?.let { r -> score(r, e.ratings ?: 1) } }
        Order.NEWEST -> by(true) { it.year }
        Order.OLDEST -> by(false) { it.year }
        Order.TITLE -> by(false) { sortTitle(it.title).ifEmpty { null } }
        Order.AUTHOR -> by(false) { e -> e.authors.firstOrNull()?.let { sortAuthor(it) }?.ifEmpty { null } }
        Order.MOST_PAGES -> by(true) { it.pages }
        Order.FEWEST_PAGES -> by(false) { it.pages }
        Order.LARGEST -> by(true) { sizeOf(it) }
        Order.SMALLEST -> by(false) { sizeOf(it) }
        Order.ADDED -> by(true) { it.added }
    }

    companion object {
        /** Ratings pulled toward 3.5 stars by five made-up readers, so one reader's five stars don't top the list. */
        fun score(rating: Double, count: Int): Double = (rating * count + 3.5 * 5) / (count + 5)

        private fun <T : Comparable<T>> by(descending: Boolean, key: (CatalogEntry) -> T?) = Comparator<CatalogEntry> { a, b ->
            val x = key(a)
            val y = key(b)
            when {
                x == null && y == null -> 0
                x == null -> 1
                y == null -> -1
                descending -> y.compareTo(x)
                else -> x.compareTo(y)
            }
        }

        private fun inRange(v: Long, from: Long?, to: Long?) = (from == null || v >= from) && (to == null || v <= to)

        /** The kinds of file a book has, or null when its entry doesn't say yet. A lent book has none to download. */
        fun formatsOf(e: CatalogEntry): Set<BookFormat>? = when {
            e.borrowable -> emptySet()
            e.files.isNotEmpty() -> e.files.mapNotNull { it.format }.toSet() + e.formats
            e.formats.isNotEmpty() -> e.formats
            else -> null
        }

        /** Lower case, without accents, letters and digits with single spaces between: how names and subjects are compared. */
        fun plain(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

        private fun plainSubjects(e: CatalogEntry) = e.subjects.map { plain(it) }

        private val articles = listOf("the ", "a ", "an ", "le ", "la ", "les ", "l ", "el ", "los ", "las ", "der ", "die ", "das ", "il ", "lo ", "gli ")

        /** A title as it is put in order: without a leading article. */
        fun sortTitle(title: String): String {
            val t = plain(title)
            return articles.firstOrNull { t.startsWith(it) && t.length > it.length }?.let { t.removePrefix(it) } ?: t
        }

        private val suffixes = setOf("jr", "sr", "ii", "iii", "iv")

        /** An author as libraries put them in order: by surname, then the rest. */
        fun sortAuthor(name: String): String {
            val words = plain(name).split(' ').filter { it.isNotEmpty() }
            val surname = words.lastOrNull { it !in suffixes } ?: return ""
            return (listOf(surname) + (words - surname)).joinToString(" ")
        }
    }
}
