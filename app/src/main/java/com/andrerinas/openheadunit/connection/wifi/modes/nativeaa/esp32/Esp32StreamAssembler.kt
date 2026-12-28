package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

/**
 * Cuts an SPP byte stream into logical frames. A read is not a frame, so bytes are buffered;
 * a bad header or CRC drops one byte and searches for the next A5 5A.
 */
class Esp32StreamAssembler {
    private var buffer = ByteArray(1024)
    private var size = 0

    fun push(bytes: ByteArray, length: Int = bytes.size): List<Esp32RelayProtocol.Frame> {
        if (size + length > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + length))
        System.arraycopy(bytes, 0, buffer, size, length)
        size += length

        val frames = mutableListOf<Esp32RelayProtocol.Frame>()
        var at = 0
        while (at < size) {
            if (buffer[at] != 0xA5.toByte()) {
                at++
                continue
            }
            if (size - at < 2) break
            if (buffer[at + 1] != 0x5A.toByte()) {
                at++
                continue
            }
            if (size - at < Esp32RelayProtocol.HEADER_LEN) break
            val payload = (buffer[at + 8].toInt() and 0xFF) or (buffer[at + 9].toInt() and 0xFF shl 8)
            if (buffer[at + 2] != Esp32RelayProtocol.VERSION.toByte() || payload > Esp32RelayProtocol.MAX_PAYLOAD) {
                at++
                continue
            }
            val total = Esp32RelayProtocol.HEADER_LEN + payload
            if (size - at < total) break
            val frame = try {
                Esp32RelayProtocol.decode(buffer.copyOfRange(at, at + total))
            } catch (_: IllegalArgumentException) {
                null
            }
            if (frame == null) {
                at++
            } else {
                frames.add(frame)
                at += total
            }
        }
        System.arraycopy(buffer, at, buffer, 0, size - at)
        size -= at
        return frames
    }
}
