package app.tripgator.core.nav

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

enum class ManeuverKind { TURN, CONTINUE, MERGE, ON_RAMP, OFF_RAMP, FORK, ROUNDABOUT, WAYPOINT, ARRIVE }

enum class Direction { STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, UTURN, NONE }

enum class TrafficSide { LEFT, RIGHT }

/** A manoeuvre located at [pointIndex] of the route polyline. */
data class Maneuver(
    val pointIndex: Int,
    val kind: ManeuverKind,
    val direction: Direction,
    val exit: Int? = null,
    val road: String = "",
)

data class Route(
    val points: List<LatLon>,
    val maneuvers: List<Maneuver>,
    val distanceM: Double,
    val durationS: Double,
) {
    /** Cumulative distance (m) from the start to each point. */
    val cumulative: DoubleArray by lazy {
        val c = DoubleArray(points.size)
        for (i in 1 until points.size) c[i] = c[i - 1] + Geo.distance(points[i - 1], points[i])
        c
    }
    val lengthM: Double get() = if (points.isEmpty()) 0.0 else cumulative.last()
}

object Geo {
    private const val R = 6_371_008.8

    fun distance(a: LatLon, b: LatLon): Double {
        val dLat = toRadians(b.lat - a.lat)
        val dLon = toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(toRadians(a.lat)) * cos(toRadians(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * R * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun bearing(a: LatLon, b: LatLon): Double {
        val p1 = toRadians(a.lat); val p2 = toRadians(b.lat)
        val dl = toRadians(b.lon - a.lon)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (toDegrees(atan2(y, x)) + 360) % 360
    }

    /** Projection of p onto segment a-b using a local flat approximation (fine for segments < a few km). */
    data class Projection(val t: Double, val distanceM: Double)

    fun project(p: LatLon, a: LatLon, b: LatLon): Projection {
        val k = cos(toRadians(p.lat)) * PI / 180 * R
        val m = PI / 180 * R
        val ax = (a.lon - p.lon) * k; val ay = (a.lat - p.lat) * m
        val bx = (b.lon - p.lon) * k; val by = (b.lat - p.lat) * m
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx; val cy = ay + t * dy
        return Projection(t, sqrt(cx * cx + cy * cy))
    }
}

// Same constants as java.lang.Math (JDK 9+), so results stay bit-identical on every platform.
internal fun toRadians(deg: Double): Double = deg * 0.017453292519943295
internal fun toDegrees(rad: Double): Double = rad * 57.29577951308232
