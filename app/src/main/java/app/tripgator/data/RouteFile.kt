package app.tripgator.data

import app.tripgator.core.nav.Route
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/**
 * The file that "Export" writes and "Import" reads. Google content may be kept for 30 days only, so Google routes
 * travel as places (place IDs, and your own pins) and are planned again online. An imported file can come from
 * anyone, so every value is checked. No Android dependencies, so it can be tested on a plain JVM.
 */
object RouteFile {
    const val MAX_BYTES = 20 * 1024 * 1024
    private const val MAX_ROUTES = 1000
    private const val MAX_STOPS = 50
    private const val MAX_POINTS = 300_000
    private const val MAX_TEXT = 120
    private const val TYPE = "tripgator-routes"
    private val ID = Regex("[A-Za-z0-9-]{8,64}") // becomes a file name, so nothing else is allowed

    class Contents(val routes: List<SavedRoute>, val unreadable: Int)

    fun write(routes: List<SavedRoute>): ByteArray {
        val out = JSONObject().put("type", TYPE).put("v", 1)
            .put("routes", JSONArray().apply { routes.forEach { put(RouteStore.toJson(portable(it))) } })
            .toString().toByteArray()
        require(routes.size <= MAX_ROUTES && out.size <= MAX_BYTES) { "Too many routes for one file" }
        return out
    }

    fun read(input: InputStream, now: Long): Contents {
        val bytes = input.readAtMost(MAX_BYTES + 1)
        require(bytes.size <= MAX_BYTES) { "That file is too large" }
        val root = runCatching { JSONObject(bytes.decodeToString()) }.getOrNull()
        require(root != null && root.optString("type") == TYPE) { "That is not a TripGator routes file" }
        require(root.optInt("v") == 1) { "That file is from a newer TripGator" }
        val all = root.optJSONArray("routes") ?: JSONArray()
        require(all.length() <= MAX_ROUTES) { "That file has too many routes" }
        val ok = (0 until all.length()).mapNotNull { i ->
            runCatching { check(portable(RouteStore.fromJson(all.getJSONObject(i))), now) }.getOrNull()
        }
        return Contents(ok, all.length() - ok.size)
    }

    /** Without anything Google lets us keep for only 30 days. */
    private fun portable(r: SavedRoute) = r.copy(
        route = r.route.takeUnless { r.provider == GoogleApis.ID },
        stops = r.stops.map(::portable),
        origin = r.origin?.let(::portable),
    )

    private fun portable(s: Stop) = if (s.source == GoogleApis.ID) s.copy(at = null) else s

    private fun check(r: SavedRoute, now: Long): SavedRoute {
        require(ID.matches(r.id))
        require(r.provider == GoogleApis.ID || r.provider == OsrmRouter.ID)
        require(r.stops.size in 1..MAX_STOPS)
        (r.stops + listOfNotNull(r.origin)).forEach { s ->
            require(s.at != null || s.placeId != null || r.route != null)
            s.at?.let { require(valid(it.lat, it.lon)) }
            require((s.placeId?.length ?: 0) <= 512)
        }
        return r.copy(
            name = tidy(r.name).ifBlank { "Route" },
            createdAt = r.createdAt.coerceIn(0, now),
            fetchedAt = r.fetchedAt.coerceIn(0, now),
            stops = r.stops.map { it.copy(label = tidy(it.label)) },
            origin = r.origin?.let { it.copy(label = tidy(it.label)) },
            route = r.route?.let(::check),
        )
    }

    private fun check(r: Route): Route {
        require(r.points.size in 2..MAX_POINTS && r.points.all { valid(it.lat, it.lon) })
        require(r.distanceM in 0.0..1e8 && r.durationS in 0.0..1e8)
        require(r.maneuvers.size <= r.points.size * 2)
        require(r.maneuvers.all { it.pointIndex in r.points.indices })
        require(r.maneuvers.zipWithNext().all { (a, b) -> a.pointIndex <= b.pointIndex })
        return r.copy(maneuvers = r.maneuvers.map { it.copy(road = tidy(it.road)) })
    }

    private fun valid(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0 // false for NaN

    private fun tidy(s: String) = s.filterNot { it.isISOControl() }.trim().take(MAX_TEXT)

    private fun InputStream.readAtMost(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
