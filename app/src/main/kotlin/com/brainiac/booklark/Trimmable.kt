package com.brainiac.booklark

import android.os.SystemClock

/**
 * Something that holds a model (a voice, text recognition, translation, enhancement) and lets go of it when Android
 * asks the app for memory back: when the app goes out of sight, or the phone runs short. Each lets go of its own after
 * a few idle minutes anyway; this is sooner. A model in use, or used a moment ago, is kept: reading aloud asks for the
 * next sentence every few seconds, out of sight too.
 */
interface Trimmable {
    /** Lets go of the model now, unless it is in use or was used in the last [RESTING_MS]. */
    fun trim()

    companion object {
        /** How long a model must have been left alone to be let go of when memory is asked for. */
        const val RESTING_MS = 30_000L

        /** Whether a model last used at [lastUse] (on [SystemClock.elapsedRealtime]) has rested long enough by [now]. */
        fun rested(lastUse: Long, now: Long = SystemClock.elapsedRealtime()): Boolean = now - lastUse >= RESTING_MS

        // ComponentCallbacks2's levels, by value: Android 14 deprecated those it stopped sending while the app is seen
        private const val RUNNING_LOW = 10
        private const val BACKGROUND = 40

        /**
         * Whether [level] (from onTrimMemory) asks for models back: the app went out of sight, is in the background,
         * or the phone is short of memory while it is seen.
         */
        fun asksForModels(level: Int): Boolean = level >= RUNNING_LOW

        /** Whether it asks for the pictures kept for drawing too: the app has been in the background a while. */
        fun asksForPictures(level: Int): Boolean = level >= BACKGROUND
    }
}
