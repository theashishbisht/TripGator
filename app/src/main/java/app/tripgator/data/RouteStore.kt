package app.tripgator.data

import android.content.Context
import app.tripgator.core.nav.Direction
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Maneuver
import app.tripgator.core.nav.ManeuverKind
import app.tripgator.core.nav.Route
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * A destination. [at] can be null for a Google place whose cached coordinates expired: the [placeId] is kept
 * (Google allows that indefinitely) and the Routes API resolves it again when you re-plan.
 */
data class Stop(val label: String, val at: LatLon?, val placeId: String? = null, val source: String = "user")

data class SavedRoute(
    val id: String,
    val name: String,
    val createdAt: Long,
    val stops: List<Stop>,
    val route: Route?,          // null = expired Google route, re-plan online before riding
    val provider: String,
    val fetchedAt: Long,
    val origin: Stop? = null,   // chosen starting point; null = wherever the rider is
) {
    val needsReplan get() = route == null
}

/** Saved routes are JSON files in the app's private storage. */
class RouteStore(context: Context) {
    private val dir = File(context.filesDir, "routes").apply { mkdirs() }
    private val _routes = MutableStateFlow(loadAll())
    val routes: StateFlow<List<SavedRoute>> = _routes.asStateFlow()

    @Synchronized
    fun save(name: String, stops: List<Stop>, route: Route, provider: String, fetchedAt: Long,
             id: String = UUID.randomUUID().toString(), origin: Stop? = null): SavedRoute {
        val r = SavedRoute(id, name, System.currentTimeMillis(), stops, route, provider, fetchedAt, origin)
        write(r)
        _routes.value = loadAll()
        return r
    }

    /** Adds routes from a file. One already on this phone is left as it is. Returns how many were new. */
    @Synchronized
    fun addMissing(incoming: List<SavedRoute>): Int {
        val known = loadAll().mapTo(HashSet()) { it.id }
        var added = 0
        try {
            for (r in incoming) if (known.add(r.id)) { write(r); added++ }
        } finally {
            _routes.value = loadAll()
        }
        return added
    }

    @Synchronized
    fun delete(id: String) {
        File(dir, "$id.json").delete()
        _routes.value = loadAll()
    }

    @Synchronized
    fun refresh() { _routes.value = loadAll() }

    /** Written to a spare file first, so a crash or full storage can't destroy the saved copy. */
    private fun write(r: SavedRoute) {
        val tmp = File(dir, "${r.id}.tmp")
        tmp.writeText(toJson(r).toString())
        if (!tmp.renameTo(File(dir, "${r.id}.json"))) throw java.io.IOException("Could not save the route")
    }

    private fun loadAll(): List<SavedRoute> =
        (dir.listFiles { f -> f.extension == "json" } ?: emptyArray())
            .mapNotNull { f -> runCatching { fromJson(JSONObject(f.readText())) }.getOrNull() }
            .map { r -> expireIfNeeded(r) }
            .sortedByDescending { it.createdAt }

    /** Google Maps Platform terms: delete cached Google coordinates after 30 days (place IDs may stay). */
    private fun expireIfNeeded(r: SavedRoute): SavedRoute {
        val now = System.currentTimeMillis()
        if (now - r.fetchedAt < GOOGLE_CACHE_MS) return r
        val stale = r.provider == GoogleApis.ID && r.route != null
        val staleStops = (r.stops + listOfNotNull(r.origin)).any { it.source == GoogleApis.ID && it.placeId != null && it.at != null }
        if (!stale && !staleStops) return r
        val cleaned = r.copy(
            route = if (r.provider == GoogleApis.ID) null else r.route,
            stops = r.stops.map(::expireStop),
            origin = r.origin?.let(::expireStop),
        )
        runCatching { write(cleaned) }
        return cleaned
    }

    private fun expireStop(s: Stop) = if (s.source == GoogleApis.ID && s.placeId != null) s.copy(at = null) else s

    companion object {
        const val GOOGLE_CACHE_MS = 30L * 24 * 60 * 60 * 1000

        fun toJson(r: SavedRoute) = JSONObject().apply {
            put("v", 2)
            put("id", r.id); put("name", r.name); put("createdAt", r.createdAt)
            put("provider", r.provider); put("fetchedAt", r.fetchedAt)
            put("stops", JSONArray().apply { r.stops.forEach { put(stopJson(it)) } })
            r.origin?.let { put("origin", stopJson(it)) }
            r.route?.let { route ->
                put("points", Polyline.encode(route.points, 6))
                put("distance", route.distanceM); put("duration", route.durationS)
                put("maneuvers", JSONArray().apply {
                    route.maneuvers.forEach { m ->
                        put(JSONObject().put("i", m.pointIndex).put("k", m.kind.name).put("d", m.direction.name)
                            .put("road", m.road).apply { m.exit?.let { put("exit", it) } })
                    }
                })
            }
        }

        private fun stopJson(s: Stop) = JSONObject().put("label", s.label).put("source", s.source).apply {
            s.at?.let { put("lat", it.lat).put("lon", it.lon) }
            s.placeId?.let { put("placeId", it) }
        }

        private fun stopFrom(o: JSONObject) = Stop(
            o.optString("label"),
            if (o.has("lat")) LatLon(o.getDouble("lat"), o.getDouble("lon")) else null,
            o.optString("placeId").ifBlank { null },
            o.optString("source", "user"),
        )

        fun fromJson(o: JSONObject): SavedRoute {
            val stops = o.getJSONArray("stops").let { a -> (0 until a.length()).map { stopFrom(a.getJSONObject(it)) } }
            val route = if (!o.has("points")) null else {
                val ms = o.getJSONArray("maneuvers").let { a ->
                    (0 until a.length()).map { a.getJSONObject(it) }.map {
                        Maneuver(it.getInt("i"), ManeuverKind.valueOf(it.getString("k")), Direction.valueOf(it.getString("d")),
                            if (it.has("exit")) it.getInt("exit") else null, it.optString("road"))
                    }
                }
                Route(Polyline.decode(o.getString("points"), 6), ms, o.getDouble("distance"), o.getDouble("duration"))
            }
            val created = o.getLong("createdAt")
            return SavedRoute(o.getString("id"), o.getString("name"), created, stops, route,
                o.optString("provider", OsrmRouter.ID), o.optLong("fetchedAt", created), o.optJSONObject("origin")?.let(::stopFrom))
        }
    }
}
