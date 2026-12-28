package io.github.khodzhaevn.contextat.sync

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import io.github.khodzhaevn.contextat.App
import io.github.khodzhaevn.contextat.core.Progress
import org.json.JSONArray
import org.json.JSONObject

/**
 * Дверь для читалки EchoReaderTAT на этом же телефоне: она отдаёт слова из книг и свои ответы в карточках,
 * а обратно получает прогресс этих слов. Другим приложениям не отвечает.
 */
class ReaderProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "words" || callingPackage !in READERS) return null
        val app = context?.applicationContext as? App ?: return null
        val list = JSONArray(extras?.getString("words") ?: return null)
        val out = JSONObject()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val p = o.optDouble("srs", 0.0).takeIf { it > 0 }?.let {
                Progress(if (o.optDouble("interval") > 0) "review" else "learning", 0, o.optDouble("interval"), due = o.optDouble("due"), srs = it) }
            val w = app.store.fromReader(o.optString("term"), o.optString("tr"), o.optString("ex"), o.optString("source"), o.optDouble("created"), p) ?: continue
            out.put(o.optString("term"), JSONObject().put("srs", w.p.srs).put("state", w.p.state).put("interval", w.p.interval).put("due", w.p.due).put("tr", w.translation))
        }
        app.prefs.readerAt = System.currentTimeMillis()
        return Bundle().apply { putString("words", out.toString()) }
    }

    override fun query(uri: Uri, a: Array<out String>?, b: String?, c: Array<out String>?, d: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, a: String?, b: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, a: String?, b: Array<out String>?) = 0

    private companion object { val READERS = setOf("ru.tolyos.teratts", "ru.tolyos.teratts.debug") }
}
