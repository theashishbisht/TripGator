package app.tripgator.core.nav

import app.tripgator.core.protocol.BottomLine
import app.tripgator.core.protocol.ClockFormat
import app.tripgator.core.protocol.DisplayIntensity
import app.tripgator.core.protocol.Icons
import app.tripgator.core.protocol.NavFrame
import java.time.LocalTime

object ManeuverIcons {
    fun icon(m: Maneuver, side: TrafficSide): Int = when (m.kind) {
        ManeuverKind.ARRIVE, ManeuverKind.WAYPOINT -> when (m.direction) {
            Direction.LEFT, Direction.SLIGHT_LEFT, Direction.SHARP_LEFT -> Icons.DESTINATION_LEFT
            Direction.RIGHT, Direction.SLIGHT_RIGHT, Direction.SHARP_RIGHT -> Icons.DESTINATION_RIGHT
            else -> Icons.DESTINATION
        }
        ManeuverKind.ROUNDABOUT -> {
            // No exit number (Google sometimes only says "roundabout left/right"): on a clockwise (India)
            // roundabout a left is the 1st exit and a right the 3rd; mirrored for right-hand traffic.
            val fallback = when (m.direction) {
                Direction.LEFT, Direction.SLIGHT_LEFT, Direction.SHARP_LEFT -> if (side == TrafficSide.LEFT) 1 else 3
                Direction.RIGHT, Direction.SLIGHT_RIGHT, Direction.SHARP_RIGHT -> if (side == TrafficSide.LEFT) 3 else 1
                else -> 2
            }
            val exit = (m.exit ?: fallback).coerceIn(1, 9)
            if (side == TrafficSide.LEFT) Icons.ROUNDABOUT_CW_BASE + exit else Icons.ROUNDABOUT_CCW_BASE + exit
        }
        ManeuverKind.ON_RAMP -> when (m.direction) {
            Direction.LEFT -> Icons.ON_RAMP_LEFT
            Direction.SLIGHT_LEFT -> Icons.ON_RAMP_SLIGHT_LEFT
            Direction.SHARP_LEFT -> Icons.ON_RAMP_SHARP_LEFT
            Direction.RIGHT -> Icons.ON_RAMP_RIGHT
            Direction.SLIGHT_RIGHT -> Icons.ON_RAMP_SLIGHT_RIGHT
            Direction.SHARP_RIGHT -> Icons.ON_RAMP_SHARP_RIGHT
            else -> turnIcon(m.direction, side)
        }
        ManeuverKind.OFF_RAMP -> when (m.direction) {
            Direction.LEFT, Direction.SHARP_LEFT -> Icons.OFF_RAMP_LEFT
            Direction.SLIGHT_LEFT -> Icons.OFF_RAMP_SLIGHT_LEFT
            Direction.RIGHT, Direction.SHARP_RIGHT -> Icons.OFF_RAMP_RIGHT
            Direction.SLIGHT_RIGHT -> Icons.OFF_RAMP_SLIGHT_RIGHT
            else -> Icons.STRAIGHT
        }
        ManeuverKind.FORK -> when (m.direction) {
            Direction.LEFT, Direction.SLIGHT_LEFT, Direction.SHARP_LEFT -> Icons.FORK_LEFT
            Direction.RIGHT, Direction.SLIGHT_RIGHT, Direction.SHARP_RIGHT -> Icons.FORK_RIGHT
            else -> Icons.STRAIGHT
        }
        ManeuverKind.MERGE -> when (m.direction) {
            Direction.LEFT, Direction.SLIGHT_LEFT, Direction.SHARP_LEFT -> Icons.MERGE_LEFT
            Direction.RIGHT, Direction.SLIGHT_RIGHT, Direction.SHARP_RIGHT -> Icons.MERGE_RIGHT
            else -> Icons.MERGE
        }
        ManeuverKind.TURN, ManeuverKind.CONTINUE -> turnIcon(m.direction, side)
    }

