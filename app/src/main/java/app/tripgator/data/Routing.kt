package app.tripgator.data

import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Maneuver
import app.tripgator.core.nav.ManeuverKind
import app.tripgator.core.nav.ManeuverParsing
import app.tripgator.core.nav.Direction
import app.tripgator.core.nav.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Place(val name: String, val detail: String, val at: LatLon, val placeId: String? = null, val source: String = "osm")

private const val UA = "TripGator/0.2 (personal, non-commercial)"

suspend fun httpGet(url: String, timeoutMs: Int = 15_000): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "en")
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        if (code !in 200..299) throw RuntimeException("HTTP $code ${body.take(200)}")
        body
    } finally { c.disconnect() }
}

/** OpenStreetMap place search (Nominatim). */
object Nominatim : PlaceProvider {
    override val attribution = "Search © OpenStreetMap contributors"
    override suspend fun search(query: String, near: LatLon?): List<Place> {
        var url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&q=" + URLEncoder.encode(query, "UTF-8")
        if (near != null) {
            val d = 1.0 // ~100 km bias box, not a hard limit
            url += "&viewbox=${near.lon - d},${near.lat + d},${near.lon + d},${near.lat - d}"
        }
        val arr = JSONArray(httpGet(url))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val full = o.optString("display_name")
            Place(
                name = o.optString("name").ifBlank { full.substringBefore(",") },
                detail = full,
                at = LatLon(o.getString("lat").toDouble(), o.getString("lon").toDouble()),
            )
        }
    }
}

/** Turn-by-turn from an OSRM server (open data; results may be kept forever, so saved routes never expire). */
class OsrmRouter(private val baseUrl: () -> String) : RouteProvider {
    override val id = ID
    override val attribution = "Routing by OSRM · © OpenStreetMap contributors"

    override suspend fun routes(origin: Stop, stops: List<Stop>, alternatives: Boolean): List<Route> {
        val pts = (listOf(origin) + stops).map { it.at ?: throw RuntimeException("Stop \"${it.label}\" needs re-searching") }
        val coords = pts.joinToString(";") { "${it.lon},${it.lat}" }
        val url = baseUrl().trimEnd('/') + "/route/v1/driving/$coords?overview=false&steps=true&geometries=polyline6&alternatives=${alternatives && stops.size == 1}"
        val json = JSONObject(httpGet(url, 25_000))
        if (json.optString("code") != "Ok") throw RuntimeException(json.optString("message", "No route found"))
        val arr = json.getJSONArray("routes")
        val found = (0 until arr.length()).map { parse(arr.getJSONObject(it)) }.filter { it.points.size >= 2 }
        return found.ifEmpty { throw RuntimeException("No route found") }
    }

    companion object {
        const val ID = "osrm"
        fun parse(r: JSONObject): Route = RouteParsers.osrm(r)
    }
}

