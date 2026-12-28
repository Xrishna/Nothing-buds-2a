@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.cmfbuds2a.companion.popup

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NoiseControlOff
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.cmfbuds2a.companion.automation.WaveSequenceConfig
import com.cmfbuds2a.companion.automation.WaveType
import com.cmfbuds2a.companion.protocol.AncMode
import com.cmfbuds2a.companion.protocol.BatteryComponent
import com.cmfbuds2a.companion.protocol.BudsTelemetryState
import com.cmfbuds2a.companion.ui.NothingWordmarkStyle
import kotlinx.coroutines.delay

enum class PopupPhase { HIDDEN, CONNECTING_PILL, CONNECTED_CARD, COMPACT_PILL }

// Shared motion tokens following Emil Kowalski's motion philosophy (zero ease-in, zero scale(0)).
private val EaseOutQuint = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private val MorphContainerSpring = spring<androidx.compose.ui.geometry.Rect>(
    dampingRatio = 0.78f,
    stiffness = 285f,
)
private val MorphTitleSpring = spring<androidx.compose.ui.geometry.Rect>(
    dampingRatio = 0.80f,
    stiffness = 300f,
)

/**
 * WindowManager `TYPE_APPLICATION_OVERLAY` host for the centered Material 3 Expressive
 * CMF Buds 2a pop-up card, edge-to-edge Mono/Prism connecting ripples, and compact pill.
 */
class PopupOverlayController(private val context: Context) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null

    private var phaseState by mutableStateOf(PopupPhase.HIDDEN)
    private var telemetryState by mutableStateOf(BudsTelemetryState())
    private var codecBadgeState by mutableStateOf("AAC")
    private var estRuntimeState by mutableStateOf<String?>(null)
    private var voipLockedState by mutableStateOf(false)
    private var autoDismissSecondsState by mutableIntStateOf(5)
    private var customModelUriState by mutableStateOf<String?>(null)
    private var statusTextState by mutableStateOf("Connecting…")
    private var waveConfigState by mutableStateOf(WaveSequenceConfig())

    var onAncSelected: (AncMode) -> Unit = {}
    var onToggleLowLatency: () -> Unit = {}
    var onToggleVoipLock: () -> Unit = {}
    var onDisconnect: () -> Unit = {}
    var onOpenSettings: () -> Unit = {}

    fun show(
        phase: PopupPhase,
        telemetry: BudsTelemetryState,
        codecBadge: String,
        estRuntime: String?,
        voipLocked: Boolean,
        autoDismissSeconds: Int,
        customModelUri: String?,
        statusText: String = "Connecting…",
        waveConfig: WaveSequenceConfig = WaveSequenceConfig(),
    ) {
        if (!Settings.canDrawOverlays(context)) return
        mainHandler.post {
            phaseState = phase
            telemetryState = telemetry
            codecBadgeState = codecBadge
            estRuntimeState = estRuntime
            voipLockedState = voipLocked
            autoDismissSecondsState = autoDismissSeconds
            customModelUriState = customModelUri
            statusTextState = statusText
            waveConfigState = waveConfig

            if (composeView == null) attachOverlayWindow()
        }
    }

    fun updateState(
        phase: PopupPhase? = null,
        telemetry: BudsTelemetryState? = null,
        codecBadge: String? = null,
        estRuntime: String? = null,
        voipLocked: Boolean? = null,
        statusText: String? = null,
        waveConfig: WaveSequenceConfig? = null,
    ) {
        mainHandler.post {
            phase?.let { phaseState = it }
            telemetry?.let { telemetryState = it }
            codecBadge?.let { codecBadgeState = it }
            estRuntime?.let { estRuntimeState = it }
            voipLocked?.let { voipLockedState = it }
            statusText?.let { statusTextState = it }
            waveConfig?.let { waveConfigState = it }
        }
    }

    fun dismiss() {
        mainHandler.post {
            phaseState = PopupPhase.HIDDEN
            val view = composeView ?: return@post
            composeView = null
            runCatching { windowManager.removeView(view) }
            lifecycleOwner?.destroy()
            lifecycleOwner = null
        }
    }

    private fun attachOverlayWindow() {
        val owner = OverlayLifecycleOwner().apply { create() }
        lifecycleOwner = owner

        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                BudsPopupOverlayContent(
                    phase = phaseState,
                    telemetry = telemetryState,
                    codecBadge = codecBadgeState,
                    estRuntime = estRuntimeState,
                    voipLocked = voipLockedState,
                    statusText = statusTextState,
                    autoDismissSeconds = autoDismissSecondsState,
                    customModelUri = customModelUriState,
                    waveConfig = waveConfigState,
                    onAncSelected = { onAncSelected(it) },
                    onToggleLowLatency = { onToggleLowLatency() },
                    onToggleVoipLock = { onToggleVoipLock() },
                    onDisconnect = {
                        onDisconnect()
                        dismiss()
                    },
                    onOpenSettings = {
                        onOpenSettings()
                        dismiss()
                    },
                    onDismiss = { dismiss() },
                )
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                blurBehindRadius = 28
            }
        }

        composeView = view
        runCatching { windowManager.addView(view, params) }
    }

    private class OverlayLifecycleOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store

        fun create() {
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun destroy() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }
}

