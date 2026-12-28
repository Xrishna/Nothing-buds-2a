package com.cmfbuds2a.companion.popup

import android.content.Context
import android.net.Uri
import android.opengl.Matrix
import android.util.Log
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.filament.Engine
import com.google.android.filament.View
import com.google.android.filament.gltfio.FilamentInstance
import dev.romainguy.kotlin.math.Float3
import dev.romainguy.kotlin.math.Float4
import io.github.sceneview.RenderQuality
import io.github.sceneview.SceneView
import io.github.sceneview.SurfaceType
import io.github.sceneview.createEnvironment
import io.github.sceneview.environment.Environment
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.rememberEnvironmentLoader
import io.github.sceneview.rememberFillLightNode
import io.github.sceneview.rememberMainLightNode
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "CMFBuds2a_3D"
private const val MODEL_SCALE = 15.5f
private const val MODEL_CENTER_Y_M = 0.028f
private const val MODEL_CENTER_Z_M = -0.005f

enum class BudSpotlight { NONE, LEFT, RIGHT }

/**
 * Disables Filament post-processing passes that compile `separableGaussianBlur` (Bloom / SSAO /
 * SSR / screen-space refraction), which triggers SIGABRT in Filament 1.72.1 on Adreno 710 OpenGL ES
 * drivers (google/filament#9468).
 */
private fun sanitizeFilamentView(view: View, engine: Engine) {
    runCatching {
        view.setScreenSpaceRefractionEnabled(false)
        view.bloomOptions = view.bloomOptions.apply { enabled = false }
        view.screenSpaceReflectionsOptions = view.screenSpaceReflectionsOptions.apply { enabled = false }
        view.ambientOcclusionOptions = view.ambientOcclusionOptions.apply { enabled = false }
        view.blendMode = View.BlendMode.TRANSLUCENT
        view.setShadowingEnabled(false)
        if (engine.backend != Engine.Backend.VULKAN) {
            view.isPostProcessingEnabled = false
        }
    }.onFailure { err ->
        Log.w(TAG, "Failed to apply Filament view safety flags", err)
    }
}

/**
 * Loads GLB bytes from assets or a user-picked `content://` URI synchronously into a direct
 * ByteBuffer so the 3D Dark Grey CMF Buds 2a render immediately without async blank flicker.
 */
private fun loadGlbBuffer(context: Context, modelPath: String): ByteBuffer? = runCatching {
    val bytes = if (modelPath.startsWith("content://") || modelPath.startsWith("file://")) {
        context.contentResolver.openInputStream(Uri.parse(modelPath))?.use { it.readBytes() }
            ?: return null
    } else {
        context.assets.open(modelPath).use { it.readBytes() }
    }
    ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
        put(bytes)
        rewind()
    }
}.onFailure { err ->
    Log.e(TAG, "Failed reading GLB $modelPath", err)
}.getOrNull()

/**
 * Calibrates Dark Grey CMF Buds 2a linear PBR material factors for real-time dark-card viewing.
 * Blender's Cycles linear charcoal (`0.014`) reads as near-black under mobile EV exposure; lifting
 * diffuse reflectance subtly while preserving crisp matte-vs-gloss roughness contrast makes the
 * rounded case, flat stems, touch dimples, and glossy diagonal charging wells unmistakably sharp.
 */
private fun calibrateMaterials(instance: FilamentInstance, isConnected: Boolean, lidOpen: Boolean) {
    runCatching {
        instance.materialInstances.forEach { mi ->
            when (mi.name) {
                "Mat_Case_Matte" -> mi.setParameter("baseColorFactor", 0.068f, 0.074f, 0.086f, 1f)
                "Mat_Stem_Matte" -> mi.setParameter("baseColorFactor", 0.086f, 0.094f, 0.110f, 1f)
                "Mat_Deck_Satin" -> mi.setParameter("baseColorFactor", 0.052f, 0.058f, 0.068f, 1f)
                "Mat_Gloss_Black" -> mi.setParameter("baseColorFactor", 0.018f, 0.020f, 0.026f, 1f)
                "Mat_Dial_Gloss" -> mi.setParameter("baseColorFactor", 0.044f, 0.048f, 0.058f, 1f)
                "Mat_Touch_Dimple" -> mi.setParameter("baseColorFactor", 0.048f, 0.053f, 0.062f, 1f)
                "Mat_Silicone_Tip" -> mi.setParameter("baseColorFactor", 0.038f, 0.040f, 0.046f, 1f)
                "Mat_Dark_Metal" -> mi.setParameter("baseColorFactor", 0.090f, 0.098f, 0.112f, 1f)
                "Mat_Status_LED" -> {
                    if (isConnected) {
                        mi.setParameter("baseColorFactor", 0.20f, 0.88f, 0.62f, 1f)
                        runCatching { mi.setParameter("emissiveFactor", 0.20f, 1.35f, 0.85f) }
                    } else if (lidOpen) {
                        mi.setParameter("baseColorFactor", 0.90f, 0.94f, 1.0f, 1f)
                        runCatching { mi.setParameter("emissiveFactor", 0.75f, 0.82f, 0.96f) }
                    } else {
                        mi.setParameter("baseColorFactor", 0.45f, 0.48f, 0.52f, 1f)
                        runCatching { mi.setParameter("emissiveFactor", 0.15f, 0.18f, 0.22f) }
                    }
                }
            }
        }
    }.onFailure { err ->
        Log.w(TAG, "Material calibration skipped: ${err.message}")
    }
}

