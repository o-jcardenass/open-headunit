package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Esp32StreamAssemblerTest {

    private fun frame(seq: Int, size: Int = 3) = Esp32RelayProtocol.encode(
        Esp32RelayProtocol.DATA_RFCOMM_RX, Esp32RelayProtocol.CH_RFCOMM, seq, ByteArray(size) { (it + seq).toByte() },
    )

    private fun seqs(frames: List<Esp32RelayProtocol.Frame>) = frames.map { it.seq }

    @Test
    fun aFrameSplitAtEveryByteIsRejoined() {
        val whole = frame(7, 20)
        val assembler = Esp32StreamAssembler()
        for (i in 0 until whole.size - 1) assertEquals(0, assembler.push(byteArrayOf(whole[i])).size)
        val out = assembler.push(byteArrayOf(whole.last()))
        assertEquals(listOf(7), seqs(out))
        assertArrayEquals(whole.copyOfRange(Esp32RelayProtocol.HEADER_LEN, whole.size), out[0].payload)
    }

    @Test
    fun twoFramesInOneReadComeOutInOrder() {
        assertEquals(listOf(1, 2), seqs(Esp32StreamAssembler().push(frame(1) + frame(2))))
    }

    @Test
    fun onlyTheReadLengthIsUsed() {
        val buffer = frame(1) + frame(2)
        assertEquals(listOf(1), seqs(Esp32StreamAssembler().push(buffer, frame(1).size)))
    }

    @Test
    fun garbageBeforeAFrameIsSkipped() {
        val garbage = byteArrayOf(0, 0xA5.toByte(), 3, 0x5A, 0xA5.toByte(), 0xA5.toByte())
        assertEquals(listOf(3), seqs(Esp32StreamAssembler().push(garbage + frame(3))))
    }

    @Test
    fun aBadCrcThenAGoodFrameDeliversTheGoodOne() {
        val bad = frame(4).also { it[Esp32RelayProtocol.HEADER_LEN] = 0x7F }
        assertEquals(listOf(5), seqs(Esp32StreamAssembler().push(bad + frame(5))))
    }

    @Test
    fun anOversizeLengthDoesNotStallTheStream() {
        val bad = frame(6).also {
            it[8] = 0xFF.toByte()
            it[9] = 0xFF.toByte()
        }
        assertEquals(listOf(8), seqs(Esp32StreamAssembler().push(bad + frame(8))))
    }

    @Test
    fun aLargestFrameGrowsTheBuffer() {
        val out = Esp32StreamAssembler().push(frame(9, Esp32RelayProtocol.MAX_PAYLOAD))
        assertEquals(Esp32RelayProtocol.MAX_PAYLOAD, out.single().payload.size)
    }
}
