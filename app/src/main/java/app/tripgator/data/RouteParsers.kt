package app.tripgator.data

import app.tripgator.core.nav.Direction
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Maneuver
import app.tripgator.core.nav.ManeuverKind
import app.tripgator.core.nav.ManeuverParsing
import app.tripgator.core.nav.Route
import org.json.JSONArray
import org.json.JSONObject

/** Response parsers (no Android dependencies, so they can be tested on a plain JVM). */
object RouteParsers {
    fun google(r: JSONObject): Route {
        val points = ArrayList<LatLon>()
        val maneuvers = ArrayList<Maneuver>()
        val legs = r.optJSONArray("legs") ?: JSONArray()
        for (li in 0 until legs.length()) {
            val steps = legs.getJSONObject(li).optJSONArray("steps") ?: JSONArray()
            var lastText = ""
            for (si in 0 until steps.length()) {
                val step = steps.getJSONObject(si)
                val geom = Polyline.decode(step.optJSONObject("polyline")?.optString("encodedPolyline").orEmpty(), 5)
                val start = appendGeometry(points, geom)
                val ni = step.optJSONObject("navigationInstruction")
                val text = ni?.optString("instructions").orEmpty()
                lastText = text
                // Google describes the manoeuvre at the START of each step.
                val pm = ManeuverParsing.fromGoogle(ni?.optString("maneuver").orEmpty(), text)
                if (pm.kind != null && pm.kind != ManeuverKind.ARRIVE && pm.kind != ManeuverKind.WAYPOINT && points.isNotEmpty())
                    maneuvers.add(Maneuver(start.coerceIn(0, points.size - 1), pm.kind!!, pm.direction, pm.exit))
            }
            if (points.isNotEmpty()) {
                val side = Regex("""destination will be on the (left|right)""").find(lastText.lowercase())?.groupValues?.get(1)
                val dir = when (side) { "left" -> Direction.LEFT; "right" -> Direction.RIGHT; else -> Direction.NONE }
                val kind = if (li == legs.length() - 1) ManeuverKind.ARRIVE else ManeuverKind.WAYPOINT
                maneuvers.add(Maneuver(points.size - 1, kind, dir))
            }
        }
        val seconds = r.optString("duration").removeSuffix("s").toDoubleOrNull() ?: 0.0
        return Route(points, maneuvers, r.optDouble("distanceMeters", 0.0), seconds)
    }

    fun osrm(r: JSONObject): Route {
        val points = ArrayList<LatLon>()
        val maneuvers = ArrayList<Maneuver>()
        val legs = r.getJSONArray("legs")
        for (li in 0 until legs.length()) {
            val steps = legs.getJSONObject(li).getJSONArray("steps")
            for (si in 0 until steps.length()) {
                val step = steps.getJSONObject(si)
                val start = appendGeometry(points, Polyline.decode(step.optString("geometry"), 6))
                val man = step.getJSONObject("maneuver")
                val pm = ManeuverParsing.fromOsrm(
                    man.optString("type"), man.optString("modifier"),
                    if (man.has("exit")) man.optInt("exit") else null, li == legs.length() - 1,
                )
                if (pm.kind != null && points.isNotEmpty())
                    maneuvers.add(Maneuver(start.coerceIn(0, points.size - 1), pm.kind!!, pm.direction, pm.exit, step.optString("name")))
            }
        }
        if (maneuvers.lastOrNull()?.kind != ManeuverKind.ARRIVE && points.isNotEmpty())
            maneuvers.add(Maneuver(points.size - 1, ManeuverKind.ARRIVE, Direction.NONE))
        return Route(points, maneuvers, r.optDouble("distance"), r.optDouble("duration"))
    }
}

/** Appends a step's geometry, sharing the joint point; returns the index where the step starts. */
fun appendGeometry(points: MutableList<LatLon>, geom: List<LatLon>): Int =
    if (points.isNotEmpty() && geom.isNotEmpty() && points.last() == geom.first()) {
        val start = points.size - 1; points.addAll(geom.drop(1)); start
    } else {
        val start = points.size; points.addAll(geom); start
    }

object Polyline {
    fun decode(s: String, precision: Int): List<LatLon> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<LatLon>()
        var i = 0; var lat = 0L; var lon = 0L
        while (i < s.length) {
            for (axis in 0..1) {
                var shift = 0; var result = 0L; var b: Int
                do { b = s[i++].code - 63; result = result or ((b and 0x1F).toLong() shl shift); shift += 5 } while (b >= 0x20)
                val d = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
                if (axis == 0) lat += d else lon += d
            }
            out.add(LatLon(lat / factor, lon / factor))
        }
        return out
    }

    fun encode(points: List<LatLon>, precision: Int): String {
        val factor = Math.pow(10.0, precision.toDouble())
        val sb = StringBuilder()
        var pLat = 0L; var pLon = 0L
        for (p in points) {
            val lat = Math.round(p.lat * factor); val lon = Math.round(p.lon * factor)
            enc(lat - pLat, sb); enc(lon - pLon, sb)
            pLat = lat; pLon = lon
        }
        return sb.toString()
    }

    private fun enc(v: Long, sb: StringBuilder) {
        var x = if (v < 0) (v shl 1).inv() else v shl 1
        while (x >= 0x20) { sb.append(((0x20L or (x and 0x1F)) + 63).toInt().toChar()); x = x shr 5 }
        sb.append((x + 63).toInt().toChar())
    }
}
