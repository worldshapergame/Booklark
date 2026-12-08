package com.brainiac.booklark.translate

import kotlinx.serialization.Serializable

/**
 * A translator off the phone, asked before the models on it when the reader has set one up: Gemini, with their own
 * key. It takes many passages at once (a section, so it sees what is around each) and answers each in turn; the models
 * on the phone translate what it doesn't (it throws an [java.io.IOException] when it can't be reached or refuses, and
 * gives null for a passage whose answer didn't come back).
 */
interface Remote {
    /** What all its translations depend on (its model): part of where each is kept in the cache. */
    val key: String

    /** What [text]'s translation depends on besides [key] (the glossary's terms it has), for the cache too. */
    fun keyOf(text: String): String = ""

    /** Whether it is asked at all: false when only what it translated before is taken from the cache (it is off now). */
    val asks: Boolean get() = true

    /**
     * [texts] (HTML with [Markup]'s stand-in tags when [html]) from [from] (a language code, null when not known) into
     * [to], one answer for each, in order: null where none came back. [before] is the text just before them, which
     * isn't translated but tells what they follow.
     */
    fun translate(texts: List<String>, from: String?, to: String, html: Boolean, before: List<String> = emptyList()): List<String?>
}

/** A name or term of a book and how it is to be translated, so it is translated the same way all through. */
@Serializable
data class Term(val term: String, val translation: String)