/**
 * Shared-Element Expressive Pop-up UI used identically by BOTH:
 * 1) The live `WindowManager` overlay on lid open / ACL connect.
 * 2) The in-app Start-to-Finish Simulator Modal (zero overlay permission needed to preview).
 *
 * Choreography Timeline (interruptible at any point):
 * - Connecting: Centered pill with pulsing wave indicator + `"Connecting..."` + Nothing `Doto`
 *   dot-matrix **`CMF Buds 2a`** underneath; edge-to-edge halftone ripples radiate outward from
 *   the pill borders every `rippleIntervalMs` (0.5 s default), alternating Mono Silver ↔ Prism.
 * - Connected Climax (`t = 0 ms`): Fires large high-amplitude climax ripple wave across the
 *   display while `SharedTransitionLayout` expands `popup_container` and flies `buds_title`
 *   into its final top-right header slot.
 * - Left Viewport (`t = 0..540 ms`): Brief calm optical bloom crest while living halftone shimmer
 *   softens to `0.68f` (never stops!), revealing the 3D Dark Grey CMF Buds 2a (`scale 0.93 -> 1.0`,
 *   playing `OpenAndReveal` -> `IdleHover`). Tap the viewport to spawn live ripples.
 * - Right Column (`t = 0..320 ms`): One clean overlapping wave (`Header -> Battery -> Controls`).
 */
