package com.brainiac.booklark.voices

/** Speech made on the device: [samples] (-1 to 1) at [rate] a second, and where each stretch of the text is in them. */
class Speech(val samples: FloatArray, val rate: Int, val parts: List<Part>) {
    /** Letters [range] of the text are heard in samples [first] until [first] + [frames]. */
    data class Part(val range: IntRange, val first: Int, val frames: Int)
}
