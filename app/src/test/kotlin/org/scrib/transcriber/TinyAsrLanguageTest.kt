package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TinyAsrLanguageTest {
    @Test fun automaticPreservesExistingHints() {
        assertNull(TinyAsrLanguage.Auto.resolve(null))
        assertNull(TinyAsrLanguage.Auto.recognitionHint(null))
        for (hint in listOf("", "auto", "en", "ru", "uk", "fr", "ru-RU")) {
            assertEquals(hint, TinyAsrLanguage.Auto.resolve(hint))
            assertEquals(hint, TinyAsrLanguage.Auto.recognitionHint(hint))
        }
    }

    @Test fun fixedLanguageTakesPriorityOverHintsForEveryRecognition() {
        for (language in TinyAsrLanguage.entries.filter { it.code != null }) {
            for (hint in listOf(null, "", "auto", "en", "ru", "uk", "fr", "ru-RU")) {
                assertEquals(language.code, language.resolve(hint))
                assertEquals(language.code, language.recognitionHint(hint))
            }
        }
    }

    @Test fun codesRoundTripAndMissingPreferenceIsAutomatic() {
        for (pack in TinyAsrAssets.packs) {
            for (language in pack.languageChoices) {
                assertEquals(language, pack.fromStored(language.code))
            }
            assertEquals(pack.defaultLanguage, pack.fromStored(null))
        }
        assertEquals(setOf("en", "ru", "uk"), TinyAsrAssets.legacy.languageChoices.mapNotNull { it.code }.toSet())
        assertEquals(setOf("hi", "mr", "ur"), TinyAsrAssets.indic.languageChoices.mapNotNull { it.code }.toSet())
    }

    @Test fun indicRequiresExplicitLanguageAndNativeScripts() {
        val pack = TinyAsrAssets.indic
        assertEquals(false, pack.allowsAuto)
        assertEquals(TinyAsrLanguage.Hindi, pack.fromStored(null))
        assertEquals(listOf(TinyAsrLanguage.Hindi, TinyAsrLanguage.Marathi, TinyAsrLanguage.Urdu), pack.languageChoices)
        assertEquals(TinyAsrLanguage.Invalid, pack.fromStored("auto"))
        assertEquals(TinyAsrLanguage.Invalid, pack.fromStored("en"))
        assertEquals("hi-Deva", pack.nativeCode("hi"))
        assertEquals("mr-Deva", pack.nativeCode("mr-IN"))
        assertEquals("ur", pack.nativeCode("ur"))
        assertNull(pack.nativeCode("ru"))
        assertEquals(true, TinyAsrAssets.legacy.allowsAuto)
    }

    @Test fun invalidExplicitRestrictionDoesNotFallBackToAuto() {
        for (value in listOf("", "auto", "unknown", "fr", "EN")) {
            val invalid = TinyAsrLanguage.fromStored(value, TinyAsrAssets.legacy.languages)
            assertEquals(TinyAsrLanguage.Invalid, invalid)
            assertThrows(IllegalStateException::class.java) { invalid.recognitionHint(null) }
            assertThrows(IllegalStateException::class.java) { invalid.recognitionHint("en") }
        }
    }

    @Test fun restrictionsAndAssetsAreIndependentAcrossPacks() {
        assertEquals(TinyAsrLanguage.Invalid, TinyAsrLanguage.fromStored("hi", TinyAsrAssets.legacy.languages))
        assertEquals(TinyAsrLanguage.Invalid, TinyAsrLanguage.fromStored("ru", TinyAsrAssets.indic.languages))
        assertEquals("en-ru-uk.tzf.gz", TinyAsrAssets.legacy.weights.storageName)
        assertEquals("silero_vad.onnx.gz", TinyAsrAssets.legacy.vad.storageName)
        assertEquals("hi-mr-ur/hi-mr-ur.tzf.gz", TinyAsrAssets.indic.weights.storageName)
        assertEquals("hi-mr-ur/silero_vad.onnx.gz", TinyAsrAssets.indic.vad.storageName)
        assertEquals(2, TinyAsrAssets.packs.map { it.catalogEntry.id }.toSet().size)
        assertEquals("tinyAsrLanguage", ModelManager.tinyAsrLanguageKey(TinyAsrAssets.MODEL_NAME))
        assertEquals("tinyAsrLanguage:tinyasr-hi-mr-ur.tzf.gz", ModelManager.tinyAsrLanguageKey(TinyAsrAssets.INDIC_MODEL_NAME))
    }

    @Test fun anExistingRecognitionRetainsItsCapturedRestriction() {
        var selection = TinyAsrLanguage.Russian
        val currentRecognition = selection
        selection = TinyAsrLanguage.Ukrainian
        assertEquals("ru", currentRecognition.resolve("uk"))
        assertEquals("uk", selection.resolve("ru"))
    }
}
