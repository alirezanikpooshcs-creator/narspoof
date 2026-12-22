package com.narspoof

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** What the app saves on the phone: the place list and the Neshan API key. */
class Prefs(context: Context) {

    private val prefs = context.getSharedPreferences("narspoof", Context.MODE_PRIVATE)

    var places: List<Place>
        get() = prefs.getString(KEY_PLACES, null)?.let(::placesFromJson) ?: DEFAULT_PLACES
        set(value) {
            prefs.edit().putString(KEY_PLACES, placesToJson(value)).apply()
        }

    /** The key entered in the app, or "" to use the one built in from local.properties. */
    var customApiKey: String
        get() = prefs.getString(KEY_API_KEY, null).orEmpty()
        set(value) {
            prefs.edit().putString(KEY_API_KEY, value.trim()).apply()
        }

    /** The key trips use. */
    val neshanApiKey: String
        get() = customApiKey.ifBlank { BuildConfig.NESHAN_API_KEY }

    private companion object {
        const val KEY_PLACES = "places"
        const val KEY_API_KEY = "neshan_api_key"
    }
}

private fun placesToJson(places: List<Place>): String = JSONArray().apply {
    for (p in places) {
        put(JSONObject().put("name", p.name).put("lat", p.location.lat).put("lng", p.location.lng))
    }
}.toString()

private fun placesFromJson(json: String): List<Place>? = runCatching {
    val array = JSONArray(json)
    List(array.length()) { i ->
        val o = array.getJSONObject(i)
        Place(o.getString("name"), LatLng(o.getDouble("lat"), o.getDouble("lng")))
    }
}.getOrNull()
