package com.cmfbuds2a.companion

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.cmfbuds2a.companion.service.BudsSessionService
import com.cmfbuds2a.companion.ui.CompanionDashboardRoot
import kotlinx.coroutines.launch
import java.util.regex.Pattern

private val ZincExpressiveDark = darkColorScheme(
    primary = Color(0xFFEAECEF),
    onPrimary = Color(0xFF111114),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF06281C),
    background = Color(0xFF0A0A0D),
    onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF14151A),
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = Color(0xFF1E2028),
    onSurfaceVariant = Color(0xFF9CA3AF),
)

class MainActivity : ComponentActivity() {
    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        BudsSessionService.start(this, triggerPopup = false)
    }

    private val companionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
            } else null
            val app = application as CmfCompanionApp
            if (info != null) {
                lifecycleScope.launch {
                    app.preferences.update { it.copy(companionAssociationId = info.id) }
                }
                val cdm = getSystemService(CompanionDeviceManager::class.java)
                observeCompanionPresence(cdm, info)
                Toast.makeText(this, "Companion presence enabled!", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val pickGlbLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val app = application as CmfCompanionApp
            lifecycleScope.launch {
                app.preferences.update { it.copy(customModelUri = uri.toString()) }
            }
            Toast.makeText(this, "Custom 3D model override saved", Toast.LENGTH_SHORT).show()
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as CmfCompanionApp
        requestCorePermissions()

        setContent {
            MaterialExpressiveTheme(
                colorScheme = ZincExpressiveDark,
                motionScheme = MotionScheme.expressive(),
            ) {
                CompanionDashboardRoot(
                    app = app,
                    onRequestPermissions = ::requestCorePermissions,
                    onStartCompanionPairing = ::startCompanionAssociation,
                    onPickCustomGlb = { pickGlbLauncher.launch(arrayOf("*/*")) },
                    onExportLogsZip = ::exportAndShareLogsZip,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as CmfCompanionApp).shizukuBridge.refreshStatus()
    }

    private fun requestCorePermissions() {
        val perms = buildList {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionsLauncher.launch(perms.toTypedArray())
    }

    @Suppress("DEPRECATION")
    private fun observeCompanionPresence(cdm: CompanionDeviceManager, info: AssociationInfo) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 36) {
                val reqClass = Class.forName("android.companion.ObservingDevicePresenceRequest\$Builder")
                val builder = reqClass.getDeclaredConstructor().newInstance()
                reqClass.getMethod("setAssociationId", Int::class.javaPrimitiveType).invoke(builder, info.id)
                val req = reqClass.getMethod("build").invoke(builder)
                val reqType = Class.forName("android.companion.ObservingDevicePresenceRequest")
                CompanionDeviceManager::class.java
                    .getMethod("startObservingDevicePresence", reqType)
                    .invoke(cdm, req)
            } else {
                cdm.startObservingDevicePresence(info.deviceMacAddress.toString())
            }
        }.onFailure {
            runCatching { cdm.startObservingDevicePresence(info.deviceMacAddress.toString()) }
        }
    }

    private fun startCompanionAssociation() {
        val cdm = getSystemService(CompanionDeviceManager::class.java) ?: return
        val filter = BluetoothDeviceFilter.Builder()
            .setNamePattern(Pattern.compile(".*(CMF|Buds 2a).*", Pattern.CASE_INSENSITIVE))
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(false)
            .build()

        cdm.associate(
            request,
            mainExecutor,
            object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) {
                    companionLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                }

                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    val app = application as CmfCompanionApp
                    lifecycleScope.launch {
                        app.preferences.update { it.copy(companionAssociationId = associationInfo.id) }
                    }
                    observeCompanionPresence(cdm, associationInfo)
                }

                override fun onFailure(error: CharSequence?) {
                    Toast.makeText(this@MainActivity, "Companion pairing failed: $error", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun exportAndShareLogsZip() {
        val app = application as CmfCompanionApp
        lifecycleScope.launch {
            val zip = app.rfcommClient.exportLogsZip()
            val uri = FileProvider.getUriForFile(this@MainActivity, "${packageName}.diagnostics", zip)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "Share B185 RFCOMM Logs"))
        }
    }
}
