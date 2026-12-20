package com.andrerinas.openheadunit.decoder.audio

/**
 * Which of the two Bluetooth-mic actions a `mic-input-source` value performs. 101 and 102 are
 * hidden test arms (route only, mode only); every other value keeps its normal behaviour.
 */
object MicRouteArm {
    const val ROUTE_ONLY = 101
    const val MODE_ONLY = 102

    private const val SOURCE_SCO_LEGACY = 4

    /** Sets AudioManager MODE_IN_COMMUNICATION. */
    fun setsMode(value: Int): Boolean =
        value == SOURCE_SCO_LEGACY || value == MicRecorder.SOURCE_BLUETOOTH_SCO || value == MODE_ONLY

    /** Picks a communication device or starts SCO. */
    fun setsRoute(value: Int): Boolean =
        value == SOURCE_SCO_LEGACY || value == MicRecorder.SOURCE_BLUETOOTH_SCO || value == ROUTE_ONLY
}
