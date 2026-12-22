package com.example.myapplication

/** How sure the model is. It isn't a measured accuracy, so it's words rather than a percentage. */
enum class Confidence(val label: String) { LOW("Low"), MEDIUM("Medium"), HIGH("High") }

/** One plant recognized in one photo. */
data class PlantMatch(val commonName: String, val scientificName: String, val confidence: Confidence)

/** One plant and every photo it was seen in. */
data class Plant<Photo>(
    val commonName: String,
    val scientificName: String,
    val bestConfidence: Confidence,
    val photos: List<Photo>
)

/** Finds the plants in a photo, given as a JPEG with no location or other metadata. */
fun interface PlantIdentifier {
    suspend fun identify(jpeg: ByteArray): List<PlantMatch>
}

/** Combines matches across photos into one entry per plant, the most often seen first. */
fun <Photo> groupPlants(matches: List<Pair<Photo, List<PlantMatch>>>): List<Plant<Photo>> =
    matches.flatMap { (photo, plants) -> plants.map { photo to it } }
        .groupBy { (_, plant) -> plant.scientificName.trim().lowercase() }
        .values.map { seen ->
            val best = seen.maxBy { (_, plant) -> plant.confidence }.second
            Plant(best.commonName, best.scientificName, best.confidence, seen.map { it.first }.distinct())
        }
        .sortedWith(compareByDescending<Plant<Photo>> { it.photos.size }.thenBy { it.commonName })
