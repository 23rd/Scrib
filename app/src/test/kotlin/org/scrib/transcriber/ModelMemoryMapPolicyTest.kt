package org.scrib.transcriber

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelMemoryMapPolicyTest {
    @Test fun appSpecificModelsCanBeMappedOnlyWithScopedStorage() {
        val key = "/storage/emulated/0/Android/data/org.scrib.transcriber/files/models/test.gguf"
        assertTrue(ModelManager.shouldAvoidMemoryMap(key, 26))
        assertTrue(ModelManager.shouldAvoidMemoryMap(key, 29))
        assertFalse(ModelManager.shouldAvoidMemoryMap(key, 30))
        assertFalse(ModelManager.shouldAvoidMemoryMap(key, 35))
    }

    @Test fun sharedModelsAreNeverMapped() {
        for (sdk in listOf(26, 29, 30, 35)) {
            assertTrue(ModelManager.shouldAvoidMemoryMap("external:test.gguf", sdk))
        }
    }
}
