package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.khodzhaevn.contextat.App
import io.github.khodzhaevn.contextat.MainActivity
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Плавающая кнопка: нажали — экран замер, слова можно трогать. Удержали — меню с живыми субтитрами.
 * Перетащили вниз — кнопка выключилась.
 */
class BubbleService : Service(), LiveSubtitles.Host {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var projection: MediaProjection? = null
    override var grabber: ScreenGrabber? = null; private set
    private var button: View? = null
    private var place: LayoutParams? = null
    private var overlay: View? = null
    private var trash: View? = null
    private var work: Job? = null
    private lateinit var live: LiveSubtitles
    private val dp get() = resources.displayMetrics.density

    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); wm = getSystemService(WindowManager::class.java); live = LiveSubtitles(this, wm, scope, this) }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        when (i?.action) {
            START -> {
                try {
                    ServiceCompat.startForeground(this, 10, note(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
                    @Suppress("DEPRECATION") val data = i.getParcelableExtra<Intent>("data")
                    if (data == null) { stopSelf(); return START_NOT_STICKY }
                    release()
                    projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(i.getIntExtra("code", 0), data)?.also { p ->
                        p.registerCallback(object : MediaProjection.Callback() {
                            override fun onStop() {        // система забрала разрешение (например, экран погас)
                                if (projection !== p) return
                                val was = live.on; release()
                                if (was) say("Android остановил снимки экрана. Чтобы вернуть субтитры, удерживайте кнопку.", 5000)
                            }
                        }, main)
                        grabber = ScreenGrabber(this, p)
                    }
                    showBubble(); mark(true)
                    scope.launch(Dispatchers.IO) { app.phrasals; app.level("word") }      // словари уровней и глаголов — заранее, чтобы первая фраза не ждала
                    when (i.getStringExtra("then")) { "grab" -> capture(350); "live" -> startLive(350); else -> tip() }
                } catch (e: Exception) { Log.w("Bubble", "start", e); mark(false); stopSelf() }
            }
            GRAB -> capture(450)           // из уведомления: шторка успевает закрыться
            LIVE -> if (live.on) live.close() else startLive(450)
            else -> stopSelf()
        }
        return START_NOT_STICKY            // без разрешения на снимок перезапускать нечего
    }

    private fun release() { live.close(); grabber?.close(); grabber = null; val p = projection; projection = null; try { p?.stop() } catch (_: Exception) {} }

    override fun onDestroy() {
        mark(false); release(); scope.cancel()
        for (v in listOf(button, overlay, trash)) remove(v)
        Updater.soon(this)             // кнопка мешала обновлению
        super.onDestroy()
    }

    private fun remove(v: View?) { if (v != null) try { wm.removeView(v) } catch (_: Exception) {} }

    private fun note(): Notification {
        fun pi(action: String, n: Int) = PendingIntent.getService(this, n, Intent(this, BubbleService::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, App.CH_BUBBLE).setSmallIcon(R.drawable.ic_stat).setOngoing(true).setShowWhen(false)
            .setContentTitle("Кнопка перевода включена").setContentText(if (live.on) "Живые субтитры работают" else "Нажмите — слова на экране, удерживайте — живые субтитры")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Перевести экран", pi(GRAB, 3)).addAction(0, if (live.on) "Без субтитров" else "Субтитры", pi(LIVE, 5)).addAction(0, "Выключить", pi(STOP, 4)).build()
    }

    // ------------------------------------------------------------------ кнопка

    private fun mark(on: Boolean) { running = on; if (!on) subtitles = false; BubbleTile.refresh(this) }

    /** Первые разы объясняем, что умеет кнопка. */
    private fun tip() { if (app.prefs.tips < 2) { app.prefs.tips++; say("Нажмите на кнопку — перевод слов на экране. Удерживайте — живые субтитры.", 5500) } }

    private fun params(w: Int, h: Int, flags: Int) = LayoutParams(w, h, LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (button != null) return
        val size = (54 * dp).toInt()
        val v = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xF01A2230.toInt()); setStroke((1.5f * dp).toInt(), 0x807CB7F0.toInt()) }
            contentDescription = "Перевести экран"
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_mark) }, FrameLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt(), Gravity.CENTER))
        }
        val m = resources.displayMetrics; val pr = app.prefs
        val lp = params(size, size, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (pr.bubbleX in 0..m.widthPixels - size) pr.bubbleX else m.widthPixels - size - (6 * dp).toInt()
            y = if (pr.bubbleY in 0..m.heightPixels - size) pr.bubbleY else m.heightPixels / 3
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false; var over = false; var held = false
        val hold = Runnable { held = true; v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); openMenu() }
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; over = false; held = false; main.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong()); v.animate().alpha(1f).setDuration(80).start(); true }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && !held && hypot(e.rawX - downX, e.rawY - downY) > slop) { moved = true; main.removeCallbacks(hold); showTrash(true) }
                    if (moved) {
                        lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt(); wm.updateViewLayout(v, lp)
                        val d = resources.displayMetrics
                        val now = abs(e.rawX - d.widthPixels / 2) < 70 * dp && e.rawY > d.heightPixels - 130 * dp
                        if (now != over) { over = now; if (now) v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); trash?.animate()?.scaleX(if (now) 1.2f else 1f)?.scaleY(if (now) 1.2f else 1f)?.setDuration(120)?.start() }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    showTrash(false); main.removeCallbacks(hold)
                    if (held) fade(v)
                    else if (over) stopSelf()
                    else if (!moved && e.actionMasked == MotionEvent.ACTION_UP) { v.performClick(); capture(0) }
                    else { snap(v, lp); fade(v) }
                    true
                }
                else -> false
            }
        }
        wm.addView(v, lp); button = v; place = lp; fade(v)
    }

    /** К ближнему краю и внутрь экрана. */
    private fun snap(v: View, lp: LayoutParams) {
        val m = resources.displayMetrics; val pad = (6 * dp).toInt(); val size = lp.width
        lp.x = if (lp.x + size / 2 < m.widthPixels / 2) pad else m.widthPixels - size - pad
        lp.y = lp.y.coerceIn(pad, (m.heightPixels - size - pad).coerceAtLeast(pad))
        // значок в области субтитров закрывал бы текст — отодвигается за её край
        live.area?.let { a -> if (live.on && lp.x < a.right && lp.x + size > a.left && lp.y < a.bottom && lp.y + size > a.top) lp.y = if (a.top - size - pad >= pad) a.top - size - pad else minOf(a.bottom + pad, m.heightPixels - size - pad) }
        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
        app.prefs.bubbleX = lp.x; app.prefs.bubbleY = lp.y
    }
    private fun fade(v: View) { v.animate().alpha(0.55f).setStartDelay(1800).setDuration(400).withEndAction { v.animate().startDelay = 0 }.start() }

    private fun showTrash(on: Boolean) {
        if (on == (trash != null)) return
        if (!on) { remove(trash); trash = null; return }
        val v = toastView(this, "Отпустите здесь, чтобы выключить")
        wm.addView(v, params(WordCard.WRAP, WordCard.WRAP, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = (48 * dp).toInt() })
        trash = v
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (overlay != null) closeOverlay()      // повернули — снимок уже не совпадает с экраном
        button?.let { b -> place?.let { snap(b, it) } }
        if (live.on) scope.launch { delay(350); try { live.turned() } catch (e: Exception) { Log.w("Bubble", "turn", e); live.close() } }
    }

    // ------------------------------------------------------------------ слой на весь экран: снимок, рамка, карточка, меню

    private fun showFull(v: View, hideBubble: Boolean) {
        overlay = v; if (hideBubble) button?.visibility = View.INVISIBLE
        wm.addView(v, whole(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, 0))
    }
    /** Окно считает координаты от угла экрана, а не от строки состояния. */
    private fun whole(w: Int, h: Int, flags: Int) = params(w, h, flags or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) { layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; fitInsetsTypes = 0 }
        else if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private fun closeOverlay() {
        remove(overlay); overlay = null
        live.veil(false); live.hold(false)
        button?.let { it.visibility = View.VISIBLE; it.alpha = 1f; fade(it) }
    }

    private fun ask(then: String) = startActivity(Intent(this, ConsentActivity::class.java).putExtra("then", then).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** Снимок экрана без нашей кнопки и панели; [show] открывает по нему слой или ничего. */
    private fun freeze(wait: Long, then: String, show: suspend (Bitmap) -> View?) {
        if (overlay != null || work?.isActive == true) return
        val g = grabber ?: return ask(then)
        work = scope.launch {
            try {
                live.veil(true); button?.visibility = View.INVISIBLE
                delay(maxOf(wait, 90))            // кнопка успевает исчезнуть с экрана
                val shot = g.grab()
                if (shot == null) say("Система не отдала снимок экрана. Попробуйте ещё раз.") else show(shot)?.let { showFull(it, true) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("Bubble", "freeze", e); say("Не получилось: ${e.message}") }
            finally { if (overlay == null) closeOverlay() }
        }
    }

    private fun capture(wait: Long) = freeze(wait, "grab") { shot ->
        val blocks = ScreenText.read(shot)
        if (blocks.isEmpty()) { say("Английского текста не вижу. Если экран был чёрным, приложение запрещает снимки."); null }
        else WordsOverlay(this, shot, blocks, scope, ::closeOverlay)
    }

    private fun openMenu() {
        val b = button ?: return
        if (overlay != null || work?.isActive == true) return
        val at = IntArray(2).also { b.getLocationOnScreen(it) }
        fun item(icon: Int, name: String, act: () -> Unit) = Triple(icon, name) { closeOverlay(); act() }
        val v = Layer(this, 0x66000000, scope, ::closeOverlay)
        live.hold(true); showFull(v, false)
        v.menu(listOfNotNull(
            if (live.on) item(R.drawable.ic_close, "Выключить субтитры") { live.close() } else item(R.drawable.ic_subs, "Живые субтитры") { startLive(150) },
            if (live.zone != null) item(R.drawable.ic_zone, "Другая область") { pickZone() } else null,
            item(R.drawable.ic_words, "Открыть ContexTAT") { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            item(R.drawable.ic_power, "Убрать кнопку") { stopSelf() }), at[0], at[1], b.width)
    }

    // ------------------------------------------------------------------ живые субтитры

    private fun startLive(wait: Long) {
        if (grabber == null) ask("live")
        else if (live.zone == null) pickZone(wait)
        else try { live.start(); button?.let { b -> place?.let { snap(b, it) } } }
        catch (e: Exception) { Log.w("Bubble", "live", e); live.close(); say("Субтитры не включились. Уберите кнопку и включите её снова.") }
    }

    override fun pickZone() = pickZone(0)
    private fun pickZone(wait: Long) = freeze(wait, "live") { shot ->
        val blocks = try { ScreenText.read(shot) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        ZonePicker(this, shot, live.zone ?: ZonePicker.guess(blocks, shot.width, shot.height), done = { z -> live.zone = z; closeOverlay(); startLive(0) }, cancel = ::closeOverlay)
    }

    override val bubble: Rect? get() = button?.takeIf { it.isShown }?.let { b -> IntArray(2).let { b.getLocationOnScreen(it); Rect(it[0], it[1], it[0] + b.width, it[1] + b.height) } }
    override fun params(w: Int, h: Int) = whole(w, h, LayoutParams.FLAG_NOT_FOCUSABLE)
    override fun showWord(word: String, sentence: String, low: Boolean) = onLayer { it.word(word, sentence, low) }
    override fun showHistory(lines: List<LiveSubtitles.Heard>) { val have = app.store.norms(); onLayer { it.history(lines, have) } }
    private fun onLayer(fill: (Layer) -> Unit) {
        if (overlay != null || work?.isActive == true) return
        val v = Layer(this, 0x66000000, scope, ::closeOverlay)
        live.hold(true); showFull(v, false); fill(v)
    }
    override fun liveChanged() { subtitles = live.on; if (running) getSystemService(NotificationManager::class.java).notify(10, note()) }

    private fun say(text: String, ms: Long = 3200) {
        val v = toastView(this, text)
        wm.addView(v, params(WordCard.WRAP, WordCard.WRAP, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = (72 * dp).toInt() })
        main.postDelayed({ remove(v) }, ms)
    }

    companion object {
        const val START = "start"; const val GRAB = "grab"; const val STOP = "stop"; const val LIVE = "live"
        /** Кнопка сейчас на экране. */
        var running by mutableStateOf(false); private set
        /** Живые субтитры включены. */
        var subtitles by mutableStateOf(false); private set
        fun stop(c: Context) { c.stopService(Intent(c, BubbleService::class.java)) }
    }
}
