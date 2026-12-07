package com.worldshaper.bookworm.core.text

/** A marked passage, ready to be written out. */
data class NoteItem(val quote: String, val note: String?, val page: Int, val chapter: String?)

/** A book's marked passages and notes as a document to keep or send. */
object NotesExport {
    fun markdown(title: String, author: String?, items: List<NoteItem>): String = buildString {
        append("# ").append(title).append('\n')
        if (!author.isNullOrBlank()) append('\n').append("*").append(author).append("*").append('\n')
        var chapter: String? = null
        for (i in items) {
            if (i.chapter != null && i.chapter != chapter) {
                chapter = i.chapter
                append("\n## ").append(i.chapter).append('\n')
            }
            append('\n')
            for (line in i.quote.trim().lines()) append("> ").append(line).append('\n')
            append(">\n> — page ").append(i.page + 1).append('\n')
            if (!i.note.isNullOrBlank()) append('\n').append(i.note.trim()).append('\n')
        }
    }
}
