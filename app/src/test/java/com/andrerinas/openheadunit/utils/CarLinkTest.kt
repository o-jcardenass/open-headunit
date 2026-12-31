package com.andrerinas.openheadunit.utils

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.andrerinas.openheadunit.aap.VehicleTypePolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The stored half of the car memory, over its real preference file. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class CarLinkTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val file get() = context.getSharedPreferences("car_link", Context.MODE_PRIVATE)

    @Test fun `a time stored by an older version does not break the session start`() {
        val settings = Settings(context)
        settings.vehicleType = VehicleTypePolicy.MOTORCYCLE
        settings.carBluetoothDeviceMacs = setOf("AA:BB:CC:DD:EE:FF")
        file.edit().putLong("car-link-seen", SystemClock.elapsedRealtime()).commit()

        assertEquals(VehicleTypePolicy.MOTORCYCLE, CarLink.typeForSession(context, settings))

        CarLink.onAclEvent(context, settings, "AA:BB:CC:DD:EE:FF", connected = false)
        assertEquals(setOf("car-link-seen-mark"), file.all.keys)
        assertEquals(VehicleTypePolicy.CAR, CarLink.typeForSession(context, settings))
        CarLink.onSessionEnded()
    }
}
