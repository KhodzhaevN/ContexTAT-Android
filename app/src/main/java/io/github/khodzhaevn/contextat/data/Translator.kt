package io.github.khodzhaevn.contextat.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}

class Entry(val pos: String, val terms: List<String>)

/** Карточка слова: всё, что о нём известно. */
class WordInfo(
    val word: String, val base: String, val translation: String, val entries: List<Entry>, val ipa: String, val audioUrl: String,
    val definition: String, val context: String, val contextTr: String, val hit: String, val offline: Boolean
) {
    /** Главный перевод: значение в этой фразе, иначе самое частое. */
    val best: String get() = hit.ifEmpty { entries.firstOrNull()?.terms?.firstOrNull() ?: translation }
    val pos: String get() = (entries.firstOrNull { hit.isNotEmpty() && hit in it.terms } ?: entries.firstOrNull())?.pos ?: ""

    /** Для словаря: значение здесь и ещё до трёх основных. */
    fun short(): String {
        val out = LinkedHashSet<String>()
        if (hit.isNotEmpty()) out += hit
        for (e in entries) { for (t in e.terms.take(3)) out += t; if (out.size >= 4) break }
        if (out.isEmpty() && translation.isNotEmpty()) out += translation
        return out.take(4).joinToString(", ")
    }
}

class TranslateException(message: String) : Exception(message)

val POS_RU = mapOf("noun" to "сущ.", "verb" to "гл.", "adjective" to "прил.", "adverb" to "нар.", "pronoun" to "мест.", "preposition" to "предл.",
    "conjunction" to "союз", "interjection" to "межд.", "phrase" to "фраза", "phrasal verb" to "фраз. гл.", "abbreviation" to "сокр.")

/** Перевод с английского на русский: Google, запасной MyMemory, а без сети — модель на телефоне. Найденное помнится. */
class Translator(context: Context) {
    private val cache = object : SQLiteOpenHelper(context, "cache.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) = db.execSQL("CREATE TABLE cache (key TEXT PRIMARY KEY, value TEXT, ts REAL)")
        override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {}
    }
    private fun cached(k: String): String? = cache.readableDatabase.rawQuery("SELECT value FROM cache WHERE key=?", arrayOf(k)).use { if (it.moveToFirst()) it.getString(0) else null }
    private fun keep(k: String, v: String) {
        cache.writableDatabase.insertWithOnConflict("cache", null, ContentValues().apply { put("key", k); put("value", v); put("ts", now()) }, SQLiteDatabase.CONFLICT_REPLACE) }

