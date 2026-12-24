package org.scrib.transcriber

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

// 16 kHz mono float32 PCM in a direct buffer, ready to hand to native code. Short recordings live
// in plain native memory; long ones spill into a scratch file mapped into the address space — an
// hour of audio is ~230 MB, several times the anonymous native memory a phone grants a process,
// while mapped pages count as page cache the kernel reclaims under pressure. The samples are
// handed over with close(): it deletes the scratch file behind the buffer.
class DecodedAudio(val samples: ByteBuffer, val sampleCount: Int, private val resource: AutoCloseable? = null) : AutoCloseable {
    override fun close() {
        try {
            resource?.close()
        } catch (ignore: Exception) {
        }
    }
}

// Where converted 16 kHz mono samples go: a decoded file, or a live stream's pending window.
interface PcmSink {
    fun add(sample: Float)

    fun add(samples: FloatArray, count: Int) {
        for (i in 0 until count) {
            add(samples[i])
        }
    }
}

object AudioDecoder {

    private const val TAG = "AudioDecoder"
    private const val TARGET_RATE = 16000

    // Opus decodes to 48 kHz by spec, whatever rate the source was recorded at.
    private const val OPUS_RATE = 48000
    private const val OPUS_SAMPLES_PER_MS = 48L

    // ~9 hours; keeps the backing buffer's byte size within Int range.
    private const val MAX_TOTAL_SAMPLES = 512_000_000

    // Five minutes, used when the container does not report a duration.
    private const val DEFAULT_CAPACITY_SAMPLES = TARGET_RATE * 300

    // Sinks at or above this many samples go into a scratch file. Below it plain memory holds up
    // to a 64 MB buffer plus its one-copy growth, which every phone grants; above it the recording
    // ends up in the hundreds of megabytes where anonymous allocations start failing mid-decode —
    // and a failed growth used to be swallowed, truncating the transcript without any error.
    private const val SINK_FILE_THRESHOLD_SAMPLES = 16_000_000

    // Kept free on top of the scratch file's size, so writing the mapped pages does not run the
    // disk to zero while other apps are using it too.
    private const val SCRATCH_FREE_SPACE_MARGIN_BYTES = 128L * 1024 * 1024

    private const val STALL_TIMEOUT_NS = 30_000_000_000L

    private const val DRAIN_TIMEOUT_SECONDS = 5L

