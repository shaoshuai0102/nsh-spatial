package io.nsh.spatial.pico

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.resource.VideoMaterial
import com.pico.spatial.core.ecs.video.DisplayMode
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectDragGestures
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.platform.LocalSpatialContainerRecenterManager
import com.pico.spatial.ui.platform.SpatialContainerRecenterListener
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val STAGE_TAG = "PicoStageScene"
private const val EYE_HEIGHT_M = 1.5f

// NASSAV dark theater palette — calibrated for PICO OS 6 dark environments (no harsh neon blocks)
private val StageGold = Color(0xFFE5A00D)
private val StageInk = Color(0xFF090A0D)
private val StageGlassBg = Color(0xEC0C0E14)
private val StageSubPanelBg = Color(0xE810131C)
private val StageChipBg = Color(0xCC1A1F2B)
private val StageChipBorder = Color(0x2AFFFFFF)
private val StageBorderTop = Color(0x36FFFFFF)
private val StageBorderBottom = Color(0x14FFFFFF)
private val StageMutedText = Color(0xFFB4BCC9)

private data class StageMeshKey(
    val mode: SpatialProjectionMode,
    val aspectHundredths: Int,
    val distanceTenths: Int,
    val scaleHundredths: Int,
    val curvatureDegInt: Int,
    val vrRadiusTenths: Int,
    val recenterGen: Int,
)

private fun dimensionModeFor(mode: SpatialProjectionMode): VideoDimensionMode = when (mode) {
    SpatialProjectionMode.CINEMA_3D_SBS,
    SpatialProjectionMode.VR_180_SBS,
    SpatialProjectionMode.VR_360_SBS -> VideoDimensionMode.SIDE_BY_SIDE
    SpatialProjectionMode.CINEMA_3D_OU,
    SpatialProjectionMode.VR_180_OU,
    SpatialProjectionMode.VR_360_OU -> VideoDimensionMode.TOP_AND_DOWN
    SpatialProjectionMode.CINEMA_2D,
    SpatialProjectionMode.VR_360_MONO -> VideoDimensionMode.MONO
}

private data class StageVideoBundle(
    val videoComponent: VideoComponent,
    val collisionComponent: CollisionComponent?,
)

private fun attachStageVideoBundle(
    entity: Entity,
    ctrl: PicoStageVideoController,
    surfaceHolder: SurfaceRenderTexture,
) {
    val bundle = buildStageVideoBundle(ctrl, surfaceHolder)
    entity.components[VideoComponent::class.java] = bundle.videoComponent
    if (!entity.components.has(InteractableComponent::class.java)) {
        runCatching { entity.components.set(InteractableComponent()) }
    }
    bundle.collisionComponent?.let { collider ->
        runCatching { entity.components.set(collider) }
    }
}

private fun buildStageVideoBundle(
    ctrl: PicoStageVideoController,
    surfaceHolder: SurfaceRenderTexture,
): StageVideoBundle {
    val mode = ctrl.projectionMode
    val mesh = when (mode) {
        SpatialProjectionMode.VR_180_SBS,
        SpatialProjectionMode.VR_180_OU -> SpatialVideoMeshes.create180Hemisphere(
            radiusMeters = ctrl.vrDomeRadiusMeters,
        )
        SpatialProjectionMode.VR_360_SBS,
        SpatialProjectionMode.VR_360_OU,
        SpatialProjectionMode.VR_360_MONO -> SpatialVideoMeshes.create360Sphere(
            radiusMeters = ctrl.vrDomeRadiusMeters,
        )
        SpatialProjectionMode.CINEMA_2D,
        SpatialProjectionMode.CINEMA_3D_SBS,
        SpatialProjectionMode.CINEMA_3D_OU -> {
            val safeAspect = ctrl.aspectRatio.coerceIn(0.45f, 3.2f)
            // Flagship IMAX default: 5.0m base width × 1.15x = 5.75m @ 3.2m (~84° panoramic FOV for 16:9),
            // clamped vertically so portrait videos stay comfortably inside vertical FOV above the floor.
            val baseWidth = 5.0f * ctrl.screenScale
            var widthM = baseWidth
            var heightM = widthM / safeAspect
            val maxHeight = 2.95f * ctrl.screenScale
            if (heightM > maxHeight) {
                heightM = maxHeight
                widthM = heightM * safeAspect
            }
            val arcRad = (ctrl.screenCurvatureDeg * (PI / 180.0)).toFloat()
            SpatialVideoMeshes.createCurvedCinemaScreen(
                widthMeters = widthM,
                heightMeters = heightM,
                distanceMeters = ctrl.screenDistanceMeters,
                arcRadians = arcRad,
            )
        }
    }

    val collision = runCatching {
        CollisionComponent(
            collisionShape = listOf(ShapeResource.createStaticMesh(mesh)),
            physicsMaterial = PhysicsMaterialResource(),
        )
    }.onFailure { e ->
        Log.w(STAGE_TAG, "Stage video static-mesh collider skipped: ${e.message}")
    }.getOrNull()

    val dimMode = dimensionModeFor(mode)
    val videoMaterial = VideoMaterial(
        BlendingMode.OPAQUE,
        dimMode,
        MaterialCullingMode.NONE,
        Color4.BLACK,
    )
    if (surfaceHolder.valid) {
        videoMaterial.bindSurfaceRenderTexture(surfaceHolder)
    }
    val vc = VideoComponent(mesh, videoMaterial).apply {
        applyLiveOpticsToComponent(this, mode, ctrl.forceMono2D, ctrl.stereoDisparity)
    }
    return StageVideoBundle(videoComponent = vc, collisionComponent = collision)
}

