package io.github.khodzhaevn.contextat.update

import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Обновление, пока приложение закрыто. */
class UpdateJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val works = HashMap<Int, Job>()

    override fun onStartJob(p: JobParameters): Boolean {
        works[p.jobId] = scope.launch {
            try { Updater.background(applicationContext) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Update", "job", e) }
            jobFinished(p, false)
        }
        return true
    }
    /** Пропал Wi-Fi или кончилось время: система позовёт ещё раз, недокачанное останется. */
    override fun onStopJob(p: JobParameters): Boolean { works.remove(p.jobId)?.cancel(); return true }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

/** Сюда система сообщает, чем кончилась установка. */
class UpdateResult : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Updater.result(c.applicationContext, i)
}
