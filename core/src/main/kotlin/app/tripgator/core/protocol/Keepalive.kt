package app.tripgator.core.protocol

/**
 * Decides what to send on each ~250 ms tick so the Pod never hits its watchdog:
 *  - any link: the Pod drops ~5 s after the last packet -> PING_FW after [pingAfterMs] of silence;
 *  - a screen (navigation/compass): pings do NOT renew the screen watchdog -> resend the screen itself
 *    every [screenRefreshMs].
 * Pure logic (no clock, no Android) so it can be unit-tested.
 */
class KeepaliveScheduler(
    private val pingAfterMs: Long = 1_800,
    private val screenRefreshMs: Long = 1_500,
) {
    var screen: TripperPacket? = null
        private set
    private var lastWriteAt = Long.MIN_VALUE / 2
    private var lastScreenAt = Long.MIN_VALUE / 2
    private var screenDirty = false

    /** Set (or clear, with null) the screen that must stay on the Pod. Sent on the next tick. */
    fun setScreen(p: TripperPacket?) {
        if (p != screen) screenDirty = p != null
        screen = p
    }

    fun onWritten(p: TripperPacket, now: Long) {
        lastWriteAt = now
        if (p == screen) { lastScreenAt = now; screenDirty = false }
    }

    fun tick(now: Long, minGapMs: Long = 400): TripperPacket? {
        val s = screen
        if (s != null) {
            if (screenDirty && now - lastScreenAt >= minGapMs) return s
            if (now - lastScreenAt >= screenRefreshMs) return s
        }
        if (now - lastWriteAt >= pingAfterMs) return Commands.PING
        return null
    }
}
