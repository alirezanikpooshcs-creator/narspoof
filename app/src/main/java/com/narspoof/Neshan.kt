package com.narspoof

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Driving routes from Neshan's Direction API (https://platform.neshan.org).
 * Makes a network call, so never call it on the main thread.
 */
class NeshanRoutes(private val apiKey: String) : RouteProvider {

    override fun route(from: Place, to: Place): Route {
        val url = URL(
            "https://api.neshan.org/v4/direction?type=car" +
                "&origin=${from.location.lat},${from.location.lng}" +
                "&destination=${to.location.lat},${to.location.lng}"
        )
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Api-Key", apiKey)
            val code = connection.responseCode
            val ok = code in 200..299
            val body = (if (ok) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (!ok) {
                val parts = listOf("HTTP $code", hint(code), errorMessage(body))
                throw IOException(parts.filter { it.isNotBlank() }.joinToString(": "))
            }
            return Route(parseNeshanDirection(body))
        } finally {
            connection.disconnect()
        }
    }

    // Meanings from Neshan's own API client (github.com/NeshanMaps/Neshan-MCP).
    private fun hint(code: Int): String = when (code) {
        401 -> "API key missing or invalid"
        403 -> "this key isn't enabled for the routing service"
        429 -> "rate limit or quota used up"
        else -> ""
    }

    private fun errorMessage(body: String): String =
        runCatching { JSONObject(body).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: body.take(100)
}

/**
 * The points of the first route in a Direction API response. Joins the detailed per-step
 * polylines; uses the overview polyline only if the steps have none.
 */
fun parseNeshanDirection(json: String): List<LatLng> {
    val route = JSONObject(json).getJSONArray("routes").getJSONObject(0)
    val points = ArrayList<LatLng>()
    val legs = route.optJSONArray("legs")
    for (i in 0 until (legs?.length() ?: 0)) {
        val steps = legs!!.getJSONObject(i).optJSONArray("steps") ?: continue
        for (j in 0 until steps.length()) {
            val encoded = steps.getJSONObject(j).opt("polyline") as? String ?: continue
            // Each step starts where the previous one ended; skip the repeated point.
            for (p in decodePolyline(encoded)) if (points.lastOrNull() != p) points += p
        }
    }
    if (points.size < 2) {
        return decodePolyline(route.getJSONObject("overview_polyline").getString("points"))
    }
    return points
}