private fun applyLiveOpticsToComponent(
    vc: VideoComponent,
    mode: SpatialProjectionMode,
    forceMono2D: Boolean,
    stereoDisparity: Float,
) {
    if (mode.isStereoSource) {
        vc.setDisplayMode(if (forceMono2D) DisplayMode.MONO else DisplayMode.STEREO)
        if (!forceMono2D) {
            vc.setStereoDisparity(stereoDisparity.coerceIn(-40f, 40f))
        }
    } else {
        vc.setDisplayMode(DisplayMode.NONE)
    }
}

/**
 * Full Space `Stage` scene rendering the 3D optical video mesh, dimmable dark virtual cinema dome,
 * subtle floor reference, and an ergonomic two-tier floating dark-glass HUD.
 *
 * Crucially minimizes all open 2D `WindowContainer`s **from inside the live Stage** (with short
 * retries), eliminating the PICO OS 6 race condition where calling `minimizeWindowContainer`
 * immediately after `openStage()` threw `"There is no stage open"` and left 2D windows floating in
 * front of the theater screen.
 */
@Composable
internal fun ImmersiveVideoStageScene(runtime: PicoSpatialRuntime) {
    val ctrl = runtime.stageController
    val recenterMgr = LocalSpatialContainerRecenterManager.current

    // Single stable Entities + SurfaceRenderTexture for the entire Stage lifetime so adjusting
    // optics, distance, curvature, or projection mode NEVER drops the bound ExoPlayer Surface.
    val videoEntity = remember { Entity() }
    val theaterDomeEntity = remember { Entity() }
    val theaterFloorEntity = remember { Entity() }
    val hudEntity = remember { Entity() }
    val surfaceHolder = remember { SurfaceRenderTexture().apply { toGlobal() } }
    val appliedMeshKey = remember { arrayOf<StageMeshKey?>(null) }
    val appliedDisparity = remember { floatArrayOf(Float.NaN) }
    val appliedMono = remember { booleanArrayOf(false) }
    val appliedDimming = remember { floatArrayOf(-1f) }
    val domeMaterialHolder = remember { arrayOf<UnlitMaterial?>(null) }
    val floorMaterialHolder = remember { arrayOf<UnlitMaterial?>(null) }

    // Guarantee EVERY 2D window (Main + Secondary Detail / Explore Detail) is hidden once Stage is alive!
    LaunchedEffect(Unit) {
        var attempts = 0
        while (attempts < 24 && ctrl.isStageActive) {
            val allHidden = runtime.ensureAllWindowsMinimizedForStage()
            if (allHidden && attempts >= 2) break
            attempts++
            delay(50L)
        }
    }

    DisposableEffect(recenterMgr) {
        val listener = object : SpatialContainerRecenterListener {
            override fun onRecenter() {
                ctrl.triggerRecenter()
            }
        }
        runCatching { recenterMgr.register(listener) }
        onDispose {
            runCatching { recenterMgr.unregister(listener) }
            ctrl.detachSurface()
            runCatching { videoEntity.destroy() }
            runCatching { theaterDomeEntity.destroy() }
            runCatching { theaterFloorEntity.destroy() }
            runCatching { hudEntity.destroy() }
        }
    }

    val mode = ctrl.projectionMode
    val aspect = ctrl.aspectRatio
    val distanceM = ctrl.screenDistanceMeters
    val scale = ctrl.screenScale
    val curvatureDeg = ctrl.screenCurvatureDeg
    val vrRadiusM = ctrl.vrDomeRadiusMeters
    val yOffsetM = ctrl.verticalOffsetMeters
    val pitchDeg = ctrl.pitchDegrees
    val disparity = ctrl.stereoDisparity
    val forceMono = ctrl.forceMono2D
    val dimming = ctrl.theaterDimming
    val showFloor = ctrl.showTheaterFloor
    val recenterGen = ctrl.recenterGeneration

    val currentMeshKey = StageMeshKey(
        mode = mode,
        aspectHundredths = (aspect * 100f).roundToInt(),
        distanceTenths = (distanceM * 10f).roundToInt(),
        scaleHundredths = (scale * 100f).roundToInt(),
        curvatureDegInt = curvatureDeg.roundToInt(),
        vrRadiusTenths = (vrRadiusM * 10f).roundToInt(),
        recenterGen = recenterGen,
    )

    val stageContext = LocalContext.current
    val stageDensity = LocalDensity.current.density

    // Fixed generous transparent canvas so expanding/collapsing the optics drawer never recreates
    // the ECS AttachmentPanel or causes visual jumps; the main bar stays anchored at the bottom.
    val hudAttachment = attachmentPanelComponent(size = panelSize(920.dp, 540.dp)) {
        StageFloatingHud(
            controller = ctrl,
            onExitStage = { runtime.closeImmersiveStage() },
        )
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(videoEntity, stageDensity) {
                var totalDxDp = 0f
                var totalDyDp = 0f
                detectDragGestures(
                    onDragStart = {
                        totalDxDp = 0f
                        totalDyDp = 0f
                        ctrl.beginScreenSeekDrag()
                    },
                    onDragEnd = {
                        ctrl.endScreenSeekDrag(cancelled = false)
                    },
                    onDragCancel = {
                        ctrl.endScreenSeekDrag(cancelled = true)
                    },
                    context = stageContext,
                    targetedToEntity = TargetEntity.hit(videoEntity),
                ) { change, dragAmount ->
                    change.consume()
                    val safeDensity = stageDensity.coerceAtLeast(1f)
                    totalDxDp += dragAmount.x / safeDensity
                    totalDyDp += dragAmount.y / safeDensity
                    ctrl.updateScreenSeekDrag(totalDxDp, totalDyDp)
                }
            },
        update = { _, _ ->
            // 1. Rebuild mesh only when geometry/mode changes (keeps SurfaceRenderTexture bound!)
            if (appliedMeshKey[0] != currentMeshKey) {
                appliedMeshKey[0] = currentMeshKey
                attachStageVideoBundle(videoEntity, ctrl, surfaceHolder)
                appliedDisparity[0] = disparity
                appliedMono[0] = forceMono
            } else if (appliedDisparity[0] != disparity || appliedMono[0] != forceMono) {
                // Fast-path: update IPD stereo disparity & 2D/3D mode in-place with ZERO mesh rebuild!
                appliedDisparity[0] = disparity
                appliedMono[0] = forceMono
                videoEntity.components[VideoComponent::class.java]?.let { vc ->
                    applyLiveOpticsToComponent(vc, mode, forceMono, disparity)
                }
            }

            // 2. Real-time zero-rebuild elevation & reclining/lying pitch transform
            videoEntity.components[TransformComponent::class.java]?.apply {
                val y = EYE_HEIGHT_M + if (mode.isPanoramicDome) 0f else yOffsetM
                setPosition(Vector3(0f, y, 0f))
                setEulerAngles(EulerAngles(pitch = pitchDeg, yaw = 0f, roll = 0f))
            }

            // 3. Virtual dark theater surround dome & subtle floor horizon (cinema modes only)
            // Uses OPAQUE depth-tested materials in Full Stage so floor NEVER alpha-bleeds over the screen.
            val useTheaterEnvironment = !mode.isPanoramicDome
            val ambientLight = (1f - dimming.coerceIn(0f, 1f))
            theaterDomeEntity.enabled = useTheaterEnvironment && dimming < 0.98f
            if (useTheaterEnvironment && appliedDimming[0] != dimming) {
                appliedDimming[0] = dimming
                domeMaterialHolder[0]?.let { mat ->
                    val r = 0.008f + ambientLight * 0.068f
                    val g = 0.010f + ambientLight * 0.078f
                    val b = 0.016f + ambientLight * 0.115f
                    mat.setBaseColor(Color4(r, g, b, 1.0f))
                }
            }
            val useFloor = useTheaterEnvironment && showFloor && pitchDeg < 35f
            theaterFloorEntity.enabled = useFloor
            floorMaterialHolder[0]?.let { mat ->
                val fr = 0.018f + ambientLight * 0.045f
                val fg = 0.022f + ambientLight * 0.052f
                val fb = 0.032f + ambientLight * 0.074f
                mat.setBaseColor(Color4(fr, fg, fb, 1.0f))
            }

            // 4. Keep HUD ergonomically positioned below viewer gaze (follows reclining pitch!)
            hudEntity.components[TransformComponent::class.java]?.apply {
                val hudDist = 1.48f
                val hudPitchRad = ((pitchDeg - 14f) * PI / 180.0).toFloat()
                val hudY = EYE_HEIGHT_M + hudDist * sin(hudPitchRad)
                val hudZ = -hudDist * cos(hudPitchRad)
                setPosition(Vector3(0f, hudY.coerceIn(0.84f, 2.40f), hudZ.coerceAtMost(-0.62f)))
                setEulerAngles(EulerAngles(pitch = (pitchDeg + 12f).coerceIn(-10f, 62f), yaw = 0f, roll = 0f))
            }
        },
        initial = { content, _ ->
            if (surfaceHolder.valid) {
                surfaceHolder.acquireSurface()?.let { surface ->
                    ctrl.attachSurface(surface)
                }
            }

            // Virtual theater ambient dome (behind screen at r = 16m, depth-tested opaque)
            runCatching {
                val ambientLight = (1f - dimming.coerceIn(0f, 1f))
                val domeMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                    setCullingMode(MaterialCullingMode.NONE)
                    setDepthWrite(true)
                    setBaseColor(
                        Color4(
                            0.008f + ambientLight * 0.068f,
                            0.010f + ambientLight * 0.078f,
                            0.016f + ambientLight * 0.115f,
                            1.0f,
                        )
                    )
                }
                domeMaterialHolder[0] = domeMat
                appliedDimming[0] = dimming
                theaterDomeEntity.components[TransformComponent::class.java] = TransformComponent().apply {
                    setPosition(Vector3(0f, EYE_HEIGHT_M, 0f))
                }
                val domeModel = ModelComponent(SpatialVideoMeshes.createTheaterDome(16.0f), domeMat)
                theaterDomeEntity.components[ModelComponent::class.java] = domeModel
                theaterDomeEntity.enabled = !mode.isPanoramicDome && dimming < 0.98f
                content.addEntity(theaterDomeEntity)

                // Subtle cinema floor disc cleanly below the screen bottom (y = -2.25m, opaque depth-tested)
                val floorMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                    setCullingMode(MaterialCullingMode.NONE)
                    setDepthWrite(true)
                    setBaseColor(
                        Color4(
                            0.018f + ambientLight * 0.045f,
                            0.022f + ambientLight * 0.052f,
                            0.032f + ambientLight * 0.074f,
                            1.0f,
                        )
                    )
                }
                floorMaterialHolder[0] = floorMat
                theaterFloorEntity.components[TransformComponent::class.java] = TransformComponent().apply {
                    setPosition(Vector3(0f, EYE_HEIGHT_M, 0f))
                }
                val floorModel = ModelComponent(SpatialVideoMeshes.createTheaterFloor(12.0f, -2.25f), floorMat)
                theaterFloorEntity.components[ModelComponent::class.java] = floorModel
                theaterFloorEntity.enabled = !mode.isPanoramicDome && showFloor && pitchDeg < 35f
                content.addEntity(theaterFloorEntity)
            }.onFailure { e ->
                Log.w(STAGE_TAG, "Virtual theater dome initialization skipped: ${e.message}")
            }

            // Primary optical video entity (interactive for gaze-pinch horizontal seek drag)
            appliedMeshKey[0] = currentMeshKey
            appliedDisparity[0] = disparity
            appliedMono[0] = forceMono
            videoEntity.components[TransformComponent::class.java] = TransformComponent().apply {
                val y = EYE_HEIGHT_M + if (mode.isPanoramicDome) 0f else yOffsetM
                setPosition(Vector3(0f, y, 0f))
                setEulerAngles(EulerAngles(pitch = pitchDeg, yaw = 0f, roll = 0f))
            }
            attachStageVideoBundle(videoEntity, ctrl, surfaceHolder)
            content.addEntity(videoEntity)

            // Floating HUD panel entity
            hudEntity.components[TransformComponent::class.java] = TransformComponent().apply {
                setPosition(Vector3(0f, 0.96f, -1.62f))
                setEulerAngles(EulerAngles(pitch = 12f, yaw = 0f, roll = 0f))
            }
            hudEntity.components.set(hudAttachment)
            content.addEntity(hudEntity)
        },
    )
}

