package io.github.khodzhaevn.contextat.sync

import android.content.Context
import android.net.Uri
import android.util.Base64
import io.github.khodzhaevn.contextat.core.SyncException
import io.github.khodzhaevn.contextat.core.SyncMerge
import io.github.khodzhaevn.contextat.core.SyncState
import io.github.khodzhaevn.contextat.data.Prefs
import io.github.khodzhaevn.contextat.data.Store
import io.github.khodzhaevn.contextat.data.now
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Общий файл в облаке (Google Диск и любой другой, который видно в выборе файлов Android). */
object CloudFile {
    /** true — в словаре появилось новое. */
    fun sync(c: Context, store: Store, uri: Uri): Boolean {
        val r = c.contentResolver
        val raw = try { r.openInputStream(uri)?.use { it.readBytes() } ?: throw FileNotFoundException() }
            catch (_: SecurityException) { throw SyncException("Доступ к файлу пропал — выберите его ещё раз") }
            catch (_: FileNotFoundException) { throw SyncException("Файл не открывается: нет интернета или его удалили с Диска") }
        val text = raw.toString(Charsets.UTF_8)
        val theirs = if (text.isBlank()) null else SyncMerge.decode(text)      // повреждённый не перезаписываем
        val (both, changed) = store.exchange(theirs ?: SyncState())
        // сравниваем смысл: компьютер пишет то же самое с другим порядком полей
        if (theirs == null || !SyncMerge.merge(theirs, SyncState(), now()).same(both)) {
            val data = SyncMerge.encode(both).toByteArray()
            var error: Exception? = null
            for (mode in listOf("wt", "rwt", "w")) try {
                (r.openOutputStream(uri, mode) ?: throw FileNotFoundException()).use { it.write(data) }
                error = null; break
            } catch (e: Exception) { error = e }
            if (error != null) throw SyncException("Файл не записывается: ${error.message ?: "нет доступа"}")
        }
        return changed
    }
}

/** Компьютер в домашней сети: ключ и адреса — из QR-кода в разделе «Телефон». */
object WifiLink {
    class Pair(val name: String, val hosts: List<String>, val port: Int, val key: String)

    /** Разобрать код с компьютера; null — это не он. */
    fun parse(link: String): Pair? {
        val u = try { Uri.parse(link.trim()) } catch (_: Exception) { return null }
        if (u.scheme != "contextat" || u.host != "pair") return null
        val key = u.getQueryParameter("k").orEmpty(); if (key.length < 16) return null
        return Pair(u.getQueryParameter("n").orEmpty().ifEmpty { "Компьютер" }, u.getQueryParameter("h").orEmpty().split(',').filter { it.isNotEmpty() },
            u.getQueryParameter("p")?.toIntOrNull() ?: 47321, key)
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun digest(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b))
    private fun sign(key: String, vararg parts: String): String =
        hex(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }.doFinal(parts.joinToString("\n").toByteArray()))

    private class NotOurs : Exception()

    private fun post(host: String, port: Int, key: String, body: ByteArray): ByteArray {
        val nonce = Base64.encodeToString(ByteArray(12).also { SecureRandom().nextBytes(it) }, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val c = URL("http://$host:$port/sync").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 1500; c.readTimeout = 20000; c.requestMethod = "POST"; c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("X-Nonce", nonce); c.setRequestProperty("X-Sign", sign(key, "sync", nonce, digest(body)))
            c.setRequestProperty("X-Device-Name", android.os.Build.MODEL.filter { it.code in 32..126 }.ifEmpty { "Android" })
            c.outputStream.use { it.write(body) }
            if (c.responseCode == 403) throw SyncException("Компьютер не узнал телефон: код сменили. Отсканируйте новый QR-код")
            if (c.responseCode != 200) throw NotOurs()
            val reply = c.inputStream.use { it.readBytes() }
            if (c.getHeaderField("X-Sign") != sign(key, "ok", nonce, digest(reply))) throw NotOurs()
            return reply
        } finally { c.disconnect() }
    }

    /** Адрес сменился — спросить всю сеть: «ContexTAT?». */
    private fun search(): List<kotlin.Pair<String, Int>> {
        val found = ArrayList<kotlin.Pair<String, Int>>()
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; s.soTimeout = 400
                val ask = "ContexTAT?".toByteArray()
                val targets = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast } +
                    InetAddress.getByName("255.255.255.255")
                for (t in targets) try { s.send(DatagramPacket(ask, ask.size, t, 47321)) } catch (_: Exception) {}
                val end = System.currentTimeMillis() + 1500
                val buf = ByteArray(64)
                while (System.currentTimeMillis() < end) try {
                    val p = DatagramPacket(buf, buf.size); s.receive(p)
                    val t = String(p.data, 0, p.length)
                    if (t.startsWith("ContexTAT!")) t.substring(10).toIntOrNull()?.let { found += (p.address.hostAddress ?: "") to it }
                } catch (_: SocketTimeoutException) {}
            }
        } catch (_: Exception) {}
        return found.distinct()
    }

    /** true — пришло новое; null — компьютера сейчас нет в сети (это не ошибка). */
    fun sync(store: Store, prefs: Prefs): Boolean? {
        val key = prefs.pcKey
        val body = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(SyncMerge.encode(store.snapshot()).toByteArray()) } }.toByteArray()
        val tried = HashSet<kotlin.Pair<String, Int>>()
        fun attempt(list: List<kotlin.Pair<String, Int>>): ByteArray? {
            for (h in list) if (tried.add(h)) try {
                val r = post(h.first, h.second, key, body)
                prefs.pcHosts = (listOf(h.first) + prefs.pcHosts.split(',').filter { it.isNotEmpty() && it != h.first }).take(4).joinToString(",")
                prefs.pcPort = h.second
                return r
            } catch (e: SyncException) { throw e } catch (_: Exception) {}
            return null
        }
        val reply = attempt(prefs.pcHosts.split(',').filter { it.isNotEmpty() }.map { it to prefs.pcPort }) ?: attempt(search()) ?: return null
        val both = SyncMerge.decode(GZIPInputStream(reply.inputStream()).bufferedReader().use { it.readText() })
        return store.exchange(both).second
    }
}
