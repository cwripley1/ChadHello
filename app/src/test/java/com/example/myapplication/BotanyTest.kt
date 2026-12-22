package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BotanyTest {
    private fun match(name: String, scientific: String, confidence: Double) = PlantMatch(name, scientific, confidence)

    @Test
    fun combinesAPlantSeenInSeveralPhotos() {
        val plants = groupPlants(
            listOf(
                "a" to listOf(match("Ocotillo", "Fouquieria splendens", 0.6), match("Agave", "Agave americana", 0.9)),
                "b" to listOf(match("Ocotillo plant", "fouquieria splendens ", 0.8)),
                "c" to emptyList()
            )
        )
        assertEquals(listOf("Ocotillo plant", "Agave"), plants.map { it.commonName })
        assertEquals(listOf("a", "b"), plants[0].photos)
        assertEquals(0.8, plants[0].bestConfidence, 0.0)
    }

    @Test
    fun countsAPhotoOncePerPlant() {
        val twice = listOf(match("Agave", "Agave americana", 0.5), match("Agave", "Agave americana", 0.7))
        assertEquals(listOf("a"), groupPlants(listOf("a" to twice)).single().photos)
    }

    @Test
    fun samplesRepeatForTheSamePhoto() {
        val photo = byteArrayOf(1, 2, 3)
        assertEquals(samplePlants(photo), samplePlants(photo.clone()))
        assertEquals(2, samplePlants(photo).distinct().size)
        assertTrue(groupPlants<String>(emptyList()).isEmpty())
    }

    @Test
    fun fitsPhotosWithoutEnlarging() {
        assertEquals(1024 to 768, fit(4000, 3000, 1024))
        assertEquals(300 to 200, fit(300, 200, 1024))
        assertEquals(256 to 1, fit(10000, 5, 256))
    }
}