@Composable
private fun StageFloatingHud(
    controller: PicoStageVideoController,
    onExitStage: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        // Gaze-pinch screen drag seek preview pill (shown even when main transport HUD is hidden)
        if (controller.isScreenSeeking && controller.durationMs > 0f) {
            StageSeekPreviewBadge(controller = controller)
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Stereo-comfortable subtitle cue (soft obsidian backdrop, zero harsh color blocks)
        if (controller.subtitleCue.isNotBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xD8080A0F))
                    .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Text(
                    text = controller.subtitleCue,
                    color = Color(0xFFF6F7FA),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Hidden mode: ultra-quiet low-luminance pill compliant with PICO dark-environment guidelines
        if (!controller.hudVisible) {
            val hiddenPill = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .picoRoundedHoverEffect(shape = hiddenPill, hoverScale = 1.06f)
                    .background(Color(0xB80C0E14), hiddenPill)
                    .border(1.dp, Color(0x28FFFFFF), hiddenPill)
                    .clickable { controller.hudVisible = true }
                    .padding(horizontal = 22.dp, vertical = 9.dp),
            ) {
                Text("轻触显示影院播控", color = Color(0xFFD0D6E0), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            return@Column
        }

        // Expandable Spatial Optics & Theater Ergonomics Drawer (above main dock)
        if (controller.opticsDrawerOpen) {
            StageOpticsDrawer(controller = controller)
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Primary Cinema Transport Dock
        val dockShape = RoundedCornerShape(24.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(dockShape)
                .background(StageGlassBg)
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(listOf(StageBorderTop, StageBorderBottom)),
                    shape = dockShape,
                )
                .padding(horizontal = 22.dp, vertical = 14.dp),
        ) {
            // Row 1: Title + Optics Status Pill + Primary Mode/Optics/Hide/Exit Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = controller.title.ifBlank { controller.projectionMode.displayName },
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val statusSummary = buildString {
                        append(controller.projectionMode.shortLabel)
                        if (controller.projectionMode.isStereoSource) {
                            if (controller.forceMono2D) {
                                append(" · 单眼 2D")
                            } else {
                                append(String.format(Locale.US, " · 瞳距 %+.1f", controller.stereoDisparity))
                            }
                            append(String.format(Locale.US, " · 穹顶 %.1fm", controller.vrDomeRadiusMeters))
                        } else {
                            append(String.format(Locale.US, " · %.1fm", controller.screenDistanceMeters))
                            append(String.format(Locale.US, " · %.0f%% 巨幕", controller.screenScale * 100f))
                            append(" · 暗场 ${(controller.theaterDimming * 100f).roundToInt()}%")
                        }
                        if (controller.pitchDegrees > 5f) {
                            append(" · 仰角 ${controller.pitchDegrees.roundToInt()}°")
                        }
                    }
                    Text(
                        text = statusSummary,
                        color = StageMutedText,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StagePillButton(
                        label = if (controller.opticsDrawerOpen) "收起调节" else "影院与瞳距",
                        active = controller.opticsDrawerOpen,
                        onClick = { controller.opticsDrawerOpen = !controller.opticsDrawerOpen },
                    )
                    StagePillButton(
                        label = "隐藏",
                        active = false,
                        onClick = {
                            controller.opticsDrawerOpen = false
                            controller.hudVisible = false
                        },
                    )
                    StagePillButton(
                        label = "退出影院",
                        active = false,
                        emphasized = true,
                        onClick = onExitStage,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Row 2: Progress Slider + Monospace Timecode (`mm:ss / mm:ss`)
            val duration = controller.durationMs.coerceAtLeast(1f)
            val shownPositionMs = controller.displayedPositionMs
            val progress = (shownPositionMs / duration).coerceIn(0f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = formatTimecode(shownPositionMs.toLong()),
                    color = if (controller.isScreenSeeking) StageGold else Color(0xFFE5E9F0),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                )
                Slider(
                    value = progress,
                    onValueChange = { frac ->
                        val seekMs = (frac * duration).toLong()
                        controller.positionMs = seekMs.toFloat()
                        controller.onHudEvent?.invoke("seekMs", seekMs)
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatTimecode(controller.durationMs.toLong()),
                    color = StageMutedText,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Row 3: Ergonomic Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StagePillButton(label = "上一部", onClick = { controller.onHudEvent?.invoke("prevVideo", null) })
                    StagePillButton(label = "−10s", onClick = { controller.onHudEvent?.invoke("skipMs", -10_000) })
                    StagePillButton(
                        label = if (controller.isPlaying) "暂停播放" else "继续播放",
                        active = true,
                        onClick = {
                            val next = !controller.isPlaying
                            controller.isPlaying = next
                            controller.onHudEvent?.invoke(if (next) "play" else "pause", null)
                        },
                    )
                    StagePillButton(label = "+30s", onClick = { controller.onHudEvent?.invoke("skipMs", 30_000) })
                    StagePillButton(label = "下一部", onClick = { controller.onHudEvent?.invoke("nextVideo", null) })
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (controller.projectionMode.isStereoSource) {
                        StagePillButton(
                            label = if (controller.forceMono2D) "切回 3D" else "护眼 2D",
                            active = controller.forceMono2D,
                            onClick = { controller.updateForceMono2D(!controller.forceMono2D) },
                        )
                    }
                    StagePillButton(
                        label = "回正视角",
                        onClick = { controller.triggerRecenter() },
                    )
                }
            }
        }
    }
}

@Composable
private fun StageSeekPreviewBadge(controller: PicoStageVideoController) {
    val badgeShape = RoundedCornerShape(18.dp)
    val deltaMs = controller.screenSeekDeltaMs
    val arrow = if (deltaMs < 0L) "«" else "»"
    val previewMs = controller.screenSeekPreviewMs.coerceAtLeast(0f)
    val duration = controller.durationMs.coerceAtLeast(1f)
    val fraction = (previewMs / duration).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .width(340.dp)
            .clip(badgeShape)
            .background(Color(0xEE0B0E15))
            .border(1.dp, Color(0x66E5A00D), badgeShape)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$arrow ${formatTimecode(previewMs.toLong())} / ${formatTimecode(duration.toLong())}",
                color = Color(0xFFF6F7FA),
                fontSize = 17.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = formatSignedSeekDelta(deltaMs),
                color = StageGold,
                fontSize = 15.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x2EFFFFFF)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(StageGold),
            )
        }
    }
}

