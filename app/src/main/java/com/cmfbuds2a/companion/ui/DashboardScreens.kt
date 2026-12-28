package com.cmfbuds2a.companion.ui

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cmfbuds2a.companion.CmfCompanionApp
import com.cmfbuds2a.companion.analytics.BatteryAnalyticsEngine
import com.cmfbuds2a.companion.analytics.BatteryTickEntity
import com.cmfbuds2a.companion.automation.AppSettings
import com.cmfbuds2a.companion.automation.PermissionDeepLinks
import com.cmfbuds2a.companion.automation.PermissionStatusSnapshot
import com.cmfbuds2a.companion.automation.RfTelemetry
import com.cmfbuds2a.companion.popup.BatteryGaugeRing
import com.cmfbuds2a.companion.popup.BudSpotlight
import com.cmfbuds2a.companion.popup.Buds3DViewport
import com.cmfbuds2a.companion.popup.ExpressiveAncSegmentedPill
import com.cmfbuds2a.companion.popup.HalftoneWaveBackdrop
import com.cmfbuds2a.companion.protocol.AncMode
import com.cmfbuds2a.companion.protocol.BudsTelemetryState
import com.cmfbuds2a.companion.protocol.EqPreset
import com.cmfbuds2a.companion.protocol.LinkState
import com.cmfbuds2a.companion.protocol.PacketLogEntry
import com.cmfbuds2a.companion.shizuku.ShizukuStatus
import kotlinx.coroutines.launch

private val ZincBg = Color(0xFF0A0A0D)
private val ZincSurface = Color(0xFF14151A)
private val ZincCardBorder = Color(0x22FFFFFF)
private val Emerald = Color(0xFF34D399)
private val TextPrimary = Color(0xFFF4F4F5)
private val TextMuted = Color(0xFF9CA3AF)

enum class DashboardTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    ANALYTICS("Analytics", Icons.Rounded.Insights),
    AUTOMATION("Automation", Icons.Rounded.AutoAwesome),
    DIAGNOSTICS("Setup", Icons.Rounded.Build),
}

@Composable
fun CompanionDashboardRoot(
    app: CmfCompanionApp,
    onRequestPermissions: () -> Unit,
    onStartCompanionPairing: () -> Unit,
    onPickCustomGlb: () -> Unit,
    onExportLogsZip: () -> Unit,
) {
    var activeTab by remember { mutableStateOf(DashboardTab.HOME) }
    var simulatorVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE && config.screenWidthDp >= 720

    val telemetry by app.rfcommClient.state.collectAsState()
    val settings by app.preferences.settings.collectAsState(initial = AppSettings())
    val shizukuStatus by app.shizukuBridge.status.collectAsState()
    val rfTelemetry by app.rfTelemetry.collectAsState()
    val idleRemainingMs by app.idleRemainingMs.collectAsState()
    val ticks by app.database.batteryTickDao().observeRecent(200).collectAsState(initial = emptyList())
    val packetLogs by app.rfcommClient.packetLogs.collectAsState()

    val content: @Composable (Modifier) -> Unit = { mod ->
        Box(modifier = mod.background(ZincBg)) {
            when (activeTab) {
                DashboardTab.HOME -> HomeScreen(
                    app = app,
                    telemetry = telemetry,
                    settings = settings,
                    rf = rfTelemetry,
                    ticks = ticks,
                    is3DRendering = !simulatorVisible,
                    onSimulateFullSequence = { simulatorVisible = true },
                )
                DashboardTab.ANALYTICS -> AnalyticsScreen(telemetry, ticks)
                DashboardTab.AUTOMATION -> AutomationScreen(
                    app = app,
                    settings = settings,
                    idleRemainingMs = idleRemainingMs,
                    shizukuStatus = shizukuStatus,
                    onPickCustomGlb = onPickCustomGlb,
                    onSimulateFullSequence = { simulatorVisible = true },
                )
                DashboardTab.DIAGNOSTICS -> DiagnosticsScreen(
                    app = app,
                    telemetry = telemetry,
                    settings = settings,
                    shizukuStatus = shizukuStatus,
                    logs = packetLogs,
                    onRequestPermissions = onRequestPermissions,
                    onStartCompanionPairing = onStartCompanionPairing,
                    onExportLogsZip = onExportLogsZip,
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(ZincBg)) {
        if (isLandscape) {
            Row(modifier = Modifier.fillMaxSize().background(ZincBg)) {
                NavigationRail(
                    containerColor = Color(0xFF0E0F13),
                    modifier = Modifier.fillMaxHeight().padding(top = 18.dp),
                ) {
                    Spacer(Modifier.height(12.dp))
                    DashboardTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, fontSize = 11.sp) },
                        )
                    }
                }
                content(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().background(ZincBg)) {
                content(Modifier.weight(1f).fillMaxWidth())
                NavigationBar(containerColor = Color(0xFF0E0F13)) {
                    DashboardTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, fontSize = 11.sp) },
                        )
                    }
                }
            }
        }

        if (simulatorVisible) {
            FullSequenceSimulatorOverlay(
                telemetry = telemetry,
                codecBadge = rfTelemetry.codecName,
                voipLocked = settings.voipHfpLockEnabled,
                customModelUri = settings.customModelUri,
                waveConfig = settings.waveConfig(),
                onAncSelected = { mode -> scope.launch { app.rfcommClient.setAnc(mode) } },
                onToggleLowLatency = {
                    val next = !telemetry.lowLatencyEnabled
                    scope.launch { app.rfcommClient.setLowLatency(next) }
                },
                onToggleVoipLock = { app.toggleVoipLock(!settings.voipHfpLockEnabled) },
                onClose = { simulatorVisible = false },
            )
        }
    }
}

