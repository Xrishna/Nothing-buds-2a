package com.cmfbuds2a.companion.qs

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.cmfbuds2a.companion.CmfCompanionApp
import com.cmfbuds2a.companion.protocol.LinkState

/** Quick Settings Tile 1: Cycle ANC (Noise Cancellation → Transparency → Off). */
class AncCycleTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? CmfCompanionApp ?: return
        app.cycleAncFromSystemAction()
        syncTile()
    }

    private fun syncTile() {
        val app = application as? CmfCompanionApp ?: return
        val state = app.rfcommClient.state.value
        qsTile?.apply {
            this.state = if (state.linkState == LinkState.CONNECTED) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "ANC: ${state.ancMode.shortLabel}"
            updateTile()
        }
    }
}

/** Quick Settings Tile 2: VoIP Stereo Saver (disable HFP mic on Buds 2a to preserve stereo A2DP). */
class VoipLockTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? CmfCompanionApp ?: return
        app.toggleVoipLock(!app.currentSettings.voipHfpLockEnabled)
        syncTile()
    }

    private fun syncTile() {
        val app = application as? CmfCompanionApp ?: return
        val locked = app.currentSettings.voipHfpLockEnabled
        qsTile?.apply {
            state = if (locked) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (locked) "VoIP Lock ON" else "VoIP Lock"
            updateTile()
        }
    }
}

/** Quick Settings Tile 3: Disconnect / Reconnect ONLY the CMF Buds 2a (keeps mouse connected). */
class ConnectionTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? CmfCompanionApp ?: return
        if (app.rfcommClient.state.value.linkState == LinkState.CONNECTED) {
            app.disconnectBudsOnly()
        } else {
            app.reconnectBudsOnly()
        }
        syncTile()
    }

    private fun syncTile() {
        val app = application as? CmfCompanionApp ?: return
        val connected = app.rfcommClient.state.value.linkState == LinkState.CONNECTED
        qsTile?.apply {
            state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (connected) "Buds Connected" else "Reconnect Buds"
            updateTile()
        }
    }
}
