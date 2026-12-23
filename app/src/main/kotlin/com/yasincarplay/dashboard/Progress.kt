package com.yasincarplay.dashboard

/** How far a podcast episode was heard. */
data class Progress(val positionMs: Long, val durationMs: Long) {
    val finished get() = durationMs > 0 && positionMs >= durationMs - END_MS

    /** Where to continue: the start for barely begun or finished episodes. */
    val resumeMs get() = if (positionMs < START_MS || finished) 0L else positionMs

    val fraction get() = if (durationMs > 0) (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0) else 0.0

    private companion object {
        const val START_MS = 10_000L
        const val END_MS = 20_000L
    }
}
