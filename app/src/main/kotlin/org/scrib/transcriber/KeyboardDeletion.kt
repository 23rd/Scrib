package org.scrib.transcriber

internal object KeyboardDeletion {
    fun repeatDelayMs(repeats: Int): Long = 105L - repeats.coerceIn(0, 10) * 7L
}
