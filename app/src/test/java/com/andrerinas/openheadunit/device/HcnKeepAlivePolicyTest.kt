package com.andrerinas.openheadunit.device

import com.andrerinas.openheadunit.app.ScreenOffAdminReceiver
import com.andrerinas.openheadunit.device.HcnKeepAlivePolicy.State
import org.junit.Assert.assertEquals
import org.junit.Test

class HcnKeepAlivePolicyTest {
    @Test
    fun `state table`() {
        assertEquals(State.UNAVAILABLE, HcnKeepAlivePolicy.state(sourceServicePresent = false, isDeviceOwner = false))
        assertEquals(State.NOT_SET, HcnKeepAlivePolicy.state(sourceServicePresent = true, isDeviceOwner = false))
        assertEquals(State.ACTIVE, HcnKeepAlivePolicy.state(sourceServicePresent = true, isDeviceOwner = true))
        assertEquals(State.ACTIVE, HcnKeepAlivePolicy.state(sourceServicePresent = false, isDeviceOwner = true))
    }

    @Test
    fun `command keeps the applicationId and namespace split`() {
        assertEquals(
            "adb shell dpm set-device-owner com.andrerinas.headunitrevived/" +
                "com.andrerinas.openheadunit.app.ScreenOffAdminReceiver",
            HcnKeepAlivePolicy.setOwnerCommand("com.andrerinas.headunitrevived", ScreenOffAdminReceiver::class.java.name)
        )
    }
}
