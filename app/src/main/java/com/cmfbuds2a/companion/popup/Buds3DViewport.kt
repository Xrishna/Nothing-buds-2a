package com.cmfbuds2a.companion.popup

import android.util.Log
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.google.android.filament.Engine
import com.google.android.filament.View
import io.github.sceneview.RenderQuality
import io.github.sceneview.SceneView
import io.github.sceneview.SurfaceType
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberModelInstance
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberView
import kotlinx.coroutines.delay

private const val TAG = "CMFBuds2a_3D"

/**
 * Disables Filament post-processing passes that compile `separableGaussianBlur` (Bloom / SSAO /
 * SSR / screen-space refraction), which triggers SIGABRT in Filament 1.72.1 on Adreno 710 OpenGL ES
 * drivers (google/filament#9468). Runs on both Vulkan (for crisp low-power compositing) and any
 * OpenGL ES fallback.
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
 * Interactive 3D Viewport rendering `assets/models/cmf_buds_2a.glb` (or a user-picked custom `.glb` URI)
 * via SceneView 4.x / Google Filament **Vulkan backend** over a `TextureSurface` so:
 * - Zero Adreno 710 `separableGaussianBlur` OpenGL ES driver crashes on Redmi Pad Pro 5G.
 * - Clean rounded-corner clipping & alpha compositing over our continuous 120 Hz AGSL wave shader.
 * - Smooth Compose `graphicsLayer` reveal (scale `0.93 -> 1.0`, opacity, vertical settle — never `scale(0)`).
 * - Plays `OpenAndReveal` once on connect (or when `replayKey` increments), then loops `IdleHover`.
 */
