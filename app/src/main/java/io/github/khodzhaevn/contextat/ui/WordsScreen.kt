package io.github.khodzhaevn.contextat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.Srs
import io.github.khodzhaevn.contextat.data.Word
import io.github.khodzhaevn.contextat.data.now
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

private fun state(w: Word): Pair<String, Color> = when {
    w.p.state == "new" -> "новое" to C.dim
    w.p.state != "review" -> "учится" to C.warn
    w.p.interval >= 21 -> "выучено" to C.good
    w.p.due <= now() -> "пора" to C.accent
    else -> "через " + Srs.human(w.p.due - now()) to C.dim
}

private fun day(ts: Double): String {
    fun key(c: Calendar) = c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    val t = Calendar.getInstance(); val d = Calendar.getInstance().apply { timeInMillis = (ts * 1000).toLong() }
    if (key(t) == key(d)) return "Сегодня"
    t.add(Calendar.DAY_OF_YEAR, -1); if (key(t) == key(d)) return "Вчера"
    return java.text.SimpleDateFormat(if (t.get(Calendar.YEAR) == d.get(Calendar.YEAR)) "d MMMM" else "d MMMM yyyy", java.util.Locale("ru")).format(d.time)
}

@Composable
fun WordsScreen() {
    val app = LocalContext.current.app
    val rev by app.store.rev.collectAsState()
    var q by remember { mutableStateOf("") }
    var list by remember { mutableStateOf<List<Word>?>(null) }
    var open by remember { mutableStateOf<Word?>(null) }
    LaunchedEffect(rev, q) { list = withContext(Dispatchers.IO) { app.store.all(q) } }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), placeholder = { Text("Слово, перевод или фраза") }, singleLine = true,
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = C.dim) }, shape = RoundedCornerShape(14.dp),
            trailingIcon = if (q.isEmpty()) null else ({ IconButton(onClick = { q = "" }) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Очистить", tint = C.muted) } }))
        val l = list ?: return@Column
        if (l.isEmpty()) Text(if (q.isEmpty()) "Здесь появятся слова с экрана телефона, с компьютера и из книг EchoReaderTAT." else "Ничего не нашлось", style = MaterialTheme.typography.bodyLarge, color = C.muted,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(40.dp))
        val groups = remember(l) { l.groupBy { day(it.created) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            for ((d, ws) in groups) {
                item(key = "d:$d") { Text(d, style = MaterialTheme.typography.labelMedium, color = C.dim, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp)) }
                items(ws, key = { it.id }) { w ->
                    Row(Modifier.fillMaxWidth().clickable { open = w }.padding(horizontal = 20.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(w.term, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(w.translation, style = MaterialTheme.typography.bodyMedium, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val (t, color) = state(w)
                        Text(t, style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
    open?.let { w -> WordSheet(w) { open = null } }
}

@Composable
private fun WordSheet(w: Word, onClose: () -> Unit) {
    val app = LocalContext.current.app
    var tr by remember(w.id) { mutableStateOf(w.translation) }
    var notes by remember(w.id) { mutableStateOf(w.notes) }
    var sure by remember(w.id) { mutableStateOf(false) }
    // правка сохраняется сама, когда лист закрывают
    fun close() { app.store.update(w.id, tr.trim(), notes.trim()); onClose() }
    ModalBottomSheet(onDismissRequest = { close() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.card) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(w.term, style = MaterialTheme.typography.headlineMedium)
                    val sub = listOf(w.ipa, if (w.base.isNotEmpty() && w.base != w.term) "от ${w.base}" else "").filter { it.isNotEmpty() }.joinToString("  ")
                    if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = C.dim)
                }
                IconButton(onClick = { app.speaker.say(w.term) }) { Icon(painterResource(R.drawable.ic_speak), contentDescription = "Послушать", tint = C.accent) }
            }
            OutlinedTextField(tr, { tr = it }, Modifier.fillMaxWidth(), label = { Text("Перевод") }, shape = RoundedCornerShape(12.dp))
            if (w.context.isNotEmpty()) Column {
                Text(w.context, style = MaterialTheme.typography.bodyLarge)
                if (w.contextTr.isNotEmpty()) Text(w.contextTr, style = MaterialTheme.typography.bodyLarge, color = C.muted, modifier = Modifier.padding(top = 4.dp))
            }
            if (w.definition.isNotEmpty()) Text(w.definition, style = MaterialTheme.typography.bodyMedium, color = C.muted)
            OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Заметка") }, shape = RoundedCornerShape(12.dp))
            HorizontalDivider(color = C.line)
            val (t, color) = state(w)
            Text(t + (if (w.p.reps > 0) ", ответов: ${w.p.reps}" else "") + (if (w.source.isNotEmpty()) "\n${w.source}" else ""), style = MaterialTheme.typography.bodySmall, color = if (w.p.state == "new") C.dim else color)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { close() }, shape = RoundedCornerShape(12.dp)) { Text("Готово") }
                TextButton(onClick = { if (sure) { app.store.delete(w.id); onClose() } else sure = true }) { Text(if (sure) "Точно удалить? И на компьютере" else "Удалить", color = C.bad) }
            }
        }
    }
}
