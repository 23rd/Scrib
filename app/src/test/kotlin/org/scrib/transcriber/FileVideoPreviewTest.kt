package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileVideoPreviewTest {
    @Test
    fun largeFramesKeepAspectRatioWithoutUpscalingSmallFiles() {
        assertEquals(640 to 360, videoPreviewDimensions(3_840, 2_160))
        assertEquals(360 to 640, videoPreviewDimensions(2_160, 3_840))
        assertEquals(320 to 180, videoPreviewDimensions(320, 180))
    }

    @Test
    fun invalidMetadataDoesNotRequestAnAllocation() {
        assertNull(videoPreviewDimensions(0, 480))
        assertNull(videoPreviewDimensions(640, -1))
        assertEquals(1 to 640, videoPreviewDimensions(1, Int.MAX_VALUE))
    }
}
