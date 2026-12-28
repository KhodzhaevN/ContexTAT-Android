package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.core.Zone
import kotlin.math.abs

/**
 * Рамка области прямо поверх игры или видео: картинка под ней продолжает идти, и сразу видно, что прочиталось.
 * Рамку тянут за края, двигают целиком или чертят заново. Внутри рамки ничего не рисуется — оттуда читается текст.
 * Без [change] рамка только показывается: «вот отсюда я читаю».
 */
@SuppressLint("ViewConstructor")
class ZoneEditor(c: Context, private val screen: IntArray, zone: Zone, private val change: ((Zone, done: Boolean) -> Unit)?) : View(c) {
    private val dp = resources.displayMetrics.density
    var zone = zone; set(v) { field = v; invalidate() }
    private val at = IntArray(2)
    private val shade = Paint().apply { color = 0x73080B11 }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp; color = WordCard.ACCENT }
    private val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5 * dp; color = WordCard.ACCENT; strokeCap = Paint.Cap.ROUND }
    private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WordCard.ACCENT }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0E1622.toInt(); textSize = 13 * dp; typeface = ResourcesCompat.getFont(c, R.font.inter_semibold) }
    private val name = "Читаю отсюда"

    override fun onDraw(cv: Canvas) {
        getLocationOnScreen(at); cv.save(); cv.translate(-at[0].toFloat(), -at[1].toFloat())
        val w = screen[0].toFloat(); val h = screen[1].toFloat()
        val l = zone.left * w; val t = zone.top * h; val r = zone.right * w; val b = zone.bottom * h
        if (change != null) { cv.drawRect(0f, 0f, w, t, shade); cv.drawRect(0f, b, w, h, shade); cv.drawRect(0f, t, l, b, shade); cv.drawRect(r, t, w, b, shade) }
        // линии — снаружи: внутри рамки должна остаться чистая картинка
        val o = 2 * dp; cv.drawRect(l - o, t - o, r + o, b + o, line)
        if (change != null) {
            val g = 3.5f * dp; val arm = minOf(18 * dp, (r - l) / 3, (b - t) / 2)
            for ((x, sx) in listOf(l - g to 1, r + g to -1)) for ((y, sy) in listOf(t - g to 1, b + g to -1)) { cv.drawLine(x, y, x + arm * sx, y, grip); cv.drawLine(x, y, x, y + arm * sy, grip) }
            val m = (l + r) / 2; for (y in listOf(t - g, b + g)) cv.drawLine(m - 14 * dp, y, m + 14 * dp, y, grip)
            val n = (t + b) / 2; if (b - t > 56 * dp) for (x in listOf(l - g, r + g)) cv.drawLine(x, n - 10 * dp, x, n + 10 * dp, grip)
        }
        val tw = label.measureText(name) + 16 * dp; val th = 24 * dp
        val y = if (t - th - 8 * dp > 0) t - th - 8 * dp else b + 8 * dp
        cv.drawRoundRect(l, y, l + tw, y + th, 8 * dp, 8 * dp, chip); cv.drawText(name, l + 8 * dp, y + 16.5f * dp, label)
        cv.restore()
    }

    // что тянут: края (биты 1 — левый, 2 — верхний, 4 — правый, 8 — нижний), 16 — всю рамку, 0 — чертят новую
    private var pull = 0; private var x0 = 0f; private var y0 = 0f; private var from = zone; private var drew = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val change = change ?: return false
        getLocationOnScreen(at)
        val w = screen[0].toFloat(); val h = screen[1].toFloat(); val ex = 8 * dp / w; val ey = 8 * dp / h     // у самого края рамку было бы не видно
        val x = ((e.x + at[0]) / w).coerceIn(ex, 1 - ex); val y = ((e.y + at[1]) / h).coerceIn(ey, 1 - ey)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = x; y0 = y; from = zone; drew = false; pull = 0
                val nx = 26 * dp / w; val ny = 26 * dp / h
                if (x > zone.left - nx && x < zone.right + nx && y > zone.top - ny && y < zone.bottom + ny) {
                    if (abs(x - zone.left) < nx) pull = pull or 1 else if (abs(x - zone.right) < nx) pull = pull or 4
                    // у узкой полосы середина остаётся для перетаскивания целиком
                    val dt = abs(y - zone.top); val db = abs(y - zone.bottom); val inside = y > zone.top && y < zone.bottom
                    if (minOf(dt, db) < if (inside) minOf(ny, (zone.bottom - zone.top) / 3) else ny) pull = pull or if (dt <= db) 2 else 8
                    if (pull == 0) pull = 16
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - x0; val dy = y - y0
                if (!drew && abs(dx) * w < 5 * dp && abs(dy) * h < 5 * dp) return true
                drew = true
                zone = when (pull) {
                    0 -> Zone.of(x0, y0, x, y)
                    16 -> { val mx = dx.coerceIn(ex - from.left, maxOf(ex - from.left, 1 - ex - from.right)); val my = dy.coerceIn(ey - from.top, maxOf(ey - from.top, 1 - ey - from.bottom)); Zone(from.left + mx, from.top + my, from.right + mx, from.bottom + my) }
                    else -> {
                        val minW = 80 * dp / w; val minH = 28 * dp / h
                        Zone(if (pull and 1 != 0) x.coerceAtMost(from.right - minW).coerceAtLeast(0f) else from.left,
                            if (pull and 2 != 0) y.coerceIn(minOf(maxOf(ey, from.bottom - Zone.MAX_HEIGHT), from.bottom - minH), from.bottom - minH) else from.top,
                            if (pull and 4 != 0) x.coerceAtLeast(from.left + minW).coerceAtMost(1f) else from.right,
                            if (pull and 8 != 0) y.coerceIn(from.top + minH, maxOf(from.top + minH, minOf(1 - ey, from.top + Zone.MAX_HEIGHT))) else from.bottom)
                    }
                }
                change(zone, false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // случайная чёрточка вместо рамки: остаётся прежняя
                if ((zone.right - zone.left) * w < 60 * dp || (zone.bottom - zone.top) * h < 24 * dp) zone = from
                if (drew) change(zone, true)
            }
        }
        return true
    }

    companion object {
        /** Рамка без подсказок: полоса внизу, на две строки. */
        fun usual(w: Int, h: Int): Zone { val tall = if (w > h) 0.24f else 0.13f; return Zone(0.06f, 0.94f - tall, 0.94f, 0.94f) }

        /** Нижняя надпись на экране, если она похожа на субтитры; null — такой нет. */
        fun guess(blocks: List<ScreenBlock>, w: Int, h: Int): Zone? {
            val low = blocks.map { b -> intArrayOf(b.words.minOf { it.box.left }, b.words.minOf { it.box.top }, b.words.maxOf { it.box.right }, b.words.maxOf { it.box.bottom }) to b.words.size }
                .filter { (r, n) -> n >= 2 && r[1] > h * 0.3f && r[3] < h * 0.98f && r[3] - r[1] < h * 0.3f && abs((r[0] + r[2]) / 2 - w / 2) < w * 0.22f }.maxByOrNull { it.first[3] }?.first ?: return null
            // запас: вторая строка появляется выше или ниже
            val tall = (low[3] - low[1]).toFloat() / h; val pad = maxOf(0.015f, tall * 0.35f)
            val need = if (w > h) 0.2f else 0.09f; val grow = maxOf(0f, need - tall - 2 * pad)
            val b = (low[3].toFloat() / h + pad).coerceAtMost(0.985f); val t = (low[1].toFloat() / h - pad - grow).coerceAtLeast(0.015f)
            return Zone(minOf(0.06f, low[0].toFloat() / w - 0.02f).coerceAtLeast(0.02f), t, maxOf(0.94f, low[2].toFloat() / w + 0.02f).coerceAtMost(0.98f), b)
        }
    }
}
