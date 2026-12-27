package com.cmfbuds2a.companion.shizuku

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method
import kotlin.system.exitProcess

/**
 * Shizuku UserService running as UID 2000 (shell) on Android 16 / HyperOS 3.
 *
 * CRITICAL Android 16 / UID 2000 fix:
 * Never call `BluetoothAdapter.getDefaultAdapter()` blindly inside a shell UserService process
 * because there is no app ActivityThread / ContextImpl attribution source bound. Instead,
 * resolve `IBluetoothManager` directly via `ServiceManager.getService("bluetooth_manager")` /
 * `BluetoothServiceManager` binder proxy reflection and invoke hidden A2DP/Headset profile
 * methods safely targeting ONLY the CMF Buds 2a MAC address (never toggling the global radio).
 */
class BluetoothPrivilegedService : IBluetoothPrivilegedService.Stub() {

    companion object {
        private const val TAG = "CMFBuds2a_Shizuku"
        private const val POLICY_FORBIDDEN = 0
        private const val POLICY_ALLOWED = 100
    }

    override fun getUid(): Int = Process.myUid()

    override fun forceStopPackage(packageName: String): Boolean {
        if (!isSafePackageName(packageName)) return false
        return runShellExitZero("am", "force-stop", packageName)
    }

    override fun disconnectDevice(macAddress: String): Boolean {
        if (!isValidMac(macAddress)) return false
        val a2dpOk = setProfileConnectionPolicy("IBluetoothA2dp", macAddress, POLICY_FORBIDDEN)
        val hfpOk = setProfileConnectionPolicy("IBluetoothHeadset", macAddress, POLICY_FORBIDDEN)
        val discA2dp = invokeProfileMethod("IBluetoothA2dp", "disconnect", macAddress)
        val discHfp = invokeProfileMethod("IBluetoothHeadset", "disconnect", macAddress)
        Log.i(TAG, "disconnectDevice($macAddress) a2dp=$a2dpOk/$discA2dp hfp=$hfpOk/$discHfp")
        return a2dpOk || hfpOk || discA2dp || discHfp
    }

    override fun reconnectDevice(macAddress: String): Boolean {
        if (!isValidMac(macAddress)) return false
        val a2dpOk = setProfileConnectionPolicy("IBluetoothA2dp", macAddress, POLICY_ALLOWED)
        val hfpOk = setProfileConnectionPolicy("IBluetoothHeadset", macAddress, POLICY_ALLOWED)
        val connA2dp = invokeProfileMethod("IBluetoothA2dp", "connect", macAddress)
        val connHfp = invokeProfileMethod("IBluetoothHeadset", "connect", macAddress)
        Log.i(TAG, "reconnectDevice($macAddress) a2dp=$a2dpOk/$connA2dp hfp=$hfpOk/$connHfp")
        return a2dpOk || hfpOk || connA2dp || connHfp
    }

    override fun setHeadsetProfileEnabled(macAddress: String, enabled: Boolean): Boolean {
        if (!isValidMac(macAddress)) return false
        val policy = if (enabled) POLICY_ALLOWED else POLICY_FORBIDDEN
        val policyOk = setProfileConnectionPolicy("IBluetoothHeadset", macAddress, policy)
        val actionOk = if (enabled) {
            invokeProfileMethod("IBluetoothHeadset", "connect", macAddress)
        } else {
            invokeProfileMethod("IBluetoothHeadset", "disconnect", macAddress)
        }
        Log.i(TAG, "setHeadsetProfileEnabled($macAddress, $enabled) policy=$policyOk action=$actionOk")
        return policyOk || actionOk
    }

