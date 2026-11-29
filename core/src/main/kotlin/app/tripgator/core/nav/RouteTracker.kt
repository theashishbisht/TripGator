package app.tripgator.core.nav

/** Where the rider is relative to the route, recomputed on every GPS fix. Works fully offline. */
data class Guidance(
    val alongM: Double,
    val offsetM: Double,
    val offRoute: Boolean,
    val remainingM: Double,
    val remainingS: Double,
    val next: Maneuver?,
    val distToNextM: Double,
    val following: Maneuver?,
    val distToFollowingM: Double,
    val arrived: Boolean,
)

class RouteTracker(
    val route: Route,
    private val offRouteMinM: Double = 40.0,
    private val offRouteFixes: Int = 3,
    private val arriveRadiusM: Double = 25.0,
) {
    private var segIndex = 0
    private var badFixes = 0
    private var arrived = false
    private var bestAlong = 0.0
    private var lastAlong = 0.0

    fun reset() { segIndex = 0; badFixes = 0; arrived = false; bestAlong = 0.0; lastAlong = 0.0 }

    fun update(fix: LatLon, accuracyM: Double = 10.0): Guidance {
        val pts = route.points
        val cum = route.cumulative
        if (pts.size < 2) return empty()

        // Search a window around the last matched segment first (cheap and prevents jumping onto
        // a parallel or returning stretch of the same route), then the whole route if we look lost.
        var best = search(fix, (segIndex - 3).coerceAtLeast(0), windowEnd(segIndex))
        val threshold = maxOf(offRouteMinM, accuracyM * 1.5)
        if (best.second > threshold) {
            val global = search(fix, 0, pts.size - 2)
            if (global.second < best.second) best = global
        }
        val (seg, offset, t) = best
        val along = cum[seg] + t * (cum[seg + 1] - cum[seg])

        if (offset > threshold) badFixes++ else { badFixes = 0; segIndex = seg; lastAlong = along; bestAlong = maxOf(bestAlong, along) }
        val offRoute = badFixes >= offRouteFixes
        val s = if (offset > threshold) bestAlong else along

        val total = route.lengthM
        val remaining = (total - s).coerceAtLeast(0.0)
        // Being near the last point only counts once most of the route is behind us: on a loop ride the start IS the end.
        val nearEnd = remaining <= ARRIVE_WINDOW_M && Geo.distance(fix, pts.last()) <= arriveRadiusM
        if (!offRoute && (remaining <= arriveRadiusM || nearEnd)) arrived = true

        val upcoming = route.maneuvers.filter { cum[it.pointIndex.coerceIn(0, pts.size - 1)] > s + PASSED_TOLERANCE_M }
        val next = upcoming.getOrNull(0)
        val following = upcoming.getOrNull(1)
        fun distTo(m: Maneuver?) = m?.let { (cum[it.pointIndex.coerceIn(0, pts.size - 1)] - s).coerceAtLeast(0.0) } ?: 0.0

        val fraction = if (total > 0) remaining / total else 0.0
        return Guidance(
            alongM = s, offsetM = offset, offRoute = offRoute,
            remainingM = remaining, remainingS = route.durationS * fraction,
            next = next ?: route.maneuvers.lastOrNull(), distToNextM = if (next == null) remaining else distTo(next),
            following = following, distToFollowingM = distTo(following),
            arrived = arrived,
        )
    }

    private fun windowEnd(from: Int): Int {
        val cum = route.cumulative
        var i = from
        val limit = cum[from.coerceAtMost(cum.size - 1)] + WINDOW_AHEAD_M
        while (i < route.points.size - 2 && cum[i] < limit) i++
        return i
    }

    /**
     * Nearest segment, preferring the one that continues from the last position. Where a route runs back along the
     * same road, distance alone can't tell the two directions apart and guidance would jump between them.
     */
    private fun search(p: LatLon, from: Int, to: Int): Triple<Int, Double, Double> {
        val cum = route.cumulative
        var bestSeg = from; var bestD = Double.MAX_VALUE; var bestT = 0.0; var bestCost = Double.MAX_VALUE
        for (i in from..to.coerceAtMost(route.points.size - 2)) {
            val pr = Geo.project(p, route.points[i], route.points[i + 1])
            val moved = cum[i] + pr.t * (cum[i + 1] - cum[i]) - lastAlong
            val jump = (if (moved < 0) -moved / 5 else moved / 6).coerceAtMost(MAX_JUMP_COST)
            val cost = pr.distanceM + jump
            if (cost < bestCost) { bestCost = cost; bestD = pr.distanceM; bestSeg = i; bestT = pr.t }
        }
        return Triple(bestSeg, bestD, bestT)
    }

    private fun empty() = Guidance(0.0, 0.0, false, 0.0, 0.0, null, 0.0, null, 0.0, true)

    companion object {
        const val WINDOW_AHEAD_M = 1500.0
        const val MAX_JUMP_COST = 20.0
        const val ARRIVE_WINDOW_M = 200.0
        const val PASSED_TOLERANCE_M = 8.0
    }
}
