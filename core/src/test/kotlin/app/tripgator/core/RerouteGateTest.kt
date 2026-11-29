package app.tripgator.core

import app.tripgator.core.nav.RerouteGate
import app.tripgator.core.nav.RerouteGate.Action
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RerouteGateTest {
    @Test
    fun slowRequestStopsBlockingGuidance() {
        val g = RerouteGate()
        assertEquals(Action.START, g.onFix(1_000, offRoute = true))
        assertTrue(g.showRecalculating(5_000))
        assertFalse(g.showRecalculating(14_000), "guides again on a slow connection")
        assertEquals(Action.NONE, g.onFix(39_000, offRoute = true), "never two requests at once")
        assertTrue(g.running, "the slow request may still deliver")
    }

    @Test
    fun rejoiningCancels() {
        val g = RerouteGate()
        g.onFix(1_000, offRoute = true)
        assertEquals(Action.NONE, g.onFix(2_000, offRoute = false), "one good fix is not enough")
        assertEquals(Action.NONE, g.onFix(3_000, offRoute = true))
        assertEquals(Action.NONE, g.onFix(4_000, offRoute = false))
        assertEquals(Action.CANCEL, g.onFix(5_000, offRoute = false))
        assertFalse(g.showRecalculating(5_000))
    }

    @Test
    fun retriesAfterAPause() {
        val g = RerouteGate()
        g.onFix(1_000, offRoute = true)
        g.finished()
        assertEquals(Action.NONE, g.onFix(10_000, offRoute = true))
        assertEquals(Action.START, g.onFix(22_000, offRoute = true))
    }
}
