package io.github.khodzhaevn.contextat.core

/**
 * Фразовые глаголы: найти в тексте (gave up, pick it up, run out of) и сказать, что глагол значит здесь.
 * Список и правила — из программы для ПК (phrasal.py, senses.py), файл assets/phrasals.tsv делает tools/export_data.py.
 */
class Phrasals(lines: Sequence<String>) {
    class Sense(val ru: String, val stems: List<String>, val cues: List<String>)
    private class Entry(val key: String, val flags: String, val rest: List<String>)
    class Group(val key: String, val words: List<Int>)
    class Found(val phrasal: String, val meaning: String, val others: List<String>, val here: String)

    private val senses = HashMap<String, List<Sense>>()
    private val byForm = HashMap<String, MutableList<Entry>>()
    /** Наборы слов для правил: тоже из программы для ПК, чтобы правила не разошлись. */
    private val sets = HashMap<String, Set<String>>()
    private fun has(set: String, word: String) = sets[set]?.contains(word) == true

    init {
        for (line in lines) {
            val p = line.split('\t')
            if (p.size == 2 && p[0].startsWith("@")) { sets[p[0].drop(1)] = p[1].split(' ').toHashSet(); continue }
            if (p.size < 4) continue
            val e = Entry(p[0], p[1], p[0].split(' ').drop(1))
            senses[e.key] = p[3].split(";;").map { s -> s.split('|').let { Sense(it[0], it[1].parts(), it[2].parts()) } }
            for (f in p[2].split(' ')) byForm.getOrPut(f) { ArrayList() }.add(e)
        }
        for (l in byForm.values) l.sortBy { -it.rest.size }      // «run out of» раньше «run out»
    }

    fun has(key: String) = key in senses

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

    /** «a step back», «my hand out»: слово после the/my — существительное, а не глагол. */
    private fun noun(t: Words, i: Int): Boolean {
        if (i == 0 || t.breaks[i]) return false
        val before = t.words[i - 1]; val w = t.words[i]
        return if (w == "back") !has("BEFORE_BACK", before) else has("BEFORE_NOUN", before) || before == "her" && w in HER
    }

    private fun match(e: Entry, i: Int, t: Words, gap: Boolean): List<Int>? {
        val w = t.words; val n = w.size; val first = e.rest[0]; var j = -1
        if (!gap) { if (i + 1 < n && w[i + 1] == first && !t.breaks[i + 1]) j = i + 1 }
        else if ('s' in e.flags) for (k in i + 2 until minOf(n, i + 2 + GAP)) {
            if (t.breaks[k] || has("GAP_STOP", w[k - 1])) break
            if (w[k] == first) { j = k; break }
        }
        if (j < 0) return null
        val idx = arrayListOf(i, j)
        for (k in 1 until e.rest.size) { val p = j + k; if (p >= n || w[p] != e.rest[k] || t.breaks[p]) return null; idx.add(p) }
        val next = w.getOrNull(idx.last() + 1)?.takeIf { !t.breaks[idx.last() + 1] }
        if (next != null && ('o' in e.flags && !has("NOT_OBJECT", next) || 'n' in e.flags && !gap && has("NOUN_START", next))) return null
        if (gap) {
            // «take part in the game», «put it on the table»: дальше идёт место, значит, это предлог
            if (e.rest.size == 1 && next != null && has("PLACE", first) && (has("NOUN_START", next) || (first == "in" || first == "on") && !has("NOT_OBJECT", next))) return null
            // «make me come up»: частица принадлежит глаголу, который ближе к ней
            for (m in i + 1 until j) if (w[m] in byForm && at(m, t)?.words?.contains(j) == true) return null
        }
        if ('a' in e.flags && next == "at") return null
        if ('t' in e.flags && next != null && !has("NOUN_START", next) && !next.endsWith("ing")) return null
        return idx
    }

    /** Глагол, который начинается словом [i]: сначала ищутся части, стоящие рядом. */
    private fun at(i: Int, t: Words): Group? {
        if (noun(t, i)) return null
        val all = byForm[t.words[i]] ?: return null
        for (gap in listOf(false, true)) for (e in all) match(e, i, t, gap)?.let { return Group(e.key, it) }
        return null
    }

    /** Глаголы по порядку: какой и номера слов, из которых он состоит. */
    fun groups(text: String): List<Group> {
        val t = words(text); val taken = HashSet<Int>(); val out = ArrayList<Group>()
        for (i in t.words.indices) if (i !in taken) at(i, t)?.let { taken += it.words; out += it }
        return out
    }

    /** Значение глагола в этой фразе: сначала подсказывает её перевод, потом слова рядом. */
    fun sense(text: String, g: Group, translation: String = ""): String {
        val options = senses[g.key].orEmpty()
        if (options.size <= 1) return options.firstOrNull()?.ru ?: ""
        val t = words(text)
        val near = words(TextPick.sentenceOf(text, g.words[0])?.second ?: text).words.toHashSet()
        val after = g.words.last() + 1
        val obj = g.words[1] > g.words[0] + 1 || (after < t.words.size && !t.breaks[after] && !has("NOT_OBJECT", t.words[after]))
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
        val BREAK = Regex("[.!?;:,—–\"“”«»()/]")
        val RU = Regex("[а-яё]+")
        val HER = setOf("hand", "hands", "head", "work", "deal")
    }
}
