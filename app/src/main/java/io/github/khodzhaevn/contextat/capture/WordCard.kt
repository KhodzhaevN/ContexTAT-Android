package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.Phrasals
import io.github.khodzhaevn.contextat.data.POS_RU
import io.github.khodzhaevn.contextat.data.TranslateException
import io.github.khodzhaevn.contextat.data.WordInfo
import kotlinx.coroutines.CancellationException

/** Карточка слова поверх экрана: значение здесь, другие значения, фраза с переводом, «В словарь». */
@SuppressLint("ViewConstructor")
class WordCard(c: Context, private val word: String, private val onClose: () -> Unit) : LinearLayout(c) {
    private val dp = resources.displayMetrics.density
    private fun Int.px() = (this * dp).toInt()
    private val regular = ResourcesCompat.getFont(c, R.font.inter_regular)
    private val medium = ResourcesCompat.getFont(c, R.font.inter_medium)
    private val semi = ResourcesCompat.getFont(c, R.font.inter_semibold)

    private val title: TextView; private val ipa: TextView; private val main: TextView; private val more: TextView
    private val phrase: TextView; private val phraseTr: TextView; private val save: TextView; private val only: TextView; private val known: TextView
    private var info: WordInfo? = null
    private var verb: Phrasals.Found? = null

