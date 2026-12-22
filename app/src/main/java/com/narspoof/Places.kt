package com.narspoof

data class LatLng(val lat: Double, val lng: Double)

data class Place(val id: String, val name: String, val location: LatLng) {
    // The spinners display places with toString().
    override fun toString() = name
}

/** Predefined places in Tehran. The first two are the default From and To. */
val TEHRAN_PLACES = listOf(
    Place("home", "Home", LatLng(35.63773370384842, 51.37340176285243)),
    Place("helia", "Helia's Place", LatLng(35.731472513016975, 51.49962066693239)),
    Place("amoozeshgah", "Amoozeshgah", LatLng(35.787683264633124, 51.4365820061386)),
)