@Composable
fun BudsPopupOverlayContent(
    phase: PopupPhase,
    telemetry: BudsTelemetryState,
    codecBadge: String,
    estRuntime: String?,
    voipLocked: Boolean,
    statusText: String,
    autoDismissSeconds: Int,
    customModelUri: String?,
    waveConfig: WaveSequenceConfig = WaveSequenceConfig(),
    replayKey: Int = 0,
    pauseAutoDismiss: Boolean = false,
    onWaveEvent: (String) -> Unit = {},
    onAncSelected: (AncMode) -> Unit,
    onToggleLowLatency: () -> Unit,
    onToggleVoipLock: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (phase == PopupPhase.HIDDEN) return

    val reducedMotion = rememberReducedMotionEnabled()
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE

    val frameTimeState = rememberContinuousFrameTimeSeconds()
    val edgeRippleBuffer = remember(replayKey) { RippleRingBuffer(capacity = 6) }
    val cardRippleBuffer = remember(replayKey) { RippleRingBuffer(capacity = 4) }

    var activeWaveType by remember(replayKey) { mutableStateOf<WaveType?>(waveConfig.resolveRippleType(0)) }
    var emittedCount by remember(replayKey) { mutableIntStateOf(0) }
    var previousPhase by remember { mutableStateOf<PopupPhase?>(null) }

    val bloomCrest = remember(replayKey) { Animatable(0f) }
    val budsRevealProgress = remember(replayKey) { Animatable(if (phase == PopupPhase.CONNECTED_CARD && previousPhase == null) 1f else 0f) }

    var pausedByInteraction by remember(replayKey) { mutableStateOf(false) }
    var lastTouchMs by remember { mutableLongStateOf(0L) }
    val dismissProgress = remember(replayKey) { Animatable(0f) }

    // Emit connecting ripples from pill borders outward every `rippleIntervalMs` (default 500ms).
    AutoRippleEmitter(
        isEmitting = phase == PopupPhase.CONNECTING_PILL && waveConfig.edgeToEdgeEnabled && !reducedMotion,
        waveConfig = waveConfig,
        rippleBuffer = edgeRippleBuffer,
        frameTimeState = frameTimeState,
        onWaveEmitted = { idx, type ->
            activeWaveType = type
            emittedCount = idx + 1
            onWaveEvent("Ripple #${idx + 1} · ${type.shortLabel}")
        },
    )

    // Trigger large climax ripple wave + optical bloom crest + 3D reveal on Connected climax!
    LaunchedEffect(phase, replayKey) {
        val prev = previousPhase
        previousPhase = phase
        if (phase == PopupPhase.CONNECTED_CARD) {
            if (!reducedMotion && prev != PopupPhase.CONNECTED_CARD) {
                val climax = waveConfig.resolveClimaxType(emittedCount)
                if (climax != null && waveConfig.edgeToEdgeEnabled) {
                    activeWaveType = climax
                    edgeRippleBuffer.emit(
                        nowSec = frameTimeState.value,
                        type = climax,
                        x = 0.5f,
                        y = 0.5f,
                        strength = 1.65f,
                    )
                    cardRippleBuffer.emit(
                        nowSec = frameTimeState.value,
                        type = climax,
                        x = 0.5f,
                        y = 0.5f,
                        strength = 1.35f,
                    )
                    onWaveEvent("Climax Wave · ${climax.shortLabel}")
                }
                // Brief optical bloom crest washing behind the 3D buds reveal
                bloomCrest.snapTo(0f)
                bloomCrest.animateTo(0.85f, tween(170, easing = EaseOutQuint))
                bloomCrest.animateTo(0f, tween(620, easing = EaseOutQuint))
            }
        } else if (phase == PopupPhase.CONNECTING_PILL) {
            budsRevealProgress.snapTo(0f)
            bloomCrest.snapTo(0f)
        }
    }

    // Position-, shape-, origin- & content-aware 3D reveal slightly after climax crest opens
    LaunchedEffect(phase, replayKey) {
        if (phase == PopupPhase.CONNECTED_CARD) {
            if (reducedMotion) {
                budsRevealProgress.snapTo(1f)
            } else {
                budsRevealProgress.snapTo(0f)
                delay(70)
                budsRevealProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 480, easing = EaseOutQuint),
                )
            }
        }
    }

    // 2.5dp smart auto-dismiss progress hairline (pauses on any touch/click/hover)
    LaunchedEffect(phase, pausedByInteraction, pauseAutoDismiss, lastTouchMs, autoDismissSeconds, replayKey) {
        if (phase != PopupPhase.CONNECTED_CARD || autoDismissSeconds <= 0 || pauseAutoDismiss) {
            if (phase != PopupPhase.CONNECTED_CARD) dismissProgress.snapTo(0f)
            return@LaunchedEffect
        }
        if (pausedByInteraction) return@LaunchedEffect
        dismissProgress.snapTo(0f)
        dismissProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = autoDismissSeconds * 1000, easing = LinearEasing),
        )
        onDismiss()
    }

    val scrimAlpha by animateFloatAsState(
        targetValue = when (phase) {
            PopupPhase.CONNECTING_PILL -> 0.56f
            PopupPhase.CONNECTED_CARD -> 0.48f
            else -> 0f
        },
        animationSpec = if (reducedMotion) tween(140) else spring(stiffness = Spring.StiffnessLow),
        label = "scrim",
    )

    val markInteraction = {
        lastTouchMs = System.currentTimeMillis()
        pausedByInteraction = true
    }

    val backdropPrismFactor = waveConfig.resolveBackdropPrismFactor(activeWaveType)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .then(
                if (phase == PopupPhase.CONNECTED_CARD || phase == PopupPhase.CONNECTING_PILL) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    )
                } else Modifier,
            ),
    ) {
        // Fullscreen edge-to-edge halftone ripple field behind the connecting pill & climax morph
        if (waveConfig.edgeToEdgeEnabled &&
            (phase == PopupPhase.CONNECTING_PILL || phase == PopupPhase.CONNECTED_CARD)
        ) {
            EdgeToEdgeRippleField(
                rippleBuffer = edgeRippleBuffer,
                frameTimeState = frameTimeState,
                waveConfig = waveConfig,
                originHalfWidth = 138.dp,
                originHalfHeight = 46.dp,
                originCornerRadius = 30.dp,
                dotPitch = waveConfig.sanitizedPitchDp.dp,
                modifier = Modifier.fillMaxSize(),
            )
        }

        SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = phase,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(140)) togetherWith fadeOut(tween(120))
                    } else {
                        fadeIn(tween(240, easing = EaseOutQuint)) togetherWith fadeOut(tween(140))
                    }
                },
                label = "popupPhaseMorph",
            ) { currentPhase ->
                when (currentPhase) {
                    PopupPhase.CONNECTING_PILL -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            ConnectingCenterPill(
                                statusText = statusText,
                                deviceName = telemetry.deviceName,
                                activeWaveType = activeWaveType,
                                waveConfig = waveConfig,
                                prismTarget = backdropPrismFactor,
                                cardModifier = Modifier
                                    .sharedBounds(
                                        sharedContentState = rememberSharedContentState("popup_container"),
                                        animatedVisibilityScope = this@AnimatedContent,
                                        boundsTransform = { _, _ -> MorphContainerSpring },
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { /* Keep open while connecting; tap outside cancels */ },
                                    ),
                                titleModifier = Modifier.sharedBounds(
                                    sharedContentState = rememberSharedContentState("buds_title"),
                                    animatedVisibilityScope = this@AnimatedContent,
                                    boundsTransform = { _, _ -> MorphTitleSpring },
                                ),
                            )
                        }
                    }

                    PopupPhase.COMPACT_PILL -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 20.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            CompactFullscreenPill(
                                telemetry = telemetry,
                                onCycleAnc = {
                                    val next = when (telemetry.ancMode) {
                                        AncMode.ANC_ON -> AncMode.TRANSPARENCY
                                        AncMode.TRANSPARENCY -> AncMode.OFF
                                        AncMode.OFF -> AncMode.ANC_ON
                                    }
                                    onAncSelected(next)
                                },
                                onDismiss = onDismiss,
                            )
                        }
                    }

                    PopupPhase.CONNECTED_CARD -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            val cardW = if (isLandscape) {
                                (config.screenWidthDp * 0.56f).dp.coerceIn(580.dp, 720.dp)
                            } else {
                                (config.screenWidthDp.dp - 28.dp).coerceAtMost(420.dp)
                            }
                            val cardH = if (isLandscape) {
                                (config.screenHeightDp * 0.49f).dp.coerceIn(340.dp, 400.dp)
                            } else {
                                560.dp
                            }
                            var dragOffsetY by remember { mutableStateOf(0f) }

                            Box(
                                modifier = Modifier
                                    .width(cardW)
                                    .height(cardH)
                                    .graphicsLayer {
                                        translationY = dragOffsetY * 0.55f
                                    }
                                    .sharedBounds(
                                        sharedContentState = rememberSharedContentState("popup_container"),
                                        animatedVisibilityScope = this@AnimatedContent,
                                        boundsTransform = { _, _ -> MorphContainerSpring },
                                    )
                                    .pointerInput(Unit) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                                if (ev.changes.any { it.pressed }) {
                                                    markInteraction()
                                                }
                                            }
                                        }
                                    }
                                    .pointerInput(Unit) {
                                        detectVerticalDragGestures(
                                            onDragEnd = {
                                                if (dragOffsetY > 90f) onDismiss()
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = { dragOffsetY = 0f },
                                        ) { _, dragAmount ->
                                            if (dragAmount > 0 || dragOffsetY > 0) {
                                                dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                                            }
                                        }
                                    }
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { markInteraction() },
                                    )
                                    .clip(RoundedCornerShape(30.dp))
                                    .background(Color(0xEB121317))
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.verticalGradient(
                                            listOf(
                                                Color.White.copy(alpha = 0.24f),
                                                Color.White.copy(alpha = 0.06f),
                                            ),
                                        ),
                                        shape = RoundedCornerShape(30.dp),
                                    ),
                            ) {
                                val titleModifier = Modifier.sharedBounds(
                                    sharedContentState = rememberSharedContentState("buds_title"),
                                    animatedVisibilityScope = this@AnimatedContent,
                                    boundsTransform = { _, _ -> MorphTitleSpring },
                                )

                                val viewportCard: @Composable (Modifier) -> Unit = { mod ->
                                    Box(
                                        modifier = mod
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(Color(0xFF0A0B0E))
                                            .border(
                                                width = 1.dp,
                                                color = Color.White.copy(alpha = 0.09f),
                                                shape = RoundedCornerShape(22.dp),
                                            )
                                            .pointerInput(waveConfig, replayKey) {
                                                detectTapGestures { pos ->
                                                    markInteraction()
                                                    val type = activeWaveType ?: waveConfig.resolveRippleType(0) ?: WaveType.MONO_SILVER
                                                    cardRippleBuffer.emit(
                                                        nowSec = frameTimeState.value,
                                                        type = type,
                                                        x = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                                        y = (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                                                        strength = 1.05f,
                                                    )
                                                }
                                            },
                                    ) {
                                        // Continuous 120 Hz living halftone wave behind 3D buds (never shuts off!)
                                        HalftoneWaveBackdrop(
                                            isConnected = true,
                                            dotPitch = waveConfig.sanitizedPitchDp.dp,
                                            waveConfig = waveConfig,
                                            prismTargetOverride = backdropPrismFactor,
                                            bloomCrest = bloomCrest.value,
                                            rippleBuffer = cardRippleBuffer,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                        // Vulkan 3D Dark Grey CMF Buds 2a revealing from calm optical bloom
                                        Buds3DViewport(
                                            isConnected = true,
                                            customModelUri = customModelUri,
                                            revealProgress = budsRevealProgress.value,
                                            replayKey = replayKey,
                                            onInteract = markInteraction,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(bottom = 26.dp),
                                        )
                                        // Bottom emerald Connected status pill
                                        Row(
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = 12.dp)
                                                .clip(RoundedCornerShape(50))
                                                .background(Color(0xFF102A20).copy(alpha = 0.88f))
                                                .border(
                                                    width = 1.dp,
                                                    color = Color(0xFF34D399).copy(alpha = 0.38f),
                                                    shape = RoundedCornerShape(50),
                                                )
                                                .padding(horizontal = 12.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF34D399)),
                                            )
                                            Text(
                                                text = "Connected",
                                                color = Color(0xFF6EE7B7),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                }

                                if (isLandscape) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    ) {
                                        viewportCard(
                                            Modifier
                                                .weight(0.47f)
                                                .fillMaxHeight(),
                                        )
                                        PopupControlsColumn(
                                            telemetry = telemetry,
                                            codecBadge = codecBadge,
                                            estRuntime = estRuntime,
                                            voipLocked = voipLocked,
                                            reducedMotion = reducedMotion,
                                            titleModifier = titleModifier,
                                            onAncSelected = {
                                                markInteraction()
                                                onAncSelected(it)
                                            },
                                            onToggleLowLatency = {
                                                markInteraction()
                                                onToggleLowLatency()
                                            },
                                            onToggleVoipLock = {
                                                markInteraction()
                                                onToggleVoipLock()
                                            },
                                            onDisconnect = onDisconnect,
                                            onOpenSettings = onOpenSettings,
                                            onDismiss = onDismiss,
                                            modifier = Modifier
                                                .weight(0.53f)
                                                .fillMaxHeight()
                                                .padding(end = 6.dp, top = 4.dp, bottom = 8.dp),
                                        )
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        viewportCard(
                                            Modifier
                                                .fillMaxWidth()
                                                .weight(0.46f),
                                        )
                                        PopupControlsColumn(
                                            telemetry = telemetry,
                                            codecBadge = codecBadge,
                                            estRuntime = estRuntime,
                                            voipLocked = voipLocked,
                                            reducedMotion = reducedMotion,
                                            titleModifier = titleModifier,
                                            onAncSelected = {
                                                markInteraction()
                                                onAncSelected(it)
                                            },
                                            onToggleLowLatency = {
                                                markInteraction()
                                                onToggleLowLatency()
                                            },
                                            onToggleVoipLock = {
                                                markInteraction()
                                                onToggleVoipLock()
                                            },
                                            onDisconnect = onDisconnect,
                                            onOpenSettings = onOpenSettings,
                                            onDismiss = onDismiss,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(0.54f)
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                        )
                                    }
                                }

                                // 2.5dp smart auto-dismiss hairline with leading glowing dot
                                if (autoDismissSeconds > 0 && !pauseAutoDismiss) {
                                    val remain = (1f - dismissProgress.value).coerceIn(0f, 1f)
                                    val barColor = if (pausedByInteraction) Color(0xFF34D399).copy(alpha = 0.72f)
                                    else Color.White.copy(alpha = 0.55f)
                                    Canvas(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .padding(horizontal = 24.dp, vertical = 4.dp)
                                            .height(6.dp),
                                    ) {
                                        val y = size.height * 0.5f
                                        drawLine(
                                            color = Color.White.copy(alpha = 0.10f),
                                            start = Offset(0f, y),
                                            end = Offset(size.width, y),
                                            strokeWidth = 2.2.dp.toPx(),
                                            cap = StrokeCap.Round,
                                        )
                                        val endX = size.width * remain
                                        drawLine(
                                            color = barColor,
                                            start = Offset(0f, y),
                                            end = Offset(endX, y),
                                            strokeWidth = 2.5.dp.toPx(),
                                            cap = StrokeCap.Round,
                                        )
                                        drawCircle(
                                            color = if (pausedByInteraction) Color(0xFF6EE7B7) else Color.White,
                                            radius = 3.dp.toPx(),
                                            center = Offset(endX, y),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    PopupPhase.HIDDEN -> Unit
                }
            }
        }
    }
}

