package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAudioRangeTest {
    @Test
    fun moonshineStreamingFilesUseBoundedWindowsIn32BitProcess() {
        val moonshine = TranscribeModelInfo(
            "moonshine_streaming", "tiny", listOf("en"), true, false, false, false, true, 0L
        )
        val other = TranscribeModelInfo(
            "other", "tiny", listOf("en"), true, false, false, false, true, 0L
        )
        assertEquals(10 * 16000, GgmlTranscriptionEngine.fileWindowSamples(moonshine, false))
        assertEquals(0, GgmlTranscriptionEngine.fileWindowSamples(moonshine, true))
        assertEquals(0, GgmlTranscriptionEngine.fileWindowSamples(other, false))
    }


    @Test
    fun offlineMoonshineUsesShortWindowsOnBothProcessWidths() {
        val moonshine = TranscribeModelInfo(
            "moonshine", "tiny", listOf("en"), false, false, false, false, false, 48_000L
        )
        assertEquals(20 * 16_000, GgmlTranscriptionEngine.fileWindowSamples(moonshine, false))
        assertEquals(20 * 16_000, GgmlTranscriptionEngine.fileWindowSamples(moonshine, true))
    }

    @Test
    fun truncatedAndRepeatingWindowsAreRetriedWithoutDuplicatingTextOrTime() {
        val sampleRate = 16_000
        val start = 10 * sampleRate
        val length = 20 * sampleRate + 1
        val audio = GgmlTranscriptionEngine.RunAudio.whole(
            pcm(start + length), start + length, 120_000L
        )
        val attempts = mutableListOf<Pair<Int, Int>>()
        val accepted = mutableListOf<Pair<Int, Int>>()
        val segments = mutableListOf<TranscriptSegment>()
        GgmlTranscriptionEngine.decodeFileWindow(
            start, length, true,
            decode = { offset, count ->
                attempts.add(offset to count)
                when {
                    count == length -> GgmlTranscriptionEngine.RunResult(
                        "must not survive", emptyList(), TranscribeSession.STATUS_OUTPUT_TRUNCATED
                    )
                    offset == start && count == length / 2 -> GgmlTranscriptionEngine.RunResult(
                        "must not repeat", emptyList(), TranscribeSession.STATUS_OUTPUT_REPETITION
                    )
                    else -> GgmlTranscriptionEngine.RunResult("window", emptyList())
                }
            },
            accept = { result, offset, count ->
                assertEquals(0, result.incompleteStatus)
                accepted.add(offset to count)
                segments.addAll(audio.segmentsOf(result, offset, count) { it })
            }
        )
        assertEquals(5, attempts.size)
        assertEquals(
            listOf(
                start to 5 * sampleRate,
                (start + 5 * sampleRate) to 5 * sampleRate,
                (start + 10 * sampleRate) to (10 * sampleRate + 1)
            ), accepted
        )
        assertEquals(listOf("window", "window", "window"), segments.map { it.text })
        assertEquals(130_000L, segments.first().startMs)
        assertEquals(150_000L, segments.last().endMs)
        assertEquals(segments[0].endMs, segments[1].startMs)
        assertEquals(segments[1].endMs, segments[2].startMs)
        assertEquals("window window window", finishSegments(segments).format(TranscriptFormat.TXT))
    }

    @Test
    fun irrecoverableShortWindowReportsIncompleteStatusAndPartialText() {
        val attempts = mutableListOf<Pair<Int, Int>>()
        val accepted = mutableListOf<String>()
        val result = GgmlTranscriptionEngine.RunResult(
            "partial", emptyList(), TranscribeSession.STATUS_OUTPUT_TRUNCATED
        )
        GgmlTranscriptionEngine.decodeFileWindow(
            0, 16_000, true,
            decode = { offset, count ->
                attempts.add(offset to count)
                result
            },
            accept = { value, _, _ ->
                assertEquals(TranscribeSession.STATUS_OUTPUT_TRUNCATED, value.incompleteStatus)
                accepted.add(value.text)
            }
        )
        assertEquals(listOf(0 to 16_000), attempts)
        assertEquals(listOf("partial"), accepted)
    }

    @Test
    fun unrelatedModelsDoNotRetryIncompleteWindows() {
        var attempts = 0
        val result = GgmlTranscriptionEngine.RunResult(
            "partial", emptyList(), TranscribeSession.STATUS_OUTPUT_REPETITION
        )
        GgmlTranscriptionEngine.decodeFileWindow(
            0, 20 * 16_000, false,
            decode = { _, _ ->
                attempts++
                result
            },
            accept = { value, _, _ ->
                assertEquals(TranscribeSession.STATUS_OUTPUT_REPETITION, value.incompleteStatus)
            }
        )
        assertEquals(1, attempts)
    }

    private fun pcm(samples: Int) = pcmBuffer(FloatArray(samples) { it.toFloat() })

    @Test
    fun wholeAudioWithRangeShiftsTimestampsToOriginalFileTimeOnce() {
        val audio = GgmlTranscriptionEngine.RunAudio.whole(pcm(4 * 16_000), 4 * 16_000, 30_000L)
        val result = GgmlTranscriptionEngine.RunResult(
            "hello world",
            listOf(
                TranscribeSegmentData(
                    1_000, 2_500, "hello world",
                    listOf(TranscribeWordData(1_000, 1_500, "hello"), TranscribeWordData(2_000, 2_500, "world"))
                )
            )
        )
        val segments = audio.segmentsOf(result, 0, 4 * 16_000) { it }

        assertEquals(31_000L, segments[0].startMs)
        assertEquals(32_500L, segments[0].endMs)
        assertEquals(31_000L, segments[0].words[0].startMs)
        assertEquals(31_500L, segments[0].words[0].endMs)
        assertEquals(32_000L, segments[0].words[1].startMs)
        assertEquals(32_500L, segments[0].words[1].endMs)
    }

    @Test
    fun wholeAudioWithRangeShiftsWindowedSegmentsByRangeStartPlusWindowOffset() {
        val audio = GgmlTranscriptionEngine.RunAudio.whole(pcm(4 * 16_000), 4 * 16_000, 30_000L)
        val result = GgmlTranscriptionEngine.RunResult(
            "tail",
            listOf(TranscribeSegmentData(500, 1_500, "tail"))
        )
        // A second window starting one second into the buffer: window offsets stay buffer-relative
        // and baseMs is added exactly once, so the segment lands at 30s + 1s + 0.5s.
        val segments = audio.segmentsOf(result, 16_000, 16_000) { it }

        assertEquals(31_500L, segments[0].startMs)
        assertEquals(32_500L, segments[0].endMs)
    }

    @Test
    fun wholeAudioWithoutRangeKeepsBufferRelativeTimestamps() {
        val audio = GgmlTranscriptionEngine.RunAudio.whole(pcm(4 * 16_000), 4 * 16_000)
        val result = GgmlTranscriptionEngine.RunResult(
            "hello",
            listOf(TranscribeSegmentData(1_000, 2_500, "hello"))
        )
        val segments = audio.segmentsOf(result, 0, 4 * 16_000) { it }

        assertEquals(1_000L, segments[0].startMs)
        assertEquals(2_500L, segments[0].endMs)
    }

    @Test
    fun fallbackSegmentWithoutNativeSegmentsStillRebasesThroughBase() {
        val audio = GgmlTranscriptionEngine.RunAudio.whole(pcm(4 * 16_000), 4 * 16_000, 30_000L)
        val result = GgmlTranscriptionEngine.RunResult("one undivided utterance", emptyList())
        val segments = audio.segmentsOf(result, 16_000, 16_000) { it }

        assertEquals(31_000L, segments[0].startMs)
        assertEquals(32_000L, segments[0].endMs)
    }

    @Test
    fun textOnlyNativeSegmentSurvivesSelectedRangeFiltering() {
        val range = AudioRange(60_000L, 70_000L)
        val audio = GgmlTranscriptionEngine.RunAudio.whole(pcm(10 * 16_000), 10 * 16_000, range.startMs)
        val result = GgmlTranscriptionEngine.RunResult(
            "full moonshine text",
            listOf(TranscribeSegmentData(0L, 0L, "full moonshine text"))
        )

        val segment = audio.segmentsOf(result, 0, audio.sampleCount) { it }
            .filterOverlapping(range).single()
        assertEquals(range.startMs, segment.startMs)
        assertEquals(range.endMs, segment.endMs)
        assertEquals("full moonshine text", segment.text)
        assertTrue(segment.words.isEmpty())
    }

    @Test
    fun vadCompactedAudioWithRangeMapsSpansFirstAndAddsRangeStartOnce() {
        // Ten seconds with two speech stretches, packed into six seconds of buffer; the range
        // starts two minutes into the original file.
        val spans = listOf(VadSpan(1_000, 4_000), VadSpan(6_000, 9_000))
        val audio = GgmlTranscriptionEngine.RunAudio.compact(
            pcm(10 * 16_000), 10 * 16_000, spans, 120_000L
        )!!
        val result = GgmlTranscriptionEngine.RunResult(
            "speech",
            listOf(
                TranscribeSegmentData(
                    0, 6_000, "speech",
                    listOf(TranscribeWordData(1_000, 2_000, "speech"))
                )
            )
        )
        val segments = audio.segmentsOf(result, 0, audio.sampleCount) { it }

        // Packed 0ms sits in the first span (buffer 1.0s) -> 121s; the packed buffer ends at 6.0s,
        // the end of the second span (buffer 9.0s) -> 129s.
        assertEquals(121_000L, segments[0].startMs)
        assertEquals(129_000L, segments[0].endMs)
        assertEquals(122_000L, segments[0].words[0].startMs)
        assertEquals(123_000L, segments[0].words[0].endMs)
    }

    @Test
    fun vadCompactionCopiesOnlySpeechSamplesInOrder() {
        val samples = pcm(10 * 16_000)
        val audio = GgmlTranscriptionEngine.RunAudio.compact(
            samples, 10 * 16_000, listOf(VadSpan(1_000, 2_000), VadSpan(6_000, 7_000))
        )!!
        val packed = audio.slice(0, audio.sampleCount).asFloatBuffer()
        assertEquals(2 * 16_000, audio.sampleCount)
        assertEquals(16_000f, packed.get(0), 0f)
        assertEquals(31_999f, packed.get(15_999), 0f)
        assertEquals(96_000f, packed.get(16_000), 0f)
        assertEquals(111_999f, packed.get(31_999), 0f)
        assertEquals(0, samples.position())
    }

    @Test
    fun vadCompactedAudioWithoutRangeKeepsDecodedFileTime() {
        val spans = listOf(VadSpan(1_000, 4_000), VadSpan(6_000, 9_000))
        val audio = GgmlTranscriptionEngine.RunAudio.compact(
            pcm(10 * 16_000), 10 * 16_000, spans
        )!!
        val result = GgmlTranscriptionEngine.RunResult(
            "speech",
            listOf(TranscribeSegmentData(0, 6_000, "speech"))
        )
        val segments = audio.segmentsOf(result, 0, audio.sampleCount) { it }

        assertEquals(1_000L, segments[0].startMs)
        assertEquals(9_000L, segments[0].endMs)
    }
}
