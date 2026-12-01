package app.tripgator.data

import app.tripgator.core.nav.Direction
import app.tripgator.core.nav.LatLon
import app.tripgator.core.nav.Maneuver
import app.tripgator.core.nav.ManeuverKind
import app.tripgator.core.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteFileTest {
    private val now = 1_800_000_000_000L
    private val route = Route(listOf(LatLon(30.1, 78.1), LatLon(30.2, 78.2)),
        listOf(Maneuver(0, ManeuverKind.TURN, Direction.LEFT, null, "Mall Road"), Maneuver(1, ManeuverKind.ARRIVE, Direction.NONE)), 15000.0, 900.0)
    private val pin = Stop("Pin", LatLon(30.2, 78.2))
    private val googlePlace = Stop("Cafe", LatLon(30.3, 78.3), "ChIJabc", GoogleApis.ID)

    private fun saved(provider: String, stops: List<Stop>, id: String = "11111111-aaaa") =
        SavedRoute(id, "Sunday ride", now - 1000, stops, route, provider, now - 1000, pin)

    private fun read(text: String) = RouteFile.read(text.byteInputStream(), now)
    private fun text(vararg r: SavedRoute) = RouteFile.write(r.toList()).decodeToString()

    @Test
    fun openStreetMapRouteSurvives() {
        val r = saved(OsrmRouter.ID, listOf(pin))
        assertEquals(listOf(r), read(text(r)).routes)
    }

    @Test
    fun googleRouteTravelsAsPlacesOnly() {
        val t = text(saved(GoogleApis.ID, listOf(pin, googlePlace)))
        assertFalse("no Google route in the file", t.contains("points"))
        assertFalse("no Google coordinates in the file", t.contains("30.3"))
        val r = read(t).routes.single()
        assertNull(r.route)
        assertNull(r.stops[1].at)
        assertEquals("ChIJabc", r.stops[1].placeId)
        assertEquals("your own pin stays", pin, r.stops[0])
    }

    @Test
    fun googleContentInAnEditedFileIsDroppedToo() {
        val t = text(saved(OsrmRouter.ID, listOf(pin))).replace("\"osrm\"", "\"${GoogleApis.ID}\"")
        assertNull(read(t).routes.single().route)
    }

    @Test
    fun idCannotEscapeTheFolder() {
        val r = saved(OsrmRouter.ID, listOf(pin))
        for (bad in listOf("../../settings", "a/b/c/d/e/f", "short", "")) {
            val c = read(text(r.copy(id = bad), r))
            assertEquals(listOf(r), c.routes)
            assertEquals(1, c.unreadable)
        }
    }

    @Test
    fun badValuesAreRefused() {
        val r = saved(OsrmRouter.ID, listOf(pin))
        val bad = listOf(
            r.copy(route = route.copy(maneuvers = listOf(Maneuver(99, ManeuverKind.TURN, Direction.LEFT)))),
            r.copy(route = route.copy(maneuvers = route.maneuvers.reversed())),
            r.copy(route = route.copy(points = route.points.take(1))),
            r.copy(route = route.copy(points = listOf(LatLon(95.0, 0.0), LatLon(0.0, 0.0)))),
            r.copy(stops = emptyList()),
            r.copy(stops = listOf(Stop("nowhere", null)), route = null),
            r.copy(provider = "other"),
        )
        bad.forEach { assertEquals(it.toString(), 1, read(text(it)).unreadable) }
    }

    @Test
    fun futureDatesAndOddTextAreTidied() {
        val r = read(text(saved(OsrmRouter.ID, listOf(pin)).copy(name = "A\nB" + "x".repeat(500), createdAt = now * 2))).routes.single()
        assertEquals(now, r.createdAt)
        assertTrue(r.name.startsWith("ABx"))
        assertEquals(120, r.name.length)
    }

    @Test
    fun otherFilesAreRefused() {
        for (t in listOf("", "hello", "[]", "{}", "{\"type\":\"tripgator-routes\",\"v\":2,\"routes\":[]}"))
            assertThrows(IllegalArgumentException::class.java) { read(t) }
        assertEquals(0, read("{\"type\":\"tripgator-routes\",\"v\":1}").routes.size)
    }
}
