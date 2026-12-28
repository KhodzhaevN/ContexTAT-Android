package io.github.khodzhaevn.contextat.capture

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.TextPick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Пункт «Перевести в ContexTAT» в меню выделенного текста: в браузере, почте, читалке — без снимка экрана. */
class SelectionActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val text = (intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString()?.trim().orEmpty().take(1500)
        val words = TextPick.WORD.findAll(text).take(2).count()
        if (words == 0) { finish(); return }
        val v = Layer(this, 0x66000000, lifecycleScope, ::finish)
        setContentView(v)
        lifecycleScope.launch {
            if (words == 1) v.word(TextPick.clean(text), "", true)
            else v.phrase(text, withContext(Dispatchers.IO) { app.store.norms() })
        }
    }
}
