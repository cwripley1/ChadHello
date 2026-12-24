package io.github.cwripley1.chadhello.update

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShareAppTest {
    @Test
    fun sharesTheSameLinkAsTheReadme() = assertTrue("($DOWNLOAD_LINK)" in File("../README.md").readText())
}
