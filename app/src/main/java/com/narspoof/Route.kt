package com.narspoof

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Supplies the path to travel between two places. Swap the implementation to follow real roads. */
fun interface RouteProvider {
    fun route(from: Place, to: Place): Route
}

/** Fallback when no road route is available: a straight line. */
val StraightLineRoutes = RouteProvider { from, to -> Route(listOf(from.location, to.location)) }

data class RoutePoint(val position: LatLng, val bearingDegrees: Float)

/** A polyline, with the position at any distance travelled along it. */
class Route(private val points: List<LatLng>) {

    init {
        require(points.size >= 2) { "A route needs at least two points" }
    }

    // cumulative[i] = metres from the start to points[i]
    private val cumulative = DoubleArray(points.size).also { acc ->
        for (i in 1 until points.size) acc[i] = acc[i - 1] + distanceMeters(points[i - 1], points[i])
    }

    val lengthMeters: Double get() = cumulative.last()

    /** Where you are after travelling [meters] from the start. Stays at the end once past it. */
    fun positionAt(meters: Double): RoutePoint {
        val d = meters.coerceIn(0.0, lengthMeters)
        val hit = cumulative.binarySearch(d)
        val end = (if (hit >= 0) hit else -hit - 1).coerceIn(1, points.lastIndex)
        val a = points[end - 1]
        val b = points[end]
        val segment = cumulative[end] - cumulative[end - 1]
        val t = if (segment > 0) (d - cumulative[end - 1]) / segment else 1.0
        return RoutePoint(
            LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t),
            bearingDegrees(a, b),
        )
    }
}

private const val EARTH_RADIUS_M = 6_371_000.0

fun distanceMeters(a: LatLng, b: LatLng): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2) * sin(dLng / 2)
    return 2 * EARTH_RADIUS_M * asin(sqrt(h))
}

/** Decodes an encoded polyline (Google's format, 5 decimal places), as used by Neshan. */
fun decodePolyline(encoded: String): List<LatLng> {
    val points = ArrayList<LatLng>()
    var index = 0
    var lat = 0
    var lng = 0
    fun nextValue(): Int {
        var result = 0
        var shift = 0
        var b: Int
        do {
            b = encoded[index++].code - 63
            result = result or ((b and 0x1f) shl shift)
            shift += 5
        } while (b >= 0x20)
        return if (result and 1 != 0) (result shr 1).inv() else result shr 1
    }
    while (index < encoded.length) {
        lat += nextValue()
        lng += nextValue()
        points += LatLng(lat / 1e5, lng / 1e5)
    }
    return points
}

/** Compass heading from [a] to [b], 0–360, 0 = north. */
fun bearingDegrees(a: LatLng, b: LatLng): Float {
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val y = sin(dLng) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
    return ((Math.toDegrees(atan2(y, x)) + 360) % 360).toFloat()
}
