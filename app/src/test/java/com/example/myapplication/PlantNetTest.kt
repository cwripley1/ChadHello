package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class PlantNetTest {
    private fun reply(names: String = "\"Saguaro\"", photo: String = "https://bs.plantnet.org/image/m/abc") =
        """{"results":[{"score":0.91,"species":{"scientificNameWithoutAuthor":"Carnegiea gigantea","commonNames":[$names]},
        "images":[{"author":"Ana","license":"cc-by-sa","url":{"o":"x","m":"$photo","s":"y"}}]}]}"""

    @Test
    fun readsTheTopMatch() = assertEquals(
        PlantNetMatch(
            "Saguaro", "Carnegiea gigantea", 0.91,
            ReferencePhoto("https://bs.plantnet.org/image/m/abc", "Ana / Pl@ntNet, CC BY-SA")
        ),
        parsePlantNet(reply())
    )

    @Test
    fun copesWithMissingParts() {
        assertNull(parsePlantNet(reply(names = ""))?.commonName)
        assertNull(parsePlantNet(reply(photo = "https://example.com/a.jpg"))?.reference)
        assertNull(parsePlantNet("""{"results":[]}"""))
        assertThrows(IOException::class.java) { parsePlantNet("<html>") }
    }

    @Test
    fun wrapsThePhotoForUpload() = assertEquals(
        "--b\r\nContent-Disposition: form-data; name=\"images\"; filename=\"photo.jpg\"\r\n" +
            "Content-Type: image/jpeg\r\n\r\nJPEG\r\n--b--\r\n",
        String(plantNetBody("JPEG".toByteArray(), "b"))
    )

    @Test
    fun checksTheKeyFormat() {
        assertNull(keyProblem(KeyService.PLANTNET, "2b10" + "x".repeat(20)))
        assertNotNull(keyProblem(KeyService.PLANTNET, "abc&project=other"))
        assertNotNull(keyProblem(KeyService.PLANTNET, "sk-ant-api03-" + "x".repeat(40)))
    }
}
