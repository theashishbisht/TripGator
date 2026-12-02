package app.tripgator.core

import app.tripgator.core.nav.BottomMode
import app.tripgator.core.nav.Guidance
import app.tripgator.core.nav.PodFrameBuilder
import app.tripgator.core.nav.PodPrefs
import app.tripgator.core.nav.toDegrees
import app.tripgator.core.nav.toRadians
import app.tripgator.core.protocol.BottomLine
import app.tripgator.core.protocol.ClockFormat
import app.tripgator.core.protocol.hex
import java.time.LocalTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `core` used java.time / java.lang.Math / String.format before it became multiplatform.
 * These checks prove the replacements give exactly the old results, so the pod sees the same bytes.
 */
class JavaParityTest {
    private val rnd = Random(42)

    @Test
    fun hexMatchesStringFormat() {
        for (v in (0..0xFFFF) step 7) {
            assertEquals("%02X".format(v and 0xFF), hex(v and 0xFF, 2))
            assertEquals("%04X".format(v), hex(v, 4))
        }
    }

    @Test
    fun anglesMatchJavaMath() {
        repeat(100_000) {
            val d = rnd.nextDouble(-1000.0, 1000.0)
            assertEquals(Math.toRadians(d), toRadians(d))
            assertEquals(Math.toDegrees(d), toDegrees(d))
        }
    }

    private fun guidance(remainingS: Double) = Guidance(
        alongM = 0.0, offsetM = 0.0, offRoute = false, remainingM = 1000.0, remainingS = remainingS,
        next = null, distToNextM = 500.0, following = null, distToFollowingM = 0.0, arrived = false,
    )

    @Test
    fun arrivalTimeMatchesLocalTime() {
        val prefs = PodPrefs(bottomMode = BottomMode.ARRIVAL_TIME, clock = ClockFormat.H24)
        val remaining = listOf(0.0, 59.9, 60.0, 599.4, 3600.0, 86_399.0, 86_400.0, 200_000.7) +
            List(2000) { rnd.nextDouble(0.0, 3 * 86_400.0) }
        val nows = listOf(0, 1, 43_200, 86_340, 86_399) + List(200) { rnd.nextInt(0, 86_400) }
        for (now in nows) for (r in remaining) {
            val eta = LocalTime.ofSecondOfDay(now.toLong()).plusSeconds(r.toLong())
            val frame = PodFrameBuilder.build(guidance(r), prefs, now, night = false)
            assertEquals(BottomLine.Arrival(eta.hour, eta.minute, ClockFormat.H24), frame.bottom, "now=$now remaining=$r")
        }
    }

    @Test
    fun timeRemainingRoundsLikeMathRound() {
        val prefs = PodPrefs(bottomMode = BottomMode.TIME_REMAINING)
        val values = listOf(0.0, 29.999, 30.0, 89.0, 90.0, 150.0, Double.NaN) + List(5000) { rnd.nextDouble(0.0, 200_000.0) }
        for (r in values) {
            val frame = PodFrameBuilder.build(guidance(r), prefs, 0, night = false)
            assertEquals(BottomLine.TimeRemaining(Math.round(r / 60.0).toInt()), frame.bottom, "remaining=$r")
        }
    }
}
