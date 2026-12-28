package com.cmfbuds2a.companion.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cmfbuds2a.companion.CmfCompanionApp
import com.cmfbuds2a.companion.automation.AppSettings
import com.cmfbuds2a.companion.automation.WaveConnectedClimax
import com.cmfbuds2a.companion.automation.WaveDotStyle
import com.cmfbuds2a.companion.automation.WaveSequenceConfig
import com.cmfbuds2a.companion.automation.WaveSequenceMode
import com.cmfbuds2a.companion.automation.WaveType
import com.cmfbuds2a.companion.popup.AutoRippleEmitter
import com.cmfbuds2a.companion.popup.BudsPopupOverlayContent
import com.cmfbuds2a.companion.popup.HalftoneWaveBackdrop
import com.cmfbuds2a.companion.popup.PopupPhase
import com.cmfbuds2a.companion.popup.RippleRingBuffer
import com.cmfbuds2a.companion.popup.rememberContinuousFrameTimeSeconds
import com.cmfbuds2a.companion.protocol.AncMode
import com.cmfbuds2a.companion.protocol.BudsTelemetryState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val StudioSurface = Color(0xFF14151A)
private val StudioBorder = Color(0x22FFFFFF)
private val StudioTextPrimary = Color(0xFFF4F4F5)
private val StudioTextMuted = Color(0xFF9CA3AF)
private val StudioEmerald = Color(0xFF34D399)

/**
 * Interactive Wave & Ripple Studio card allowing users to choose Mono ↔ Prism sequences,
 * disable either wave type, switch Liquid Silk vs Hexagonal Moiré dots, tune 0.5s intervals
 * and optical dispersion, tap a live preview box, and launch the full start-to-finish simulator.
 */
