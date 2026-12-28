package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

/**
 * One link to the relay board, BLE or Classic SPP. Call from the main thread;
 * every callback arrives on the main thread. [sendRfcomm] and [sendCredit] may come from any thread.
 */
interface Esp32RelayTransport {
    /** Reassembled frames from the board. */
    var onFrame: ((Esp32RelayProtocol.Frame) -> Unit)?

    /** The link dropped on its own. Not called when this client closed it. */
    var onLinkLost: (() -> Unit)?

    /** RFCOMM bytes are uncertain or lost, so the handshake stream should end. */
    var onTransportError: ((String) -> Unit)?

    /** The step a pending open is in: `open`, `service` or `subscribe`. */
    val stage: String

    /** ATT MTU of a BLE link. 0 on a stream link. */
    val mtu: Int

    fun isReady(): Boolean

    /** Opens the link and sends no command. */
    fun open(address: String, onResult: (Result<Unit>) -> Unit)

    /** Opens the link if needed, then sends the command sequence of [Esp32RelayCommands.setup]. */
    fun prepare(
        address: String,
        info: Esp32RelayProtocol.DisplayInfo,
        restartProjection: Boolean = true,
        confirmProjection: Boolean = false,
        bondMode: Int? = null,
        onResult: (Result<Unit>) -> Unit,
    )

    /** One control frame. [onRecorded] runs once, when it is written or cannot be written. */
    fun send(type: Int, payload: ByteArray = ByteArray(0), onRecorded: ((Boolean) -> Unit)? = null)

    /** @return false when no link is up, so the bytes were not queued */
    fun sendRfcomm(bytes: ByteArray): Boolean

    /** Idempotent. Pending [send] callbacks fail; a pending open or prepare result is dropped. */
    fun close()

    /** Tells the board that the phone's projection socket came up or went away. */
    fun notifyProjection(up: Boolean, onRecorded: ((Boolean) -> Unit)? = null) =
        send(Esp32RelayProtocol.CMD_PROJECTION_UP, byteArrayOf(if (up) 1 else 0), onRecorded)

    /** Explicit HFP SLC. Does not change AA relay or PROJECTION_UP. */
    fun setHfp(on: Boolean, onRecorded: ((Boolean) -> Unit)? = null) = send(
        if (on) Esp32RelayProtocol.CMD_HFP_ON else Esp32RelayProtocol.CMD_HFP_OFF,
        onRecorded = onRecorded,
    )

    /** Stay-alive probe: a written CMD_GET_STATUS means the link still accepts commands. */
    fun ping(onRecorded: ((Boolean) -> Unit)? = null) =
        send(Esp32RelayProtocol.CMD_GET_STATUS, onRecorded = onRecorded)

    fun sendCredit(extra: Int) =
        send(Esp32RelayProtocol.EVT_CREDIT, Esp32RelayProtocol.creditPayload(extra))

    /** Clear phone bonds on the relay and open Classic inquiry for 120 seconds. */
    fun allowPhonePairing(address: String, onResult: (Result<Unit>) -> Unit) = prepare(
        address,
        Esp32RelayProtocol.emptyDisplayInfo(),
        restartProjection = false,
        bondMode = Esp32RelayProtocol.BOND_MODE_NEW_PHONE,
        onResult = onResult,
    )
}
