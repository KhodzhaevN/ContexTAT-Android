package io.github.khodzhaevn.contextat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.Srs
import io.github.khodzhaevn.contextat.data.Word
import io.github.khodzhaevn.contextat.data.now
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Повторение: слово с фразой → показать ответ → четыре кнопки с временем до следующей встречи. */
@Composable
fun ReviewScreen(onClose: () -> Unit) {
    val c = LocalContext.current; val app = c.app
    val scope = rememberCoroutineScope()
    var card by remember { mutableStateOf<Word?>(null) }
    var left by remember { mutableIntStateOf(-1) }
    var done by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun next() {
        val (list, wait) = withContext(Dispatchers.IO) { app.store.due(app.prefs.dailyNew) to app.store.nextLearning() }
        // карточку «через минуту» незачем ждать у пустого экрана: показываем сразу
        val early = if (list.isEmpty() && wait != null && wait < 15 * 60) withContext(Dispatchers.IO) { app.store.all().filter { it.p.state != "new" && it.p.state != "review" }.minByOrNull { it.p.due } } else null
        card = list.firstOrNull() ?: early; left = if (early != null) 1 else list.size; open = false; busy = false
        if (app.prefs.autoSpeak) card?.let { app.speaker.say(it.term) }
    }
    LaunchedEffect(Unit) { next() }

    Column(Modifier.fillMaxSize().background(C.bg).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Закончить", tint = C.muted) }
            if (left > 0) {
                LinearProgressIndicator(progress = { done.toFloat() / (done + left) }, modifier = Modifier.weight(1f).height(4.dp), color = C.accent, trackColor = C.panel, drawStopIndicator = {})
                Text("$left", style = MaterialTheme.typography.labelMedium, color = C.muted, modifier = Modifier.padding(start = 14.dp))
            }
        }
        val w = card
        if (left < 0) return@Column
        if (w == null) { Finished(done, onClose); return@Column }

        Column(Modifier.weight(1f).fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = !open) { open = true }
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(w.term, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (w.ipa.isNotEmpty()) Text(w.ipa, style = MaterialTheme.typography.bodyLarge, color = C.dim)
                IconButton(onClick = { app.speaker.say(w.term) }) { Icon(painterResource(R.drawable.ic_speak), contentDescription = "Послушать", tint = C.muted) }
            }
            if (open) {
                Text(w.translation.ifEmpty { "Перевода нет" }, style = MaterialTheme.typography.titleLarge, color = C.accent, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
                if (w.base.isNotEmpty() && w.base != w.term) Text("от ${w.base}", style = MaterialTheme.typography.bodyMedium, color = C.dim, modifier = Modifier.padding(top = 4.dp))
            }
            if (w.context.isNotEmpty()) {
                Spacer(Modifier.height(28.dp))
                Text(marked(w), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                if (open && w.contextTr.isNotEmpty()) Text(w.contextTr, style = MaterialTheme.typography.bodyLarge, color = C.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            }
            if (open) {
                if (w.definition.isNotEmpty()) Text(w.definition, style = MaterialTheme.typography.bodyMedium, color = C.dim, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
                if (w.notes.isNotEmpty()) Text(w.notes, style = MaterialTheme.typography.bodyMedium, color = C.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            }
            if (w.source.isNotEmpty()) Text(w.source, style = MaterialTheme.typography.labelSmall, color = C.dim, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 24.dp))
        }
        if (!open) Button(onClick = { open = true }, modifier = Modifier.padding(16.dp).fillMaxWidth().height(56.dp), shape = RoundedCornerShape(14.dp)) { Text("Показать ответ") }
        else Row(Modifier.padding(horizontal = 12.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val t = now()
            for ((r, label) in Srs.LABELS) Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (r == Srs.GOOD) C.accent else C.panel)
                .clickable(enabled = !busy) { busy = true; scope.launch { withContext(Dispatchers.IO) { app.store.answer(w.id, r) }; done++; next() } }.padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = when (r) { Srs.GOOD -> C.ink; Srs.AGAIN -> C.bad; else -> C.text })
                Text(Srs.human(Srs.schedule(w.p, r, t).due - t), style = MaterialTheme.typography.labelSmall, color = if (r == Srs.GOOD) C.ink.copy(alpha = 0.7f) else C.dim)
            }
        }
    }
}

/** Фраза, где встретилось слово; само слово — ярче. */
private fun marked(w: Word) = buildAnnotatedString {
    val t = w.context
    val i = sequenceOf(w.term, w.base, w.term.take(maxOf(3, w.term.length - 2))).filter { it.length >= 2 }.map { t.indexOf(it, ignoreCase = true) }.firstOrNull { it >= 0 } ?: -1
    if (i < 0) { append(t); return@buildAnnotatedString }
    var e = i; while (e < t.length && (t[e].isLetter() || t[e] == '\'')) e++
    if (' ' in w.term && t.startsWith(w.term, i, ignoreCase = true)) e = i + w.term.length
    append(t.substring(0, i)); withStyle(SpanStyle(color = C.accent, fontWeight = FontWeight.SemiBold)) { append(t.substring(i, e)) }; append(t.substring(e))
}

@Composable
private fun Finished(done: Int, onClose: () -> Unit) = Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
    Text(if (done > 0) "Готово" else "Повторять нечего", style = MaterialTheme.typography.headlineMedium)
    Text(if (done > 0) "Отвечено: $done. На компьютере эти карточки сегодня тоже не спросят." else "Карточки появятся, когда подойдёт их время.", style = MaterialTheme.typography.bodyLarge, color = C.muted, textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
    Button(onClick = onClose, shape = RoundedCornerShape(14.dp)) { Text("Закрыть") }
}
