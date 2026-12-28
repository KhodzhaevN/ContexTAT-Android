package io.github.khodzhaevn.contextat.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Размер всего экрана в его нынешнем положении. Спрашивается у самого экрана: служба без окна узнаёт о повороте с опозданием. */
@Suppress("DEPRECATION")
fun screenSize(c: Context): IntArray { val p = Point(); c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p); return intArrayOf(p.x, p.y) }

/**
 * Снимок экрана по нажатию кнопки — и кадры подряд, пока включены живые субтитры.
 * В остальное время экран не пишется: батарея и игра не страдают.
 */
class ScreenGrabber(private val c: Context, projection: MediaProjection) {
    private val main = Handler(Looper.getMainLooper())
    private var w = 0; private var h = 0; private var dpi = 0
    private var reader: ImageReader
    private val display: VirtualDisplay

    init {
        measure()
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        // (Android 14 разрешает создать экран для снимков один раз — он живёт, пока работает кнопка)
        display = projection.createVirtualDisplay("ContexTAT", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main)
            ?: throw IllegalStateException("система не дала снимать экран")
    }

    private fun measure(): Boolean {
        val (nw, nh) = screenSize(c)
        val changed = nw != w || nh != h
        w = nw; h = nh; dpi = c.resources.configuration.densityDpi
        return changed
    }

    private fun fit() {
        if (measure()) {             // телефон повернули
            display.surface = null
            display.resize(w, h, dpi)
            reader.close(); reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        }
    }

    /** null — система не отдала кадр. */
    suspend fun grab(): Bitmap? {
        stopStream()
        fit()
        val r = reader
        while (r.acquireLatestImage()?.also { it.close() } != null) { /* старые кадры */ }
        val shot = withTimeoutOrNull(2500) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                r.setOnImageAvailableListener({ rd ->
                    val img = try { rd.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
                    rd.setOnImageAvailableListener(null, null)
                    val b = try {
                        val p = img.planes[0]; val row = p.rowStride / p.pixelStride
                        val full = Bitmap.createBitmap(row, img.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(p.buffer) }
                        if (row == img.width) full else Bitmap.createBitmap(full, 0, 0, img.width, img.height).also { full.recycle() }
                    } catch (_: Exception) { null } finally { img.close() }
                    if (cont.isActive) cont.resume(b)
                }, main)
                display.surface = r.surface
            }
        }
        r.setOnImageAvailableListener(null, null)
        display.surface = null
        return shot
    }

    // ------------------------------------------------------------------ кадры подряд

    private val lock = Any()
    private var thread: HandlerThread? = null
    private var held: Image? = null          // самый новый кадр; последний перед тем, как картинка замерла, не теряется
    private var fresh = false

    fun startStream() {
        stopStream(); fit()
        val t = HandlerThread("frames").apply { start() }; thread = t
        val r = reader
        r.setOnImageAvailableListener({ rd ->
            synchronized(lock) {
                val img = if (thread !== t) null else try { rd.acquireLatestImage() } catch (_: Exception) { null }
                if (img != null) { held?.close(); held = img; fresh = true }
            }
        }, Handler(t.looper))
        display.surface = r.surface
    }

    fun stopStream() {
        val t = thread ?: return
        display.surface = null; reader.setOnImageAvailableListener(null, null)
        synchronized(lock) { thread = null; held?.close(); held = null; fresh = false }
        t.quitSafely()
    }

    /** Кусок самого нового кадра; null — с прошлого раза на экране ничего не изменилось. */
    fun latest(area: Rect): Bitmap? = synchronized(lock) {
        val img = held
        if (img == null || !fresh) return null
        fresh = false
        val a = Rect(area); if (!a.intersect(0, 0, img.width, img.height) || a.width() < 8 || a.height() < 8) return null
        try {
            val p = img.planes[0]; val row = p.rowStride / p.pixelStride; val buf = p.buffer.duplicate()
            buf.position(a.top * p.rowStride)
            val rows = minOf(a.height(), buf.remaining() / p.rowStride); if (rows < 8) return null
            val wide = Bitmap.createBitmap(row, rows, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
            Bitmap.createBitmap(wide, a.left, 0, a.width(), rows).also { if (it !== wide) wide.recycle() }
        } catch (_: Exception) { null }
    }

    fun close() { try { stopStream(); display.release(); reader.close() } catch (_: Exception) {} }
}