@Composable
fun Buds3DViewport(
    isConnected: Boolean,
    customModelUri: String? = null,
    modifier: Modifier = Modifier,
    revealProgress: Float = 1f,
    replayKey: Int = 0,
    isRendering: Boolean = true,
    onInteract: () -> Unit = {},
) {
    val modelPath = customModelUri?.takeIf { it.isNotBlank() } ?: "models/cmf_buds_2a.glb"
    var yawOffset by remember { mutableFloatStateOf(0f) }
    var pitchOffset by remember { mutableFloatStateOf(0f) }
    var playIdle by remember { mutableStateOf(false) }

    val smoothYaw by animateFloatAsState(
        targetValue = yawOffset,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.82f),
        label = "yaw",
    )
    val smoothPitch by animateFloatAsState(
        targetValue = pitchOffset,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.82f),
        label = "pitch",
    )

    // Create Filament Engine with explicit Vulkan backend to avoid Adreno 710 GLES shader link panic.
    // Declared before SceneView / ModelLoader / View so Compose disposes children in LIFO order first.
    val engine = remember {
        runCatching {
            val vk = Engine.create(Engine.Backend.VULKAN)
            Log.i(TAG, "Filament initialized on backend=${vk.backend}")
            vk
        }.onFailure { err ->
            Log.w(TAG, "Vulkan Engine.create failed; trying default backend with post-FX disabled", err)
        }.getOrElse {
            runCatching {
                val fallback = Engine.create()
                Log.i(TAG, "Filament fallback initialized on backend=${fallback.backend}")
                fallback
            }.onFailure { err ->
                Log.e(TAG, "Filament Engine.create unavailable; using vector fallback", err)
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

    LaunchedEffect(isConnected, replayKey) {
        if (isConnected) {
            playIdle = false
            delay(1520L) // Transition right as OpenAndReveal (~1.5s) finishes
            playIdle = true
        } else {
            playIdle = false
        }
    }

    val clampedReveal = revealProgress.coerceIn(0f, 1f)

    Box(
        modifier = modifier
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
                    yawOffset = (yawOffset + dragAmount.x * 0.45f).coerceIn(-65f, 65f)
                    pitchOffset = (pitchOffset + dragAmount.y * 0.25f).coerceIn(-25f, 25f)
                }
            },
    ) {
        if (engine != null) {
            VulkanModelScene(
                engine = engine,
                modelPath = modelPath,
                isConnected = isConnected,
                playIdle = playIdle,
                replayKey = replayKey,
                isRendering = isRendering,
                smoothYaw = smoothYaw,
                smoothPitch = smoothPitch,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CmfBudsFallbackArtwork(
                isConnected = isConnected,
                yawDeg = smoothYaw,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun VulkanModelScene(
    engine: Engine,
    modelPath: String,
    isConnected: Boolean,
    playIdle: Boolean,
    replayKey: Int,
    isRendering: Boolean,
    smoothYaw: Float,
    smoothPitch: Float,
    modifier: Modifier = Modifier,
) {
    val modelLoader = rememberModelLoader(engine)
    val filamentView = rememberView(engine)
    val modelInstance = rememberModelInstance(modelLoader, modelPath)
    val targetAnim = if (playIdle) "IdleHover" else if (isConnected) "OpenAndReveal" else null
    var lastStartedKey by remember(replayKey) { mutableStateOf<String?>(null) }
    var viewSanitizedOnFrame by remember(filamentView) { mutableStateOf(false) }

    // Ensure safety flags apply immediately upon creation.
    LaunchedEffect(filamentView, engine) {
        sanitizeFilamentView(filamentView, engine)
    }

    if (modelInstance != null) {
        SceneView(
            modifier = modifier,
            surfaceType = SurfaceType.TextureSurface,
            engine = engine,
            modelLoader = modelLoader,
            view = filamentView,
            isOpaque = false,
            isRendering = isRendering,
            renderQuality = RenderQuality.Performance,
            autoCenterContent = true,
            autoFitContent = true,
            framingPadding = 0.14f,
            onFrame = {
                if (!viewSanitizedOnFrame) {
                    viewSanitizedOnFrame = true
                    sanitizeFilamentView(filamentView, engine)
                }
            },
        ) {
            ModelNode(
                modelInstance = modelInstance,
                scaleToUnits = 1.05f,
                autoAnimate = false,
                apply = {
                    val anim = targetAnim
                    val animKey = if (anim != null) "$replayKey:$anim" else null
                    if (anim != null && animKey != null && lastStartedKey != animKey) {
                        lastStartedKey = animKey
                        playAnimation(anim, loop = playIdle)
                    }
                    rotation = io.github.sceneview.math.Rotation(
                        x = smoothPitch,
                        y = smoothYaw,
                        z = 0f,
                    )
                },
            )
        }
    } else {
        CmfBudsFallbackArtwork(
            isConnected = isConnected,
            yawDeg = smoothYaw,
            modifier = modifier,
        )
    }
}

@Composable
fun CmfBudsFallbackArtwork(
    isConnected: Boolean,
    yawDeg: Float,
    modifier: Modifier = Modifier,
) {
    val floatTime = rememberContinuousFrameTimeSeconds()
    val revealProgress by animateFloatAsState(
        targetValue = if (isConnected) 1f else 0.15f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 180f),
        label = "fallbackReveal",
    )

    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.58f
        val bob = kotlin.math.sin(floatTime.value * 2.1f) * 5f * revealProgress
        val caseSize = size.minDimension * 0.44f
        val shiftX = yawDeg * 0.55f

        withTransform({
            translate(left = shiftX, top = 0f)
        }) {
            val caseLeft = cx - caseSize * 0.5f
            val caseTop = cy - caseSize * 0.12f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF2B2E34), Color(0xFF17191D)),
                ),
                topLeft = Offset(caseLeft, caseTop),
                size = Size(caseSize, caseSize * 0.62f),
                cornerRadius = CornerRadius(caseSize * 0.22f, caseSize * 0.22f),
            )
            // Corner dial puck accent
            drawCircle(
                color = Color(0xFF3A3E46),
                radius = caseSize * 0.13f,
                center = Offset(caseLeft + caseSize * 0.18f, caseTop + caseSize * 0.08f),
            )
            // Front status LED
            drawCircle(
                color = if (isConnected) Color(0xFF34D399) else Color(0xFFE5E7EB),
                radius = 3.5f,
                center = Offset(cx, caseTop + caseSize * 0.36f),
            )

            // Floating Left & Right Buds
            val lift = -caseSize * (0.28f + 0.36f * revealProgress) + bob
            val spread = caseSize * 0.27f
            listOf(-1f, 1f).forEach { side ->
                val bx = cx + side * spread
                val by = caseTop + lift
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF32353C), Color(0xFF0B0C0F)),
                        center = Offset(bx + side * 6f, by - 6f),
                        radius = caseSize * 0.22f,
                    ),
                    radius = caseSize * 0.16f,
                    center = Offset(bx + side * caseSize * 0.05f, by),
                )
                val stemW = caseSize * 0.14f
                val stemH = caseSize * 0.44f
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF3C4048), Color(0xFF23262B)),
                    ),
                    topLeft = Offset(bx - stemW * 0.5f, by - stemH * 0.18f),
                    size = Size(stemW, stemH),
                    cornerRadius = CornerRadius(stemW * 0.5f, stemW * 0.5f),
                )
                drawCircle(
                    color = Color(0xFF181A1E),
                    radius = stemW * 0.28f,
                    center = Offset(bx, by + stemH * 0.02f),
                )
                if (side < 0f) {
                    drawCircle(
                        color = Color(0xFF454952),
                        radius = stemW * 0.16f,
                        center = Offset(bx, by + stemH * 0.02f),
                    )
                }
            }
        }
    }
}
