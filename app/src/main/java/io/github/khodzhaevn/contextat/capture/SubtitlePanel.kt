package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.R
import kotlin.math.hypot

/**
 * Панель живых субтитров: фраза, под ней перевод. Сверху — ручка: за неё (и за любое место, кроме слов) панель тянут.
 * Касание показывает кнопки на несколько секунд. Нет текста на экране — от панели остаётся одна ручка.
 * В настройке ([editing]) вместо обычных кнопок — размер, фон, ширина и «Готово».
 */
@SuppressLint("ViewConstructor")
class SubtitlePanel(c: Context, private val on: Actions) : LinearLayout(c) {
    interface Actions {
        fun word(word: String, sentence: String)
        fun pause(); fun speak(); fun hints(); fun train(); fun history(); fun setup(); fun stop()
        fun font(step: Int); fun back(); fun find(); fun done()
        /** Панель тянут: сдвиг от места, где её взяли. */
        fun drag(dx: Int, dy: Int, done: Boolean)
        /** Тянут за правый край: меняется ширина. */
        fun widen(dx: Int, done: Boolean)
        /** Содержимое изменилось, нужна другая высота. [now] — сразу; иначе панель может подождать и не дёргаться. */
        fun resized(now: Boolean)
    }

    private val dp = resources.displayMetrics.density
    private fun Int.px() = (this * dp).toInt()
    private val shape = GradientDrawable().apply { cornerRadius = 18 * dp }
    private val pill = GradientDrawable().apply { cornerRadius = 3 * dp }
    private val phrase: PhraseText; private val translation: TextView; private val note: TextView; private val action: TextView
    private val handle: FrameLayout; private val body: LinearLayout; private val scroll: ScrollView; private val row: LinearLayout; private val tools: LinearLayout
    private val quiz: LinearLayout; private val quizText: TextView; private val quizShow: TextView; private val quizAgain: TextView; private val quizGood: TextView
    private val buttons = HashMap<Int, ImageView>()

    private var text = ""; private var have: Set<String> = emptySet(); private var tips: Map<String, String> = emptyMap()
    private var tr = ""; private var waiting = false; private var opened = false
    private var message = ""; private var good = false
    private var paused = false; private var train = false; private var smart = false
    private var awake = false
    var resting = false; private set
    var editing = false; private set

