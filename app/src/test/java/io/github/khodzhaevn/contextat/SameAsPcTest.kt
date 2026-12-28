package io.github.khodzhaevn.contextat

import io.github.khodzhaevn.contextat.core.InGame
import io.github.khodzhaevn.contextat.core.LiveText
import io.github.khodzhaevn.contextat.core.Phrasals
import io.github.khodzhaevn.contextat.core.Progress
import io.github.khodzhaevn.contextat.core.Srs
import io.github.khodzhaevn.contextat.core.SyncMerge
import io.github.khodzhaevn.contextat.core.TextPick
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Телефон и компьютер считают одинаково: примеры сделаны программой для ПК. */
class SameAsPcTest {
    private fun res(name: String) = JSONObject(javaClass.getResourceAsStream("/$name")!!.bufferedReader().readText())
    private val core = res("core_cases.json")
    private fun progress(o: JSONObject) = Progress(o.getString("state"), o.getInt("step"), o.getDouble("interval"), o.getDouble("ease"),
        o.getInt("reps"), o.getInt("lapses"), o.getDouble("due"))

    @Test fun merge() {
        val f = res("sync_cases.json"); val now = f.getDouble("now"); val cases = f.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val a = SyncMerge.decode(c.getJSONObject("a")); val b = SyncMerge.decode(c.getJSONObject("b")); val want = SyncMerge.decode(c.getJSONObject("merged"))
            val got = SyncMerge.merge(a, b, now)
            assertEquals("слова, пример $i", want.words, got.words); assertEquals("удалённые, пример $i", want.deleted, got.deleted)
            assertEquals("ответы, пример $i", want.reviews, got.reviews); assertTrue(want.same(got))
            assertTrue(got.same(SyncMerge.merge(b, a, now))); assertTrue(got.same(SyncMerge.merge(got, a, now)))
            assertTrue(got.same(SyncMerge.decode(SyncMerge.encode(got))))
        }
        assertTrue(cases.length() >= 50)
    }

    @Test fun schedule() {
        val a = core.getJSONArray("srs")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i); val want = progress(c.getJSONObject("next"))
            val got = Srs.schedule(progress(c.getJSONObject("card")), c.getInt("rating"), c.getDouble("now"))
            assertEquals("пример $i", want.copy(interval = 0.0, ease = 0.0, due = 0.0), got.copy(interval = 0.0, ease = 0.0, due = 0.0))
            assertEquals(want.interval, got.interval, 1e-6); assertEquals(want.ease, got.ease, 1e-9); assertEquals(want.due, got.due, 1e-2)
        }
    }

    @Test fun phrasalVerbs() {
        val ph = phrasals()
        val a = core.getJSONArray("phrasal")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i); val text = c.getString("text"); val tr = c.getString("tr"); val want = c.getJSONArray("groups")
            val got = ph.groups(text)
            assertEquals(text, want.length(), got.size)
            got.forEachIndexed { k, g ->
                val w = want.getJSONArray(k); val idx = w.getJSONArray(1); val all = w.getJSONArray(3)
                assertEquals(text, w.getString(0), g.key); assertEquals(text, (0 until idx.length()).map { idx.getInt(it) }, g.words)
                assertEquals(text, w.getString(2), ph.sense(text, g, tr)); assertEquals(text, (0 until all.length()).map { all.getString(it) }, ph.ordered(text, g, tr))
            }
        }
        assertEquals("сдаться", ph.explain("up", "Never give up")!!.meaning)
    }

    @Test fun sentencesAndKeys() {
        val a = core.getJSONArray("sentences")
        for (i in 0 until a.length()) { val w = a.getJSONArray(i)
            assertEquals(w.getString(1) to w.getString(2), TextPick.sentenceOf(core.getString("text"), w.getInt(0))) }
        val n = core.getJSONArray("normalize")
        for (i in 0 until n.length()) assertEquals(n.getJSONArray(i).getString(1), TextPick.normalize(n.getJSONArray(i).getString(0)))
    }

    @Test fun liveSubtitlesCompare() {
        val a = core.getJSONArray("live")
        for (i in 0 until a.length()) { val c = a.getJSONArray(i); val x = c.getString(0); val y = c.getString(1)
            assertEquals("та же? «$x» — «$y»", c.getBoolean(2), LiveText.same(x, y)); assertEquals("печатается? «$x» — «$y»", c.getBoolean(3), LiveText.growing(x, y)) }
        assertTrue(a.length() > 200)
    }

    private fun phrasals() = File("src/main/assets/phrasals.tsv").useLines { Phrasals(it.toList().asSequence()) }

    @Test fun questionsInSubtitles() {
        val ph = phrasals(); val a = core.getJSONArray("ingame"); var hits = 0
        for (i in 0 until a.length()) { val o = a.getJSONObject(i)
            val cards = o.getJSONArray("cards").let { c -> (0 until c.length()).map { k -> c.getJSONArray(k).let { InGame.Card(it.getLong(0), it.getString(1), it.getString(2), it.getString(3)) } } }
            val asked = o.getJSONObject("asked").let { m -> m.keys().asSequence().associateWith { k -> m.getDouble(k) } }
            val got = InGame.pick(o.getString("text"), cards, asked, o.getDouble("now"), o.getDouble("last"), ph)?.id ?: 0L
            assertEquals(o.getString("text") + " " + cards, o.getLong("want"), got); if (got > 0) hits++ }
        assertTrue(hits > 20)
    }
}
