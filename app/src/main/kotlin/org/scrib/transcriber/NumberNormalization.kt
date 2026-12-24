package org.scrib.transcriber

import java.util.Locale

// Only format complete English keyboard dictation, never individual recognition windows.
internal object NumberNormalization {
    private val small = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen"
        .split(' ').mapIndexed { index, word -> word to index }.toMap()
    private val tens = "twenty thirty forty fifty sixty seventy eighty ninety"
        .split(' ').mapIndexed { index, word -> word to (index + 2) * 10 }.toMap()
    private val scales = mapOf("thousand" to 1_000L, "million" to 1_000_000L, "billion" to 1_000_000_000L)

    private val word = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val gap = Regex("[ \\t]+|[-\u2010\u2011]")
    private val clockPrefix = Regex("(?i)\\bat[ \\t]+$")
    private const val SENTENCE_PUNCTUATION = ".,!?;:…"
    private const val ATTACHED = "-\u2010\u2011_'’"
    private val vocabulary = small.keys + tens.keys + scales.keys + setOf("hundred", "and", "point", "percent")

    fun isEnglish(language: String?): Boolean =
        language?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT) == "en"

    fun format(text: String, language: String?): String {
        if (!isEnglish(language)) return text
        val matches = word.findAll(text).toList()
        val tokens = matches.map { it.value.lowercase(Locale.ROOT) }
        val result = StringBuilder(text.length)
        var copied = 0
        var i = 0
        while (i < tokens.size) {
            if (tokens[i] !in small && tokens[i] !in tens && tokens[i] != "minus") {
                i++
                continue
            }
            var end = i + 1
            while (end < tokens.size && tokens[end] in vocabulary &&
                gap.matches(text.substring(matches[end - 1].range.last + 1, matches[end].range.first))
            ) {
                end++
            }
            // A conjunction after the number belongs to the surrounding sentence.
            while (end > i + 1 && tokens[end - 1] == "and") end--
            val startChar = matches[i].range.first
            val endChar = matches[end - 1].range.last + 1
            val phrase = tokens.subList(i, end)
            // Don't rewrite part of a hyphenated non-number or an identifier/contraction.
            val attached = text.getOrNull(startChar - 1)?.let { it in ATTACHED } == true ||
                text.getOrNull(endChar)?.let { it in ATTACHED } == true
            val standalone = i == 0 && end == tokens.size && text.substring(0, startChar).isBlank() &&
                text.substring(endChar).trim().all { it in SENTENCE_PUNCTUATION }
            val timeContext = standalone ||
                clockPrefix.containsMatchIn(text.substring((startChar - 32).coerceAtLeast(0), startChar))
            val normalized = if (attached) null else parse(phrase, timeContext)
            if (normalized != null) {
                result.append(text, copied, startChar).append(normalized)
                copied = endChar
            }
            i = end
        }
        return result.append(text, copied, text.length).toString()
    }

    private fun parse(phrase: List<String>, timeContext: Boolean): String? {
        val negative = phrase.first() == "minus"
        val percent = phrase.last() == "percent"
        val words = phrase.subList(if (negative) 1 else 0, phrase.size - if (percent) 1 else 0)
        if (words.isEmpty()) return null
        val point = words.indexOf("point")
        val number = if (point >= 0) {
            val integer = cardinal(words.subList(0, point)) ?: return null
            val digits = words.subList(point + 1, words.size)
            if (digits.isEmpty()) return null
            val fraction = StringBuilder(digits.size)
            for (digit in digits) fraction.append(small[digit]?.takeIf { it <= 9 } ?: return null)
            "$integer.$fraction"
        } else {
            // "One" and "zero" are often ordinary words, not standalone amounts.
            if (!negative && !percent && words.size == 1 && words.first() in setOf("one", "zero")) return null
            val value = cardinal(words)
            if (value != null) value.toString()
            else if (!negative && !percent && timeContext) clock(words) ?: return null
            else return null
        }
        return (if (negative) "-" else "") + number + if (percent) "%" else ""
    }

    private fun clock(words: List<String>): String? {
        if (words.size !in 2..3) return null
        val hour = small[words.first()]?.takeIf { it in 1..12 } ?: return null
        val minute = belowHundred(words.drop(1))?.takeIf { it in 10..59 } ?: return null
        return "$hour:$minute"
    }

    private fun cardinal(words: List<String>): Long? {
        var total = 0L
        var start = 0
        var previousScale = Long.MAX_VALUE
        for (i in words.indices) {
            val scale = scales[words[i]] ?: continue
            if (scale >= previousScale) return null
            val group = belowThousand(words.subList(start, i))?.takeIf { it > 0 } ?: return null
            total += group * scale
            previousScale = scale
            start = i + 1
        }
        if (start == words.size) return total.takeIf { it > 0 }
        if (start > 0 && words[start] == "and") start++
        val group = belowThousand(words.subList(start, words.size)) ?: return null
        if (total > 0 && group == 0) return null
        return total + group
    }

    private fun belowThousand(words: List<String>): Int? {
        if (words.size < 2 || words[1] != "hundred") return belowHundred(words)
        val hundreds = small[words.first()]?.takeIf { it in 1..9 } ?: return null
        if (words.size == 2) return hundreds * 100
        val rest = belowHundred(words.drop(if (words[2] == "and") 3 else 2))?.takeIf { it > 0 } ?: return null
        return hundreds * 100 + rest
    }

    private fun belowHundred(words: List<String>): Int? = when (words.size) {
        1 -> small[words.first()] ?: tens[words.first()]
        2 -> {
            val t = tens[words.first()]
            val u = small[words[1]]
            if (t != null && u != null && u in 1..9) t + u else null
        }
        else -> null
    }
}
