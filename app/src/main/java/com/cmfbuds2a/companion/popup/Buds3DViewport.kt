package com.cmfbuds2a.companion.popup

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.pointer.pointerInput
import io.github.sceneview.SceneView
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelInstance
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.node.ModelNode
import kotlinx.coroutines.delay

/**
 * Interactive 3D Viewport rendering `assets/models/cmf_buds_2a.glb` (or a user-picked custom `.glb` URI)
 * via SceneView 4.x / Google Filament over a transparent surface so our continuous 120 Hz AGSL
 * halftone dot-matrix wave shines directly behind and around the Dark Grey CMF Buds 2a.
 *
 * - Plays `OpenAndReveal` once when `playOpenAnimation` triggers, then transitions into looping `IdleHover`.
 * - Smooth finger + Bluetooth mouse drag-orbit.
 * - Keeps rendering graceful fallback vector art while loading or if Filament fails on software GPUs.
 */
@Composable
fun Buds3DViewport(
    isConnected: Boolean,
    customModelUri: String? = null,
    modifier: Modifier = Modifier,
    onInteract: () -> Unit = {},
) {
    val modelPath = customModelUri?.takeIf { it.isNotBlank() } ?: "models/cmf_buds_2a.glb"
    var yawOffset by remember { mutableFloatStateOf(0f) }
    var pitchOffset by remember { mutableFloatStateOf(0f) }
    var playIdle by remember { mutableStateOf(false) }

    val smoothYaw by animateFloatAsState(
        targetValue = yawOffset,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.8f),
        label = "yaw",
    )
    val smoothPitch by animateFloatAsState(
        targetValue = pitchOffset,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.8f),
        label = "pitch",
    )

    LaunchedEffect(isConnected) {
        if (isConnected) {
            playIdle = false
            delay(1520L) // Transition right as OpenAndReveal (~1.5s) finishes
            playIdle = true
        }
    }

    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val modelInstance = rememberModelInstance(modelLoader, modelPath)
    val targetAnim = if (playIdle) "IdleHover" else if (isConnected) "OpenAndReveal" else null
    var lastStartedAnim by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onInteract()
                    yawOffset = (yawOffset + dragAmount.x * 0.45f).coerceIn(-65f, 65f)
                    pitchOffset = (pitchOffset + dragAmount.y * 0.25f).coerceIn(-25f, 25f)
                }
            },
    ) {
        if (modelInstance != null) {
            SceneView(
                modifier = Modifier.fillMaxSize(),
                engine = engine,
                modelLoader = modelLoader,
                isOpaque = false,
            ) {
                ModelNode(
                    modelInstance = modelInstance,
                    scaleToUnits = 1.05f,
                    autoAnimate = false,
                    apply = {
                        if (targetAnim != null && lastStartedAnim != targetAnim) {
                            lastStartedAnim = targetAnim
                            playAnimation(targetAnim, loop = playIdle)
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
            // Ultra-clean Dark Grey CMF Buds 2a procedural vector fallback while GLB warms up
            CmfBudsFallbackArtwork(
                isConnected = isConnected,
                yawDeg = smoothYaw,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun CmfBudsFallbackArtwork(
    isConnected: Boolean,
    yawDeg: Float,
    modifier: Modifier = Modifier,
) {
    val floatTime = rememberContinuousFrameTimeSeconds()
    val revealProgress by animateFloatAsState(
        targetValue = if (isConnected) 1f else 0.15f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 140f),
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
            // Case Base rounded square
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
            // Glossy corner dial puck hint
            drawCircle(
                color = Color(0xFF3A3E46),
                radius = caseSize * 0.13f,
                center = Offset(caseLeft + caseSize * 0.18f, caseTop + caseSize * 0.08f),
            )
            // Status LED dot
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
                // Glossy inner housing bulb
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF32353C), Color(0xFF0B0C0F)),
                        center = Offset(bx + side * 6f, by - 6f),
                        radius = caseSize * 0.22f,
                    ),
                    radius = caseSize * 0.16f,
                    center = Offset(bx + side * caseSize * 0.05f, by),
                )
                // Matte flat stem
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
                // Touch dimple (ring on L, solid on R)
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
