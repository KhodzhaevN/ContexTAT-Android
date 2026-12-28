package io.github.khodzhaevn.contextat.core

/** Слова и предложения в тексте. Правила — как в textpick.py программы для ПК. */
object TextPick {
    private const val L = "A-Za-zÀ-ÖØ-öø-ÿĀ-žА-Яа-яЁё"
    val WORD = Regex("[$L]+(?:['’\\-][$L]+)*")
    private val SENTENCE_END = Regex("(?<=[.!?…])[\"'»”)\\]]*\\s+")
    private val NORM = Regex("[${L}0-9]+")

    /** «hill.» → hill, «(castle),» → castle. */
    fun clean(token: String): String = WORD.find(token)?.value?.replace('’', '\'') ?: ""

    /** Ключ слова в словаре: один и тот же на телефоне и на компьютере. */
    fun normalize(text: String): String = NORM.findAll(text.lowercase()).joinToString(" ") { it.value }

    fun sentenceAround(text: String, index: Int): String {
        var start = 0
        for (m in SENTENCE_END.findAll(text)) {
            val end = m.range.last + 1
            if (end <= index) start = end
            else return text.substring(start, m.range.first + m.value.trimEnd().length).trim()
        }
        return text.substring(start).trim()
    }

    /** Слово с номером [n] и предложение с ним. */
    fun sentenceOf(text: String, n: Int): Pair<String, String>? =
        WORD.findAll(text).elementAtOrNull(n)?.let { it.value to sentenceAround(text, it.range.first) }
}
