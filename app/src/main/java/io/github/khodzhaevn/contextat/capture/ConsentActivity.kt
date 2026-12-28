package io.github.khodzhaevn.contextat.capture

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/** Прозрачное окно с системным вопросом «Разрешить снимки экрана?». Разрешение живёт, пока включена кнопка. */
class ConsentActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null)
            ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java).setAction(BubbleService.START)
                .putExtra("code", r.resultCode).putExtra("data", data).putExtra("grab", intent.getBooleanExtra("grab", false)))
        finish()
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (s != null) return
        val m = getSystemService(MediaProjectionManager::class.java)
        // Android 14 спрашивает «приложение или весь экран» — нам нужен весь
        ask.launch(if (Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else m.createScreenCaptureIntent())
    }
}