/**
 * Centered connecting capsule radiating alternating Mono Silver / Prism ripples from its borders,
 * displaying `"Connecting..."` above **`CMF Buds 2a`** in classic Nothing `Doto` dot-matrix font.
 */
@Composable
private fun ConnectingCenterPill(
    statusText: String,
    deviceName: String,
    activeWaveType: WaveType?,
    waveConfig: WaveSequenceConfig,
    prismTarget: Float,
    cardModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
) {
    val pulse = rememberInfiniteTransition(label = "connectPulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(500, easing = EaseOutQuint),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseDot",
    )
    val accentColor = when (activeWaveType) {
        WaveType.PRISM -> Color(0xFF93C5FD)
        WaveType.MONO_SILVER -> Color(0xFFE5E7EB)
        null -> Color(0xFF34D399)
    }

    Box(
        modifier = cardModifier
            .width(276.dp)
            .height(92.dp)
            .clip(RoundedCornerShape(30.dp))
            .background(Color(0xEB101116))
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        accentColor.copy(alpha = 0.44f),
                        Color.White.copy(alpha = 0.12f),
                    ),
                ),
                shape = RoundedCornerShape(30.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Soft live halftone backdrop breathing strictly inside the pill matching active wave optics
        if (waveConfig.hasAnyWaveEnabled) {
            HalftoneWaveBackdrop(
                isConnected = false,
                dotPitch = 4.5.dp,
                waveConfig = waveConfig,
                prismTargetOverride = prismTarget,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.32f),
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .graphicsLayer { alpha = dotAlpha }
                        .clip(CircleShape)
                        .background(accentColor),
                )
                AnimatedContent(
                    targetState = statusText,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                    label = "connectingText",
                ) { label ->
                    Text(
                        text = label,
                        color = Color(0xFFD1D5DB),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.3.sp,
                    )
                }
            }
            Text(
                text = deviceName,
                style = NothingWordmarkStyle,
                color = Color.White,
                fontSize = 19.sp,
                maxLines = 1,
                modifier = titleModifier,
            )
        }
    }
}

