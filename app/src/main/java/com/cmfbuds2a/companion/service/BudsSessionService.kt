package com.cmfbuds2a.companion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.cmfbuds2a.companion.CmfCompanionApp
import com.cmfbuds2a.companion.MainActivity
import com.cmfbuds2a.companion.R
import com.cmfbuds2a.companion.protocol.AncMode
import com.cmfbuds2a.companion.protocol.BudsTelemetryState
import com.cmfbuds2a.companion.protocol.LinkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Persistent `connectedDevice` foreground service coordinating:
 * - Android 16 Live Updates ongoing notification pill (L/R/Case battery + ANC cycle button)
 * - Automatic RFCOMM reconnection when wake-up events arrive
 */
class BudsSessionService : Service() {
    companion object {
        const val CHANNEL_ID = "cmf_buds_2a_live"
        const val NOTIF_ID = 18501
        const val ACTION_START = "com.cmfbuds2a.companion.ACTION_START"
        const val ACTION_CYCLE_ANC = "com.cmfbuds2a.companion.ACTION_CYCLE_ANC"
        const val EXTRA_TRIGGER_POPUP = "trigger_popup"
        const val EXTRA_DEVICE_ADDRESS = "device_address"

        fun start(context: Context, triggerPopup: Boolean, deviceAddress: String? = null) {
            val intent = Intent(context, BudsSessionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TRIGGER_POPUP, triggerPopup)
                deviceAddress?.let { putExtra(EXTRA_DEVICE_ADDRESS, it) }
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun liveUpdatesSupported(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 36 && runCatching {
                context.packageManager.getPermissionInfo("android.permission.POST_PROMOTED_NOTIFICATIONS", 0)
                true
            }.getOrDefault(false)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundCompat(buildNotification(BudsTelemetryState(), promoted = false))

        val app = application as CmfCompanionApp
        scope.launch {
            app.rfcommClient.state.collectLatest { state ->
                val live = app.currentSettings.liveUpdateNotificationEnabled
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIF_ID, buildNotification(state, promoted = live))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as CmfCompanionApp
        when (intent?.action) {
            ACTION_CYCLE_ANC -> app.cycleAncFromSystemAction()
            else -> {
                val triggerPopup = intent?.getBooleanExtra(EXTRA_TRIGGER_POPUP, false) ?: false
                val addr = intent?.getStringExtra(EXTRA_DEVICE_ADDRESS)
                app.handleWakeup(triggerPopup = triggerPopup, preferredAddress = addr)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "CMF Buds 2a Live Status", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Persistent battery & ANC status pill for CMF Buds 2a (B185)"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(state: BudsTelemetryState, promoted: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cycleAncIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BudsSessionService::class.java).apply { action = ACTION_CYCLE_ANC },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val l = state.battery.left?.percent
        val r = state.battery.right?.percent
        val c = state.battery.case?.percent
        val minBud = state.battery.lowestActiveBudPercent
        val contentText = if (state.linkState == LinkState.CONNECTED) {
            "L ${l ?: "--"}% · R ${r ?: "--"}% · Case ${c ?: "--"}% · ${state.ancMode.shortLabel}"
        } else {
            "Waiting for CMF Buds 2a (B185)…"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_buds)
            .setContentTitle(state.deviceName)
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_qs_anc, "Cycle ANC", cycleAncIntent)

        // Android 16 promoted Live Updates pill chip text (<= 6 chars)
        val built = builder.build()
        if (promoted && state.linkState == LinkState.CONNECTED && minBud != null && liveUpdatesSupported(this)) {
            built.extras.putBoolean("android.requestPromotedOngoing", true)
            built.extras.putCharSequence("android.shortCriticalText", "$minBud%")
            // Also invoke native API 36 setShortCriticalText if available via framework Builder
            runCatching {
                val nativeBuilder = Notification.Builder.recoverBuilder(this, built)
                nativeBuilder.javaClass.getMethod("setShortCriticalText", String::class.java)
                    .invoke(nativeBuilder, "$minBud%")
                return nativeBuilder.build()
            }
        }

        return built
    }
}
