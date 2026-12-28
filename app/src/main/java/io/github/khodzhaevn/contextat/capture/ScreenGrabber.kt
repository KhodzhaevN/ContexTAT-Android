package io.github.khodzhaevn.contextat.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Снимок экрана по нажатию кнопки. Между снимками экран не пишется: батарея и игра не страдают. */
class ScreenGrabber(private val c: Context, projection: MediaProjection) {
    private val main = Handler(Looper.getMainLooper())
    private var w = 0; private var h = 0; private var dpi = 0
    private var reader: ImageReader
    private val display: VirtualDisplay

    init {
        measure()
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        // (Android 14 разрешает создать экран для снимков один раз — он живёт, пока работает кнопка)
        display = projection.createVirtualDisplay("ContexTAT", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main)
            ?: throw IllegalStateException("система не дала снимать экран")
    }

    private fun measure(): Boolean {
        val wm = c.getSystemService(WindowManager::class.java)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        val nw: Int; val nh: Int
        if (Build.VERSION.SDK_INT >= 30) { val b = wm.maximumWindowMetrics.bounds; nw = b.width(); nh = b.height() } else { nw = m.widthPixels; nh = m.heightPixels }
        val changed = nw != w || nh != h
        w = nw; h = nh; dpi = m.densityDpi
        return changed
    }

    /** null — система не отдала кадр. */
    suspend fun grab(): Bitmap? {
        if (measure()) {             // телефон повернули
            display.resize(w, h, dpi)
            reader.close(); reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        }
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

    fun close() { try { display.release(); reader.close() } catch (_: Exception) {} }
}
