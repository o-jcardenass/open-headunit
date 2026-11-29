package com.andrerinas.openheadunit.connection

import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext

/** A dispatcher that drops every task, so a test scope never runs a launched job. */
internal object NeverDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
}
