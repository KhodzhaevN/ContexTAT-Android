package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.MotionEvent
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.App
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.TextPick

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
    private val dp = resources.displayMetrics.density

    init {
        textSize = size; setTextColor(WordCard.TEXT); typeface = ResourcesCompat.getFont(c, R.font.inter_regular)
        setLineSpacing(0f, 1.18f); includeFontPadding = false
    }

    fun show(text: String, have: Set<String>) {
        phrase = text
        val app = context.app; val s = SpannableString(text)
        fun paint(r: IntRange, color: Int) = s.setSpan(ForegroundColorSpan(color), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val words = TextPick.WORD.findAll(text).toList(); val verbs = HashSet<Int>()
        for (g in app.phrasals.groups(text)) {
            verbs += g.words
            if (TextPick.normalize(g.key) !in have) for (n in g.words) words.getOrNull(n)?.let { paint(it.range, WordCard.PHRASAL) }
        }
        words.forEachIndexed { n, m -> if (n !in verbs && app.hard(TextPick.clean(m.value), text, m.range.first, have)) paint(m.range, WordCard.ACCENT) }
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
}
