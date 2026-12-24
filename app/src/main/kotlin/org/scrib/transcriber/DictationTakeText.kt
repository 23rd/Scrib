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

    fun committed(text: String, cursorBefore: Int?, selectionEndBefore: Int? = cursorBefore) {
        if (!safe || text.length > MAX_LENGTH - actual.length ||
            cursorBefore == null || selectionEndBefore == null ||
            cursorBefore < 0 || selectionEndBefore < 0 ||
            (actual.isNotEmpty() &&
                (cursorBefore != start!! + actual.length || selectionEndBefore != cursorBefore))
        ) {
            safe = false
            return
        }
        if (actual.isEmpty()) start = minOf(cursorBefore, selectionEndBefore)
        if (actual.length + text.length > Int.MAX_VALUE - start!!) {
            safe = false
            return
        }
        actual.append(text)
    }

    // Unknown context or edited text gives null: never delete what the user may have typed.
    fun rollbackLength(cursor: Int?, before: (Int) -> String?): Int? {
        if (!safe) return null
        if (actual.isEmpty()) return 0
        if (cursor != start!! + actual.length || before(actual.length) != actual.toString()) return null
        return actual.length
    }

    data class Selection(val start: Int, val end: Int)

    fun selection(cursor: Int?, before: (Int) -> String?): Selection? {
        val length = rollbackLength(cursor, before) ?: return null
        if (length == 0 || cursor == null) return null
        return Selection(cursor - length, cursor)
    }

    private companion object {
        const val MAX_LENGTH = 16_384
    }
}
