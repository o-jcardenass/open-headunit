package com.andrerinas.openheadunit.decoder.audio

import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRouting
import android.os.Build
import android.os.Handler
import androidx.annotation.RequiresApi

// [DEBUG-1492] One object per API level, so an old device never loads a type it does not have.
// Each watch returns its own removal.

@RequiresApi(Build.VERSION_CODES.N)
internal object MicRoutingWatch {
    fun watch(record: AudioRecord, handler: Handler, onType: (Int) -> Unit): () -> Unit {
        val listener = AudioRouting.OnRoutingChangedListener { router ->
            onType(runCatching { router.routedDevice?.type ?: -1 }.getOrDefault(-1))
        }
        record.addOnRoutingChangedListener(listener, handler)
        return { record.removeOnRoutingChangedListener(listener) }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
internal object MicCommDeviceWatch {
    fun watch(audio: AudioManager, handler: Handler, onType: (Int) -> Unit): () -> Unit {
        val listener = AudioManager.OnCommunicationDeviceChangedListener { device ->
            onType(runCatching { device?.type ?: -1 }.getOrDefault(-1))
        }
        audio.addOnCommunicationDeviceChangedListener({ job -> handler.post(job) }, listener)
        return { audio.removeOnCommunicationDeviceChangedListener(listener) }
    }
}
