package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.Phrasals
import io.github.khodzhaevn.contextat.core.TextPick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * Замерший экран, на котором можно коснуться любого слова. Сложные слова (выше вашего уровня и ещё не в словаре)
 * подсвечены голубым, фразовые глаголы — сиреневым, целиком. Касание мимо слов закрывает.
 */
@SuppressLint("ViewConstructor")
class WordsOverlay(c: Context, private val shot: Bitmap, blocks: List<ScreenBlock>, private val scope: CoroutineScope, private val close: () -> Unit) : FrameLayout(c) {
    private class Mark(val rect: RectF, val color: Int)

    private val dp = resources.displayMetrics.density
    private val words = blocks.flatMap { it.words }
    private val marks = ArrayList<Mark>()
    private val phrasals = HashMap<ScreenWord, Pair<Phrasals.Group, List<ScreenWord>>>()
    private var chosen: List<ScreenWord> = emptyList()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp }
    private val at = IntArray(2)
    private var load: Job? = null
    private var card: WordCard? = null
    private var insetTop = 0; private var insetBottom = 0

    init {
        setWillNotDraw(false)
        isFocusableInTouchMode = true
        val app = c.app; val have = app.store.norms(); val my = io.github.khodzhaevn.contextat.App.LEVELS.indexOf(app.prefs.level)
        for (b in blocks) {
            // какие слова экрана — части фразового глагола: номера слов в тексте абзаца
            val starts = TextPick.WORD.findAll(b.text).map { it.range.first }.toList()
            fun wordAt(n: Int) = starts.getOrNull(n)?.let { s -> b.words.lastOrNull { it.offset <= s && s < it.offset + it.text.length + 1 } }
            for (g in app.phrasals.groups(b.text)) {
                val parts = g.words.mapNotNull { wordAt(it) }
                if (parts.size != g.words.size) continue
                for (p in parts) phrasals[p] = g to parts
                if (TextPick.normalize(g.key) !in have) for (p in parts) marks += Mark(around(p.box), 0x59C89CF4)
            }
            for (w in b.words) {
                if (w in phrasals || w.clean.length < 4) continue
                val lv = app.level(w.clean)
                // имена и опечатки распознавания не подсвечиваем: с большой буквы внутри фразы, без известного уровня
                val name = w.clean[0].isUpperCase() && w.offset > 0 && !b.text.substring(0, w.offset).trimEnd().let { it.isEmpty() || it.last() in ".!?…" }
                if (io.github.khodzhaevn.contextat.App.LEVELS.indexOf(lv) > my && lv != "C2" && !name && TextPick.normalize(w.clean) !in have) marks += Mark(around(w.box), 0x4D7CB7F0)
            }
        }
        setOnApplyWindowInsetsListener { _, i ->
            if (android.os.Build.VERSION.SDK_INT >= 30) { val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); insetTop = s.top; insetBottom = s.bottom }
            else @Suppress("DEPRECATION") { insetTop = i.systemWindowInsetTop; insetBottom = i.systemWindowInsetBottom }
            i
        }
    }

    private fun around(r: Rect) = RectF(r.left - 3 * dp, r.top - 2 * dp, r.right + 3 * dp, r.bottom + 2 * dp)

    override fun onDraw(cv: Canvas) {
        // снимок ложится точно на своё место, где бы ни началось окно
        getLocationOnScreen(at)
        cv.save(); cv.translate(-at[0].toFloat(), -at[1].toFloat())
        cv.drawBitmap(shot, 0f, 0f, null)
        cv.drawColor(0x2E0B0F16)
        for (m in marks) { fill.color = m.color; cv.drawRoundRect(m.rect, 5 * dp, 5 * dp, fill) }
        for (w in chosen) { val r = around(w.box); fill.color = 0x667CB7F0; cv.drawRoundRect(r, 5 * dp, 5 * dp, fill); line.color = 0xFF7CB7F0.toInt(); cv.drawRoundRect(r, 5 * dp, 5 * dp, line) }
        cv.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        getLocationOnScreen(at)
        val x = e.x + at[0]; val y = e.y + at[1]
        fun far(r: Rect) = hypot(maxOf(r.left - x, 0f, x - r.right), maxOf(r.top - y, 0f, y - r.bottom))
        val w = words.minByOrNull { far(it.box) }?.takeIf { far(it.box) <= 18 * dp }
        if (w == null) { if (card != null) hideCard() else close() } else choose(w)
        return true
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_UP) { if (card != null) hideCard() else close() }
        return true
    }

    private fun hideCard() { load?.cancel(); card?.let { removeView(it) }; card = null; chosen = emptyList(); invalidate() }

    private fun choose(w: ScreenWord) {
        load?.cancel(); card?.let { removeView(it) }
        val group = phrasals[w]
        chosen = group?.second ?: listOf(w); invalidate()
        val v = WordCard(context, w.clean, onClose = { close() }).also { card = it }
        // карточка — на той половине экрана, где нет слова
        val low = w.box.centerY() < resources.displayMetrics.heightPixels / 2 + at[1]
        val side = (12 * dp).toInt(); val wide = minOf(resources.displayMetrics.widthPixels - 2 * side, (460 * dp).toInt())
        addView(v, LayoutParams(wide, LayoutParams.WRAP_CONTENT, (if (low) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = insetTop + side; bottomMargin = insetBottom + side })
        v.alpha = 0f; v.translationY = (if (low) 24 else -24) * dp
        v.animate().alpha(1f).translationY(0f).setDuration(180).start()
        load = scope.launch { v.load(w.sentence) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); requestFocus(); alpha = 0f; animate().alpha(1f).setDuration(120).start() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); load?.cancel() }
}

/** Подсказка вместо слов: текста не нашлось и тому подобное. */
fun toastView(c: Context, text: String): View = android.widget.TextView(c).apply {
    this.text = text; setTextColor(0xFFE6E8EC.toInt()); textSize = 15f
    val d = resources.displayMetrics.density; setPadding((18 * d).toInt(), (14 * d).toInt(), (18 * d).toInt(), (14 * d).toInt())
    background = android.graphics.drawable.GradientDrawable().apply { setColor(0xF2171A21.toInt()); cornerRadius = 16 * d; setStroke(d.toInt().coerceAtLeast(1), 0xFF2A2F3A.toInt()) }
}
