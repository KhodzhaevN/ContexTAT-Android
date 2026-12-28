package io.github.khodzhaevn.contextat.core

/**
 * Живые субтитры: что делать с текстом, который только что прочитали с экрана.
 *
 * Одному чтению верить нельзя: на движущемся фоне распознавание то теряет буквы, то находит слова там, где их нет.
 * Поэтому новая фраза показывается, когда её прочитали дважды — или картинка замерла. Фраза, которая печатается по
 * буквам, ждёт, пока допечатается. Если показанную фразу раз за разом читают иначе, побеждает частый вариант — но не
 * тот, что прочитан хуже. А если от неё вдруг остался кусок, это скорее потерянная строка, чем новая фраза.
 */
class LiveText {
    /** Прочитанное: текст и уверенность распознавания, 0…1. */
    data class Read(val text: String, val sure: Float = 1f)

    sealed interface Step
    /** Показывать нечего нового. */
    data object Same : Step
    /** В области нет текста. */
    data object Empty : Step
    /** Фраза ещё печатается: показать её, перевод подождёт. */
    data class Typing(val text: String) : Step
    /** Новая фраза — переводить. */
    data class Line(val text: String) : Step
    /** Та же фраза, но прочитана точнее: перевести заново, в истории заменить. */
    data class Fixed(val text: String) : Step

    /** Фраза, которая сейчас на панели. */
    var shown = ""; private set
    /** Последнее чтение подтвердило показанную фразу. Иначе — кадр был пустой или новую фразу ещё не проверили. */
    val steady get() = last != null && recent.isEmpty() && shown.isNotEmpty()
    private val recent = ArrayDeque<Read>()             // чего ещё не показали: последние три чтения
    private val votes = HashMap<String, Int>()
    private var last: Read? = null
    private var empties = 0
    private var fixes = 0
    private var parts = 0
    private var sure = 0f                               // насколько хорошо прочитана показанная фраза

    fun reset() { shown = ""; recent.clear(); votes.clear(); last = null; empties = 0; fixes = 0; parts = 0 }

    fun read(r: Read): Step {
        if (TextPick.normalize(r.text).length < 2) {
            last = null
            // один пустой кадр бывает посреди фразы
            return if (++empties >= 2) { recent.clear(); Empty } else Same
        }
        empties = 0; last = r
        if (same(r.text, shown)) { recent.clear(); parts = 0; return vote(r) }
        val part = part(shown, r.text); if (!part) parts = 0
        val prev = recent.lastOrNull()
        val typing = growing(prev?.text ?: shown, r.text)
        val twin = if (typing) null else recent.lastOrNull { same(it.text, r.text) }
        if (twin != null && !(part && ++parts < 4)) return accept(if (r.sure > twin.sure + 0.03f || r.sure >= twin.sure - 0.03f && r.text.length > twin.text.length) r else twin)
        if (part && parts == 0) parts = 1
        recent.add(r); if (recent.size > 3) recent.removeFirst()
        return if (typing) Typing(r.text) else Same
    }

    /** Картинка замерла: последнее чтение окончательное. */
    fun still(): Step {
        val r = last; last = null
        if (empties == 1) { empties = 2; recent.clear(); return Empty }          // надпись ушла, и картинка замерла
        recent.lastOrNull()?.let { return accept(it) }
        // показали чуть раньше, чем допечаталось последнее слово
        if (r != null && growing(shown, r.text)) return fix(r)
        return Same
    }

    private fun accept(r: Read): Step {
        shown = r.text; sure = r.sure; recent.clear(); votes.clear(); votes[TextPick.normalize(r.text)] = 1; fixes = 0; parts = 0
        return Line(r.text)
    }
    private fun fix(r: Read): Step { shown = r.text; sure = r.sure; fixes++; return Fixed(r.text) }
    private fun vote(r: Read): Step {
        val key = TextPick.normalize(r.text); val mine = TextPick.normalize(shown)
        val n = (votes[key] ?: 0) + 1; votes[key] = n
        val better = r.sure > sure + 0.03f
        return if (key != mine && fixes < 3 && r.sure > sure - 0.01f && n >= (if (better) 2 else 3) && (better || n > (votes[mine] ?: 0))) fix(r) else Same
    }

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

        /** От фразы остался кусок: строку или пару слов распознавание потеряло. */
        fun part(whole: String, piece: String): Boolean {
            val a = TextPick.normalize(whole); val b = TextPick.normalize(piece)
            if (b.length < 8 || b.length >= a.length || b.length < a.length * 0.35) return false
            return ratio(a, b) * (a.length + b.length) / 2 >= b.length * 0.92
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
