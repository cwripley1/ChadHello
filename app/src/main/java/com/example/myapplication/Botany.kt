package com.example.myapplication

/** One plant recognized in one photo. [confidence] runs from 0 to 1. */
data class PlantMatch(val commonName: String, val scientificName: String, val confidence: Double)

/** One plant and every photo it was seen in. */
data class Plant<Photo>(
    val commonName: String,
    val scientificName: String,
    val bestConfidence: Double,
    val photos: List<Photo>
)

/** Finds the plants in a photo, given as a JPEG with no location or other metadata. */
fun interface PlantIdentifier {
    suspend fun identify(jpeg: ByteArray): List<PlantMatch>
}

/** Stands in for the vision model. BotanyScreen says so on screen; remove that note when this is replaced. */
val samplePlantIdentifier = PlantIdentifier { samplePlants(it) }

private val SAMPLES = listOf(
    PlantMatch("Saguaro", "Carnegiea gigantea", 0.97),
    PlantMatch("Blue palo verde", "Parkinsonia florida", 0.91),
    PlantMatch("Bougainvillea", "Bougainvillea glabra", 0.88),
    PlantMatch("Ocotillo", "Fouquieria splendens", 0.84),
    PlantMatch("Desert marigold", "Baileya multiradiata", 0.76)
)

/** Two sample plants, always the same ones for the same photo. */
fun samplePlants(jpeg: ByteArray): List<PlantMatch> {
    val first = jpeg.contentHashCode().mod(SAMPLES.size)
    return listOf(SAMPLES[first], SAMPLES[(first + 1) % SAMPLES.size])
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