@Composable
private fun HomeScreen(
    app: CmfCompanionApp,
    telemetry: BudsTelemetryState,
    settings: AppSettings,
    rf: RfTelemetry,
    ticks: List<BatteryTickEntity>,
    is3DRendering: Boolean,
    onSimulateFullSequence: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val wide = config.screenWidthDp >= 720
    val waveConfig = settings.waveConfig()
    val report = remember(ticks, telemetry.battery.lowestActiveBudPercent) {
        BatteryAnalyticsEngine.compute(ticks, telemetry.battery.lowestActiveBudPercent)
    }

    var lidOpen by remember { mutableStateOf(true) }
    var spotlight by remember { mutableStateOf(BudSpotlight.NONE) }
    val hasFocus = spotlight != BudSpotlight.NONE
    val nonFocusAlpha by animateFloatAsState(
        targetValue = if (hasFocus) 0.28f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 240f),
        label = "homeDim",
    )

    val heroCard: @Composable (Modifier) -> Unit = { mod ->
        Box(
            modifier = mod
                .height(if (wide) 380.dp else 300.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF060608))
                .border(1.dp, ZincCardBorder, RoundedCornerShape(28.dp)),
        ) {
            HalftoneWaveBackdrop(
                isConnected = telemetry.linkState == LinkState.CONNECTED,
                dotPitch = waveConfig.sanitizedPitchDp.dp,
                cornerRadius = 28.dp,
                waveConfig = waveConfig,
                modifier = Modifier.fillMaxSize(),
            )
            Buds3DViewport(
                isConnected = telemetry.linkState == LinkState.CONNECTED,
                customModelUri = settings.customModelUri,
                isRendering = is3DRendering,
                lidOpen = lidOpen,
                onLidToggle = { lidOpen = !lidOpen },
                spotlight = spotlight,
                onSpotlightChanged = { spotlight = it },
                showDiagnosticsHint = true,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(18.dp)
                    .graphicsLayer { alpha = nonFocusAlpha },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusPill(
                    text = when {
                        spotlight == BudSpotlight.LEFT -> "Left Bud Focus"
                        spotlight == BudSpotlight.RIGHT -> "Right Bud Focus"
                        !lidOpen -> "Lid Closed"
                        telemetry.linkState == LinkState.CONNECTED -> "Connected · B185"
                        telemetry.linkState == LinkState.CONNECTING -> "Connecting…"
                        telemetry.linkState == LinkState.SYNCING -> "Syncing…"
                        telemetry.linkState == LinkState.ERROR -> "Link Error"
                        else -> "Standby"
                    },
                    color = if (telemetry.linkState == LinkState.CONNECTED || hasFocus) Emerald else Color(0xFF9CA3AF),
                )
                StatusPill(text = rf.badgeText, color = Color(0xFFD1D5DB))
                rf.rssiDbm?.let { StatusPill(text = "$it dBm", color = if (it < -80) Color(0xFFFBBF24) else Emerald) }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .graphicsLayer { alpha = nonFocusAlpha },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = telemetry.deviceName,
                        style = NothingWordmarkStyle,
                        color = TextPrimary,
                        fontSize = 20.sp,
                    )
                    Text(
                        "FW ${telemetry.firmware ?: "1.0.1.60?"} · Drag 360° · Tap bud / lid",
                        color = TextMuted,
                        fontSize = 11.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { app.triggerDemoPopup(compact = true) }) {
                        Text("Compact Pill", fontSize = 11.5.sp)
                    }
                    FilledTonalButton(onClick = { app.triggerDemoPopup(compact = false) }) {
                        Icon(Icons.Rounded.Layers, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Overlay", fontSize = 11.5.sp)
                    }
                    Button(
                        onClick = onSimulateFullSequence,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEAECEF), contentColor = Color(0xFF111114)),
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Simulate", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    val controlsColumn: @Composable (Modifier) -> Unit = { mod ->
        val leftAlpha by animateFloatAsState(
            targetValue = if (spotlight == BudSpotlight.RIGHT) 0.22f else 1f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = 240f),
            label = "homeLeftAlpha",
        )
        val rightAlpha by animateFloatAsState(
            targetValue = if (spotlight == BudSpotlight.LEFT) 0.22f else 1f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = 240f),
            label = "homeRightAlpha",
        )
        val caseAlpha by animateFloatAsState(
            targetValue = if (hasFocus) 0.22f else 1f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = 240f),
            label = "homeCaseAlpha",
        )

        Column(modifier = mod, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    BatteryGaugeRing(
                        label = "L",
                        component = telemetry.battery.left,
                        highlighted = spotlight == BudSpotlight.LEFT,
                        modifier = Modifier
                            .graphicsLayer { alpha = leftAlpha }
                            .clickable {
                                spotlight = if (spotlight == BudSpotlight.LEFT) BudSpotlight.NONE else BudSpotlight.LEFT
                            },
                    )
                    BatteryGaugeRing(
                        label = "R",
                        component = telemetry.battery.right,
                        highlighted = spotlight == BudSpotlight.RIGHT,
                        modifier = Modifier
                            .graphicsLayer { alpha = rightAlpha }
                            .clickable {
                                spotlight = if (spotlight == BudSpotlight.RIGHT) BudSpotlight.NONE else BudSpotlight.RIGHT
                            },
                    )
                    BatteryGaugeRing(
                        label = "Case",
                        component = telemetry.battery.case,
                        modifier = Modifier.graphicsLayer { alpha = caseAlpha },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = nonFocusAlpha },
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Est. ANC On: ${BatteryAnalyticsEngine.formatDuration(report.estimatedMinutesLeftAncOn)}",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                    Text(
                        "Est. Off: ${BatteryAnalyticsEngine.formatDuration(report.estimatedMinutesLeftAncOff)}",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }

            GlassCard {
                Text("Noise Control", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                ExpressiveAncSegmentedPill(
                    selected = telemetry.ancMode,
                    onSelect = { mode -> scope.launch { app.rfcommClient.setAnc(mode) } },
                )
            }

            GlassCard {
                Text("Equaliser (0xF01D)", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EqPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = telemetry.eqPreset == preset,
                            onClick = { scope.launch { app.rfcommClient.setEqPreset(preset) } },
                            label = { Text(preset.label, fontSize = 12.sp) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Ultra Bass (0xF051 HW-Verified)", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            if (telemetry.ultraBassEnabled) "Level ${telemetry.ultraBassLevel} / 5" else "Disabled",
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = telemetry.ultraBassEnabled,
                        onCheckedChange = { en -> scope.launch { app.rfcommClient.setUltraBass(en, telemetry.ultraBassLevel) } },
                    )
                }
                Slider(
                    value = telemetry.ultraBassLevel.toFloat(),
                    onValueChange = { v ->
                        scope.launch { app.rfcommClient.setUltraBass(true, v.toInt().coerceIn(1, 5)) }
                    },
                    valueRange = 1f..5f,
                    steps = 3,
                    enabled = telemetry.ultraBassEnabled,
                )
            }

            GlassCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        onClick = { scope.launch { app.rfcommClient.setLowLatency(!telemetry.lowLatencyEnabled) } },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (telemetry.lowLatencyEnabled) "Low Lag: ON" else "Low Lag: OFF", fontSize = 12.sp)
                    }
                    FilledTonalButton(
                        onClick = { scope.launch { app.rfcommClient.setDualConnection(!telemetry.dualConnectionEnabled) } },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (telemetry.dualConnectionEnabled) "Dual: ON" else "Dual: OFF", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { app.handleWakeup(triggerPopup = false) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync RFCOMM", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { app.disconnectBudsOnly() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Disconnect", fontSize = 12.sp)
                    }
                }
                if (settings.experimentalWritesEnabled) {
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { scope.launch { app.rfcommClient.setFindMyRingExperimental(true, true) } },
                            modifier = Modifier.weight(1f),
                        ) { Text("Ring L (EXP)", fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = { scope.launch { app.rfcommClient.setFindMyRingExperimental(false, true) } },
                            modifier = Modifier.weight(1f),
                        ) { Text("Ring R (EXP)", fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    app.rfcommClient.setFindMyRingExperimental(true, false)
                                    app.rfcommClient.setFindMyRingExperimental(false, false)
                                }
                            },
                            modifier = Modifier.weight(0.9f),
                        ) { Text("Stop", fontSize = 11.sp) }
                    }
                }
            }
        }
    }

    if (wide) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(modifier = Modifier.weight(0.54f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                heroCard(Modifier.fillMaxWidth())
                GlassCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MetricTile("Codec", rf.codecName, rf.sampleRateHz?.let { "${it}Hz" } ?: "A2DP")
                        MetricTile("RSSI", rf.rssiDbm?.let { "$it dBm" } ?: "--", "RF Link")
                        MetricTile("Glitches", rf.glitchCount?.toString() ?: "0", "Audio")
                        MetricTile("Retrans", rf.retransmissionCount?.toString() ?: "0", "Packets")
                    }
                }
            }
            controlsColumn(Modifier.weight(0.46f).verticalScroll(rememberScrollState()))
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            heroCard(Modifier.fillMaxWidth())
            controlsColumn(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun AnalyticsScreen(
    telemetry: BudsTelemetryState,
    ticks: List<BatteryTickEntity>,
) {
    val report = remember(ticks, telemetry.battery.lowestActiveBudPercent) {
        BatteryAnalyticsEngine.compute(ticks, telemetry.battery.lowestActiveBudPercent)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Battery Analytics", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Logged offline from passive 0xE001 / 0x4007 ticks (${report.totalSamples} samples).",
            color = TextMuted,
            fontSize = 13.sp,
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassCard(modifier = Modifier.weight(1f)) {
                Text("ANC On Drain", color = TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    report.ancOnPctPerHour?.let { "%.1f %%/hr".format(it) } ?: "Calibrating…",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("Est. ${BatteryAnalyticsEngine.formatDuration(report.estimatedMinutesLeftAncOn)} left", color = Emerald, fontSize = 12.sp)
            }
            GlassCard(modifier = Modifier.weight(1f)) {
                Text("ANC Off Drain", color = TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    report.ancOffPctPerHour?.let { "%.1f %%/hr".format(it) } ?: "Calibrating…",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("Est. ${BatteryAnalyticsEngine.formatDuration(report.estimatedMinutesLeftAncOff)} left", color = Emerald, fontSize = 12.sp)
            }
            GlassCard(modifier = Modifier.weight(1f)) {
                Text("L / R Imbalance", color = TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    report.averageImbalancePct?.let { "%.1f %% avg".format(it) } ?: "0.0 %",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("Max delta: ${report.maxImbalancePct}%", color = TextMuted, fontSize = 12.sp)
            }
        }

        GlassCard {
            Text("Battery History Curve (Left vs. Right)", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            if (ticks.size < 2) {
                Text("Connect your CMF Buds 2a to start recording battery discharge curves.", color = TextMuted, fontSize = 12.sp)
            } else {
                Canvas(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                    val ordered = ticks.reversed()
                    val stepX = size.width / (ordered.size - 1).coerceAtLeast(1)
                    val pathL = Path()
                    val pathR = Path()
                    ordered.forEachIndexed { i, t ->
                        val x = i * stepX
                        val yL = size.height * (1f - (t.leftPercent ?: 0) / 100f)
                        val yR = size.height * (1f - (t.rightPercent ?: 0) / 100f)
                        if (i == 0) {
                            pathL.moveTo(x, yL)
                            pathR.moveTo(x, yR)
                        } else {
                            pathL.lineTo(x, yL)
                            pathR.lineTo(x, yR)
                        }
                    }
                    drawPath(pathL, color = Emerald, style = Stroke(width = 3.5f))
                    drawPath(pathR, color = Color(0xFF60A5FA), style = Stroke(width = 3.5f))
                }
            }
        }
    }
}

@Composable
private fun AutomationScreen(
    app: CmfCompanionApp,
    settings: AppSettings,
    idleRemainingMs: Long,
    shizukuStatus: ShizukuStatus,
    onPickCustomGlb: () -> Unit,
    onSimulateFullSequence: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Automation & Audio", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Shizuku UID 2000: ${shizukuStatus.name} (features degrade gracefully when stopped).",
            color = if (shizukuStatus == ShizukuStatus.READY) Emerald else TextMuted,
            fontSize = 12.sp,
        )

        WaveStudioCard(
            app = app,
            settings = settings,
            onSimulateFullSequence = onSimulateFullSequence,
        )

        GlassCard {
            Text("Idle ANC Kill + Auto-Disconnect", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Sends B185 ANC Off → waits up to 1.5s ACK → disconnects only Buds 2a. Remaining: ${idleRemainingMs / 60000}m ${(idleRemainingMs / 1000) % 60}s",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            ToggleRow("Enable Idle Shutoff", settings.idleShutoffEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(idleShutoffEnabled = v) } }
            }
            Text("Silence Timer: ${settings.idleShutoffMinutes} min", color = TextPrimary, fontSize = 13.sp)
            Slider(
                value = settings.idleShutoffMinutes.toFloat(),
                onValueChange = { m -> scope.launch { app.preferences.update { it.copy(idleShutoffMinutes = m.toInt()) } } },
                valueRange = 5f..45f,
            )
        }

        GlassCard {
            Text("Shizuku & Link Guards", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            ToggleRow("Nothing X Conflict Guard (force-stop before SPP)", settings.nothingXConflictGuard) { v ->
                scope.launch { app.preferences.update { it.copy(nothingXConflictGuard = v) } }
            }
            ToggleRow("VoIP Stereo Saver (disable HFP mic)", settings.voipHfpLockEnabled) { v ->
                app.toggleVoipLock(v)
            }
            ToggleRow("Low-Battery ANC Guard (< ${settings.lowBatteryAncThresholdPct}%)", settings.lowBatteryAncGuardEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(lowBatteryAncGuardEnabled = v) } }
            }
            ToggleRow("Walk-Away RSSI Alert (${settings.walkAwayRssiThresholdDbm} dBm)", settings.walkAwayRssiAlertEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(walkAwayRssiAlertEnabled = v) } }
            }
            ToggleRow("Android 16 Live Updates Notification Pill", settings.liveUpdateNotificationEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(liveUpdateNotificationEnabled = v) } }
            }
        }

        GlassCard {
            Text("System Audio Polish", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            ToggleRow("10-Band AutoEQ (Buds 2a Bass-Tame Preset)", settings.autoEqEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(autoEqEnabled = v) } }
            }
            ToggleRow("Night Dialogue Compressor", settings.nightDialogueCompressorEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(nightDialogueCompressorEnabled = v) } }
            }
            ToggleRow("Tablet-Mic Conversation Awareness (local VAD)", settings.conversationAwarenessEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(conversationAwarenessEnabled = v) } }
            }
            Spacer(Modifier.height(8.dp))
            var absDisabled by remember { mutableStateOf(app.audioPolish.isAbsoluteVolumeDisabled()) }
            FilledTonalButton(
                onClick = {
                    val target = !absDisabled
                    scope.launch {
                        val ok = app.audioPolish.trySetAbsoluteVolumeDisabledDirect(target) ||
                            app.shizukuBridge.setDisableAbsoluteVolume(target)
                        if (ok) absDisabled = target
                    }
                },
            ) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (absDisabled) "Disable Absolute Vol: ON" else "Disable Absolute Vol: OFF", fontSize = 12.sp)
            }
        }

        GlassCard {
            Text("Pop-up Customizer", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            ToggleRow("BLE Fast Pair 0xFE2C Instant Wake-Up", settings.bleFastPairScanEnabled) { v ->
                scope.launch { app.preferences.update { it.copy(bleFastPairScanEnabled = v) } }
            }
            ToggleRow("Compact Top Pill in Fullscreen Apps", settings.popupCompactOnFullscreen) { v ->
                scope.launch { app.preferences.update { it.copy(popupCompactOnFullscreen = v) } }
            }
            Text("Auto-Dismiss: ${settings.popupAutoDismissSeconds}s", color = TextPrimary, fontSize = 13.sp)
            Slider(
                value = settings.popupAutoDismissSeconds.toFloat(),
                onValueChange = { s -> scope.launch { app.preferences.update { it.copy(popupAutoDismissSeconds = s.toInt()) } } },
                valueRange = 0f..12f,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickCustomGlb) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Custom .glb Override", fontSize = 12.sp)
                }
                if (settings.customModelUri != null) {
                    OutlinedButton(onClick = { scope.launch { app.preferences.update { it.copy(customModelUri = null) } } }) {
                        Text("Reset Built-in", fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Screen-off Volume Up + Down ANC Chord: enable in Accessibility Settings.",
                color = TextMuted,
                fontSize = 12.sp,
            )
            OutlinedButton(onClick = { PermissionDeepLinks.openAccessibilityChord(context) }) {
                Text("Open Accessibility Settings (Auto-Highlight)", fontSize = 12.sp)
            }
        }

        GlassCard {
            Text("Per-App Rules (Codec / EQ / VoIP Lock)", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            settings.parsedRules().forEach { rule ->
                Text(
                    "• ${rule.label} (${rule.packageName}) → Codec=${rule.codecMode}, EQ=${rule.eqPreset}, VoIP Lock=${rule.voipHfpLock}",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsScreen(
    app: CmfCompanionApp,
    telemetry: BudsTelemetryState,
    settings: AppSettings,
    shizukuStatus: ShizukuStatus,
    logs: List<PacketLogEntry>,
    onRequestPermissions: () -> Unit,
    onStartCompanionPairing: () -> Unit,
    onExportLogsZip: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableIntStateOf(0) }

    // Automatically re-check ALL permissions & Shizuku every time the user returns from Settings!
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                app.shizukuBridge.refreshStatus()
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permStatus = remember(refreshTick, settings.companionAssociationId, shizukuStatus) {
        PermissionStatusSnapshot.capture(context, settings, shizukuStatus)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Setup & Packet Lab", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("Auto-refreshes on return · Zero INTERNET permission · LogFox: CMFBuds2a_RFCOMM", color = TextMuted, fontSize = 12.sp)
                }
                FilledTonalButton(
                    onClick = {
                        app.shizukuBridge.refreshStatus()
                        refreshTick++
                    },
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Recheck", fontSize = 12.sp)
                }
            }
        }

        item {
            GlassCard {
                Text("Guided Permissions & HyperOS Setup", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Each button jumps straight to the exact Settings row and highlights what to toggle.",
                    color = TextMuted,
                    fontSize = 11.5.sp,
                )
                Spacer(Modifier.height(8.dp))
                CheckRow("Bluetooth Connect & Scan", permStatus.bluetoothConnect && permStatus.bluetoothScan) {
                    if (!permStatus.bluetoothConnect || !permStatus.bluetoothScan) onRequestPermissions()
                    else PermissionDeepLinks.openAppInfoRestrictedSettings(context)
                }
                CheckRow("Notifications (Live Updates Pill)", permStatus.notifications) {
                    if (!permStatus.notifications) onRequestPermissions()
                    else PermissionDeepLinks.openAppNotifications(context)
                }
                CheckRow("Allow Restricted Settings (App Info ⋮ menu)", permStatus.overlay) {
                    PermissionDeepLinks.openAppInfoRestrictedSettings(context)
                }
                CheckRow("Display Over Other Apps (Floating Pop-up)", permStatus.overlay) {
                    PermissionDeepLinks.openDisplayOverOtherApps(context)
                }
                CheckRow("Unrestricted Battery Optimization", permStatus.batteryUnrestricted) {
                    PermissionDeepLinks.openUnrestrictedBattery(context)
                }
                CheckRow("HyperOS Autostart (Keep background alive)", permStatus.batteryUnrestricted) {
                    PermissionDeepLinks.openHyperOsAutostart(context)
                }
                CheckRow("Usage Access (Per-App Codec/EQ Rules)", permStatus.usageAccess) {
                    PermissionDeepLinks.openUsageAccess(context)
                }
                CheckRow("Volume Up+Down ANC Chord (Accessibility)", permStatus.accessibilityChord) {
                    PermissionDeepLinks.openAccessibilityChord(context)
                }
                CheckRow("Companion Device Presence (ID ${settings.companionAssociationId})", permStatus.companionPresence, onStartCompanionPairing)
                CheckRow("Shizuku UID 2000 (${shizukuStatus.name})", permStatus.shizukuReady) {
                    app.shizukuBridge.refreshStatus()
                    app.shizukuBridge.requestPermission()
                    refreshTick++
                }
            }
        }

        item {
            GlassCard {
                Text("B185 Protocol & Compatibility", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                ToggleRow("Accept any valid 55 60 / 55 20 B185 header (fallback)", settings.acceptAnyValidB185Header) { v ->
                    scope.launch { app.preferences.update { it.copy(acceptAnyValidB185Header = v) } }
                }
                ToggleRow("Enable Experimental Writes (Find My Ring 0xF002)", settings.experimentalWritesEnabled) { v ->
                    scope.launch { app.preferences.update { it.copy(experimentalWritesEnabled = v) } }
                }
                var allowlistDraft by remember(settings.customModelIdAllowlist) { mutableStateOf(settings.customModelIdAllowlist) }
                OutlinedTextField(
                    value = allowlistDraft,
                    onValueChange = {
                        allowlistDraft = it
                        scope.launch { app.preferences.update { s -> s.copy(customModelIdAllowlist = it) } }
                    },
                    label = { Text("Model ID Allowlist (comma-separated hex)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Safe Read-Only Opcode Scanner", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            telemetry.scanProgress ?: "Probes 0xC000..0xC0FF (rate-limited, zero writes)",
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                    if (telemetry.scanProgress == null) {
                        FilledTonalButton(onClick = { app.rfcommClient.startReadOnlyOpcodeScan() }) {
                            Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan", fontSize = 12.sp)
                        }
                    } else {
                        OutlinedButton(onClick = { app.rfcommClient.stopOpcodeScan() }) {
                            Text("Stop", fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onExportLogsZip) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export ZIP", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { app.rfcommClient.clearLogs() }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear", fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            Text("Live Packet Console (${logs.size})", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }

        items(logs.asReversed()) { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ZincSurface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    entry.direction,
                    color = when (entry.direction) {
                        "TX" -> Color(0xFF60A5FA)
                        "RX" -> Emerald
                        else -> TextMuted
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("${entry.commandHex} · ${entry.summary}", color = TextPrimary, fontSize = 11.5.sp)
                    if (entry.rawHex.isNotEmpty()) {
                        Text(entry.rawHex, color = TextMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, ZincCardBorder, RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = ZincSurface),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.50f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(text, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun MetricTile(label: String, value: String, sub: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, color = TextMuted, fontSize = 11.sp)
        Text(value, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(sub, color = Emerald, fontSize = 10.sp)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CheckRow(label: String, ok: Boolean, onAction: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onAction() }
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = if (ok) Emerald else Color(0xFFFBBF24),
            modifier = Modifier.size(18.dp),
        )
        Text(label, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(if (ok) "OK" else "Set up", color = if (ok) Emerald else Color(0xFF60A5FA), fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
