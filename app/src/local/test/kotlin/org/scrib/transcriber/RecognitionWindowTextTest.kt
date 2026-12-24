package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Test

class RecognitionWindowTextTest {
    @Test
    fun insertsMissingWordBoundaries() {
        assertEquals("Hello world. Again.", join("en", "Hello", "world.", "Again."))
        assertEquals("Привет мир", join("ru", "Привет", "мир"))
        assertEquals("Hello world", join(null, "Hello", "world"))
    }

    @Test
    fun preservesWhitespaceAndPunctuation() {
        assertEquals("Hello world", join("en", "Hello", " world"))
        assertEquals("Hello world", join("en", "Hello ", "world"))
        assertEquals("Hello, world!", join("en", "Hello", ",", "world", "!"))
        assertEquals("Hello world", join("en", "Hello", "", "  ", "world"))
    }

    @Test
    fun doesNotInsertSpacesInUnspacedLanguages() {
        assertEquals("你好世界", join("zh", "你好", "世界"))
        assertEquals("こんにちは世界", join("ja", "こんにちは", "世界"))
        assertEquals("你好世界", join(null, "你好", "世界"))
        assertEquals("สวัสดีครับ", join("th", "สวัสดี", "ครับ"))
    }

    private fun join(language: String?, vararg windows: String): String =
        buildString { windows.forEach { appendRecognitionWindow(it, language) } }
}
