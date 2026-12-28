package io.github.khodzhaevn.contextat.update

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.khodzhaevn.contextat.App
import io.github.khodzhaevn.contextat.BuildConfig
import io.github.khodzhaevn.contextat.MainActivity
import io.github.khodzhaevn.contextat.R
import io.github.khodzhaevn.contextat.app
import io.github.khodzhaevn.contextat.capture.BubbleService
import io.github.khodzhaevn.contextat.core.Release
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Приложение обновляет само себя: находит новый выпуск на GitHub, скачивает его по Wi-Fi и ставит, когда им не пользуются.
 * С Android 12 система разрешает это без вопросов, если человек один раз разрешил ContexTAT установку.
 * На старых Android и на телефонах, где система всё равно спрашивает, остаётся одно нажатие.
 * Чужой файл не встанет: Android сверяет подпись с установленной версией.
 */
object Updater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        /** Проверили: новее ничего нет. */
        data object Latest : State
        data class Found(val release: Release) : State
        data class Loading(val release: Release, val part: Float) : State
        /** Скачано и проверено, можно ставить. */
        data class Ready(val release: Release) : State
        data class Installing(val release: Release) : State
        data class Failed(val text: String, val release: Release?) : State
    }

    var state by mutableStateOf<State>(State.Idle); private set
    /** Человек разрешил ContexTAT ставить приложения; перечитывается, когда он возвращается из настроек. */
    var permitted by mutableStateOf(false); private set
    fun refresh(c: Context) { permitted = allowed(c) }

    /** На экране что-то из приложения: обновление закрыло бы его на полуслове. */
    var visible = false; private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private const val REPO = "KhodzhaevN/ContexTAT-Android"
    private const val HOUR = 60 * 60_000L
    private const val TAG = "Update"

    /** Своя сборка с компьютера, а не выпуск с GitHub: её обновлять нечем, подпись другая. */
    private val homemade = BuildConfig.VERSION_NAME.endsWith(".0")
    private fun allowed(c: Context) = c.packageManager.canRequestPackageInstalls()
    private fun free(c: Context) = c.getSystemService(ConnectivityManager::class.java).let { it.getNetworkCapabilities(it.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true }

    // ------------------------------------------------------------------ когда

    /** Приложение открыли. */
    fun opened(c: Context) {
        visible = true
        if (homemade || !c.app.prefs.autoUpdate) return
        // о новой версии уже знаем, но приложение перезапустилось (Android закрывает его, когда меняют разрешение)
        val known = state is State.Idle && Release.newer(c.app.prefs.updateKnown, BuildConfig.VERSION_NAME)
        if (known || state is State.Failed || System.currentTimeMillis() - c.app.prefs.updateAt > 3 * HOUR) scope.launch { look(c.applicationContext, load = true) }
    }

    /** Приложение закрыли или убрали кнопку перевода: самое время поставить скачанное. */
    fun left(c: Context) { visible = false; soon(c) }
    fun soon(c: Context) {
        if (state !is State.Ready || !silent(c)) return
        plan(c, JobInfo.Builder(JOB_INSTALL, ComponentName(c, UpdateJob::class.java)).setMinimumLatency(20_000).setOverrideDeadline(10 * 60_000L))
    }
    /** Поставить без вопросов можно: разрешено человеком и умеет система. */
    private fun silent(c: Context) = !homemade && c.app.prefs.autoUpdate && Build.VERSION.SDK_INT >= 31 && allowed(c)

    /** Проверка раз в полдня, даже если приложение не открывают. */
    fun schedule(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (homemade || !c.app.prefs.autoUpdate) { js.cancel(JOB_LOOK); js.cancel(JOB_INSTALL) }
        else if (js.getPendingJob(JOB_LOOK) == null) plan(c, JobInfo.Builder(JOB_LOOK, ComponentName(c, UpdateJob::class.java))
            .setPeriodic(12 * HOUR).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setRequiresBatteryNotLow(true).setPersisted(true))
    }
    private fun plan(c: Context, b: JobInfo.Builder) { try { c.getSystemService(JobScheduler::class.java).schedule(b.build()) } catch (e: Exception) { Log.w(TAG, "plan", e) } }

    /** Работа в фоне: найти, скачать и поставить, если телефоном сейчас не заняты нашим приложением. */
    suspend fun background(c: Context) {
        look(c, load = true)
        val r = (state as? State.Ready)?.release ?: return
        if (visible || BubbleService.running) return
        // одна неудачная попытка в сутки: не дёргать систему и человека
        val p = c.app.prefs
        if (p.updateTried == r.version && System.currentTimeMillis() - p.updateTriedAt < 24 * HOUR) return
        if (silent(c)) { p.updateTried = r.version; p.updateTriedAt = System.currentTimeMillis(); install(c, r) } else remind(c, r)
    }

    // ------------------------------------------------------------------ кнопки

    fun checkNow(c: Context) { scope.launch { look(c.applicationContext, load = c.app.prefs.autoUpdate) } }
    /** Скачать, если ещё не скачано, и поставить прямо сейчас. */
    fun installNow(c: Context) {
        val a = c.applicationContext
        scope.launch {
            fun known() = when (val s = state) { is State.Found -> s.release; is State.Failed -> s.release; is State.Ready -> s.release; else -> null }
            if (known() == null) look(a, load = false)          // пришли из уведомления, приложение только запустилось
            val r = known() ?: return@launch
            lock.withLock { if (state !is State.Ready) fetch(a, r) }
            if (state is State.Ready) install(a, r)
        }
    }
    fun askPermission(c: Context) {
        try { c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { state = State.Failed("Откройте настройки Android → Приложения → Особый доступ → Установка неизвестных приложений → ContexTAT", null) }
    }

    // ------------------------------------------------------------------ найти и скачать

    private suspend fun look(c: Context, load: Boolean) = lock.withLock {
        if (state is State.Installing) return@withLock
        val before = state; val has = before is State.Ready || before is State.Found
        if (!has) state = State.Checking              // карточка с готовым обновлением не мигает
        val r = try { latest() } catch (e: CancellationException) { state = before; throw e } catch (e: Exception) {
            Log.w(TAG, "look", e)
            // без сети скачанное раньше всё ещё годится
            state = if (has) before else State.Failed("Не получилось узнать о новой версии. Проверьте интернет.", null); return@withLock
        }
        c.app.prefs.updateAt = System.currentTimeMillis()
        if (r == null || homemade || !Release.newer(r.version, BuildConfig.VERSION_NAME)) { clean(c, null); state = State.Latest; return@withLock }
        clean(c, r); c.app.prefs.updateKnown = r.version
        if (withContext(Dispatchers.IO) { good(c, file(c, r), r) }) state = State.Ready(r)
        else { state = State.Found(r); if (load && free(c)) fetch(c, r) }
    }

    private suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        val con = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10_000; con.readTimeout = 15_000
            con.setRequestProperty("Accept", "application/vnd.github+json"); con.setRequestProperty("User-Agent", "ContexTAT")
            if (con.responseCode != 200) throw IOException("HTTP ${con.responseCode}")
            Release.parse(con.inputStream.bufferedReader().use { it.readText() }, "arm64-v8a" in Build.SUPPORTED_ABIS)
        } finally { con.disconnect() }
    }

    private fun dir(c: Context) = File(c.cacheDir, "update")
    private fun file(c: Context, r: Release) = File(dir(c), "${r.version}.apk")
    private fun clean(c: Context, keep: Release?) { dir(c).listFiles()?.forEach { if (keep == null || !it.name.startsWith(keep.version + ".apk")) it.delete() } }

    private suspend fun fetch(c: Context, r: Release) {
        state = State.Loading(r, 0f)
        try {
            withContext(Dispatchers.IO) {
                dir(c).mkdirs(); val part = File(dir(c), "${r.version}.apk.part")
                if (dir(c).usableSpace < r.size * 3) throw IOException("На телефоне мало места для обновления")
                val con = URL(r.url).openConnection() as HttpURLConnection
                try {
                    con.connectTimeout = 15_000; con.readTimeout = 30_000; con.setRequestProperty("User-Agent", "ContexTAT")
                    // оборвалось раньше — продолжаем с того же места
                    val have = part.length().takeIf { it in 1 until r.size } ?: 0L
                    if (have > 0) con.setRequestProperty("Range", "bytes=$have-")
                    val code = con.responseCode
                    if (code != 200 && code != 206) { part.delete(); throw IOException("HTTP $code") }
                    var done = if (code == 206) have else 0L; var shown = -1
                    con.inputStream.use { from -> java.io.FileOutputStream(part, code == 206).use { to ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = from.read(buf); if (n < 0) break
                            to.write(buf, 0, n); done += n
                            val p = if (r.size > 0) (done * 100 / r.size).toInt().coerceIn(0, 100) else 0
                            if (p != shown) { shown = p; withContext(Dispatchers.Main) { state = State.Loading(r, p / 100f) } }
                        }
                    } }
                } finally { con.disconnect() }
                val f = file(c, r); f.delete()
                if (!part.renameTo(f) || !good(c, f, r)) { f.delete(); throw IOException("Файл обновления скачался с ошибкой") }
            }
            state = State.Ready(r)
        } catch (e: CancellationException) { state = State.Found(r); throw e }
        catch (e: Exception) {
            Log.w(TAG, "fetch", e)
            state = State.Failed(e.message?.takeIf { m -> m.any { it in 'а'..'я' } } ?: "Обновление не скачалось. Проверьте интернет и попробуйте ещё раз.", r)
        }
    }

    /** Файл целый, это ContexTAT и он новее установленного. Подпись при установке проверит сама система. */
    private fun good(c: Context, f: File, r: Release): Boolean {
        if (!f.exists() || r.size > 0 && f.length() != r.size) return false
        if (r.sha256.isNotEmpty()) {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val b = ByteArray(128 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            if (md.digest().joinToString("") { "%02x".format(it) } != r.sha256) return false
        }
        val info = c.packageManager.getPackageArchiveInfo(f.path, 0) ?: return false
        @Suppress("DEPRECATION") return info.packageName == c.packageName && info.versionCode > BuildConfig.VERSION_CODE
    }

    // ------------------------------------------------------------------ поставить

    private suspend fun install(c: Context, r: Release) {
        state = State.Installing(r)
        try {
            withContext(Dispatchers.IO) {
                val pi = c.packageManager.packageInstaller; val f = file(c, r)
                for (s in pi.mySessions) try { pi.abandonSession(s.sessionId) } catch (_: Exception) {}
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(c.packageName); params.setSize(f.length()); params.setInstallReason(PackageManager.INSTALL_REASON_USER)
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    s.openWrite("contextat", 0, f.length()).use { to -> f.inputStream().use { it.copyTo(to, 128 * 1024) }; s.fsync(to) }
                    // система дописывает в ответ результат, поэтому он изменяемый; адресат указан явно
                    val back = PendingIntent.getBroadcast(c, 30, Intent(c, UpdateResult::class.java).putExtra("version", r.version),
                        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(back.intentSender)
                }
            }
        } catch (e: CancellationException) { state = State.Ready(r); throw e }
        catch (e: Exception) { Log.w(TAG, "install", e); state = State.Failed("Обновление не установилось: ${e.message}", r) }
    }

    /** Ответ системы на установку. Если всё прошло, прежнее приложение уже закрыто и сюда не попадает. */
    fun result(c: Context, i: Intent) {
        val r = when (val s = state) { is State.Installing -> s.release; is State.Ready -> s.release; else -> null }
        when (val code = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> state = State.Latest
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (r != null) state = State.Ready(r)
                @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (visible && ask != null) try { c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.w(TAG, "ask", e) }
                else if (r != null) remind(c, r)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> if (r != null) state = State.Ready(r)      // человек передумал
            else -> {
                Log.w(TAG, "result $code ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                state = State.Failed(when (code) {
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "На телефоне мало места для обновления"
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> "Телефон запретил установку. Поставьте обновление вручную со страницы выпусков."
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Эта версия подписана другим ключом и не встанет поверх. Свяжите словарь с компьютером, удалите приложение и поставьте новое."
                    else -> "Обновление не установилось. Попробуйте ещё раз."
                }, r)
            }
        }
    }

    // ------------------------------------------------------------------ уведомления

    private fun open(c: Context, update: Boolean) = PendingIntent.getActivity(c, if (update) 31 else 32, Intent(c, MainActivity::class.java).putExtra("update", update).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun note(c: Context, title: String, text: String, pi: PendingIntent) {
        val n = NotificationCompat.Builder(c, App.CH_UPDATE).setSmallIcon(R.drawable.ic_stat).setAutoCancel(true).setContentIntent(pi).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).build()
        try { NotificationManagerCompat.from(c).notify(30, n) } catch (_: SecurityException) {}
    }
    /** Сама поставить не может: зовём человека, один раз на версию. */
    private fun remind(c: Context, r: Release) {
        if (c.app.prefs.updateAsked == r.version) return
        c.app.prefs.updateAsked = r.version
        note(c, "ContexTAT ${r.version} готов к установке", r.news.ifEmpty { "Нажмите, чтобы обновить. Слова и настройки останутся." }, open(c, true))
    }
    /** Первый запуск после обновления. */
    fun updated(c: Context) = note(c, "ContexTAT обновился до ${BuildConfig.VERSION_NAME}", "Слова и настройки на месте. Если пользовались кнопкой перевода, включите её снова.", open(c, false))

    const val JOB_LOOK = 41; const val JOB_INSTALL = 42
}
