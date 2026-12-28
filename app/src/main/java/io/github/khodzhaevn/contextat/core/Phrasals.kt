package io.github.khodzhaevn.contextat.core

/**
 * Фразовые глаголы: найти в тексте (gave up, pick it up, run out of) и сказать, что глагол значит здесь.
 * Список и правила — из программы для ПК (phrasal.py, senses.py), файл assets/phrasals.tsv делает tools/export_data.py.
 */
class Phrasals(lines: Sequence<String>) {
    class Sense(val ru: String, val stems: List<String>, val cues: List<String>)
    private class Entry(val key: String, val separable: Boolean, val rest: List<String>)
    class Group(val key: String, val words: List<Int>)
    class Found(val phrasal: String, val meaning: String, val others: List<String>, val here: String)

    private val senses = HashMap<String, List<Sense>>()
    private val byForm = HashMap<String, MutableList<Entry>>()

    init {
        for (line in lines) {
            val p = line.split('\t'); if (p.size < 4) continue
            val e = Entry(p[0], p[1] == "1", p[0].split(' ').drop(1))
            senses[e.key] = p[3].split(";;").map { s -> s.split('|').let { Sense(it[0], it[1].parts(), it[2].parts()) } }
            for (f in p[2].split(' ')) byForm.getOrPut(f) { ArrayList() }.add(e)
        }
        for (l in byForm.values) l.sortBy { -it.rest.size }      // «run out of» раньше «run out»
    }

    private fun String.parts() = split(' ').filter { it.isNotEmpty() }

    private class Words(val words: List<String>, val breaks: List<Boolean>)

    private fun words(text: String): Words {
        val w = ArrayList<String>(); val b = ArrayList<Boolean>(); var pos = 0
        for (m in TextPick.WORD.findAll(text)) {
            b.add(BREAK.containsMatchIn(text.substring(pos, m.range.first)))
            w.add(m.value.lowercase().replace('’', '\'')); pos = m.range.last + 1
        }
        return Words(w, b)
    }

    /** Глаголы по порядку: какой и номера слов, из которых он состоит. */
    fun groups(text: String): List<Group> {
        val t = words(text); val w = t.words; val n = w.size
        val taken = HashSet<Int>(); val out = ArrayList<Group>()
        for (i in 0 until n) {
            if (i in taken) continue
            for (e in byForm[w[i]].orEmpty()) {
                val first = e.rest[0]
                var j = -1
                if (i + 1 < n && w[i + 1] == first && !t.breaks[i + 1]) j = i + 1
                else if (e.separable) for (k in i + 2 until minOf(n, i + 2 + GAP)) {
                    if (t.breaks[k] || w[k - 1] in GAP_STOP) break
                    if (w[k] == first) { j = k; break }
                }
                if (j < 0) continue
                val idx = arrayListOf(i, j); var ok = true
                for (k in 1 until e.rest.size) {
                    val p = j + k
                    if (p >= n || w[p] != e.rest[k] || t.breaks[p]) { ok = false; break }
                    idx.add(p)
                }
                if (!ok) continue
                val after = idx.last() + 1
                if (e.key in LITERAL_AT && e.rest.size == 1 && after < n && w[after] == "at" && !t.breaks[after]) continue
                taken.addAll(idx); out.add(Group(e.key, idx)); break
            }
        }
        return out
    }

    /** Значение глагола в этой фразе: сначала подсказывает её перевод, потом слова рядом. */
    fun sense(text: String, g: Group, translation: String = ""): String {
        val options = senses[g.key].orEmpty()
        if (options.size <= 1) return options.firstOrNull()?.ru ?: ""
        val t = words(text)
        val near = words(TextPick.sentenceOf(text, g.words[0])?.second ?: text).words.toHashSet()
        val after = g.words.last() + 1
        val obj = g.words[1] > g.words[0] + 1 || (after < t.words.size && !t.breaks[after] && t.words[after] !in NOT_OBJECT)
        val ru = RU.findAll(translation.lowercase()).map { it.value }.toList()
        var best = options[0].ru; var top = 0
        for (o in options) {
            var score = if (o.stems.any { s -> ru.any { it.startsWith(s) } }) 10 else 0
            for (c in o.cues) if (c == "+obj" || c == "-obj") { if (obj == (c == "+obj")) score++ } else if (c in near) score += 2
            if (score > top) { best = o.ru; top = score }
        }
        return best
    }

    fun ordered(text: String, g: Group, translation: String = ""): List<String> {
        val here = sense(text, g, translation)
        return listOf(here) + senses[g.key].orEmpty().map { it.ru }.filter { it != here }
    }

    /** Слово [word] — часть фразового глагола в этом предложении? */
    fun explain(word: String, sentence: String, translation: String = ""): Found? {
        val w = TextPick.clean(word).lowercase(); if (w.isEmpty() || sentence.isEmpty()) return null
        val all = words(sentence).words
        val g = groups(sentence).firstOrNull { g -> g.words.any { all[it] == w } } ?: return null
        val ru = ordered(sentence, g, translation)
        val joined = g.words.zipWithNext().all { (a, b) -> b == a + 1 }
        return Found(g.key, ru[0], ru.drop(1), g.words.joinToString(if (joined) " " else " … ") { all[it] })
    }

    private companion object {
        const val GAP = 3
        val BREAK = Regex("[.!?;:,—–\"“”«»()]")
        val RU = Regex("[а-яё]+")
        val LITERAL_AT = setOf("look up", "look back", "look out", "look around", "turn around", "turn back", "step back")
        val GAP_STOP = "and but or because when if which who to is was are were will would can could should must not then so".split(' ').toSet()
        val NOT_OBJECT = ("at from in on to with and but or before after when while as because if for by of into early late again now soon then today " +
            "tonight here there so until without suddenly already yet just alone").split(' ').toSet()
    }
}
