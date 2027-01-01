package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewModelCatalogTest {
    @Test fun gigaamV4IsBilingualAndPinned() {
        val model = requireNotNull(ModelCatalog.byFileName("gigaam-v4-e2e-rnnt-Q4_K_M.gguf"))
        assertTrue(model.multilingual)
        assertFalse(ModelCatalog.isEnglishOnly(model.fileName))
        assertEquals(143_673_344L, model.approxBytes)
        assertEquals("69720d3f4f3b9e92babc29afb4c556569095b31c4581a696804dd236d4d26fbc", model.sha256)
        assertTrue(model.url.contains("/resolve/442d9ac7b0e71f6db48ad8021600a51bf48509c8/"))
    }

    @Test fun cohereNanoIsMultilingualAndPinned() {
        val model = requireNotNull(ModelCatalog.byFileName("cohere-transcribe-2.0-nano-Q4_K_M.gguf"))
        assertTrue(model.multilingual)
        assertFalse(ModelCatalog.isEnglishOnly(model.fileName))
        assertEquals(334_728_224L, model.approxBytes)
        assertEquals("96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81", model.sha256)
        assertTrue(model.url.contains("/resolve/e964315c3683c5c767418452ccce0819f455ac11/"))
    }
}
