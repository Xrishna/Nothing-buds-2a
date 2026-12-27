package com.cmfbuds2a.companion.companion

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.RequiresApi
import com.cmfbuds2a.companion.protocol.B185Protocol
import com.cmfbuds2a.companion.service.BudsSessionService

/**
 * CompanionDeviceManager presence wake-up service (supports API 36 `onDevicePresenceEvent`
 * and API 33–35 `onDeviceAppeared` / `onDeviceDisappeared`, patterned after librebuds).
 */
class BudsCompanionService : CompanionDeviceService() {
    companion object {
        private const val TAG = "CMFBuds2a_Companion"
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        when (event.event) {
            DevicePresenceEvent.EVENT_BT_CONNECTED -> {
                Log.i(TAG, "Companion presence connected (assoc=${event.associationId})")
                BudsSessionService.start(this, triggerPopup = true)
            }
            DevicePresenceEvent.EVENT_BT_DISCONNECTED -> {
                Log.i(TAG, "Companion presence disconnected (assoc=${event.associationId})")
            }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        Log.i(TAG, "onDeviceAppeared: ${associationInfo.displayName}")
        BudsSessionService.start(this, triggerPopup = true)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        Log.i(TAG, "onDeviceDisappeared: ${associationInfo.displayName}")
    }
}

/**
 * Foreground/manifest receiver for ACL_CONNECTED, A2DP connection state changes,
 * BOOT_COMPLETED, and MY_PACKAGE_REPLACED.
 */
class BluetoothEventReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "CMFBuds2a_BtReceiver"
    }

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                BudsSessionService.start(context, triggerPopup = false)
            }
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                val dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                val name = runCatching { dev?.name }.getOrNull().orEmpty()
                if (name.contains("CMF", ignoreCase = true) || name.contains("Buds 2a", ignoreCase = true)) {
                    Log.i(TAG, "ACL connected: $name (${dev?.address})")
                    BudsSessionService.start(context, triggerPopup = true, deviceAddress = dev?.address)
                }
            }
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                val dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                val name = runCatching { dev?.name }.getOrNull().orEmpty()
                if (state == BluetoothProfile.STATE_CONNECTED &&
                    (name.contains("CMF", ignoreCase = true) || name.contains("Buds 2a", ignoreCase = true))
                ) {
                    Log.i(TAG, "A2DP connected: $name (${dev?.address})")
                    BudsSessionService.start(context, triggerPopup = true, deviceAddress = dev?.address)
                }
            }
        }
    }
}

/**
 * Optional low-power hardware-filtered BLE scanner targeting Fast Pair UUID 0xFE2C.
 * Fires an instant debounced "Detecting CMF Buds 2a..." connecting pill the moment the lid opens.
 */
class FastPairBleScanner(
    private val context: Context,
    private val onCaseOpened: (String) -> Unit,
) {
    companion object {
        private const val TAG = "CMFBuds2a_FastPairBLE"
        private const val DEBOUNCE_MS = 12_000L
    }

    private var lastTriggerMs = 0L
    private var scanning = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord?.getServiceData(ParcelUuid(B185Protocol.FAST_PAIR_BLE_UUID)) ?: return
            val hex = data.joinToString("") { "%02X".format(it) }
            val matchedKnown = B185Protocol.KNOWN_B185_MODEL_IDS.any { hex.startsWith(it) || hex.contains(it) }
            if (!matchedKnown) return

            val now = System.currentTimeMillis()
            if (now - lastTriggerMs < DEBOUNCE_MS) return
            lastTriggerMs = now
            Log.i(TAG, "Fast Pair 0xFE2C lid-open detected ($hex)")
            onCaseOpened(hex.take(6))
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (scanning) return
        val btMgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val scanner = btMgr.adapter?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(B185Protocol.FAST_PAIR_BLE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setReportDelay(0)
            .build()
        runCatching {
            scanner.startScan(listOf(filter), settings, callback)
            scanning = true
            Log.i(TAG, "BLE Fast Pair 0xFE2C hardware-filtered scan started")
        }.onFailure {
            Log.w(TAG, "BLE scan failed to start: ${it.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!scanning) return
        val btMgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        runCatching { btMgr.adapter?.bluetoothLeScanner?.stopScan(callback) }
        scanning = false
    }
}
