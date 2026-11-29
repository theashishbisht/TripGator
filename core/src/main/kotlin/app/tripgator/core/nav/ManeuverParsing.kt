package app.tripgator.core.nav

/** Result of translating a routing engine's step into our neutral manoeuvre. null kind = not worth announcing. */
data class ParsedManeuver(val kind: ManeuverKind?, val direction: Direction, val exit: Int? = null)

/** Translators from each routing engine's vocabulary. Pure functions, unit-tested. */
object ManeuverParsing {

    /** Google Routes API `navigationInstruction.maneuver` + `instructions` text. */
    fun fromGoogle(maneuver: String, instructions: String, isLastLegEnd: Boolean = true): ParsedManeuver {
        val text = instructions.lowercase()
        return when (maneuver) {
            "TURN_LEFT" -> ParsedManeuver(ManeuverKind.TURN, Direction.LEFT)
            "TURN_RIGHT" -> ParsedManeuver(ManeuverKind.TURN, Direction.RIGHT)
            "TURN_SLIGHT_LEFT" -> ParsedManeuver(ManeuverKind.TURN, Direction.SLIGHT_LEFT)
            "TURN_SLIGHT_RIGHT" -> ParsedManeuver(ManeuverKind.TURN, Direction.SLIGHT_RIGHT)
            "TURN_SHARP_LEFT" -> ParsedManeuver(ManeuverKind.TURN, Direction.SHARP_LEFT)
            "TURN_SHARP_RIGHT" -> ParsedManeuver(ManeuverKind.TURN, Direction.SHARP_RIGHT)
            "UTURN_LEFT", "UTURN_RIGHT" -> ParsedManeuver(ManeuverKind.TURN, Direction.UTURN)
            "RAMP_LEFT", "RAMP_RIGHT" -> {
                val dir = if (maneuver.endsWith("LEFT")) Direction.LEFT else Direction.RIGHT
                // Google uses RAMP for both getting on and off; the text tells them apart.
                val kind = if (Regex("""\b(exit|off)\b""").containsMatchIn(text)) ManeuverKind.OFF_RAMP else ManeuverKind.ON_RAMP
                ParsedManeuver(kind, if (kind == ManeuverKind.OFF_RAMP) dir else slight(dir))
            }
            "MERGE" -> ParsedManeuver(ManeuverKind.MERGE, sideFromText(text))
            "FORK_LEFT" -> ParsedManeuver(ManeuverKind.FORK, Direction.LEFT)
            "FORK_RIGHT" -> ParsedManeuver(ManeuverKind.FORK, Direction.RIGHT)
            "ROUNDABOUT_LEFT", "ROUNDABOUT_RIGHT" -> ParsedManeuver(
                ManeuverKind.ROUNDABOUT,
                if (maneuver.endsWith("LEFT")) Direction.LEFT else Direction.RIGHT,
                exitNumber(text),
            )
            "DESTINATION" -> ParsedManeuver(if (isLastLegEnd) ManeuverKind.ARRIVE else ManeuverKind.WAYPOINT, sideFromText(text))
            // STRAIGHT, NAME_CHANGE, DEPART, FERRY*, MANEUVER_UNSPECIFIED: nothing to show on the Pod
            else -> ParsedManeuver(null, Direction.NONE)
        }
    }

    /** OSRM `maneuver.type` / `modifier`. */
    fun fromOsrm(type: String, modifier: String, exit: Int?, isLastLeg: Boolean): ParsedManeuver {
        val dir = osrmDirection(modifier)
        val straightish = dir == Direction.STRAIGHT || dir == Direction.NONE
        val kind: ManeuverKind? = when (type) {
            "depart", "exit roundabout", "exit rotary" -> null
            "arrive" -> if (isLastLeg) ManeuverKind.ARRIVE else ManeuverKind.WAYPOINT
            "turn", "end of road" -> ManeuverKind.TURN
            "continue", "new name", "notification", "use lane" -> if (straightish) null else ManeuverKind.CONTINUE
            "merge" -> ManeuverKind.MERGE
            "on ramp" -> ManeuverKind.ON_RAMP
            "off ramp" -> ManeuverKind.OFF_RAMP
            "fork" -> ManeuverKind.FORK
            "roundabout", "rotary" -> ManeuverKind.ROUNDABOUT
            "roundabout turn" -> if (exit != null) ManeuverKind.ROUNDABOUT else ManeuverKind.TURN
            else -> if (straightish) null else ManeuverKind.TURN
        }
        return ParsedManeuver(kind, dir, exit)
    }

    fun osrmDirection(m: String) = when (m) {
        "uturn" -> Direction.UTURN
        "sharp right" -> Direction.SHARP_RIGHT
        "right" -> Direction.RIGHT
        "slight right" -> Direction.SLIGHT_RIGHT
        "straight" -> Direction.STRAIGHT
        "slight left" -> Direction.SLIGHT_LEFT
        "left" -> Direction.LEFT
        "sharp left" -> Direction.SHARP_LEFT
        else -> Direction.NONE
    }

    private val ordinalWords = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth")

    /** "At the roundabout, take the 2nd exit onto MG Road" -> 2. */
    fun exitNumber(text: String): Int? {
        Regex("""(\d+)\s*(st|nd|rd|th)\s+exit""").find(text)?.let { return it.groupValues[1].toInt() }
        ordinalWords.forEachIndexed { i, w -> if (Regex("""\b$w\s+exit""").containsMatchIn(text)) return i + 1 }
        return null
    }

    private fun sideFromText(t: String) = when {
        Regex("""\bleft\b""").containsMatchIn(t) -> Direction.LEFT
        Regex("""\bright\b""").containsMatchIn(t) -> Direction.RIGHT
        else -> Direction.NONE
    }

    private fun slight(d: Direction) = if (d == Direction.LEFT) Direction.SLIGHT_LEFT else Direction.SLIGHT_RIGHT
}
