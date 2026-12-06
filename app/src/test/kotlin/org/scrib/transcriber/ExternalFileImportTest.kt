package org.scrib.transcriber

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalFileImportTest {
    @Test
    fun acceptsAudioVideoAndOggFromContentProviders() {
        assertTrue(supportsExternalFile("content", "audio/wav"))
        assertTrue(supportsExternalFile("content", "Video/MP4"))
        assertTrue(supportsExternalFile("content", "application/ogg"))
    }

    @Test
    fun rejectsNetworkFileAndUnrelatedTypes() {
        assertFalse(supportsExternalFile("https", "audio/wav"))
        assertFalse(supportsExternalFile("file", "audio/wav"))
        assertFalse(supportsExternalFile("content", "text/plain"))
        assertFalse(supportsExternalFile("content", null))
    }
}
