package org.scrib.transcriber

import java.util.Locale

// Native recognizers can return each independently decoded window without a
// leading space. Preserve their existing whitespace and only supply a missing
// word boundary between windows.
internal fun StringBuilder.appendRecognitionWindow(text: String, language: String?) {
    if (text.isBlank()) return
    val code = language?.substringBefore('-')?.lowercase(Locale.ROOT)
    val noWordSpaces = when (code) {
        "zh", "ja", "th", "lo", "km", "my" -> true
        null, "", "auto" -> text.firstOrNull { it.isLetter() }?.let {
                when (Character.UnicodeScript.of(it.code)) {
                    Character.UnicodeScript.HAN,
                    Character.UnicodeScript.HIRAGANA,
                    Character.UnicodeScript.KATAKANA,
                    Character.UnicodeScript.THAI,
                    Character.UnicodeScript.LAO,
                    Character.UnicodeScript.KHMER,
                    Character.UnicodeScript.MYANMAR -> true
                    else -> false
                }
            } == true
        else -> false
    }
    if (isNotEmpty() && !last().isWhitespace() && !text.first().isWhitespace() &&
        !noWordSpaces && text.first() !in ",.!?;:…)]}、。！？" &&
        last() !in "([{"
    ) {
        append(' ')
    }
    append(text)
}