@Composable
private fun CompactFullscreenPill(
    telemetry: BudsTelemetryState,
    onCycleAnc: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
            .clickable { onCycleAnc() },
        color = Color(0xE6111114),
        shape = RoundedCornerShape(50),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "L ${telemetry.battery.left?.percent ?: "--"}%",
                color = Color(0xFF34D399),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "R ${telemetry.battery.right?.percent ?: "--"}%",
                color = Color(0xFF34D399),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "C ${telemetry.battery.case?.percent ?: "--"}%",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 12.sp,
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    text = telemetry.ancMode.shortLabel,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Dismiss",
                tint = Color.White.copy(alpha = 0.65f),
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onDismiss() },
            )
        }
    }
}

@Composable
private fun PopupControlsColumn(
    telemetry: BudsTelemetryState,
    codecBadge: String,
    estRuntime: String?,
    voipLocked: Boolean,
    reducedMotion: Boolean,
    titleModifier: Modifier,
    onAncSelected: (AncMode) -> Unit,
    onToggleLowLatency: () -> Unit,
    onToggleVoipLock: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    // Single clean overlapping wave (total <= 320ms, never blocks taps!)
    var showBattery by remember { mutableStateOf(reducedMotion) }
    var showControls by remember { mutableStateOf(reducedMotion) }

    LaunchedEffect(Unit) {
        if (reducedMotion) return@LaunchedEffect
        delay(50)
        showBattery = true
        delay(60)
        showControls = true
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Minimal Header — shared-element Nothing dot-matrix title arrives directly from Connecting pill!
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = telemetry.deviceName,
                    style = NothingWordmarkStyle,
                    color = Color.White,
                    fontSize = 18.sp,
                    maxLines = 1,
                    modifier = titleModifier,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(codecBadge, color = Color(0xFFE5E7EB), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                    estRuntime?.let {
                        Text("~$it left", color = Color(0xFF9CA3AF), fontSize = 11.sp)
                    }
                }
            }
            IconButton(onClick = onOpenSettings, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = Color(0xFFD1D5DB), modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color(0xFFD1D5DB), modifier = Modifier.size(19.dp))
            }
        }

        // Battery Trio (L, R, Case) — subtle 8dp rise + spring-swept emerald arcs
        AnimatedVisibility(
            visible = showBattery,
            enter = if (reducedMotion) fadeIn(tween(120))
            else fadeIn(tween(200, easing = EaseOutQuint)) + slideInVertically(tween(220, easing = EaseOutQuint)) { 18 },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BatteryGaugeRing(label = "L", component = telemetry.battery.left)
                BatteryGaugeRing(label = "R", component = telemetry.battery.right)
                BatteryGaugeRing(label = "Case", component = telemetry.battery.case)
            }
        }

        // Expressive Segmented Noise Control + Compact Action Chips
        AnimatedVisibility(
            visible = showControls,
            enter = if (reducedMotion) fadeIn(tween(120))
            else fadeIn(tween(200, easing = EaseOutQuint)) + slideInVertically(tween(220, easing = EaseOutQuint)) { 20 },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveAncSegmentedPill(
                    selected = telemetry.ancMode,
                    onSelect = { mode ->
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onAncSelected(mode)
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactActionChip(
                        label = "Low Lag",
                        icon = Icons.Rounded.Speed,
                        active = telemetry.lowLatencyEnabled,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onToggleLowLatency()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionChip(
                        label = "VoIP",
                        icon = Icons.Rounded.MicOff,
                        active = voipLocked,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onToggleVoipLock()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    CompactActionChip(
                        label = "Disc.",
                        icon = Icons.Rounded.PowerSettingsNew,
                        active = false,
                        isDestructive = true,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            onDisconnect()
                        },
                        modifier = Modifier.weight(0.85f),
                    )
                }
            }
        }
    }
}

