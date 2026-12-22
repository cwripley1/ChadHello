package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Test

class BotanyTest {
    private fun compare(plantNet: String, vararg claude: String) = agreement(
        PlantNetMatch(null, plantNet, 0.5, null),
        claude.map { PlantMatch(it, it, Confidence.HIGH) }
    )

    @Test
    fun comparesNames() {
        assertEquals(Agreement.SPECIES, compare("Carnegiea gigantea", "Opuntia", "carnegiea  gigantea"))
        assertEquals(Agreement.SPECIES, compare("Lantana × hybrida", "Lantana x hybrida"))
        assertEquals(Agreement.SPECIES, compare("Agave americana", "Agave americana var. marginata"))
        assertEquals(Agreement.GENUS, compare("Agave americana", "Agave sp."))
        assertEquals(Agreement.GENUS, compare("Agave americana", "Agave"))
        assertEquals(Agreement.NONE, compare("Agave americana", "Aloe americana"))
        assertEquals(Agreement.NONE, compare("Agave americana"))
    }

    @Test
    fun fitsPhotosWithoutEnlarging() {
        assertEquals(1024 to 768, fit(4000, 3000, 1024))
        assertEquals(300 to 200, fit(300, 200, 1024))
        assertEquals(256 to 1, fit(10000, 5, 256))
    }
}