@Composable
private fun StageOpticsDrawer(controller: PicoStageVideoController) {
    val drawerShape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(drawerShape)
            .background(StageSubPanelBg)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(StageBorderTop, StageBorderBottom)),
                shape = drawerShape,
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Section 1: Projection Format Selector Row (scrollable pills)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("投影与立体格式", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StageMiniButton(label = "坐姿 0°", active = controller.pitchDegrees < 8f) {
                    controller.applyPosturePreset(0f, 0.05f)
                }
                StageMiniButton(label = "半躺 24°", active = controller.pitchDegrees in 18f..34f) {
                    controller.applyPosturePreset(24f, 0.25f)
                }
                StageMiniButton(label = "平躺 54°", active = controller.pitchDegrees >= 44f) {
                    controller.applyPosturePreset(54f, 0.45f)
                }
                StageMiniButton(label = "恢复默认", active = false) {
                    controller.resetOptics()
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (mode in SpatialProjectionMode.entries) {
                val selected = controller.projectionMode == mode
                StageMiniButton(
                    label = mode.shortLabel,
                    active = selected,
                    onClick = {
                        controller.projectionMode = mode
                        controller.onHudEvent?.invoke("modeChange", mode.name)
                    },
                )
            }
        }

        // Section 2: Native Optical Sliders (2-column balanced layout for zero clutter)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Left Column: IPD / Stereo Disparity + Distance / Dome Scale
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (controller.projectionMode.isStereoSource) {
                    OpticsSliderRow(
                        label = "瞳距视差 (IPD)",
                        valueText = String.format(Locale.US, "%+.1f", controller.stereoDisparity),
                        value = controller.stereoDisparity,
                        range = -20f..20f,
                        onStepDown = { controller.updateStereoDisparity(controller.stereoDisparity - 0.5f) },
                        onStepUp = { controller.updateStereoDisparity(controller.stereoDisparity + 0.5f) },
                        onValueChange = { controller.updateStereoDisparity(it) },
                    )
                    if (controller.projectionMode.isPanoramicDome) {
                        OpticsSliderRow(
                            label = "VR 穹顶远近",
                            valueText = String.format(Locale.US, "%.1f m", controller.vrDomeRadiusMeters),
                            value = controller.vrDomeRadiusMeters,
                            range = 3.5f..12.0f,
                            onStepDown = { controller.updateVrDomeRadius(controller.vrDomeRadiusMeters - 0.5f) },
                            onStepUp = { controller.updateVrDomeRadius(controller.vrDomeRadiusMeters + 0.5f) },
                            onValueChange = { controller.updateVrDomeRadius(it) },
                        )
                    } else {
                        OpticsSliderRow(
                            label = "银幕远近",
                            valueText = String.format(Locale.US, "%.1f m", controller.screenDistanceMeters),
                            value = controller.screenDistanceMeters,
                            range = 1.6f..6.5f,
                            onStepDown = { controller.updateScreenDistance(controller.screenDistanceMeters - 0.3f) },
                            onStepUp = { controller.updateScreenDistance(controller.screenDistanceMeters + 0.3f) },
                            onValueChange = { controller.updateScreenDistance(it) },
                        )
                    }
                } else {
                    OpticsSliderRow(
                        label = "银幕远近",
                        valueText = String.format(Locale.US, "%.1f m", controller.screenDistanceMeters),
                        value = controller.screenDistanceMeters,
                        range = 1.6f..6.5f,
                        onStepDown = { controller.updateScreenDistance(controller.screenDistanceMeters - 0.3f) },
                        onStepUp = { controller.updateScreenDistance(controller.screenDistanceMeters + 0.3f) },
                        onValueChange = { controller.updateScreenDistance(it) },
                    )
                    OpticsSliderRow(
                        label = "巨幕大小",
                        valueText = "${(controller.screenScale * 100f).roundToInt()}%",
                        value = controller.screenScale,
                        range = 0.55f..1.75f,
                        onStepDown = { controller.updateScreenScale(controller.screenScale - 0.1f) },
                        onStepUp = { controller.updateScreenScale(controller.screenScale + 0.1f) },
                        onValueChange = { controller.updateScreenScale(it) },
                    )
                }
            }

            // Right Column: Curvature + Theater Dimming + Pitch
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!controller.projectionMode.isPanoramicDome) {
                    if (controller.projectionMode.isStereoSource) {
                        OpticsSliderRow(
                            label = "巨幕大小",
                            valueText = "${(controller.screenScale * 100f).roundToInt()}%",
                            value = controller.screenScale,
                            range = 0.55f..1.75f,
                            onStepDown = { controller.updateScreenScale(controller.screenScale - 0.1f) },
                            onStepUp = { controller.updateScreenScale(controller.screenScale + 0.1f) },
                            onValueChange = { controller.updateScreenScale(it) },
                        )
                    } else {
                        OpticsSliderRow(
                            label = "银幕曲率",
                            valueText = "${controller.screenCurvatureDeg.roundToInt()}°",
                            value = controller.screenCurvatureDeg,
                            range = 0f..68f,
                            onStepDown = { controller.updateScreenCurvature(controller.screenCurvatureDeg - 6f) },
                            onStepUp = { controller.updateScreenCurvature(controller.screenCurvatureDeg + 6f) },
                            onValueChange = { controller.updateScreenCurvature(it) },
                        )
                    }
                    OpticsSliderRow(
                        label = "影院暗化",
                        valueText = "${(controller.theaterDimming * 100f).roundToInt()}%",
                        value = controller.theaterDimming,
                        range = 0f..1f,
                        onStepDown = { controller.updateTheaterDimming(controller.theaterDimming - 0.1f) },
                        onStepUp = { controller.updateTheaterDimming(controller.theaterDimming + 0.1f) },
                        onValueChange = { controller.updateTheaterDimming(it) },
                    )
                } else {
                    OpticsSliderRow(
                        label = "躺看仰角",
                        valueText = "${controller.pitchDegrees.roundToInt()}°",
                        value = controller.pitchDegrees,
                        range = -20f..65f,
                        onStepDown = { controller.updatePitchDegrees(controller.pitchDegrees - 5f) },
                        onStepUp = { controller.updatePitchDegrees(controller.pitchDegrees + 5f) },
                        onValueChange = { controller.updatePitchDegrees(it) },
                    )
                    // Quick IPD presets for rapid convergence tuning
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("快捷瞳距", color = StageMutedText, fontSize = 12.sp)
                        StageMiniButton("−4", controller.stereoDisparity in -5f..-3f) { controller.updateStereoDisparity(-4f) }
                        StageMiniButton("−2", controller.stereoDisparity in -2.5f..-1.5f) { controller.updateStereoDisparity(-2f) }
                        StageMiniButton("0 归零", controller.stereoDisparity in -0.25f..0.25f) { controller.updateStereoDisparity(0f) }
                        StageMiniButton("+2", controller.stereoDisparity in 1.5f..2.5f) { controller.updateStereoDisparity(2f) }
                        StageMiniButton("+4", controller.stereoDisparity in 3f..5f) { controller.updateStereoDisparity(4f) }
                    }
                }
            }
        }

        // Section 3: Cinema Presets & Pitch/Height fine row (for Cinema modes)
        if (!controller.projectionMode.isPanoramicDome) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("银幕预设", color = StageMutedText, fontSize = 12.sp)
                    StageMiniButton("标准厅", false) { controller.applyCinemaPreset(3.8f, 0.90f, 16f) }
                    StageMiniButton("IMAX 巨幕", false) { controller.applyCinemaPreset(3.2f, 1.15f, 28f) }
                    StageMiniButton("贴脸环抱", false) { controller.applyCinemaPreset(2.4f, 1.38f, 48f) }
                    StageMiniButton("纯平面", controller.screenCurvatureDeg < 2f) { controller.updateScreenCurvature(0f) }
                    StageMiniButton(
                        label = if (controller.showTheaterFloor) "地面参考 开" else "地面参考 关",
                        active = controller.showTheaterFloor,
                    ) { controller.updateShowTheaterFloor(!controller.showTheaterFloor) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = String.format(Locale.US, "高度 %+.2fm", controller.verticalOffsetMeters),
                        color = StageMutedText,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    StageMiniButton("降", false) { controller.updateVerticalOffset(controller.verticalOffsetMeters - 0.1f) }
                    StageMiniButton("升", false) { controller.updateVerticalOffset(controller.verticalOffsetMeters + 0.1f) }
                }
            }
        }
    }
}

