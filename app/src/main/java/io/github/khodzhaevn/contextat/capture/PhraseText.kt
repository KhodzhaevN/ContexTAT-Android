package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.view.MotionEvent
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.App
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.TextPick
import kotlin.math.ceil

/**
 * Слово стоит подсветить: сложнее уровня человека и ещё не в словаре.
 * Имена и опечатки распознавания — с большой буквы внутри фразы или без известного уровня — не в счёт.
 */
fun App.hard(word: String, text: String, offset: Int, have: Set<String>): Boolean {
    if (word.length < 4) return false
    val lv = level(word)
    if (App.LEVELS.indexOf(lv) <= App.LEVELS.indexOf(prefs.level) || lv == "C2") return false
    if (word[0].isUpperCase() && offset > 0 && text.substring(0, offset).trimEnd().let { it.isNotEmpty() && it.last() !in ".!?…" }) return false
    return TextPick.normalize(word) !in have
}

/** Английская фраза, в которой можно коснуться любого слова. Сложные слова — голубые, фразовые глаголы — сиреневые. */
@SuppressLint("ViewConstructor")
class PhraseText(c: Context, size: Float, private val onWord: (word: String, sentence: String) -> Unit) : TextView(c) {
    private var phrase = ""
    private var marks: SpannableString? = null
    /** Слова, над которыми стоит подсказка: незнакомые, до [HINTS] в фразе. */
    var unknown: List<String> = emptyList(); private set
    private val dp = resources.displayMetrics.density

    init {
        textSize = size; setTextColor(WordCard.TEXT); typeface = ResourcesCompat.getFont(c, R.font.inter_regular)
        setLineSpacing(0f, 1.18f); includeFontPadding = false
    }

    /** [hints] — перевод отдельных слов (маленькими буквами) для подсказок; null — подсказки выключены. */
    fun show(text: String, have: Set<String>, hints: Map<String, String>? = null, translation: String = "") {
        phrase = text
        val app = context.app; val s = SpannableString(text)
        fun paint(r: IntRange, color: Int) = s.setSpan(ForegroundColorSpan(color), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        fun over(r: IntRange, tip: String, color: Int) { if (tip.isNotEmpty()) s.setSpan(Hint(tip, color, dp), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        val words = TextPick.WORD.findAll(text).toList(); val verbs = HashSet<Int>(); val hard = LinkedHashSet<String>()
        for (g in app.phrasals.groups(text)) {
            verbs += g.words
            if (TextPick.normalize(g.key) !in have) {
                for (n in g.words) words.getOrNull(n)?.let { paint(it.range, WordCard.PHRASAL) }
                if (hints != null) words.getOrNull(g.words[0])?.let { over(it.range, app.phrasals.sense(text, g, translation).substringBefore(','), WordCard.PHRASAL) }
            }
        }
        words.forEachIndexed { n, m -> val w = TextPick.clean(m.value)
            if (n !in verbs && app.hard(w, text, m.range.first, have)) { paint(m.range, WordCard.ACCENT); if (hard.size < HINTS) hard += w.lowercase(); hints?.get(w.lowercase())?.let { over(m.range, it, WordCard.ACCENT) } } }
        unknown = hard.toList()
        marks = s; this.text = s
    }

    fun clearChoice() { marks?.let { text = it } }

    private fun wordAt(x: Float, y: Float): MatchResult? {
        val l = layout ?: return null
        val line = l.getLineForVertical((y - totalPaddingTop).toInt())
        val lx = x - totalPaddingLeft
        if (lx > l.getLineRight(line) + 14 * dp || lx < l.getLineLeft(line) - 14 * dp) return null        // пустое место рядом со строкой
        val at = l.getOffsetForHorizontal(line, lx)
        // касание рядом со словом — тоже касание слова
        return TextPick.WORD.findAll(phrase).minByOrNull { m -> if (at in m.range) 0 else minOf(kotlin.math.abs(at - m.range.first), kotlin.math.abs(at - m.range.last - 1)) }
            ?.takeIf { at >= it.range.first - 1 && at <= it.range.last + 2 }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) return wordAt(e.x, e.y) != null     // мимо слова — касание достаётся панели
        if (e.actionMasked == MotionEvent.ACTION_UP) wordAt(e.x, e.y)?.let { m ->
            marks?.let { s -> text = SpannableString(s).apply { setSpan(BackgroundColorSpan(0x557CB7F0), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } }
            onWord(TextPick.clean(m.value), TextPick.sentenceAround(phrase, m.range.first))
        }
        return true
    }

    companion object { const val HINTS = 6 }
}

/** Слово с маленьким переводом над ним. Строка без подсказок остаётся обычной высоты. */
private class Hint(tip: String, private val color: Int, private val dp: Float) : ReplacementSpan() {
    private val tip = tip.trim().let { if (it.length > 22) it.take(21) + "…" else it }
    private fun small(p: Paint) = Paint(p).apply { textSize = p.textSize * 0.66f }

    override fun getSize(p: Paint, t: CharSequence, a: Int, b: Int, fm: Paint.FontMetricsInt?): Int {
        val s = small(p)
        if (fm != null) { p.getFontMetricsInt(fm); val h = s.fontMetricsInt.let { it.descent - it.ascent }; fm.ascent -= h; fm.top = fm.ascent }
        return ceil(maxOf(p.measureText(t, a, b), s.measureText(tip) + 4 * dp)).toInt()
    }
    override fun draw(c: Canvas, t: CharSequence, a: Int, b: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val s = small(p); val word = p.measureText(t, a, b); val wide = maxOf(word, s.measureText(tip) + 4 * dp)
        p.color = color; c.drawText(t, a, b, x + (wide - word) / 2, y.toFloat(), p)
        s.color = color and 0xFFFFFF or (0xC8 shl 24)
        c.drawText(tip, x + (wide - s.measureText(tip)) / 2, y + p.fontMetrics.ascent - s.fontMetrics.descent + dp, s)
    }
}
