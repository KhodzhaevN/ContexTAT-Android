package io.github.khodzhaevn.contextat.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.khodzhaevn.contextat.App
import io.github.khodzhaevn.contextat.BuildConfig
import io.github.khodzhaevn.contextat.Reminder
import io.github.khodzhaevn.contextat.app
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val c = LocalContext.current; val app = c.app; val p = app.prefs
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Настройки", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 4.dp))
        Panel(pad = 0.dp) {
            Pick("Мой уровень", "слова сложнее подсвечиваются на экране", App.LEVELS.dropLast(1).map { it to it }, p.level) { p.level = it }
            SwitchRow("Сохранять слова сразу", "каждое слово, которого вы коснулись", p.autoSave) { p.autoSave = it }
            SwitchRow("Произносить слово", "в карточке и в повторении", p.autoSpeak) { p.autoSpeak = it }
        }
        Panel(pad = 0.dp) {
            SwitchRow("Подсказки над словами", "живые субтитры: перевод над незнакомыми словами, вся фраза — касанием", p.liveHints) { p.liveHints = it }
            SwitchRow("Сначала без перевода", "живые субтитры: перевод фразы открывается касанием", p.liveTrain) { p.liveTrain = it }
            SwitchRow("Вопросы по словам", "слово, которое пора повторить, встретилось в субтитрах — короткий вопрос там же", p.liveQuiz) { p.liveQuiz = it }
        }
        Panel(pad = 0.dp) {
            Pick("Новых слов в день", "сколько новых карточек давать в повторении", listOf(5, 10, 20, 30, 50).map { "$it" to it }, p.dailyNew) { p.dailyNew = it }
            SwitchRow("Напоминать о повторении", "раз в день, если карточки ждут, а вы ещё не повторяли", p.remind) { p.remind = it; Reminder.schedule(c) }
            if (p.remind) Pick("", "", listOf(9, 13, 17, 19, 21).map { "$it:00" to it }, p.remindHour) { p.remindHour = it; Reminder.schedule(c) }
        }
        Offline()
        UpdateSettings()
        Text("ContexTAT ${BuildConfig.VERSION_NAME}. Снимки экрана не сохраняются и никуда не отправляются: текст распознаётся на телефоне. В переводчик уходят только слово и фраза.",
            style = MaterialTheme.typography.bodySmall, color = C.dim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
    }
}

@Composable
private fun <T> Pick(title: String, hint: String, options: List<Pair<String, T>>, now: T, onPick: (T) -> Unit) = Column(Modifier.padding(top = if (title.isEmpty()) 0.dp else 16.dp, bottom = 8.dp)) {
    if (title.isNotEmpty()) { Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 20.dp)); Text(hint, style = MaterialTheme.typography.bodySmall, color = C.dim, modifier = Modifier.padding(horizontal = 20.dp)) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, v) in options) FilterChip(selected = v == now, onClick = { onPick(v) }, label = { Text(label) })
    }
}

@Composable
private fun Offline() {
    val app = LocalContext.current.app; val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { ready = app.translator.offlineReady() }
    Panel {
        Text("Перевод без интернета", style = MaterialTheme.typography.bodyLarge)
        Text(if (ready == true) "Модель скачана: без сети переводит она, проще и без списка значений." else if (busy) "Скачиваю модель, около 30 МБ…" else error.ifEmpty { "Модель с английского на русский, около 30 МБ, скачивается один раз." },
            style = MaterialTheme.typography.bodySmall, color = if (ready == true) C.good else if (error.isNotEmpty()) C.warn else C.dim, modifier = Modifier.padding(top = 4.dp))
        if (ready == false && !busy) Button(onClick = { busy = true; error = ""; scope.launch { try { app.translator.downloadOffline(); ready = true } catch (_: Exception) { error = "Не скачалась. Проверьте интернет и попробуйте ещё раз." }; busy = false } },
            modifier = Modifier.padding(top = 12.dp), shape = RoundedCornerShape(12.dp)) { Text("Скачать") }
    }
}
