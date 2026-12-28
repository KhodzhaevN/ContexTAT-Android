package io.github.khodzhaevn.contextat.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.khodzhaevn.contextat.core.SyncException
import io.github.khodzhaevn.contextat.data.Prefs
import io.github.khodzhaevn.contextat.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Когда обмениваться: открыли приложение, сохранили слово, закончили повторение, нажали кнопку. */
class SyncHub(private val c: Context, private val store: Store, private val prefs: Prefs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val one = Mutex()
    private var waiting: Job? = null
    private var doneRev = -1

    var busy by mutableStateOf(false); private set
    var cloudError by mutableStateOf(""); private set
    var pcError by mutableStateOf(""); private set
    var pcAway by mutableStateOf(false); private set

    val on: Boolean get() = prefs.cloudUri.isNotEmpty() || prefs.pcKey.isNotEmpty()

    init {
        // правка словаря: подождать, вдруг сохраняют подряд, и отправить
        scope.launch { store.rev.collect { if (it > 0 && it != doneRev) soon(5000) } }
    }

    fun soon(ms: Long = 0) {
        if (!on) return
        waiting?.cancel()
        waiting = scope.launch { delay(ms); run() }
    }

    private suspend fun run() = one.withLock {
        // (начатый обмен не прерываем: новая правка подождёт в очереди)
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            busy = true
            try {
                if (prefs.pcKey.isNotEmpty() && onWifi()) pc()
                if (prefs.cloudUri.isNotEmpty()) cloud()
            } finally { doneRev = store.rev.value; busy = false }
        }
    }

    private fun onWifi(): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return true
        return cm.getNetworkCapabilities(cm.activeNetwork)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } ?: false
    }

    private fun pc() {
        try {
            val r = WifiLink.sync(store, prefs)
            pcError = ""; pcAway = r == null
            if (r != null) prefs.pcAt = System.currentTimeMillis()
        } catch (e: SyncException) { pcError = e.message.orEmpty() }
        catch (e: Exception) { Log.w("Sync", "wifi", e); pcError = "Не получилось: ${e.message}" }
    }

    private fun cloud() {
        try {
            CloudFile.sync(c, store, Uri.parse(prefs.cloudUri))
            cloudError = ""; prefs.cloudAt = System.currentTimeMillis()
        } catch (e: SyncException) { cloudError = e.message.orEmpty() }
        catch (e: Exception) { Log.w("Sync", "cloud", e); cloudError = "Не получилось: ${e.message}" }
    }
}
