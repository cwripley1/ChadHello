package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BotanyTest {
    private fun match(name: String, scientific: String, confidence: Confidence) = PlantMatch(name, scientific, confidence)

    @Test
    fun combinesAPlantSeenInSeveralPhotos() {
        val plants = groupPlants(
            listOf(
                "a" to listOf(
                    match("Ocotillo", "Fouquieria splendens", Confidence.LOW),
                    match("Agave", "Agave americana", Confidence.HIGH)
                ),
                "b" to listOf(match("Ocotillo plant", "fouquieria splendens ", Confidence.MEDIUM)),
                "c" to emptyList()
            )
        )
        assertEquals(listOf("Ocotillo plant", "Agave"), plants.map { it.commonName })
        assertEquals(listOf("a", "b"), plants[0].photos)
        assertEquals(Confidence.MEDIUM, plants[0].bestConfidence)
    }

    @Test
    fun countsAPhotoOncePerPlant() {
        val twice = List(2) { match("Agave", "Agave americana", Confidence.HIGH) }
        assertEquals(listOf("a"), groupPlants(listOf("a" to twice)).single().photos)
        assertTrue(groupPlants<String>(emptyList()).isEmpty())
    }

    @Test
    fun fitsPhotosWithoutEnlarging() {
        assertEquals(1024 to 768, fit(4000, 3000, 1024))
        assertEquals(300 to 200, fit(300, 200, 1024))
        assertEquals(256 to 1, fit(10000, 5, 256))
    }
}
