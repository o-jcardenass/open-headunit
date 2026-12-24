package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Verdict
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.SystemProperties
import java.io.File

/** What a chip gave in one bus visit. */
class MfiChipIdentity(val certificate: ByteArray, val protocolMajor: Int)

/** Looks for the MFi chip by reading it, bus by bus. It blocks on I2C, so never call it on the main thread. */
object MfiChipProbe {

    /** The bus other head unit software found the chip on. */
    private const val CHANNEL_PROPERTY = "persist.zj.mfi.channel"
    private val BUS_NODE = Regex("i2c-(\\d+)")

    fun probe(
        calls: I2cBusCalls = NativeI2cCalls,
        buses: List<Int> = devBuses(),
        propertyBus: Int? = SystemProperties.get(CHANNEL_PROPERTY)?.trim()?.toIntOrNull(),
        nanoClock: () -> Long = System::nanoTime,
        sleepNanos: (Long) -> Unit = { Thread.sleep(it / 1_000_000, (it % 1_000_000).toInt()) },
    ): Verdict {
        val vendor = listOf(MfiChipLocationPolicy.SOFT_I2C, MfiChipLocationPolicy.MCU_DIRECTORY).filter { File(it).exists() }
        if (vendor.isNotEmpty()) AppLog.i("CarPlayNative: MFi vendor paths present, not opened: ${vendor.joinToString(",")}")
        val results = ArrayList<Verdict>()
        for (bus in MfiChipLocationPolicy.order(buses, propertyBus)) {
            val result = I2cBus.visit(calls, bus, ::refused) { look(it, bus, nanoClock, sleepNanos) }
            results.add(result)
            if (result is Verdict.Found) break
        }
        val verdict = MfiChipLocationPolicy.choose(results)
        AppLog.i(
            if (verdict is Verdict.Found) {
                "CarPlayNative: MFi chip on i2c-${verdict.bus} at 0x${verdict.address.toString(16)}, protocol major ${verdict.major}"
            } else {
                "CarPlayNative: no MFi chip (${MfiChipLocationPolicy.reason(verdict)})"
            },
        )
        return verdict
    }

    /** The certificate and major of a probed chip. It throws unless a DER certificate reads back. */
    fun identify(client: MfiChipClient): MfiChipIdentity {
        val chip = ChipSigner(client)
        val certificate = chip.certificate()
        if (!MfiChipLocationPolicy.isCertificate(certificate)) throw SignerException("the MFi chip gives no DER certificate")
        return MfiChipIdentity(certificate, chip.protocolMajor())
    }

    private fun look(bus: I2cBus, number: Int, nanoClock: () -> Long, sleepNanos: (Long) -> Unit): Verdict {
        // One client per address: a foreign part at 0x10 must not hide a chip at 0x11.
        for (address in MfiChipClient.ADDRESS_CANDIDATES) {
            val client = MfiChipClient(bus, nanoClock, sleepNanos, intArrayOf(address))
            if (!client.probe()) continue
            try {
                val identity = identify(client)
                AppLog.i("CarPlayNative: MFi certificate of ${identity.certificate.size} bytes on i2c-$number")
                return Verdict.Found(number, address, identity.protocolMajor)
            } catch (e: SignerException) {
                AppLog.i("CarPlayNative: i2c-$number answers at 0x${address.toString(16)} but is passed over (${e.message})")
            }
        }
        return if (MfiChipClient.ADDRESS_CANDIDATES.any(bus::wasBusy)) Verdict.InUse else Verdict.NoChip
    }

    private fun refused(failure: I2cFailure): Verdict = when (failure) {
        I2cFailure.DENIED -> Verdict.NeedsRoot
        I2cFailure.IN_USE -> Verdict.InUse
        I2cFailure.ABSENT -> Verdict.Absent
        I2cFailure.FAILED -> Verdict.NoChip
    }

    private fun devBuses(): List<Int> =
        File("/dev").list()?.mapNotNull { BUS_NODE.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() } ?: emptyList()
}