    private fun turnIcon(d: Direction, side: TrafficSide) = when (d) {
        Direction.LEFT -> Icons.TURN_LEFT
        Direction.RIGHT -> Icons.TURN_RIGHT
        Direction.SHARP_LEFT -> Icons.SHARP_LEFT
        Direction.SHARP_RIGHT -> Icons.SHARP_RIGHT
        Direction.SLIGHT_LEFT -> Icons.SLIGHT_LEFT
        Direction.SLIGHT_RIGHT -> Icons.SLIGHT_RIGHT
        Direction.UTURN -> if (side == TrafficSide.LEFT) Icons.UTURN_CW else Icons.UTURN_CCW
        Direction.STRAIGHT, Direction.NONE -> Icons.STRAIGHT
    }
}

enum class BottomMode { REMAINING_DISTANCE, TIME_REMAINING, ARRIVAL_TIME }

data class PodPrefs(
    val trafficSide: TrafficSide = TrafficSide.LEFT,
    val bottomMode: BottomMode = BottomMode.REMAINING_DISTANCE,
    val clock: ClockFormat = ClockFormat.H24,
    val thenArrow: Boolean = false,
    val intensityByDistance: Boolean = true,
)

object PodFrameBuilder {
    /** Show the small "then" arrow only when the following manoeuvre comes quickly after the next one. */
    const val THEN_ARROW_GAP_M = 150.0

    fun build(g: Guidance, prefs: PodPrefs, now: LocalTime, night: Boolean): NavFrame {
        val next = g.next
        val icon = if (next == null) Icons.STRAIGHT else ManeuverIcons.icon(next, prefs.trafficSide)
        val dist = g.distToNextM.toInt()
        val then = g.following
        val small = if (prefs.thenArrow && then != null && g.distToFollowingM - g.distToNextM <= THEN_ARROW_GAP_M)
            ManeuverIcons.icon(then, prefs.trafficSide) else Icons.NONE
        val bottom = when (prefs.bottomMode) {
            BottomMode.REMAINING_DISTANCE -> BottomLine.TotalDistance(g.remainingM.toInt())
            BottomMode.TIME_REMAINING -> BottomLine.TimeRemaining(Math.round(g.remainingS / 60.0).toInt())
            BottomMode.ARRIVAL_TIME -> {
                val eta = now.plusSeconds(g.remainingS.toLong())
                BottomLine.Arrival(eta.hour, eta.minute, prefs.clock)
            }
        }
        return NavFrame(icon, dist, DisplayIntensity.byte6(dist, night, prefs.intensityByDistance), small, bottom)
    }
}

/** Night = sun below the horizon (simple NOAA approximation, good to a few minutes). */
object SunClock {
    fun isNight(lat: Double, lon: Double, epochMillis: Long): Boolean = elevationDeg(lat, lon, epochMillis) < -0.833

    fun elevationDeg(lat: Double, lon: Double, epochMillis: Long): Double {
        val jd = epochMillis / 86_400_000.0 + 2440587.5
        val n = jd - 2451545.0
        val l = Math.toRadians((280.460 + 0.9856474 * n) % 360)
        val g = Math.toRadians((357.528 + 0.9856003 * n) % 360)
        val lambda = l + Math.toRadians(1.915) * Math.sin(g) + Math.toRadians(0.020) * Math.sin(2 * g)
        val eps = Math.toRadians(23.439 - 0.0000004 * n)
        val decl = Math.asin(Math.sin(eps) * Math.sin(lambda))
        val ra = Math.atan2(Math.cos(eps) * Math.sin(lambda), Math.cos(lambda))
        val gmst = (280.46061837 + 360.98564736629 * n) % 360
        val ha = Math.toRadians(gmst + lon) - ra
        val phi = Math.toRadians(lat)
        return Math.toDegrees(Math.asin(Math.sin(phi) * Math.sin(decl) + Math.cos(phi) * Math.cos(decl) * Math.cos(ha)))
    }
}
