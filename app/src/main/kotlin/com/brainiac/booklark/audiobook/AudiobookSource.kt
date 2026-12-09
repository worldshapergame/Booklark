package com.brainiac.booklark.audiobook

import com.brainiac.booklark.core.audiobook.AudiobookText
import com.brainiac.booklark.core.audiobook.Part
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.Storage
import com.brainiac.booklark.doc.MuBook
import com.brainiac.booklark.speech.Layout
import java.io.Closeable

/**
 * A book opened to be made into an audiobook. A book that flows is laid out the same way every time, whatever the
 * reader's settings, so the pages and chapters chosen in the dialog are the ones read when the audiobook is made.
 */
class AudiobookSource private constructor(val book: BookEntity, val mu: MuBook, val pages: Int, val contents: List<Part>) : Closeable {
    /** The chapters to choose from: the contents' top level, or the level under it when the top has only the title. */
    val chapters: List<Part> = AudiobookText.chapterParts(contents, 0, pages)

    /** The pages of chapters [first] to [last] (places in [chapters]): from where the first begins until the next one after the last. */
    fun pagesOf(first: Int, last: Int): IntRange {
        val from = if (first <= 0) 0 else chapters[first].page
        val until = chapters.getOrNull(last + 1)?.page ?: pages
        return from until until.coerceAtLeast(from + 1)
    }

    override fun close() = mu.close()

    companion object {
        /** A phone's page at the usual type size: how long a page is only matters to how often progress moves on. */
        val LAYOUT = Layout(360f, 600f, 16f, null, true)

        suspend fun open(storage: Storage, book: BookEntity): AudiobookSource = of(book, MuBook.open(storage, book))

        /** [book] as [mu] has it (the book itself, or its translation), laid out as audiobooks are; [mu] is closed with it. */
        suspend fun of(book: BookEntity, mu: MuBook): AudiobookSource {
            try {
                if (mu.reflowable) mu.layout(LAYOUT.width, LAYOUT.height, LAYOUT.em, LAYOUT.css, LAYOUT.bookStyles)
                val pages = mu.pageCount().coerceAtLeast(1)
                val contents = runCatching { mu.outline() }.getOrDefault(emptyList())
                    .filter { it.page in 0 until pages }
                    .map { Part(it.title.trim(), it.page, it.depth) }
                return AudiobookSource(book, mu, pages, contents)
            } catch (e: Throwable) {
                mu.close()
                throw e
            }
        }
    }
}