    // Decodes whatever the platform supports (Opus/OGG voice notes, AAC/MP4 round videos) from the
    // file descriptor into 16 kHz mono float32 PCM. Ogg Opus files take the native opusfile path
    // when libscrib_opus ships in the build; everything else, and every native failure before
    // decoding starts, falls back to the platform MediaCodec path below. Uses async MediaCodec so
    // decoding runs at the codec's full speed instead of polling with per-packet timeouts. Each
    // output chunk is downmixed and resampled as it arrives — the raw stream is never buffered
    // anywhere, so the memory needed does not depend on the source rate or channel count. A decode
    // that stops before the source's end raises DecodeStoppedException: a silent partial result
    // would look exactly like a transcription that lost its tail. With a range, only
    // [startMs, endMs) is decoded; the samples start at startMs of the original file, and reaching
    // endMs is an intended end, not an early stop.
    fun decodeToPcm16kMono(
        pfd: ParcelFileDescriptor,
        cancellation: CancellationToken? = null,
        scratchDir: File? = null,
        range: AudioRange? = null
    ): DecodedAudio {
        decodeWithNativeOpus(pfd, cancellation, scratchDir, range)?.let { return it }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var handler: Handler? = null
        val handlerThread = HandlerThread("fgt-decode")
        val stopping = AtomicBoolean(false)
        try {
            extractor.setDataSource(pfd.fileDescriptor)

            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    inputFormat = format
                    break
                }
            }
            val format = inputFormat ?: throw RuntimeException("No audio track found")
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val trackDurationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
            } else {
                0L
            }
            // Gates in the file's own time scale. The output gate is the truth for the start: the
            // seek is only a hint and may land early, dropping what comes before the range.
            val startUs = (range?.startMs?.coerceAtLeast(0L) ?: 0L) * 1000L
            val endUs = range?.endMs?.coerceAtLeast(0L)?.let { it * 1000L } ?: Long.MAX_VALUE
            if (range != null) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            // What a stopped decode should blame: the range when one is set, else the whole file.
            val stopTotalMs = if (range == null) trackDurationUs / 1000L else (endUs - startUs) / 1000L

            // The sink is sized for what will be decoded, not for the whole file: a one-minute
            // range of a nine-hour recording must not reserve nine hours of buffer or space.
            val sizeCapUs = when {
                range == null -> -1L
                trackDurationUs in 1 until endUs - startUs -> trackDurationUs
                else -> endUs - startUs
            }
            val sink = openSink(trackDurationUs, scratchDir, sizeCapUs)
            try {
                val pending = LinkedBlockingQueue<Chunk>(16)
                val done = CountDownLatch(1)
                val lastActivity = AtomicLong(System.nanoTime())
                val outputEos = AtomicBoolean(false)
                val intendedEnd = AtomicBoolean(false)
                val failure = AtomicReference<Throwable>()
                val rate = intArrayOf(
                    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else TARGET_RATE
                )
                val channels = intArrayOf(
                    if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
                )
                val encoding = intArrayOf(
                    if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                )

                handlerThread.start()
                handler = Handler(handlerThread.looper)
                codec = MediaCodec.createDecoderByType(mime)
                codec.setCallback(object : MediaCodec.Callback() {
                    private var inputDone = false

                    override fun onInputBufferAvailable(mc: MediaCodec, index: Int) {
                        lastActivity.set(System.nanoTime())
                        if (inputDone || stopping.get() || cancellation?.isCancelled == true) {
                            return
                        }
                        try {
                            val buffer = mc.getInputBuffer(index) ?: return
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                mc.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else if (extractor.sampleTime >= endUs) {
                                // Past the requested range nothing later can matter: end the
                                // stream here instead of feeding the codec to the real EOF.
                                mc.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                mc.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        } catch (e: Exception) {
                            // Codec state can change under us; throwing here would kill the process.
                            Log.w(TAG, "Feeding the decoder failed", e)
                            failure.compareAndSet(null, e)
                            done.countDown()
                        }
                    }

                    override fun onOutputBufferAvailable(mc: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                        lastActivity.set(System.nanoTime())
                        if (stopping.get()) {
                            return
                        }
                        if (cancellation?.isCancelled == true) {
                            mc.releaseOutputBuffer(index, false)
                            done.countDown()
                            return
                        }
                        try {
                            if ((range == null && info.presentationTimeUs < startUs) ||
                                info.presentationTimeUs >= endUs
                            ) {
                                // At or past the requested end the decode is over by plan.
                                // A range may also begin partway through an earlier buffer;
                                // that buffer is clipped below, not dropped by its start PTS.
                                mc.releaseOutputBuffer(index, false)
                                if (info.presentationTimeUs >= endUs) {
                                    intendedEnd.set(true)
                                }
                                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                    outputEos.set(true)
                                    done.countDown()
                                }
                                return
                            }
                            if (info.size > 0) {
                                val buffer = mc.getOutputBuffer(index)
                                if (buffer != null) {
                                    val slice = if (range == null) {
                                        PcmSlice(0, info.size)
                                    } else {
                                        pcmRangeSlice(
                                            info.size, info.presentationTimeUs, rate[0],
                                            pcmBytesPerFrame(channels[0].coerceAtLeast(1), encoding[0]),
                                            startUs, endUs
                                        )
                                    }
                                    if (slice.size > 0) {
                                        val bytes = ByteArray(slice.size)
                                        buffer.position(info.offset + slice.offset)
                                        buffer.get(bytes)
                                        pending.put(Chunk(bytes, slice.size))
                                    }
                                }
                            }
                            mc.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outputEos.set(true)
                                done.countDown()
                            }
                        } catch (t: Throwable) {
                            // Running out of memory on a callback thread must not crash the process;
                            // the run fails loudly below instead of passing a truncated recording.
                            Log.w(TAG, "Handing the decoded chunk to the converter failed", t)
                            failure.compareAndSet(null, t)
                            done.countDown()
                        }
                    }

                    override fun onOutputFormatChanged(mc: MediaCodec, newFormat: MediaFormat) {
                        if (newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            rate[0] = newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels[0] = newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (newFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            encoding[0] = newFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }

                    override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                        Log.w(TAG, "Codec error", e)
                        failure.compareAndSet(null, e)
                        done.countDown()
                    }
                }, handler)
                codec.configure(format, null, null, 0)
                codec.start()

                val consumer = Thread {
                    var active: ChunkConverter? = null
                    var healthy = true
                    while (healthy) {
                        val chunk = try {
                            pending.take()
                        } catch (e: InterruptedException) {
                            break
                        }
                        if (chunk.size < 0) {
                            break
                        }
                        try {
                            val conv = active ?: ChunkConverter(
                                rate[0], channels[0].coerceAtLeast(1), encoding[0], sink
                            ).also { active = it }
                            conv.feed(chunk.bytes, chunk.size)
                        } catch (t: Throwable) {
                            // A failed sink write is permanent (the buffer that refused the samples
                            // is full), so every later chunk would be dropped the same way — stop
                            // consuming and fail the run instead of returning a short recording.
                            Log.w(TAG, "PCM conversion failed", t)
                            failure.compareAndSet(null, t)
                            done.countDown()
                            healthy = false
                        }
                    }
                    if (healthy) {
                        try {
                            active?.flush()
                        } catch (t: Throwable) {
                            Log.w(TAG, "PCM conversion failed", t)
                            failure.compareAndSet(null, t)
                            done.countDown()
                        }
                    }
                }
                consumer.start()

                try {
                    cancellation?.onCancel { done.countDown() }
                    // No overall deadline: a long recording legitimately decodes for a long time. Give up
                    // only when the codec stops making progress altogether.
                    while (!done.await(1, TimeUnit.SECONDS)) {
                        if (cancellation?.isCancelled == true) {
                            break
                        }
                        if (System.nanoTime() - lastActivity.get() > STALL_TIMEOUT_NS) {
                            Log.w(TAG, "Decoder stalled, failing the run")
                            break
                        }
                    }

                    // A consumer that died on a failure leaves the bounded queue full — clear it
                    // there, or putting the stop marker would block on nobody draining it. On a
                    // healthy stop the marker goes in behind whatever is still queued, so the
                    // consumer drains the real tail before it sees the marker.
                    if (failure.get() != null) {
                        pending.clear()
                    }
                    pending.put(Chunk(ByteArray(0), -1))
                    consumer.join()
                    if (cancellation?.isCancelled == true) {
                        return sink.result()
                    }
                    failure.get()?.let {
                        throw DecodeStoppedException(sink.sampleCount().toLong() * 1000L / TARGET_RATE, stopTotalMs, it)
                    }
                    // A range decode ends when the output passes endMs — intendedEnd — with the
                    // codec's own EOS often never reaching us.
                    if (!outputEos.get() && !intendedEnd.get()) {
                        throw DecodeStoppedException(sink.sampleCount().toLong() * 1000L / TARGET_RATE, stopTotalMs, null)
                    }
                    return sink.result()
                } finally {
                    consumer.interrupt()
                }
            } catch (t: Throwable) {
                sink.discard()
                throw t
            }
        } finally {
            // Callbacks use the codec and the extractor from the decode thread. Raise the flag,
            // then drain that thread, so none of them is in flight while we tear both down.
            stopping.set(true)
            awaitDrained(handler)
            try {
                codec?.stop()
            } catch (ignore: Exception) {
            }
            try {
                codec?.release()
            } catch (ignore: Exception) {
            }
            extractor.release()
            handlerThread.quitSafely()
        }
    }

    // Ogg Opus skips MediaCodec when the native decoder ships in the build: on slow SoCs the
    // per-packet async codec path costs more CPU than the decode itself (issue 41 evidence in
    // TODO.md). Returns null — and the caller falls back to MediaCodec — when the file is not an
    // Ogg Opus stream or the decoder is absent (Remote builds). Once the decoder has opened the
    // file, a failure surfaces as an exception instead of a silent retry, the same contract the
    // MediaCodec path keeps.
    private fun decodeWithNativeOpus(
        pfd: ParcelFileDescriptor,
        cancellation: CancellationToken?,
        scratchDir: File?,
        range: AudioRange?
    ): DecodedAudio? {
        if (!OpusNative.available) {
            return null
        }
        val probeFd = dupFd(pfd) ?: return null
        // The probe owns probeFd and closes it on every path.
        val totalSamples = OpusNative.nativeProbeTotalSamples(probeFd)
        if (totalSamples < 0) {
            return null
        }
        val startSample = (range?.startMs?.coerceAtLeast(0L) ?: 0L) * OPUS_SAMPLES_PER_MS
        val endSample = range?.endMs?.coerceAtLeast(0L)?.let { it * OPUS_SAMPLES_PER_MS } ?: Long.MAX_VALUE
        val stopTotalMs = if (range == null) {
            totalSamples / OPUS_SAMPLES_PER_MS
        } else {
            (endSample - startSample) / OPUS_SAMPLES_PER_MS
        }
        // The decoder owns decodeFd and closes it on every exit path.
        val decodeFd = dupFd(pfd) ?: return null
        val durationUs = if (totalSamples > 0) totalSamples * 1_000_000L / OPUS_RATE else -1L
        val spanUs = if (range == null) -1L else (endSample - startSample) * 1_000_000L / OPUS_RATE
        val sink = openSink(durationUs, scratchDir, spanUs)
        val bridge = NativeOpusBridge(sink, cancellation)
        try {
            val status = OpusNative.nativeDecode16kMono(decodeFd, startSample, endSample, bridge)
            bridge.failure?.let {
                throw DecodeStoppedException(sink.sampleCount().toLong() * 1000L / TARGET_RATE, stopTotalMs, it)
            }
            return when (status) {
                OpusNative.STATUS_OK, OpusNative.STATUS_CANCELLED -> sink.result()
                OpusNative.STATUS_DECODE_STOPPED -> throw DecodeStoppedException(
                    sink.sampleCount().toLong() * 1000L / TARGET_RATE, stopTotalMs, null
                )
                else -> throw DecodeException("Native Opus decoder failed (status $status)")
            }
        } catch (t: Throwable) {
            sink.discard()
            throw t
        }
    }

    // The audio track's own duration in ms, or null when the container does not say. A cheap
    // read of the track metadata — no decoding — so the range dialog can bound its slider.
    fun probeDurationMs(pfd: ParcelFileDescriptor): Long? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(pfd.fileDescriptor)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    if (!format.containsKey(MediaFormat.KEY_DURATION)) {
                        return null
                    }
                    return format.getLong(MediaFormat.KEY_DURATION) / 1000L
                }
            }
            return null
        } catch (e: Exception) {
            Log.w(TAG, "Could not probe the audio duration", e)
            return null
        } finally {
            extractor.release()
        }
    }

    // A long recording decodes into a scratch file, and a killed process can leave one behind;
    // nothing else writes into this directory with these names, so a day is a safe age cutoff.
    // capUs bounds what will be decoded (-1 when unbounded), so a ranged decode does not size
    // its buffer for the whole file.
    private fun openSink(durationUs: Long, scratchDir: File?, capUs: Long = -1L): DecodeSink {
        val estimated = initialCapacity(durationUs, capUs)
        if (scratchDir == null || estimated <= SINK_FILE_THRESHOLD_SAMPLES) {
            return InMemorySampleSink(estimated)
        }
        val sink = MappedSampleSink(scratchDir, estimated)
        Log.i(TAG, "Decoding into a scratch file, ~" + (estimated.toLong() * 4 / 1024 / 1024) + " MB")
        return sink
    }

    private fun awaitDrained(handler: Handler?) {
        val drained = CountDownLatch(1)
        if (handler?.post { drained.countDown() } != true) {
            return
        }
        try {
            drained.await(DRAIN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (ignore: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun initialCapacity(durationUs: Long, capUs: Long = -1L): Int {
        var duration = durationUs
        if (capUs in 0 until duration) {
            duration = capUs
        } else if (duration <= 0 && capUs >= 0) {
            duration = capUs
        }
        if (duration <= 0) {
            return DEFAULT_CAPACITY_SAMPLES
        }
        val estimated = duration / 1_000_000.0 * TARGET_RATE
        return (estimated * 1.02 + 2 * TARGET_RATE).toLong()
            .coerceAtMost(MAX_TOTAL_SAMPLES.toLong())
            .toInt()
    }

    private fun allocateSamples(samples: Int): ByteBuffer =
        ByteBuffer.allocateDirect(samples * 4).order(ByteOrder.nativeOrder())

    private interface DecodeSink : PcmSink {
        fun sampleCount(): Int

        // Hands the accumulated samples over; the caller closes the result when done with them.
        fun result(): DecodedAudio

        // Throws the samples away and releases whatever backs them.
        fun discard()
    }

    private class Chunk(val bytes: ByteArray, val size: Int)

    internal data class PcmSlice(val offset: Int, val size: Int)

    private fun pcmBytesPerFrame(channels: Int, encoding: Int): Int =
        channels * when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> throw DecodeException("Unsupported PCM encoding $encoding")
        }

    // MediaCodec's PTS identifies the first PCM frame, not the whole buffer. Keep only frames
    // starting in [startUs, endUs), including the overlapping parts of the first and last buffer.
    // The offsets are relative to BufferInfo.offset. Use integer frame math, rounding up at
    // both boundaries; clamp before multiplying so distant timestamps cannot overflow.
    internal fun pcmRangeSlice(
        size: Int,
        ptsUs: Long,
        rate: Int,
        bytesPerFrame: Int,
        startUs: Long,
        endUs: Long
    ): PcmSlice {
        require(size >= 0 && rate > 0 && bytesPerFrame > 0)
        if (size % bytesPerFrame != 0) {
            // The platform PCM output is frame-aligned. Do not silently lose partial frames
            // at a range boundary if a codec violates that assumption.
            throw DecodeException("Decoder returned an incomplete PCM frame")
        }
        val frames = size / bytesPerFrame
        fun firstAtOrAfter(timeUs: Long): Int {
            if (timeUs <= ptsUs || frames == 0) return 0
            val durationUs = (frames.toLong() * 1_000_000L + rate - 1L) / rate
            val elapsedUs = timeUs - ptsUs
            if (elapsedUs < 0L || elapsedUs >= durationUs) return frames
            return ((elapsedUs * rate + 999_999L) / 1_000_000L).toInt()
        }
        val first = firstAtOrAfter(startUs)
        val end = firstAtOrAfter(endUs).coerceAtLeast(first)
        return PcmSlice(first * bytesPerFrame, (end - first) * bytesPerFrame)
    }

    // Accumulates the converted samples in native memory, sized up front from the track duration
    // so the usual case is a single allocation with no growth copies.
    internal class InMemorySampleSink(initialCapacity: Int) : DecodeSink {
        private var buffer = try {
            allocateSamples(initialCapacity)
        } catch (e: OutOfMemoryError) {
            allocateSamples(DEFAULT_CAPACITY_SAMPLES)
        }
        private var floats = buffer.asFloatBuffer()

        override fun sampleCount() = floats.position()

        override fun result() = DecodedAudio(buffer, floats.position())

        override fun discard() {
        }

        override fun add(sample: Float) {
            if (!floats.hasRemaining()) {
                grow(1)
            }
            floats.put(sample)
        }

        override fun add(samples: FloatArray, count: Int) {
            if (floats.remaining() < count) {
                grow(count)
            }
            floats.put(samples, 0, count)
        }

        private fun grow(need: Int) {
            val current = floats.position()
            if (current >= MAX_TOTAL_SAMPLES) {
                throw RuntimeException("Audio is too long")
            }
            val next = allocateSamples(
                (current.toLong() + need)
                    .coerceAtLeast(current * 2L)
                    .coerceAtLeast(DEFAULT_CAPACITY_SAMPLES.toLong())
                    .coerceAtMost(MAX_TOTAL_SAMPLES.toLong())
                    .toInt()
            )
            val nextFloats = next.asFloatBuffer()
            val readable = floats.duplicate()
            readable.flip()
            nextFloats.put(readable)
            buffer = next
            floats = nextFloats
        }
    }

    // The long-recording sink: a scratch file in the cache directory, mapped into the address
    // space whole. Writing faults the file's pages in as they are touched, so the recording costs
    // page cache — which the kernel reclaims — instead of anonymous memory that cannot grow back.
    internal class MappedSampleSink(dir: File, initialCapacity: Int) : DecodeSink {
        private val file = File(dir, "decode-" + UUID.randomUUID() + ".f32")
        private val randomAccess = RandomAccessFile(file, "rw")
        private val channel = randomAccess.channel
        private var buffer: ByteBuffer
        private var floats: FloatBuffer

        init {
            try {
                sweepAbandoned(dir)
                val bytes = initialCapacity.toLong() * 4
                if (dir.usableSpace < bytes + SCRATCH_FREE_SPACE_MARGIN_BYTES) {
                    throw DecodeException("Not enough free space to decode the recording")
                }
                buffer = map(initialCapacity)
                floats = floatView()
            } catch (e: Exception) {
                releaseQuietly()
                throw if (e is DecodeException) e else DecodeException("Cannot create the decode scratch file")
            }
        }

        override fun sampleCount() = floats.position()

        override fun result() = DecodedAudio(buffer, floats.position()) { releaseQuietly() }

        override fun discard() {
            releaseQuietly()
        }

        override fun add(sample: Float) {
            if (!floats.hasRemaining()) {
                grow(1)
            }
            floats.put(sample)
        }

        override fun add(samples: FloatArray, count: Int) {
            if (floats.remaining() < count) {
                grow(count)
            }
            floats.put(samples, 0, count)
        }

        private fun grow(need: Int) {
            val current = floats.position()
            if (current >= MAX_TOTAL_SAMPLES) {
                throw RuntimeException("Audio is too long")
            }
            val next = (current.toLong() + need)
                .coerceAtLeast(current * 2L)
                .coerceAtLeast(DEFAULT_CAPACITY_SAMPLES.toLong())
                .coerceAtMost(MAX_TOTAL_SAMPLES.toLong())
                .toInt()
            buffer = map(next)
            val nextFloats = floatView()
            val readable = floats.duplicate()
            readable.flip()
            nextFloats.put(readable)
            floats = nextFloats
        }

        // duplicate() hands back a buffer whose byte order is reset to big-endian, so the order is
        // restated before every view is taken; the native engine reads the file's floats in the
        // machine order, and a byte-swapped recording would transcribe into noise.
        private fun floatView(): FloatBuffer =
            buffer.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()

        // Grows (sparse — the blocks are only claimed when written) and maps the file whole; the
        // previous mapping simply becomes unreachable and the kernel takes it back at its leisure.
        private fun map(samples: Int): ByteBuffer {
            val bytes = samples.toLong() * 4
            randomAccess.setLength(bytes)
            return channel.map(FileChannel.MapMode.READ_WRITE, 0, bytes).order(ByteOrder.nativeOrder())
        }

        private fun sweepAbandoned(dir: File) {
            val staleBefore = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            dir.listFiles { f -> f.name.startsWith("decode-") && f.name.endsWith(".f32") && f.lastModified() < staleBefore }
                ?.forEach { it.delete() }
        }

        private fun releaseQuietly() {
            try {
                channel.close()
            } catch (ignore: Exception) {
            }
            file.delete()
        }
    }

    // JNI surface for libscrib_opus, the opusfile-based Ogg/Opus decoder. The library ships with
    // Scrib Max builds only; lean and Remote builds probe false and stay on MediaCodec. Status
    // codes are mirrored by the STATUS_ enum in opus_decoder_jni.cpp.
    private object OpusNative {
        val available: Boolean = try {
            System.loadLibrary("scrib_opus")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Native Opus decoder unavailable", t)
            false
        }

        const val STATUS_OK = 0
        const val STATUS_CANCELLED = 1
        const val STATUS_DECODE_STOPPED = 2

        // Total PCM samples the file decodes to at 48 kHz, 0 when the container does not say,
        // -1 when the file is not an Ogg Opus stream or cannot be opened. Owns and closes fd.
        external fun nativeProbeTotalSamples(fd: Int): Long

        // Decodes [startSample, endSample) into 16 kHz mono chunks delivered to bridge.onChunk
        // on the calling thread. Returns one of the STATUS_ codes; owns and closes fd.
        external fun nativeDecode16kMono(
            fd: Int,
            startSample: Long,
            endSample: Long,
            bridge: NativeOpusBridge
        ): Int
    }

    // The native decoder calls back on the caller's thread with converted 16 kHz mono chunks;
    // returning false stops the decode. A sink failure is stored and rethrown by the caller
    // rather than carried through JNI, where it would resurface as a generic native error.
    private class NativeOpusBridge(
        private val sink: DecodeSink,
        private val cancellation: CancellationToken?
    ) {
        var failure: Throwable? = null
            private set

        fun onChunk(samples: FloatArray, count: Int): Boolean {
            if (failure != null || cancellation?.isCancelled == true) {
                return false
            }
            try {
                sink.add(samples, count)
            } catch (t: Throwable) {
                failure = t
                return false
            }
            return true
        }
    }

    // A dup shares the caller's file description, so its offset moves under the decoder's
    // seeks — the same effect the MediaExtractor path already has on the descriptor. The
    // engines never read the source again after decode, and the original fd is not closed.
    private fun dupFd(pfd: ParcelFileDescriptor): Int? = try {
        ParcelFileDescriptor.dup(pfd.fileDescriptor).detachFd()
    } catch (t: Throwable) {
        Log.w(TAG, "Could not duplicate the audio file descriptor", t)
        null
    }

    // Converts decoder output chunks (interleaved PCM at the source rate) into 16 kHz mono
    // samples as they arrive. Chunks need not be frame-aligned: partial frames are carried over.
    class ChunkConverter(
        private val srcRate: Int,
        private val channels: Int,
        encoding: Int,
        private val sink: PcmSink,
    ) {
        private val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> throw RuntimeException("Unsupported PCM encoding $encoding")
        }
        private val floatInput = encoding == AudioFormat.ENCODING_PCM_FLOAT
        private val bytesPerFrame = bytesPerSample * channels
        private val carry = ByteArray(bytesPerFrame)
        private var carried = 0

        private val step = srcRate.toDouble() / TARGET_RATE
        private var hist = 0f
        private var frames = 0L
        private var emitted = 0L

        private var shorts = ShortArray(0)
        private var floatSamples = FloatArray(0)
        private var out = FloatArray(0)

        fun feed(bytes: ByteArray, length: Int) {
            var pos = 0
            if (carried > 0) {
                val take = minOf(bytesPerFrame - carried, length)
                System.arraycopy(bytes, pos, carry, carried, take)
                carried += take
                pos += take
                if (carried < bytesPerFrame) {
                    return
                }
                pushFrames(carry, 0, 1)
                carried = 0
            }
            val frameCount = (length - pos) / bytesPerFrame
            if (frameCount > 0) {
                pushFrames(bytes, pos, frameCount)
                pos += frameCount * bytesPerFrame
            }
            if (pos < length) {
                System.arraycopy(bytes, pos, carry, 0, length - pos)
                carried = length - pos
            }
        }

        // Emits the tail samples whose interpolation window never completed. Safe to call twice.
        fun flush() {
            val total = frames * TARGET_RATE / srcRate
            while (emitted < total) {
                sink.add(hist)
                emitted++
            }
        }

        // Downmixes whole frames and emits every 16 kHz sample whose linear-interpolation window
        // is now complete. Only the previous mono sample is needed as history: an output between
        // source samples idx and idx+1 is emitted the moment idx+1 arrives.
        private fun pushFrames(bytes: ByteArray, offset: Int, frameCount: Int) {
            val sampleCount = frameCount * channels
            if (floatInput) {
                if (floatSamples.size < sampleCount) {
                    floatSamples = FloatArray(sampleCount)
                }
                ByteBuffer.wrap(bytes, offset, sampleCount * 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .asFloatBuffer()
                    .get(floatSamples, 0, sampleCount)
            } else {
                if (shorts.size < sampleCount) {
                    shorts = ShortArray(sampleCount)
                }
                ByteBuffer.wrap(bytes, offset, sampleCount * 2)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer()
                    .get(shorts, 0, sampleCount)
            }
            val emittedMax = Math.ceil(frameCount / step).toInt() + 8
            if (out.size < emittedMax) {
                out = FloatArray(emittedMax)
            }
            var written = 0
            var sample = 0
            var frame = 0
            while (frame < frameCount) {
                var acc = 0f
                for (c in 0 until channels) {
                    acc += if (floatInput) floatSamples[sample + c] else shorts[sample + c] / 32768f
                }
                val cur = acc / channels
                val total = frames + 1
                while (true) {
                    val srcPos = emitted * step
                    val idx = srcPos.toLong()
                    if (idx + 1 > total) {
                        break
                    }
                    val frac = (srcPos - idx).toFloat()
                    out[written++] = hist + (cur - hist) * frac
                    emitted++
                }
                hist = cur
                frames++
                sample += channels
                frame++
            }
            if (written > 0) {
                sink.add(out, written)
            }
        }
    }
}
