package io.github.khodzhaevn.contextat

import io.github.khodzhaevn.contextat.core.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    @Test fun versionsCompareAsNumbers() {
        assertTrue(Release.newer("1.1.10", "1.1.9")); assertTrue(Release.newer("v1.1.2", "1.0.30")); assertTrue(Release.newer("2.0", "1.9.9"))
        for ((a, b) in listOf("1.1.2" to "1.1.2", "1.1.2" to "1.1.10", "1.1" to "1.1.0", "" to "1.1.2", "мусор" to "1.1.2")) assertEquals("$a — $b", false, Release.newer(a, b))
    }

    private fun json(tag: String = "v1.1.3", files: String = FILES, more: String = "") =
        """{"tag_name":"$tag","draft":false,"prerelease":false$more,"body":"Что нового: Обновление само\r\n\r\nЕсли ContexTAT уже стоит","assets":[$files]}"""

    @Test fun picksFileForThisPhone() {
        val r = Release.parse(json(), true)!!
        assertEquals("1.1.3", r.version); assertEquals("https://github.com/x/ContexTAT.apk", r.url); assertEquals("ab12", r.sha256); assertEquals("Обновление само", r.news); assertTrue(r.size == 43L)
        val old = Release.parse(json(), false)!!
        assertEquals("https://github.com/x/old.apk", old.url); assertEquals("", old.sha256)
    }

    @Test fun ignoresWhatCannotBeInstalled() {
        assertNull(Release.parse(json(files = ""), true)); assertNull(Release.parse(json(tag = "models"), true))
        assertNull(Release.parse(json().replace("\"draft\":false", "\"draft\":true"), true))
        assertNull(Release.parse(json(files = """{"name":"ContexTAT.apk","browser_download_url":"http://x/a.apk","size":1}"""), true))
    }

    private companion object {
        const val FILES = """{"name":"ContexTAT-old-phones.apk","browser_download_url":"https://github.com/x/old.apk","size":40,"digest":null},{"name":"ContexTAT.apk","browser_download_url":"https://github.com/x/ContexTAT.apk","size":43,"digest":"sha256:AB12"}"""
    }
}
