package com.longbridge.nsh.window

/**
 * Platform SPI bridging [WindowRegistry]'s vendor-neutral window graph to concrete OS windowing
 * primitives (e.g. Android freeform multi-Activity tasks, Android XR panels, or PICO Spatial SDK
 * `WindowContainer`s).
 */
interface PlatformWindowDriver {
    fun openWindow(descriptor: WindowDescriptor)

    fun updateWindow(descriptor: WindowDescriptor) {}

    fun closeWindow(descriptor: WindowDescriptor)

    fun focusWindow(windowKey: String): Boolean = false

    fun minimizeAllPlanarWindows(): Boolean = false

    fun restoreAllPlanarWindows(): Int = 0
}
