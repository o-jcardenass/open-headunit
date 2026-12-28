package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

/** The command sequence every link sends when it prepares a session. */
object Esp32RelayCommands {
    class Command(val type: Int, val payload: ByteArray = ByteArray(0))

    /**
     * [restartProjection] sends HFP_ON then AA_ENABLE (apply_hfp). A main-firmware
     * ESP32 relay ignores HFP_ON and still starts HFP from AA_ENABLE.
     * [confirmProjection] is PROJECTION_UP only — HFP_OFF is sent separately.
     * [bondMode] is only for the Pair action; ordinary connect must not open Classic inquiry.
     */
    fun setup(
        info: Esp32RelayProtocol.DisplayInfo,
        restartProjection: Boolean,
        confirmProjection: Boolean,
        bondMode: Int? = null,
    ): List<Command> {
        val out = mutableListOf(Command(Esp32RelayProtocol.CMD_HELLO))
        if (info.ssid.isNotEmpty() || info.ipAddress.isNotEmpty()) {
            out.add(Command(Esp32RelayProtocol.CMD_SET_NETWORK, Esp32RelayProtocol.networkPayload(info)))
        }
        if (restartProjection) {
            out.add(Command(Esp32RelayProtocol.CMD_HFP_ON))
            out.add(Command(Esp32RelayProtocol.CMD_AA_ENABLE))
        } else if (confirmProjection) {
            out.add(Command(Esp32RelayProtocol.CMD_PROJECTION_UP, byteArrayOf(1)))
        }
        if (bondMode != null) {
            // Clear/open the pairing window first, then arm HFP (do not dial old bonds).
            out.add(Command(Esp32RelayProtocol.CMD_SET_BOND_MODE, Esp32RelayProtocol.bondModePayload(bondMode)))
            if (bondMode != Esp32RelayProtocol.BOND_MODE_OFF) out.add(Command(Esp32RelayProtocol.CMD_HFP_ON))
        }
        out.add(Command(Esp32RelayProtocol.CMD_GET_STATUS))
        return out
    }
}
