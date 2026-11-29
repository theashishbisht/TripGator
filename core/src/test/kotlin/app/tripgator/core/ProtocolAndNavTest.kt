package app.tripgator.core

import app.tripgator.core.nav.*
import app.tripgator.core.protocol.*
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Vectors marked REAL are packets captured from a real Tripper Pod (via the HunterLab / WazeTripper projects).
 * The implementation must reproduce them byte for byte.
 */
class ProtocolAndNavTest {
    private fun eq(name: String, exp: String, act: String) = assertEquals(exp, act, name)
    private fun check(name: String, c: Boolean) = assertTrue(c, name)

    @Test
    fun allVectors() {
    // CRC check value
    eq("crc check 0x29B1", "29B1", "%04X".format(Crc16.ccittFalse("123456789".toByteArray())))
    // REAL fixed packets
    eq("PING", "03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 45 D9", Commands.PING.toHex())
    eq("RESUME", "21 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 40 45", Commands.HANDSHAKE_RESUME.toHex())
    eq("SHOW_PIN", "21 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 50 A7", Commands.HANDSHAKE_SHOW_PIN.toHex())
    eq("SET_TIME 13:55 12h", "50 01 37 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 51 A8", Commands.setTime(13,55,ClockFormat.H12).toHex())
    eq("SET_TIME 13:54 12h", "50 01 36 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 F9 8C", Commands.setTime(13,54,ClockFormat.H12).toHex())
    eq("SET_TIME 0:00 12h byte1", "4C", "%02X".format(Commands.setTime(0,0,ClockFormat.H12)[1]))
    eq("SET_TIME 9:05 12h byte1", "49", "%02X".format(Commands.setTime(9,5,ClockFormat.H12)[1]))
    // REAL navigation frames
    eq("nav left 167m total 2542 night", "10 11 14 00 A7 01 01 FF FF FF 41 00 19 02 00 00 00 00 19 1A",
        Commands.navigation(NavFrame(0x14, 167, 0x01, bottom = BottomLine.TotalDistance(2542))).toHex())
    eq("nav left 0m", "10 11 14 00 00 01 01 FF FF FF 41 00 19 02 00 00 00 00 A3 AD",
        Commands.navigation(NavFrame(0x14, 0, 0x01, bottom = BottomLine.TotalDistance(2542))).toHex())
    eq("nav time remaining 8 min", "10 11 14 00 A6 01 01 FF FF FF 41 00 08 00 00 00 00 00 79 DC",
        Commands.navigation(NavFrame(0x14, 166, 0x01, bottom = BottomLine.TimeRemaining(8))).toHex())
    eq("nav total 2942", "10 11 14 00 A6 01 01 FF FF FF 41 00 1D 02 00 00 00 00 64 DA",
        Commands.navigation(NavFrame(0x14, 166, 0x01, bottom = BottomLine.TotalDistance(2942))).toHex())
    check("intensity 68m night = 0x21", DisplayIntensity.byte6(68, true) == 0x21)
    check("intensity 166m night = 0x01", DisplayIntensity.byte6(166, true) == 0x01)
    eq("dest 68m", "10 11 00 00 44 01 21 FF FF FF 41 00 44 01 00 00 00 00 68 CA",
        Commands.navigation(NavFrame(Icons.DESTINATION, 68, 0x21, bottom = BottomLine.TotalDistance(68))).toHex())
    eq("arrival 17:28 24h", "10 11 00 00 44 01 21 FF FF FF 41 11 1C 00 00 00 00 00 30 57",
        Commands.navigation(NavFrame(0, 68, 0x21, bottom = BottomLine.Arrival(17, 28, ClockFormat.H24))).toHex())
    eq("arrival 17:28 12h", "10 11 00 00 44 01 21 FF FF FF 41 85 1C 00 00 00 00 00 6D 13",
        Commands.navigation(NavFrame(0, 68, 0x21, bottom = BottomLine.Arrival(17, 28, ClockFormat.H12))).toHex())
    // REAL compass
    eq("compass SE night", "10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 70 00 00 00 CE D1", Commands.compass(CompassDir.SE, true).toHex())
    eq("compass SW night", "10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 80 00 00 00 51 9C", Commands.compass(CompassDir.SW, true).toHex())
    eq("compass NE night", "10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 50 00 00 00 F9 9F", Commands.compass(CompassDir.NE, true).toHex())
    eq("compass N night", "10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 10 00 00 00 97 03", Commands.compass(CompassDir.N, true).toHex())
    check("bearings 141 SE,235 SW,51 NE,10 N", listOf(141.0,235.0,51.0,10.0).map{CompassDir.fromBearing(it)} == listOf(CompassDir.SE,CompassDir.SW,CompassDir.NE,CompassDir.N))
    // LOCK vectors from reference
    eq("route started CRC", "1A 5A", Commands.routeStarted(false).toHex().takeLast(5))
    eq("recalculating CRC", "0B EA", Commands.recalculating(false).toHex().takeLast(5))
    eq("call overlay CRC", "ED 5E", Commands.CALL_OVERLAY.toHex().takeLast(5))
    // Safety gate
    fun blocked(vararg b: Int) = runCatching { TripperPacket.seal(ByteArray(18).also { p -> b.forEachIndexed { i, v -> p[i] = v.toByte() } }) }.isFailure
    check("gate blocks 0x02", blocked(0x02)); check("gate blocks 0x04..0x0A", (0x04..0x0A).all { blocked(it) })
    check("gate blocks unknown icon 0x23", blocked(0x10, 0x11, 0x23)); check("gate blocks 0x10 0x50", blocked(0x10, 0x50))
    check("gate blocks junk ping", blocked(0x03, 0x01)); check("gate blocks bad pin", runCatching { Commands.pin("12é4") }.isFailure)
    eq("pin 123456", "20 31 32 33 34 35 36 00", Commands.pin("123456").toHex().substring(0, 23))
    // Distance encoding
    check("999 m", PodDistance.encode(999) == Triple(0x03, 0xE7, 1)); check("1000 m -> 10 x100", PodDistance.encode(1000) == Triple(0, 10, 2))
    check("22900 m -> 229", PodDistance.encode(22900) == Triple(0, 229, 2))

    // Tracker: straight north 1 km, turn right (east) 500 m
    val pts = (0..100).map { LatLon(12.9 + it * 0.00008983, 77.6) } + (1..50).map { LatLon(12.9 + 100 * 0.00008983, 77.6 + it * 0.0000921) }
    val r = Route(pts, listOf(Maneuver(100, ManeuverKind.TURN, Direction.RIGHT), Maneuver(pts.size - 1, ManeuverKind.ARRIVE, Direction.NONE)), 1500.0, 180.0)
    val tr = RouteTracker(r)
    val g1 = tr.update(LatLon(12.9 + 20 * 0.00008983, 77.60005))
    check("tracker next = right turn (${g1.next?.direction})", g1.next?.direction == Direction.RIGHT)
    check("tracker dist ~800 (${g1.distToNextM.toInt()})", g1.distToNextM in 780.0..820.0)
    check("tracker remaining ~1300 (${g1.remainingM.toInt()})", g1.remainingM in 1270.0..1330.0)
    val f = PodFrameBuilder.build(g1, PodPrefs(), LocalTime.of(10, 0), false)
    check("frame icon right", f.icon == Icons.TURN_RIGHT)
    val g2 = tr.update(LatLon(12.9 + 100 * 0.00008983, 77.6 + 10 * 0.0000921))
    check("after turn next = arrive (${g2.next?.kind})", g2.next?.kind == ManeuverKind.ARRIVE)
    repeat(3) { tr.update(LatLon(12.95, 77.65)) }
    check("off route detected", tr.update(LatLon(12.95, 77.65)).offRoute)
    val g3 = tr.update(pts.last())
    check("arrived", g3.arrived)
    // Roundabout mapping
    check("India roundabout exit 2 = 0x0C", ManeuverIcons.icon(Maneuver(0, ManeuverKind.ROUNDABOUT, Direction.NONE, 2), TrafficSide.LEFT) == 0x0C)
    check("RHT roundabout exit 2 = 0x33", ManeuverIcons.icon(Maneuver(0, ManeuverKind.ROUNDABOUT, Direction.NONE, 2), TrafficSide.RIGHT) == 0x33)
    // Keepalive
    val k = KeepaliveScheduler(); var now = 0L
    check("ping when idle", k.tick(now) == Commands.PING); k.onWritten(Commands.PING, now)
    now = 1000; check("nothing at 1s", k.tick(now) == null)
    val nav = Commands.navigation(f); k.setScreen(nav)
    check("dirty screen sent", k.tick(now) == nav); k.onWritten(nav, now)
    now = 2000; check("no resend at +1s", k.tick(now) == null)
    now = 2600; check("resend screen at +1.6s", k.tick(now) == nav)
    // Sun
    val noonIst = java.time.ZonedDateTime.of(2026, 11, 29, 12, 0, 0, 0, java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    val midnightIst = noonIst + 12 * 3600_000L
    check("Bengaluru noon is day", !SunClock.isNight(12.97, 77.59, noonIst)); check("Bengaluru midnight is night", SunClock.isNight(12.97, 77.59, midnightIst))
    val dusk = java.time.ZonedDateTime.of(2026, 11, 29, 18, 30, 0, 0, java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    check("Bengaluru 18:30 is night (sunset ~17:55)", SunClock.isNight(12.97, 77.59, dusk))
        }
}

class RouteTrackerTest {
    /** A loop ride (A -> B -> back to A) must not count as arrived at the start line. */
    @Test
    fun loopRouteDoesNotArriveAtStart() {
        val d = 0.00008983 // about 10 m of latitude
        val out = (0..100).map { LatLon(12.9 + it * d, 77.6) }
        val across = (1..20).map { LatLon(12.9 + 100 * d, 77.6 + it * d) }
        val back = (99 downTo 0).map { LatLon(12.9 + it * d, 77.6 + 20 * d) }
        val close = (19 downTo 0).map { LatLon(12.9, 77.6 + it * d) }
        val pts = out + across + back + close
        val r = Route(pts, listOf(Maneuver(pts.size - 1, ManeuverKind.ARRIVE, Direction.NONE)), 2400.0, 300.0)
        val tr = RouteTracker(r)
        assertTrue(!tr.update(pts.first()).arrived, "must not arrive at the start")
        pts.dropLast(8).forEach { assertTrue(!tr.update(it).arrived, "must not arrive before the end") }
        assertTrue(tr.update(pts.last()).arrived, "arrives after completing the loop")
    }
}

class GoogleAndPixelTest {
    @Test
    fun googleManeuvers() {
        val rb = ManeuverParsing.fromGoogle("ROUNDABOUT_LEFT", "At the roundabout, take the 2nd exit onto MG Road")
        assertEquals(ManeuverKind.ROUNDABOUT, rb.kind); assertEquals(2, rb.exit)
        assertEquals(0x0C, ManeuverIcons.icon(Maneuver(0, rb.kind!!, rb.direction, rb.exit), TrafficSide.LEFT))
        assertEquals(3, ManeuverParsing.exitNumber("at the roundabout, take the third exit"))
        // no exit number: India (clockwise) left = 1st exit, right = 3rd
        val rbr = ManeuverParsing.fromGoogle("ROUNDABOUT_RIGHT", "At the roundabout, turn right")
        assertEquals(0x0D, ManeuverIcons.icon(Maneuver(0, rbr.kind!!, rbr.direction, rbr.exit), TrafficSide.LEFT))
        assertEquals(Icons.UTURN_CW, ManeuverIcons.icon(Maneuver(0, ManeuverParsing.fromGoogle("UTURN_RIGHT", "").kind!!, Direction.UTURN), TrafficSide.LEFT))
        assertEquals(ManeuverKind.OFF_RAMP, ManeuverParsing.fromGoogle("RAMP_LEFT", "Take the exit toward Mysuru").kind)
        assertEquals(ManeuverKind.ON_RAMP, ManeuverParsing.fromGoogle("RAMP_RIGHT", "Take the ramp onto NH 44").kind)
        assertEquals(null, ManeuverParsing.fromGoogle("STRAIGHT", "Continue straight").kind)
        assertEquals(null, ManeuverParsing.fromGoogle("NAME_CHANGE", "Continue onto Hosur Rd").kind)
        assertEquals(Icons.SLIGHT_LEFT, ManeuverIcons.icon(Maneuver(0, ManeuverKind.TURN, ManeuverParsing.fromGoogle("TURN_SLIGHT_LEFT", "").direction), TrafficSide.LEFT))
    }

    @Test
    fun pixelArt() {
        // 64x48 test image: left half red, right half blue, white square in the middle
        val w = 64; val h = 48
        val src = IntArray(w * h) { i -> val x = i % w; val y = i / w
            if (x in 26..37 && y in 18..29) 0xFFFFFFFF.toInt() else if (x < 32) 0xFFD02020.toInt() else 0xFF2040D0.toInt() }
        for (style in app.tripgator.core.image.PixelStyle.entries) for (n in listOf(16, 32)) {
            val g = app.tripgator.core.image.PixelArt.convert(src, w, h, app.tripgator.core.image.PixelOptions(grid = n, style = style))
            assertEquals(n, g.width); assertEquals(n, g.height)
            assertTrue(g.palette().size <= 16, "$style palette ${g.palette().size}")
        }
        val g = app.tripgator.core.image.PixelArt.convert(src, w, h, app.tripgator.core.image.PixelOptions(grid = 16, outline = false))
        assertTrue(app.tripgator.core.image.PixelArt.red(g[1, 8]) > 150, "left stays red")
        assertTrue(app.tripgator.core.image.PixelArt.blue(g[14, 8]) > 150, "right stays blue")
        assertEquals(512, app.tripgator.core.image.PixelArt.toRgb565(g).size)
        val f = g.copy(); app.tripgator.core.image.PixelArt.floodFill(f, 0, 0, 0xFF00FF00.toInt())
        assertEquals(0xFF00FF00.toInt(), f[0, 0])
    }
}
