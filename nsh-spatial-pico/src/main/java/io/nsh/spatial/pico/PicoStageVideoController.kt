package io.nsh.spatial.pico

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

/**
 * Projection mode inside PICO OS 6 Full Space (`Stage`).
 */
enum class SpatialProjectionMode(
    val shortLabel: String,
    val displayName: String,
    val isStereoSource: Boolean,
    val isPanoramicDome: Boolean,
) {
    /** Curved or flat 2D IMAX cinema screen inside a dimmable dark virtual theater. */
    CINEMA_2D("2D 巨幕", "IMAX 巨幕影院", isStereoSource = false, isPanoramicDome = false),
    /** Planar/curved Side-by-Side 3D cinema movie. */
    CINEMA_3D_SBS("平面 左右3D", "巨幕 3D (SBS)", isStereoSource = true, isPanoramicDome = false),
    /** Planar/curved Top-Bottom (Over-Under) 3D cinema movie. */
    CINEMA_3D_OU("平面 上下3D", "巨幕 3D (OU)", isStereoSource = true, isPanoramicDome = false),
    /** 180° Side-by-Side stereoscopic VR dome (e.g., 4K/8K 2:1 equirectangular VR). */
    VR_180_SBS("180° 左右3D", "180° 3D VR (SBS)", isStereoSource = true, isPanoramicDome = true),
    /** 180° Top-Bottom stereoscopic VR dome. */
    VR_180_OU("180° 上下3D", "180° 3D VR (OU)", isStereoSource = true, isPanoramicDome = true),
    /** 360° Side-by-Side stereoscopic sphere. */
    VR_360_SBS("360° 左右3D", "360° 3D VR (SBS)", isStereoSource = true, isPanoramicDome = true),
    /** 360° Top-Bottom stereoscopic sphere. */
    VR_360_OU("360° 上下3D", "360° 3D VR (OU)", isStereoSource = true, isPanoramicDome = true),
    /** 360° Monoscopic panoramic sphere. */
    VR_360_MONO("360° 全景", "360° 全景视频", isStereoSource = false, isPanoramicDome = true);

    companion object {
        fun fromWire(raw: String?): SpatialProjectionMode = when (raw?.trim()?.lowercase()) {
            "cinema_3d_sbs", "3d_sbs", "planar_sbs" -> CINEMA_3D_SBS
            "cinema_3d_ou", "3d_ou", "planar_ou" -> CINEMA_3D_OU
            "vr180", "vr_180_sbs", "180_sbs" -> VR_180_SBS
            "vr_180_ou", "180_ou" -> VR_180_OU
            "vr360", "vr_360_sbs", "360_sbs" -> VR_360_SBS
            "vr_360_ou", "360_ou" -> VR_360_OU
            "360_mono", "vr360_mono", "vr_360_mono" -> VR_360_MONO
            else -> CINEMA_2D
        }
    }
}

data class StageHudAction(
    val id: String,
    val label: String,
    val active: Boolean = false,
)

internal enum class StageScreenDragIntent {
    PENDING,
    SEEK,
    IGNORE,
}

internal const val STAGE_SEEK_TOUCH_SLOP_DP = 8f
internal const val STAGE_SEEK_GESTURE_SPAN_DP = 440f
internal const val STAGE_PENDING_SEEK_GUARD_MS = 900L
internal const val STAGE_PENDING_SEEK_SETTLE_TOLERANCE_MS = 1_500f

/**
 * Duration-adaptive horizontal seek window for gesture scrubbing:
 * - `< 10 min`: 60s full-span sweep
 * - `10..30 min`: 3 min sweep
 * - `30..120 min`: 6 min sweep
 * - `>= 120 min`: 10 min sweep
 */
internal fun stageTouchSeekWindowMs(durationMs: Float): Float {
    if (!durationMs.isFinite() || durationMs <= 0f) return 180_000f
    if (durationMs < 600_000f) return 60_000f
    if (durationMs < 1_800_000f) return 180_000f
    if (durationMs < 7_200_000f) return 360_000f
    return 600_000f
}

