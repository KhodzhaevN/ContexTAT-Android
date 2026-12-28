package io.github.khodzhaevn.contextat.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.InGame
import io.github.khodzhaevn.contextat.core.LiveLines
import io.github.khodzhaevn.contextat.core.LiveText
import io.github.khodzhaevn.contextat.core.Spot
import io.github.khodzhaevn.contextat.core.Zone
import io.github.khodzhaevn.contextat.data.now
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
 *
 * Кадр → строки → фраза (LiveLines, LiveText) → перевод. Замершая картинка ничего не стоит. Панель можно тянуть куда
 * угодно; отпущенная на области, она отъезжает к краю: под собой текста не прочитать. Область и панель настраиваются
 * прямо поверх игры, чтение при этом идёт — сразу видно, попал ли текст в рамку.
 */
class LiveSubtitles(private val c: Context, private val wm: WindowManager, private val scope: CoroutineScope, private val host: Host) : SubtitlePanel.Actions {
    interface Host {
        val grabber: ScreenGrabber?
        /** Плавающая кнопка: её значок в области — не текст. */
        val bubble: Rect?
        fun params(w: Int, h: Int, touch: Boolean): LayoutParams
        /** Спросить у системы разрешение на снимки и вернуться сюда. */
        fun ask()
        /** На экране наше собственное приложение, а не игра. */
        val atHome: Boolean
        fun showBubble(yes: Boolean)
        fun showWord(word: String, sentence: String, low: Boolean)
        fun showHistory(lines: List<Heard>)
        fun liveChanged()
    }
    class Heard(var text: String, var translation: String = "")

    private val app = c.app; private val prefs = app.prefs
    private val dp = c.resources.displayMetrics.density
    private fun Int.px() = (this * dp).toInt()
    private val gap = 8.px(); private val pad = 8.px()

    private var panel: SubtitlePanel? = null; private var lp: LayoutParams? = null
    private var editor: ZoneEditor? = null; private var flash: View? = null
    private var loop: Job? = null; private var finding: Job? = null
    private val text = LiveText()
    private val heard = ArrayList<Heard>()
    private var seq = 0
    private var paused = false
    private var held = false              // поверх открыта карточка слова или история
    private var veiled = false            // всё спрятано: делается снимок всего экрана
    private var lastSeen = 0L; private var gone = false
    private var darkAt = 0L               // с какого времени область чёрная
    private var failedAt = 0L             // перевод не пришёл: попробуем ещё раз, пока фраза на экране
    private var print = IntArray(0)       // отпечаток прошлого кадра
    private var seen = IntArray(2)        // размер экрана, под который всё расставлено
    private val asked = HashMap<String, Double>(); private var askedLast = 0.0

    val on get() = panel != null
    /** Область в пикселях экрана. */
    var area: Rect? = null; private set

    private fun screen() = screenSize(c)
    private fun wide() = seen[0] > seen[1]
    private var zone: Zone?
        get() = Zone.decode(if (wide()) prefs.zoneLand else prefs.zonePort)
        set(v) { val s = v?.encode().orEmpty(); if (wide()) prefs.zoneLand = s else prefs.zonePort = s }

    // ------------------------------------------------------------------ включить и выключить

    /** Включить: спросить разрешение, найти место — что ещё нужно, сделается по дороге. */
    fun open() {
        if (host.grabber == null) { host.ask(); return }
        seen = screen()
        val p = panel ?: SubtitlePanel(c, this).also { p ->
            panel = p; p.look(prefs.liveSize, prefs.liveBack); val l = host.params(width(), 1, true); lp = l; layout(false); wm.addView(p, l); p.post { origin(p) } }
        p.modes(paused, prefs.liveTrain, prefs.liveHints)
        host.liveChanged()
        if (zone == null && host.atHome) {
            // включили из приложения: рамку надо ставить там, где субтитры
            p.message("Откройте игру или видео и нажмите кнопку", good = true, label = "Выбрать место текста") { p.message(""); setup() }; return
        }
        if (zone == null) setup() else begin(show = true)
    }

