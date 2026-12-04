package com.jeannius.lightnovelreader.tts

/** Calculates fixed 30-second skips that remain within the current chapter. */
object ChapterSkipPolicy {
    const val SKIP_INTERVAL_MS = 30_000L

    @JvmStatic
    fun calculateTargetPosition(
        currentPositionMs: Long,
        durationMs: Long,
        skipForward: Boolean,
        hasMedia: Boolean,
    ): Long? {
        if (!hasMedia || durationMs <= 0L) return null

        val currentPosition = currentPositionMs.coerceIn(0L, durationMs)
        return if (skipForward) {
            if (currentPosition >= durationMs - SKIP_INTERVAL_MS) {
                durationMs
            } else {
                currentPosition + SKIP_INTERVAL_MS
            }
        } else {
            if (currentPosition <= SKIP_INTERVAL_MS) {
                0L
            } else {
                currentPosition - SKIP_INTERVAL_MS
            }
        }
    }
}
