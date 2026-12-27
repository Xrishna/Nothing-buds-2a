package com.cmfbuds2a.companion.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import com.cmfbuds2a.companion.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class ShizukuStatus { NOT_INSTALLED_OR_STOPPED, PERMISSION_REQUIRED, BINDING, READY }

/**
 * Safe Shizuku lifecycle manager compatible with Android 16 forks (`thedjchi/Shizuku`, `ShizukuPlus`).
 * Every feature degrades gracefully when Shizuku is unavailable.
 */
class ShizukuBridge(private val context: Context) {
    companion object {
        private const val TAG = "CMFBuds2a_ShizukuBridge"
        private const val REQUEST_CODE = 1850
    }

    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED_OR_STOPPED)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    @Volatile private var service: IBluetoothPrivilegedService? = null

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, BluetoothPrivilegedService::class.java.name),
    )
        .daemon(false)
        .processNameSuffix("bt_priv")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = IBluetoothPrivilegedService.Stub.asInterface(binder)
            val uid = runCatching { service?.uid }.getOrNull()
            Log.i(TAG, "Bound BluetoothPrivilegedService (uid=$uid)")
            _status.value = ShizukuStatus.READY
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        service = null
        _status.value = ShizukuStatus.NOT_INSTALLED_OR_STOPPED
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == REQUEST_CODE) {
            if (result == PackageManager.PERMISSION_GRANTED) {
                bindIfReady()
            } else {
                _status.value = ShizukuStatus.PERMISSION_REQUIRED
            }
        }
    }

    fun register() {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionListener)
            refreshStatus()
        }.onFailure {
            Log.d(TAG, "Shizuku unavailable: ${it.message}")
            _status.value = ShizukuStatus.NOT_INSTALLED_OR_STOPPED
        }
    }

    fun unregister() {
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionListener)
            if (service != null) {
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
            }
        }
    }

    fun refreshStatus() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            _status.value = ShizukuStatus.NOT_INSTALLED_OR_STOPPED
            return
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) {
            _status.value = ShizukuStatus.PERMISSION_REQUIRED
            return
        }
        if (service != null) {
            _status.value = ShizukuStatus.READY
        } else {
            bindIfReady()
        }
    }

    fun requestPermission() {
        runCatching {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQUEST_CODE)
            } else {
                refreshStatus()
            }
        }
    }

    private fun bindIfReady() {
        if (service != null || _status.value == ShizukuStatus.BINDING) return
        _status.value = ShizukuStatus.BINDING
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure {
            Log.w(TAG, "bindUserService failed: ${it.message}")
            _status.value = ShizukuStatus.PERMISSION_REQUIRED
        }
    }

    suspend fun forceStopNothingX(): Boolean = withContext(Dispatchers.IO) {
        runCatching { service?.forceStopPackage("com.nothing.smartcenter") ?: false }.getOrDefault(false)
    }

    suspend fun disconnectBudsOnly(macAddress: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { service?.disconnectDevice(macAddress) ?: false }.getOrDefault(false)
    }

    suspend fun reconnectBudsOnly(macAddress: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { service?.reconnectDevice(macAddress) ?: false }.getOrDefault(false)
    }

    suspend fun setVoipHfpEnabled(macAddress: String, hfpEnabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        runCatching { service?.setHeadsetProfileEnabled(macAddress, hfpEnabled) ?: false }.getOrDefault(false)
    }

    suspend fun setA2dpCodec(
        macAddress: String,
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        channelMode: Int,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            service?.setA2dpCodecPreference(macAddress, codecType, sampleRate, bitsPerSample, channelMode) ?: false
        }.getOrDefault(false)
    }

    suspend fun isAudioActivelyPlaying(): Boolean? = withContext(Dispatchers.IO) {
        runCatching { service?.isAudioActivelyPlaying }.getOrNull()
    }

    suspend fun readBluetoothDumpsys(): String? = withContext(Dispatchers.IO) {
        runCatching { service?.runShellReadOnly("dumpsys bluetooth_manager") }.getOrNull()
    }

    suspend fun setDisableAbsoluteVolume(disabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        runCatching { service?.setDisableAbsoluteVolume(disabled) ?: false }.getOrDefault(false)
    }

    suspend fun getForegroundPackage(): String? = withContext(Dispatchers.IO) {
        val out = runCatching { service?.runShellReadOnly("dumpsys window windows") }.getOrNull() ?: return@withContext null
        Regex("mCurrentFocus=Window\\{[^ ]+ [^ ]+ ([^/\\s}]+)/").find(out)?.groupValues?.getOrNull(1)
    }
}
