package io.github.khodzhaevn.contextat.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.khodzhaevn.contextat.MainActivity
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.core.SyncMerge

/** Общий словарь с программой на ПК: через файл на Google Диске и напрямую по Wi-Fi. */
@Composable
fun SyncScreen() {
    val c = LocalContext.current; val app = c.app; val p = app.prefs; val s = app.sync
    var typing by remember { mutableStateOf(false) }

    fun take(uri: Uri?) {
        if (uri == null) return
        try { c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        catch (_: SecurityException) { Toast.makeText(c, "Этот файл нельзя изменять. Выберите файл на своём Диске", Toast.LENGTH_LONG).show(); return }
        p.cloudName = try { c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (_: Exception) { null } ?: SyncMerge.FILE_NAME
        p.cloudUri = uri.toString(); p.cloudAt = 0
        s.soon()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { take(it) }
    val make = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { take(it) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Общий словарь", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 4.dp))
        Text("Слова и повторения одни на телефоне и компьютере. Можно включить оба способа.", style = MaterialTheme.typography.bodyLarge, color = C.muted, modifier = Modifier.padding(horizontal = 4.dp))

        Panel {
            Text("Google Диск", style = MaterialTheme.typography.titleLarge)
            if (p.cloudUri.isEmpty()) {
                Hint("Работает откуда угодно, компьютер может быть выключен.\n\n1. На компьютере: ContexTAT → «Телефон» → «Включить».\n2. Здесь нажмите «Выбрать файл», откройте Google Диск и найдите ${SyncMerge.FILE_NAME}.")
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pick.launch(arrayOf("*/*")) }, shape = RoundedCornerShape(12.dp)) { Text("Выбрать файл") }
                    TextButton(onClick = { make.launch(SyncMerge.FILE_NAME) }) { Text("Создать новый") }
                }
            } else {
                State(s.busy, s.cloudError, if (p.cloudAt == 0L) "Ещё не обменивались" else "Обновлено ${ago(p.cloudAt)}")
                Hint(p.cloudName)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.cloudError.isNotEmpty()) TextButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text("Выбрать заново") }
                    TextButton(onClick = {
                        try { c.contentResolver.releasePersistableUriPermission(Uri.parse(p.cloudUri), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) {}
                        p.cloudUri = ""
                    }) { Text("Отключить", color = C.bad) }
                }
            }
        }

        Panel {
            Text("Домашний Wi-Fi", style = MaterialTheme.typography.titleLarge)
            if (p.pcKey.isEmpty()) {
                Hint("Без облака: слова идут напрямую, пока ContexTAT открыт на компьютере.\n\nНа компьютере: «Телефон» → «Домашний Wi-Fi» → включите обмен, появится QR-код.")
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        GmsBarcodeScanning.getClient(c, GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()).startScan()
                            .addOnSuccessListener { b -> (c as? MainActivity)?.pair(b.rawValue.orEmpty()) }
                            .addOnFailureListener { Toast.makeText(c, "Сканер не открылся. Скопируйте код на компьютере и вставьте его здесь", Toast.LENGTH_LONG).show(); typing = true }
                    }, shape = RoundedCornerShape(12.dp)) { Text("Сканировать код") }
                    TextButton(onClick = { typing = true }) { Text("Вставить код") }
                }
            } else {
                State(s.busy, s.pcError, if (s.pcAway) "Компьютер сейчас не в сети" else if (p.pcAt == 0L) "Ещё не обменивались" else "Обновлено ${ago(p.pcAt)}", if (s.pcAway || p.pcAt == 0L) C.dim else C.good)
                Hint(p.pcName + if (s.pcAway) "\nПроверьте, что ContexTAT открыт, а телефон и компьютер в одной сети." else "")
                TextButton(onClick = { p.pcKey = ""; p.pcHosts = "" }, modifier = Modifier.padding(top = 8.dp)) { Text("Отключить", color = C.bad) }
            }
        }

        if (s.on) Button(onClick = { s.soon() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text(if (s.busy) "Обмениваюсь…" else "Обменяться сейчас") }

        Panel {
            Text("EchoReaderTAT", style = MaterialTheme.typography.titleLarge)
            if (p.readerAt > 0) State(false, "", "Слова из книг получены ${ago(p.readerAt)}")
            Hint(if (p.readerAt > 0) "Ответы в карточках читалки и здесь засчитываются вместе." else "Если на телефоне стоит читалка EchoReaderTAT свежей версии, слова из книг придут сюда сами: откройте её один раз.")
        }
    }
    if (typing) {
        var text by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { typing = false }, containerColor = C.panel, title = { Text("Код с компьютера") },
            text = { Column { Text("На компьютере нажмите «Скопировать код» и отправьте строку себе на телефон.", style = MaterialTheme.typography.bodyMedium, color = C.muted)
                OutlinedTextField(text, { text = it }, Modifier.padding(top = 12.dp).fillMaxWidth(), placeholder = { Text("contextat://pair?…") }, maxLines = 4) } },
            confirmButton = { TextButton(onClick = { typing = false; (c as? MainActivity)?.pair(text) }, enabled = text.isNotBlank()) { Text("Связать") } },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Отмена") } })
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = C.muted, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun State(busy: Boolean, error: String, ok: String, color: Color = C.good) = Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Dot(if (busy) C.accent else if (error.isNotEmpty()) C.warn else color)
    Text(if (busy) "Обмениваюсь" else error.ifEmpty { ok }, style = MaterialTheme.typography.bodyLarge)
}
