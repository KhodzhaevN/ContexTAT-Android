package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.R
import kotlin.math.hypot

/**
 * Панель живых субтитров: фраза, под ней перевод. Кнопки видны, пока фразы нет, на паузе и несколько секунд после касания:
 * остальное время панель занимает на экране как можно меньше места.
 */
@SuppressLint("ViewConstructor")
class SubtitlePanel(c: Context, size: Int, private val on: Actions) : LinearLayout(c) {
    interface Actions {
        fun word(word: String, sentence: String)
        fun pause(); fun train(); fun history(); fun zone(); fun stop()
        /** Панель тянут: сдвиг от места, где её взяли; [done] — отпустили. */
        fun drag(dx: Int, dy: Int, done: Boolean)
        /** Содержимое изменилось: панели нужна другая высота. */
        fun resized()
    }

    private val dp = resources.displayMetrics.density
    private fun Int.px() = (this * dp).toInt()
    private val phrase: PhraseText; private val translation: TextView; private val note: TextView; private val status: TextView
    private val scroll: ScrollView; private val row: LinearLayout
    private val pause: ImageView; private val train: ImageView; private val history: ImageView
    private var hidden = false; private var tr = ""
    private var paused = false; private var message = ""

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply { setColor(0xEB12151B.toInt()); cornerRadius = 18 * dp; setStroke(1.px().coerceAtLeast(1), 0x40A3AAB7) }
        val body = LinearLayout(c).apply { orientation = VERTICAL; setPadding(16.px(), 11.px(), 16.px(), 12.px()) }
        phrase = PhraseText(c, size - 1f) { w, s -> on.word(w, s) }.apply { visibility = View.GONE; gravity = Gravity.CENTER_HORIZONTAL }
        translation = text(size.toFloat(), R.font.inter_medium, WordCard.TEXT).apply { setLineSpacing(0f, 1.15f); setPadding(0, 5.px(), 0, 0); visibility = View.GONE; gravity = Gravity.CENTER_HORIZONTAL }
        note = text(14f, R.font.inter_regular, WordCard.WARN).apply { setLineSpacing(0f, 1.15f); visibility = View.GONE }
        body.addView(phrase); body.addView(translation); body.addView(note)
        body.setOnClickListener { tap() }              // касание мимо слов внутри прокрутки — это касание панели
        body.isSoundEffectsEnabled = false
        scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(body) }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 1f))
        row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(16.px(), 0, 6.px(), 4.px()) }
        status = text(13f, R.font.inter_regular, WordCard.MUTED)
        row.addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        pause = button(R.drawable.ic_pause, "Пауза") { on.pause() }
        train = button(R.drawable.ic_eye, "Скрывать перевод") { on.train() }
        history = button(R.drawable.ic_history, "Прошлые фразы") { on.history() }
        button(R.drawable.ic_zone, "Выбрать область") { on.zone() }
        button(R.drawable.ic_close, "Выключить субтитры") { on.stop() }
        addView(row)
        setStatus()
    }

    private fun text(size: Float, font: Int, color: Int) = TextView(context).apply { textSize = size; typeface = ResourcesCompat.getFont(context, font); setTextColor(color); includeFontPadding = false }
    private fun button(icon: Int, name: String, click: () -> Unit) = ImageView(context).apply {
        setImageResource(icon); setColorFilter(WordCard.MUTED); contentDescription = name; scaleType = ImageView.ScaleType.CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) })
        setOnClickListener { wake(); click() }
        row.addView(this, LayoutParams(42.px(), 42.px()))
    }

    // ------------------------------------------------------------------ что показано

    fun phrase(text: String, have: Set<String>) {
        phrase.show(text, have); phrase.visibility = View.VISIBLE
        tr = ""; setStatus(); showTranslation(); alpha = 1f
        scroll.scrollTo(0, 0)
    }
    fun translation(text: String) { tr = text; hidden = training; showTranslation() }

    var training = false
        set(v) { field = v; hidden = v; train.setImageResource(if (v) R.drawable.ic_eye_off else R.drawable.ic_eye); train.setColorFilter(if (v) WordCard.ACCENT else WordCard.MUTED)
            train.contentDescription = if (v) "Показывать перевод" else "Скрывать перевод"; showTranslation() }

    private fun showTranslation() {
        val none = tr.isEmpty()
        translation.visibility = if (phrase.visibility != View.VISIBLE) View.GONE else View.VISIBLE
        translation.text = if (none) "…" else if (hidden) "Нажмите, чтобы увидеть перевод" else tr
        translation.setTextColor(if (none || hidden) WordCard.DIM else WordCard.TEXT)
        on.resized()
    }

    fun setPaused(v: Boolean) { paused = v; pause.setImageResource(if (v) R.drawable.ic_play else R.drawable.ic_pause); pause.contentDescription = if (v) "Продолжить" else "Пауза"; setStatus() }
    /** Предупреждение под переводом; пустое — всё в порядке. */
    fun message(text: String) { if (text != message) { message = text; setStatus() } }
    /** Текст с экрана ушёл: старая фраза бледнеет. */
    fun quiet(v: Boolean) { val a = if (v) 0.55f else 1f; if (alpha != a) animate().alpha(a).setDuration(250).start() }
    fun clearChoice() = phrase.clearChoice()

    private fun setStatus() {
        status.text = if (paused) "Пауза" else "Слежу"
        // сообщению нужна вся ширина: рядом с кнопками оно не поместится
        val empty = phrase.visibility != View.VISIBLE
        note.text = message.ifEmpty { "Жду английский текст в выбранной области" }
        note.setTextColor(if (message.isEmpty()) WordCard.MUTED else WordCard.WARN)
        note.visibility = if (message.isNotEmpty() || empty) View.VISIBLE else View.GONE
        note.setPadding(0, if (empty) 2.px() else 8.px(), 0, 0)
        controls(); on.resized()
    }

    // ------------------------------------------------------------------ кнопки появляются и прячутся

    private var awake = true
    private val sleep = Runnable { awake = false; controls() }
    /** Показать кнопки на несколько секунд. */
    fun wake() { awake = true; removeCallbacks(sleep); postDelayed(sleep, 5000); controls() }
    private fun controls() {
        val v = if (awake || paused || message.isNotEmpty() || phrase.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        if (row.visibility != v) { row.visibility = v; on.resized() }
    }

    // ------------------------------------------------------------------ касания: слово, перевод, перетаскивание

    private var downX = 0f; private var downY = 0f; private var moved = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private fun scrolls() = scroll.canScrollVertically(1) || scroll.canScrollVertically(-1)

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; moved = false }
            // длинную фразу внутри панели прокручивают, а не тянут вместе с панелью
            MotionEvent.ACTION_MOVE -> if (hypot(e.rawX - downX, e.rawY - downY) > slop && !(scrolls() && e.y < scroll.bottom)) { moved = true; return true }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!moved && hypot(e.rawX - downX, e.rawY - downY) > slop) moved = true
                if (moved) on.drag((e.rawX - downX).toInt(), (e.rawY - downY).toInt(), false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (moved) on.drag((e.rawX - downX).toInt(), (e.rawY - downY).toInt(), true) else tap()
                moved = false
            }
        }
        return true
    }

    private fun tap() {
        // в тренировке касание открывает перевод, иначе — показывает кнопки
        if (hidden && tr.isNotEmpty()) { hidden = false; showTranslation() } else wake()
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(sleep) }
}
