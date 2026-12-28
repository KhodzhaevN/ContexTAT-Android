package io.github.khodzhaevn.contextat.core

/** Строка, найденная в области субтитров. */
data class LiveLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val sure: Float = 1f) {
    val height get() = bottom - top
}

/** Строки распознавания → фраза субтитров: без мусора с фона и без разрывов посреди предложения. */
object LiveLines {
    private val LETTER = Regex("[A-Za-z]")
    private val ENDS = Regex("[.!?…:][\"”’»)]*$")
    private val DASH = Regex("^[-–—]\\s*\\S")

    /** [known] — есть ли такое слово в английском словаре. */
    fun join(lines: List<LiveLine>, known: (String) -> Boolean): LiveText.Read {
        val good = lines.filter { plausible(it, known) }
        if (good.isEmpty()) return LiveText.Read("", 0f)
        // главный размер — у самой длинной строки; мелкие надписи и огромные буквы рядом — не субтитры
        val main = good.maxBy { it.text.count(Char::isLetter) }.height.coerceAtLeast(1)
        val rows = ArrayList<ArrayList<LiveLine>>()
        for (l in good.filter { it.height in (main * 0.5f).toInt()..(main * 2.2f).toInt() }.sortedBy { it.top }) {
            // куски одной строки распознавание иногда отдаёт по отдельности
            val row = rows.lastOrNull()?.takeIf { r -> val t = r.minOf { it.top }; val b = r.maxOf { it.bottom }; minOf(b, l.bottom) - maxOf(t, l.top) > 0.5f * minOf(b - t, l.height) }
            if (row != null) row += l else rows += arrayListOf(l)
        }
        block(rows)
        val sb = StringBuilder()
        for (row in rows) {
            val t = row.sortedBy { it.left }.joinToString(" ") { it.text.trim() }
            when {
                sb.isEmpty() -> {}
                // перенос слова: «wan-» + «der»
                sb.length > 1 && sb.last() == '-' && sb[sb.length - 2].isLetter() && t.first().isLowerCase() -> sb.setLength(sb.length - 1)
                // новое предложение или реплика другого героя — с новой строки, иначе предложение продолжается: так перевод точнее
                DASH.containsMatchIn(t) || ENDS.containsMatchIn(sb) && !t.first().isLowerCase() -> sb.append('\n')
                else -> sb.append(' ')
            }
            sb.append(t)
        }
        // чтение без обрывков вроде «t» и «wai» — лучше, даже если распознавание уверено в обоих
        val left = rows.flatten(); val n = left.sumOf { it.text.length }.coerceAtLeast(1)
        val words = TextPick.WORD.findAll(sb).map { it.value }.toList(); val real = words.count { known(TextPick.clean(it)) }
        return LiveText.Read(sb.toString(), left.sumOf { it.sure.toDouble() * it.text.length }.toFloat() / n * (0.5f + 0.5f * real / words.size.coerceAtLeast(1)))
    }

    /** Субтитры стоят одним блоком. Короткая надпись поодаль — вывеска или номер на фоне. */
    private fun block(rows: ArrayList<ArrayList<LiveLine>>) {
        fun letters(l: List<LiveLine>) = l.sumOf { it.text.count(Char::isLetter) }
        fun stray(part: List<LiveLine>, main: Int) = letters(part) * 5 < main * 2 && part.sumOf { TextPick.WORD.findAll(it.text).count() } <= 2
        val main = rows.maxOf(::letters)
        for (row in rows) {
            row.sortBy { it.left }
            val groups = ArrayList<ArrayList<LiveLine>>()
            for (l in row) { val g = groups.lastOrNull(); if (g != null && l.left - g.maxOf { it.right } < 1.5f * maxOf(l.height, g.last().height)) g += l else groups += arrayListOf(l) }
            if (groups.size > 1) for (g in groups) if (stray(g, main)) row.removeAll(g.toSet())
        }
        rows.removeAll { it.isEmpty() }
        val big = rows.maxByOrNull(::letters) ?: return
        val at = rows.indexOf(big); val keep = BooleanArray(rows.size).also { it[at] = true }
        fun near(a: List<LiveLine>, b: List<LiveLine>) = b.minOf { it.top } - a.maxOf { it.bottom } < 0.9f * maxOf(a.maxOf { it.height }, b.maxOf { it.height })
        for (i in at - 1 downTo 0) keep[i] = keep[i + 1] && near(rows[i], rows[i + 1]) || !stray(rows[i], main)
        for (i in at + 1 until rows.size) keep[i] = keep[i - 1] && near(rows[i - 1], rows[i]) || !stray(rows[i], main)
        for (i in rows.indices.reversed()) if (!keep[i]) rows.removeAt(i)
    }

    /** Похоже на английский текст, а не на узор фона, принятый за буквы. */
    fun plausible(l: LiveLine, known: (String) -> Boolean): Boolean {
        if (l.sure < 0.35f || !LETTER.containsMatchIn(l.text)) return false
        val words = TextPick.WORD.findAll(l.text).map { it.value }.toList(); if (words.isEmpty()) return false
        val real = words.count { known(TextPick.clean(it)) }
        return real * 2 >= words.size || l.sure >= 0.85f && words.any { it.length > 2 }      // имена и придуманные слова — если прочитаны уверенно
    }
}
