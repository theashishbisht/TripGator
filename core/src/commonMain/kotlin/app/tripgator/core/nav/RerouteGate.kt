package app.tripgator.core.nav

/**
 * Decides when to ask for a new route, and when to give up waiting for one. A request can take 40 s on a poor
 * signal, so "Recalculating" is only shown for [showMs]; after that the stored route guides again while the request
 * carries on. Rejoining the route ends it. Pure logic (no clock, no Android) so it can be unit-tested.
 */
class RerouteGate(
    private val retryMs: Long = 20_000,
    private val showMs: Long = 12_000,
    private val rejoinFixes: Int = 2,
) {
    enum class Action { NONE, START, CANCEL }

    var running = false
        private set
    private var startedAt: Long? = null
    private var goodFixes = 0

    fun onFix(now: Long, offRoute: Boolean): Action {
        goodFixes = if (offRoute) 0 else goodFixes + 1
        val last = startedAt
        return when {
            // One good fix can be GPS wander beside the route; two in a row means we're really back.
            running && goodFixes >= rejoinFixes -> { running = false; Action.CANCEL }
            !running && offRoute && (last == null || now - last > retryMs) -> { running = true; startedAt = now; Action.START }
            else -> Action.NONE
        }
    }

    fun finished() { running = false }

    /** True while the Pod should say "Recalculating" instead of guiding. */
    fun showRecalculating(now: Long): Boolean = running && now - (startedAt ?: now) < showMs
}
