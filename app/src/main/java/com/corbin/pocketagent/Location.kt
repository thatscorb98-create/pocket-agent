package com.corbin.pocketagent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Rough place for location-aware answers. Exact coordinates are never kept here. */
data class Place(
    val city: String,
    val area: String,
    val region: String,
    val coarseLat: Double,
    val coarseLon: Double
) {
    /** For example "Parma, Ohio". If no place name is known, the coarse pair is used. */
    val label: String
        get() = if (city.isNotBlank()) listOf(city, region).filter { it.isNotBlank() }.joinToString(", ")
        else String.format(Locale.US, "%.2f, %.2f", coarseLat, coarseLon)

    /** Longer rough area line, for model context only. */
    val areaLine: String
        get() = listOf(area, region).filter { it.isNotBlank() }.distinct().joinToString(", ")

    fun coarsePair(): String = String.format(Locale.US, "%.2f, %.2f", coarseLat, coarseLon)
}

/** Pure location rules: when to ask, how to shape search queries, and the one short line. */
object LocationRules {
    const val UNKNOWN_LINE = "I do not know where you are."
    private val NEEDS_RE = Regex(
        "\\bnear me\\b|\\bnearby\\b|\\bclosest\\b|\\bnearest\\b|\\bhow far\\b|" +
            "\\bwhat'?s around here\\b|\\baround here\\b|\\baround me\\b|" +
            "\\bwhere am i\\b|\\bmy area\\b|\\blocal (?:shops|stores|restaurants|services|businesses|places)\\b"
    )

    /** True for questions that need the user's place, such as "near me" or "how far". */
    fun needsLocation(query: String): Boolean = NEEDS_RE.containsMatchIn(query.lowercase(Locale.US))

    /** Clears any exact coordinate, keeping only two decimals (about 1 km). */
    fun coarse(value: Double): Double = Math.round(value * 100.0) / 100.0

    fun placeFrom(city: String, area: String, region: String, lat: Double, lon: Double): Place =
        Place(city.trim(), area.trim(), region.trim(), coarse(lat), coarse(lon))

    fun lookingLine(place: Place): String = "Looking around ${place.label}."

    /** Adds the place to a web search query, for example "auto repair shops near Parma, Ohio". */
    fun applyToQuery(query: String, place: Place): String {
        val q = query.trim()
        if (q.isEmpty()) return q
        val label = place.label
        if (q.contains(label, ignoreCase = true)) return q
        val replaced = Regex("(?i)\\bnear me\\b|\\baround here\\b|\\bnearby\\b").replace(q, "near $label")
        if (replaced != q) return replaced
        return "$q near $label"
    }

    /** System context for the model. Only the rough place and rough lat/long are sent. */
    fun contextLine(place: Place): String {
        val area = place.areaLine
        val areaPart = if (area.isNotBlank()) " ($area)" else ""
        return "Location context: The user is around ${place.label}$areaPart, near the rough point ${place.coarsePair()}. " +
            "Use this for near-me, closest, how-far and around-here questions. " +
            "When you use the location, include the short line \"${lookingLine(place)}\". " +
            "Never state exact coordinates."
    }

    fun unknownContextLine(): String =
        "Location note: Rook does not know where the user is. Say plainly that you do not know where he is, and answer without using any location."

    /** Guarantees the short location line (or the plain unknown line) in a finished reply. */
    fun ensureLocationLine(answer: String, place: Place?, needed: Boolean): String {
        val text = answer.trim()
        if (!needed) return text
        if (place != null) {
            val marker = "Looking around ${place.label}"
            if (text.contains(marker, ignoreCase = true)) return text
            if (text.contains("Looking around ${place.city}", ignoreCase = true) && place.city.isNotBlank()) return text
            return if (text.isEmpty()) "${lookingLine(place)}" else "${lookingLine(place)}\n\n$text"
        }
        if (text.contains("do not know where you are", ignoreCase = true) ||
            text.contains("don't know where you are", ignoreCase = true)) return text
        return if (text.isEmpty()) UNKNOWN_LINE else "$UNKNOWN_LINE\n\n$text"
    }

    /** Reads city, area and state from a Nominatim reverse-geocode answer. */
    fun parseNominatim(body: String, coarseLat: Double, coarseLon: Double): Place? {
        return try {
            val root = JSONObject(body)
            val a = root.optJSONObject("address") ?: return null
            val city = listOf("city", "town", "village", "hamlet", "municipality")
                .map { a.optString(it).trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            val area = listOf("county", "suburb", "city_district")
                .map { a.optString(it).trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            val region = listOf("state", "region", "state_district")
                .map { a.optString(it).trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            if (city.isEmpty() && region.isEmpty()) return null
            Place(city, area, region, coarseLat, coarseLon)
        } catch (e: Exception) { null }
    }
}

/** Reads the phone's rough place after location permission is granted. Never keeps exact coordinates. */
class PhoneLocation(private val context: Context) {
    fun hasPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    suspend fun currentPlace(): Place? = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext null
        val loc = fix() ?: return@withContext null
        val lat = LocationRules.coarse(loc.latitude)
        val lon = LocationRules.coarse(loc.longitude)
        fromAndroidGeocoder(lat, lon) ?: fromNominatim(lat, lon) ?: Place("", "", "", lat, lon)
    }

    private fun fix(): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = try { lm.getProviders(true) } catch (e: Exception) { emptyList() }
        val last = providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } }
            .maxByOrNull { it.time }
        if (last != null) return last
        if (Build.VERSION.SDK_INT >= 30) {
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (provider !in providers) continue
                val latch = CountDownLatch(1)
                var got: Location? = null
                try {
                    lm.getCurrentLocation(provider, null, context.mainExecutor) { l ->
                        got = l
                        latch.countDown()
                    }
                    latch.await(7000, TimeUnit.MILLISECONDS)
                } catch (e: Exception) { }
                if (got != null) return got
            }
        }
        return null
    }

    private fun fromAndroidGeocoder(lat: Double, lon: Double): Place? {
        if (!Geocoder.isPresent()) return null
        return try {
            @Suppress("DEPRECATION")
            val list: List<Address> = Geocoder(context, Locale.US).getFromLocation(lat, lon, 1) ?: emptyList()
            val a = list.firstOrNull() ?: return null
            val city = a.locality ?: a.subLocality ?: a.featureName ?: ""
            val area = a.subAdminArea ?: a.adminArea ?: ""
            val region = a.adminArea ?: ""
            if (city.isBlank() && region.isBlank()) return null
            Place(city.trim(), area.trim(), region.trim(), lat, lon)
        } catch (e: Exception) { null }
    }

    private fun fromNominatim(lat: Double, lon: Double): Place? {
        return try {
            val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=10&addressdetails=1&lat=" +
                URLEncoder.encode(String.format(Locale.US, "%.2f", lat), "UTF-8") + "&lon=" +
                URLEncoder.encode(String.format(Locale.US, "%.2f", lon), "UTF-8")
            val r = HttpX.call("GET", url, mapOf("User-Agent" to "Rook/1.30.0 (Android; share pages and location)", "Accept" to "application/json"), null, 12_000)
            if (r.code !in 200..299) null else LocationRules.parseNominatim(r.body, lat, lon)
        } catch (e: Exception) { null }
    }
}
