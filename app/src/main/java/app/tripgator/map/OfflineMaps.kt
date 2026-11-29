package app.tripgator.map

import android.content.Context
import app.tripgator.core.nav.Geo
import app.tripgator.core.nav.LatLon
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.math.cos

data class MapPack(
    val group: String,
    val name: String,
    val regions: List<OfflineRegion>,
    val completed: Long,
    val required: Long,
    val bytes: Long,
    val error: String? = null,
) {
    val done get() = required > 0 && completed >= required
}

/**
 * Offline map packs. A long route is downloaded as a *corridor* (street detail within ~2 km of the road)
 * plus a low-zoom overview of the whole area, instead of one huge rectangle that would be gigabytes.
 */
class OfflineMaps(private val context: Context, private val styleUrl: () -> String) {
    private val manager by lazy {
        OfflineManager.getInstance(context).also {
            it.setOfflineMapboxTileCountLimit(200_000)
            // Tiles you've already looked at stay available offline too.
            it.setMaximumAmbientCacheSize(300L * 1024 * 1024, object : OfflineManager.FileSourceCallback {
                override fun onSuccess() {}
                override fun onError(message: String) {}
            })
        }
    }

    private val progress = HashMap<Long, OfflineRegionStatus>()
    private val errors = HashMap<String, String>()
    private var regions: List<OfflineRegion> = emptyList()
    private val _packs = MutableStateFlow<List<MapPack>>(emptyList())
    val packs: StateFlow<List<MapPack>> = _packs.asStateFlow()

    fun refresh() {
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                regions = offlineRegions?.toList() ?: emptyList()
                regions.forEach { r ->
                    r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) { status?.let { progress[r.id] = it; publish() } }
                        override fun onError(error: String?) {}
                    })
                }
                publish()
            }
            override fun onError(error: String) { publish() }
        })
    }

    /** Download the map along a route. */
    fun downloadRoute(name: String, points: List<LatLon>, maxZoom: Double = 14.0) {
        if (points.size < 2) return
        val group = "route-" + System.currentTimeMillis()
        // Overview of the whole trip at low zoom (cheap: a few hundred tiles even for 1000 km).
        createRegion(group, name, bounds(points, padDeg = 0.05), 4.0, 10.0)
        // Corridor at street detail, in ~25 km chunks.
        var chunk = ArrayList<LatLon>()
        var chunkLen = 0.0
        for (i in points.indices) {
            if (chunk.isNotEmpty()) chunkLen += Geo.distance(chunk.last(), points[i])
            chunk.add(points[i])
            if (chunkLen >= 25_000 || i == points.lastIndex) {
                createRegion(group, name, bounds(chunk, padDeg = 0.02), 11.0, maxZoom)
                chunk = arrayListOf(points[i]); chunkLen = 0.0
            }
        }
    }

    /** Download a square around a point (e.g. your city). */
    fun downloadArea(name: String, center: LatLon, radiusKm: Double, maxZoom: Double = 14.0) {
        val dLat = radiusKm / 111.0
        val dLon = radiusKm / (111.0 * cos(Math.toRadians(center.lat)).coerceAtLeast(0.1))
        val b = LatLngBounds.from(center.lat + dLat, center.lon + dLon, center.lat - dLat, center.lon - dLon)
        createRegion("area-" + System.currentTimeMillis(), name, b, 4.0, maxZoom)
    }

    fun delete(pack: MapPack) {
        pack.regions.forEach { r ->
            r.setDownloadState(OfflineRegion.STATE_INACTIVE)
            r.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                override fun onDelete() { progress.remove(r.id); refresh() }
                override fun onError(error: String) { refresh() }
            })
        }
    }

    private fun createRegion(group: String, name: String, b: LatLngBounds, minZ: Double, maxZ: Double) {
        val def = OfflineTilePyramidRegionDefinition(styleUrl(), b, minZ, maxZ, context.resources.displayMetrics.density)
        val meta = JSONObject().put("group", group).put("name", name).toString().toByteArray()
        manager.createOfflineRegion(def, meta, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                regions = regions + offlineRegion
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        progress[offlineRegion.id] = status
                        if (status.isComplete) offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        publish()
                    }
                    override fun onError(error: OfflineRegionError) { errors[group] = error.message; publish() }
                    override fun mapboxTileCountLimitExceeded(limit: Long) { errors[group] = "Too many tiles (limit $limit)"; publish() }
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                publish()
            }
            override fun onError(error: String) { errors[group] = error; publish() }
        })
    }

    private fun publish() {
        _packs.value = regions.groupBy { meta(it).first }.map { (group, rs) ->
            val st = rs.mapNotNull { progress[it.id] }
            MapPack(
                group = group,
                name = meta(rs.first()).second,
                regions = rs,
                completed = st.sumOf { it.completedResourceCount },
                required = st.sumOf { it.requiredResourceCount },
                bytes = st.sumOf { it.completedResourceSize },
                error = errors[group],
            )
        }.sortedByDescending { it.group }
    }

    private fun meta(r: OfflineRegion): Pair<String, String> = runCatching {
        val o = JSONObject(String(r.metadata))
        o.getString("group") to o.optString("name", "Map")
    }.getOrDefault("legacy-${r.id}" to "Map")

    private fun bounds(points: List<LatLon>, padDeg: Double): LatLngBounds {
        val n = points.maxOf { it.lat } + padDeg; val s = points.minOf { it.lat } - padDeg
        val e = points.maxOf { it.lon } + padDeg; val w = points.minOf { it.lon } - padDeg
        return LatLngBounds.from(n, e, s, w)
    }
}
