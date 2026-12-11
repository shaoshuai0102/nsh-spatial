package io.nsh.spatial.pico

import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Projection mode inside PICO OS 6 Full Space (`Stage`).
 */
enum class SpatialProjectionMode {
    /** Curved 2D IMAX theater screen with optional passthrough progressive dimming. */
    CINEMA_2D,
    /** 180° Side-by-Side stereoscopic VR dome (e.g., 4K/8K 2:1 equirectangular VR). */
    VR_180_SBS,
    /** 360° Side-by-Side stereoscopic sphere. */
    VR_360_SBS,
    /** 360° Monoscopic sphere. */
    VR_360_MONO,
}

data class StageHudAction(
    val id: String,
    val label: String,
    val active: Boolean = false,
)

/**
 * Observable controller bridging an external media engine (such as NASSAV's `Media3 ExoPlayer` +
 * 1GiB `MediaCacheStore`) or a direct URI player to PICO Spatial SDK's Full Space `Stage`
 * (`VideoComponent` + `SurfaceRenderTexture`).
 *
 * Keeps media decoding, caching, authentication tickets, and playback progress 100% owned by the
 * application while `nsh-spatial-pico` handles 3D mesh projection, stereoscopic SBS splitting,
 * recenter alignment, and ergonomic floating HUD presentation.
 */
class PicoStageVideoController {

    interface SurfaceBinder {
        /** Attaches the PICO `SurfaceRenderTexture`'s Android [Surface] to the active `ExoPlayer`. */
        fun onStageSurfaceAvailable(surface: Surface, mode: SpatialProjectionMode)
        /** Detaches the [Surface] when exiting Full Space so inline/2D window playback can resume seamlessly. */
        fun onStageSurfaceDestroyed(surface: Surface?)
    }

    var isStageActive by mutableStateOf(false)
        internal set

    var projectionMode by mutableStateOf(SpatialProjectionMode.VR_180_SBS)
        internal set

    var title by mutableStateOf("")
        internal set

    var subtitleCue by mutableStateOf("")
        internal set

    var isPlaying by mutableStateOf(true)
        internal set

    var positionMs by mutableFloatStateOf(0f)
        internal set

    var durationMs by mutableFloatStateOf(0f)
        internal set

    /** Progressive passthrough dimming `0..100` (`100` = Full dark virtual theater / VR). */
    var immersionPercent by mutableIntStateOf(100)
        internal set

    /** Video aspect ratio for `CINEMA_2D` screen sizing (default 16:9). */
    var aspectRatio by mutableFloatStateOf(16f / 9f)
        internal set

    /** Incremented whenever the user triggers headset recenter or UI recenter button. */
    var recenterGeneration by mutableIntStateOf(0)
        internal set

    var hudVisible by mutableStateOf(true)
    var customActions by mutableStateOf<List<StageHudAction>>(emptyList())
        internal set

    var surfaceBinder: SurfaceBinder? = null
    var onStageLifecycleChanged: ((active: Boolean) -> Unit)? = null
    var onHudEvent: ((action: String, value: Any?) -> Unit)? = null

    private var activeSurface: Surface? = null

    internal fun notifyStageActive(active: Boolean) {
        if (isStageActive == active) return
        isStageActive = active
        onStageLifecycleChanged?.invoke(active)
    }

    fun updateFromProps(props: Map<*, *>) {
        (props["mode"] as? String)?.let { raw ->
            projectionMode = when (raw.lowercase()) {
                "vr180", "vr_180_sbs", "180_sbs" -> SpatialProjectionMode.VR_180_SBS
                "vr360", "vr_360_sbs", "360_sbs" -> SpatialProjectionMode.VR_360_SBS
                "360_mono", "vr360_mono" -> SpatialProjectionMode.VR_360_MONO
                else -> SpatialProjectionMode.CINEMA_2D
            }
        }
        (props["title"] as? String)?.let { title = it }
        (props["subtitle"] as? String)?.let { subtitleCue = it }
        (props["playing"] as? Boolean)?.let { isPlaying = it }
        (props["positionMs"] as? Number)?.let { positionMs = it.toFloat() }
        (props["durationMs"] as? Number)?.let { durationMs = it.toFloat() }
        (props["immersion"] as? Number)?.let { immersionPercent = it.toInt().coerceIn(0, 100) }
        (props["aspectRatio"] as? Number)?.toFloat()?.takeIf { it > 0.2f && it < 5f }?.let { aspectRatio = it }
    }

    internal fun attachSurface(surface: Surface) {
        activeSurface = surface
        surfaceBinder?.onStageSurfaceAvailable(surface, projectionMode)
    }

    internal fun detachSurface() {
        val prev = activeSurface
        activeSurface = null
        surfaceBinder?.onStageSurfaceDestroyed(prev)
    }

    fun triggerRecenter() {
        recenterGeneration++
    }
}
