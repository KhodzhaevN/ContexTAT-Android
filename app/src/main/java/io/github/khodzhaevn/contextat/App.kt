package io.github.khodzhaevn.contextat

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.khodzhaevn.contextat.core.Phrasals
import io.github.khodzhaevn.contextat.core.TextPick
import io.github.khodzhaevn.contextat.data.Prefs
import io.github.khodzhaevn.contextat.data.Store
import io.github.khodzhaevn.contextat.data.Translator
import io.github.khodzhaevn.contextat.data.WordInfo
import io.github.khodzhaevn.contextat.sync.SyncHub
import io.github.khodzhaevn.contextat.update.Updater
import java.util.Calendar
import java.util.Locale

class App : Application() {
    val prefs by lazy { Prefs(this) }
    val store by lazy { Store(this) }
    val translator by lazy { Translator(this) }
    val sync by lazy { SyncHub(this, store, prefs) }
    val speaker by lazy { Speaker(this) }
    val phrasals by lazy { assets.open("phrasals.tsv").bufferedReader().useLines { Phrasals(it.toList().asSequence()) } }
    private val levels by lazy {
        HashMap<String, Int>(26000).also { m -> assets.open("levels.tsv").bufferedReader().forEachLine { l -> val t = l.indexOf('\t'); m[l.substring(0, t)] = l[t + 1] - '0' } } }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_BUBBLE, "Кнопка перевода", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Напоминание о повторении", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_UPDATE, "Обновления", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        sync                     // начинает следить за правками словаря
        Reminder.schedule(this)
        Updater.schedule(this)
        // обновление ставится, только когда на экране нет ни одного нашего окна
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var n = 0
            override fun onActivityStarted(a: Activity) { if (n++ == 0) Updater.opened(a) }
            override fun onActivityStopped(a: Activity) { if (--n == 0) Updater.left(a) }
            override fun onActivityCreated(a: Activity, s: Bundle?) {}
            override fun onActivityResumed(a: Activity) = Updater.refresh(a)
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    /** Уровень слова A1…C2; "" — неизвестно (имя, опечатка). */
    fun level(word: String): String {
        val w = TextPick.clean(word).lowercase()
        val n = levels[w] ?: levels[w.removeSuffix("'s")] ?: listOf("s", "es", "ed", "d", "ing", "ly").firstNotNullOfOrNull { e -> if (w.endsWith(e)) levels[w.removeSuffix(e)] else null }
        return if (w.length < 3) "A1" else LEVELS[(n ?: 6) - 1]
    }

    /** Есть ли такое слово в английском. */
    fun isWord(word: String): Boolean { val w = word.lowercase(); return w.length in 1..2 && w in SHORT || w.length > 2 && (w in levels || w.removeSuffix("'s") in levels || listOf("s", "es", "ed", "d", "ing", "ly", "'ll", "'re", "'ve", "'d", "n't").any { w.endsWith(it) && w.removeSuffix(it) in levels }) }

    /** Сохранить слово из карточки: целый фразовый глагол или само слово. true — новое. */
    fun save(info: WordInfo, phrasal: Phrasals.Found?, source: String): Boolean =
        if (phrasal != null) store.add(phrasal.phrasal, phrasal.phrasal, (listOf(phrasal.meaning) + phrasal.others).joinToString(", "), pos = "phrasal verb",
            context = info.context, contextTr = info.contextTr, source = source)
        else store.add(info.word, info.base, info.short(), info.ipa, info.pos, info.definition, info.context, info.contextTr, source, info.audioUrl)

    /** Фраза целиком — как на компьютере, с частью речи «фраза». */
    fun savePhrase(text: String, translation: String, source: String = "Телефон"): Boolean {
        val t = text.replace(Regex("\\s+"), " ").trim(); val tr = translation.replace(Regex("\\s+"), " ").trim()
        return store.add(t, translation = tr, pos = "фраза", context = t, contextTr = tr, source = source)
    }

    companion object {
        const val CH_BUBBLE = "bubble"; const val CH_REMIND = "remind"; const val CH_UPDATE = "update"
        private val SHORT = "a i am an as at be by do go he hi if in is it me my no of oh ok on or so to up us we ah ha hm".split(' ').toSet()
        val LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")
    }
}

val Context.app: App get() = applicationContext as App

/** Голос телефона: английский. */
class Speaker(c: Context) {
    private var ready = false
    private var first: String? = null
    private lateinit var tts: TextToSpeech
    init {
        tts = TextToSpeech(c.applicationContext) { s ->
            ready = s == TextToSpeech.SUCCESS
            if (ready) { tts.language = Locale.US; first?.let { say(it) } }
        }
    }
    fun say(text: String) { if (ready) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "w") else first = text }
}

/** Раз в день, если есть что повторить и сегодня ещё не повторяли. */
class Reminder : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.app
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updater.updated(c)
        if (i.action == ACTION && app.prefs.remind) {
            val n = app.store.due(app.prefs.dailyNew).size
            if (n > 0 && app.store.reviewedToday() == 0) {
                val streak = app.store.streak()
                val open = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java).putExtra("review", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val note = NotificationCompat.Builder(c, App.CH_REMIND).setSmallIcon(R.drawable.ic_stat).setAutoCancel(true).setContentIntent(open)
                    .setContentTitle(if (streak > 1) "Серия $streak ${days(streak)} — не прерывайте" else "Слова ждут")
                    .setContentText("К повторению: $n. Это пара минут.").build()
                try { NotificationManagerCompat.from(c).notify(20, note) } catch (_: SecurityException) {}
            }
        }
        schedule(c)
    }

    companion object {
        private const val ACTION = "io.github.khodzhaevn.contextat.REMIND"
        fun schedule(c: Context) {
            val am = c.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(c, 2, Intent(c, Reminder::class.java).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            am.cancel(pi)
            if (!c.app.prefs.remind) return
            val t = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, c.app.prefs.remindHour); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
                if (timeInMillis <= System.currentTimeMillis() + 1000) add(Calendar.DAY_OF_MONTH, 1) }
            am.setWindow(AlarmManager.RTC_WAKEUP, t.timeInMillis, 15 * 60_000L, pi)      // точность не нужна, батарея целее
        }
    }
}

fun plural(n: Int, one: String, few: String, many: String): String {
    val a = n % 10; val b = n % 100
    return if (a == 1 && b != 11) one else if (a in 2..4 && b !in 12..14) few else many
}
fun days(n: Int) = plural(n, "день", "дня", "дней")
