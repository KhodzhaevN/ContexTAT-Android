package io.github.khodzhaevn.contextat.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.LiveText
import io.github.khodzhaevn.contextat.core.Zone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Живые субтитры: следит за областью экрана и держит на панели перевод того, что в ней написано.
 * Кадр → распознавание → перевод; замершая картинка ничего не стоит. Панель никогда не заходит на область,
 * иначе программа читала бы сама себя.
 */
class LiveSubtitles(private val c: Context, private val wm: WindowManager, private val scope: CoroutineScope, private val host: Host) : SubtitlePanel.Actions {
    interface Host {
        val grabber: ScreenGrabber?
        /** Плавающая кнопка: её значок в области — не текст. */
        val bubble: Rect?
        fun params(w: Int, h: Int): LayoutParams
        fun pickZone()
        fun showWord(word: String, sentence: String, low: Boolean)
        fun showHistory(lines: List<Heard>)
        fun liveChanged()
    }
    class Heard(val text: String, var translation: String = "")

    private val app = c.app
    private val dp = c.resources.displayMetrics.density
    private var panel: SubtitlePanel? = null
    private var lp: LayoutParams? = null
    private var loop: Job? = null
    private val text = LiveText()
    private val heard = ArrayList<Heard>()
    private var seq = 0
    private var paused = false
    private var held = false              // поверх открыта карточка слова или история
    private var veiled = false            // панель спрятана: делается снимок всего экрана
    private var lastSeen = 0L; private var gone = false; private var darkAt = 0L       // с какого времени область чёрная
    private var failedAt = 0L             // перевод не пришёл: попробуем ещё раз, пока фраза на экране
    private var print = IntArray(0)       // отпечаток прошлого кадра

    private var seen = IntArray(2)        // размер экрана, под который расставлено

    val on get() = panel != null
    /** Область в пикселях экрана. */
    var area: Rect? = null; private set

    // ------------------------------------------------------------------ включить, выключить, спрятать на время снимка

    private fun screen(): IntArray = intArrayOf(0, 0).also { s ->
        if (android.os.Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { s[0] = it.width(); s[1] = it.height() }
        else android.util.DisplayMetrics().let { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it); s[0] = it.widthPixels; s[1] = it.heightPixels }
    }
    private fun wide() = screen().let { it[0] > it[1] }
    var zone: Zone?
        get() = Zone.decode(if (wide()) app.prefs.zoneLand else app.prefs.zonePort)
        set(v) { val s = v?.encode().orEmpty(); if (wide()) { app.prefs.zoneLand = s; app.prefs.panelLand = "" } else { app.prefs.zonePort = s; app.prefs.panelPort = "" } }

    /** Начать следить за сохранённой областью. false — её ещё не выбрали. */
    fun start(): Boolean {
        val g = host.grabber ?: return false
        val z = zone ?: return false
        val s = screen(); area = z.px(s[0], s[1]).let { Rect(it[0], it[1], it[2], it[3]) }.apply { if (height() < 40) inset(0, (height() - 40) / 2) }; seen = s
        text.reset(); print = IntArray(0); darkAt = 0; gone = false; failedAt = 0; lastSeen = System.currentTimeMillis(); seq++
        val first = panel == null
        val p = panel ?: SubtitlePanel(c, app.prefs.liveSize, this).also { panel = it }
        paused = false; held = false; veiled = false
        p.training = app.prefs.liveTrain; p.setPaused(false); p.message(""); p.visibility = View.VISIBLE; p.wake()
        if (first) { val l = host.params(width(), LayoutParams.WRAP_CONTENT); lp = l; layout(false); wm.addView(p, l) } else layout(true)
        g.startStream()
        loop?.cancel(); loop = scope.launch { watch() }
        host.liveChanged()
        return true
    }

