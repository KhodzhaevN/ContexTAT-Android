package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.core.Zone
import kotlin.math.abs

/** Замерший экран, на котором обводят место субтитров. Рамку можно начертить заново, сдвинуть или потянуть за край. */
@SuppressLint("ViewConstructor")
class ZonePicker(c: Context, private val shot: Bitmap, first: Zone, private val done: (Zone) -> Unit, private val cancel: () -> Unit) : FrameLayout(c) {
    private val dp = resources.displayMetrics.density
    private fun Int.px() = (this * dp).toInt()
    private var zone = first
    private val at = IntArray(2)
    private val shade = Paint().apply { color = 0xA60B0F16.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp; color = WordCard.ACCENT }
    private val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5 * dp; color = WordCard.ACCENT; strokeCap = Paint.Cap.ROUND }
    private val bar: LinearLayout
    private var top = 0; private var bottom = 0

    init {
        setWillNotDraw(false); isFocusableInTouchMode = true
        bar = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; isClickable = true; elevation = 12 * dp; setPadding(20.px(), 16.px(), 12.px(), 8.px())
            background = GradientDrawable().apply { setColor(WordCard.CARD); cornerRadius = 20 * dp; setStroke(1.px().coerceAtLeast(1), WordCard.BORDER) } }
        bar.addView(label("Где появляются субтитры?", 18f, R.font.inter_semibold, WordCard.TEXT))
        bar.addView(label("Обведите место пальцем, с запасом на вторую строку. Рамку можно двигать и тянуть за края.", 14f, R.font.inter_regular, WordCard.MUTED).apply { setPadding(0, 6.px(), 8.px(), 4.px()); setLineSpacing(0f, 1.15f) })
        bar.addView(LinearLayout(c).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(button("Отмена", WordCard.MUTED, 0) { cancel() }); addView(button("Готово", 0xFF0E1622.toInt(), WordCard.ACCENT) { done(zone) })
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(bar); seat()
        setOnApplyWindowInsetsListener { _, i ->
            if (android.os.Build.VERSION.SDK_INT >= 30) { val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); top = s.top; bottom = s.bottom }
            else @Suppress("DEPRECATION") { top = i.systemWindowInsetTop; bottom = i.systemWindowInsetBottom }
            seat(); i
        }
    }

    private fun label(t: String, size: Float, font: Int, color: Int) = TextView(context).apply { text = t; textSize = size; typeface = ResourcesCompat.getFont(context, font); setTextColor(color); includeFontPadding = false }
    private fun button(t: String, color: Int, fill: Int, click: () -> Unit) = label(t, 15f, R.font.inter_semibold, color).apply {
        gravity = Gravity.CENTER; minHeight = 46.px(); setPadding(20.px(), 0, 20.px(), 0)
        val shape = GradientDrawable().apply { setColor(fill); cornerRadius = 12 * dp }
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), if (fill != 0) shape else null, GradientDrawable().apply { setColor(-1); cornerRadius = 12 * dp })
        setOnClickListener { click() }
    }

    /** Подсказка — на той половине экрана, где нет рамки. */
    private fun seat() {
        val low = (zone.top + zone.bottom) / 2 < 0.5f
        val m = resources.displayMetrics
        bar.layoutParams = LayoutParams(minOf(m.widthPixels - 24.px(), 420.px()), LayoutParams.WRAP_CONTENT, (if (low) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = top + 12.px(); bottomMargin = bottom + 12.px() }
    }

    override fun onDraw(cv: Canvas) {
        getLocationOnScreen(at)
        cv.save(); cv.translate(-at[0].toFloat(), -at[1].toFloat())
        val w = shot.width.toFloat(); val h = shot.height.toFloat()
        cv.drawBitmap(shot, 0f, 0f, null)
        val l = zone.left * w; val t = zone.top * h; val r = zone.right * w; val b = zone.bottom * h
        cv.drawRect(0f, 0f, w, t, shade); cv.drawRect(0f, b, w, h, shade); cv.drawRect(0f, t, l, b, shade); cv.drawRect(r, t, w, b, shade)
        cv.drawRect(l, t, r, b, edge)
        val g = minOf(16 * dp, (r - l) / 3, (b - t) / 3)
        for ((x, sx) in listOf(l to 1, r to -1)) for ((y, sy) in listOf(t to 1, b to -1)) { cv.drawLine(x, y, x + g * sx, y, grip); cv.drawLine(x, y, x, y + g * sy, grip) }
        cv.restore()
    }

    // что тянут: края (биты 1 — левый, 2 — верхний, 4 — правый, 8 — нижний), 16 — всю рамку, 0 — чертят новую
    private var pull = 0; private var x0 = 0f; private var y0 = 0f; private var from = first; private var drew = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        getLocationOnScreen(at)
        val w = shot.width.toFloat(); val h = shot.height.toFloat()
        val x = ((e.x + at[0]) / w).coerceIn(0f, 1f); val y = ((e.y + at[1]) / h).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = x; y0 = y; from = zone; drew = false
                val nx = 24 * dp / w; val ny = 24 * dp / h
                val inX = x > zone.left - nx && x < zone.right + nx; val inY = y > zone.top - ny && y < zone.bottom + ny
                pull = 0
                if (inX && inY) {
                    // (у узкой полосы ближе тот край, к которому ближе палец)
                    if (abs(x - zone.left) < nx) pull = pull or 1 else if (abs(x - zone.right) < nx) pull = pull or 4
                    val dt = abs(y - zone.top); val db = abs(y - zone.bottom)
                    if (minOf(dt, db) < minOf(ny, (zone.bottom - zone.top) / 3 + ny / 3)) pull = pull or if (dt <= db) 2 else 8
                    if (pull == 0) pull = 16
                }
                bar.animate().alpha(0.15f).setDuration(120).start()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - x0; val dy = y - y0
                if (!drew && abs(dx) * w < 6 * dp && abs(dy) * h < 6 * dp) return true
                drew = true
                zone = when {
                    pull == 0 -> Zone.of(x0, y0, x, y)
                    pull == 16 -> { val mx = dx.coerceIn(-from.left, 1f - from.right); val my = dy.coerceIn(-from.top, 1f - from.bottom); Zone(from.left + mx, from.top + my, from.right + mx, from.bottom + my) }
                    else -> {
                        val minW = 60 * dp / w; val minH = 24 * dp / h
                        val l = if (pull and 1 != 0) (from.left + dx).coerceIn(0f, from.right - minW) else from.left
                        val r = if (pull and 4 != 0) (from.right + dx).coerceIn(from.left + minW, 1f) else from.right
                        val t = if (pull and 2 != 0) (from.top + dy).coerceIn(maxOf(0f, from.bottom - Zone.MAX_HEIGHT), from.bottom - minH) else from.top
                        val b = if (pull and 8 != 0) (from.bottom + dy).coerceIn(from.top + minH, minOf(1f, from.top + Zone.MAX_HEIGHT)) else from.bottom
                        Zone(l, t, r, b)
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // случайная чёрточка вместо рамки: остаётся прежняя
                if ((zone.right - zone.left) * w < 60 * dp || (zone.bottom - zone.top) * h < 20 * dp) zone = from
                seat(); bar.animate().alpha(1f).setDuration(120).start(); invalidate()
            }
        }
        return true
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_UP) cancel()
        return true
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); requestFocus(); onBack { cancel() }; alpha = 0f; animate().alpha(1f).setDuration(120).start() }

    companion object {
        /** Первая рамка: нижняя надпись на экране, если она похожа на субтитры, иначе полоса внизу. */
        fun guess(blocks: List<ScreenBlock>, w: Int, h: Int): Zone {
            val low = blocks.map { b -> intArrayOf(b.words.minOf { it.box.left }, b.words.minOf { it.box.top }, b.words.maxOf { it.box.right }, b.words.maxOf { it.box.bottom }) to b.words.size }
                .filter { (r, n) -> n >= 3 && r[1] > h * 0.45f && r[3] < h * 0.97f && r[3] - r[1] < h * 0.3f && abs((r[0] + r[2]) / 2 - w / 2) < w * 0.2f }.maxByOrNull { it.first[3] }?.first
            val tall = if (w > h) 0.24f else 0.13f            // место на две строки
            if (low == null) return Zone(0.06f, 0.94f - tall, 0.94f, 0.94f)
            val pad = 0.02f; val t = low[1].toFloat() / h - pad; val b = low[3].toFloat() / h + pad
            val grow = maxOf(0f, tall - (b - t))
            return Zone(minOf(0.06f, low[0].toFloat() / w - pad).coerceAtLeast(0f), (t - grow).coerceAtLeast(0f), maxOf(0.94f, low[2].toFloat() / w + pad).coerceAtMost(1f), b.coerceAtMost(1f))
        }
    }
}