    init {
        orientation = VERTICAL; background = shape
        handle = FrameLayout(c).apply { addView(View(c).apply { background = pill }, FrameLayout.LayoutParams(40.px(), 5.px(), Gravity.CENTER)) }
        addView(handle, LayoutParams(LayoutParams.MATCH_PARENT, 17.px()))
        body = LinearLayout(c).apply { orientation = VERTICAL; gravity = Gravity.CENTER; setPadding(16.px(), 0, 16.px(), 11.px()); isSoundEffectsEnabled = false; setOnClickListener { tap() } }
        phrase = PhraseText(c, 16f) { w, s -> on.word(w, s) }.apply { gravity = Gravity.CENTER_HORIZONTAL }
        translation = label(17f, R.font.inter_medium, WordCard.TEXT).apply { setPadding(0, 5.px(), 0, 0); gravity = Gravity.CENTER_HORIZONTAL }
        note = label(14f, R.font.inter_regular, WordCard.WARN).apply { gravity = Gravity.CENTER_HORIZONTAL }
        action = press("", WordCard.ACCENT, true) {}
        val full = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        for (v in listOf(phrase, translation, note)) body.addView(v, full)
        body.addView(action, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = 8.px() })
        scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(body) }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 1f))

        quiz = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(12.px(), 0, 4.px(), 0); background = GradientDrawable().apply { setColor(0xFF1E2A3A.toInt()); cornerRadius = 12 * dp } }
        quizText = label(14f, R.font.inter_medium, WordCard.TEXT); quiz.addView(quizText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        quizShow = press("Показать", WordCard.ACCENT, false) { reveal() }; quizAgain = press("Забыл", WordCard.MUTED, false) { answered(1) }; quizGood = press("Помню", WordCard.GOOD, false) { answered(3) }
        for (b in listOf(quizShow, quizAgain, quizGood)) quiz.addView(b)
        addView(quiz, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(10.px(), 0, 10.px(), 10.px()) })

        row = LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(4.px(), 0, 4.px(), 4.px()) }
        icon(row, R.drawable.ic_pause, "Пауза") { on.pause() }
        icon(row, R.drawable.ic_speak, "Прослушать фразу") { on.speak() }
        icon(row, R.drawable.ic_hints, "Подсказки над незнакомыми словами") { on.hints() }
        icon(row, R.drawable.ic_eye, "Скрывать перевод") { on.train() }
        icon(row, R.drawable.ic_history, "Прошлые фразы") { on.history() }
        icon(row, R.drawable.ic_zone, "Место текста и перевода") { on.setup() }
        icon(row, R.drawable.ic_close, "Выключить субтитры") { on.stop() }
        addView(row)

        tools = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(6.px(), 0, 8.px(), 8.px()) }
        icon(tools, R.drawable.ic_font_less, "Мельче") { on.font(-1) }
        icon(tools, R.drawable.ic_font_more, "Крупнее") { on.font(1) }
        icon(tools, R.drawable.ic_back, "Прозрачность фона") { on.back() }
        icon(tools, R.drawable.ic_find, "Найти субтитры на экране") { on.find() }
        icon(tools, R.drawable.ic_resize, "Ширина: потяните в сторону") {}.setOnTouchListener(Widen())
        for (i in 0 until tools.childCount) tools.getChildAt(i).layoutParams.width = 40.px()
        tools.addView(View(c), LayoutParams(0, 1, 1f)); tools.addView(press("Готово", 0xFF0E1622.toInt(), true) { on.done() })
        addView(tools)
        refresh()
    }

    private fun label(size: Float, font: Int, color: Int) = TextView(context).apply { textSize = size; typeface = ResourcesCompat.getFont(context, font); setTextColor(color); setLineSpacing(0f, 1.15f); includeFontPadding = false }
    private fun press(t: String, color: Int, filled: Boolean, click: () -> Unit) = label(14f, R.font.inter_semibold, if (filled) 0xFF0E1622.toInt() else color).apply {
        this.text = t; gravity = Gravity.CENTER; minHeight = 42.px(); setPadding(if (filled) 18.px() else 12.px(), 0, if (filled) 18.px() else 12.px(), 0)
        val mask = GradientDrawable().apply { setColor(-1); cornerRadius = 12 * dp }
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), if (filled) GradientDrawable().apply { setColor(WordCard.ACCENT); cornerRadius = 12 * dp } else null, mask)
        setOnClickListener { click() }
    }
    private fun icon(to: LinearLayout, res: Int, name: String, click: () -> Unit) = ImageView(context).apply {
        setImageResource(res); setColorFilter(WordCard.MUTED); contentDescription = name; scaleType = ImageView.ScaleType.CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) })
        setOnClickListener { wake(); click() }
        to.addView(this, LayoutParams(42.px(), 42.px())); buttons[res] = this
    }

    // ------------------------------------------------------------------ что показано

    /** Новая фраза; [translation] пустой — перевод ещё в пути. */
    fun phrase(text: String, have: Set<String>, translation: String, typing: Boolean = false) {
        this.text = text; this.have = have; tips = emptyMap(); tr = translation; waiting = translation.isEmpty() && !typing; opened = false
        resting = false; scroll.scrollTo(0, 0); refresh()
    }
    fun translation(t: String) { tr = t; waiting = false; refresh() }
    fun hints(m: Map<String, String>) { tips = m; refresh() }
    /** Какие слова ждут подсказки. */
    val unknown: List<String> get() = phrase.unknown
    /** Слово сохранили: подсветка меняется, остальное на месте. */
    fun known(have: Set<String>) { if (have != this.have) { this.have = have; refresh() } }

    /** Сообщение под переводом; [good] — просто подсказка, не беда. Кнопка [label] — что с этим сделать. */
    fun message(t: String, good: Boolean = false, label: String = "", click: () -> Unit = {}) {
        if (t == message && label == action.text.toString()) return
        message = t; this.good = good; action.text = label; action.setOnClickListener { click() }; if (t.isNotEmpty()) resting = false
        refresh()
    }
    /** Новая фраза на экране: беда прошла, а подсказка пусть повисит. */
    fun calm() { if (!good) message("") }
    val hasMessage get() = message.isNotEmpty()
    /** Текста на экране нет: панель сжимается до ручки и ничего не закрывает. */
    fun rest() { if (!resting && !awake && !editing && !paused && message.isEmpty() && quiz.visibility != View.VISIBLE) { resting = true; refresh() } }
    fun wakeUp() { if (resting) { resting = false; refresh() } }

    fun modes(paused: Boolean, train: Boolean, smart: Boolean) {
        this.paused = paused; this.train = train; this.smart = smart; opened = false
        fun mark(res: Int, on: Boolean) = buttons[res]?.setColorFilter(if (on) WordCard.ACCENT else WordCard.MUTED)
        buttons[R.drawable.ic_pause]?.apply { setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause); contentDescription = if (paused) "Продолжить" else "Пауза" }
        buttons[R.drawable.ic_eye]?.setImageResource(if (train) R.drawable.ic_eye_off else R.drawable.ic_eye)
        mark(R.drawable.ic_pause, paused); mark(R.drawable.ic_eye, train); mark(R.drawable.ic_hints, smart)
        refresh()
    }
    fun look(size: Int, back: Int) {
        phrase.textSize = size - 1f; translation.textSize = size.toFloat(); note.textSize = (size - 3f).coerceIn(13f, 17f)
        shape.setColor(intArrayOf(0xEE, 0xB4, 0x66, 0x00)[back.coerceIn(0, 3)] shl 24 or 0x12151B); shape.setStroke(if (back == 3) 0 else 1.px().coerceAtLeast(1), 0x40A3AAB7)
        // на прозрачном фоне буквы держит тень
        for (v in listOf<TextView>(phrase, translation, note)) if (back >= 2) v.setShadowLayer(4 * dp, 0f, 0f, 0xFF000000.toInt()) else v.setShadowLayer(0f, 0f, 0f, 0)
        refresh()
    }
    fun edit(on: Boolean) { editing = on; closeQuiz(); if (on) resting = false else wake(); refresh() }

    private fun refresh() {
        val hide = (train || smart) && !opened && tr.isNotEmpty()
        fun show(v: View, yes: Boolean) { v.visibility = if (yes) View.VISIBLE else View.GONE }
        show(scroll, !resting)
        // свёрнутая панель — одна ручка: повыше, чтобы попасть пальцем
        val tall = if (resting) 32.px() else 17.px(); if (handle.layoutParams.height != tall) { handle.layoutParams.height = tall; handle.requestLayout() }
        show(phrase, text.isNotEmpty()); if (text.isNotEmpty()) phrase.show(text, have, if (smart) tips else null, tr)
        show(translation, text.isNotEmpty() && (tr.isNotEmpty() || waiting))
        translation.text = if (tr.isEmpty()) "…" else if (hide) "Нажмите, чтобы увидеть перевод" else tr
        translation.setTextColor(if (tr.isEmpty() || hide) WordCard.DIM else WordCard.TEXT)
        val say = when { editing -> "Рамка — откуда читать: тяните за края или начертите новую. Эту панель поставьте, куда удобно."
            message.isNotEmpty() -> message; text.isEmpty() -> "Жду английский текст в рамке"; else -> "" }
        note.text = say; note.setTextColor(if (message.isNotEmpty() && !good && !editing) WordCard.WARN else WordCard.MUTED); show(note, say.isNotEmpty())
        note.setPadding(0, if (text.isEmpty()) 0 else 8.px(), 0, 0)
        show(action, !editing && message.isNotEmpty() && action.text.isNotEmpty())
        show(tools, editing); show(row, !editing && !resting && (awake || paused || text.isEmpty()))
        pill.setColor(if (paused || message.isNotEmpty() && !good) WordCard.WARN else 0x99A3AAB7.toInt())
        on.resized(awake || editing || resting || paused)
    }

    // ------------------------------------------------------------------ вопрос по слову

    private var card: InGameQuestion? = null
    class InGameQuestion(val term: String, val translation: String, val answer: (Int) -> Unit)
    private val forget = Runnable { closeQuiz() }

    init { quiz.visibility = View.GONE }
    fun ask(q: InGameQuestion, seconds: Int) {
        card = q; quizText.text = "Помните «${q.term}»?"; quizShow.visibility = View.VISIBLE; quizAgain.visibility = View.GONE; quizGood.visibility = View.GONE
        quiz.visibility = View.VISIBLE; removeCallbacks(forget); postDelayed(forget, seconds * 1000L); on.resized(true)
    }
    val asking get() = card != null
    private fun reveal() {
        val q = card ?: return
        quizText.text = "${q.term} — ${q.translation.substringBefore(';').trim().take(60)}"; quizShow.visibility = View.GONE; quizAgain.visibility = View.VISIBLE; quizGood.visibility = View.VISIBLE
        removeCallbacks(forget); postDelayed(forget, 20_000); on.resized(true)
    }
    private fun answered(rating: Int) { card?.answer?.invoke(rating); closeQuiz() }
    private fun closeQuiz() { card = null; removeCallbacks(forget); if (quiz.visibility != View.GONE) { quiz.visibility = View.GONE; on.resized(true) } }

    // ------------------------------------------------------------------ касания

    private val sleep = Runnable { awake = false; refresh(); on.resized(true) }
    /** Показать кнопки на несколько секунд. */
    fun wake() { removeCallbacks(sleep); postDelayed(sleep, 6000); if (!awake || resting) { awake = true; resting = false; refresh() } }
    fun clearChoice() = phrase.clearChoice()

    private var downX = 0f; private var downY = 0f; private var moved = false; private var held = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private val hold = Runnable { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); on.setup() }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; moved = false; held = false; if (!editing) postDelayed(hold, 550) }
            MotionEvent.ACTION_MOVE -> if (hypot(e.rawX - downX, e.rawY - downY) > slop) removeCallbacks(hold)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(hold)
        }
        // после долгого нажатия палец может ещё лежать на слове или кнопке: они сработать не должны
        if (held) { if (e.actionMasked != MotionEvent.ACTION_CANCEL) { val x = MotionEvent.obtain(e); x.action = MotionEvent.ACTION_CANCEL; super.dispatchTouchEvent(x); x.recycle() }; return true }
        return super.dispatchTouchEvent(e)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_MOVE || hypot(e.rawX - downX, e.rawY - downY) <= slop) return false
        // длинную фразу прокручивают; саму панель тогда тянут за ручку
        val long = scroll.visibility == View.VISIBLE && (scroll.canScrollVertically(1) || scroll.canScrollVertically(-1))
        if (long && downInside(scroll, e)) return false
        if (editing && downInside(tools, e)) return false             // ширину тянут за её кнопку
        moved = true; return true
    }
    private val at = IntArray(2)
    private fun downInside(v: View, e: MotionEvent): Boolean { if (v.visibility != View.VISIBLE) return false; getLocationOnScreen(at); val y = downY - at[1]; return y >= v.top && y <= v.bottom }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dx = (e.rawX - downX).toInt(); val dy = (e.rawY - downY).toInt()
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> { if (!moved && hypot(dx.toFloat(), dy.toFloat()) > slop) moved = true; if (moved) on.drag(dx, dy, false) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (moved) on.drag(dx, dy, true) else if (e.actionMasked == MotionEvent.ACTION_UP) tap(); moved = false }
        }
        return true
    }

    private fun tap() {
        // спрятанный перевод открывается касанием; иначе касание показывает кнопки
        if (!opened && (train || smart) && tr.isNotEmpty() && !resting) { opened = true; refresh() } else wake()
    }

    private inner class Widen : OnTouchListener {
        private var x = 0f
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> x = e.rawX
                MotionEvent.ACTION_MOVE -> on.widen((e.rawX - x).toInt(), false)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> on.widen((e.rawX - x).toInt(), true)
            }
            return true
        }
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); for (r in listOf(sleep, forget, hold)) removeCallbacks(r) }
}
