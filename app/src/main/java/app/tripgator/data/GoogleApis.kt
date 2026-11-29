package app.tripgator.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.tripgator.core.nav.Direction
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Maneuver
import app.tripgator.core.nav.ManeuverKind
import app.tripgator.core.nav.ManeuverParsing
import app.tripgator.core.nav.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Google Maps Platform web APIs used by TripGator:
 *  - Routes API `computeRoutes` (two-wheeler profile, traffic-aware) for turn-by-turn
 *  - Places API (New) `searchText` for destination search
 * The phone map itself is the Maps SDK (see GoogleRideMap).
 *
 * Terms we follow (Google Maps Platform Service Specific Terms): Google route/places content is only shown on a
 * Google map, and cached coordinates are deleted after 30 days (RouteStore handles that; place IDs may be kept).
 */
class GoogleApis(private val context: Context, private val key: String) {

    /** Lets the API key be restricted to this Android app in Google Cloud Console. */
    private val androidHeaders: Map<String, String> by lazy {
        val m = mutableMapOf("X-Android-Package" to context.packageName)
        certSha1()?.let { m["X-Android-Cert"] = it }
        m
    }

    fun router(prefs: () -> AppSettings) = object : RouteProvider {
        override val id = ID
        override val attribution = "Routing by Google"
        override suspend fun routes(origin: Stop, stops: List<Stop>, alternatives: Boolean): List<Route> {
            val s = prefs()
            val mode = if (s.twoWheeler) "TWO_WHEELER" else "DRIVE"
            return runCatching { computeRoutes(origin, stops, mode, s, alternatives) }.getOrElse { e ->
                // No network, cancelled, or refused (key, quota): a second attempt would only waste time.
                if (e is CancellationException || e is IOException || e.message.orEmpty().startsWith("Google 4") && "Google 400" !in e.message.orEmpty()) throw e
                // Two-wheeler routing isn't offered everywhere; fall back to the car profile.
                if (mode == "TWO_WHEELER") computeRoutes(origin, stops, "DRIVE", s, alternatives) else throw e
            }
        }
    }

    val places = object : PlaceProvider {
        override val attribution = "Search by Google"
        override suspend fun search(query: String, near: LatLon?): List<Place> {
            val body = JSONObject().put("textQuery", query).put("languageCode", "en")
            if (near != null) body.put("locationBias", JSONObject().put("circle", JSONObject()
                .put("center", JSONObject().put("latitude", near.lat).put("longitude", near.lon))
                .put("radius", 50_000.0)))
            val json = post(
                "https://places.googleapis.com/v1/places:searchText", body,
                "places.id,places.displayName,places.formattedAddress,places.location",
            )
            val arr = json.optJSONArray("places") ?: return emptyList()
            return (0 until arr.length()).map { arr.getJSONObject(it) }.mapNotNull { p ->
                val loc = p.optJSONObject("location") ?: return@mapNotNull null
                Place(
                    name = p.optJSONObject("displayName")?.optString("text").orEmpty(),
                    detail = p.optString("formattedAddress"),
                    at = LatLon(loc.getDouble("latitude"), loc.getDouble("longitude")),
                    placeId = p.optString("id").ifBlank { null },
                    source = ID,
                )
            }.take(8)
        }
    }

    private suspend fun computeRoutes(origin: Stop, stops: List<Stop>, mode: String, s: AppSettings, alternatives: Boolean): List<Route> {
        require(stops.isNotEmpty())
        val body = JSONObject()
            .put("origin", waypoint(origin.at, origin.placeId))
            .put("destination", waypoint(stops.last().at, stops.last().placeId))
            .put("travelMode", mode)
            .put("routingPreference", "TRAFFIC_AWARE")
            .put("polylineEncoding", "ENCODED_POLYLINE")
            .put("languageCode", "en-IN")
            .put("units", "METRIC")
            .put("routeModifiers", JSONObject().put("avoidTolls", s.avoidTolls).put("avoidHighways", s.avoidHighways))
        // Google only offers alternative routes when there are no intermediate stops.
        if (alternatives && stops.size == 1) body.put("computeAlternativeRoutes", true)
        if (stops.size > 1) body.put("intermediates", JSONArray().apply { stops.dropLast(1).forEach { put(waypoint(it.at, it.placeId)) } })
        val json = post(
            "https://routes.googleapis.com/directions/v2:computeRoutes", body,
            "routes.distanceMeters,routes.duration,routes.legs.steps.distanceMeters," +
                "routes.legs.steps.polyline.encodedPolyline,routes.legs.steps.navigationInstruction",
        )
        val arr = json.optJSONArray("routes")
        val found = (0 until (arr?.length() ?: 0)).map { parseRoute(arr!!.getJSONObject(it)) }.filter { it.points.size >= 2 }
        return found.ifEmpty { throw RuntimeException("No route found") }
    }

    private fun waypoint(at: LatLon?, placeId: String?): JSONObject =
        if (placeId != null) JSONObject().put("placeId", placeId)
        else JSONObject().put("location", JSONObject().put("latLng",
            JSONObject().put("latitude", at!!.lat).put("longitude", at.lon)))

    private suspend fun post(url: String, body: JSONObject, fieldMask: String): JSONObject = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 15_000; c.readTimeout = 25_000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-Goog-Api-Key", key)
            c.setRequestProperty("X-Goog-FieldMask", fieldMask)
            androidHeaders.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                val error = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
                val msg = error?.optString("message") ?: text.take(160)
                // e.g. SERVICE_DISABLED, API_KEY_SERVICE_BLOCKED, BILLING_DISABLED: tells which console setting is wrong
                val reason = error?.optJSONArray("details")?.let { d ->
                    (0 until d.length()).firstNotNullOfOrNull { d.optJSONObject(it)?.optString("reason")?.ifBlank { null } }
                }
                val api = if (url.contains("routes.")) "Routes API" else "Places API (New)"
                val hint = if (code == 403) " Check that $api is enabled and allowed for your key." else ""
                throw RuntimeException("Google $code${reason?.let { " $it" } ?: ""}: $msg$hint")
            }
            JSONObject(text)
        } finally { c.disconnect() }
    }

    @Suppress("DEPRECATION")
    private fun certSha1(): String? = runCatching {
        val pm = context.packageManager
        val sig = if (Build.VERSION.SDK_INT >= 28)
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners[0]
        else pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures!![0]
        MessageDigest.getInstance("SHA-1").digest(sig.toByteArray()).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    companion object {
        const val ID = "google"
        fun parseRoute(r: JSONObject): Route = RouteParsers.google(r)
    }
}