    @SuppressLint("PrivateApi")
    @Suppress("DEPRECATION")
    override fun setA2dpCodecPreference(
        macAddress: String,
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        channelMode: Int,
    ): Boolean {
        if (!isValidMac(macAddress)) return false
        return try {
            val device = getRemoteDevice(macAddress) ?: return false
            val a2dpProxy = getBluetoothA2dpProxy() ?: return false
            val config = BluetoothCodecConfig.Builder()
                .setCodecType(codecType)
                .setCodecPriority(BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)
                .setSampleRate(sampleRate)
                .setBitsPerSample(bitsPerSample)
                .setChannelMode(channelMode)
                .build()

            val setMethod = a2dpProxy.javaClass.methods.firstOrNull {
                it.name == "setCodecConfigPreference" && it.parameterTypes.size >= 2
            } ?: return false
            when (setMethod.parameterTypes.size) {
                2 -> setMethod.invoke(a2dpProxy, device, config)
                3 -> setMethod.invoke(a2dpProxy, device, config, createShellAttributionSource())
                else -> return false
            }
            Log.i(TAG, "setA2dpCodecPreference($macAddress, codecType=$codecType) OK")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "setA2dpCodecPreference failed: ${t.message}")
            false
        }
    }

    override fun isAudioActivelyPlaying(): Boolean {
        val dump = runShellReadOnly("dumpsys media.audio_flinger")
        return AudioFlingerParser.isA2dpAudioActive(dump)
    }

    override fun runShellReadOnly(command: String): String {
        val allowed = command.startsWith("dumpsys bluetooth_manager") ||
            command.startsWith("dumpsys media.audio_flinger") ||
            command.startsWith("dumpsys activity activities") ||
            command.startsWith("dumpsys window")
        if (!allowed) {
            return "DENIED: command not in read-only allowlist"
        }
        return runShellCapture(command)
    }

    override fun setDisableAbsoluteVolume(disabled: Boolean): Boolean {
        val value = if (disabled) "true" else "false"
        return runShellExitZero("settings", "put", "global", "bluetooth_disable_absolute_volume", value)
    }

    override fun destroy() {
        exitProcess(0)
    }

    // ------------------------------------------------------------------
    // Android 16 / UID 2000 IBluetoothManager binder proxy reflection
    // ------------------------------------------------------------------

    @SuppressLint("PrivateApi")
    private fun getIBluetoothManagerBinder(): Any? {
        // Path 1: ServiceManager.getService("bluetooth_manager")
        runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val getService = sm.getMethod("getService", String::class.java)
            val binder = getService.invoke(null, "bluetooth_manager") as? IBinder
            if (binder != null) {
                val stub = Class.forName("android.bluetooth.IBluetoothManager\$Stub")
                return stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            }
        }
        // Path 2: Android 15/16 BluetoothServiceManager (system/shell)
        runCatching {
            val bsmClass = Class.forName("android.bluetooth.BluetoothServiceManager")
            val bsm = bsmClass.getDeclaredConstructor().newInstance()
            val registerable = bsmClass.getMethod("getBluetoothManagerServiceRegisterer").invoke(bsm)
            val getMethod = registerable.javaClass.getMethod("get")
            val binder = getMethod.invoke(registerable) as? IBinder
            if (binder != null) {
                val stub = Class.forName("android.bluetooth.IBluetoothManager\$Stub")
                return stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            }
        }
        return null
    }

    @SuppressLint("PrivateApi")
    private fun getRemoteDevice(macAddress: String): BluetoothDevice? {
        return runCatching {
            // Construct BluetoothDevice directly from MAC without triggering getDefaultAdapter()
            val ctor = BluetoothDevice::class.java.getDeclaredConstructor(String::class.java)
            ctor.isAccessible = true
            ctor.newInstance(macAddress.uppercase())
        }.getOrElse {
            Log.w(TAG, "BluetoothDevice direct ctor failed: ${it.message}")
            null
        }
    }

    @SuppressLint("PrivateApi")
    private fun createShellAttributionSource(): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val builderClass = Class.forName("android.content.AttributionSource\$Builder")
            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType)
                .newInstance(Process.myUid())
            builderClass.getMethod("setPackageName", String::class.java)
                .invoke(builder, "com.android.shell")
            builderClass.getMethod("build").invoke(builder)
        }.getOrNull()
    }

    @SuppressLint("PrivateApi")
    private fun getBluetoothA2dpProxy(): Any? = getProfileServiceBinder("bluetooth_a2dp", "android.bluetooth.IBluetoothA2dp\$Stub")

    @SuppressLint("PrivateApi")
    private fun getProfileServiceBinder(serviceName: String, stubClassName: String): Any? {
        // Direct system service lookup (works in some OEM builds)
        runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java).invoke(null, serviceName) as? IBinder
            if (binder != null) {
                return Class.forName(stubClassName).getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            }
        }
        // Fallback: ask IBluetoothManager for the active IBluetooth profile binder
        val btMgr = getIBluetoothManagerBinder() ?: return null
        return runCatching {
            val profileId = if (stubClassName.contains("A2dp")) 2 else 1
            val method: Method? = btMgr.javaClass.methods.firstOrNull {
                it.name == "getBluetoothProfile" || it.name == "getProfileService"
            }
            val raw = method?.invoke(btMgr, profileId)
            if (raw is IBinder) {
                Class.forName(stubClassName).getMethod("asInterface", IBinder::class.java).invoke(null, raw)
            } else raw
        }.getOrNull()
    }

    private fun setProfileConnectionPolicy(stubShortName: String, macAddress: String, policy: Int): Boolean {
        val serviceName = if (stubShortName.contains("A2dp")) "bluetooth_a2dp" else "bluetooth_headset"
        val stubClass = "android.bluetooth.$stubShortName\$Stub"
        val device = getRemoteDevice(macAddress) ?: return false
        val proxy = getProfileServiceBinder(serviceName, stubClass) ?: return false
        return runCatching {
            val m = proxy.javaClass.methods.firstOrNull {
                it.name == "setConnectionPolicy" && it.parameterTypes.size >= 2
            } ?: return@runCatching false
            val res = when (m.parameterTypes.size) {
                2 -> m.invoke(proxy, device, policy)
                3 -> m.invoke(proxy, device, policy, createShellAttributionSource())
                else -> false
            }
            res as? Boolean ?: true
        }.getOrElse {
            Log.w(TAG, "setConnectionPolicy($stubShortName) failed: ${it.message}")
            false
        }
    }

    private fun invokeProfileMethod(stubShortName: String, methodName: String, macAddress: String): Boolean {
        val serviceName = if (stubShortName.contains("A2dp")) "bluetooth_a2dp" else "bluetooth_headset"
        val stubClass = "android.bluetooth.$stubShortName\$Stub"
        val device = getRemoteDevice(macAddress) ?: return false
        val proxy = getProfileServiceBinder(serviceName, stubClass) ?: return false
        return runCatching {
            val m = proxy.javaClass.methods.firstOrNull {
                it.name == methodName && it.parameterTypes.isNotEmpty()
            } ?: return@runCatching false
            val res = when (m.parameterTypes.size) {
                1 -> m.invoke(proxy, device)
                2 -> m.invoke(proxy, device, createShellAttributionSource())
                else -> false
            }
            res as? Boolean ?: true
        }.getOrElse {
            Log.w(TAG, "$methodName($stubShortName) failed: ${it.message}")
            false
        }
    }

    private fun runShellExitZero(vararg cmd: String): Boolean = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        p.waitFor() == 0
    }.getOrDefault(false)

    private fun runShellCapture(command: String): String = runCatching {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val text = BufferedReader(InputStreamReader(p.inputStream)).use { it.readText() }
        p.waitFor()
        text
    }.getOrElse { "ERR: ${it.message}" }

    private fun isValidMac(mac: String): Boolean =
        Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$").matches(mac)

    private fun isSafePackageName(pkg: String): Boolean =
        Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$").matches(pkg)
}

/**
 * Pure Kotlin parser verified against real Redmi Pad Pro 5G (HyperOS 3 / Android 16)
 * `dumpsys media.audio_flinger` output.
 */
object AudioFlingerParser {
    private val ACTIVE_TRACKS_REGEX = Regex("of which\\s+(\\d+)\\s+are active", RegexOption.IGNORE_CASE)

    fun isA2dpAudioActive(dumpsysOutput: String): Boolean {
        if (dumpsysOutput.isBlank()) return false
        val blocks = dumpsysOutput.split("Output thread ")
        for (block in blocks.drop(1)) {
            val isA2dp = block.contains("AUDIO_DEVICE_OUT_BLUETOOTH_A2DP") || block.contains("0x80")
            if (!isA2dp) continue
            val inStandby = Regex("Standby:\\s*yes", RegexOption.IGNORE_CASE).containsMatchIn(block)
            val activeCount = ACTIVE_TRACKS_REGEX.find(block)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            if (!inStandby && activeCount > 0) return true
        }
        return false
    }
}
