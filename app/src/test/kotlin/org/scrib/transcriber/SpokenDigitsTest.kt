package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenDigitsTest {
    @Test fun preservesLeadingZerosAndPlus() {
        assertEquals("+709", SpokenDigits.format("Плюс семь ноль девять.", "ru"))
        assertEquals("00709", SpokenDigits.format("zero, oh, seven zero nine", "en-US"))
        assertEquals("+00709", SpokenDigits.format("+00 709.", null))
    }

    @Test fun acceptsLiteralAndSpokenDigitsTogether() {
        assertEquals("07129", SpokenDigits.format("zero 7 one two 9", "en"))
        assertEquals("+00709", SpokenDigits.format("+٠٠ ٧٠٩", "ar"))
    }

    @Test fun handlesLocaleAndApostrophes() {
        assertEquals("059", SpokenDigits.format("нуль п’ять девʼять", "uk"))
        assertEquals("0209", SpokenDigits.format("zéro deux zéro neuf.", "fr"))
        assertEquals("+009", SpokenDigits.format("mais zero zero nove", "pt-BR"))
        assertEquals("256", SpokenDigits.format("dwa pięć sześć", null))
        assertEquals("809", SpokenDigits.format("ocho cero nueve", "auto"))
    }

    @Test fun acceptsDigitsWhenRecognitionClearsAStaleLanguageHint() {
        assertNull(SpokenDigits.format("zero seven nine", "zh"))
        assertEquals("079", SpokenDigits.format("zero seven nine", null))
        assertEquals("079", SpokenDigits.format("zero seven nine", ""))
        assertEquals("079", SpokenDigits.format("zero seven nine", "en"))
        assertNull(SpokenDigits.format("zero seven maybe nine", ""))
    }

    @Test fun rejectsProseAndUnsupportedNumberFormsEntirely() {
        assertNull(SpokenDigits.format("один из вариантов", "ru"))
        assertNull(SpokenDigits.format("zero three maybe nine", "en"))
        assertNull(SpokenDigits.format("seven hundred and nine", "en"))
        assertNull(SpokenDigits.format("7.09", "en"))
        assertNull(SpokenDigits.format("7,09", "en"))
        assertNull(SpokenDigits.format("7-09", "en"))
        assertNull(SpokenDigits.format("zero плюс seven", null))
        assertNull(SpokenDigits.format("zero seven", "ru"))
    }

    @Test fun rejectsEmptyAndMisplacedPlus() {
        assertNull(SpokenDigits.format(" ", "en"))
        assertNull(SpokenDigits.format("+", "en"))
        assertNull(SpokenDigits.format("plus.", "en"))
        assertNull(SpokenDigits.format("one plus two", "en"))
        assertNull(SpokenDigits.format("+ +1", null))
    }
}
