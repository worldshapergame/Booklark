package com.brainiac.booklark.translate

/**
 * Which models translate which texts into one language: each text goes by its own language, as [languageOf] tells it
 * (CLD2 in the app; null when it can't tell), so a book that quotes another language has each part translated from
 * the language it is in.
 *
 * A text too short to tell reliably takes the language around it: the book's, or failing that the last one told.
 */
class Routing(private val catalog: TranslationCatalog, private val languageOf: (String) -> String?) {
    /**
     * The plan for [texts] (plain text, without tags) into [target]: the indices of the texts each route takes. Texts
     * already in [target], or with no letters, are in neither [routes] nor [unsupported]; those in a language the
     * catalog can't translate from are in [Plan.unsupported] under that language.
     */
    data class Plan(val routes: Map<Route, List<Int>>, val unsupported: Map<String, List<Int>>)

    fun plan(texts: List<String>, target: String, language: String?): Plan {
        val routes = LinkedHashMap<Route, MutableList<Int>>()
        val unsupported = LinkedHashMap<String, MutableList<Int>>()
        val known = HashMap<String, Route?>()
        var last = language
        for ((i, text) in texts.withIndex()) {
            val letters = text.count(Char::isLetter)
            if (letters == 0) continue
            val told = if (letters >= SURE) languageOf(text) else null
            val from = told ?: language ?: last ?: continue
            if (told != null) last = told
            val route = known.getOrPut(from) { catalog.route(from, target) }
            when {
                route == null -> unsupported.getOrPut(from) { ArrayList() } += i
                route.models.isEmpty() -> {}
                else -> routes.getOrPut(route) { ArrayList() } += i
            }
        }
        return Plan(routes, unsupported)
    }

    companion object {
        /** Letters it takes for a text's language to be told apart from the book's. */
        const val SURE = 24
    }
}
