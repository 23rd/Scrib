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
        for (language in TinyAsrLanguage.choices) {
            assertEquals(language, TinyAsrLanguage.fromStored(language.code))
        }
        assertEquals(TinyAsrLanguage.Auto, TinyAsrLanguage.fromStored(null))
        assertEquals(setOf("en", "ru", "uk"), TinyAsrLanguage.choices.mapNotNull { it.code }.toSet())
    }

    @Test fun invalidExplicitRestrictionDoesNotFallBackToAuto() {
        for (value in listOf("", "auto", "unknown", "fr", "EN")) {
            val invalid = TinyAsrLanguage.fromStored(value)
            assertEquals(TinyAsrLanguage.Invalid, invalid)
            assertThrows(IllegalStateException::class.java) { invalid.recognitionHint(null) }
            assertThrows(IllegalStateException::class.java) { invalid.recognitionHint("en") }
        }
    }

    @Test fun anExistingRecognitionRetainsItsCapturedRestriction() {
        var selection = TinyAsrLanguage.Russian
        val currentRecognition = selection
        selection = TinyAsrLanguage.Ukrainian
        assertEquals("ru", currentRecognition.resolve("uk"))
        assertEquals("uk", selection.resolve("ru"))
    }
}
