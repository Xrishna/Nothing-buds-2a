package com.cmfbuds2a.companion

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.util.Log
import androidx.room.Room
import com.cmfbuds2a.companion.analytics.BatteryAnalyticsEngine
import com.cmfbuds2a.companion.analytics.BatteryTickEntity
import com.cmfbuds2a.companion.analytics.BudsDatabase
import com.cmfbuds2a.companion.audio.SystemAudioPolish
import com.cmfbuds2a.companion.audio.TabletMicConversationAwareness
import com.cmfbuds2a.companion.automation.AppPreferences
import com.cmfbuds2a.companion.automation.AppSettings
import com.cmfbuds2a.companion.automation.IdleShutoffStateMachine
import com.cmfbuds2a.companion.automation.RfTelemetry
import com.cmfbuds2a.companion.automation.RfTelemetryParser
import com.cmfbuds2a.companion.companion.FastPairBleScanner
import com.cmfbuds2a.companion.popup.PopupOverlayController
import com.cmfbuds2a.companion.popup.PopupPhase
import com.cmfbuds2a.companion.protocol.AncMode
import com.cmfbuds2a.companion.protocol.BatteryStatus
import com.cmfbuds2a.companion.protocol.EqPreset
import com.cmfbuds2a.companion.protocol.LinkState
import com.cmfbuds2a.companion.protocol.NothingRfcommClient
import com.cmfbuds2a.companion.shizuku.ShizukuBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Central offline Application graph wiring:
 * - B185 RFCOMM Engine
 * - Shizuku UID 2000 Privileged Bridge
 * - Room Battery Analytics DB
 * - Idle ANC Kill + Auto-Disconnect State Machine
 * - Per-App Automation Rules & Live RF Telemetry
 * - System Audio Polish (AutoEQ + Night Compressor) & Tablet-Mic Conversation Awareness
 * - Material 3 Expressive Centered Pop-up Overlay Controller
 */
class CmfCompanionApp : Application() {
    companion object {
        private const val TAG = "CMFBuds2a_App"
    }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var preferences: AppPreferences
        private set
    lateinit var database: BudsDatabase
        private set
    lateinit var rfcommClient: NothingRfcommClient
        private set
    lateinit var shizukuBridge: ShizukuBridge
        private set
    lateinit var audioPolish: SystemAudioPolish
        private set
    lateinit var popupController: PopupOverlayController
        private set
    lateinit var fastPairScanner: FastPairBleScanner
        private set

    private lateinit var conversationAwareness: TabletMicConversationAwareness
    private lateinit var idleMachine: IdleShutoffStateMachine

    @Volatile var currentSettings: AppSettings = AppSettings()
        private set

    private val _rfTelemetry = MutableStateFlow(RfTelemetry())
    val rfTelemetry: StateFlow<RfTelemetry> = _rfTelemetry.asStateFlow()

    private val _idleRemainingMs = MutableStateFlow(IdleShutoffStateMachine.DEFAULT_TIMEOUT_MS)
    val idleRemainingMs: StateFlow<Long> = _idleRemainingMs.asStateFlow()

    private var savedAncBeforeSpeech: AncMode? = null
    private var lastAppliedRulePkg: String? = null
    private var lastWakeupMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        database = Room.databaseBuilder(this, BudsDatabase::class.java, "cmf_buds_2a_analytics.db")
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

        val btAdapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        shizukuBridge = ShizukuBridge(this).also { it.register() }
        audioPolish = SystemAudioPolish(this)

        rfcommClient = NothingRfcommClient(
            context = this,
            bluetoothAdapter = btAdapter,
            onBatteryTick = { bat, anc -> recordBatteryTickAndGuards(bat, anc) },
        )

