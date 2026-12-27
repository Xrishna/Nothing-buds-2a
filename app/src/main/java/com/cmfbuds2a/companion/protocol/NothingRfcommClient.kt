package com.cmfbuds2a.companion.protocol

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.cmfbuds2a.companion.protocol.B185PayloadDecoder.toSpacedHex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class LinkState { DISCONNECTED, CONNECTING, SYNCING, CONNECTED, ERROR }

data class PacketLogEntry(
    val timestampMs: Long,
    val direction: String, // "TX", "RX", "SYS"
    val commandHex: String,
    val summary: String,
    val rawHex: String,
)

data class BudsTelemetryState(
    val linkState: LinkState = LinkState.DISCONNECTED,
    val connectedAddress: String? = null,
    val deviceName: String = "CMF Buds 2a",
    val modelId: String? = null,
    val firmware: String? = null,
    val battery: BatteryStatus = BatteryStatus(),
    val ancMode: AncMode = AncMode.OFF,
    val eqPreset: EqPreset = EqPreset.DIRAC,
    val ultraBassEnabled: Boolean = false,
    val ultraBassLevel: Int = 3,
    val lowLatencyEnabled: Boolean = false,
    val dualConnectionEnabled: Boolean = false,
    val lastError: String? = null,
    val lastUpdatedMs: Long = 0L,
    val scanProgress: String? = null,
)

/**
 * Modular Bluetooth Classic RFCOMM engine for CMF by Nothing Buds 2a (B185).
 *
 * - Dynamic SDP lookup on [B185Protocol.SPP_CONTROL_UUID] (never hardcodes RFCOMM channel numbers).
 * - Optional Fast Pair passive read on [B185Protocol.FAST_PAIR_MODEL_UUID].
 * - Accepts any valid `55 60` / `55 20` B185 header by default so unmapped regional batches connect.
 * - Prefers passive `0xE0xx` push notifications over polling.
 * - Logs structured TX/RX hex frames under LogFox tag [TAG] and supports 1-tap offline ZIP export.
 */