private data class RestRig(
    val caseBaseEntity: Int,
    val caseLidEntity: Int,
    val budLEntity: Int,
    val budREntity: Int,
    val lidRestPos: FloatArray,
    val budLRestPos: FloatArray,
    val budRRestPos: FloatArray,
    val budLRestQuat: FloatArray,
    val budRRestQuat: FloatArray,
)

private fun extractRestRig(instance: FilamentInstance): RestRig? {
    val asset = instance.asset
    val caseBase = asset.getFirstEntityByName("Case_Base")
    val caseLid = asset.getFirstEntityByName("Case_Lid")
    val budL = asset.getFirstEntityByName("Earbud_L")
    val budR = asset.getFirstEntityByName("Earbud_R")
    if (caseLid == 0 || budL == 0 || budR == 0) {
        Log.w(TAG, "Named rig nodes missing (base=$caseBase lid=$caseLid L=$budL R=$budR)")
        return null
    }
    return RestRig(
        caseBaseEntity = caseBase,
        caseLidEntity = caseLid,
        budLEntity = budL,
        budREntity = budR,
        lidRestPos = floatArrayOf(0f, 0.0123f, -0.02635f),
        budLRestPos = floatArrayOf(-0.0165f, 0.0440f, 0.0060f),
        budRRestPos = floatArrayOf(0.0165f, 0.04493f, 0.0060f),
        // Exact quaternions from cmf_buds_2a.glb (x, y, z, w)
        budLRestQuat = floatArrayOf(-0.04023f, -0.10680f, 0.08336f, 0.98996f),
        budRRestQuat = floatArrayOf(-0.04214f, 0.09995f, -0.07085f, 0.99157f),
    )
}

private fun quatMul(a: FloatArray, b: FloatArray): FloatArray = floatArrayOf(
    a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
    a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
    a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
    a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2],
)

private fun quatFromAxisAngle(ax: Float, ay: Float, az: Float, rad: Float): FloatArray {
    val half = rad * 0.5f
    val s = sin(half)
    return floatArrayOf(ax * s, ay * s, az * s, cos(half))
}

