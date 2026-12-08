package com.brainiac.booklark.translate

import java.io.IOException

/** What translates: Bergamot on the phone ([BergamotEngine]), or a stand-in in tests. */
interface Engine : AutoCloseable {
    /**
     * Translates each of [texts] along [route] (which has one model or two), all in one go: one translation for
     * each text, in order. [html]: the texts are HTML whose tags are put back around the words they wrapped (see
     * [Markup]). Throws [IOException] when a model can't be loaded or the texts can't be read.
     */
    fun translate(route: Route, texts: List<String>, html: Boolean): List<String>

    override fun close() {}
}

/** [model] couldn't be loaded (damaged, or not all there): nothing will translate with it until it is fetched again. */
class ModelUnusableException(val model: TranslationModel, cause: Throwable) :
    IOException("The ${model.pair} translation model couldn't be loaded", cause)
