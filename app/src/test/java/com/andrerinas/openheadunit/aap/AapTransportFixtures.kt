package com.andrerinas.openheadunit.aap

import com.andrerinas.openheadunit.connection.projection.ProjectionConnection
import com.andrerinas.openheadunit.connection.usb.UsbRecoveryDevice

/** Calls the private `handshake` and returns its result. */
internal fun AapTransport.runHandshake(connection: ProjectionConnection): Boolean {
    val method = AapTransport::class.java.getDeclaredMethod("handshake",
        ProjectionConnection::class.java, UsbRecoveryDevice::class.java)
        .apply { isAccessible = true }
    return method.invoke(this, connection, null) as Boolean
}
