package com.cmfbuds2a.companion.automation

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "cmf_buds_2a_prefs")

data class PerAppRule(
    val packageName: String,
    val label: String,
    val codecMode: String, // "AAC", "SBC_LOW_LATENCY", "KEEP"
    val eqPreset: String,  // EqPreset name or "KEEP"
    val voipHfpLock: Boolean,
)

data class AppSettings(
    val pairedMacAddress: String? = null,
    val companionAssociationId: Int = -1,
    val acceptAnyValidB185Header: Boolean = true,
    val customModelIdAllowlist: String = "70F8E3,ED5412,509CAE",
    val experimentalWritesEnabled: Boolean = false,
    val nothingXConflictGuard: Boolean = true,
    val bleFastPairScanEnabled: Boolean = true,
    val idleShutoffEnabled: Boolean = true,
    val idleShutoffMinutes: Int = 15,
    val lowBatteryAncGuardEnabled: Boolean = true,
    val lowBatteryAncThresholdPct: Int = 15,
    val walkAwayRssiAlertEnabled: Boolean = false,
    val walkAwayRssiThresholdDbm: Int = -82,
    val voipHfpLockEnabled: Boolean = false,
    val autoEqEnabled: Boolean = false,
    val nightDialogueCompressorEnabled: Boolean = false,
    val conversationAwarenessEnabled: Boolean = false,
    val liveUpdateNotificationEnabled: Boolean = true,
    val popupAutoDismissSeconds: Int = 5,
    val popupCompactOnFullscreen: Boolean = true,
    val customModelUri: String? = null,
    val perAppRulesRaw: String = "com.discord|Discord|KEEP|VOCALS|true;com.whatsapp|WhatsApp|KEEP|VOCALS|true;com.spotify.music|Spotify|AAC|DIRAC|false",
    // Wave & Ripple Studio (v1.2.0)
    val waveSequenceMode: String = WaveSequenceMode.ALT_MONO_PRISM.name,
    val waveMonoEnabled: Boolean = true,
    val wavePrismEnabled: Boolean = true,
    val waveRippleIntervalMs: Int = 500,
    val waveEdgeToEdgeEnabled: Boolean = true,
    val waveDotStyle: String = WaveDotStyle.SILK_SQUARE.name,
    val waveDotPitchDp: Float = 5.4f,
    val wavePrismDispersion: Float = 1.0f,
    val waveClimaxMode: String = WaveConnectedClimax.FOLLOW_LAST.name,
) {
    fun parsedRules(): List<PerAppRule> = perAppRulesRaw.split(";")
        .mapNotNull { entry ->
            val p = entry.split("|")
            if (p.size >= 5 && p[0].isNotBlank()) {
                PerAppRule(p[0], p[1], p[2], p[3], p[4].toBooleanStrictOrNull() ?: false)
            } else null
        }

    fun parsedAllowlist(): Set<String> = customModelIdAllowlist.split(",")
        .map { it.trim().uppercase() }
        .filter { it.isNotEmpty() }
        .toSet()

    fun waveConfig(): WaveSequenceConfig = WaveSequenceConfig(
        mode = runCatching { WaveSequenceMode.valueOf(waveSequenceMode) }.getOrDefault(WaveSequenceMode.ALT_MONO_PRISM),
        monoEnabled = waveMonoEnabled,
        prismEnabled = wavePrismEnabled,
        rippleIntervalMs = waveRippleIntervalMs,
        edgeToEdgeEnabled = waveEdgeToEdgeEnabled,
        dotStyle = runCatching { WaveDotStyle.valueOf(waveDotStyle) }.getOrDefault(WaveDotStyle.SILK_SQUARE),
        dotPitchDp = waveDotPitchDp,
        prismDispersion = wavePrismDispersion,
        climaxMode = runCatching { WaveConnectedClimax.valueOf(waveClimaxMode) }.getOrDefault(WaveConnectedClimax.FOLLOW_LAST),
    )
}