    /** Читать сохранённую область. [show] — на мгновение показать, где она. */
    private fun begin(show: Boolean) {
        val g = host.grabber ?: return; val z = zone ?: return; val p = panel ?: return
        seen = screen(); aim(z); forget(); paused = false; held = false; veiled = false
        p.message(""); p.modes(false, prefs.liveTrain, prefs.liveHints); p.visibility = View.VISIBLE; p.wake()
        layout(true); g.startStream()
        loop?.cancel(); loop = scope.launch { watch() }
        if (show) flash(z)
        host.liveChanged()
    }
    private fun aim(z: Zone) { area = z.px(seen[0], seen[1]).let { Rect(it[0], it[1], it[2], it[3]) }.apply { if (height() < 40) inset(0, (height() - 40) / 2) } }
    /** Прочитанное раньше не в счёт. */
    private fun forget() { text.reset(); print = IntArray(0); darkAt = 0; gone = false; failedAt = 0; lastSeen = System.currentTimeMillis(); seq++ }

    fun close() {
        loop?.cancel(); loop = null; finding?.cancel(); seq++
        host.grabber?.stopStream()
        for (v in listOf(panel, editor, flash)) drop(v)
        if (editor != null) host.showBubble(true)
        panel = null; lp = null; editor = null; flash = null; area = null
        host.liveChanged()
    }
    private fun drop(v: View?) { if (v != null) try { wm.removeViewImmediate(v) } catch (_: Exception) {} }

    /** Android отозвал разрешение (экран погас, началась другая запись): панель остаётся и предлагает вернуть. */
    fun lost() {
        val p = panel ?: return
        loop?.cancel(); loop = null; finding?.cancel(); if (editor != null) finish()
        p.visibility = View.VISIBLE; p.message("Android остановил снимки экрана", label = "Включить снова") { host.ask() }
    }

    /** Перед снимком всего экрана наши окна прячутся и чтение останавливается. */
    fun veil(on: Boolean) {
        if (panel == null || veiled == on) return
        veiled = on; for (v in listOf(panel, editor, flash)) v?.visibility = if (on) View.INVISIBLE else View.VISIBLE
        if (on) host.grabber?.stopStream() else { print = IntArray(0); if (loop?.isActive == true) host.grabber?.startStream() }
    }
    /** Поверх открыта карточка или история: читать экран пока незачем. */
    fun hold(on: Boolean) { if (held != on) { held = on; if (!on) { panel?.clearChoice(); scope.launch { panel?.known(norms()) } } } }

    /** Экран повернулся: у этого положения своя область и своё место панели. */
    fun turned() {
        val p = panel ?: return
        if (screen().contentEquals(seen)) return
        finding?.cancel(); if (editor != null) finish()
        seen = screen(); drop(flash); flash = null
        if (host.grabber == null || p.hasMessage && loop == null) { layout(true); return }
        if (zone != null) { begin(show = true); return }
        // для такого положения места ещё не выбирали: ищем сами, поправить можно всегда
        finding = scope.launch {
            zone = search() ?: ZoneEditor.usual(seen[0], seen[1]); begin(show = true)
            p.message("Место для этого положения экрана выбрано само", good = true, label = "Поправить") { p.message(""); setup() }
            delay(8000); if (p === panel) p.message("")
        }
    }

    // ------------------------------------------------------------------ настройка места: рамка и панель