class NothingRfcommClient(
    private val context: Context,
    private val bluetoothAdapter: BluetoothAdapter?,
    private val onBatteryTick: ((BatteryStatus, AncMode) -> Unit)? = null,
) {
    companion object {
        const val TAG = "CMFBuds2a_RFCOMM"
        private const val MAX_LOG_ENTRIES = 600
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val opCounter = OpCounter()

    private val _state = MutableStateFlow(BudsTelemetryState())
    val state: StateFlow<BudsTelemetryState> = _state.asStateFlow()

    private val _packetLogs = MutableStateFlow<List<PacketLogEntry>>(emptyList())
    val packetLogs: StateFlow<List<PacketLogEntry>> = _packetLogs.asStateFlow()

    @Volatile private var acceptAnyValidHeader: Boolean = true
    @Volatile private var modelIdAllowlist: Set<String> = B185Protocol.KNOWN_B185_MODEL_IDS
    @Volatile private var experimentalWritesEnabled: Boolean = false

    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var readerJob: Job? = null
    private var scanJob: Job? = null

    private var pendingAckCmd: Int? = null
    private val ackSignal = MutableStateFlow(0)

    fun updateSettings(
        acceptAnyHeader: Boolean = this.acceptAnyValidHeader,
        customAllowlist: Set<String> = this.modelIdAllowlist,
        experimentalEnabled: Boolean = this.experimentalWritesEnabled,
    ) {
        this.acceptAnyValidHeader = acceptAnyHeader
        this.modelIdAllowlist = customAllowlist
        this.experimentalWritesEnabled = experimentalEnabled
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(
        device: BluetoothDevice,
        beforeOpenHook: (suspend () -> Unit)? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        disconnect()
        _state.value = _state.value.copy(
            linkState = LinkState.CONNECTING,
            connectedAddress = device.address,
            deviceName = runCatching { device.name }.getOrNull() ?: "CMF Buds 2a",
            lastError = null,
        )
        logSys("Connecting to ${device.address} via SDP UUIDs")

        // Optional Nothing X conflict guard runs cleanly before opening single-client SPP socket
        beforeOpenHook?.invoke()

        // 1. Passive Fast Pair model ID probe (best-effort, non-fatal if absent)
        val detectedModelId = probeFastPairModelId(device)
        if (detectedModelId != null) {
            _state.value = _state.value.copy(modelId = detectedModelId)
            logSys("Fast Pair Model ID detected: $detectedModelId")
            if (!acceptAnyValidHeader && detectedModelId.uppercase(Locale.US) !in modelIdAllowlist) {
                val msg = "Model ID $detectedModelId not in allowlist (enable fallback to connect)"
                _state.value = _state.value.copy(linkState = LinkState.ERROR, lastError = msg)
                logSys(msg)
                return@withContext false
            }
        }

        // 2. Open primary SPP control socket via dynamic SDP lookup
        val openedSocket = try {
            val s = device.createRfcommSocketToServiceRecord(B185Protocol.SPP_CONTROL_UUID)
            s.connect()
            s
        } catch (e: IOException) {
            val fallback = try {
                logSys("Primary SPP connect failed (${e.message}), trying insecure SDP socket")
                val s2 = device.createInsecureRfcommSocketToServiceRecord(B185Protocol.SPP_CONTROL_UUID)
                s2.connect()
                s2
            } catch (e2: IOException) {
                val msg = "RFCOMM SDP connect failed: ${e2.message}"
                _state.value = _state.value.copy(linkState = LinkState.ERROR, lastError = msg)
                logSys(msg)
                return@withContext false
            }
            fallback
        }

        socket = openedSocket
        inputStream = openedSocket.inputStream
        outputStream = openedSocket.outputStream
        opCounter.reset()

        _state.value = _state.value.copy(linkState = LinkState.SYNCING)
        startReaderLoop()

        // 3. Initial B185 connect read sequence (paced gently, no polling afterward)
        runInitialSync()
        _state.value = _state.value.copy(
            linkState = LinkState.CONNECTED,
            lastUpdatedMs = System.currentTimeMillis(),
        )
        logSys("B185 RFCOMM synced; listening passively for 0xE0xx pushes")
        true
    }

    @SuppressLint("MissingPermission")
    private fun probeFastPairModelId(device: BluetoothDevice): String? {
        return try {
            device.createRfcommSocketToServiceRecord(B185Protocol.FAST_PAIR_MODEL_UUID).use { fpSocket ->
                fpSocket.connect()
                val buf = ByteArray(7)
                val n = fpSocket.inputStream.read(buf)
                if (n == 7) B185PayloadDecoder.decodeFastPairModelId(buf) else null
            }
        } catch (e: Exception) {
            Log.d(TAG, "Fast Pair model probe skipped: ${e.message}")
            null
        }
    }

    private fun startReaderLoop() {
        val stream = inputStream ?: return
        val parser = B185FrameParser(acceptAnyHeaderByte1 = acceptAnyValidHeader)
        readerJob?.cancel()
        readerJob = scope.launch {
            val readBuf = ByteArray(512)
            while (isActive) {
                val n = try {
                    stream.read(readBuf)
                } catch (e: IOException) {
                    if (isActive) {
                        logSys("Socket closed: ${e.message}")
                        _state.value = _state.value.copy(
                            linkState = LinkState.DISCONNECTED,
                            lastError = e.message,
                        )
                    }
                    break
                }
                if (n <= 0) break
                val frames = parser.push(readBuf, n)
                frames.forEach(::handleInboundFrame)
            }
        }
    }

    private fun handleInboundFrame(frame: RawSppFrame) {
        val cmdHex = "0x%04X".format(frame.commandId)
        val summary = when (frame.commandId) {
            B185Protocol.CMD_BATTERY_REPLY, B185Protocol.CMD_BATTERY_PUSH -> {
                val bat = B185PayloadDecoder.decodeBattery(frame.payload)
                if (bat != null) {
                    _state.value = _state.value.copy(
                        battery = bat,
                        lastUpdatedMs = System.currentTimeMillis(),
                    )
                    onBatteryTick?.invoke(bat, _state.value.ancMode)
                }
                "Battery ${if (frame.commandId == B185Protocol.CMD_BATTERY_PUSH) "PUSH" else "REPLY"}: " +
                    "L=${bat?.left?.percent ?: "?"}% R=${bat?.right?.percent ?: "?"}% C=${bat?.case?.percent ?: "?"}%"
            }
            B185Protocol.CMD_ANC_REPLY, B185Protocol.CMD_ANC_PUSH, B185Protocol.CMD_ANC_PUSH_ALT -> {
                val mode = B185PayloadDecoder.decodeAnc(frame.payload)
                if (mode != null) {
                    _state.value = _state.value.copy(
                        ancMode = mode,
                        lastUpdatedMs = System.currentTimeMillis(),
                    )
                }
                "ANC ${if (frame.commandId == B185Protocol.CMD_ANC_REPLY) "REPLY" else "PUSH"}: ${mode?.label ?: "raw"}"
            }
            B185Protocol.CMD_EQ_MODE_REPLY -> {
                val eq = B185PayloadDecoder.decodeEqPreset(frame.payload)
                if (eq != null) _state.value = _state.value.copy(eqPreset = eq)
                "EQ Preset: ${eq?.label ?: "unknown"}"
            }
            B185Protocol.CMD_BASS_REPLY -> {
                val bass = B185PayloadDecoder.decodeUltraBass(frame.payload)
                if (bass != null) {
                    _state.value = _state.value.copy(
                        ultraBassEnabled = bass.first,
                        ultraBassLevel = bass.second,
                    )
                }
                "Ultra Bass: ${if (bass?.first == true) "ON" else "OFF"} lvl=${bass?.second ?: "?"}"
            }
            B185Protocol.CMD_LOW_LATENCY_REPLY -> {
                val ll = B185PayloadDecoder.decodeLowLatency(frame.payload)
                if (ll != null) _state.value = _state.value.copy(lowLatencyEnabled = ll)
                "Low Latency: ${if (ll == true) "ON" else "OFF"}"
            }
            B185Protocol.CMD_FIRMWARE_REPLY -> {
                val fw = B185PayloadDecoder.decodeFirmware(frame.payload)
                if (fw != null) _state.value = _state.value.copy(firmware = fw)
                "Firmware: ${fw ?: "invalid"}"
            }
            B185Protocol.CMD_DUAL_CONN_REPLY -> {
                val en = B185PayloadDecoder.decodeDualConnectionEnabled(frame.payload)
                if (en != null) _state.value = _state.value.copy(dualConnectionEnabled = en)
                "Dual Conn: ${if (en == true) "ON" else "OFF"}"
            }
            B185Protocol.CMD_MODEL_ID_REPLY -> "Model ID reply"
            B185Protocol.CMD_ANC_ACK, B185Protocol.CMD_EQ_MODE_ACK,
            B185Protocol.CMD_BASS_ACK, B185Protocol.CMD_LOW_LATENCY_ACK,
            B185Protocol.CMD_DUAL_CONN_ACK, B185Protocol.CMD_UTC_TIME_ACK -> "Write ACK ($cmdHex)"
            else -> "Frame (${frame.payload.size}B, crc=${frame.crcStatus.name})"
        }

        if (pendingAckCmd == frame.commandId) {
            pendingAckCmd = null
            ackSignal.value += 1
        }
        appendLog("RX", cmdHex, summary, frame.rawBytes.toSpacedHex())
    }

    private suspend fun runInitialSync() {
        sendRaw(B185FrameEncoder.batteryRead(opCounter.next()), "0xC007", "Battery Read")
        delay(90)
        sendRaw(B185FrameEncoder.eqModeRead(opCounter.next()), "0xC050", "EQ Mode Read")
        delay(90)
        sendRaw(B185FrameEncoder.firmwareRead(opCounter.next()), "0xC042", "Firmware Read")
        delay(90)
        sendRaw(B185FrameEncoder.setUtcTime(System.currentTimeMillis() / 1000L, opCounter.next()), "0xF00A", "UTC Sync")
        delay(90)
        sendRaw(B185FrameEncoder.lowLatencyRead(opCounter.next()), "0xC041", "Low Latency Read")
        delay(90)
        sendRaw(B185FrameEncoder.ancRead(opCounter.next()), "0xC01E", "ANC Read")
        delay(90)
        sendRaw(B185FrameEncoder.bassRead(opCounter.next()), "0xC04E", "Ultra Bass Read")
        delay(90)
        sendRaw(B185FrameEncoder.dualConnRead(opCounter.next()), "0xC027", "Dual Conn Read")
    }

    suspend fun setAnc(mode: AncMode, waitForAckMs: Long = 0L): Boolean {
        val prev = ackSignal.value
        if (waitForAckMs > 0L) pendingAckCmd = B185Protocol.CMD_ANC_ACK
        val ok = sendRaw(B185FrameEncoder.setAnc(mode, opCounter.next()), "0xF00F", "Set ANC -> ${mode.label}")
        if (ok) _state.value = _state.value.copy(ancMode = mode)
        if (ok && waitForAckMs > 0L) {
            withTimeoutOrNull(waitForAckMs) {
                while (ackSignal.value == prev) delay(25)
            }
        }
        return ok
    }

    suspend fun setEqPreset(preset: EqPreset): Boolean {
        val ok = sendRaw(B185FrameEncoder.setEqPreset(preset, opCounter.next()), "0xF01D", "Set EQ -> ${preset.label}")
        if (ok) _state.value = _state.value.copy(eqPreset = preset)
        return ok
    }

    suspend fun setUltraBass(enabled: Boolean, level: Int): Boolean {
        val clamped = level.coerceIn(1, 5)
        val ok = sendRaw(
            B185FrameEncoder.setUltraBass(enabled, clamped, opCounter.next()),
            "0xF051",
            "Set Ultra Bass -> ${if (enabled) "ON L$clamped" else "OFF L$clamped"}",
        )
        if (ok) _state.value = _state.value.copy(ultraBassEnabled = enabled, ultraBassLevel = clamped)
        return ok
    }

    suspend fun setLowLatency(enabled: Boolean): Boolean {
        val ok = sendRaw(
            B185FrameEncoder.setLowLatency(enabled, opCounter.next()),
            "0xF040",
            "Set Low Latency -> ${if (enabled) "ON" else "OFF"}",
        )
        if (ok) _state.value = _state.value.copy(lowLatencyEnabled = enabled)
        return ok
    }

    suspend fun setDualConnection(enabled: Boolean): Boolean {
        val ok = sendRaw(
            B185FrameEncoder.setDualConnection(enabled, opCounter.next()),
            "0xF01A",
            "Set Dual Conn -> ${if (enabled) "ON" else "OFF"}",
        )
        if (ok) _state.value = _state.value.copy(dualConnectionEnabled = enabled)
        return ok
    }

    /**
     * Experimental Find My Earbuds ring command (`0xF002`).
     * Refuses to transmit unless the user enables Experimental Writes in Debug settings.
     */
    suspend fun setFindMyRingExperimental(isLeft: Boolean, ringing: Boolean): Boolean {
        if (!experimentalWritesEnabled) {
            logSys("Blocked experimental 0xF002 Find My ring (enable Experimental Debug toggle)")
            return false
        }
        return sendRaw(
            B185FrameEncoder.experimentalRingBud(isLeft, ringing, opCounter.next()),
            "0xF002",
            "EXP Ring ${if (isLeft) "L" else "R"} -> ${if (ringing) "ON" else "OFF"}",
        )
    }

    suspend fun refreshBattery() {
        sendRaw(B185FrameEncoder.batteryRead(opCounter.next()), "0xC007", "Manual Battery Read")
    }

    /**
     * Safe Read-Only Opcode Scanner (`0xC000..0xC0FF`, rate-limited at 80ms/probe).
     * Never sends any write (`0xF0xx`) opcode.
     */
    fun startReadOnlyOpcodeScan() {
        if (scanJob?.isActive == true) return
        if (outputStream == null) {
            logSys("Cannot scan: RFCOMM link not connected")
            return
        }
        scanJob = scope.launch {
            logSys("Starting safe read-only opcode scan (0xC000..0xC0FF)")
            for (opcode in 0xC000..0xC0FF) {
                if (!isActive || outputStream == null) break
                _state.value = _state.value.copy(
                    scanProgress = "0x%04X (%d/256)".format(opcode, opcode - 0xC000 + 1),
                )
                sendRaw(
                    B185FrameEncoder.readOnlyProbe(opcode, opCounter.next()),
                    "0x%04X".format(opcode),
                    "Scan Probe",
                )
                delay(80)
            }
            _state.value = _state.value.copy(scanProgress = null)
            logSys("Read-only opcode scan finished")
        }
    }

    fun stopOpcodeScan() {
        scanJob?.cancel()
        scanJob = null
        _state.value = _state.value.copy(scanProgress = null)
    }

    private suspend fun sendRaw(bytes: ByteArray, cmdHex: String, summary: String): Boolean =
        writeMutex.withLock {
            val out = outputStream ?: return@withLock false
            try {
                out.write(bytes)
                out.flush()
                appendLog("TX", cmdHex, summary, bytes.toSpacedHex())
                true
            } catch (e: IOException) {
                logSys("TX failed for $cmdHex: ${e.message}")
                _state.value = _state.value.copy(linkState = LinkState.DISCONNECTED, lastError = e.message)
                false
            }
        }

    fun disconnect() {
        stopOpcodeScan()
        readerJob?.cancel()
        readerJob = null
        runCatching { inputStream?.close() }
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        inputStream = null
        outputStream = null
        socket = null
        if (_state.value.linkState != LinkState.DISCONNECTED) {
            _state.value = _state.value.copy(linkState = LinkState.DISCONNECTED)
            logSys("RFCOMM disconnected")
        }
    }

    fun clearLogs() {
        _packetLogs.value = emptyList()
    }

    /** Updates simulated demo state for UI/Pop-up testing when offline from buds. */
    fun applyDemoState() {
        _state.value = BudsTelemetryState(
            linkState = LinkState.CONNECTED,
            connectedAddress = "DEMO:B1:85:00:00:01",
            deviceName = "CMF Buds 2a",
            modelId = "70F8E3",
            firmware = "1.0.1.60",
            battery = BatteryStatus(
                left = BatteryComponent(90, false),
                right = BatteryComponent(85, false),
                case = BatteryComponent(64, true),
            ),
            ancMode = AncMode.ANC_ON,
            eqPreset = EqPreset.DIRAC,
            ultraBassEnabled = true,
            ultraBassLevel = 5,
            lowLatencyEnabled = false,
            dualConnectionEnabled = true,
            lastUpdatedMs = System.currentTimeMillis(),
        )
    }

    /** Exports live RFCOMM packet logs + current telemetry snapshot to a 1-tap shareable ZIP. */
    suspend fun exportLogsZip(): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val zipFile = File(dir, "cmf_buds_2a_rfcomm_$stamp.zip")
        val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("rfcomm_packets.log"))
            val logBody = buildString {
                appendLine("# CMF Buds 2a (B185) RFCOMM Packet Console Export")
                appendLine("# Model=${_state.value.modelId} FW=${_state.value.firmware}")
                _packetLogs.value.forEach { e ->
                    appendLine("[${timeFmt.format(Date(e.timestampMs))}] ${e.direction} ${e.commandHex} | ${e.summary} | ${e.rawHex}")
                }
            }
            zos.write(logBody.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("state_snapshot.txt"))
            zos.write(_state.value.toString().toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        zipFile
    }

    private fun logSys(message: String) {
        appendLog("SYS", "---", message, "")
    }

    private fun appendLog(dir: String, cmdHex: String, summary: String, rawHex: String) {
        Log.i(TAG, "$dir $cmdHex | $summary${if (rawHex.isNotEmpty()) " | $rawHex" else ""}")
        val entry = PacketLogEntry(
            timestampMs = System.currentTimeMillis(),
            direction = dir,
            commandHex = cmdHex,
            summary = summary,
            rawHex = rawHex,
        )
        val cur = _packetLogs.value
        _packetLogs.value = if (cur.size >= MAX_LOG_ENTRIES) {
            cur.drop(cur.size - MAX_LOG_ENTRIES + 1) + entry
        } else {
            cur + entry
        }
    }
}
