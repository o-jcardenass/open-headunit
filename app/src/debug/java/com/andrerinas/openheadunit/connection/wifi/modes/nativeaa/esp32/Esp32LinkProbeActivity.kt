package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32

import android.app.Activity
import android.os.Bundle

/**
 * Debug-only rig entry for the relay link probe. Extras are all strings, so API 17 `am` can send them.
 * The manifest guards it with DUMP.
 */
class Esp32LinkProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A recreate must not start a second run.
        if (savedInstanceState == null) {
            Esp32LinkProbeRig.handle(applicationContext) { intent.getStringExtra(it) }
        }
        finish()
    }
}
