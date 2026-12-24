package org.scrib.transcriber

internal data class TranscriptReviewSource(
    val fileName: String,
    val modelName: String?,
    val title: String,
    val text: String
) {
    fun hasEdits(edited: String): Boolean = edited.isNotBlank() && edited != text

    // The edited text is a new plain-text history item. Never invent timestamps for edits
    // or replace the original text or timed cues.
    fun newEntry(
        text: String, id: String, savedAtMs: Long, title: String
    ): TranscriptHistory.Entry? {
        if (!hasEdits(text)) return null
        return TranscriptHistory.Entry(id, savedAtMs, fileName, modelName, text, emptyList(), title)
    }
}
