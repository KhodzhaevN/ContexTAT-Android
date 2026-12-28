package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** «Назад» в наших окнах: с Android 16 система больше не присылает его как нажатие клавиши. */
fun View.onBack(act: () -> Unit) {
    if (android.os.Build.VERSION.SDK_INT >= 33) findOnBackInvokedDispatcher()
        ?.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { act() }
}

/** Слой поверх экрана: карточка слова, история субтитров, меню кнопки. Касание мимо и «назад» закрывают. */
@SuppressLint("ViewConstructor")
class Layer(c: Context, dim: Int, private val scope: CoroutineScope, private val close: () -> Unit) : FrameLayout(c) {
    private val dp = resources.displayMetrics.density
    private fun Int.px() = (this * dp).toInt()
    private var card: View? = null
    private var under: View? = null            // что было под карточкой слова: история или фраза
    private var load: Job? = null
    private var top = 0; private var bottom = 0
    /** Карточка слова закрылась. */
    var onCardClosed: () -> Unit = {}

    init {
        setBackgroundColor(dim); isFocusableInTouchMode = true; isClickable = true
        setOnApplyWindowInsetsListener { _, i ->
            if (android.os.Build.VERSION.SDK_INT >= 30) { val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); top = s.top; bottom = s.bottom }
            else @Suppress("DEPRECATION") { top = i.systemWindowInsetTop; bottom = i.systemWindowInsetBottom }
            for (v in listOf(card, under)) v?.let { fit(it) }
            i
        }
    }

    private fun fit(v: View) { (v.layoutParams as? LayoutParams)?.let { it.topMargin = top + 12.px(); it.bottomMargin = bottom + 12.px(); v.layoutParams = it } }
    private fun put(v: View, low: Boolean, height: Int = LayoutParams.WRAP_CONTENT) {
        val wide = minOf(resources.displayMetrics.widthPixels - 24.px(), 520.px())
        addView(v, LayoutParams(wide, height, (if (low) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL)); fit(v)
        v.alpha = 0f; v.translationY = (if (low) 24 else -24) * dp
        v.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    /** [low] — карточка внизу экрана. */
    fun word(word: String, sentence: String, low: Boolean) {
        dropCard()
        val v = WordCard(context, word, onClose = { back() }); card = v
        put(v, low); load = scope.launch { v.load(sentence) }
    }

    /** Меню у плавающей кнопки. */
    fun menu(items: List<Triple<Int, String, () -> Unit>>, x: Int, y: Int, size: Int) {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isClickable = true; elevation = 16 * dp; setPadding(0, 8.px(), 0, 8.px()); background = shape(20f) }
        for ((icon, label, act) in items) box.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = 52.px(); setPadding(18.px(), 0, 24.px(), 0); background = ripple(0f)
            addView(ImageView(context).apply { setImageResource(icon); setColorFilter(WordCard.ACCENT) }, LinearLayout.LayoutParams(24.px(), 24.px()))
            addView(label(label, 16f, R.font.inter_medium, WordCard.TEXT).apply { setPadding(16.px(), 0, 0, 0) })
            setOnClickListener { act() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val m = resources.displayMetrics; val right = x + size / 2 > m.widthPixels / 2
        addView(box, LayoutParams(box.measuredWidth, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            leftMargin = (if (right) x - box.measuredWidth - 10.px() else x + size + 10.px()).coerceIn(8.px(), maxOf(8.px(), m.widthPixels - box.measuredWidth - 8.px()))
            topMargin = (y + size / 2 - box.measuredHeight / 2).coerceIn(28.px(), maxOf(28.px(), m.heightPixels - box.measuredHeight - 28.px())) })
        box.pivotX = if (right) box.measuredWidth.toFloat() else 0f; box.pivotY = box.measuredHeight / 2f
        box.scaleX = 0.9f; box.scaleY = 0.9f; box.alpha = 0f; box.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).start()
    }

    /** Последние фразы субтитров, новые снизу. */
    fun history(lines: List<LiveSubtitles.Heard>, have: Set<String>) {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; isClickable = true; background = shape(20f); elevation = 16 * dp }
        box.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(20.px(), 8.px(), 8.px(), 0)
            addView(label("Что было на экране", 18f, R.font.inter_semibold, WordCard.TEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(action("Закрыть", WordCard.MUTED) { close() })
        })
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(20.px(), 4.px(), 12.px(), 12.px()) }
        for (h in lines) list.addView(phraseRow(h.text, h.translation, have, 16f))
        val scroll = object : ScrollView(context) { override fun onMeasure(w: Int, hh: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec((resources.displayMetrics.heightPixels * 0.62f).toInt(), MeasureSpec.AT_MOST)) }
        scroll.addView(list); box.addView(scroll); under = box; put(box, true)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Одна фраза с переводом: выделенный текст из другого приложения. */
    fun phrase(text: String, have: Set<String>) {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(20.px(), 16.px(), 20.px(), 8.px()) }
        val wait = label("Перевожу…", 17f, R.font.inter_medium, WordCard.DIM)
        val words = PhraseText(context, 16f) { w, s -> word(w, s, false) }.apply { show(text, have) }
        box.addView(words); box.addView(wait.apply { setPadding(0, 10.px(), 0, 6.px()); setLineSpacing(0f, 1.15f) })
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val save = action("Фразу в словарь", WordCard.ACCENT) {}.apply { alpha = 0.45f; isEnabled = false }
        row.addView(save); row.addView(action("Слушать", WordCard.MUTED) { context.app.speaker.say(text) })
        row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)); row.addView(action("Закрыть", WordCard.MUTED) { close() })
        val scroll = object : ScrollView(context) { override fun onMeasure(w: Int, hh: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec((resources.displayMetrics.heightPixels * 0.6f).toInt(), MeasureSpec.AT_MOST)) }
        scroll.addView(box); val outer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; background = shape(20f); isClickable = true; elevation = 16 * dp }
        outer.addView(scroll); outer.addView(row.apply { setPadding(12.px(), 0, 12.px(), 8.px()) }); under = outer; put(outer, true)
        scope.launch {
            try {
                val tr = context.app.translator.text(text)
                wait.text = tr; wait.setTextColor(WordCard.TEXT); save.alpha = 1f; save.isEnabled = true
                save.setOnClickListener { save.text = if (context.app.savePhrase(text, tr)) "В словаре ✓" else "Уже в словаре"; save.setTextColor(WordCard.GOOD); save.isEnabled = false }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { wait.text = e.message ?: "Не получилось перевести"; wait.setTextColor(WordCard.WARN) }
        }
    }

    private fun phraseRow(text: String, translation: String, have: Set<String>, size: Float) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(0, 10.px(), 0, 2.px())
        lateinit var words: PhraseText
        words = PhraseText(context, size) { w, s -> onCardClosed = { words.clearChoice() }; word(w, s, false) }.apply { show(text, have) }
        addView(words)
        if (translation.isNotEmpty()) {
            addView(label(translation, size - 1, R.font.inter_regular, WordCard.MUTED).apply { setPadding(0, 5.px(), 0, 0); setLineSpacing(0f, 1.15f) })
            val act = LinearLayout(context); addView(act)
            act.addView(action("Фразу в словарь", WordCard.ACCENT) {}.apply {
                setPadding(0, 0, 12.px(), 0); minHeight = 40.px()
                setOnClickListener { this.text = if (context.app.savePhrase(text, translation)) "В словаре ✓" else "Уже в словаре"; setTextColor(WordCard.GOOD); isEnabled = false }
            })
            act.addView(action("Слушать", WordCard.MUTED) { context.app.speaker.say(text.replace('\n', ' ')) }.apply { minHeight = 40.px() })
        }
    }

    private fun shape(r: Float) = GradientDrawable().apply { setColor(WordCard.CARD); cornerRadius = r * dp; setStroke(1.px().coerceAtLeast(1), WordCard.BORDER) }
    private fun ripple(r: Float) = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { setColor(-1); cornerRadius = r * dp })
    private fun label(t: String, size: Float, font: Int, color: Int) = TextView(context).apply { text = t; textSize = size; typeface = ResourcesCompat.getFont(context, font); setTextColor(color); includeFontPadding = false }
    private fun action(t: String, color: Int, click: () -> Unit) = label(t, 14f, R.font.inter_semibold, color).apply {
        gravity = Gravity.CENTER; minHeight = 44.px(); setPadding(12.px(), 0, 12.px(), 0); background = ripple(12f); setOnClickListener { click() } }

    private fun dropCard() { load?.cancel(); card?.let { removeView(it) }; card = null }
    /** Сначала закрывается карточка слова, потом весь слой. */
    private fun back() { if (card != null && under != null) { dropCard(); onCardClosed() } else close() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) back(); return true }
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_UP) back()
        return true
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); requestFocus(); onBack { back() } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); load?.cancel() }
}
