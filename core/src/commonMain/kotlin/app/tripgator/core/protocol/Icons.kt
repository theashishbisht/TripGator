package app.tripgator.core.protocol

/**
 * Icon codes for byte [2] (large icon) and byte [7] (small "then" arrow) of a `10 11` screen packet.
 * Confidence notes: "confirmed" = seen drawn on a Pod by community testers (mostly Meteor 350);
 * left-hand-traffic roundabouts (0x0B..0x13) and the clockwise U-turn (0x1A) are reported by OpenTripper on a
 * Hunter 350 but not independently confirmed - use the Icon Test screen to check them on your Pod.
 */
object Icons {
    const val DESTINATION = 0x00
    const val DESTINATION_LEFT = 0x01
    const val DESTINATION_RIGHT = 0x02
    const val MERGE_RIGHT = 0x03
    const val MERGE_LEFT = 0x04
    const val FORK_RIGHT = 0x05
    const val FORK_LEFT = 0x06
    const val OFF_RAMP_RIGHT = 0x07
    const val OFF_RAMP_LEFT = 0x08
    const val STRAIGHT = 0x09
    const val ROUNDABOUT_CW_BASE = 0x0A   // + exit (1..9) -> 0x0B..0x13, clockwise (left-hand traffic, e.g. India)
    const val TURN_LEFT = 0x14
    const val TURN_RIGHT = 0x15
    const val SHARP_LEFT = 0x16
    const val SHARP_RIGHT = 0x17
    const val SLIGHT_LEFT = 0x18
    const val SLIGHT_RIGHT = 0x19
    const val UTURN_CW = 0x1A             // U-turn swinging right (left-hand traffic)
    const val MERGE = 0x1B
    const val RECALCULATING = 0x1C
    const val ON_RAMP_RIGHT = 0x1D
    const val ON_RAMP_LEFT = 0x1E
    const val ON_RAMP_SLIGHT_RIGHT = 0x1F
    const val ON_RAMP_SLIGHT_LEFT = 0x20
    const val ON_RAMP_SHARP_RIGHT = 0x21
    const val ON_RAMP_SHARP_LEFT = 0x22
    const val KEEP_RIGHT = 0x27
    const val KEEP_LEFT = 0x28
    const val LANE_LEFT = 0x2B
    const val LANE_RIGHT = 0x2C
    const val OFF_RAMP_SLIGHT_RIGHT = 0x2D
    const val OFF_RAMP_SLIGHT_LEFT = 0x2E
    const val ROUNDABOUT_CCW_BASE = 0x31  // + exit (1..9) -> 0x32..0x3A, counter-clockwise (right-hand traffic)
    const val DEPART = 0x3C
    const val UTURN_CCW = 0x3D            // U-turn swinging left (right-hand traffic)
    const val FERRY = 0x3E
    const val COMPASS_SCREEN = 0x41       // not an icon: selects the compass screen
    const val NO_DATA = 0x42
    const val LOW_BATTERY = 0x44
    const val ROUTE_STARTED = 0x45
    const val NONE = 0xFF

    private val sendable: Set<Int> = buildSet {
        addAll(0x00..0x22)
        add(0x27); add(0x28)
        addAll(0x2B..0x3A)
        addAll(0x3C..0x3F)
        add(COMPASS_SCREEN); add(NO_DATA); add(LOW_BATTERY); add(ROUTE_STARTED); add(NONE)
    }

    fun isSendable(code: Int) = code in sendable

    /** Every drawable icon, for the on-bike icon test screen. */
    val testable: List<Pair<Int, String>> = listOf(
        DESTINATION to "Destination", DESTINATION_LEFT to "Destination on left", DESTINATION_RIGHT to "Destination on right",
        STRAIGHT to "Straight", TURN_LEFT to "Turn left", TURN_RIGHT to "Turn right",
        SLIGHT_LEFT to "Slight left", SLIGHT_RIGHT to "Slight right", SHARP_LEFT to "Sharp left", SHARP_RIGHT to "Sharp right",
        KEEP_LEFT to "Keep left", KEEP_RIGHT to "Keep right", FORK_LEFT to "Fork left", FORK_RIGHT to "Fork right",
        MERGE to "Merge", MERGE_LEFT to "Merge left", MERGE_RIGHT to "Merge right",
        OFF_RAMP_LEFT to "Exit left", OFF_RAMP_RIGHT to "Exit right",
        OFF_RAMP_SLIGHT_LEFT to "Exit slight left", OFF_RAMP_SLIGHT_RIGHT to "Exit slight right",
        ON_RAMP_LEFT to "On-ramp left", ON_RAMP_RIGHT to "On-ramp right",
        UTURN_CW to "U-turn (clockwise, India)", UTURN_CCW to "U-turn (anti-clockwise)",
    ) + (1..9).map { (ROUNDABOUT_CW_BASE + it) to "Roundabout clockwise, exit $it" } +
        (1..9).map { (ROUNDABOUT_CCW_BASE + it) to "Roundabout anti-clockwise, exit $it" } +
        listOf(RECALCULATING to "Recalculating", DEPART to "Depart", FERRY to "Ferry",
            NO_DATA to "No mobile data", LOW_BATTERY to "Low battery", ROUTE_STARTED to "Route started")
}
