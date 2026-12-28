package io.github.khodzhaevn.contextat.capture

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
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

/** Плавающая кнопка: нажали — экран замер, слова можно трогать. Перетащили вниз — кнопка выключилась. */
class BubbleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var projection: MediaProjection? = null
    private var grabber: ScreenGrabber? = null
    private var bubble: View? = null
    private var place: LayoutParams? = null
    private var overlay: View? = null
    private var trash: View? = null
    private var work: Job? = null
    private val dp get() = resources.displayMetrics.density

    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); wm = getSystemService(WindowManager::class.java) }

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
                            override fun onStop() { if (projection === p) release() }        // система забрала разрешение (например, экран погас)
                        }, main)
                        grabber = ScreenGrabber(this, p)
                    }
                    showBubble(); running = true
                    if (i.getBooleanExtra("grab", false)) capture(350)
                } catch (e: Exception) { Log.w("Bubble", "start", e); running = false; stopSelf() }
            }
            GRAB -> capture(450)           // из уведомления: шторка успевает закрыться
            else -> stopSelf()
        }
        return START_NOT_STICKY            // без разрешения на снимок перезапускать нечего
    }

    private fun release() { grabber?.close(); grabber = null; val p = projection; projection = null; try { p?.stop() } catch (_: Exception) {} }

    override fun onDestroy() {
        running = false; scope.cancel(); release()
        for (v in listOf(bubble, overlay, trash)) remove(v)
        super.onDestroy()
    }

    private fun remove(v: View?) { if (v != null) try { wm.removeView(v) } catch (_: Exception) {} }

    private fun note(): Notification {
        fun pi(action: String, n: Int) = PendingIntent.getService(this, n, Intent(this, BubbleService::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, App.CH_BUBBLE).setSmallIcon(R.drawable.ic_stat).setOngoing(true).setShowWhen(false)
            .setContentTitle("Кнопка перевода включена").setContentText("Нажмите её поверх игры или приложения")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Перевести экран", pi(GRAB, 3)).addAction(0, "Выключить", pi(STOP, 4)).build()
    }

    // ------------------------------------------------------------------ кнопка

    private fun params(w: Int, h: Int, flags: Int) = LayoutParams(w, h, LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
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
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false; var over = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false; over = false; v.animate().alpha(1f).setDuration(80).start(); true }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && hypot(e.rawX - downX, e.rawY - downY) > slop) { moved = true; showTrash(true) }
                    if (moved) {
                        lp.x = startX + (e.rawX - downX).toInt(); lp.y = startY + (e.rawY - downY).toInt(); wm.updateViewLayout(v, lp)
                        val d = resources.displayMetrics
                        val now = abs(e.rawX - d.widthPixels / 2) < 70 * dp && e.rawY > d.heightPixels - 130 * dp
                        if (now != over) { over = now; if (now) v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); trash?.animate()?.scaleX(if (now) 1.2f else 1f)?.scaleY(if (now) 1.2f else 1f)?.setDuration(120)?.start() }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    showTrash(false)
                    if (over) stopSelf()
                    else if (!moved && e.actionMasked == MotionEvent.ACTION_UP) { v.performClick(); capture(0) }
                    else { snap(v, lp); fade(v) }
                    true
                }
                else -> false
            }
        }
        wm.addView(v, lp); bubble = v; place = lp; fade(v)
    }

    /** К ближнему краю и внутрь экрана. */
    private fun snap(v: View, lp: LayoutParams) {
        val m = resources.displayMetrics; val pad = (6 * dp).toInt(); val size = lp.width
        lp.x = if (lp.x + size / 2 < m.widthPixels / 2) pad else m.widthPixels - size - pad
        lp.y = lp.y.coerceIn(pad, (m.heightPixels - size - pad).coerceAtLeast(pad))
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
        bubble?.let { b -> place?.let { snap(b, it) } }
    }

    // ------------------------------------------------------------------ снимок и слова

    private fun capture(wait: Long) {
        if (overlay != null || work?.isActive == true) return
        val g = grabber
        if (g == null) { startActivity(Intent(this, ConsentActivity::class.java).putExtra("grab", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        work = scope.launch {
            try {
                bubble?.visibility = View.INVISIBLE
                delay(maxOf(wait, 90))            // кнопка успевает исчезнуть с экрана
                val shot = g.grab()
                if (shot == null) { say("Система не отдала снимок экрана. Попробуйте ещё раз."); return@launch }
                val blocks = ScreenText.read(shot)
                if (blocks.isEmpty()) { say("Английского текста не вижу. Если экран был чёрным, приложение запрещает снимки."); return@launch }
                val v = WordsOverlay(this@BubbleService, shot, blocks, scope, ::closeOverlay)
                wm.addView(v, params(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or LayoutParams.FLAG_HARDWARE_ACCELERATED).apply {
                    gravity = Gravity.TOP or Gravity.START
                    if (Build.VERSION.SDK_INT >= 30) { layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; fitInsetsTypes = 0 }
                    else if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                })
                overlay = v
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("Bubble", "capture", e); say("Не получилось: ${e.message}") }
            finally { if (overlay == null) bubble?.let { it.visibility = View.VISIBLE; fade(it) } }
        }
    }

    private fun closeOverlay() {
        remove(overlay); overlay = null
        bubble?.let { it.visibility = View.VISIBLE; it.alpha = 1f; fade(it) }
    }

    private fun say(text: String) {
        val v = toastView(this, text)
        wm.addView(v, params(WordCard.WRAP, WordCard.WRAP, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = (72 * dp).toInt() })
        main.postDelayed({ remove(v) }, 3200)
    }

    companion object {
        const val START = "start"; const val GRAB = "grab"; const val STOP = "stop"
        /** Кнопка сейчас на экране. */
        var running by mutableStateOf(false)
        fun stop(c: Context) { c.stopService(Intent(c, BubbleService::class.java)) }
    }
}
