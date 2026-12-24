package io.github.cwripley1.chadhello.botany

/** Pl@ntNet, called from the phone or through this app's server. Every call throws a ServiceException for a problem that would hit every photo. */
interface PlantNetService {
    /** Takes photos of a single plant. Returns its best choices first, or none if it sees no plant. */
    suspend fun identify(jpegs: List<ByteArray>): List<PlantNetMatch>
}

/** Claude, called from the phone or through this app's server. */
interface ClaudeService {
    /** Names the plant without any suggestions. */
    suspend fun identify(jpegs: List<ByteArray>): List<PlantMatch>

    /** Picks which of several species the photos show. */
    suspend fun pick(jpegs: List<ByteArray>, choices: List<PickChoice>): ClaudePick
}

/** How sure Claude says it is. It isn't a measured accuracy, so it's words rather than a percentage. */
enum class Confidence(val label: String) { LOW("low"), MEDIUM("medium"), HIGH("high") }

/** A plant Claude recognized. */
data class PlantMatch(val commonName: String, val scientificName: String, val confidence: Confidence)

/** One of Pl@ntNet's choices for a plant. [score] runs from 0 to 1. */
data class PlantNetMatch(
    val commonName: String?,
    val scientificName: String,
    val score: Double,
    val references: List<ReferencePhoto>
)

/** Which of Pl@ntNet's choices Claude thinks matches, counting from 0, or null if none does. [commonName] may be blank. */
data class ClaudePick(val choice: Int?, val commonName: String, val confidence: Confidence, val reason: String, val nextPhoto: String)

/** A photo of the species from Pl@ntNet, which must be shown with its [credit]. [part] is what it shows, like "flower". */
data class ReferencePhoto(val url: String, val credit: String, val part: String)

/**
 * A whole-plant photo and a flower photo if there are any, then whatever else there is. Pl@ntNet lists the photos
 * most like the user's first, so taking the first ones would often show only leaves.
 */
fun pickReferences(photos: List<ReferencePhoto>, count: Int = 2): List<ReferencePhoto> {
    val preferred = listOf("habit", "flower", "fruit").mapNotNull { part -> photos.firstOrNull { it.part == part } }
    return (preferred + photos).distinct().take(count)
}

fun partLabel(part: String): String = when (part) {
    "habit" -> "Whole plant"
    "flower", "leaf", "fruit", "bark" -> part.replaceFirstChar(Char::uppercase)
    else -> "Photo"
}

/** The everyday name to show first: Claude's, or else Pl@ntNet's, or else the scientific name. */
fun headline(pick: ClaudePick, match: PlantNetMatch): String =
    (pick.commonName.ifBlank { match.commonName.orEmpty() }.ifBlank { match.scientificName })
        .replaceFirstChar(Char::uppercase)
