package org.scrib.transcriber

internal data class RecognitionProgress(
    val speed: Double,
    val estimatedAudioMs: Long? = null
)

// File engines report progress percentages, not a common consumed-sample count.
// Never interpret the full duration as already processed during recognition.
internal fun recognitionProgress(
    audioMs: Long,
    inferenceMs: Long,
    running: Boolean,
    percent: Int,
    hasStableProgress: Boolean,
    selectedRange: Boolean,
    usesEndpoint: Boolean
): RecognitionProgress? {
    if (usesEndpoint || audioMs <= 0L || inferenceMs <= 0L) return null
    if (!running) return RecognitionProgress(audioMs.toDouble() / inferenceMs)
    // Endpoint progress can be phase-based, and some local engines ignore a range.
    // Wait for the existing ETA estimator to settle instead of adding another clock.
    if (selectedRange || !hasStableProgress || percent !in 1..99) return null
    val estimatedAudioMs = (audioMs.toDouble() * percent / 100.0).toLong()
    if (estimatedAudioMs <= 0L) return null
    return RecognitionProgress(estimatedAudioMs.toDouble() / inferenceMs, estimatedAudioMs)
}
