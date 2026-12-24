package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunityModelCatalogTest {
    @Test fun onlyOptedInBuildsListFritter() {
        val model = ModelCatalog.byFileName("Fritter-Q4_K_M.gguf")
        assertEquals(BuildConfig.COMMUNITY_MODELS, model != null)
        if (model != null) {
            assertEquals("CC BY-NC 4.0", model.license)
            assertEquals(475_491_872L, model.approxBytes)
            assertNotNull(model.sha256)
            assertEquals(64, model.sha256!!.length)
            assertFalse(model.recommended)
            assertFalse(model.multilingual)
            assertTrue(model.url.contains("e47de97f5fe10dcd9d9b340cc00df6491d4f2c05"))
        }
        assertTrue(ModelCatalog.isEnglishOnly("Fritter-Q4_K_M.gguf"))
    }
}