@Composable
fun WaveStudioCard(
    app: CmfCompanionApp,
    settings: AppSettings,
    onSimulateFullSequence: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val waveConfig = settings.waveConfig()
    val previewTime = rememberContinuousFrameTimeSeconds()
    val previewRipples = remember { RippleRingBuffer(capacity = 4) }
    var activePreviewWave by remember { mutableStateOf<WaveType?>(waveConfig.resolveRippleType(0)) }

    AutoRippleEmitter(
        isEmitting = waveConfig.hasAnyWaveEnabled,
        waveConfig = waveConfig,
        rippleBuffer = previewRipples,
        frameTimeState = previewTime,
        onWaveEmitted = { _, type -> activePreviewWave = type },
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, StudioBorder, RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wave & Ripple Studio",
                        color = StudioTextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (waveConfig.hasAnyWaveEnabled) {
                            waveConfig.sequencePreviewLabels(4).joinToString(" → ")
                        } else {
                            "Both wave types turned off"
                        },
                        fontFamily = NothingPixelAccentFontFamily,
                        color = StudioEmerald,
                        fontSize = 10.sp,
                    )
                }
                Button(
                    onClick = onSimulateFullSequence,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFEAECEF),
                        contentColor = Color(0xFF111114),
                    ),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Simulate", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Live mini preview canvas mirroring selected lattice + Mono/Prism sequence + tap ripple
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(142.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0A0B0E))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
                    .pointerInput(waveConfig) {
                        detectTapGestures { pos ->
                            val t = activePreviewWave ?: waveConfig.resolveRippleType(0) ?: WaveType.MONO_SILVER
                            previewRipples.emit(
                                nowSec = previewTime.value,
                                type = t,
                                x = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                y = (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                                strength = 1.15f,
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (waveConfig.hasAnyWaveEnabled) {
                    HalftoneWaveBackdrop(
                        isConnected = false,
                        dotPitch = waveConfig.sanitizedPitchDp.dp,
                        cornerRadius = 18.dp,
                        waveConfig = waveConfig,
                        prismTargetOverride = waveConfig.resolveBackdropPrismFactor(activePreviewWave),
                        rippleBuffer = previewRipples,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "CMF Buds 2a",
                        style = NothingWordmarkStyle,
                        color = Color.White,
                        fontSize = 19.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (waveConfig.hasAnyWaveEnabled) {
                            "${activePreviewWave?.shortLabel ?: "Live"} · tap to ripple"
                        } else {
                            "Ripples muted"
                        },
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                    )
                }
            }

            // Enable/disable individual wave types
            StudioToggleRow("Monochromatic Silver Wave", settings.waveMonoEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(waveMonoEnabled = v) } }
            }
            StudioToggleRow("Prism Chromatic Wave (Cauchy)", settings.wavePrismEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(wavePrismEnabled = v) } }
            }
            StudioToggleRow("Edge-to-Edge Fullscreen Ripples", settings.waveEdgeToEdgeEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(waveEdgeToEdgeEnabled = v) } }
            }

            // Sequence selector chips
            Text("Connecting Ripple Sequence", color = StudioTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WaveSequenceMode.entries.forEach { mode ->
                    FilterChip(
                        selected = waveConfig.mode == mode,
                        onClick = {
                            scope.launch { app.preferences.update { it.copy(waveSequenceMode = mode.name) } }
                        },
                        label = { Text(mode.shortLabel, fontSize = 11.5.sp) },
                    )
                }
            }

            // Lattice style & connected climax wave
            Text("Halftone Lattice", color = StudioTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WaveDotStyle.entries.forEach { style ->
                    FilterChip(
                        selected = waveConfig.dotStyle == style,
                        onClick = {
                            scope.launch { app.preferences.update { it.copy(waveDotStyle = style.name) } }
                        },
                        label = { Text(style.shortLabel, fontSize = 11.5.sp) },
                    )
                }
            }

            Text("Connected Climax Wave", color = StudioTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WaveConnectedClimax.entries.forEach { climax ->
                    FilterChip(
                        selected = waveConfig.climaxMode == climax,
                        onClick = {
                            scope.launch { app.preferences.update { it.copy(waveClimaxMode = climax.name) } }
                        },
                        label = { Text(climax.shortLabel, fontSize = 11.5.sp) },
                    )
                }
            }

            // Timing & optical parameters
            Text(
                text = "Ripple Interval: ${"%.2f".format(waveConfig.sanitizedIntervalMs / 1000f)} s",
                color = StudioTextPrimary,
                fontSize = 12.5.sp,
            )
            Slider(
                value = waveConfig.sanitizedIntervalMs.toFloat(),
                onValueChange = { ms ->
                    scope.launch { app.preferences.update { it.copy(waveRippleIntervalMs = ms.toInt()) } }
                },
                valueRange = 250f..1200f,
            )

            Text(
                text = "Dot Pitch: ${"%.1f".format(waveConfig.sanitizedPitchDp)} dp",
                color = StudioTextPrimary,
                fontSize = 12.5.sp,
            )
            Slider(
                value = waveConfig.sanitizedPitchDp,
                onValueChange = { p ->
                    scope.launch { app.preferences.update { it.copy(waveDotPitchDp = p) } }
                },
                valueRange = 4.0f..9.0f,
            )

            Text(
                text = "Prism Optical Dispersion: ${"%.2f".format(waveConfig.sanitizedDispersion)}×",
                color = StudioTextPrimary,
                fontSize = 12.5.sp,
            )
            Slider(
                value = waveConfig.sanitizedDispersion,
                onValueChange = { d ->
                    scope.launch { app.preferences.update { it.copy(wavePrismDispersion = d) } }
                },
                valueRange = 0.0f..1.8f,
            )
        }
    }
}

@Composable
private fun StudioToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = StudioTextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * Fullscreen in-app start-to-finish simulator modal running the exact `BudsPopupOverlayContent`
 * engine (edge-to-edge ripples → Connecting pill with Nothing `Doto` title → large climax wave →
 * shared-element container & title morph → Vulkan 3D buds reveal → staggered Expressive controls).
 * Requires ZERO `SYSTEM_ALERT_WINDOW` permission to preview!
 */