class AppPreferences(private val context: Context) {
    private object Keys {
        val PAIRED_MAC = stringPreferencesKey("paired_mac")
        val ASSOC_ID = intPreferencesKey("assoc_id")
        val ACCEPT_ANY_HDR = booleanPreferencesKey("accept_any_hdr")
        val MODEL_ALLOWLIST = stringPreferencesKey("model_allowlist")
        val EXPERIMENTAL = booleanPreferencesKey("experimental_writes")
        val NOTHING_X_GUARD = booleanPreferencesKey("nothing_x_guard")
        val BLE_SCAN = booleanPreferencesKey("ble_fp_scan")
        val IDLE_ENABLED = booleanPreferencesKey("idle_enabled")
        val IDLE_MINUTES = intPreferencesKey("idle_minutes")
        val LOW_BAT_GUARD = booleanPreferencesKey("low_bat_guard")
        val LOW_BAT_PCT = intPreferencesKey("low_bat_pct")
        val WALK_AWAY = booleanPreferencesKey("walk_away_enabled")
        val WALK_AWAY_DBM = intPreferencesKey("walk_away_dbm")
        val VOIP_LOCK = booleanPreferencesKey("voip_hfp_lock")
        val AUTO_EQ = booleanPreferencesKey("auto_eq_enabled")
        val NIGHT_COMP = booleanPreferencesKey("night_comp_enabled")
        val CONV_AWARE = booleanPreferencesKey("conv_awareness_enabled")
        val LIVE_UPDATE = booleanPreferencesKey("live_update_enabled")
        val POPUP_DISMISS_S = intPreferencesKey("popup_dismiss_s")
        val POPUP_COMPACT_FS = booleanPreferencesKey("popup_compact_fs")
        val CUSTOM_MODEL_URI = stringPreferencesKey("custom_model_uri")
        val PER_APP_RULES = stringPreferencesKey("per_app_rules")
        val WAVE_SEQ_MODE = stringPreferencesKey("wave_seq_mode")
        val WAVE_MONO_ENABLED = booleanPreferencesKey("wave_mono_enabled")
        val WAVE_PRISM_ENABLED = booleanPreferencesKey("wave_prism_enabled")
        val WAVE_INTERVAL_MS = intPreferencesKey("wave_interval_ms")
        val WAVE_EDGE_TO_EDGE = booleanPreferencesKey("wave_edge_to_edge")
        val WAVE_DOT_STYLE = stringPreferencesKey("wave_dot_style")
        val WAVE_DOT_PITCH_DP = androidx.datastore.preferences.core.floatPreferencesKey("wave_dot_pitch_dp")
        val WAVE_DISPERSION = androidx.datastore.preferences.core.floatPreferencesKey("wave_dispersion")
        val WAVE_CLIMAX_MODE = stringPreferencesKey("wave_climax_mode")
    }

