package app.tripgator.core.protocol

enum class ClockFormat { H24, H12 }

enum class CompassDir(val code: Int) {
    N(0x10), NE(0x50), E(0x20), SE(0x70), S(0x40), SW(0x80), W(0x30), NW(0x60);

    companion object {
        private val order = listOf(N, NE, E, SE, S, SW, W, NW)
        /** 45-degree sectors centred on each direction. */
        fun fromBearing(deg: Double): CompassDir {
            val norm = ((deg % 360.0) + 360.0) % 360.0
            return order[(((norm + 22.5) / 45.0).toInt()) % 8]
        }
    }
}

/** Distance in the Pod's 3-byte encoding: uint16 big-endian value + unit (1 = metres, 2 = km x 10, truncated). */
object PodDistance {
    fun encode(meters: Int): Triple<Int, Int, Int> {
        val m = meters.coerceAtLeast(0)
        val (value, unit) = if (m <= 999) m to 1 else (m / 100).coerceAtMost(0xFFFF) to 2
        return Triple(value ushr 8, value and 0xFF, unit)
    }
}

/** Bottom line of the navigation screen (bytes 11..13). */
sealed class BottomLine {
    abstract fun bytes(): IntArray

    object Blank : BottomLine() { override fun bytes() = intArrayOf(0xFF, 0xFF, 0xFF) }

    data class TotalDistance(val meters: Int) : BottomLine() {
        override fun bytes(): IntArray = PodDistance.encode(meters).let { intArrayOf(it.first, it.second, it.third) }
    }

    data class TimeRemaining(val minutes: Int) : BottomLine() {
        override fun bytes(): IntArray {
            val m = minutes.coerceIn(0, 23 * 60 + 59)
            return intArrayOf(m / 60, m % 60, 0)
        }
    }

    data class Arrival(val hour: Int, val minute: Int, val format: ClockFormat) : BottomLine() {
        override fun bytes(): IntArray = when (format) {
            ClockFormat.H24 -> intArrayOf(hour, minute, 0)
            ClockFormat.H12 -> intArrayOf((hour % 12) or (if (hour < 12) 0x40 else 0x80), minute, 0)
        }
    }
}

object DisplayIntensity {
    /** Byte [6]: bit 0 = night; optional high nibble rises as the manoeuvre gets close (as the official app sends). */
    fun byte6(distanceToManeuverM: Int, night: Boolean, byDistance: Boolean = true): Int {
        val nibble = if (!byDistance) 0 else when {
            distanceToManeuverM <= 10 -> 0x50
            distanceToManeuverM <= 20 -> 0x40
            distanceToManeuverM <= 45 -> 0x30
            distanceToManeuverM <= 70 -> 0x20
            distanceToManeuverM <= 95 -> 0x10
            else -> 0x00
        }
        return nibble or (if (night) 1 else 0)
    }
}

data class NavFrame(
    val icon: Int,
    val distanceM: Int,
    val byte6: Int,
    val nextIcon: Int = Icons.NONE,
    val bottom: BottomLine = BottomLine.Blank,
)

object Commands {
    private fun payload(vararg head: Int): ByteArray =
        ByteArray(TripperPacket.PAYLOAD).also { p -> head.forEachIndexed { i, v -> p[i] = v.toByte() } }

    val PING: TripperPacket = TripperPacket.seal(payload(0x03))
    val HANDSHAKE_RESUME: TripperPacket = TripperPacket.seal(payload(0x21, 0x00))
    val HANDSHAKE_SHOW_PIN: TripperPacket = TripperPacket.seal(payload(0x21, 0x01))
    val CALL_OVERLAY: TripperPacket = TripperPacket.seal(payload(0x40, 0x05))

    /** Throws [IllegalArgumentException] for anything but 1-6 letters/digits (Swift sees it as an error). */
    @Throws(IllegalArgumentException::class)
    fun pin(pin: String): TripperPacket {
        require(pin.length in 1..6 && pin.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' }) { "bad PIN" }
        return TripperPacket.seal(payload(0x20, *pin.map { it.code }.toIntArray()))
    }

    fun setTime(hour: Int, minute: Int, format: ClockFormat): TripperPacket {
        require(hour in 0..23 && minute in 0..59)
        val h = when (format) {
            ClockFormat.H24 -> hour
            ClockFormat.H12 -> {
                val h12 = if (hour % 12 == 0) 12 else hour % 12
                if (hour < 12) h12 or 0x40 else h12
            }
        }
        return TripperPacket.seal(payload(0x50, h, minute))
    }

    fun navigation(f: NavFrame): TripperPacket {
        val (d0, d1, unit) = PodDistance.encode(f.distanceM)
        val b = f.bottom.bytes()
        return TripperPacket.seal(
            payload(0x10, 0x11, f.icon, d0, d1, unit, f.byte6, f.nextIcon, 0xFF, 0xFF, 0x41, b[0], b[1], b[2])
        )
    }

    /** Icon test (bike parked): [icon] large, 123 m to go, 4.5 km in total. Same screen on Android and iOS. */
    fun iconTest(icon: Int, night: Boolean): TripperPacket =
        navigation(NavFrame(icon, 123, if (night) 1 else 0, bottom = BottomLine.TotalDistance(4500)))

    fun compass(dir: CompassDir, night: Boolean): TripperPacket = TripperPacket.seal(
        payload(0x10, 0x11, Icons.COMPASS_SCREEN, 0, 0, 0, if (night) 1 else 0, 0xFF, 0, 0, 0, 0xFF, 0xFF, 0xFF, dir.code)
    )

    fun recalculating(night: Boolean): TripperPacket =
        TripperPacket.seal(payload(0x10, 0x11, Icons.RECALCULATING, 0, 0, 0, if (night) 1 else 0))

    fun routeStarted(night: Boolean): TripperPacket = TripperPacket.seal(
        payload(0x10, 0x11, Icons.ROUTE_STARTED, 0, 0, 1, if (night) 1 else 0, 0xFF, 0xFF, 0xFF, 0x41, 0xFF, 0xFF, 0xFF)
    )
}