internal fun stageDragAfterSlop(
    horizontalDp: Float,
    verticalDp: Float,
    slopDp: Float = STAGE_SEEK_TOUCH_SLOP_DP,
): Pair<Float, Float> {
    val distance = hypot(horizontalDp, verticalDp)
    val scale = if (distance > slopDp) (distance - slopDp) / distance else 0f
    return (horizontalDp * scale) to (verticalDp * scale)
}

internal fun computeStageSeekTargetMs(
    startPositionMs: Float,
    residualHorizontalDp: Float,
    durationMs: Float,
    spanDp: Float = STAGE_SEEK_GESTURE_SPAN_DP,
): Float {
    if (!residualHorizontalDp.isFinite() || !spanDp.isFinite() || spanDp <= 0f) {
        return startPositionMs.coerceAtLeast(0f)
    }
    val deltaMs = (residualHorizontalDp / spanDp) * stageTouchSeekWindowMs(durationMs)
    val rawTarget = (startPositionMs + deltaMs).coerceAtLeast(0f)
    return if (durationMs > 0f) rawTarget.coerceAtMost(durationMs) else rawTarget
}

internal fun formatSignedSeekDelta(deltaMs: Long): String {
    val sign = if (deltaMs < 0L) "−" else "+"
    val totalSec = abs(deltaMs) / 1000L
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%s%d:%02d:%02d", sign, hrs, mins, secs)
    } else {
        String.format(Locale.US, "%s%02d:%02d", sign, mins, secs)
    }
}

/**
 * Observable controller bridging an external media engine (such as `Media3 ExoPlayer`)
 * to PICO Spatial SDK's Full Space `Stage` (`VideoComponent` +
 * `SurfaceRenderTexture`).
 *
 * Exposes native optical ergonomics surpassing browser fullscreen:
 * - Native IPD / stereo convergence disparity (`VideoComponent.setStereoDisparity(-40..+40)`)
 * - Instant 3D ↔ monoscopic 2D comfort toggle (`DisplayMode.STEREO` / `DisplayMode.MONO`)
 * - Real-time screen distance, IMAX scale, curvature, vertical elevation, and reclining/lying pitch
 * - Virtual theater ambient dimming dome + subtle horizon floor reference
 * - Gaze-pinch horizontal screen drag seek (matching Android Phone horizontal swipe seek ergonomics)
 * - Automatic persistence of optical ergonomics across sessions via [SharedPreferences]
 */
