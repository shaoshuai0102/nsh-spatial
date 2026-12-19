package io.nsh.spatial.pico

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.longbridge.nsh.window.WindowDescriptor
import com.longbridge.nsh.window.WindowRole

internal enum class PicoWindowSurface(val hasGlassContext: Boolean = false) {
    FROSTED(hasGlassContext = true),
    TRANSLUCENT(hasGlassContext = true),
    TRANSPARENT,
}

internal class PicoWindowMaterials {
    private var isFrosted by mutableStateOf(true)

    fun setFromHost(data: Any?): Boolean {
        isFrosted = when ((data as? Map<*, *>)?.get("mode")) {
            "frosted" -> true
            "translucent" -> false
            else -> return false
        }
        return true
    }

    fun isBlurEnabled(isSuppressed: Boolean): Boolean = !isSuppressed && isFrosted

    fun surfaceFor(window: WindowDescriptor): PicoWindowSurface = when {
        window.role != WindowRole.SECONDARY || !window.frostedGlass -> PicoWindowSurface.TRANSPARENT
        isFrosted -> PicoWindowSurface.FROSTED
        else -> PicoWindowSurface.TRANSLUCENT
    }
}