    fun close() {
        loop?.cancel(); loop = null; seq++
        host.grabber?.stopStream()
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }; panel = null; lp = null; area = null
        host.liveChanged()
    }

    /** Перед снимком всего экрана панель прячется и чтение останавливается. */
    fun veil(on: Boolean) {
        val p = panel ?: return
        if (veiled == on) return
        veiled = on; p.visibility = if (on) View.INVISIBLE else View.VISIBLE
        if (on) host.grabber?.stopStream() else { print = IntArray(0); if (loop?.isActive == true) host.grabber?.startStream(); marks() }
    }
    /** Поверх открыта карточка или история: читать экран пока незачем. */
    fun hold(on: Boolean) { if (held != on) { held = on; if (!on) { panel?.clearChoice(); marks() } } }

    /** Экран повернулся: у этого положения своя область. */
    fun turned() {
        val p = panel ?: return
        if (screen().contentEquals(seen)) return
        if (start()) return
        // области для такого положения ещё нет
        loop?.cancel(); host.grabber?.stopStream()
        val s = screen(); area = Rect(0, (s[1] * 0.8f).toInt(), s[0], s[1]); seen = s
        p.message("Экран повернулся: выберите область кнопкой-рамкой"); layout(true)
    }

    // ------------------------------------------------------------------ чтение

    private suspend fun watch() {
        var idle = 0
        while (scope.isActive) {
            // долго ничего не меняется — смотрим реже
            delay(if (idle > 25) 450 else 260)
            if (paused || held || veiled) continue
            try { if (step()) idle = 0 else idle++ }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("Live", "step", e); panel?.message("Не получилось прочитать экран"); delay(1500) }
        }
    }

    /** true — на панели что-то поменялось. */
    private suspend fun step(): Boolean {
        val g = host.grabber ?: run { close(); return false }
        val a = area ?: return false
        val shot = withContext(Dispatchers.Default) { g.latest(a) } ?: return still()
        val now = withContext(Dispatchers.Default) { fingerprint(shot) }
        val same = same(now, print); print = now
        if (same) { shot.recycle(); return still() }
        if (now.max() < 28 && now.max() - now.min() < 8) {        // чёрная полоса, пауза между сценами или запрет на снимки
            shot.recycle(); if (darkAt == 0L) darkAt = System.currentTimeMillis()
            return apply(text.read(""))
        }
        darkAt = 0
        val b = host.bubble
        val blocks = ScreenText.read(shot); shot.recycle()
        val read = blocks.filter { k -> b == null || k.words.any { w -> !b.contains(w.box.centerX() + a.left, w.box.centerY() + a.top) } }
            .sortedBy { k -> k.words.minOf { it.box.top } }.joinToString("\n") { it.text }
        if (paused || held || veiled) { print = IntArray(0); return false }
        return apply(text.read(read))
    }

    private suspend fun apply(s: LiveText.Step): Boolean {
        val p = panel ?: return false
        gone = s == LiveText.Empty
        if (!gone) lastSeen = System.currentTimeMillis()
        when (s) {
            LiveText.Same -> { p.quiet(false); retry(); return false }
            LiveText.Empty -> { if (!secret()) p.message(""); fade(); return false }
            is LiveText.Typing -> { p.message(""); p.quiet(false); p.phrase(s.text, norms()) }
            is LiveText.Line -> { p.message(""); p.quiet(false); p.phrase(s.text, norms()); translate(s.text) }
        }
        return true
    }
    /** Картинка не изменилась. */
    private suspend fun still(): Boolean { val s = text.still(); if (s != LiveText.Same) return apply(s); if (gone) fade() else retry(); return false }
    private fun secret() = darkAt > 0 && text.shown.isEmpty() && System.currentTimeMillis() - darkAt > 5000
    private fun fade() { if (secret()) panel?.message("Экран чёрный: возможно, приложение запрещает снимки") else if (System.currentTimeMillis() - lastSeen > 6000) panel?.quiet(true) }
    private fun retry() { if (failedAt > 0 && System.currentTimeMillis() - failedAt > 5000) { panel?.message(""); translate(text.shown) } }

    private suspend fun norms() = withContext(Dispatchers.IO) { app.store.norms() }

    private fun translate(line: String) {
        val my = ++seq; failedAt = 0
        val h = heard.lastOrNull()?.takeIf { LiveText.same(it.text, line) } ?: Heard(line).also { heard.add(it); if (heard.size > HISTORY) heard.removeAt(0) }
        scope.launch {
            try {
                val tr = app.translator.text(line); h.translation = tr
                if (my == seq) panel?.translation(tr)            // пока переводили, фраза могла смениться
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (my == seq) { failedAt = System.currentTimeMillis(); panel?.message(e.message ?: "Не получилось перевести") } }
        }
    }

    /** Слово сохранили — подсветка уходит. */
    private fun marks() { val t = text.shown; if (t.isNotEmpty()) scope.launch { val n = norms(); val h = heard.lastOrNull()?.translation.orEmpty(); if (t == text.shown) panel?.let { it.phrase(t, n); if (h.isNotEmpty()) it.translation(h) } } }

    // ------------------------------------------------------------------ место на экране

    private fun width() = screen().let { minOf(it[0] - (24 * dp).toInt(), (600 * dp).toInt()) }

    private var side: Boolean? = null; private var edge = -1; private var left = -1
    /** Панель у края области: высота растёт в сторону от неё. */
    private fun layout(update: Boolean) {
        val p = panel ?: return; val l = lp ?: return; val a = area ?: return
        val s = screen(); val w = width()
        val saved = (if (wide()) app.prefs.panelLand else app.prefs.panelPort).split(',').mapNotNull { it.toFloatOrNull() }
        side = saved.getOrNull(0)?.let { it > 0.5f }; left = saved.getOrNull(1)?.let { (it * s[0]).toInt() } ?: ((s[0] - w) / 2); edge = saved.getOrNull(2)?.let { (it * s[1]).toInt() } ?: -1
        put(p, l, a, s, w, update)
    }
    private fun put(p: SubtitlePanel, l: LayoutParams, a: Rect, s: IntArray, w: Int, update: Boolean) {
        p.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(s[1], View.MeasureSpec.AT_MOST))
        val pl = Zone.place(s[1], a.top, a.bottom, p.measuredHeight, (8 * dp).toInt(), (10 * dp).toInt(), side, edge)
        l.gravity = Gravity.TOP or Gravity.START; l.width = w; l.height = pl.height; l.x = left.coerceIn(0, maxOf(0, s[0] - w)); l.y = pl.top
        if (update && p.isAttachedToWindow) wm.updateViewLayout(p, l)
    }

    private var grabbed: IntArray? = null
    override fun drag(dx: Int, dy: Int, done: Boolean) {
        val p = panel ?: return; val l = lp ?: return; val a = area ?: return; val s = screen()
        val g = grabbed ?: intArrayOf(l.x, l.y).also { grabbed = it }
        left = g[0] + dx
        val y = g[1] + dy; val h = l.height
        val above = y + h / 2 < (a.top + a.bottom) / 2
        side = above; edge = maxOf(0, if (above) y + h else y)
        put(p, l, a, s, l.width, true)
        if (done) {
            grabbed = null
            val v = "${if (above) 1 else 0},${l.x.toFloat() / s[0]},${(if (above) l.y + l.height else l.y).toFloat() / s[1]}"
            if (wide()) app.prefs.panelLand = v else app.prefs.panelPort = v
        }
    }
    override fun resized() { if (grabbed == null) layout(true) }

    // ------------------------------------------------------------------ кнопки панели

    /** Карточка слова — на половине экрана, где нет панели. */
    private fun low(): Boolean = (lp?.let { it.y + it.height / 2 } ?: 0) < screen()[1] / 2
    override fun word(word: String, sentence: String) = host.showWord(word, sentence, low())
    override fun pause() { paused = !paused; if (!paused) print = IntArray(0); panel?.setPaused(paused) }
    override fun train() { app.prefs.liveTrain = !app.prefs.liveTrain; panel?.training = app.prefs.liveTrain }
    override fun history() { if (heard.isEmpty()) panel?.message("Здесь появятся прошлые фразы") else host.showHistory(heard.toList()) }
    override fun zone() = host.pickZone()
    override fun stop() = close()

    private companion object {
        const val HISTORY = 40; const val COLS = 48; const val ROWS = 12

        /** Средняя яркость клеток кадра. */
        fun fingerprint(b: Bitmap): IntArray {
            val w = b.width; val h = b.height; val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
            val sum = IntArray(COLS * ROWS); val n = IntArray(COLS * ROWS)
            for (y in 0 until h step 2) { val r = y * ROWS / h * COLS
                for (x in 0 until w step 2) { val p = px[y * w + x]; val i = r + x * COLS / w; sum[i] += ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10; n[i]++ } }
            return IntArray(sum.size) { if (n[it] == 0) 0 else sum[it] / n[it] }
        }
        /** Кадр тот же: ни одна клетка заметно не изменилась. */
        fun same(a: IntArray, b: IntArray) = a.size == b.size && a.indices.all { abs(a[it] - b[it]) <= 4 }
    }
}
