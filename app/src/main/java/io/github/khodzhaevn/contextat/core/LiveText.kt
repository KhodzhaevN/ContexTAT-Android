package io.github.khodzhaevn.contextat.core

/**
 * Живые субтитры: что делать с текстом, который только что прочитали с экрана. Правила — как в программе для ПК:
 * та же фраза с опечаткой распознавания — не новая; фраза, которая печатается по буквам, переводится, когда допечатается.
 */
class LiveText {
    sealed interface Step
    /** Ничего нового. */
    data object Same : Step
    /** В области нет текста. */
    data object Empty : Step
    /** Фраза ещё печатается: показать её, перевод подождёт. */
    data class Typing(val text: String) : Step
    /** Новая фраза — переводить. */
    data class Line(val text: String) : Step

    /** Фраза, которая сейчас на панели. */
    var shown = ""; private set
    private var last = ""
    private var typing = ""

    fun reset() { shown = ""; last = ""; typing = "" }

    fun read(text: String): Step {
        val prev = last; last = text; typing = ""
        if (TextPick.normalize(text).length < 2) return Empty
        if (same(text, shown)) return Same
        if (growing(prev, text)) { typing = text; return Typing(text) }
        return line(text)
    }

    /** Картинка замерла: если фраза печаталась, она допечаталась. */
    fun still(): Step { val t = typing; typing = ""; return if (t.isEmpty()) Same else line(t) }

    private fun line(text: String): Step { shown = text; return Line(text) }

    companion object {
        /** Та же фраза? Движущийся фон даёт ошибки в одной-двух буквах. */
        fun same(a: String, b: String, threshold: Double = 0.9): Boolean {
            val x = TextPick.normalize(a); val y = TextPick.normalize(b)
            if (x == y) return true
            if (x.isEmpty() || y.isEmpty() || 2.0 * minOf(x.length, y.length) / (x.length + y.length) < threshold) return false
            return ratio(x, y) >= threshold
        }

        /** Текст «печатается»: новое начинается со старого и длиннее его. */
        fun growing(old: String, new: String): Boolean {
            val a = TextPick.normalize(old); val b = TextPick.normalize(new)
            return a.isNotEmpty() && b.length > a.length && b.startsWith(a.take(maxOf(1, a.length - 2)))
        }

        /** Похожесть строк 0…1: общие куски, самый длинный первым (как SequenceMatcher в Python). */
        fun ratio(a: String, b: String): Double {
            if (a.isEmpty() && b.isEmpty()) return 1.0
            var match = 0
            val todo = ArrayDeque<IntArray>().apply { add(intArrayOf(0, a.length, 0, b.length)) }
            while (todo.isNotEmpty()) {
                val (a0, a1, b0, b1) = todo.removeLast()
                var bi = a0; var bj = b0; var size = 0
                var row = IntArray(b1 - b0 + 1)
                for (i in a0 until a1) {
                    val next = IntArray(b1 - b0 + 1)
                    for (j in b0 until b1) if (a[i] == b[j]) {
                        val k = row[j - b0] + 1; next[j - b0 + 1] = k
                        if (k > size) { bi = i - k + 1; bj = j - k + 1; size = k }
                    }
                    row = next
                }
                if (size == 0) continue
                match += size
                if (a0 < bi && b0 < bj) todo.add(intArrayOf(a0, bi, b0, bj))
                if (bi + size < a1 && bj + size < b1) todo.add(intArrayOf(bi + size, a1, bj + size, b1))
            }
            return 2.0 * match / (a.length + b.length)
        }
    }
}
