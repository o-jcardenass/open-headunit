package com.andrerinas.openheadunit

/** Reflection helpers for private state. Plain top-level functions: no runner, no shared state. */
internal fun Class<*>.setField(target: Any?, name: String, value: Any?) {
    getDeclaredField(name).apply { isAccessible = true }.set(target, value)
}

internal fun Class<*>.getField(target: Any?, name: String): Any? =
    getDeclaredField(name).apply { isAccessible = true }.get(target)

/** Puts [component] behind the lazy `App.component` of a mocked [app]. */
internal fun installComponent(app: App, component: AppComponent) {
    App::class.java.setField(app, "component\$delegate", lazyOf(component))
}