class PicoStageVideoController(
    private val uptimeClockMs: () -> Long = { SystemClock.uptimeMillis() },
) {

    interface SurfaceBinder {
        /** Attaches the PICO `SurfaceRenderTexture`'s Android [Surface] to the active `ExoPlayer`. */
        fun onStageSurfaceAvailable(surface: Surface, mode: SpatialProjectionMode)
        /** Detaches the [Surface] when exiting Full Space so inline/2D window playback can resume seamlessly. */
        fun onStageSurfaceDestroyed(surface: Surface?)
    }

    companion object {
        private const val PREFS_NAME = "nsh_pico_stage_optics"
        private const val KEY_DISPARITY = "stereo_disparity"
        private const val KEY_FORCE_MONO = "force_mono_2d"
        private const val KEY_DISTANCE = "screen_distance_m"
        private const val KEY_SCALE = "screen_scale"
        private const val KEY_CURVATURE = "screen_curvature_deg"
        private const val KEY_Y_OFFSET = "vertical_offset_m"
        private const val KEY_PITCH = "pitch_degrees"
        private const val KEY_DIMMING = "theater_dimming"
        private const val KEY_SHOW_FLOOR = "show_theater_floor"
        private const val KEY_VR_RADIUS = "vr_dome_radius_m"

        const val DEFAULT_DISPARITY = 0f
        const val DEFAULT_DISTANCE_M = 3.2f
        const val DEFAULT_SCALE = 1.15f
        const val DEFAULT_CURVATURE_DEG = 28f
        const val DEFAULT_Y_OFFSET_M = 0.05f
        const val DEFAULT_PITCH_DEG = 0f
        const val DEFAULT_DIMMING = 0.94f
        const val DEFAULT_VR_RADIUS_M = 6.5f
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

    /** Video aspect ratio for cinema screen sizing (default 16:9). */
    var aspectRatio by mutableFloatStateOf(16f / 9f)
        internal set

    // ---- Native Spatial Optical & Theater Ergonomics ----

    /** Native PICO SDK stereo disparity (`-40.0f..+40.0f`) for IPD / 3D convergence comfort. */
    var stereoDisparity by mutableFloatStateOf(DEFAULT_DISPARITY)
        private set

    /** Forces monoscopic 2D viewing (`DisplayMode.MONO`) on 3D content when user wants eye rest. */
    var forceMono2D by mutableStateOf(false)
        private set

    /** Cinema screen viewing distance in meters (`1.6m..6.5m`). */
    var screenDistanceMeters by mutableFloatStateOf(DEFAULT_DISTANCE_M)
        private set

    /** Cinema screen size multiplier (`0.55x..1.75x`, base width `5.0m`). */
    var screenScale by mutableFloatStateOf(DEFAULT_SCALE)
        private set

    /** Cinema screen wrap curvature in degrees (`0°` flat .. `68°` deep IMAX curve). */
    var screenCurvatureDeg by mutableFloatStateOf(DEFAULT_CURVATURE_DEG)
        private set

    /** Vertical elevation offset in meters (`-0.6m..+0.8m`) relative to eye level (`1.5m`). */
    var verticalOffsetMeters by mutableFloatStateOf(DEFAULT_Y_OFFSET_M)
        private set

    /** Viewing pitch in degrees (`-20°` look down .. `+65°` reclining/lying on bed looking up). */
    var pitchDegrees by mutableFloatStateOf(DEFAULT_PITCH_DEG)
        private set

    /** Virtual dark theater dome opacity (`0.0f` passthrough .. `1.0f` pitch-black cinema). */
    var theaterDimming by mutableFloatStateOf(DEFAULT_DIMMING)
        private set

    /** Shows subtle dark theater floor horizon in cinema modes for IMAX scale reference. */
    var showTheaterFloor by mutableStateOf(true)
        private set

    /** Perceived VR dome radius in meters (`3.5m..12.0m`) for 180°/360° VR scale comfort. */
    var vrDomeRadiusMeters by mutableFloatStateOf(DEFAULT_VR_RADIUS_M)
        private set

    /** Incremented whenever the user triggers headset recenter or UI recenter button. */
    var recenterGeneration by mutableIntStateOf(0)
        internal set

    var hudVisible by mutableStateOf(true)
    var opticsDrawerOpen by mutableStateOf(false)
    var customActions by mutableStateOf<List<StageHudAction>>(emptyList())
        internal set

    // ---- Gaze-Pinch Horizontal Screen Drag Seek State ----

    /** True while the user is actively dragging horizontally across the Stage video mesh to scrub. */
    var isScreenSeeking by mutableStateOf(false)
        private set

    /** Live preview target timestamp in milliseconds during an active horizontal screen drag. */
    var screenSeekPreviewMs by mutableFloatStateOf(0f)
        private set

    /** Signed offset in milliseconds relative to the position where the screen drag started. */
    var screenSeekDeltaMs by mutableLongStateOf(0L)
        private set

    /** Effective playback position to render on the Stage HUD timeline (live preview while dragging). */
    val displayedPositionMs: Float
        get() = if (isScreenSeeking) screenSeekPreviewMs else positionMs

    private var screenDragActive = false
    private var screenDragIntent = StageScreenDragIntent.PENDING
    private var screenDragStartMs = 0f
    private var pendingSeekTargetMs = Float.NaN
    private var pendingSeekDeadlineMs = 0L

    var surfaceBinder: SurfaceBinder? = null
    var onStageLifecycleChanged: ((active: Boolean) -> Unit)? = null
    var onHudEvent: ((action: String, value: Any?) -> Unit)? = null

    private var activeSurface: Surface? = null
    private var prefs: SharedPreferences? = null

    internal fun attachPreferences(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        stereoDisparity = sp.getFloat(KEY_DISPARITY, DEFAULT_DISPARITY).coerceIn(-40f, 40f)
        forceMono2D = sp.getBoolean(KEY_FORCE_MONO, false)
        screenDistanceMeters = sp.getFloat(KEY_DISTANCE, DEFAULT_DISTANCE_M).coerceIn(1.6f, 6.5f)
        screenScale = sp.getFloat(KEY_SCALE, DEFAULT_SCALE).coerceIn(0.55f, 1.75f)
        screenCurvatureDeg = sp.getFloat(KEY_CURVATURE, DEFAULT_CURVATURE_DEG).coerceIn(0f, 68f)
        verticalOffsetMeters = sp.getFloat(KEY_Y_OFFSET, DEFAULT_Y_OFFSET_M).coerceIn(-0.6f, 0.8f)
        pitchDegrees = sp.getFloat(KEY_PITCH, DEFAULT_PITCH_DEG).coerceIn(-20f, 65f)
        theaterDimming = sp.getFloat(KEY_DIMMING, DEFAULT_DIMMING).coerceIn(0f, 1f)
        showTheaterFloor = sp.getBoolean(KEY_SHOW_FLOOR, true)
        vrDomeRadiusMeters = sp.getFloat(KEY_VR_RADIUS, DEFAULT_VR_RADIUS_M).coerceIn(3.5f, 12.0f)
    }

    private fun savePrefs() {
        val sp = prefs ?: return
        sp.edit()
            .putFloat(KEY_DISPARITY, stereoDisparity)
            .putBoolean(KEY_FORCE_MONO, forceMono2D)
            .putFloat(KEY_DISTANCE, screenDistanceMeters)
            .putFloat(KEY_SCALE, screenScale)
            .putFloat(KEY_CURVATURE, screenCurvatureDeg)
            .putFloat(KEY_Y_OFFSET, verticalOffsetMeters)
            .putFloat(KEY_PITCH, pitchDegrees)
            .putFloat(KEY_DIMMING, theaterDimming)
            .putBoolean(KEY_SHOW_FLOOR, showTheaterFloor)
            .putFloat(KEY_VR_RADIUS, vrDomeRadiusMeters)
            .apply()
    }

    fun updateStereoDisparity(value: Float) {
        stereoDisparity = value.coerceIn(-40f, 40f)
        savePrefs()
    }

    fun updateForceMono2D(mono: Boolean) {
        forceMono2D = mono
        savePrefs()
    }

    fun updateScreenDistance(meters: Float) {
        screenDistanceMeters = meters.coerceIn(1.6f, 6.5f)
        savePrefs()
    }

    fun updateScreenScale(scale: Float) {
        screenScale = scale.coerceIn(0.55f, 1.75f)
        savePrefs()
    }

    fun updateScreenCurvature(degrees: Float) {
        screenCurvatureDeg = degrees.coerceIn(0f, 68f)
        savePrefs()
    }

    fun updateVerticalOffset(meters: Float) {
        verticalOffsetMeters = meters.coerceIn(-0.6f, 0.8f)
        savePrefs()
    }

    fun updatePitchDegrees(degrees: Float) {
        pitchDegrees = degrees.coerceIn(-20f, 65f)
        savePrefs()
    }

    fun updateTheaterDimming(dimming: Float) {
        theaterDimming = dimming.coerceIn(0f, 1f)
        savePrefs()
    }

    fun updateShowTheaterFloor(show: Boolean) {
        showTheaterFloor = show
        savePrefs()
    }

    fun updateVrDomeRadius(meters: Float) {
        vrDomeRadiusMeters = meters.coerceIn(3.5f, 12.0f)
        savePrefs()
    }

    fun applyCinemaPreset(distanceM: Float, scale: Float, curvatureDeg: Float) {
        screenDistanceMeters = distanceM.coerceIn(1.6f, 6.5f)
        screenScale = scale.coerceIn(0.55f, 1.75f)
        screenCurvatureDeg = curvatureDeg.coerceIn(0f, 68f)
        savePrefs()
    }

    fun applyPosturePreset(pitchDeg: Float, yOffsetM: Float) {
        pitchDegrees = pitchDeg.coerceIn(-20f, 65f)
        verticalOffsetMeters = yOffsetM.coerceIn(-0.6f, 0.8f)
        savePrefs()
    }

    fun resetOptics() {
        stereoDisparity = DEFAULT_DISPARITY
        forceMono2D = false
        screenDistanceMeters = DEFAULT_DISTANCE_M
        screenScale = DEFAULT_SCALE
        screenCurvatureDeg = DEFAULT_CURVATURE_DEG
        verticalOffsetMeters = DEFAULT_Y_OFFSET_M
        pitchDegrees = DEFAULT_PITCH_DEG
        theaterDimming = DEFAULT_DIMMING
        showTheaterFloor = true
        vrDomeRadiusMeters = DEFAULT_VR_RADIUS_M
        savePrefs()
    }

    fun notifyStageActive(active: Boolean) {
        if (isStageActive == active) return
        isStageActive = active
        if (!active) {
            opticsDrawerOpen = false
            resetScreenSeekState()
            clearPendingSeekGuard()
        }
        onStageLifecycleChanged?.invoke(active)
    }

    /** Starts a gaze-pinch / ray drag session targeting the 3D Stage video screen or VR hemisphere. */
    fun beginScreenSeekDrag() {
        if (durationMs <= 0f) {
            resetScreenSeekState()
            return
        }
        screenDragActive = true
        screenDragIntent = StageScreenDragIntent.PENDING
        screenDragStartMs = displayedPositionMs.coerceIn(0f, durationMs)
        screenSeekPreviewMs = screenDragStartMs
        screenSeekDeltaMs = 0L
        isScreenSeeking = false
    }

    /**
     * Updates an active screen drag with cumulative displacement `(totalDxDp, totalDyDp)` in `dp`.
     * Locks immediately to `SEEK` (horizontal dominant) or `IGNORE` (vertical dominant) once total
     * displacement exceeds the 8dp touch slop, matching Android Phone swipe-seek arbitration.
     */
    fun updateScreenSeekDrag(
        totalDxDp: Float,
        totalDyDp: Float,
        spanDp: Float = STAGE_SEEK_GESTURE_SPAN_DP,
    ): Boolean {
        if (!screenDragActive || durationMs <= 0f) return false
        val (residualX, residualY) = stageDragAfterSlop(totalDxDp, totalDyDp)
        if (screenDragIntent == StageScreenDragIntent.PENDING) {
            val absX = abs(residualX)
            val absY = abs(residualY)
            if (absX == 0f && absY == 0f) return false
            screenDragIntent = if (absX > absY) {
                StageScreenDragIntent.SEEK
            } else {
                StageScreenDragIntent.IGNORE
            }
        }
        if (screenDragIntent != StageScreenDragIntent.SEEK) return false

        val target = computeStageSeekTargetMs(
            startPositionMs = screenDragStartMs,
            residualHorizontalDp = residualX,
            durationMs = durationMs,
            spanDp = spanDp,
        )
        isScreenSeeking = true
        screenSeekPreviewMs = target
        screenSeekDeltaMs = target.roundToLong() - screenDragStartMs.roundToLong()
        return true
    }

    /**
     * Finishes or cancels a screen drag. Matches Android Phone `PlayerGestureController` semantics:
     * once horizontal `SEEK` is locked, even a system `ACTION_CANCEL` (e.g., hand drifting near the
     * edge of headset tracking FOV) commits the user's previewed timestamp rather than discarding it.
     */
    fun endScreenSeekDrag(cancelled: Boolean = false) {
        val shouldCommit = screenDragActive &&
            isScreenSeeking &&
            screenDragIntent == StageScreenDragIntent.SEEK &&
            durationMs > 0f
        val targetLong = screenSeekPreviewMs.roundToLong()
        val startLong = screenDragStartMs.roundToLong()
        resetScreenSeekState()
        if (shouldCommit) {
            val clamped = targetLong.coerceIn(0L, durationMs.roundToLong())
            positionMs = clamped.toFloat()
            if (clamped != startLong) {
                pendingSeekTargetMs = clamped.toFloat()
                pendingSeekDeadlineMs = uptimeClockMs() + STAGE_PENDING_SEEK_GUARD_MS
                onHudEvent?.invoke("seekMs", clamped)
            }
        } else if (cancelled) {
            clearPendingSeekGuard()
        }
    }

    private fun resetScreenSeekState() {
        screenDragActive = false
        screenDragIntent = StageScreenDragIntent.PENDING
        isScreenSeeking = false
        screenSeekDeltaMs = 0L
    }

    private fun clearPendingSeekGuard() {
        pendingSeekTargetMs = Float.NaN
        pendingSeekDeadlineMs = 0L
    }

    fun updateFromProps(props: Map<*, *>) {
        (props["mode"] as? String)?.let { raw ->
            projectionMode = SpatialProjectionMode.fromWire(raw)
        }
        (props["title"] as? String)?.let { title = it }
        (props["subtitle"] as? String)?.let { subtitleCue = it }
        (props["playing"] as? Boolean)?.let { isPlaying = it }
        (props["durationMs"] as? Number)?.let { nextDuration ->
            val d = nextDuration.toFloat()
            if (d != durationMs && d <= 0f) {
                clearPendingSeekGuard()
            }
            durationMs = d
        }
        (props["positionMs"] as? Number)?.let { rawPos ->
            val incoming = rawPos.toFloat()
            val guardTarget = pendingSeekTargetMs
            if (!guardTarget.isNaN()) {
                val now = uptimeClockMs()
                if (now >= pendingSeekDeadlineMs || abs(incoming - guardTarget) <= STAGE_PENDING_SEEK_SETTLE_TOLERANCE_MS) {
                    clearPendingSeekGuard()
                    positionMs = incoming
                } else {
                    positionMs = guardTarget
                }
            } else {
                positionMs = incoming
            }
        }
        (props["immersion"] as? Number)?.let { immersionPercent = it.toInt().coerceIn(0, 100) }
        (props["aspectRatio"] as? Number)?.toFloat()?.takeIf { it > 0.2f && it < 5f }?.let { aspectRatio = it }
    }

    /** Binds a live Full Space `Stage` [Surface] (e.g. from `SurfaceRenderTexture`) to [surfaceBinder]. */
    fun bindSurface(surface: Surface) {
        activeSurface = surface
        surfaceBinder?.onStageSurfaceAvailable(surface, projectionMode)
    }

    /** Unbinds the currently active `Stage` [Surface] and notifies [surfaceBinder]. */
    fun unbindSurface() {
        val prev = activeSurface
        activeSurface = null
        surfaceBinder?.onStageSurfaceDestroyed(prev)
    }

    internal fun attachSurface(surface: Surface) = bindSurface(surface)

    internal fun detachSurface() = unbindSurface()

    fun triggerRecenter() {
        recenterGeneration++
    }
}
