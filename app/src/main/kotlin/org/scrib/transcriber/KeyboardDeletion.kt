package org.scrib.transcriber

import java.text.BreakIterator

internal object KeyboardDeletion {
    const val CONTEXT_LIMIT = 256

    fun repeatDelayMs(repeats: Int): Long = 105L - repeats.coerceIn(0, 10) * 7L

    fun previousUnitLength(before: CharSequence?): Int {
        if (before.isNullOrEmpty()) return 0
        val text = before.toString()
        val end = text.indexOfLast { !it.isWhitespace() } + 1
        if (end == 0) return if (text.length < CONTEXT_LIMIT) text.length else 0
        val boundaries = BreakIterator.getWordInstance()
        boundaries.setText(text)
        val start = boundaries.preceding(end)
        // A truncated first word must not be mistaken for a complete token.
        if (start == BreakIterator.DONE || start == 0 && text.length == CONTEXT_LIMIT) return 0
        return text.length - start
    }
}