    init {
        orientation = VERTICAL; isClickable = true; elevation = 16 * dp
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = 20 * dp; setStroke(1.px().coerceAtLeast(1), BORDER) }
        val body = LinearLayout(c).apply { orientation = VERTICAL; setPadding(20.px(), 16.px(), 20.px(), 8.px()) }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        title = text(22f, semi, TEXT).apply { text = word }
        ipa = text(14f, regular, DIM).apply { setPadding(8.px(), 0, 0, 0) }
        head.addView(title); head.addView(ipa, LayoutParams(0, WRAP, 1f))
        head.addView(button("Слушать", MUTED, 0) { context.app.speaker.say(verb?.phrasal ?: word) })
        body.addView(head)
        main = text(19f, medium, ACCENT).apply { setPadding(0, 6.px(), 0, 0) }; body.addView(main)
        more = text(14f, regular, MUTED).apply { setPadding(0, 4.px(), 0, 0); visibility = View.GONE }; body.addView(more)
        phrase = text(15f, regular, TEXT).apply { setPadding(0, 14.px(), 0, 0); setLineSpacing(0f, 1.15f); visibility = View.GONE }; body.addView(phrase)
        phraseTr = text(15f, regular, MUTED).apply { setPadding(0, 4.px(), 0, 0); setLineSpacing(0f, 1.15f); visibility = View.GONE }; body.addView(phraseTr)
        val scroll = object : ScrollView(c) {
            // (на низком экране, в альбомной игре, карточка не выше 45 % экрана, остальное прокручивается)
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec((resources.displayMetrics.heightPixels * 0.45f).toInt(), MeasureSpec.AT_MOST))
        }.apply { isVerticalScrollBarEnabled = false; addView(body) }
        addView(scroll)
        val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(12.px(), 4.px(), 12.px(), 12.px()) }
        save = button("В словарь", 0xFF0E1622.toInt(), ACCENT) { store(true) }
        only = button("", MUTED, 0) { store(false) }.apply { visibility = View.GONE }
        known = button("Уже знаю", MUTED, 0) { info?.let { i -> context.app.store.markKnown(verb?.phrasal ?: i.base.ifEmpty { i.word }) }; known().text = "Больше не отмечу" }
        row.addView(save); row.addView(only); row.addView(known)
        row.addView(View(c), LayoutParams(0, 1, 1f))
        row.addView(button("Закрыть", MUTED, 0) { onClose() })
        addView(row)
        ready(false); main.text = "Перевожу…"; main.setTextColor(DIM)
    }

    private fun known() = known

    private fun text(size: Float, face: Typeface?, color: Int) = TextView(context).apply { textSize = size; typeface = face; setTextColor(color); includeFontPadding = false }
    private fun button(label: String, color: Int, fill: Int, click: () -> Unit) = text(14f, semi, color).apply {
        text = label; gravity = Gravity.CENTER; minHeight = 44.px(); setPadding(12.px(), 0, 12.px(), 0)
        val shape = GradientDrawable().apply { setColor(fill); cornerRadius = 12 * dp }
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), if (fill != 0) shape else null, GradientDrawable().apply { setColor(-1); cornerRadius = 12 * dp })
        setOnClickListener { click() }
    }
    private fun ready(on: Boolean) { for (b in listOf(save, known)) { b.isEnabled = on; b.alpha = if (on) 1f else 0.45f } }

    suspend fun load(sentence: String) {
        val app = context.app
        if (sentence.length > word.length + 2) { phrase.visibility = View.VISIBLE; phrase.text = bold(sentence, word) }
        // смысл фразового глагола известен сразу, без сети; когда придёт перевод фразы — уточнится
        verb = app.phrasals.explain(word, sentence)?.also { showVerb(it) }
        if (app.prefs.autoSpeak) app.speaker.say(verb?.phrasal ?: word)
        val i = try { app.translator.word(word, sentence) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (verb == null) { main.setTextColor(WARN); main.textSize = 15f; main.text = if (e is TranslateException) e.message else "Не получилось перевести" }; return }
        info = i
        ipa.text = i.ipa
        if (i.contextTr.isNotEmpty()) { phraseTr.visibility = View.VISIBLE; phraseTr.text = if (i.hit.isNotEmpty()) i.contextTr else i.contextTr }
        verb = app.phrasals.explain(word, sentence, i.contextTr)
        val v = verb
        if (v != null) showVerb(v) else {
            main.setTextColor(ACCENT); main.text = i.best.ifEmpty { "Перевод не нашёлся" }
            val rest = i.entries.joinToString("\n") { e -> (POS_RU[e.pos] ?: e.pos) + " " + e.terms.filter { it != i.best }.take(5).joinToString(", ") }.lines().filter { it.contains(' ') && !it.endsWith(" ") }
            val lv = app.level(i.base.ifEmpty { i.word })
            val lines = listOfNotNull(if (i.base.isNotEmpty()) "от ${i.base}" + (if (lv.isNotEmpty()) " · $lv" else "") else lv.ifEmpty { null }) + rest.take(3) +
                listOfNotNull(if (i.offline) "перевод без интернета, без других значений" else null)
            more.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE; more.text = lines.joinToString("\n")
        }
        ready(true)
        if (app.store.has(v?.phrasal ?: i.base.ifEmpty { i.word })) saved("Уже в словаре") else if (app.prefs.autoSave) store(true)
    }

    private fun showVerb(v: Phrasals.Found) {
        title.text = v.phrasal; main.setTextColor(PHRASAL); main.text = v.meaning
        more.visibility = View.VISIBLE
        more.text = listOfNotNull("фразовый глагол" + if (v.here != v.phrasal) ", здесь «${v.here}»" else "", if (v.others.isNotEmpty()) "ещё бывает: " + v.others.joinToString(", ") else null).joinToString("\n")
        save.text = "В словарь: ${v.phrasal}"
        only.visibility = View.VISIBLE; only.text = "Только «$word»"
    }

    private fun store(whole: Boolean) {
        val i = info ?: return
        val new = context.app.save(i, if (whole) verb else null, "Телефон")
        saved(if (new) "В словаре ✓" else "Уже в словаре")
    }
    private fun saved(label: String) {
        save.text = label; save.isEnabled = false; save.setTextColor(GOOD); save.background = null; only.visibility = View.GONE
    }

    private fun bold(s: String, w: String): CharSequence {
        val i = s.indexOf(w, ignoreCase = true); if (i < 0) return s
        return SpannableString(s).apply { setSpan(StyleSpan(Typeface.BOLD), i, i + w.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(ACCENT), i, i + w.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    companion object {
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val CARD = 0xFF171A21.toInt(); const val BORDER = 0xFF2A2F3A.toInt(); const val TEXT = 0xFFE6E8EC.toInt(); const val MUTED = 0xFFA3AAB7.toInt()
        const val DIM = 0xFF7F8796.toInt(); const val ACCENT = 0xFF7CB7F0.toInt(); const val GOOD = 0xFF6CC9A1.toInt(); const val WARN = 0xFFE3B76B.toInt(); const val PHRASAL = 0xFFC89CF4.toInt()
    }
}
