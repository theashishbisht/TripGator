package app.tripgator.core

import app.tripgator.core.nav.GpsGap
import app.tripgator.core.nav.GpsGap.State
import app.tripgator.core.nav.Guidance
import kotlin.test.Test
import kotlin.test.assertEquals

class GpsGapTest {
    private fun guidance(toNext: Double) = Guidance(1000.0, 0.0, false, 4000.0, 400.0, null, toNext, null, toNext + 100, false)

    @Test
    fun freshThenEstimateThenLost() {
        val g = GpsGap()
        assertEquals(State.LOST, g.state(0), "no fix yet")
        g.onFix(10_000, 20.0)
        assertEquals(State.FRESH, g.state(12_000))
        assertEquals(State.ESTIMATE, g.state(14_000))
        assertEquals(State.LOST, g.state(40_000))
        g.onFix(41_000, 20.0)
        assertEquals(State.FRESH, g.state(41_500), "recovers with the first fix")
        g.onFix(30_000, 0.0)
        assertEquals(State.FRESH, g.state(41_500), "an older fix arriving late changes nothing")
    }

    @Test
    fun countsDownAtTheLastSpeed() {
        val g = GpsGap()
        g.onFix(0, 20.0)
        val e = g.estimate(guidance(1000.0), 10_000)
        assertEquals(800.0, e.distToNextM)
        assertEquals(900.0, e.distToFollowingM)
        assertEquals(3800.0, e.remainingM)
        assertEquals(380.0, e.remainingS)
        assertEquals(1200.0, e.alongM)
    }

    @Test
    fun neverReachesTheTurnOnAGuess() {
        val g = GpsGap()
        g.onFix(0, 20.0)
        assertEquals(50.0, g.estimate(guidance(150.0), 20_000).distToNextM)
        assertEquals(30.0, g.estimate(guidance(30.0), 20_000).distToNextM, "already closer: unchanged")
    }

    @Test
    fun badSpeedIsIgnored() {
        val g = GpsGap()
        g.onFix(0, Double.NaN)
        assertEquals(1000.0, g.estimate(guidance(1000.0), 10_000).distToNextM)
        g.onFix(1, -5.0)
        assertEquals(1000.0, g.estimate(guidance(1000.0), 10_000).distToNextM)
    }
}
