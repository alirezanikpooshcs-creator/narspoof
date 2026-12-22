package com.narspoof

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Driving routes from Neshan's Direction API (https://platform.neshan.org), with live-traffic
 * travel times. Makes a network call, so never call it on the main thread.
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
            return parseNeshanDirection(body)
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
 * The first route in a Direction API response. Joins the detailed per-step polylines and
 * records when each step ends, from the step durations. Uses the overview polyline and the
 * total duration only if the steps have no geometry. Travel times are left out if any are missing.
 */
fun parseNeshanDirection(json: String): Route {
    val route = JSONObject(json).getJSONArray("routes").getJSONObject(0)
    val legs = route.optJSONArray("legs")
    val points = ArrayList<LatLng>()
    val timings = ArrayList<Timing>()
    var seconds = 0.0
    var timesComplete = true

    for (i in 0 until (legs?.length() ?: 0)) {
        val steps = legs!!.getJSONObject(i).optJSONArray("steps") ?: continue
        for (j in 0 until steps.length()) {
            val step = steps.getJSONObject(j)
            val encoded = step.opt("polyline") as? String
            // Each step starts where the previous one ended; skip the repeated point.
            if (encoded != null) for (p in decodePolyline(encoded)) if (points.lastOrNull() != p) points += p
            val duration = numberValue(step.opt("duration"))
            if (duration == null || duration < 0) timesComplete = false else seconds += duration
            if (points.isNotEmpty()) timings += Timing(points.lastIndex, seconds)
        }
    }
    if (points.size >= 2) return Route(points, if (timesComplete) timings else emptyList())

    val overview = decodePolyline(route.getJSONObject("overview_polyline").getString("points"))
    var total = 0.0
    for (i in 0 until (legs?.length() ?: 0)) {
        total += numberValue(legs!!.getJSONObject(i).opt("duration")) ?: Double.NaN
    }
    val overviewTimes = if (total > 0) listOf(Timing(overview.lastIndex, total)) else emptyList()
    return Route(overview, overviewTimes)
}

/** Reads a Neshan {"value": n, "text": "…"} field, or a bare number. */
private fun numberValue(field: Any?): Double? = when (field) {
    is JSONObject -> field.optDouble("value").takeIf { it.isFinite() }
    is Number -> field.toDouble().takeIf { it.isFinite() }
    else -> null
}
