package com.example.myapplication

/** How sure Claude says it is. It isn't a measured accuracy, so it's words rather than a percentage. */
enum class Confidence(val label: String) { LOW("low"), MEDIUM("medium"), HIGH("high") }

/** One plant Claude recognized in a photo. */
data class PlantMatch(val commonName: String, val scientificName: String, val confidence: Confidence)

/** One of Pl@ntNet's choices for a plant. [score] runs from 0 to 1. */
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

/** How Claude's plants compare with Pl@ntNet's choices, which are in order with the best first. Null if either has none. */
fun agreementText(plantNet: List<PlantNetMatch>, claude: List<PlantMatch>): String? {
    if (plantNet.isEmpty() || claude.isEmpty()) return null
    val choices = plantNet.map { nameParts(it.scientificName) }
    val named = claude.map { nameParts(it.scientificName) }
    val sameSpecies = choices.indexOfFirst { it.second != null && it in named }
    val sameGenus = choices.indexOfFirst { choice -> named.any { it.first == choice.first } }
    return when {
        sameSpecies == 0 -> "Both name the same species"
        sameSpecies > 0 -> "Claude names Pl@ntNet's choice ${sameSpecies + 1}"
        sameGenus == 0 -> "Both name the same genus"
        sameGenus > 0 -> "Claude names the genus of Pl@ntNet's choice ${sameGenus + 1}"
        else -> "They disagree"
    }
}

/** Genus and species, leaving out hybrid marks, "sp." and anything after the species, such as a variety. */
private fun nameParts(scientificName: String): Pair<String, String?> {
    val words = scientificName.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() && it != "×" && it != "x" }
    return words.firstOrNull().orEmpty() to words.getOrNull(1)?.takeUnless { it.trimEnd('.') in setOf("sp", "spp", "species") }
}
