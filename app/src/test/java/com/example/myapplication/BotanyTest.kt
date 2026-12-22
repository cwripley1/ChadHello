package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BotanyTest {
    private fun compare(plantNet: List<String>, vararg claude: String) = agreementText(
        plantNet.map { PlantNetMatch(null, it, 0.5, null) },
        claude.map { PlantMatch(it, it, Confidence.HIGH) }
    )

    @Test
    fun comparesNames() {
        val same = "Both name the same species"
        assertEquals(same, compare(listOf("Carnegiea gigantea"), "Opuntia", "carnegiea  gigantea"))
        assertEquals(same, compare(listOf("Bauhinia × blakeana"), "Bauhinia x blakeana"))
        assertEquals(same, compare(listOf("Agave americana"), "Agave americana var. marginata"))
        assertEquals("Both name the same genus", compare(listOf("Bauhinia purpurea"), "Bauhinia sp."))
        assertEquals("Both name the same genus", compare(listOf("Agave americana"), "Agave"))
        assertEquals("They disagree", compare(listOf("Agave americana"), "Aloe americana"))
    }

    @Test
    fun comparesWithLowerChoices() {
        val choices = listOf("Bauhinia purpurea", "Bauhinia variegata", "Cercis canadensis")
        assertEquals("Claude names Pl@ntNet's choice 2", compare(choices, "Bauhinia variegata"))
        assertEquals("Claude names the genus of Pl@ntNet's choice 3", compare(choices, "Cercis sp."))
        assertNull(compare(choices))
        assertNull(compare(emptyList(), "Bauhinia"))
    }

    @Test
    fun fitsPhotosWithoutEnlarging() {
        assertEquals(1024 to 768, fit(4000, 3000, 1024))
        assertEquals(300 to 200, fit(300, 200, 1024))
        assertEquals(256 to 1, fit(10000, 5, 256))
    }
}