@Composable
private fun OpticsSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onStepDown: () -> Unit,
    onStepUp: () -> Unit,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Color(0xFFE4E8F0), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                text = valueText,
                color = StageGold,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StageStepperButton("−", onStepDown)
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                valueRange = range,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
            )
            StageStepperButton("+", onStepUp)
        }
    }
}

@Composable
private fun StageStepperButton(symbol: String, onClick: () -> Unit) {
    val pill = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .width(30.dp)
            .height(28.dp)
            .picoRoundedHoverEffect(shape = pill, hoverScale = 1.08f)
            .background(StageChipBg, pill)
            .border(1.dp, StageChipBorder, pill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StagePillButton(
    label: String,
    active: Boolean = false,
    emphasized: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        active -> StageGold
        emphasized -> Color(0xCC2C231A)
        else -> StageChipBg
    }
    val borderColor = when {
        active -> Color(0x66FFE2A0)
        emphasized -> Color(0x66E5A00D)
        else -> StageChipBorder
    }
    val fg = when {
        active -> StageInk
        emphasized -> Color(0xFFF6D07A)
        else -> Color(0xFFF2F5FA)
    }
    val pill = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .picoRoundedHoverEffect(shape = pill, hoverScale = 1.06f)
            .background(bg, pill)
            .border(1.dp, borderColor, pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 13.sp,
            fontWeight = if (active || emphasized) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun StageMiniButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (active) StageGold else StageChipBg
    val fg = if (active) StageInk else Color(0xFFDCE2EC)
    val pill = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .picoRoundedHoverEffect(shape = pill, hoverScale = 1.06f)
            .background(bg, pill)
            .border(1.dp, if (active) Color(0x55FFE2A0) else StageChipBorder, pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

private fun formatTimecode(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}
