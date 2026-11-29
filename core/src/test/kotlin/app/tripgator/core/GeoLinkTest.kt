package app.tripgator.core

import app.tripgator.core.nav.GeoLink
import app.tripgator.core.nav.LatLon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GeoLinkTest {
    @Test
    fun readsPlainAndQueryForms() {
        assertEquals(LatLon(21.838, 73.719), GeoLink.parse("21.838,73.719")?.at)
        val named = GeoLink.parse("0,0?q=21.838,73.719(Statue of Unity)")
        assertEquals(LatLon(21.838, 73.719), named?.at)
        assertEquals("Statue of Unity", named?.label)
    }

    @Test
    fun rejectsImpossibleOrUnusableLinks() {
        for (bad in listOf("91,0", "10,181", "0,0", "1234,5", "abc", "", "1,2" + "x".repeat(3_000)))
            assertNull(GeoLink.parse(bad), bad.take(20))
    }

    @Test
    fun cleansTheLabel() {
        val label = GeoLink.parse("10,20(Home\n‮" + "a".repeat(200) + ")")?.label!!
        assertEquals(60, label.length)
        assertEquals("Homeaaaa", label.take(8))
    }
}
