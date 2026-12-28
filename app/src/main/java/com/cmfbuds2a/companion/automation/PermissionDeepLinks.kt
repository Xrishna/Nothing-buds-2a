package com.cmfbuds2a.companion.automation

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.cmfbuds2a.companion.shizuku.ShizukuStatus

/**
 * Live runtime permission snapshot refreshed automatically on every `ON_RESUME`,
 * plus direct Android 13–16 & HyperOS 3 Settings deep-links using `:settings:fragment_args_key`
 * so the system auto-scrolls and flashes the exact toggle/app row.
 */
data class PermissionStatusSnapshot(
    val bluetoothConnect: Boolean,
    val bluetoothScan: Boolean,
    val notifications: Boolean,
    val overlay: Boolean,
    val batteryUnrestricted: Boolean,
    val usageAccess: Boolean,
    val microphone: Boolean,
    val accessibilityChord: Boolean,
    val companionPresence: Boolean,
    val shizukuReady: Boolean,
) {
    val bluetoothAndNotificationsOk: Boolean
        get() = bluetoothConnect && bluetoothScan && notifications

    companion object {
        fun capture(
            context: Context,
            settings: AppSettings,
            shizukuStatus: ShizukuStatus,
        ): PermissionStatusSnapshot {
            val pkg = context.packageName
            val pm = context.getSystemService(PowerManager::class.java)
            val appOps = context.getSystemService(AppOpsManager::class.java)
            @Suppress("DEPRECATION")
            val usageAllowed = runCatching {
                appOps?.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    pkg,
                ) == AppOpsManager.MODE_ALLOWED
            }.getOrDefault(false)

            val enabledA11y = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ).orEmpty()
            }.getOrDefault("")
            val chordEnabled = enabledA11y.contains(
                "$pkg/${VolumeChordAccessibilityService::class.java.name}",
                ignoreCase = true,
            ) || enabledA11y.contains("VolumeChordAccessibilityService", ignoreCase = true)

            return PermissionStatusSnapshot(
                bluetoothConnect = isGranted(context, Manifest.permission.BLUETOOTH_CONNECT),
                bluetoothScan = isGranted(context, Manifest.permission.BLUETOOTH_SCAN),
                notifications = isGranted(context, Manifest.permission.POST_NOTIFICATIONS),
                overlay = Settings.canDrawOverlays(context),
                batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(pkg) == true,
                usageAccess = usageAllowed,
                microphone = isGranted(context, Manifest.permission.RECORD_AUDIO),
                accessibilityChord = chordEnabled,
                companionPresence = settings.companionAssociationId >= 0,
                shizukuReady = shizukuStatus == ShizukuStatus.READY,
            )
        }

        private fun isGranted(context: Context, perm: String): Boolean =
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }
}

object PermissionDeepLinks {
    private const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    private const val EXTRA_SHOW_FRAGMENT_ARGUMENTS = ":settings:show_fragment_args"

    private fun Intent.withHighlightKey(key: String): Intent {
        val args = Bundle().apply { putString(EXTRA_FRAGMENT_ARG_KEY, key) }
        putExtra(EXTRA_FRAGMENT_ARG_KEY, key)
        putExtra(EXTRA_SHOW_FRAGMENT_ARGUMENTS, args)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return this
    }

    private fun startFirstWorking(context: Context, intents: List<Intent>) {
        for (intent in intents) {
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return
        }
    }

    fun openAppInfoRestrictedSettings(context: Context) {
        val pkg = context.packageName
        startFirstWorking(
            context,
            listOf(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .withHighlightKey("display_over_other_apps"),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
        )
    }

    fun openDisplayOverOtherApps(context: Context) {
        val pkg = context.packageName
        startFirstWorking(
            context,
            listOf(
                // Opens the app's exact overlay toggle directly and flashes the switch row
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg"))
                    .withHighlightKey(pkg),
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                    .withHighlightKey(pkg),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .withHighlightKey("system_alert_window"),
            ),
        )
    }

    @SuppressLint("BatteryLife")
    fun openUnrestrictedBattery(context: Context) {
        val pkg = context.packageName
        startFirstWorking(
            context,
            listOf(
                // Direct 1-tap system dialog when supported
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                // Fallback: app details battery page or full list highlighted to this app
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .withHighlightKey("battery"),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .withHighlightKey(pkg),
            ),
        )
    }

    fun openHyperOsAutostart(context: Context) {
        val pkg = context.packageName
        startFirstWorking(
            context,
            listOf(
                Intent().apply {
                    component = ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity",
                    )
                    putExtra("package_name", pkg)
                    withHighlightKey(pkg)
                },
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .withHighlightKey("autostart"),
            ),
        )
    }

    fun openUsageAccess(context: Context) {
        val pkg = context.packageName
        startFirstWorking(
            context,
            listOf(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$pkg"))
                    .withHighlightKey(pkg),
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    .withHighlightKey(pkg),
            ),
        )
    }

    fun openAccessibilityChord(context: Context) {
        val pkg = context.packageName
        val serviceId = ComponentName(pkg, VolumeChordAccessibilityService::class.java.name).flattenToString()
        startFirstWorking(
            context,
            listOf(
                // Scrolls directly to & flashes our Volume Chord service inside Accessibility Settings
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .withHighlightKey(serviceId),
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
        )
    }

    fun openAppNotifications(context: Context) {
        val pkg = context.packageName
        startFirstWorking(
            context,
            listOf(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                    .withHighlightKey("allow_notifications"),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
        )
    }
}
