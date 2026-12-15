package com.andrerinas.openheadunit.device

/** HCN firmware force-stops the app when another media app plays; the device owner is exempt. */
object HcnKeepAlivePolicy {
    const val SOURCE_SERVICE_CLASS = "android.sourceservice.SourceService"

    enum class State { UNAVAILABLE, NOT_SET, ACTIVE }

    /** The device owner wins even without SourceService, so the user can always see and remove it. */
    fun state(sourceServicePresent: Boolean, isDeviceOwner: Boolean): State = when {
        isDeviceOwner -> State.ACTIVE
        sourceServicePresent -> State.NOT_SET
        else -> State.UNAVAILABLE
    }

    fun setOwnerCommand(applicationId: String, receiverClassName: String): String =
        "adb shell dpm set-device-owner $applicationId/$receiverClassName"
}
