package io.github.khodzhaevn.contextat.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.khodzhaevn.contextat.core.Progress
import io.github.khodzhaevn.contextat.core.Srs
import io.github.khodzhaevn.contextat.core.SyncMerge
import io.github.khodzhaevn.contextat.core.SyncReview
import io.github.khodzhaevn.contextat.core.SyncState
import io.github.khodzhaevn.contextat.core.SyncWord
import io.github.khodzhaevn.contextat.core.TextPick
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Calendar

fun now(): Double = SyncMerge.num(System.currentTimeMillis() / 1000.0)

/** Слово словаря. */
data class Word(
    val id: Long, val norm: String, val term: String, val base: String, val translation: String, val ipa: String, val pos: String,
    val definition: String, val context: String, val contextTr: String, val source: String, val audioUrl: String, val notes: String,
    val created: Double, val upd: Double, val p: Progress
)

/** Словарь телефона. Те же таблицы и правила, что в программе для ПК (store.py). */
class Store(context: Context) : SQLiteOpenHelper(context, "words.db", null, 1) {
    /** Растёт с каждой правкой: экраны перечитывают список, синхронизация видит, что пора. */
    val rev = MutableStateFlow(0)
    val syncLock = Any()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE words (id INTEGER PRIMARY KEY AUTOINCREMENT, norm TEXT NOT NULL UNIQUE, term TEXT NOT NULL,
            base TEXT DEFAULT '', translation TEXT DEFAULT '', ipa TEXT DEFAULT '', pos TEXT DEFAULT '', definition TEXT DEFAULT '',
            context TEXT DEFAULT '', context_tr TEXT DEFAULT '', source TEXT DEFAULT '', audio_url TEXT DEFAULT '', notes TEXT DEFAULT '',
            created REAL NOT NULL, upd REAL NOT NULL, srs REAL DEFAULT 0, state TEXT DEFAULT 'new', step INTEGER DEFAULT 0,
            interval REAL DEFAULT 0, ease REAL DEFAULT 2.5, reps INTEGER DEFAULT 0, lapses INTEGER DEFAULT 0, due REAL DEFAULT 0)""")
        db.execSQL("CREATE TABLE reviews (word_id INTEGER, ts REAL, rating INTEGER, prev_state TEXT)")
        db.execSQL("CREATE INDEX reviews_ts ON reviews(ts)")
        db.execSQL("CREATE TABLE deleted_words (norm TEXT PRIMARY KEY, ts REAL)")
        db.execSQL("CREATE TABLE known_words (word TEXT PRIMARY KEY, ts REAL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

    private fun touched() { rev.value += 1 }

    private inline fun <T> tx(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try { val r = block(db); db.setTransactionSuccessful(); return r } finally { db.endTransaction() }
    }

    private fun Cursor.s(k: String) = getString(getColumnIndexOrThrow(k)) ?: ""
    private fun Cursor.d(k: String) = getDouble(getColumnIndexOrThrow(k))
    private fun read(c: Cursor) = Word(c.getLong(c.getColumnIndexOrThrow("id")), c.s("norm"), c.s("term"), c.s("base"), c.s("translation"), c.s("ipa"),
        c.s("pos"), c.s("definition"), c.s("context"), c.s("context_tr"), c.s("source"), c.s("audio_url"), c.s("notes"), c.d("created"), c.d("upd"),
        Progress(c.s("state").ifEmpty { "new" }, c.d("step").toInt(), c.d("interval"), c.d("ease"), c.d("reps").toInt(), c.d("lapses").toInt(), c.d("due"), c.d("srs")))

    private fun query(where: String = "1", args: Array<String> = emptyArray(), tail: String = "ORDER BY created DESC"): List<Word> =
        readableDatabase.rawQuery("SELECT * FROM words WHERE $where $tail", args).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    private fun scalar(sql: String, vararg args: String): Double =
        readableDatabase.rawQuery(sql, args).use { if (it.moveToFirst() && !it.isNull(0)) it.getDouble(0) else 0.0 }

    // ------------------------------------------------------------------ слова

    /** true — слово новое; уже есть — дополняются пустые поля. */
    fun add(term: String, base: String = "", translation: String = "", ipa: String = "", pos: String = "", definition: String = "", context: String = "",
            contextTr: String = "", source: String = "", audioUrl: String = "", created: Double = 0.0): Boolean {
        val t = term.trim(); if (t.isEmpty()) return false
        val norm = TextPick.normalize(base.ifEmpty { t }).ifEmpty { t.lowercase() }
        val fields = linkedMapOf("base" to base, "translation" to translation, "ipa" to ipa, "pos" to pos, "definition" to definition,
            "context" to context, "context_tr" to contextTr, "source" to source, "audio_url" to audioUrl)
        val isNew = tx { db ->
            val old = db.rawQuery("SELECT * FROM words WHERE norm=?", arrayOf(norm)).use { c ->
                if (c.moveToFirst()) c.getLong(c.getColumnIndexOrThrow("id")) to fields.filter { (k, v) -> v.isNotEmpty() && c.s(k).isEmpty() } else null }
            if (old != null) {
                if (old.second.isNotEmpty()) db.update("words", ContentValues().apply { for ((k, v) in old.second) put(k, v); put("upd", now()) }, "id=?", arrayOf("${old.first}"))
                false
            } else {
                db.insertOrThrow("words", null, ContentValues().apply {
                    put("norm", norm); put("term", t); for ((k, v) in fields) put(k, v)
                    put("created", if (created > 0) created else now()); put("upd", now()); put("due", now()) })
                db.delete("deleted_words", "norm=?", arrayOf(norm))
                true
            }
        }
        touched()
        return isNew
    }

    fun all(search: String = ""): List<Word> {
        val list = query()
        val q = search.trim().lowercase(); if (q.isEmpty()) return list
        // (SQLite не знает строчных русских букв: ищем здесь)
        return list.filter { w -> q in w.norm || q in w.translation.lowercase() || q in w.context.lowercase() || q in w.notes.lowercase() }
    }
    fun get(id: Long): Word? = query("id=?", arrayOf("$id")).firstOrNull()
    fun byNorm(norm: String): Word? = query("norm=?", arrayOf(norm)).firstOrNull()
    fun has(word: String) = byNorm(TextPick.normalize(word)) != null
    fun norms(): Set<String> = readableDatabase.rawQuery("SELECT norm FROM words UNION SELECT word FROM known_words", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) } }
    fun count() = scalar("SELECT COUNT(*) FROM words").toInt()

    fun update(id: Long, translation: String, notes: String) {
        val w = get(id) ?: return
        if (w.translation == translation && w.notes == notes) return
        writableDatabase.update("words", ContentValues().apply { put("translation", translation); put("notes", notes); put("upd", now()) }, "id=?", arrayOf("$id"))
        touched()
    }

    fun delete(id: Long) {
        val w = get(id) ?: return
        tx { db ->
            db.insertWithOnConflict("deleted_words", null, ContentValues().apply { put("norm", w.norm); put("ts", now()) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.delete("words", "id=?", arrayOf("$id")); db.delete("reviews", "word_id=?", arrayOf("$id"))
        }
        touched()
    }

    fun markKnown(word: String) {
        writableDatabase.insertWithOnConflict("known_words", null, ContentValues().apply { put("word", TextPick.normalize(word)); put("ts", now()) }, SQLiteDatabase.CONFLICT_REPLACE)
        touched()
    }

    // ------------------------------------------------------------------ повторение

    /** Учебный день начинается в 4 утра, как на ПК. */
    private fun dayStart(back: Int = 0): Double {
        val c = Calendar.getInstance()
        if (c.get(Calendar.HOUR_OF_DAY) < 4) c.add(Calendar.DAY_OF_MONTH, -1)
        c.add(Calendar.DAY_OF_MONTH, -back)
        c.set(Calendar.HOUR_OF_DAY, 4); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis / 1000.0
    }

    fun due(dailyNew: Int): List<Word> {
        val t = "${now()}"
        val left = (dailyNew - scalar("SELECT COUNT(*) FROM reviews WHERE ts>=${dayStart()} AND prev_state='new'").toInt()).coerceAtLeast(0)
        return query("state IN ('learning','relearning') AND due<=$t", tail = "ORDER BY due") + query("state='review' AND due<=$t", tail = "ORDER BY due") +
            query("state='new'", tail = "ORDER BY created LIMIT $left")
    }

    /** Для вопросов в субтитрах: всё, что пора повторить, и все новые слова — без дневного лимита, как на ПК. */
    fun quizPool(): List<Word> = query("state='new' OR due<=${now()}", tail = "ORDER BY due")

    /** Через сколько секунд вернётся ближайшая карточка, которую учат сейчас; null — таких нет. */
    fun nextLearning(): Double? = scalar("SELECT MIN(due) FROM words WHERE state IN ('learning','relearning')").takeIf { it > 0 }?.let { it - now() }

    fun answer(id: Long, rating: Int) {
        val w = get(id) ?: return
        val t = now(); val p = Srs.schedule(w.p, rating, t).copy(srs = t)
        tx { db -> db.update("words", values(p), "id=?", arrayOf("$id")); review(db, id, t, rating, w.p.state) }
        touched()
    }

    private fun values(p: Progress) = ContentValues().apply {
        put("state", p.state); put("step", p.step); put("interval", p.interval); put("ease", p.ease); put("reps", p.reps); put("lapses", p.lapses)
        put("due", p.due); put("srs", p.srs) }
    private fun review(db: SQLiteDatabase, id: Long, ts: Double, rating: Int, prev: String) =
        db.insert("reviews", null, ContentValues().apply { put("word_id", id); put("ts", ts); put("rating", rating); put("prev_state", prev) })

    fun reviewedToday() = scalar("SELECT COUNT(*) FROM reviews WHERE ts>=${dayStart()}").toInt()
    fun learned() = scalar("SELECT COUNT(*) FROM words WHERE state='review' AND interval>=21").toInt()

    /** Дней подряд с повторением; сегодня ещё не повторяли — считается со вчера. */
    fun streak(): Int {
        val days = readableDatabase.rawQuery("SELECT ts FROM reviews WHERE ts>=${dayStart(400)}", null).use { c -> DoubleArray(c.count) { c.moveToNext(); c.getDouble(0) } }
        var n = 0
        for (i in 0..400) {
            val a = dayStart(i); val b = if (i == 0) Double.MAX_VALUE else dayStart(i - 1)
            if (days.any { it >= a && it < b }) n++ else if (i > 0) break
        }
        return n
    }

    // ------------------------------------------------------------------ обмен

    private fun syncWord(w: Word) = SyncWord(listOf(w.term, w.base, w.translation, w.ipa, w.pos, w.definition, w.context, w.contextTr, w.source, w.audioUrl, w.notes),
        SyncMerge.num(w.created), SyncMerge.num(w.upd), w.p.copy(interval = SyncMerge.num(w.p.interval), ease = SyncMerge.num(w.p.ease), due = SyncMerge.num(w.p.due), srs = SyncMerge.num(w.p.srs)))

    private fun times(sql: String) = readableDatabase.rawQuery(sql, null).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), SyncMerge.num(c.getDouble(1))) } }

    fun snapshot(): SyncState {
        val words = query().associate { it.norm to syncWord(it) }
        val reviews = readableDatabase.rawQuery("SELECT w.norm, r.ts, r.rating, r.prev_state FROM reviews r JOIN words w ON w.id=r.word_id", null).use { c ->
            buildList { while (c.moveToNext()) add(SyncReview(c.getString(0), SyncMerge.num(c.getDouble(1)), c.getInt(2), c.getString(3) ?: "")) } }
        return SyncMerge.merge(SyncState(words, times("SELECT norm, ts FROM deleted_words"), times("SELECT word, ts FROM known_words"), reviews), SyncState(), now())
    }

    /** Слить чужое состояние со словарём. Возвращает общее и изменился ли словарь здесь. */
    fun exchange(theirs: SyncState): Pair<SyncState, Boolean> = synchronized(syncLock) {
        val mine = snapshot(); val both = SyncMerge.merge(mine, theirs, now())
        both to apply(both, mine)
    }

    private fun apply(s: SyncState, mine: SyncState): Boolean {
        var changed = false
        tx { db ->
            fun current(norm: String): Word? = db.rawQuery("SELECT * FROM words WHERE norm=?", arrayOf(norm)).use { if (it.moveToFirst()) read(it) else null }
            for ((norm, w) in s.words) {
                if (mine.words[norm] == w) continue
                val row = current(norm)
                // (поправили здесь, пока шло слияние, — не затираем)
                val v = if (row != null && syncWord(row) != mine.words[norm]) SyncMerge.mergeWord(syncWord(row), w) else w
                val cv = values(v.p).apply { SyncMerge.TEXT.forEachIndexed { i, k -> put(k, v.text[i]) }; put("created", v.created); put("upd", v.upd) }
                if (row != null) db.update("words", cv, "id=?", arrayOf("${row.id}"))
                else if (norm !in mine.words) { db.insertOrThrow("words", null, cv.apply { put("norm", norm) }); db.delete("deleted_words", "norm=?", arrayOf(norm)) }
                changed = true
            }
            for ((norm, ts) in s.deleted) {
                if (mine.deleted[norm] == ts) continue
                val row = current(norm)
                if (row != null) {
                    if (maxOf(row.upd, row.p.srs) > ts) continue
                    db.delete("words", "id=?", arrayOf("${row.id}")); db.delete("reviews", "word_id=?", arrayOf("${row.id}")); changed = true
                }
                db.insertWithOnConflict("deleted_words", null, ContentValues().apply { put("norm", norm); put("ts", ts) }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            for ((word, ts) in s.known) if (mine.known[word] != ts) {
                db.insertWithOnConflict("known_words", null, ContentValues().apply { put("word", word); put("ts", ts) }, SQLiteDatabase.CONFLICT_REPLACE); changed = true
            }
            val have = mine.reviews.mapTo(HashSet()) { it.norm to it.ts }
            for (r in s.reviews) if ((r.norm to r.ts) !in have) current(r.norm)?.let { review(db, it.id, r.ts, r.rating, r.prev); changed = true }
        }
        if (changed) touched()
        return changed
    }

    /** Слово из читалки EchoReaderTAT: добавить, а её ответ в карточках засчитать, если он позже нашего.
     *  Возвращает слово, каким оно стало; null — его удалили в ContexTAT. */
    fun fromReader(term: String, translation: String, context: String, source: String, created: Double, reader: Progress?): Word? = synchronized(syncLock) {
        val norm = TextPick.normalize(term).ifEmpty { return null }
        val gone = scalar("SELECT ts FROM deleted_words WHERE norm=?", norm)
        if (byNorm(norm) == null) { if (gone >= created && gone > 0) return null; add(term, translation = translation, context = context, source = source, created = created) }
        val w = byNorm(norm) ?: return null
        if (reader != null && reader.srs > w.p.srs + 0.5) {
            val p = reader.copy(ease = w.p.ease, reps = w.p.reps + 1, lapses = w.p.lapses + if (reader.state != "review" && w.p.state == "review") 1 else 0)
            tx { db -> db.update("words", values(p), "id=?", arrayOf("${w.id}")); review(db, w.id, p.srs, if (p.state == "review") Srs.GOOD else Srs.AGAIN, w.p.state) }
            touched()
        }
        return get(w.id)
    }
}
