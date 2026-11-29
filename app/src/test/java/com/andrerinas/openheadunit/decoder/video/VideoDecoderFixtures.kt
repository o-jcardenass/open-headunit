package com.andrerinas.openheadunit.decoder.video

import android.content.Context
import android.content.SharedPreferences
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertTrue
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A real decoder over mocked preferences that answer every int with its default. [clock] null keeps
 * the decoder's own clock. [hostBoundaries] replaces thread priority and the bundled-decoder probe,
 * which a host JVM lacks. [stubPreferences] adds the stubs a test must vary.
 */
internal fun newVideoDecoder(
    clock: (() -> Long)? = null,
    hostBoundaries: Boolean = false,
    stubPreferences: (SharedPreferences) -> Unit = {},
): VideoDecoder {
    val context = mock(Context::class.java)
    val preferences = mock(SharedPreferences::class.java)
    `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(preferences)
    `when`(preferences.getInt(anyString(), anyInt())).thenAnswer { it.arguments[1] }
    stubPreferences(preferences)
    val settings = Settings(context)
    return when {
        hostBoundaries -> VideoDecoder(settings, elapsedRealtime = clock ?: { 1_000L },
            setThreadPriority = {}, bundledDecoderAvailable = { true })
        clock == null -> VideoDecoder(settings)
        else -> VideoDecoder(settings, elapsedRealtime = clock)
    }
}

/** Holds a worker inside a simulated native call that ignores interrupt, until [resume] opens. */
internal class NativePause {
    val entered = CountDownLatch(1)
    val resume = CountDownLatch(1)
    fun block() {
        entered.countDown()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (resume.count != 0L && System.nanoTime() < deadline) {
            try { resume.await(100, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        }
        check(resume.count == 0L) { "native pause was never released" }
    }
    fun await() = assertTrue("worker did not reach native pause", entered.await(3, TimeUnit.SECONDS))
}
