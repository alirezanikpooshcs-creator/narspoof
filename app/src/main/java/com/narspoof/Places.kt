package com.narspoof

data class LatLng(val lat: Double, val lng: Double)

data class Place(val name: String, val location: LatLng) {
    // The spinners display places with toString().
    override fun toString() = name
}

/** The places the app starts with. Add and remove places in the app; the list is saved. */
val DEFAULT_PLACES = listOf(
    Place("Home", LatLng(35.63773370384842, 51.37340176285243)),
    Place("Helia's Place", LatLng(35.731472513016975, 51.49962066693239)),
    Place("Amoozeshgah", LatLng(35.787683264633124, 51.4365820061386)),
)

private val COORDINATES = Regex("""(-?\d{1,2}\.\d+)\s*[,+\s]\s*(-?\d{1,3}\.\d+)""")

/**
 * Finds "lat,lng" in what the user typed or pasted, e.g. "35.7, 51.4" or a Google Maps link
 * such as ".../maps/place/35.637+51.373/@35.637,51.373,16z". Null if there is none.
 */
fun parseLocation(text: String): LatLng? {
    val cleaned = normalizeDigits(text).replace("%2C", ",", ignoreCase = true)
    val match = COORDINATES.find(cleaned) ?: return null
    val lat = match.groupValues[1].toDouble()
    val lng = match.groupValues[2].toDouble()
    return if (lat in -90.0..90.0 && lng in -180.0..180.0) LatLng(lat, lng) else null
}

/** Turns Persian and Arabic digits and separators into ASCII ones. */
fun normalizeDigits(text: String): String = buildString {
    for (c in text) {
        append(
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                '٫' -> '.'
                '،' -> ','
                else -> c
            }
        )
    }
}
