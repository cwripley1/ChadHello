package io.github.cwripley1.chadhello.homes

enum class ScoreLevel { HIGH, MEDIUM, LOW }

fun scoreLevel(rating: Int): ScoreLevel = when {
    rating >= 8 -> ScoreLevel.HIGH
    rating >= 6 -> ScoreLevel.MEDIUM
    else -> ScoreLevel.LOW
}

/** Ratings out of 10 by school name, from assets/school_ratings.csv. */
fun parseRatings(csv: String): Map<String, Int> =
    csv.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }
        .associate { it.substringBeforeLast(',') to it.substringAfterLast(',').toInt() }
