package com.example.myapplication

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