/** Builds a column-major 4x4 TRS matrix compatible with Filament TransformManager. */
private fun writeTrsMatrix(
    out: FloatArray,
    tx: Float,
    ty: Float,
    tz: Float,
    qx: Float,
    qy: Float,
    qz: Float,
    qw: Float,
    sx: Float,
    sy: Float,
    sz: Float,
) {
    val xx = qx * qx
    val yy = qy * qy
    val zz = qz * qz
    val xy = qx * qy
    val xz = qx * qz
    val yz = qy * qz
    val wx = qw * qx
    val wy = qw * qy
    val wz = qw * qz

    out[0] = (1f - 2f * (yy + zz)) * sx
    out[1] = (2f * (xy + wz)) * sx
    out[2] = (2f * (xz - wy)) * sx
    out[3] = 0f

    out[4] = (2f * (xy - wz)) * sy
    out[5] = (1f - 2f * (xx + zz)) * sy
    out[6] = (2f * (yz + wx)) * sy
    out[7] = 0f

    out[8] = (2f * (xz + wy)) * sz
    out[9] = (2f * (yz - wx)) * sz
    out[10] = (1f - 2f * (xx + yy)) * sz
    out[11] = 0f

    out[12] = tx
    out[13] = ty
    out[14] = tz
    out[15] = 1f
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/**
 * Projects a local rig point (in GLB meters) through the viewport's exact yaw/pitch/scale orbit
 * into screen pixel coordinates for rock-solid tap hit-testing on Case, Earbud L, and Earbud R.
 */
private fun projectRigPointToScreen(
    localX: Float,
    localY: Float,
    localZ: Float,
    yawDeg: Float,
    pitchDeg: Float,
    viewportW: Float,
    viewportH: Float,
): Offset {
    val wy = (localY - MODEL_CENTER_Y_M) * MODEL_SCALE
    val wz = (localZ - MODEL_CENTER_Z_M) * MODEL_SCALE
    val wx = localX * MODEL_SCALE

    val yawRad = (yawDeg * PI / 180.0).toFloat()
    val pitchRad = (pitchDeg * PI / 180.0).toFloat()
    // Rotate Y (yaw), then X (pitch)
    val rx = wx * cos(yawRad) + wz * sin(yawRad)
    val rz1 = -wx * sin(yawRad) + wz * cos(yawRad)
    val ry = wy * cos(pitchRad) - rz1 * sin(pitchRad)
    val rz = wy * sin(pitchRad) + rz1 * cos(pitchRad)

    // Simple perspective matching CameraNode at (0, 0.22, 2.30), FOV ~ 38 deg
    val camDist = 2.30f - rz
    val fovScale = 1.62f
    val px = viewportW * 0.5f + (rx / camDist.coerceAtLeast(0.6f)) * fovScale * viewportH * 0.5f
    val py = viewportH * 0.5f - ((ry - 0.04f) / camDist.coerceAtLeast(0.6f)) * fovScale * viewportH * 0.5f
    return Offset(px, py)
}

/**
 * Interactive 3D Viewport rendering the Dark Grey **CMF Buds 2a (`cmf_buds_2a.glb`)** via
 * SceneView 4.x / Google Filament **Vulkan backend** over a `TextureSurface`:
 * - **Fixed Studio Lighting & Exposure:** `f/4, 1/60, ISO 100` (4 stops brighter than SceneView default)
 *   + 3-point key/fill lights (`105,000` / `52,000` lux) + `neutral_ibl.ktx` (`42,000`) + calibrated
 *   graphite PBR albedos so Dark Grey buds and glossy black wells pop crisply on frame 1!
 * - **Always Animated & Hovering:** continuous organic float on both earbuds (even before connect!).
 * - **Full 360° Rotation:** unclamped horizontal drag orbit + `-55°..+55°` pitch with spring settle.
 * - **Tap Case/Lid:** smoothly flips the lid closed/open around the real rear hinge axis (`-100° ↔ 0°`)
 *   while tucking/lifting both buds into the diagonal charging wells.
 * - **Tap Left or Right Earbud:** brings that bud smoothly forward toward the camera (`+Z`, `1.26×`),
 *   dims the case & opposite bud + backdrop with a radial spotlight cutout, and invokes
 *   [onSpotlightChanged] so the parent card keeps **only** that bud's battery info undimmed!
 */
@Composable
fun Buds3DViewport(
    isConnected: Boolean,
    customModelUri: String? = null,
    modifier: Modifier = Modifier,
    revealProgress: Float = 1f,
    replayKey: Int = 0,
    isRendering: Boolean = true,
    lidOpen: Boolean = true,
    onLidToggle: () -> Unit = {},
    spotlight: BudSpotlight = BudSpotlight.NONE,
    onSpotlightChanged: (BudSpotlight) -> Unit = {},
    showDiagnosticsHint: Boolean = false,
    onInteract: () -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val modelPath = customModelUri?.takeIf { it.isNotBlank() } ?: "models/cmf_buds_2a.glb"

    var yawTarget by remember { mutableFloatStateOf(-18f) }
    var pitchTarget by remember { mutableFloatStateOf(12f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var loadStatus by remember { mutableStateOf("Loading 3D…") }

    val smoothYaw by animateFloatAsState(
        targetValue = yawTarget,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 210f),
        label = "orbitYaw",
    )
    val smoothPitch by animateFloatAsState(
        targetValue = pitchTarget,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 210f),
        label = "orbitPitch",
    )
    val lidProgress by animateFloatAsState(
        targetValue = if (lidOpen) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 195f),
        label = "lidOpen",
    )
    val leftFocus by animateFloatAsState(
        targetValue = if (spotlight == BudSpotlight.LEFT) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 210f),
        label = "leftFocus",
    )
    val rightFocus by animateFloatAsState(
        targetValue = if (spotlight == BudSpotlight.RIGHT) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 210f),
        label = "rightFocus",
    )

    // Replay gentle hero tilt entrance when simulator replays
    LaunchedEffect(replayKey) {
        if (replayKey > 0) {
            yawTarget = -18f
            pitchTarget = 12f
        }
    }

    val engine = remember {
        runCatching {
            val vk = Engine.create(Engine.Backend.VULKAN)
            Log.i(TAG, "Filament initialized on backend=${vk.backend}")
            vk
        }.onFailure { err ->
            Log.w(TAG, "Vulkan Engine.create failed; trying default backend", err)
        }.getOrElse {
            runCatching {
                val fb = Engine.create()
                Log.i(TAG, "Filament fallback initialized on backend=${fb.backend}")
                fb
            }.onFailure { err ->
                Log.e(TAG, "Filament Engine.create unavailable", err)
            }.getOrNull()
        }
    }

    DisposableEffect(engine) {
        onDispose {
            if (engine != null) {
                runCatching { engine.destroy() }
                    .onFailure { Log.w(TAG, "Filament engine.destroy failed", it) }
            }
        }
    }

    val floatTime = rememberContinuousFrameTimeSeconds()
    val clampedReveal = revealProgress.coerceIn(0f, 1f)
    val dimAlpha by animateFloatAsState(
        targetValue = if (spotlight != BudSpotlight.NONE) 0.56f else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 240f),
        label = "spotDim",
    )

    val handleTap: (Offset) -> Unit = { tap ->
        onInteract()
        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
        val h = viewportSize.height.toFloat().coerceAtLeast(1f)
        val bobL = sin(floatTime.value * 2.15f) * 0.0028f
        val bobR = sin(floatTime.value * 2.15f + 1.4f) * 0.0028f

        val pL = projectRigPointToScreen(
            localX = lerp(-0.0165f, -0.008f, leftFocus),
            localY = lerp(0.014f, 0.044f + bobL, lidProgress) + leftFocus * 0.004f,
            localZ = 0.006f + leftFocus * 0.024f,
            yawDeg = smoothYaw,
            pitchDeg = smoothPitch,
            viewportW = w,
            viewportH = h,
        )
        val pR = projectRigPointToScreen(
            localX = lerp(0.0165f, 0.008f, rightFocus),
            localY = lerp(0.014f, 0.0449f + bobR, lidProgress) + rightFocus * 0.004f,
            localZ = 0.006f + rightFocus * 0.024f,
            yawDeg = smoothYaw,
            pitchDeg = smoothPitch,
            viewportW = w,
            viewportH = h,
        )
        val pCase = projectRigPointToScreen(
            localX = 0f,
            localY = 0.010f,
            localZ = 0f,
            yawDeg = smoothYaw,
            pitchDeg = smoothPitch,
            viewportW = w,
            viewportH = h,
        )

        val dL = hypot(tap.x - pL.x, tap.y - pL.y)
        val dR = hypot(tap.x - pR.x, tap.y - pR.y)
        val dCase = hypot(tap.x - pCase.x, tap.y - pCase.y)
        val budHitRadius = h * 0.21f
        val caseHitRadius = h * 0.24f

        when {
            lidProgress > 0.45f && dL < budHitRadius && dL <= dR -> {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onSpotlightChanged(if (spotlight == BudSpotlight.LEFT) BudSpotlight.NONE else BudSpotlight.LEFT)
            }
            lidProgress > 0.45f && dR < budHitRadius -> {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onSpotlightChanged(if (spotlight == BudSpotlight.RIGHT) BudSpotlight.NONE else BudSpotlight.RIGHT)
            }
            dCase < caseHitRadius -> {
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                if (spotlight != BudSpotlight.NONE) {
                    onSpotlightChanged(BudSpotlight.NONE)
                } else {
                    onLidToggle()
                }
            }
            spotlight != BudSpotlight.NONE -> {
                onSpotlightChanged(BudSpotlight.NONE)
            }
            else -> {
                // Tapping anywhere near the case silhouette toggles lid cleanly
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                onLidToggle()
            }
        }
    }

    Box(
        modifier = modifier
            .onSizeChanged { viewportSize = it }
            .graphicsLayer {
                alpha = clampedReveal
                val s = 0.93f + 0.07f * clampedReveal
                scaleX = s
                scaleY = s
                translationY = (1f - clampedReveal) * 14.dp.toPx()
            }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onInteract()
                    // Unclamped 360-degree horizontal rotation + smooth tilt
                    yawTarget += dragAmount.x * 0.55f
                    pitchTarget = (pitchTarget + dragAmount.y * 0.35f).coerceIn(-55f, 55f)
                }
            }
            .pointerInput(lidProgress, spotlight, smoothYaw, smoothPitch, viewportSize) {
                detectTapGestures(onTap = handleTap)
            },
    ) {
        if (engine != null) {
            VulkanModelScene(
                context = context,
                engine = engine,
                modelPath = modelPath,
                isConnected = isConnected,
                lidOpen = lidOpen,
                lidProgress = lidProgress,
                leftFocus = leftFocus,
                rightFocus = rightFocus,
                floatTimeSec = floatTime.value,
                isRendering = isRendering,
                smoothYaw = smoothYaw,
                smoothPitch = smoothPitch,
                onStatus = { loadStatus = it },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            loadStatus = "Vector 3D Fallback"
            CmfBudsInteractiveFallback(
                isConnected = isConnected,
                lidProgress = lidProgress,
                leftFocus = leftFocus,
                rightFocus = rightFocus,
                yawDeg = smoothYaw,
                pitchDeg = smoothPitch,
                floatTimeSec = floatTime.value,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Optical Spotlight Dimmer with soft luminous cutout centered right on the focused bud
        if (dimAlpha > 0.01f && viewportSize.width > 0) {
            val w = viewportSize.width.toFloat()
            val h = viewportSize.height.toFloat()
            val isLeft = spotlight == BudSpotlight.LEFT
            val spotCenter = projectRigPointToScreen(
                localX = if (isLeft) -0.008f else 0.008f,
                localY = 0.048f,
                localZ = 0.030f,
                yawDeg = smoothYaw,
                pitchDeg = smoothPitch,
                viewportW = w,
                viewportH = h,
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.07f * dimAlpha),
                            0.30f to Color.Transparent,
                            0.62f to Color(0xFF040507).copy(alpha = dimAlpha * 0.72f),
                            1.0f to Color(0xFF040507).copy(alpha = dimAlpha),
                        ),
                        center = spotCenter,
                        radius = size.minDimension * 0.62f,
                    ),
                )
            }
        }

        if (showDiagnosticsHint) {
            Text(
                text = loadStatus,
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun VulkanModelScene(
    context: Context,
    engine: Engine,
    modelPath: String,
    isConnected: Boolean,
    lidOpen: Boolean,
    lidProgress: Float,
    leftFocus: Float,
    rightFocus: Float,
    floatTimeSec: Float,
    isRendering: Boolean,
    smoothYaw: Float,
    smoothPitch: Float,
    onStatus: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modelLoader = rememberModelLoader(engine)
    val envLoader = rememberEnvironmentLoader(engine)
    val filamentView = rememberView(engine)

    // Studio IBL environment (no skybox so transparent background shines straight through!)
    val studioEnv = remember(envLoader) {
        runCatching {
            val env = createEnvironment(envLoader, isOpaque = false)
            env.indirectLight?.intensity = 42_000f
            env
        }.onFailure { err ->
            Log.w(TAG, "Neutral IBL unavailable; relying on 3-point direct studio lights", err)
        }.getOrElse {
            Environment(indirectLight = null, skybox = null)
        }
    }

    // Crisp frontal 3-point studio lighting so Dark Grey CMF Buds 2a & glossy wells POP
    // DefaultLightNode aims straight down (0, -1, 0); +X rotation tilts it forward from +Z camera side.
    val mainLight = rememberMainLightNode(engine) {
        intensity = 125_000f
        color = Float4(1.0f, 0.99f, 0.97f, 1.0f)
        rotation = io.github.sceneview.math.Rotation(x = 46f, y = 28f, z = 0f)
    }
    val fillLight = rememberFillLightNode(engine) {
        intensity = 68_000f
        color = Float4(0.82f, 0.90f, 1.0f, 1.0f)
        rotation = io.github.sceneview.math.Rotation(x = 24f, y = -42f, z = 0f)
    }

    // Camera exposed 4 full stops brighter than SceneView default (EV 9.9 vs EV 13.8!)
    val cameraNode = rememberCameraNode(engine) {
        position = Float3(0f, 0.22f, 2.30f)
        lookAt(Float3(0f, 0.04f, 0f))
        setExposure(4.0f, 1f / 60f, 100f)
    }

    // Synchronous direct ByteBuffer load so the 3D model is ready immediately on frame 1
    val modelInstance = remember(engine, modelLoader, modelPath) {
        val buf = loadGlbBuffer(context, modelPath)
        if (buf == null) {
            onStatus("GLB missing → Fallback")
            null
        } else {
            runCatching {
                val inst = modelLoader.createModelInstance(buf)
                val backendLabel = if (engine.backend == Engine.Backend.VULKAN) "VK" else "GL"
                Log.i(TAG, "Loaded GLB ($backendLabel): entities=${inst.entities.size} mats=${inst.materialInstances.size}")
                onStatus("3D · $backendLabel")
                inst
            }.onFailure { err ->
                Log.e(TAG, "createModelInstance failed", err)
                onStatus("3D Err → Fallback")
            }.getOrNull()
        }
    }

    val rig = remember(modelInstance) { modelInstance?.let { extractRestRig(it) } }
    val scratchMat = remember { FloatArray(16) }
    var viewSanitizedOnFrame by remember(filamentView) { mutableStateOf(false) }

    LaunchedEffect(filamentView, engine) {
        sanitizeFilamentView(filamentView, engine)
    }
    LaunchedEffect(modelInstance, isConnected, lidOpen) {
        if (modelInstance != null) calibrateMaterials(modelInstance, isConnected, lidOpen)
    }

    if (modelInstance != null) {
        SceneView(
            modifier = modifier,
            surfaceType = SurfaceType.TextureSurface,
            engine = engine,
            modelLoader = modelLoader,
            environmentLoader = envLoader,
            view = filamentView,
            environment = studioEnv,
            mainLightNode = mainLight,
            fillLightNode = fillLight,
            cameraNode = cameraNode,
            isOpaque = false,
            isRendering = isRendering,
            renderQuality = RenderQuality.Performance,
            autoCenterContent = false,
            autoFitContent = false,
            onFrame = {
                if (!viewSanitizedOnFrame) {
                    viewSanitizedOnFrame = true
                    sanitizeFilamentView(filamentView, engine)
                }
                // Live continuous hovering, lid hinge rotation, and Left/Right bud spotlight focus!
                if (rig != null) {
                    val tm = engine.transformManager
                    val anyFocus = maxOf(leftFocus, rightFocus)
                    val caseScale = lerp(1.0f, 0.92f, anyFocus)
                    val caseZShift = lerp(0.0f, -0.012f, anyFocus)

                    // Case Base depth pull-back when a bud is spotlighted
                    val baseInst = tm.getInstance(rig.caseBaseEntity)
                    if (baseInst != 0) {
                        writeTrsMatrix(
                            scratchMat,
                            0f, 0f, caseZShift,
                            0f, 0f, 0f, 1f,
                            caseScale, caseScale, caseScale,
                        )
                        tm.setTransform(baseInst, scratchMat)
                    }

                    // Case Lid exact rear-hinge rotation: 0° closed <-> -100° open
                    val lidInst = tm.getInstance(rig.caseLidEntity)
                    if (lidInst != 0) {
                        val lidAngleRad = ((-100.0 * lidProgress) * PI / 180.0).toFloat()
                        val lidQ = quatFromAxisAngle(1f, 0f, 0f, lidAngleRad)
                        writeTrsMatrix(
                            scratchMat,
                            rig.lidRestPos[0],
                            rig.lidRestPos[1] * caseScale,
                            rig.lidRestPos[2] * caseScale + caseZShift,
                            lidQ[0], lidQ[1], lidQ[2], lidQ[3],
                            caseScale, caseScale, caseScale,
                        )
                        tm.setTransform(lidInst, scratchMat)
                    }

                    // Continuous out-of-phase organic breathing float (never stops!)
                    val bobL = sin(floatTimeSec * 2.15f) * (0.0028f + leftFocus * 0.0024f)
                    val tiltL = sin(floatTimeSec * 1.45f) * (0.045f + leftFocus * 0.055f)
                    val bobR = sin(floatTimeSec * 2.15f + 1.4f) * (0.0028f + rightFocus * 0.0024f)
                    val tiltR = sin(floatTimeSec * 1.45f + 1.1f) * (0.045f + rightFocus * 0.055f)

                    // Left Earbud: docked inside well when closed <-> hovering hero <-> popped forward spotlight!
                    val lInst = tm.getInstance(rig.budLEntity)
                    if (lInst != 0) {
                        val lxOpen = lerp(rig.budLRestPos[0], -0.006f, leftFocus)
                        val lyOpen = rig.budLRestPos[1] + bobL + leftFocus * 0.004f
                        val lzOpen = rig.budLRestPos[2] + leftFocus * 0.025f - rightFocus * 0.011f

                        val lx = lerp(-0.014f, lxOpen, lidProgress)
                        val ly = lerp(0.011f, lyOpen, lidProgress)
                        val lz = lerp(0.003f, lzOpen, lidProgress)
                        val ls = lerp(0.84f, lerp(1.0f, 1.28f, leftFocus) * lerp(1.0f, 0.90f, rightFocus), lidProgress)

                        val swayQ = quatFromAxisAngle(0f, 1f, 0f, tiltL + leftFocus * 0.24f)
                        val rollQ = quatFromAxisAngle(0f, 0f, 1f, bobL * 8.0f)
                        val lq = quatMul(quatMul(rig.budLRestQuat, swayQ), rollQ)
                        writeTrsMatrix(scratchMat, lx, ly, lz, lq[0], lq[1], lq[2], lq[3], ls, ls, ls)
                        tm.setTransform(lInst, scratchMat)
                    }

                    // Right Earbud: exact mirror kinematics
                    val rInst = tm.getInstance(rig.budREntity)
                    if (rInst != 0) {
                        val rxOpen = lerp(rig.budRRestPos[0], 0.006f, rightFocus)
                        val ryOpen = rig.budRRestPos[1] + bobR + rightFocus * 0.004f
                        val rzOpen = rig.budRRestPos[2] + rightFocus * 0.025f - leftFocus * 0.011f

                        val rx = lerp(0.014f, rxOpen, lidProgress)
                        val ry = lerp(0.011f, ryOpen, lidProgress)
                        val rz = lerp(0.003f, rzOpen, lidProgress)
                        val rs = lerp(0.84f, lerp(1.0f, 1.28f, rightFocus) * lerp(1.0f, 0.90f, leftFocus), lidProgress)

                        val swayQ = quatFromAxisAngle(0f, 1f, 0f, -tiltR - rightFocus * 0.24f)
                        val rollQ = quatFromAxisAngle(0f, 0f, 1f, -bobR * 8.0f)
                        val rq = quatMul(quatMul(rig.budRRestQuat, swayQ), rollQ)
                        writeTrsMatrix(scratchMat, rx, ry, rz, rq[0], rq[1], rq[2], rq[3], rs, rs, rs)
                        tm.setTransform(rInst, scratchMat)
                    }
                }
            },
        ) {
            ModelNode(
                modelInstance = modelInstance,
                scaleToUnits = null,
                autoAnimate = false,
                scale = Float3(MODEL_SCALE, MODEL_SCALE, MODEL_SCALE),
                position = Float3(0f, -MODEL_CENTER_Y_M * MODEL_SCALE, -MODEL_CENTER_Z_M * MODEL_SCALE),
                rotation = io.github.sceneview.math.Rotation(
                    x = smoothPitch,
                    y = smoothYaw,
                    z = 0f,
                ),
            )
        }
    } else {
        CmfBudsInteractiveFallback(
            isConnected = isConnected,
            lidProgress = lidProgress,
            leftFocus = leftFocus,
            rightFocus = rightFocus,
            yawDeg = smoothYaw,
            pitchDeg = smoothPitch,
            floatTimeSec = floatTimeSec,
            modifier = modifier,
        )
    }
}

/**
 * Interactive shaded pseudo-3D fallback supporting full orbit slant, lid open/close,
 * continuous hover float, and Left/Right bud pop-forward spotlight if Filament is unavailable.
 */
@Composable
fun CmfBudsInteractiveFallback(
    isConnected: Boolean,
    lidProgress: Float,
    leftFocus: Float,
    rightFocus: Float,
    yawDeg: Float,
    pitchDeg: Float,
    floatTimeSec: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.60f
        val caseSize = size.minDimension * 0.44f
        val yawRad = (yawDeg * PI / 180.0).toFloat()
        val shiftX = sin(yawRad) * caseSize * 0.24f
        val depthScale = 0.88f + 0.12f * abs(cos(yawRad))
        val pitchSquash = (0.72f + 0.28f * cos((pitchDeg * PI / 180.0).toFloat())).coerceIn(0.55f, 1.0f)

        val anyFocus = maxOf(leftFocus, rightFocus)
        val caseAlpha = lerp(1.0f, 0.36f, anyFocus)
        val caseS = lerp(1.0f, 0.90f, anyFocus)

        // Open Lid behind case base
        if (lidProgress > 0.04f) {
            withTransform({
                translate(left = cx + shiftX * 0.8f, top = cy - caseSize * 0.12f)
                scale(scaleX = caseS * depthScale, scaleY = caseS * lidProgress * pitchSquash, pivot = Offset.Zero)
            }) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF454A54), Color(0xFF202328)),
                    ),
                    topLeft = Offset(-caseSize * 0.5f, -caseSize * 0.62f),
                    size = Size(caseSize, caseSize * 0.62f),
                    cornerRadius = CornerRadius(caseSize * 0.22f, caseSize * 0.22f),
                    alpha = caseAlpha,
                )
            }
        }

        // Case Base
        withTransform({
            translate(left = cx + shiftX, top = cy)
            scale(scaleX = caseS * depthScale, scaleY = caseS * pitchSquash, pivot = Offset.Zero)
        }) {
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF3A3F48), Color(0xFF1A1C21)),
                ),
                topLeft = Offset(-caseSize * 0.5f, -caseSize * 0.18f),
                size = Size(caseSize, caseSize * 0.60f),
                cornerRadius = CornerRadius(caseSize * 0.22f, caseSize * 0.22f),
                alpha = caseAlpha,
            )
            // Corner dial puck
            drawCircle(
                color = Color(0xFF525864),
                radius = caseSize * 0.11f,
                center = Offset(-caseSize * 0.32f, caseSize * 0.02f),
                alpha = caseAlpha,
            )
            // Front LED
            drawCircle(
                color = if (isConnected) Color(0xFF34D399) else Color(0xFFE5E7EB),
                radius = 4.dp.toPx(),
                center = Offset(0f, caseSize * 0.22f),
                alpha = caseAlpha,
            )
        }

        // Closed Lid cap overlay
        if (lidProgress < 0.85f) {
            val closedAlpha = (1f - lidProgress).coerceIn(0f, 1f) * caseAlpha
            withTransform({
                translate(left = cx + shiftX, top = cy - caseSize * 0.16f)
                scale(scaleX = caseS * depthScale, scaleY = caseS * pitchSquash, pivot = Offset.Zero)
            }) {
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF4A505B), Color(0xFF282B32))),
                    topLeft = Offset(-caseSize * 0.5f, -caseSize * 0.16f),
                    size = Size(caseSize, caseSize * 0.32f),
                    cornerRadius = CornerRadius(caseSize * 0.20f, caseSize * 0.20f),
                    alpha = closedAlpha,
                )
            }
        }

        // Floating Left & Right Buds
        val drawOrder = if (rightFocus > leftFocus) listOf(-1f, 1f) else listOf(1f, -1f)
        drawOrder.forEach { side ->
            val isLeft = side < 0f
            val f = if (isLeft) leftFocus else rightFocus
            val otherF = if (isLeft) rightFocus else leftFocus
            val bob = sin(floatTimeSec * 2.15f + (if (isLeft) 0f else 1.4f)) * (6f + f * 5f)
            val budAlpha = lerp(1.0f, 0.34f, otherF) * lidProgress.coerceIn(0f, 1f)
            if (budAlpha <= 0.02f) return@forEach

            val bx = cx + side * lerp(caseSize * 0.28f, caseSize * 0.06f, f) + shiftX * 1.15f
            val by = cy - caseSize * (0.28f + 0.32f * lidProgress) + bob - f * 12f
            val bs = lerp(1.0f, 1.32f, f) * lerp(1.0f, 0.88f, otherF)

            withTransform({
                translate(left = bx, top = by)
                scale(scaleX = bs, scaleY = bs, pivot = Offset.Zero)
            }) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF474C56), Color(0xFF101216)),
                        center = Offset(side * 6f, -6f),
                        radius = caseSize * 0.24f,
                    ),
                    radius = caseSize * 0.16f,
                    center = Offset(side * caseSize * 0.05f, 0f),
                    alpha = budAlpha,
                )
                val stemW = caseSize * 0.145f
                val stemH = caseSize * 0.45f
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF565C68), Color(0xFF2B2F36))),
                    topLeft = Offset(-stemW * 0.5f, -stemH * 0.18f),
                    size = Size(stemW, stemH),
                    cornerRadius = CornerRadius(stemW * 0.5f, stemW * 0.5f),
                    alpha = budAlpha,
                )
                // Recessed touch dimple
                drawCircle(
                    color = Color(0xFF1D2025),
                    radius = stemW * 0.30f,
                    center = Offset(0f, stemH * 0.02f),
                    alpha = budAlpha,
                )
                if (isLeft) {
                    drawCircle(
                        color = Color(0xFF6B7280),
                        radius = stemW * 0.17f,
                        center = Offset(0f, stemH * 0.02f),
                        alpha = budAlpha,
                    )
                }
            }
        }
    }
}
