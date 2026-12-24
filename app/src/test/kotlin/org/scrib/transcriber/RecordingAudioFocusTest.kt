package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class RecordingAudioFocusTest {
    @Test fun releaseIsIdempotent() {
        var count = 0
        val focus = RecordingAudioFocus { count++ }
        focus.close()
        focus.close()
        assertEquals(1, count)
    }

    @Test fun deniedOrThrowingRequestDoesNotBlockCaptureOrReleaseOthers() {
        var released = 0
        assertNull(RecordingAudioFocus.lease({ false }, { released++ }))
        assertNull(RecordingAudioFocus.lease({ throw SecurityException("denied") }, { released++ }))
        assertEquals(0, released)
        RecordingAudioFocus.lease({ true }, { released++ })!!.close()
        assertEquals(1, released)
    }

    @Test fun releaseFailureDoesNotEscapeOrRetry() {
        var calls = 0
        val focus = RecordingAudioFocus { calls++; error("audio service disconnected") }
        focus.close()
        focus.close()
        assertEquals(1, calls)
    }

    @Test fun stopAndReaderFailureCannotDoubleRelease() {
        val count = AtomicInteger()
        val focus = RecordingAudioFocus { count.incrementAndGet() }
        val start = CountDownLatch(1)
        val workers = List(5) { Thread { start.await(); focus.close() } }
        workers.forEach { it.start() }
        start.countDown()
        workers.forEach { it.join() }
        assertEquals(1, count.get())
    }
}
