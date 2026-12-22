package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Test

class BotanyTest {
    private fun photo(part: String, id: Int = 0) = ReferencePhoto("$part$id", "credit", part)

    @Test
    fun prefersWholePlantsAndFlowers() {
        val leaves = listOf(photo("leaf", 1), photo("leaf", 2), photo("leaf", 3))
        assertEquals(listOf("habit", "flower"), pickReferences(leaves + photo("flower") + photo("habit")).map { it.part })
        assertEquals(listOf("flower", "leaf"), pickReferences(leaves + photo("flower")).map { it.part })
        assertEquals(leaves.take(2), pickReferences(leaves))
        assertEquals(emptyList<ReferencePhoto>(), pickReferences(emptyList()))
    }

    @Test
    fun fitsPhotosWithoutEnlarging() {
        assertEquals(1024 to 768, fit(4000, 3000, 1024))
        assertEquals(300 to 200, fit(300, 200, 1024))
        assertEquals(256 to 1, fit(10000, 5, 256))
    }
}
