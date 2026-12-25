package io.github.cwripley1.chadhello.botany

import io.github.cwripley1.chadhello.shared.KeyService
import io.github.cwripley1.chadhello.shared.keyProblem
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlantNetTest {
    private fun reply(names: String = "\"Saguaro\"", photo: String = "https://bs.plantnet.org/image/m/abc") =
        """{"results":[{"score":0.91,"species":{"scientificNameWithoutAuthor":"Carnegiea gigantea","commonNames":[$names]},
        "images":[{"organ":"leaf","author":"Ana","license":"cc-by-sa","url":{"o":"x","m":"$photo","s":"y"}}]}]}"""

    @Test
    fun readsChoices() = assertEquals(
        listOf(
            PlantNetMatch(
                "Saguaro", "Carnegiea gigantea", 0.91,
                listOf(ReferencePhoto("https://bs.plantnet.org/image/m/abc", "Ana / Pl@ntNet, CC BY-SA", "leaf"))
            )
        ),
        parsePlantNet(reply())
    )

    @Test
    fun copesWithMissingParts() {
        assertNull(parsePlantNet(reply(names = "")).single().commonName)
        assertTrue(parsePlantNet(reply(photo = "https://example.com/a.jpg")).single().references.isEmpty())
        assertTrue(parsePlantNet("""{"results":[]}""").isEmpty())
        assertThrows(IOException::class.java) { parsePlantNet("<html>") }
    }

    @Test
    fun wrapsPhotosForUpload() = assertEquals(
        "--b\r\nContent-Disposition: form-data; name=\"images\"; filename=\"photo1.jpg\"\r\n" +
            "Content-Type: image/jpeg\r\n\r\nONE\r\n" +
            "--b\r\nContent-Disposition: form-data; name=\"images\"; filename=\"photo2.jpg\"\r\n" +
            "Content-Type: image/jpeg\r\n\r\nTWO\r\n--b--\r\n",
        String(formBody(photoFields("images", listOf("ONE".toByteArray(), "TWO".toByteArray())), "b"))
    )

    @Test
    fun checksTheKeyFormat() {
        assertNull(keyProblem(KeyService.PLANTNET, "2b10" + "x".repeat(20)))
        assertNotNull(keyProblem(KeyService.PLANTNET, "abc&project=other"))
        assertNotNull(keyProblem(KeyService.PLANTNET, "sk-ant-api03-" + "x".repeat(40)))
    }
}