@Composable
fun FullSequenceSimulatorOverlay(
    telemetry: BudsTelemetryState,
    codecBadge: String,
    voipLocked: Boolean,
    customModelUri: String?,
    waveConfig: WaveSequenceConfig,
    onAncSelected: (AncMode) -> Unit,
    onToggleLowLatency: () -> Unit,
    onToggleVoipLock: () -> Unit,
    onClose: () -> Unit,
) {
    var replayKey by remember { mutableIntStateOf(1) }
    var simPhase by remember { mutableStateOf(PopupPhase.CONNECTING_PILL) }
    var statusText by remember { mutableStateOf("Connecting…") }
    var waveLogLabel by remember { mutableStateOf("Starting sequence…") }
    var autoRun by remember { mutableStateOf(true) }

    // Ensure realistic batteries show in preview even when hardware isn't connected
    val previewTelemetry = remember(telemetry) {
        if (telemetry.battery.left != null || telemetry.battery.right != null) {
            telemetry
        } else {
            telemetry.copy(
                deviceName = "CMF Buds 2a",
                ancMode = AncMode.ANC_ON,
                battery = com.cmfbuds2a.companion.protocol.BatteryStatus(
                    left = com.cmfbuds2a.companion.protocol.BatteryComponent(96, false),
                    right = com.cmfbuds2a.companion.protocol.BatteryComponent(94, false),
                    case = com.cmfbuds2a.companion.protocol.BatteryComponent(82, true),
                ),
            )
        }
    }

    // Play 4 full ripple beats (minimum 1.9s, capped 3.4s) before firing climax wave & morph
    LaunchedEffect(replayKey, autoRun, waveConfig.sanitizedIntervalMs) {
        if (!autoRun) return@LaunchedEffect
        simPhase = PopupPhase.CONNECTING_PILL
        statusText = "Connecting…"
        val totalConnectMs = (waveConfig.sanitizedIntervalMs * 4L).coerceIn(1900L, 3400L)
        delay(totalConnectMs / 2)
        statusText = "Syncing B185…"
        delay(totalConnectMs / 2)
        simPhase = PopupPhase.CONNECTED_CARD
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BudsPopupOverlayContent(
            phase = simPhase,
            telemetry = previewTelemetry,
            codecBadge = codecBadge,
            estRuntime = "4h 50m",
            voipLocked = voipLocked,
            statusText = statusText,
            autoDismissSeconds = 0,
            customModelUri = customModelUri,
            waveConfig = waveConfig,
            replayKey = replayKey,
            pauseAutoDismiss = true,
            onWaveEvent = { waveLogLabel = it },
            onAncSelected = onAncSelected,
            onToggleLowLatency = onToggleLowLatency,
            onToggleVoipLock = onToggleVoipLock,
            onDisconnect = onClose,
            onOpenSettings = onClose,
            onDismiss = onClose,
        )

        // Compact floating Simulator Control Dock pinned cleanly at bottom (never covers center card)
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 22.dp, start = 16.dp, end = 16.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xE813141A))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (simPhase == PopupPhase.CONNECTED_CARD) StudioEmerald else Color(0xFF93C5FD)),
            )
            AnimatedContent(
                targetState = waveLogLabel,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "simEvent",
            ) { ev ->
                Text(
                    text = ev,
                    fontFamily = NothingPixelAccentFontFamily,
                    color = Color.White,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
            FilledTonalButton(
                onClick = {
                    autoRun = true
                    waveLogLabel = "Starting sequence…"
                    replayKey++
                },
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Replay", fontSize = 11.5.sp)
            }
            OutlinedButton(
                onClick = {
                    if (simPhase == PopupPhase.CONNECTING_PILL) {
                        autoRun = false
                        simPhase = PopupPhase.CONNECTED_CARD
                    } else {
                        autoRun = false
                        simPhase = PopupPhase.CONNECTING_PILL
                        statusText = "Connecting…"
                        waveLogLabel = "Holding Connecting…"
                        replayKey++
                    }
                },
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (simPhase == PopupPhase.CONNECTING_PILL) "Connect Now" else "Connecting", fontSize = 11.5.sp)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Exit simulator", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}
