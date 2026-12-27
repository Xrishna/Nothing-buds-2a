package com.cmfbuds2a.companion.protocol

/**
 * CRC-16/MODBUS (reflected polynomial 0x8005 -> 0xA001, init 0xFFFF, no final XOR).
 *
 * Verified against:
 * - Standard check vector CRC("123456789") == 0x4B37
 * - TX golden frames from refs/ear-web and refs/nothingctl (computed over header + payload)
 * - Real B185 hardware RX captures from btsnoop_hci (computed over payload bytes only;
 *   empty ACK payloads yield 0xFFFF).
 */
object Crc16 {
    fun modbus(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFF
        val end = offset + length
        for (i in offset until end) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) {
                    (crc ushr 1) xor 0xA001
                } else {
                    crc ushr 1
                }
            }
        }
        return crc and 0xFFFF
    }
}
