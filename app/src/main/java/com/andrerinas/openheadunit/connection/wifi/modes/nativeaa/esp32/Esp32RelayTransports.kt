package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.content.Context
import android.os.Build

object Esp32RelayTransports {
    /** @return null when this Android version cannot use [link] */
    fun create(context: Context, link: Esp32LinkPolicy.Link): Esp32RelayTransport? = when {
        Build.VERSION.SDK_INT < link.minSdk -> null
        link == Esp32LinkPolicy.Link.LE ->
            if (Build.VERSION.SDK_INT >= 18) Esp32RelayClient(context) else null
        else -> Esp32RelaySppClient(secure = link == Esp32LinkPolicy.Link.SPP)
    }
}