    private fun readSettings(p: Preferences): AppSettings {
        val def = AppSettings()
        return AppSettings(
            pairedMacAddress = p[Keys.PAIRED_MAC],
            companionAssociationId = p[Keys.ASSOC_ID] ?: def.companionAssociationId,
            acceptAnyValidB185Header = p[Keys.ACCEPT_ANY_HDR] ?: def.acceptAnyValidB185Header,
            customModelIdAllowlist = p[Keys.MODEL_ALLOWLIST] ?: def.customModelIdAllowlist,
            experimentalWritesEnabled = p[Keys.EXPERIMENTAL] ?: def.experimentalWritesEnabled,
            nothingXConflictGuard = p[Keys.NOTHING_X_GUARD] ?: def.nothingXConflictGuard,
            bleFastPairScanEnabled = p[Keys.BLE_SCAN] ?: def.bleFastPairScanEnabled,
            idleShutoffEnabled = p[Keys.IDLE_ENABLED] ?: def.idleShutoffEnabled,
            idleShutoffMinutes = p[Keys.IDLE_MINUTES] ?: def.idleShutoffMinutes,
            lowBatteryAncGuardEnabled = p[Keys.LOW_BAT_GUARD] ?: def.lowBatteryAncGuardEnabled,
            lowBatteryAncThresholdPct = p[Keys.LOW_BAT_PCT] ?: def.lowBatteryAncThresholdPct,
            walkAwayRssiAlertEnabled = p[Keys.WALK_AWAY] ?: def.walkAwayRssiAlertEnabled,
            walkAwayRssiThresholdDbm = p[Keys.WALK_AWAY_DBM] ?: def.walkAwayRssiThresholdDbm,
            voipHfpLockEnabled = p[Keys.VOIP_LOCK] ?: def.voipHfpLockEnabled,
            autoEqEnabled = p[Keys.AUTO_EQ] ?: def.autoEqEnabled,
            nightDialogueCompressorEnabled = p[Keys.NIGHT_COMP] ?: def.nightDialogueCompressorEnabled,
            conversationAwarenessEnabled = p[Keys.CONV_AWARE] ?: def.conversationAwarenessEnabled,
            liveUpdateNotificationEnabled = p[Keys.LIVE_UPDATE] ?: def.liveUpdateNotificationEnabled,
            popupAutoDismissSeconds = p[Keys.POPUP_DISMISS_S] ?: def.popupAutoDismissSeconds,
            popupCompactOnFullscreen = p[Keys.POPUP_COMPACT_FS] ?: def.popupCompactOnFullscreen,
            customModelUri = p[Keys.CUSTOM_MODEL_URI],
            perAppRulesRaw = p[Keys.PER_APP_RULES] ?: def.perAppRulesRaw,
            waveSequenceMode = p[Keys.WAVE_SEQ_MODE] ?: def.waveSequenceMode,
            waveMonoEnabled = p[Keys.WAVE_MONO_ENABLED] ?: def.waveMonoEnabled,
            wavePrismEnabled = p[Keys.WAVE_PRISM_ENABLED] ?: def.wavePrismEnabled,
            waveRippleIntervalMs = p[Keys.WAVE_INTERVAL_MS] ?: def.waveRippleIntervalMs,
            waveEdgeToEdgeEnabled = p[Keys.WAVE_EDGE_TO_EDGE] ?: def.waveEdgeToEdgeEnabled,
            waveDotStyle = p[Keys.WAVE_DOT_STYLE] ?: def.waveDotStyle,
            waveDotPitchDp = p[Keys.WAVE_DOT_PITCH_DP] ?: def.waveDotPitchDp,
            wavePrismDispersion = p[Keys.WAVE_DISPERSION] ?: def.wavePrismDispersion,
            waveClimaxMode = p[Keys.WAVE_CLIMAX_MODE] ?: def.waveClimaxMode,
        )
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map(::readSettings)

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val current = readSettings(p)
            val next = transform(current)
            next.pairedMacAddress?.let { p[Keys.PAIRED_MAC] = it } ?: p.remove(Keys.PAIRED_MAC)
            p[Keys.ASSOC_ID] = next.companionAssociationId
            p[Keys.ACCEPT_ANY_HDR] = next.acceptAnyValidB185Header
            p[Keys.MODEL_ALLOWLIST] = next.customModelIdAllowlist
            p[Keys.EXPERIMENTAL] = next.experimentalWritesEnabled
            p[Keys.NOTHING_X_GUARD] = next.nothingXConflictGuard
            p[Keys.BLE_SCAN] = next.bleFastPairScanEnabled
            p[Keys.IDLE_ENABLED] = next.idleShutoffEnabled
            p[Keys.IDLE_MINUTES] = next.idleShutoffMinutes
            p[Keys.LOW_BAT_GUARD] = next.lowBatteryAncGuardEnabled
            p[Keys.LOW_BAT_PCT] = next.lowBatteryAncThresholdPct
            p[Keys.WALK_AWAY] = next.walkAwayRssiAlertEnabled
            p[Keys.WALK_AWAY_DBM] = next.walkAwayRssiThresholdDbm
            p[Keys.VOIP_LOCK] = next.voipHfpLockEnabled
            p[Keys.AUTO_EQ] = next.autoEqEnabled
            p[Keys.NIGHT_COMP] = next.nightDialogueCompressorEnabled
            p[Keys.CONV_AWARE] = next.conversationAwarenessEnabled
            p[Keys.LIVE_UPDATE] = next.liveUpdateNotificationEnabled
            p[Keys.POPUP_DISMISS_S] = next.popupAutoDismissSeconds
            p[Keys.POPUP_COMPACT_FS] = next.popupCompactOnFullscreen
            next.customModelUri?.let { p[Keys.CUSTOM_MODEL_URI] = it } ?: p.remove(Keys.CUSTOM_MODEL_URI)
            p[Keys.PER_APP_RULES] = next.perAppRulesRaw
            p[Keys.WAVE_SEQ_MODE] = next.waveSequenceMode
            p[Keys.WAVE_MONO_ENABLED] = next.waveMonoEnabled
            p[Keys.WAVE_PRISM_ENABLED] = next.wavePrismEnabled
            p[Keys.WAVE_INTERVAL_MS] = next.waveRippleIntervalMs
            p[Keys.WAVE_EDGE_TO_EDGE] = next.waveEdgeToEdgeEnabled
            p[Keys.WAVE_DOT_STYLE] = next.waveDotStyle
            p[Keys.WAVE_DOT_PITCH_DP] = next.waveDotPitchDp
            p[Keys.WAVE_DISPERSION] = next.wavePrismDispersion
            p[Keys.WAVE_CLIMAX_MODE] = next.waveClimaxMode
        }
    }
}
