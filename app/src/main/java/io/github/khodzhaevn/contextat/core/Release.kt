package io.github.khodzhaevn.contextat.core

import org.json.JSONObject

/** Выпуск приложения на GitHub: какой файл нужен этому телефону и новее ли он установленного. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String, val news: String) {
    companion object {
        fun newer(a: String, b: String): Boolean {
            fun parts(v: String) = v.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
            val x = parts(a); val y = parts(b)
            for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
            return false
        }

        /** Ответ GitHub о последнем выпуске; null — нужного файла в нём нет. */
        fun parse(json: String, arm64: Boolean): Release? {
            val o = JSONObject(json); val tag = o.optString("tag_name")
            if (o.optBoolean("draft") || o.optBoolean("prerelease") || !Regex("""v\d+(\.\d+)+""").matches(tag)) return null
            val name = if (arm64) "ContexTAT.apk" else "ContexTAT-old-phones.apk"
            val files = o.optJSONArray("assets") ?: return null
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i); if (f.optString("name") != name) continue
                val url = f.optString("browser_download_url"); if (!url.startsWith("https://")) return null
                val hash = if (f.isNull("digest")) "" else f.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase().orEmpty()
                val news = o.optString("body").lineSequence().firstOrNull { it.startsWith(NEWS) }?.removePrefix(NEWS)?.trim().orEmpty()
                return Release(tag.removePrefix("v"), url, f.optLong("size"), hash, news)
            }
            return null
        }
        /** С этих слов начинается строка описания выпуска; её пишет сборка (ci.yml). */
        private const val NEWS = "Что нового:"
    }
}
