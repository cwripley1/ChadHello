package com.example.myapplication

/** How sure Claude says it is. It isn't a measured accuracy, so it's words rather than a percentage. */
enum class Confidence(val label: String) { LOW("low"), MEDIUM("medium"), HIGH("high") }

/** One plant Claude recognized in a photo. */
data class PlantMatch(val commonName: String, val scientificName: String, val confidence: Confidence)

/** Pl@ntNet's top species for a photo. [score] runs from 0 to 1. */
data class PlantNetMatch(
    val commonName: String?,
    val scientificName: String,
    val score: Double,
    val reference: ReferencePhoto?
)

/** A photo of the species from Pl@ntNet, which must be shown with its [credit]. */
data class ReferencePhoto(val url: String, val credit: String)

/** A problem that would hit every photo, such as a bad key, with a message to show. Never contains the key. */
class ServiceException(message: String) : Exception(message)

enum class Agreement(val label: String) {
    SPECIES("Both name the same species"),
    GENUS("Both name the same genus"),
    NONE("They disagree")
}

/** Whether any of Claude's plants is the one Pl@ntNet named. */
fun agreement(plantNet: PlantNetMatch, claude: List<PlantMatch>): Agreement {
    val target = nameParts(plantNet.scientificName)
    val others = claude.map { nameParts(it.scientificName) }
    return when {
        others.any { it.first == target.first && it.second != null && it.second == target.second } -> Agreement.SPECIES
        others.any { it.first == target.first } -> Agreement.GENUS
        else -> Agreement.NONE
    }
}

/** Genus and species, leaving out hybrid marks, "sp." and anything after the species, such as a variety. */
private fun nameParts(scientificName: String): Pair<String, String?> {
    val words = scientificName.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() && it != "×" && it != "x" }
    return words.firstOrNull().orEmpty() to words.getOrNull(1)?.takeUnless { it.trimEnd('.') in setOf("sp", "spp", "species") }
}