    override fun setup() {
        if (editor != null || panel == null || host.grabber == null || finding?.isActive == true) return
        panel?.message(""); drop(flash); flash = null
        finding = scope.launch {
            seen = screen(); val z = zone ?: search() ?: ZoneEditor.usual(seen[0], seen[1])
            val p = panel ?: return@launch
            zone = z; begin(show = false)
            val e = ZoneEditor(c, seen, z) { new, done -> moved(new, done) }; editor = e; host.showBubble(false)
            // рамка ложится под панель: панель тоже можно двигать
            drop(p); wm.addView(e, host.params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, true)); p.edit(true); wm.addView(p, lp)
        }
    }
    private fun moved(z: Zone, done: Boolean) {
        aim(z); if (!done) return
        zone = z; forget(); layout(true)
    }
    override fun done() { finish(); layout(true) }
    private fun finish() { drop(editor); editor = null; panel?.edit(false); host.showBubble(true) }

    override fun find() {
        if (finding?.isActive == true) return
        finding = scope.launch {
            val z = search(); val p = panel ?: return@launch
            if (z == null) { p.message("Надписи не видно: дождитесь субтитров и нажмите ещё раз"); delay(3500); p.message("") } else { editor?.zone = z; moved(z, true) }
        }
    }
    /** Снимок всего экрана без наших окон → нижняя надпись, похожая на субтитры. */
    private suspend fun search(): Zone? {
        val g = host.grabber ?: return null
        return try {
            veil(true); host.showBubble(false); delay(110)
            val shot = g.grab() ?: return null
            ZoneEditor.guess(ScreenText.read(shot), shot.width, shot.height).also { shot.recycle() }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Live", "search", e); null }
        finally { veil(false); if (editor == null) host.showBubble(true) }
    }

    /** На полторы секунды показать, откуда читается текст. */
    private fun flash(z: Zone) {
        drop(flash)
        val v = ZoneEditor(c, seen, z, null); flash = v
        // (окно, сквозь которое проходят касания, Android 12 требует делать не совсем непрозрачным)
        wm.addView(v, host.params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, false).apply { alpha = 0.78f })
        scope.launch { delay(1500); if (flash === v) { drop(v); flash = null } }
    }

    // ------------------------------------------------------------------ чтение

    private suspend fun watch() {
        var idle = 0
        while (scope.isActive) {
            // фраза та же — смотрим реже: батарея целее
            delay(if (editor != null) 160 else if (idle > 40) 380 else if (idle > 12) 240 else 150)
            if (paused || held || veiled) continue
            try { if (step()) idle = 0 else idle++ }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("Live", "step", e); delay(1000); print = IntArray(0) }
        }
    }

    /** true — на панели что-то поменялось. */
    private suspend fun step(): Boolean {
        val g = host.grabber ?: return false; val a = Rect(area ?: return false)
        val shot = withContext(Dispatchers.Default) { g.latest(a) } ?: return still()
        val now = withContext(Dispatchers.Default) { fingerprint(shot) }
        // (с последним прочитанным, а не с прошлым: надпись, которая проявляется медленно, не потеряется)
        if (same(now, print)) { shot.recycle(); return still() }
        print = now
        if (now.max() < 28 && now.max() - now.min() < 8) {        // чёрная полоса, пауза между сценами или запрет на снимки
            shot.recycle(); if (darkAt == 0L) darkAt = System.currentTimeMillis()
            return apply(text.read(LiveText.Read("")))
        }
        darkAt = 0
        val masks = listOfNotNull(host.bubble, cover())
        val lines = ScreenText.lines(shot); shot.recycle()
        val read = withContext(Dispatchers.Default) {
            LiveLines.join(lines.filter { l -> masks.none { it.contains((l.left + l.right) / 2 + a.left, (l.top + l.bottom) / 2 + a.top) } }, app::isWord) }
        // пока распознавали, область передвинули или закрыли карточкой
        if (paused || held || veiled || a != area) { print = IntArray(0); return false }
        return apply(text.read(read))
    }
    /** Где сейчас панель: пока её тянут, она может заехать на область. */
    private fun cover(): Rect? = lp?.let { Rect(it.x + ox, it.y + oy, it.x + ox + it.width, it.y + oy + it.height) }

    private suspend fun apply(s: LiveText.Step): Boolean {
        val p = panel ?: return false
        if (s == LiveText.Empty) { gone = true; idleEmpty(p); return false }
        if (s == LiveText.Same) {
            // непроверенное чтение не будит свёрнутую панель: это может быть мусор с фона
            if (text.steady) { gone = false; lastSeen = System.currentTimeMillis(); p.wakeUp() } else idleEmpty(p)
            retry(); return false
        }
        gone = false; lastSeen = System.currentTimeMillis()
        when (s) {
            is LiveText.Typing -> p.phrase(s.text, norms(), "", typing = true)
            is LiveText.Line -> line(s.text, null)
            is LiveText.Fixed -> line(s.text, heard.lastOrNull())
            else -> {}
        }
        return true
    }
    /** Картинка не изменилась. */
    private suspend fun still(): Boolean {
        val s = text.still(); if (s != LiveText.Same) return apply(s)
        if (gone) panel?.let { idleEmpty(it) } else retry()
        return false
    }
    private fun idleEmpty(p: SubtitlePanel) {
        val t = System.currentTimeMillis()
        if (darkAt > 0 && text.shown.isEmpty() && t - darkAt > 5000) p.message("Экран чёрный: это приложение запрещает снимки. Так делают банки и часть видеосервисов.")
        else if (t - lastSeen > if (text.shown.isEmpty()) 9000 else 4000) p.rest()
    }
    private fun retry() { if (failedAt > 0 && !gone && System.currentTimeMillis() - failedAt > 5000) { failedAt = System.currentTimeMillis(); scope.launch { line(text.shown, heard.lastOrNull()) } } }

    private suspend fun norms() = withContext(Dispatchers.IO) { app.store.norms() }

    /** Новая фраза (или [old] прочитана точнее): перевод, подсказки над словами, вопрос. */
    private suspend fun line(t: String, old: Heard?) {
        val p = panel ?: return; val my = ++seq; if (failedAt == 0L) p.calm()       // не вышло в прошлый раз — сообщение висит, пока не выйдет
        val h = (old ?: heard.lastOrNull()?.takeIf { LiveText.same(it.text, t) })?.also { it.text = t; it.translation = "" } ?: Heard(t).also { heard.add(it); if (heard.size > HISTORY) heard.removeAt(0) }
        val have = norms(); val ready = app.translator.ready(t)
        if (my != seq) return
        if (ready != null) { h.translation = ready; failedAt = 0; p.calm(); p.phrase(t, have, ready); after(t, my); return }
        // перевод обычно приходит за четверть секунды: до тех пор на панели прежняя фраза — меньше мелькания
        val slow = scope.launch { delay(280); if (my == seq) panel?.phrase(t, have, "") }
        scope.launch {
            try {
                val tr = app.translator.text(t); h.translation = tr; slow.cancel()
                if (my == seq) { failedAt = 0; panel?.calm(); panel?.phrase(t, have, tr); after(t, my) }            // пока переводили, фраза могла смениться
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { slow.cancel(); if (my == seq) { failedAt = System.currentTimeMillis(); panel?.phrase(t, have, ""); panel?.message(e.message ?: "Не получилось перевести") } }
        }
    }
    private fun after(t: String, my: Int) { if (prefs.liveHints) tips(my); if (prefs.liveQuiz) question(t, my) }

    private fun tips(my: Int) {
        val words = panel?.unknown.orEmpty(); if (words.isEmpty()) return
        scope.launch { try { val m = app.translator.hints(words); if (my == seq) panel?.hints(m) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Live", "hints", e) } }
    }

    /** Слово, которое пора повторить, встретилось в субтитрах. */
    private fun question(t: String, my: Int) {
        if (editor != null || panel?.asking == true) return
        scope.launch {
            val pool = withContext(Dispatchers.IO) { app.store.quizPool() }; val time = now()
            val c = withContext(Dispatchers.Default) { InGame.pick(t, pool.map { InGame.Card(it.id, it.term, it.base, it.p.state) }, asked, time, askedLast, app.phrasals) } ?: return@launch
            val w = pool.first { it.id == c.id }; val p = panel
            if (my != seq || p == null || w.translation.isBlank()) return@launch
            asked[w.term.trim().lowercase()] = time; askedLast = time
            p.ask(SubtitlePanel.InGameQuestion(w.term, w.translation) { r -> scope.launch(Dispatchers.IO) { app.store.answer(w.id, r) } }, InGame.SHOW_FOR)
        }
    }

    // ------------------------------------------------------------------ место панели

    private fun limits() = 306.px().coerceAtMost(seen[0] - 2 * pad) to seen[0] - 2 * pad
    private fun saved() = (if (wide()) prefs.panelLand else prefs.panelPort).split(',').mapNotNull { it.toFloatOrNull() }
    private fun width(): Int { val (lo, hi) = limits(); return (saved().getOrNull(3)?.let { (it * seen[0]).toInt() } ?: minOf(seen[0] - 24.px(), 560.px())).coerceIn(lo, hi) }

    private var spot: Spot? = null; private var left = 0; private var span = 0
    private var ox = 0; private var oy = 0            // на сколько система сдвигает наши окна (вырез, полосы)
    private var shrink: Job? = null
    private var grabbed: IntArray? = null; private var from = 0

    /** Восстановить место из настроек; его нет — вплотную к области. */
    private fun layout(update: Boolean) {
        val p = panel ?: return; val s = saved(); span = width()
        left = (s.getOrNull(1)?.let { (it * seen[0]).toInt() } ?: ((seen[0] - span) / 2)).coerceIn(pad, maxOf(pad, seen[0] - pad - span))
        val a = around(); val h = measure(p, span)
        val old = s.getOrNull(2)?.let { Spot((s[0]) > 0.5f, (it * seen[1]).toInt()) }
        spot = if (old == null) Spot.near(seen[1], a.top, a.bottom, h, gap, pad)
            else old.fit(seen[1], a.top, a.bottom, true, h, gap, pad).let { (y, _) -> Spot.drop(seen[1], a.top, a.bottom, beside(a), y, h, gap, pad) }
        put(update)
    }
    /** Область; пока её не выбрали — низ экрана, где она обычно и окажется. */
    private fun around() = area ?: Rect(0, (seen[1] * 0.8f).toInt(), seen[0], seen[1] - pad)
    private fun beside(a: Rect) = left + span <= a.left - gap || left >= a.right + gap
    private fun measure(p: SubtitlePanel, w: Int): Int { p.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(seen[1], View.MeasureSpec.AT_MOST)); return p.measuredHeight }

    private fun put(update: Boolean) {
        val p = panel ?: return; val l = lp ?: return; val s = spot ?: return
        val a = around(); val w = if (p.resting) 72.px() else span
        val (y, h) = s.fit(seen[1], a.top, a.bottom, beside(a), measure(p, w), gap, pad)
        l.width = w; l.height = h; l.x = left + (span - w) / 2 - ox; l.y = y - oy
        if (update && p.isAttachedToWindow) wm.updateViewLayout(p, l)
    }
    /** Проверить, туда ли система поставила окно, и поправить. */
    private fun origin(p: SubtitlePanel) {
        val l = lp ?: return; val at = IntArray(2); p.getLocationOnScreen(at); val x = at[0] - l.x; val y = at[1] - l.y
        if ((x != ox || y != oy) && abs(x) < 200 && abs(y) < 200) { ox = x; oy = y; put(true) }
    }

    override fun resized(now: Boolean) {
        val p = panel ?: return; val l = lp ?: return
        if (grabbed != null) return
        shrink?.cancel()
        // короче стала — подождём: следующая фраза может быть длинной, и панель не будет прыгать
        if (!now && !p.resting && l.width == span && measure(p, span) < l.height) { shrink = scope.launch { delay(2500); put(true) } } else put(true)
    }

    override fun drag(dx: Int, dy: Int, done: Boolean) {
        val p = panel ?: return; val l = lp ?: return
        val g = grabbed ?: intArrayOf(left, l.y + oy, l.height).also { grabbed = it; shrink?.cancel() }
        val w = if (p.resting) 72.px() else span
        left = (g[0] + dx).coerceIn(pad - (span - w) / 2, maxOf(pad, seen[0] - pad - span) + (span - w) / 2)
        val y = (g[1] + dy).coerceIn(pad, maxOf(pad, seen[1] - pad - g[2]))
        if (!done) { l.x = left + (span - w) / 2 - ox; l.y = y - oy; wm.updateViewLayout(p, l); return }
        grabbed = null; left = left.coerceIn(pad, maxOf(pad, seen[0] - pad - span))
        val a = around(); spot = Spot.drop(seen[1], a.top, a.bottom, beside(a), y, g[2], gap, pad)
        put(true); keep()
    }
    override fun widen(dx: Int, done: Boolean) {
        if (from == 0) from = span
        val (lo, hi) = limits(); val mid = left + span / 2
        span = (from + 2 * dx).coerceIn(lo, hi); left = (mid - span / 2).coerceIn(pad, maxOf(pad, seen[0] - pad - span))
        put(true); if (!done) return
        from = 0; val a = around(); val l = lp ?: return
        spot = Spot.drop(seen[1], a.top, a.bottom, beside(a), l.y + oy, l.height, gap, pad); put(true); keep()
    }
    private fun keep() {
        val s = spot ?: return
        val v = "${if (s.up) 1 else 0},${left.toFloat() / seen[0]},${s.edge.toFloat() / seen[1]},${span.toFloat() / seen[0]}"
        if (wide()) prefs.panelLand = v else prefs.panelPort = v
    }

    // ------------------------------------------------------------------ кнопки панели

    /** Карточка слова — на половине экрана, где нет панели. */
    private fun low(): Boolean = (lp?.let { it.y + it.height / 2 } ?: 0) < seen[1] / 2
    override fun word(word: String, sentence: String) = host.showWord(word, sentence, low())
    override fun pause() { paused = !paused; if (!paused) print = IntArray(0); panel?.modes(paused, prefs.liveTrain, prefs.liveHints) }
    override fun speak() { if (text.shown.isNotEmpty()) app.speaker.say(text.shown.replace('\n', ' ')) }
    override fun hints() { prefs.liveHints = !prefs.liveHints; panel?.modes(paused, prefs.liveTrain, prefs.liveHints); if (prefs.liveHints) tips(seq) }
    override fun train() { prefs.liveTrain = !prefs.liveTrain; panel?.modes(paused, prefs.liveTrain, prefs.liveHints) }
    override fun history() { if (heard.isNotEmpty()) host.showHistory(heard.toList()) }
    override fun font(step: Int) { val i = SIZES.indexOfFirst { it >= prefs.liveSize }.let { if (it < 0) SIZES.lastIndex else it }; prefs.liveSize = SIZES[(i + step).coerceIn(0, SIZES.lastIndex)]; panel?.look(prefs.liveSize, prefs.liveBack) }
    override fun back() { prefs.liveBack = (prefs.liveBack + 1) % 4; panel?.look(prefs.liveSize, prefs.liveBack) }
    override fun stop() = close()

    companion object {
        val SIZES = listOf(14, 15, 17, 20, 24, 28)
        private const val HISTORY = 40; private const val COLS = 48; private const val ROWS = 12

        /** Средняя яркость клеток кадра. */
        private fun fingerprint(b: Bitmap): IntArray {
            val w = b.width; val h = b.height; val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
            val sum = IntArray(COLS * ROWS); val n = IntArray(COLS * ROWS)
            for (y in 0 until h step 2) { val r = y * ROWS / h * COLS
                for (x in 0 until w step 2) { val p = px[y * w + x]; val i = r + x * COLS / w; sum[i] += ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10; n[i]++ } }
            return IntArray(sum.size) { if (n[it] == 0) 0 else sum[it] / n[it] }
        }
        /** Кадр тот же: ни одна клетка заметно не изменилась. */
        private fun same(a: IntArray, b: IntArray) = a.size == b.size && a.indices.all { abs(a[it] - b[it]) <= 4 }
    }
}
