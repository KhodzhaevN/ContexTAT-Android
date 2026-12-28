package io.github.khodzhaevn.contextat.core

/**
 * Повторение внутри игры: слово, которое пора повторить, встретилось в субтитрах — спрашиваем прямо там.
 * Правила — как в ingame.py программы для ПК.
 */
object InGame {
    const val WORD_COOLDOWN = 600.0; const val QUIZ_GAP = 40.0; const val SHOW_FOR = 30
    data class Card(val id: Long, val term: String, val base: String, val state: String)
    private val LATIN = Regex("[A-Za-z][A-Za-z'’-]*")

    fun forms(word: String): Set<String> {
        val w = word.lowercase().trim(); if (w.isEmpty()) return emptySet(); if (' ' in w) return setOf(w)
        val out = hashSetOf(w, w + "s", w + "es", w + "ed", w + "d", w + "ing", w + "er", w + "est", "$w's")
        if (w.endsWith("e")) { out += w.dropLast(1) + "ing"; out += w.dropLast(1) + "ed" }
        if (w.endsWith("y") && w.length > 2 && w[w.length - 2] !in "aeiou") { out += w.dropLast(1) + "ies"; out += w.dropLast(1) + "ied" }
        if (w.length >= 3 && w.last() !in "aeiouwxy" && w[w.length - 2] in "aeiou" && w[w.length - 3] !in "aeiou") { out += w + w.last() + "ing"; out += w + w.last() + "ed" }
        return out
    }

    /** Карточка, о которой стоит спросить; [asked] — когда какое слово уже спрашивали. */
    fun pick(text: String, cards: List<Card>, asked: Map<String, Double>, now: Double, last: Double, phrasals: Phrasals): Card? {
        if (text.isEmpty() || cards.isEmpty() || now - last < QUIZ_GAP) return null
        val seen = LATIN.findAll(text).map { it.value.lowercase().replace('’', '\'') }.toHashSet()
        val low = " " + text.lowercase().replace('’', '\'').replace(Regex("\\s+"), " ") + " "
        val verbs = phrasals.groups(text).map { it.key }.toHashSet()
        fun has(w: String) = when {
            phrasals.has(w) -> w in verbs
            ' ' in w -> listOf(" ", ",", ".", "!", "?").any { " $w$it" in low }
            else -> forms(w).any { it in seen }
        }
        var best: Card? = null; var top = 9
        for (c in cards) {
            val word = c.term.trim().lowercase()
            if (word.isEmpty() || now - (asked[word] ?: -1e12) < WORD_COOLDOWN) continue
            if (!has(word) && !(c.base.isNotBlank() && has(c.base.trim().lowercase()))) continue
            val rank = when (c.state) { "learning", "relearning" -> 0; "review" -> 1; else -> 2 }
            if (rank < top) { top = rank; best = c }
        }
        return best
    }
}
