package io.github.cwripley1.chadhello.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateTest {
    private val url = "https://github.com/cwripley1/ChadHello/releases/download/v1.0.12/ChadHello.apk"

    private fun release(
        tag: String = "v1.0.12",
        name: String = "ChadHello.apk",
        url: String = this.url,
        digest: String = "\"sha256:AB12\""
    ) = """{"tag_name":"$tag","assets":[{"name":"notes.txt"},
        {"name":"$name","size":8011669,"digest":$digest,"browser_download_url":"$url"}]}"""

    @Test
    fun readsTheRelease() =
        assertEquals(AppUpdate("1.0.12", 12, url, 8011669, "ab12"), parseRelease(release()))

    @Test
    fun ignoresReleasesItCannotCheck() {
        assertNull(parseRelease(release(tag = "nightly")))
        assertNull(parseRelease(release(name = "ChadHello-1.0.10.apk")))
        assertNull(parseRelease(release(digest = "null")))
        assertNull(parseRelease(release(url = "https://example.com/ChadHello.apk")))
        assertNull(parseRelease("""{"tag_name":"v1.0.12","assets":[]}"""))
    }
}
