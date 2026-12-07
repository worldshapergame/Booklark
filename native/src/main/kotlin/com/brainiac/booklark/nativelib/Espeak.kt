package com.brainiac.booklark.nativelib

import java.io.File

/**
 * eSpeak NG (GPL-3.0-or-later): the phonemes of a text, worked out on the phone, as Piper's voices read them. Built at
 * the commit Piper itself uses, so what comes out is what the voices were trained on.
 */
object Espeak {
    init {
        System.loadLibrary("booklark_native")
    }

    /**
     * A clause of the text: its [phonemes] in IPA, the punctuation that ended it ([end]: one of . ? ! , : ; or null)
     * and whether it ends a sentence.
     */
    data class Clause(val phonemes: String, val end: Char?, val endsSentence: Boolean)

    /**
     * The clauses of [text] said by espeak-ng's [voice] ("it", "en-us"), with espeak-ng's data in [data]. Throws
     * IllegalArgumentException when there is no such voice, IOException when the data isn't usable.
     */
    @Synchronized
    fun clauses(data: File, voice: String, text: String): List<Clause> {
        val raw = clausesUtf8(data.path.toByteArray(), voice.toByteArray(), text.toByteArray(Charsets.UTF_8))
        return (raw.indices step 2).map { i ->
            val info = raw[i + 1]
            Clause(String(raw[i], Charsets.UTF_8), info[0].toInt().takeIf { it != 0 }?.toChar(), info[1].toInt() == 1)
        }
    }

    @JvmStatic
    private external fun clausesUtf8(dir: ByteArray, voice: ByteArray, text: ByteArray): Array<ByteArray>
}