@Composable
fun BatteryGaugeRing(
    label: String,
    component: BatteryComponent?,
    modifier: Modifier = Modifier,
) {
    val pct = component?.percent ?: 0
    val isCharging = component?.isCharging == true
    val isDocked = isCharging && label != "Case"
    val sweep by animateFloatAsState(
        targetValue = if (component != null) (pct / 100f) * 360f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 175f),
        label = "batSweep_$label",
    )
    val arcColor = when {
        component == null -> Color(0xFF3F3F46)
        pct <= 15 -> Color(0xFFF87171)
        pct <= 30 -> Color(0xFFFBBF24)
        else -> Color(0xFF34D399)
    }
    val subText = if (component != null) "$label $pct%" else "$label --%"

    Column(
        modifier = modifier.alpha(if (isDocked) 0.70f else 1f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 5.5.dp.toPx()
                val inset = stroke * 0.5f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = Color.White.copy(alpha = 0.12f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawArc(
                    color = arcColor,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            if (label == "Case") {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isCharging) Icons.Rounded.Bolt else Icons.Rounded.BatteryFull,
                        contentDescription = "Case battery",
                        tint = arcColor,
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (isCharging) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "Charging",
                            tint = Color(0xFF34D399),
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
        }
        Text(
            text = subText,
            color = Color(0xFFD1D5DB),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun ExpressiveAncSegmentedPill(
    selected: AncMode,
    onSelect: (AncMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(22.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AncMode.entries.forEach { mode ->
            val isSelected = mode == selected
            val interactionSource = remember { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.96f else 1f,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
                label = "ancPress_$mode",
            )
            val corner by animateDpAsState(
                targetValue = if (isSelected) 18.dp else 12.dp,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
                label = "ancMorph_$mode",
            )
            val bg = if (isSelected) Color(0xFFE7EAEF).copy(alpha = 0.94f) else Color.Transparent
            val fg = if (isSelected) Color(0xFF111216) else Color(0xFFD1D5DB)
            val icon = when (mode) {
                AncMode.ANC_ON -> Icons.Rounded.GraphicEq
                AncMode.TRANSPARENCY -> Icons.Rounded.Hearing
                AncMode.OFF -> Icons.Rounded.NoiseControlOff
            }

            val shimmerSweep = remember(isSelected) { Animatable(-0.4f) }
            LaunchedEffect(isSelected) {
                if (isSelected) {
                    shimmerSweep.snapTo(-0.4f)
                    shimmerSweep.animateTo(1.4f, tween(durationMillis = 520, easing = EaseOutQuint))
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(54.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(RoundedCornerShape(corner))
                    .background(bg)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { onSelect(mode) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected && shimmerSweep.value < 1.35f) {
                    val p = shimmerSweep.value
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val x = size.width * p
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent),
                                start = Offset(x - size.width * 0.25f, 0f),
                                end = Offset(x + size.width * 0.25f, size.height),
                            ),
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
                    Text(mode.shortLabel, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CompactActionChip(
    label: String,
    icon: ImageVector,
    active: Boolean,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
        label = "chipPress_$label",
    )
    val bg = when {
        active -> Color(0xFF34D399).copy(alpha = 0.22f)
        isDestructive -> Color(0xFFF87171).copy(alpha = 0.14f)
        else -> Color.White.copy(alpha = 0.08f)
    }
    val fg = when {
        active -> Color(0xFF6EE7B7)
        isDestructive -> Color(0xFFFCA5A5)
        else -> Color(0xFFD1D5DB)
    }
    val borderColor = when {
        active -> Color(0xFF34D399).copy(alpha = 0.55f)
        else -> Color.White.copy(alpha = 0.10f)
    }

    Row(
        modifier = modifier
            .height(34.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
