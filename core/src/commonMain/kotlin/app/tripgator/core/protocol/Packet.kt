package app.tripgator.core.protocol

/**
 * Royal Enfield Tripper Pod (BLE name `RE_DISP`) wire format.
 *
 * Every packet is exactly 20 bytes: 18 payload bytes + CRC-16/CCITT-FALSE (big-endian) over bytes 0..17.
 * Facts compiled from community interoperability work (WazeTripper, HunterLab, OpenTripper); see PROTOCOL.md.
 */
object Crc16 {
    /** CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF, no reflection, no final XOR. Check value of "123456789" = 0x29B1. */
    fun ccittFalse(data: ByteArray, from: Int = 0, until: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in from until until) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return crc
    }
}

/**
 * An immutable, CRC-sealed packet that has passed the outbound safety gate.
 *
 * The only way to obtain one is through [TripperPacket.seal], which refuses anything that is not one of the
 * documented, display-only commands. Several first-byte opcodes (0x02, 0x04..0x0A) are associated with firmware
 * update on the same characteristic, so a free-form "send bytes" path deliberately does not exist.
 */
class TripperPacket private constructor(private val bytes: ByteArray) {

    fun toByteArray(): ByteArray = bytes.copyOf()
    operator fun get(i: Int): Int = bytes[i].toInt() and 0xFF
    fun toHex(): String = bytes.joinToString(" ") { hex(it.toInt() and 0xFF, 2) }

    override fun equals(other: Any?) = other is TripperPacket && other.bytes.contentEquals(bytes)
    override fun hashCode() = bytes.contentHashCode()
    override fun toString() = toHex()

    companion object {
        const val LENGTH = 20
        const val PAYLOAD = 18

        /** Builds the CRC and checks the payload against the whitelist. Throws if the payload is not allowed. */
        fun seal(payload: ByteArray): TripperPacket {
            require(payload.size == PAYLOAD) { "payload must be $PAYLOAD bytes, was ${payload.size}" }
            require(SafetyGate.isAllowed(payload)) { "blocked by safety gate: ${payload.hex()}" }
            val out = payload.copyOf(LENGTH)
            val crc = Crc16.ccittFalse(out, 0, PAYLOAD)
            out[18] = (crc ushr 8).toByte()
            out[19] = (crc and 0xFF).toByte()
            return TripperPacket(out)
        }

        private fun ByteArray.hex() = joinToString(" ") { hex(it.toInt() and 0xFF, 2) }
    }
}

/** Whitelist of the command shapes this app is allowed to transmit. */
object SafetyGate {
    fun isAllowed(p: ByteArray): Boolean {
        if (p.size != TripperPacket.PAYLOAD) return false
        val b0 = p[0].toInt() and 0xFF
        val b1 = p[1].toInt() and 0xFF
        return when (b0) {
            0x03 -> p.allZeroFrom(1)                         // PING_FW keepalive
            0x21 -> (b1 == 0x00 || b1 == 0x01) && p.allZeroFrom(2) // handshake resume / show PIN
            0x20 -> p.isPinPayload()                          // PIN
            0x50 -> p.allZeroFrom(3)                          // SET_TIME
            0x40 -> b1 == 0x05 && p.allZeroFrom(2)            // call overlay
            0x10 -> b1 == 0x11 &&                             // screen (nav / compass / special)
                Icons.isSendable(p[2].toInt() and 0xFF) && Icons.isSendable(p[7].toInt() and 0xFF)
            else -> false
        }
    }

    private fun ByteArray.allZeroFrom(i: Int) = (i until size).all { this[it].toInt() == 0 }

    private fun ByteArray.isPinPayload(): Boolean {
        var len = 0
        while (len < 6 && this[1 + len].toInt() != 0) len++
        if (len == 0) return false
        val charsOk = (1..len).all {
            val c = this[it].toInt() and 0xFF
            c in 0x30..0x39 || c in 0x41..0x5A || c in 0x61..0x7A
        }
        return charsOk && allZeroFrom(1 + len)
    }
}

/** Upper-case hex of a non-negative [value], zero-padded to [digits] (same as `"%0{digits}X".format(value)`). */
internal fun hex(value: Int, digits: Int): String = value.toString(16).uppercase().padStart(digits, '0')
