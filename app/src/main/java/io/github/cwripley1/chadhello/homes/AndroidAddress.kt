package io.github.cwripley1.chadhello.homes

/** An address from Android's Geocoder, on one line like "2535 E Taxidea Way, Phoenix, AZ 85048, USA". */
data class AndroidAddress(val line: String, val point: GeoPoint, val distanceMeters: Double) {
    private val local = line.removeSuffix(", USA")

    val street: String get() = local.substringBefore(',').trim()

    /** City, state and ZIP; blank if the address is only one part. */
    val area: String get() = local.substringAfter(',', "").trim()

    /** Null when there's no house number, such as for a road or a plus code. */
    val zillowUrl: String?
        get() = if (!Regex("\\d+[A-Za-z]? .+").matches(street) || area.isEmpty()) null
        else "https://www.zillow.com/homes/" + "$street, $area".replace("#", "").replace(Regex("\\s+"), "-") + "_rb/"
}

/** Tidies a pasted address. A bare street gets the state, so it isn't looked up in another one. */
fun addressQuery(typed: String): String {
    val tidy = typed.replace(Regex("\\s+"), " ").trim().trimEnd(',')
    val hasPlace = ',' in tidy || Regex("\\b\\d{5}(-\\d{4})?$").containsMatchIn(tidy)
    return if (hasPlace) tidy else "$tidy, Arizona"
}

private val STREET_FILLER = setOf(
    "n", "s", "e", "w", "ne", "nw", "se", "sw", "north", "south", "east", "west",
    "st", "street", "rd", "road", "ave", "avenue", "dr", "drive", "ln", "lane", "way", "ct", "court", "pl", "place",
    "blvd", "boulevard", "cir", "circle", "pkwy", "parkway", "ter", "terrace", "trl", "trail", "loop"
)

/** Whether two addresses have the same house number and share a word of the street's name. */
fun isSameHouse(one: String, other: String): Boolean {
    fun words(address: String) = address.substringBefore(',').lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    val first = words(one)
    val second = words(other)
    val number = first.firstOrNull()?.takeIf { it[0].isDigit() } ?: return false
    if (second.firstOrNull() != number) return false
    return first.drop(1).any { it !in STREET_FILLER && it in second.drop(1) }
}
