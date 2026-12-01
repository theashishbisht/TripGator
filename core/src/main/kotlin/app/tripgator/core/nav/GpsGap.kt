package app.tripgator.core.nav

/**
 * What to believe when GPS stops, as in a tunnel. For a short while the last speed is a fair guess; after that the
 * distance is unknown and must not be shown as if it were current. Pure logic, times in ms from one steady clock.
 */
class GpsGap(private val estimateAfterMs: Long = 4_000, private val lostAfterMs: Long = 30_000) {
    enum class State { FRESH, ESTIMATE, LOST }

    private var lastFixAt: Long? = null
    private var speedMps = 0.0

    fun onFix(at: Long, speedMps: Double) {
        if (at < (lastFixAt ?: at)) return
        lastFixAt = at
        this.speedMps = if (speedMps.isFinite()) speedMps.coerceIn(0.0, MAX_SPEED_MPS) else 0.0
    }

    fun state(now: Long): State {
        val age = now - (lastFixAt ?: return State.LOST)
        return when {
            age >= lostAfterMs -> State.LOST
            age >= estimateAfterMs -> State.ESTIMATE
            else -> State.FRESH
        }
    }

    /** Guidance moved on by the distance probably ridden since the last fix. Never reaches the turn on a guess. */
    fun estimate(g: Guidance, now: Long): Guidance {
        val ridden = speedMps * (now - (lastFixAt ?: now)).coerceAtLeast(0) / 1000.0
        val d = ridden.coerceAtMost((g.distToNextM - HOLD_M).coerceAtLeast(0.0))
        val left = (g.remainingM - d).coerceAtLeast(0.0)
        return g.copy(
            alongM = g.alongM + d,
            remainingM = left,
            remainingS = if (g.remainingM > 0) g.remainingS * left / g.remainingM else 0.0,
            distToNextM = (g.distToNextM - d).coerceAtLeast(0.0),
            distToFollowingM = (g.distToFollowingM - d).coerceAtLeast(0.0),
        )
    }

    companion object {
        const val HOLD_M = 50.0
        const val MAX_SPEED_MPS = 45.0
    }
}
