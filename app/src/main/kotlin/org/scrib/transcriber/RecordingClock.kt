package org.scrib.transcriber

// Monotonic time spent taking audio; pauses never become part of the duration.
internal class RecordingClock(startedAt: Long) {
    private var activeSince: Long? = startedAt
    private var accumulated = 0L

    val paused: Boolean get() = activeSince == null

    fun elapsed(now: Long): Long = accumulated + (activeSince?.let { now - it } ?: 0L)

    fun pause(now: Long) {
        if (paused) return
        accumulated = elapsed(now)
        activeSince = null
    }

    fun resume(now: Long) {
        if (paused) activeSince = now
    }
}
