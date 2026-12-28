package io.github.khodzhaevn.contextat.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.capture.BubbleService
import io.github.khodzhaevn.contextat.capture.ConsentActivity
import io.github.khodzhaevn.contextat.days
import io.github.khodzhaevn.contextat.plural
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun TodayScreen(onReview: () -> Unit, onSync: () -> Unit) {
    val c = LocalContext.current; val app = c.app
    val rev by app.store.rev.collectAsState()
    class Data(val due: Int, val done: Int, val streak: Int, val total: Int, val learned: Int)
    var d by remember { mutableStateOf<Data?>(null) }
    LaunchedEffect(rev, app.prefs.dailyNew) { d = withContext(Dispatchers.IO) { app.store.run { Data(due(app.prefs.dailyNew).size, reviewedToday(), streak(), count(), learned()) } } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val x = d
        Panel {
            if (x == null) { Box(Modifier.height(132.dp)) } else if (x.total == 0) {
                Text("Словарь пока пуст", style = MaterialTheme.typography.headlineSmall)
                Text("Включите кнопку перевода и поймайте первое слово — или заберите словарь с компьютера.", style = MaterialTheme.typography.bodyLarge, color = C.muted, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
                TextButton(onClick = onSync, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("Связать с компьютером") }
            } else {
                Text(if (x.due > 0) "${x.due} ${plural(x.due, "карточка", "карточки", "карточек")}" else "На сегодня всё", style = MaterialTheme.typography.headlineLarge)
                Text(if (x.due > 0) "ждут повторения" + (if (x.done > 0) ", ${x.done} уже отвечено" else "") else if (x.done > 0) "Отвечено: ${x.done}. Новые карточки придут завтра." else "Поймайте новые слова — завтра будет что повторить.",
                    style = MaterialTheme.typography.bodyLarge, color = C.muted, modifier = Modifier.padding(top = 4.dp))
                if (x.due > 0) Button(onClick = onReview, modifier = Modifier.padding(top = 16.dp).fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) { Text("Повторить") }
            }
        }
        BubbleCard()
        LiveCard()
        if (x != null && x.total > 0) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Number("${x.streak}", if (x.streak == 0) "дней подряд" else "${days(x.streak)} подряд", Modifier.weight(1f))
            Number("${x.total}", plural(x.total, "слово", "слова", "слов"), Modifier.weight(1f))
            Number("${x.learned}", "выучено", Modifier.weight(1f))
        }
        if (app.sync.on) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onSync).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            val bad = app.sync.cloudError.isNotEmpty() || app.sync.pcError.isNotEmpty()
            Dot(if (app.sync.busy) C.accent else if (bad) C.warn else C.good)
            Text(if (app.sync.busy) "Обмениваюсь с компьютером" else if (bad) "Обмен с компьютером не прошёл" else "Словарь общий с компьютером, ${ago(maxOf(app.prefs.cloudAt, app.prefs.pcAt))}",
                style = MaterialTheme.typography.bodyMedium, color = C.muted)
        }
        UpdateCard()
    }
}

@Composable
private fun Number(value: String, label: String, modifier: Modifier) = Column(modifier.clip(RoundedCornerShape(20.dp)).background(C.card).padding(vertical = 16.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, style = MaterialTheme.typography.headlineSmall)
    Text(label, style = MaterialTheme.typography.bodySmall, color = C.dim, maxLines = 1)
}

/** Включить кнопку перевода, а с [then] — сразу и живые субтитры: разрешения спросятся по дороге. */
@Composable
private fun starter(then: String?): () -> Unit {
    val c = LocalContext.current
    var why by remember { mutableStateOf(false) }
    fun start() = c.startActivity(Intent(c, ConsentActivity::class.java).putExtra("then", then))
    val overlay = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (Settings.canDrawOverlays(c)) start() }
    fun next() { if (Settings.canDrawOverlays(c)) start() else why = true }
    // уведомление нужно, чтобы выключить кнопку; откажут — она всё равно работает
    val notes = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { next() }
    if (why) AlertDialog(onDismissRequest = { why = false }, containerColor = C.panel,
        title = { Text("Показ поверх других приложений") },
        text = { Text("Android откроет настройки. Найдите ContexTAT, включите переключатель и вернитесь назад.", style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton(onClick = { why = false; overlay.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}"))) }) { Text("Открыть настройки") } },
        dismissButton = { TextButton(onClick = { why = false }) { Text("Не сейчас") } })
    return { if (Build.VERSION.SDK_INT >= 33) notes.launch(Manifest.permission.POST_NOTIFICATIONS) else next() }
}

/** Перевод субтитров на ходу: включается и отсюда, и из меню кнопки. */
@Composable
private fun LiveCard() {
    val c = LocalContext.current; val on = BubbleService.subtitles; val start = starter("live")
    fun toggle(v: Boolean) { if (v && !BubbleService.running) start() else if (v != on) BubbleService.live(c) }
    Panel(Modifier.clip(RoundedCornerShape(20.dp)).clickable { toggle(!on) }, color = if (on) C.soft else C.card) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_subs), contentDescription = null, tint = C.accent, modifier = Modifier.padding(8.dp).size(24.dp))
            Text("Живые субтитры", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 14.dp).weight(1f))
            Switch(checked = on, onCheckedChange = { toggle(it) })
        }
        if (on) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            How("Тяните панель", "за ручку или любое место, кроме слов")
            How("Коснитесь панели", "кнопки: пауза, прослушать, подсказки над словами, прошлые фразы")
            How("Удерживайте панель", "рамка — откуда читать; размер, фон и ширина перевода")
        } else Text("Перевод реплик и субтитров на ходу. Место, откуда читать, и место перевода выбираете прямо поверх игры или видео.",
            style = MaterialTheme.typography.bodyMedium, color = C.muted, modifier = Modifier.padding(top = 12.dp))
    }
}

/** Главное, ради чего приложение: кнопка поверх игр и программ. */
@Composable
private fun BubbleCard() {
    val c = LocalContext.current; val on = BubbleService.running; val start = starter(null)
    fun toggle(v: Boolean) { if (v) start() else BubbleService.stop(c) }

    Panel(Modifier.clip(RoundedCornerShape(20.dp)).clickable { toggle(!on) }, color = if (on) C.soft else C.card) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_mark), contentDescription = null, modifier = Modifier.size(40.dp))
            Text("Кнопка перевода", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 14.dp).weight(1f))
            Switch(checked = on, onCheckedChange = { toggle(it) })
        }
        if (on) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            How("Нажмите", "экран замрёт, любого слова можно коснуться")
            How("Удерживайте", "меню: живые субтитры, открыть ContexTAT, убрать кнопку")
            How("Перетащите вниз", "кнопка уберётся")
        } else Text("Плавает поверх игр, книг и видео: нажали — экран замер, коснулись слова — увидели перевод.",
            style = MaterialTheme.typography.bodyMedium, color = C.muted, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun How(what: String, then: String) = Column {
    Text(what, style = MaterialTheme.typography.bodyMedium, color = C.text)
    Text(then, style = MaterialTheme.typography.bodyMedium, color = C.muted)
}
