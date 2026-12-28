package io.github.khodzhaevn.contextat

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import io.github.khodzhaevn.contextat.sync.WifiLink
import io.github.khodzhaevn.contextat.ui.AppTheme
import io.github.khodzhaevn.contextat.ui.C
import io.github.khodzhaevn.contextat.ui.ReviewScreen
import io.github.khodzhaevn.contextat.ui.SettingsScreen
import io.github.khodzhaevn.contextat.ui.SyncScreen
import io.github.khodzhaevn.contextat.ui.TodayScreen
import io.github.khodzhaevn.contextat.ui.WordsScreen
import io.github.khodzhaevn.contextat.update.Updater

class MainActivity : ComponentActivity() {
    private var page by mutableIntStateOf(0)
    private var reviewing by mutableStateOf(false)

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (s == null) open(intent) else { page = s.getInt("page"); reviewing = s.getBoolean("reviewing") }
        setContent { AppTheme {
            if (reviewing) { BackHandler { leaveReview() }; ReviewScreen(onClose = { leaveReview() }) }
            else {
                BackHandler(page != 0) { page = 0 }
                Scaffold(containerColor = C.bg, bottomBar = {
                    NavigationBar(containerColor = C.card) {
                        for ((i, t) in listOf("Сегодня" to R.drawable.ic_today, "Слова" to R.drawable.ic_words, "Компьютер" to R.drawable.ic_sync, "Настройки" to R.drawable.ic_settings).withIndex())
                            NavigationBarItem(selected = page == i, onClick = { page = i }, icon = { Icon(painterResource(t.second), contentDescription = null) }, label = { Text(t.first) },
                                colors = NavigationBarItemDefaults.colors(indicatorColor = C.soft, selectedIconColor = C.accent, selectedTextColor = C.text, unselectedIconColor = C.muted, unselectedTextColor = C.muted))
                    }
                }) { pad -> Box(Modifier.fillMaxSize().padding(pad)) { when (page) {
                    0 -> TodayScreen(onReview = { reviewing = true }, onSync = { page = 2 })
                    1 -> WordsScreen()
                    2 -> SyncScreen()
                    else -> SettingsScreen()
                } } }
            }
        } }
    }

    private fun leaveReview() { reviewing = false; app.sync.soon() }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("page", page); o.putBoolean("reviewing", reviewing) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i) }

    private fun open(i: Intent?) {
        if (i?.getBooleanExtra("review", false) == true) reviewing = true
        if (i?.getBooleanExtra("update", false) == true) { page = 0; reviewing = false; Updater.installNow(this) }     // из уведомления «готов к установке»
        i?.data?.toString()?.let { pair(it) }
    }

    /** Код с компьютера: из сканера, из обычной камеры или вставленный текстом. */
    fun pair(link: String) {
        val p = WifiLink.parse(link)
        if (p == null) { Toast.makeText(this, "Это не код ContexTAT. На компьютере: раздел «Телефон» → «Домашний Wi-Fi»", Toast.LENGTH_LONG).show(); return }
        with(app.prefs) { pcName = p.name; pcHosts = p.hosts.joinToString(","); pcPort = p.port; pcKey = p.key; pcAt = 0 }
        page = 2; reviewing = false
        app.sync.soon()
    }

    override fun onStart() { super.onStart(); shown = true; app.sync.soon() }
    override fun onStop() { super.onStop(); shown = false; app.sync.soon() }

    companion object {
        /** Главное окно приложения на экране. */
        var shown = false; private set
    }
}