    @Volatile private var pauseUntil = 0L        // Google отказал — минуту не беспокоим

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 4000; c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) ContexTAT")
            val code = c.responseCode
            if (code == 404) return ""
            if (code != 200) throw IOException("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun google(text: String, full: Boolean): JSONObject {
        if (System.currentTimeMillis() < pauseUntil) throw IOException("пауза")
        val dt = if (full) "&dt=t&dt=bd&dt=rm&dt=md" else "&dt=t"
        try { return JSONObject(get("https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=ru&hl=ru&dj=1&ie=UTF-8&oe=UTF-8$dt&q=${enc(text)}")) }
        catch (e: Exception) { if (e.message?.startsWith("HTTP") == true) pauseUntil = System.currentTimeMillis() + 60_000; throw e }
    }
    private fun JSONObject.sentences() = optJSONArray("sentences").items().joinToString("") { it.optString("trans") }
    private fun JSONArray?.items(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotEmpty() }

    private fun myMemory(text: String): String {
        val o = JSONObject(get("https://api.mymemory.translated.net/get?q=${enc(text)}&langpair=en|ru".replace("|", "%7C")))
        if (o.optString("responseStatus") != "200") throw IOException("MyMemory")
        return o.optJSONObject("responseData")?.optString("translatedText").orEmpty()
    }

    // ------------------------------------------------------------------ без интернета

    private val model = TranslateRemoteModel.Builder(TranslateLanguage.RUSSIAN).build()
    private val local by lazy { Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.RUSSIAN).build()) }
    suspend fun offlineReady(): Boolean = try { RemoteModelManager.getInstance().isModelDownloaded(model).await() } catch (_: Exception) { false }
    suspend fun downloadOffline() { local.downloadModelIfNeeded(DownloadConditions.Builder().build()).await() }
    private suspend fun offline(text: String): String? = if (offlineReady()) try { local.translate(text).await() } catch (_: Exception) { null } else null

    // ------------------------------------------------------------------ фраза и слово

    private suspend fun phrase(text: String): Pair<String, Boolean> = withContext(Dispatchers.IO) {
        val t = text.trim(); if (t.isEmpty()) return@withContext "" to false
        cached("t|$t")?.let { return@withContext it to false }
        try { val tr = google(t, false).sentences(); if (tr.isNotEmpty()) { keep("t|$t", tr); return@withContext tr to false } } catch (_: Exception) {}
        offline(t)?.let { return@withContext it to true }
        try { val tr = myMemory(t); if (tr.isNotEmpty()) { keep("t|$t", tr); return@withContext tr to false } } catch (_: Exception) {}
        throw TranslateException("Нет связи. Чтобы переводить без интернета, скачайте модель в настройках ContexTAT.")
    }

    suspend fun text(text: String): String = phrase(text).first

    /** Готовый перевод фразы, если она уже встречалась. */
    suspend fun ready(text: String): String? = withContext(Dispatchers.IO) { cached("t|${text.trim()}") }

    /** Короткий перевод отдельных слов — подсказки над словами. Новые слова переводятся одним запросом. */
    suspend fun hints(words: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        val out = HashMap<String, String>(); val ask = ArrayList<String>()
        for (w in words.map { it.trim().lowercase() }.distinct()) if (w.isNotEmpty()) cached("g|$w")?.let { out[w] = it } ?: ask.add(w)
        if (ask.isEmpty()) return@withContext out
        val (tr, model) = phrase(ask.joinToString("\n")); var lines = tr.split('\n').map { it.trim() }
        if (lines.size != ask.size) lines = ask.map { phrase(it).first }          // сервис склеил строки
        ask.zip(lines).forEach { (w, t) -> val v = t.trimEnd('.').lowercase(); if (v.isNotEmpty() && v != w) { out[w] = v; if (!model) keep("g|$w", v) } }
        out
    }

    private fun stem(w: String) = w.lowercase().let { if (it.length > 4) it.take(maxOf(3, it.length - 2)) else it }

    /** Какое из значений слова стоит в переводе всей фразы. */
    private fun hit(entries: List<Entry>, contextTr: String): String {
        val toks = contextTr.lowercase().split(Regex("\\s+")).map { it.trim { c -> !c.isLetter() } }.filter { it.isNotEmpty() }
        for (e in entries) for (t in e.terms) {
            val first = t.split(' ').firstOrNull().orEmpty()
            if (first.length >= 2 && toks.any { it.startsWith(stem(first)) }) return t
        }
        return ""
    }

    suspend fun word(word: String, context: String): WordInfo = coroutineScope {
        val w = word.trim(); val key = "w|${w.lowercase()}"
        val sentence = async(Dispatchers.IO) { if (context.isBlank() || context.trim().equals(w, true)) "" else try { phrase(context).first } catch (_: Exception) { "" } }
        var fromModel = false
        val o = withContext(Dispatchers.IO) { cached(key)?.let { JSONObject(it) } } ?: withContext(Dispatchers.IO) {
            val dict = async { try { JSONArray(get("https://api.dictionaryapi.dev/api/v2/entries/en/${enc(w.lowercase()).replace("+", "%20")}").ifEmpty { "[]" }) } catch (_: Exception) { JSONArray() } }
            val g = try { google(w, true) } catch (_: Exception) { null }
            if (g == null) { val (tr, off) = phrase(w); fromModel = off; JSONObject().put("translation", tr) }
            else {
                val d = dict.await(); val first = d.optJSONObject(0)
                val sounds = d.items().flatMap { it.optJSONArray("phonetics").items() }
                val entries = JSONArray(); var base = ""
                for (e in g.optJSONArray("dict").items()) {
                    entries.put(JSONObject().put("pos", e.optString("pos")).put("terms", JSONArray(e.optJSONArray("terms").strings().take(8))))
                    if (base.isEmpty()) base = e.optString("base_form")
                }
                if (base.isEmpty()) base = first?.optString("word").orEmpty()
                if (base.equals(w, true) || !base.all { it.isLetter() || it in "-' " }) base = ""
                val def = d.items().flatMap { it.optJSONArray("meanings").items() }.flatMap { it.optJSONArray("definitions").items() }.firstOrNull()?.optString("definition")
                    ?: g.optJSONArray("definitions").items().firstOrNull()?.optJSONArray("entry").items().firstOrNull()?.optString("gloss").orEmpty()
                JSONObject().put("translation", g.sentences()).put("entries", entries).put("base", base).put("definition", def)
                    .put("ipa", first?.optString("phonetic").orEmpty().ifEmpty { sounds.firstOrNull { it.optString("text").isNotEmpty() }?.optString("text").orEmpty() })
                    .put("audio", (sounds.firstOrNull { "-us" in it.optString("audio") } ?: sounds.firstOrNull { it.optString("audio").isNotEmpty() })?.optString("audio").orEmpty())
                    .also { if (it.optString("translation").isNotEmpty()) keep(key, it.toString()) }
            }
        }
        val entries = o.optJSONArray("entries").items().map { Entry(it.optString("pos"), it.optJSONArray("terms").strings()) }
        val tr = sentence.await()
        WordInfo(w, o.optString("base"), o.optString("translation"), entries, o.optString("ipa"), o.optString("audio"), o.optString("definition"),
            context.trim(), tr, hit(entries, tr), fromModel)
    }
}
