package org.scrib.transcriber

internal class DictationTakeText {
    private val actual = StringBuilder()
    private var start: Int? = null
    private var safe = true

    fun clear() {
        actual.setLength(0)
        start = null
        safe = true
    }

    fun invalidate() { safe = false }

    fun committed(text: String, cursorBefore: Int?) {
        if (!safe || text.length > MAX_LENGTH - actual.length ||
            cursorBefore == null || (actual.isNotEmpty() && cursorBefore != start!! + actual.length)
        ) {
            safe = false
            return
        }
        if (actual.isEmpty()) start = cursorBefore
        actual.append(text)
    }

    // Unknown context or edited text gives null: never delete what the user may have typed.
    fun rollbackLength(cursor: Int?, before: (Int) -> String?): Int? {
        if (!safe) return null
        if (actual.isEmpty()) return 0
        if (cursor != start!! + actual.length || before(actual.length) != actual.toString()) return null
        return actual.length
    }

    private companion object {
        const val MAX_LENGTH = 16_384
    }
}
