package io.github.khodzhaevn.contextat.core

import org.json.JSONArray
import org.json.JSONObject

/** Слово, каким оно ходит между телефоном и компьютером. */
data class SyncWord(val text: List<String>, val created: Double, val upd: Double, val p: Progress)

class SyncReview(val norm: String, val ts: Double, val rating: Int, val prev: String) : Comparable<SyncReview> {
    override fun compareTo(other: SyncReview) = compareValuesBy(this, other, { it.rating }, { it.prev })
    override fun equals(other: Any?) = other is SyncReview && norm == other.norm && ts == other.ts && rating == other.rating && prev == other.prev
    override fun hashCode() = norm.hashCode() * 31 + ts.hashCode()
}

class SyncException(message: String) : Exception(message)

/** Состояние словаря для обмена. */
class SyncState(
    val words: Map<String, SyncWord> = emptyMap(), val deleted: Map<String, Double> = emptyMap(),
    val known: Map<String, Double> = emptyMap(), val reviews: List<SyncReview> = emptyList()
) {
    fun same(o: SyncState) = words == o.words && deleted == o.deleted && known == o.known && reviews == o.reviews
}

/**
 * Слияние словарей телефона и компьютера. Правила — слово в слово как в sync.py программы для ПК:
 * текст слова — кто правил позже (пустое дополняется), прогресс — по последнему ответу, удаление — отметкой со
 * временем, ответы складываются. От порядка и повторов результат не зависит. Проверяется на общем файле sync_cases.json.
 */
object SyncMerge {
    const val FORMAT = "contextat-sync"
    const val VERSION = 1
    const val FILE_NAME = "ContexTAT.sync.json"
    val TEXT = listOf("term", "base", "translation", "ipa", "pos", "definition", "context", "context_tr", "source", "audio_url", "notes")
    private const val KEEP_REVIEWS = 400 * 86400.0

    fun num(v: Double): Double = if (v.isNaN() || v.isInfinite()) 0.0 else Math.rint(v * 1000) / 1000

    // строки — по символам, а не по половинкам эмодзи: иначе порядок разойдётся с Python
    private fun cmp(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val x = a.codePointAt(i); val y = b.codePointAt(j)
            if (x != y) return x.compareTo(y)
            i += Character.charCount(x); j += Character.charCount(y)
        }
        return (a.length - i).compareTo(b.length - j)
    }
    private fun cmpText(a: SyncWord, b: SyncWord): Int {
        a.upd.compareTo(b.upd).let { if (it != 0) return it }
        for (i in a.text.indices) cmp(a.text[i], b.text[i]).let { if (it != 0) return it }
        return 0
    }
    private val byProgress = compareBy<Progress>({ it.srs }, { it.reps }, { it.due }, { it.interval }, { it.ease }, { it.lapses }, { it.step }, { it.state })

    fun mergeWord(a: SyncWord, b: SyncWord): SyncWord {
        val (first, second) = if (cmpText(a, b) >= 0) a to b else b to a
        return SyncWord(first.text.mapIndexed { i, t -> t.ifEmpty { second.text[i] } },
            if (a.created != 0.0 && b.created != 0.0) minOf(a.created, b.created) else maxOf(a.created, b.created), first.upd,
            if (byProgress.compare(a.p, b.p) >= 0) a.p else b.p)
    }

    private fun later(a: Map<String, Double>, b: Map<String, Double>): MutableMap<String, Double> {
        val out = HashMap(a); for ((k, v) in b) out[k] = maxOf(out[k] ?: 0.0, v); return out
    }

    fun merge(a: SyncState, b: SyncState, now: Double): SyncState {
        val words = HashMap(a.words)
        for ((n, w) in b.words) words[n] = words[n]?.let { mergeWord(it, w) } ?: w
        val deleted = later(a.deleted, b.deleted)
        for ((n, ts) in deleted.toList()) {
            val w = words[n] ?: continue
            if (maxOf(w.upd, w.p.srs, w.created) > ts) deleted.remove(n) else words.remove(n)
        }
        val reviews = HashMap<Pair<String, Double>, SyncReview>()
        for (r in a.reviews + b.reviews) if (r.norm in words && r.ts >= now - KEEP_REVIEWS) {
            val k = r.norm to r.ts; val old = reviews[k]
            if (old == null || old < r) reviews[k] = r
        }
        return SyncState(words, deleted, later(a.known, b.known), reviews.values.sortedWith(compareBy({ it.ts }, { it.norm })))
    }

    // ------------------------------------------------------------------ JSON

    private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
    private fun JSONObject.dbl(k: String) = num(optDouble(k, 0.0))

    fun word(o: JSONObject) = SyncWord(TEXT.map { o.str(it) }, o.dbl("created"), o.dbl("upd"),
        Progress(o.str("state").ifEmpty { "new" }, o.dbl("step").toInt(), o.dbl("interval"), o.dbl("ease"), o.dbl("reps").toInt(),
            o.dbl("lapses").toInt(), o.dbl("due"), o.dbl("srs")))

    fun json(w: SyncWord): JSONObject {
        val o = JSONObject()
        TEXT.forEachIndexed { i, k -> o.put(k, w.text[i]) }
        return o.put("created", w.created).put("upd", w.upd).put("srs", w.p.srs).put("reps", w.p.reps).put("due", w.p.due).put("interval", w.p.interval)
            .put("ease", w.p.ease).put("lapses", w.p.lapses).put("step", w.p.step).put("state", w.p.state)
    }

    fun decode(text: String): SyncState {
        val o = try { JSONObject(text) } catch (_: Exception) { throw SyncException("Файл синхронизации повреждён или ещё не догрузился") }
        return decode(o)
    }

    fun decode(o: JSONObject): SyncState {
        if (o.optString("format") != FORMAT) throw SyncException("Это не файл синхронизации ContexTAT")
        if (o.optInt("v") > VERSION) throw SyncException("Файл сделан более новой версией ContexTAT — обновите приложение")
        fun times(k: String): Map<String, Double> = o.optJSONObject(k)?.let { m -> m.keys().asSequence().associateWith { m.dbl(it) } } ?: emptyMap()
        val ws = o.optJSONObject("words")
        val rs = o.optJSONArray("reviews")
        return SyncState(ws?.keys()?.asSequence()?.associateWith { word(ws.getJSONObject(it)) } ?: emptyMap(), times("deleted"), times("known"),
            (0 until (rs?.length() ?: 0)).map { i -> rs!!.getJSONArray(i).let { SyncReview(it.getString(0), num(it.getDouble(1)), it.getInt(2), it.optString(3)) } })
    }

    fun encode(s: SyncState): String {
        val o = JSONObject().put("format", FORMAT).put("v", VERSION)
        o.put("words", JSONObject().also { m -> for ((n, w) in s.words.toSortedMap()) m.put(n, json(w)) })
        fun times(m: Map<String, Double>) = JSONObject().also { j -> for ((k, v) in m.toSortedMap()) j.put(k, v) }
        o.put("deleted", times(s.deleted)).put("known", times(s.known))
        o.put("reviews", JSONArray().also { a -> for (r in s.reviews) a.put(JSONArray().put(r.norm).put(r.ts).put(r.rating).put(r.prev)) })
        return o.toString()
    }
}
