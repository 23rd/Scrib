package org.scrib.transcriber

import java.util.Locale

// Explicit digit dictation accepts only whole digit sequences. Reject the entire take if
// any token is unclear rather than silently dropping words from an account or phone number.
internal object SpokenDigits {
    private data class Vocabulary(val digits: Map<String, Char>, val plus: String)

    private fun vocabulary(names: String, plus: String, aliases: Map<String, Char> = emptyMap()) =
        Vocabulary(names.split(' ').mapIndexed { index, name -> name to ('0' + index) }.toMap() + aliases, plus)

    private val vocabularies = mapOf(
        "en" to vocabulary("zero one two three four five six seven eight nine", "plus", mapOf("oh" to '0')),
        "de" to vocabulary("null eins zwei drei vier fünf sechs sieben acht neun", "plus"),
        "es" to vocabulary("cero uno dos tres cuatro cinco seis siete ocho nueve", "más"),
        "fr" to vocabulary("zéro un deux trois quatre cinq six sept huit neuf", "plus", mapOf("une" to '1')),
        "it" to vocabulary("zero uno due tre quattro cinque sei sette otto nove", "più"),
        "nl" to vocabulary("nul één twee drie vier vijf zes zeven acht negen", "plus", mapOf("een" to '1')),
        "pl" to vocabulary("zero jeden dwa trzy cztery pięć sześć siedem osiem dziewięć", "plus"),
        "pt" to vocabulary("zero um dois três quatro cinco seis sete oito nove", "mais"),
        "ru" to vocabulary("ноль один два три четыре пять шесть семь восемь девять", "плюс",
            mapOf("нуль" to '0', "одна" to '1', "две" to '2')),
        "tr" to vocabulary("sıfır bir iki üç dört beş altı yedi sekiz dokuz", "artı"),
        "uk" to vocabulary("нуль один два три чотири п'ять шість сім вісім дев'ять", "плюс",
            mapOf("одна" to '1', "дві" to '2')),
    )
    private val whitespace = Regex("\\s+")

    fun format(transcript: String, language: String?): String? {
        val text = transcript.trim().lowercase(Locale.ROOT)
            .replace('’', '\'').replace('ʼ', '\'')
            .trimEnd('.', ',', '!', '?', '…').trimEnd()
        if (text.isEmpty()) return null
        val tokens = (if (text.startsWith('+')) "+ " + text.drop(1).trimStart() else text)
            .trimEnd().split(whitespace).map { it.trimEnd(',') }
        if (tokens.any { it.isEmpty() }) return null
        val code = language?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT)
        val candidates = if (code.isNullOrEmpty() || code == "auto") vocabularies.values
            else listOf(vocabularies[code])
        return candidates.mapNotNull { parse(tokens, it) }.distinct().singleOrNull()
    }

    private fun parse(tokens: List<String>, vocabulary: Vocabulary?): String? {
        val result = StringBuilder()
        for ((index, token) in tokens.withIndex()) {
            val word = vocabulary?.digits?.get(token)
            when {
                index == 0 && (token == "+" || token == vocabulary?.plus) -> result.append('+')
                word != null -> result.append(word)
                else -> for (character in token) {
                    result.append(character.digitToIntOrNull() ?: return null)
                }
            }
        }
        return result.toString().takeIf { it.any(Char::isDigit) }
    }
}
