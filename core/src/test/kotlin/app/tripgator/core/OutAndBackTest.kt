package app.tripgator.core

import app.tripgator.core.nav.Direction
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Maneuver
import app.tripgator.core.nav.ManeuverKind
import app.tripgator.core.nav.ManeuverParsing
import app.tripgator.core.nav.Route
import app.tripgator.core.nav.RouteTracker
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OutAndBackTest {
    private val step = 0.0000898315 // about 10 m of latitude

    private fun outAndBack(sideM: Double): Route {
        val side = sideM / 111_320.0
        val out = (0..100).map { LatLon(12.9 + it * step, 77.6) }
        val back = (99 downTo 0).map { LatLon(12.9 + it * step, 77.6 + side) }
        val pts = out + back
        return Route(pts, listOf(Maneuver(100, ManeuverKind.WAYPOINT, Direction.NONE), Maneuver(pts.size - 1, ManeuverKind.ARRIVE, Direction.NONE)), 2000.0, 300.0)
    }

    private fun ride(route: Route, noise: (Int) -> Double) {
        val tr = RouteTracker(route)
        route.points.forEachIndexed { i, p ->
            val g = tr.update(LatLon(p.lat, p.lon + noise(i) / 111_320.0))
            assertTrue(abs(g.alongM - i * 10.0) < 60, "at ${i * 10} m but tracked ${g.alongM.toInt()} m")
        }
    }

    /** Ride up a road to a stop, then back down the same road. */
    @Test
    fun sameRoadBothWays() = ride(outAndBack(0.0)) { 0.0 }

    /** The two directions are 8 m apart, and GPS wanders by up to 8 m. */
    @Test
    fun dividedRoadWithNoise() = ride(outAndBack(8.0)) { if (it % 3 == 0) 8.0 else if (it % 3 == 1) -8.0 else 0.0 }

    @Test
    fun rampNamedOfficeIsNotAnExit() {
        assertEquals(ManeuverKind.ON_RAMP, ManeuverParsing.fromGoogle("RAMP_LEFT", "Take the ramp to Officers Colony").kind)
        assertEquals(ManeuverKind.OFF_RAMP, ManeuverParsing.fromGoogle("RAMP_LEFT", "Take the off ramp").kind)
    }
}
