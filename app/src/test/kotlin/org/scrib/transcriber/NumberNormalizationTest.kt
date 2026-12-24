package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Test

class NumberNormalizationTest {
    @Test
    fun requestedExamples() {
        check("one hundred and twenty-three", "123")
        check("ten twenty-seven", "10:27")
        check("thirty-five percent", "35%")
        check("three point five", "3.5")
    }

    @Test
    fun numbersInsideSentences() {
        check("There were two hundred people, and thirty-five percent stayed.",
            "There were 200 people, and 35% stayed.")
        check("Meet me at ten twenty-seven.", "Meet me at 10:27.")
        check("Minus three point zero five percent.", "-3.05%.")
        check("One million two hundred thousand and nine.", "1200009.")
        check("Twenty-one cats and dogs", "21 cats and dogs")
        check("They have three cats, eight dogs.", "They have 3 cats, 8 dogs.")
    }

    @Test
    fun leavesAmbiguousOrMalformedPhrasesAlone() {
        for (unchanged in listOf(
            "one of those", "one another", "zero tolerance", "we need twenty-something",
            "my twenty_one value", "one two three", "one and twenty", "thirty eleven",
            "one hundred and zero", "one thousand million", "three point plan",
            "three point", "twenty-seven percent percent", "minus",
            "He says ten twenty-seven people came", "first-class", "twenty's"
        )) {
            check(unchanged, unchanged)
        }
    }

    @Test
    fun preservesPunctuationAndExistingDigits() {
        check("Twenty-one, 34, and one hundred.", "21, 34, and 100.")
        check("  three point five!\n", "  3.5!\n")
        check("The score was 4:2.", "The score was 4:2.")
        check("one hundred\none hundred", "100\n100")
    }

    @Test
    fun onlyKnownEnglish() {
        for (language in listOf(null, "", "auto", "de", "fr-FR", "ru")) {
            assertEquals("three point five", NumberNormalization.format("three point five", language))
        }
        assertEquals("3.5", NumberNormalization.format("three point five", "en-US"))
        assertEquals("3.5", NumberNormalization.format("three point five", "en_GB"))
    }

    private fun check(input: String, expected: String) {
        assertEquals(input, expected, NumberNormalization.format(input, "en"))
    }
}