        popupController = PopupOverlayController(this).apply {
            onAncSelected = { mode -> appScope.launch { rfcommClient.setAnc(mode) } }
            onToggleLowLatency = {
                val next = !rfcommClient.state.value.lowLatencyEnabled
                appScope.launch { rfcommClient.setLowLatency(next) }
            }
            onToggleVoipLock = { toggleVoipLock(!currentSettings.voipHfpLockEnabled) }
            onDisconnect = { disconnectBudsOnly() }
            onOpenSettings = {
                startActivity(
                    Intent(this@CmfCompanionApp, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
        }

        fastPairScanner = FastPairBleScanner(this) { modelId ->
            if (currentSettings.bleFastPairScanEnabled && rfcommClient.state.value.linkState == LinkState.DISCONNECTED) {
                showConnectingPill("Detecting CMF Buds 2a ($modelId)…")
            }
        }

        conversationAwareness = TabletMicConversationAwareness(
            onSpeechDetected = {
                val cur = rfcommClient.state.value
                if (cur.linkState == LinkState.CONNECTED && cur.ancMode == AncMode.ANC_ON) {
                    savedAncBeforeSpeech = cur.ancMode
                    appScope.launch { rfcommClient.setAnc(AncMode.TRANSPARENCY) }
                }
            },
            onSilenceTimeout = {
                val restore = savedAncBeforeSpeech ?: return@TabletMicConversationAwareness
                savedAncBeforeSpeech = null
                appScope.launch { rfcommClient.setAnc(restore) }
            },
        )

        idleMachine = IdleShutoffStateMachine(
            clockMs = { System.currentTimeMillis() },
            transport = object : IdleShutoffStateMachine.Transport {
                override suspend fun sendAncOffAndAwaitAck(waitMs: Long): Boolean =
                    rfcommClient.setAnc(AncMode.OFF, waitForAckMs = waitMs)

                override suspend fun disconnectBudsOnly(): Boolean {
                    val mac = currentSettings.pairedMacAddress ?: rfcommClient.state.value.connectedAddress ?: return false
                    rfcommClient.disconnect()
                    return shizukuBridge.disconnectBudsOnly(mac)
                }
            },
        )

        observeSettings()
        startAutomationLoop()
    }

    private fun observeSettings() {
        appScope.launch {
            preferences.settings.collectLatest { settings ->
                currentSettings = settings
                rfcommClient.updateSettings(
                    acceptAnyHeader = settings.acceptAnyValidB185Header,
                    customAllowlist = settings.parsedAllowlist(),
                    experimentalEnabled = settings.experimentalWritesEnabled,
                )
                audioPolish.apply(
                    autoEqEnabled = settings.autoEqEnabled,
                    nightCompressorEnabled = settings.nightDialogueCompressorEnabled,
                )
                if (settings.bleFastPairScanEnabled) fastPairScanner.start() else fastPairScanner.stop()
                if (settings.conversationAwarenessEnabled) conversationAwareness.start() else conversationAwareness.stop()
            }
        }
    }

    private fun startAutomationLoop() {
        appScope.launch {
            val audioMgr = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            while (true) {
                delay(15_000L)
                val state = rfcommClient.state.value
                val connected = state.linkState == LinkState.CONNECTED

                if (connected) {
                    // 1. Live RF Link & Audio Codec telemetry from dumpsys bluetooth_manager
                    val btDump = shizukuBridge.readBluetoothDumpsys()
                    if (!btDump.isNullOrBlank()) {
                        val parsed = RfTelemetryParser.parse(btDump)
                        _rfTelemetry.value = parsed
                        popupController.updateState(codecBadge = parsed.codecName)
                    }

                    // 2. Active audio check (real AudioFlinger active tracks + AudioManager fallback)
                    val activeAudio = shizukuBridge.isAudioActivelyPlaying() ?: audioMgr.isMusicActive
                    val timeoutMs = currentSettings.idleShutoffMinutes.coerceAtLeast(1) * 60_000L
                    idleMachine.onTick(
                        enabled = currentSettings.idleShutoffEnabled,
                        isConnected = true,
                        isAudioActivelyPlaying = activeAudio,
                        currentAncMode = state.ancMode,
                        timeoutOverrideMs = timeoutMs,
                    )
                    _idleRemainingMs.value = idleMachine.remainingSilenceMs

                    // 3. Per-app automation rules (codec / EQ / VoIP HFP Lock)
                    applyForegroundAppRule()
                } else {
                    idleMachine.reset(currentSettings.idleShutoffMinutes.coerceAtLeast(1) * 60_000L)
                    _idleRemainingMs.value = idleMachine.remainingSilenceMs
                }
            }
        }
    }

    private suspend fun applyForegroundAppRule() {
        val pkg = shizukuBridge.getForegroundPackage() ?: return
        if (pkg == lastAppliedRulePkg) return
        val rule = currentSettings.parsedRules().firstOrNull { it.packageName == pkg } ?: return
        lastAppliedRulePkg = pkg
        val mac = currentSettings.pairedMacAddress ?: rfcommClient.state.value.connectedAddress ?: return

        if (rule.eqPreset != "KEEP") {
            runCatching { EqPreset.valueOf(rule.eqPreset) }.getOrNull()?.let { rfcommClient.setEqPreset(it) }
        }
        when (rule.codecMode) {
            "AAC" -> {
                shizukuBridge.setA2dpCodec(mac, 1, 0x1, 0x1, 0x2)
                rfcommClient.setLowLatency(false)
            }
            "SBC_LOW_LATENCY" -> {
                shizukuBridge.setA2dpCodec(mac, 0, 0x1, 0x1, 0x2)
                rfcommClient.setLowLatency(true)
            }
        }
        if (rule.voipHfpLock) {
            shizukuBridge.setVoipHfpEnabled(mac, hfpEnabled = false)
        }
    }

    private fun recordBatteryTickAndGuards(bat: BatteryStatus, anc: AncMode) {
        appScope.launch(Dispatchers.IO) {
            database.batteryTickDao().insert(
                BatteryTickEntity(
                    timestampMs = System.currentTimeMillis(),
                    leftPercent = bat.left?.percent,
                    rightPercent = bat.right?.percent,
                    casePercent = bat.case?.percent,
                    leftCharging = bat.left?.isCharging == true,
                    rightCharging = bat.right?.isCharging == true,
                    caseCharging = bat.case?.isCharging == true,
                    ancModeName = anc.name,
                ),
            )
            // Low-Battery ANC Guard (< 15% configurable)
            val lowest = bat.lowestActiveBudPercent
            if (currentSettings.lowBatteryAncGuardEnabled &&
                lowest != null &&
                lowest < currentSettings.lowBatteryAncThresholdPct &&
                anc != AncMode.OFF
            ) {
                Log.i(TAG, "Low-Battery ANC Guard triggered ($lowest% < ${currentSettings.lowBatteryAncThresholdPct}%)")
                rfcommClient.setAnc(AncMode.OFF)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun handleWakeup(triggerPopup: Boolean, preferredAddress: String? = null) {
        val now = System.currentTimeMillis()
        if (now - lastWakeupMs < 2_500L) return
        lastWakeupMs = now

        val btAdapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        val targetAddr = preferredAddress ?: currentSettings.pairedMacAddress
        val bonded = runCatching { btAdapter.bondedDevices }.getOrNull().orEmpty()
        val device = bonded.firstOrNull {
            (targetAddr != null && it.address.equals(targetAddr, ignoreCase = true)) ||
                runCatching { it.name }.getOrNull()?.contains("CMF", ignoreCase = true) == true ||
                runCatching { it.name }.getOrNull()?.contains("Buds 2a", ignoreCase = true) == true
        } ?: return

        appScope.launch {
            preferences.update { it.copy(pairedMacAddress = device.address) }
            if (triggerPopup) {
                showConnectingPill("Syncing B185…")
            }
            val ok = rfcommClient.connect(
                device = device,
                beforeOpenHook = if (currentSettings.nothingXConflictGuard) {
                    {
                        shizukuBridge.forceStopNothingX()
                        delay(250)
                    }
                } else null,
            )
            if (ok && triggerPopup) {
                showConnectedPopup(compact = false)
            }
        }
    }

    fun showConnectingPill(text: String) {
        popupController.show(
            phase = PopupPhase.CONNECTING_PILL,
            telemetry = rfcommClient.state.value,
            codecBadge = _rfTelemetry.value.codecName,
            estRuntime = null,
            voipLocked = currentSettings.voipHfpLockEnabled,
            autoDismissSeconds = currentSettings.popupAutoDismissSeconds,
            customModelUri = currentSettings.customModelUri,
            statusText = text,
            waveConfig = currentSettings.waveConfig(),
        )
    }

    fun showConnectedPopup(compact: Boolean) {
        val state = rfcommClient.state.value
        val est = state.battery.lowestActiveBudPercent?.let {
            val mins = ((it / if (state.ancMode == AncMode.ANC_ON) 20.0 else 12.5) * 60.0).toInt()
            BatteryAnalyticsEngine.formatDuration(mins)
        }
        popupController.show(
            phase = if (compact) PopupPhase.COMPACT_PILL else PopupPhase.CONNECTED_CARD,
            telemetry = state,
            codecBadge = _rfTelemetry.value.codecName,
            estRuntime = est,
            voipLocked = currentSettings.voipHfpLockEnabled,
            autoDismissSeconds = currentSettings.popupAutoDismissSeconds,
            customModelUri = currentSettings.customModelUri,
            waveConfig = currentSettings.waveConfig(),
        )
    }

    /** Tests both the Connecting Pill -> Connected Card shared-element morph OR Compact Pill mode. */
    fun triggerDemoPopup(compact: Boolean) {
        if (rfcommClient.state.value.linkState != LinkState.CONNECTED) {
            rfcommClient.applyDemoState()
        }
        if (compact) {
            showConnectedPopup(compact = true)
            return
        }
        appScope.launch {
            showConnectingPill("Connecting…")
            delay(1100)
            popupController.updateState(statusText = "Syncing B185…")
            delay(1100)
            showConnectedPopup(compact = false)
        }
    }

    fun cycleAncFromSystemAction() {
        val next = when (rfcommClient.state.value.ancMode) {
            AncMode.ANC_ON -> AncMode.TRANSPARENCY
            AncMode.TRANSPARENCY -> AncMode.OFF
            AncMode.OFF -> AncMode.ANC_ON
        }
        appScope.launch { rfcommClient.setAnc(next) }
    }

    fun toggleVoipLock(enabled: Boolean) {
        appScope.launch {
            preferences.update { it.copy(voipHfpLockEnabled = enabled) }
            val mac = currentSettings.pairedMacAddress ?: rfcommClient.state.value.connectedAddress ?: return@launch
            shizukuBridge.setVoipHfpEnabled(mac, hfpEnabled = !enabled)
        }
    }

    fun disconnectBudsOnly() {
        appScope.launch {
            val mac = currentSettings.pairedMacAddress ?: rfcommClient.state.value.connectedAddress
            rfcommClient.disconnect()
            if (mac != null) shizukuBridge.disconnectBudsOnly(mac)
        }
    }

    fun reconnectBudsOnly() {
        appScope.launch {
            val mac = currentSettings.pairedMacAddress ?: return@launch
            shizukuBridge.reconnectBudsOnly(mac)
            delay(1500)
            handleWakeup(triggerPopup = true, preferredAddress = mac)
        }
    }
}
