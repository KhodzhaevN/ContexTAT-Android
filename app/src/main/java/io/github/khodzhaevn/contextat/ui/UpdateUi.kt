package io.github.khodzhaevn.contextat.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.khodzhaevn.contextat.BuildConfig
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.update.Updater
import io.github.khodzhaevn.contextat.update.Updater.State

/** На главном экране — только когда есть что сказать. */
@Composable
fun UpdateCard() {
    val c = LocalContext.current; val p = c.app.prefs; val ok = Updater.permitted; val s = Updater.state
    val r = when (s) { is State.Found -> s.release; is State.Loading -> s.release; is State.Ready -> s.release; is State.Installing -> s.release; is State.Failed -> s.release; else -> null }
    if (r != null) Panel {
        Text("Вышла версия ${r.version}", style = MaterialTheme.typography.titleLarge)
        if (r.news.isNotEmpty()) Text(r.news, style = MaterialTheme.typography.bodyMedium, color = C.muted, modifier = Modifier.padding(top = 6.dp))
        Progress(s, ok, p.autoUpdate)
        if (s is State.Found || s is State.Ready || s is State.Failed) Button(onClick = { if (ok) Updater.installNow(c) else Updater.askPermission(c) }, modifier = Modifier.padding(top = 12.dp), shape = RoundedCornerShape(12.dp)) {
            Text(if (!ok) "Разрешить установку" else if (s is State.Failed) "Попробовать ещё раз" else "Обновить сейчас") }
    }
    // один раз разрешить — и дальше само
    else if (!ok && p.autoUpdate) Panel {
        Text("Обновляться без вас?", style = MaterialTheme.typography.titleLarge)
        Text("Новые версии ContexTAT скачает по Wi-Fi и поставит, когда вы им не пользуетесь. Android попросит один раз разрешить установку: включите переключатель и вернитесь назад.",
            style = MaterialTheme.typography.bodyMedium, color = C.muted, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { Updater.askPermission(c) }, shape = RoundedCornerShape(12.dp)) { Text("Разрешить") }
            TextButton(onClick = { p.autoUpdate = false; Updater.schedule(c) }) { Text("Не нужно") }
        }
    }
}

@Composable
private fun Progress(s: State, ok: Boolean, auto: Boolean) {
    val text = when (s) {
        is State.Loading -> "Скачиваю, ${(s.part * 100).toInt()}%"
        is State.Installing -> "Ставлю. Приложение закроется — это нормально."
        is State.Failed -> s.text
        is State.Ready -> if (!ok) "Скачана. Осталось разрешить ContexTAT установку." else if (auto && Build.VERSION.SDK_INT >= 31) "Скачана. Поставится сама, когда вы закроете приложение и уберёте кнопку перевода." else "Скачана. Слова и настройки останутся."
        is State.Found -> if (auto) "Скачается сама, когда будет Wi-Fi." else "Слова и настройки останутся."
        State.Checking -> "Проверяю…"
        State.Latest -> "Стоит последняя версия"
        State.Idle -> ""
    }
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = if (s is State.Failed) C.warn else if (s == State.Latest) C.good else C.dim, modifier = Modifier.padding(top = 6.dp))
    if (s is State.Loading) LinearProgressIndicator(progress = { s.part }, modifier = Modifier.padding(top = 10.dp).fillMaxWidth(), color = C.accent, trackColor = C.soft)
}

@Composable
fun UpdateSettings() {
    val c = LocalContext.current; val p = c.app.prefs; val ok = Updater.permitted; val s = Updater.state
    Panel(pad = 0.dp) {
        SwitchRow("Обновлять приложение", if (Build.VERSION.SDK_INT >= 31) "скачивает по Wi-Fi и ставит, когда вы им не пользуетесь" else "скачивает по Wi-Fi; установку Android попросит подтвердить", p.autoUpdate) {
            p.autoUpdate = it; Updater.schedule(c); if (it && !ok) Updater.askPermission(c) }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp)) {
            Text("Сейчас ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = C.dim)
            Progress(s, ok, p.autoUpdate)
            Row {
                if (!ok) TextButton(onClick = { Updater.askPermission(c) }, contentPadding = PaddingValues(end = 16.dp)) { Text("Разрешить установку") }
                else if (s is State.Found || s is State.Ready || s is State.Failed && s.release != null) TextButton(onClick = { Updater.installNow(c) }, contentPadding = PaddingValues(end = 16.dp)) { Text("Обновить сейчас") }
                else if (s !is State.Checking && s !is State.Loading && s !is State.Installing) TextButton(onClick = { Updater.checkNow(c) }, contentPadding = PaddingValues(end = 16.dp)) { Text("Проверить обновления") }
            }
        }
    }
}
