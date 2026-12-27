package com.mijiadirect.coui.tile

import com.mijiadirect.coui.R
import com.mijiadirect.coui.msg
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mijiadirect.coui.core.store.MijiaStore

class MijiaPanelTileService : TileService() {
    override fun onClick() {
        super.onClick()
        TileSlotManager.launchOverlayFromTileSmooth(this, null)
    }

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val auth = MijiaStore.getAuthState(this)
        val devices = MijiaStore.getVisibleDevices(this)
        val online = devices.count { it.isOnline }
        tile.label = getString(R.string.qs_tile_panel_label)
        tile.subtitle = when {
            !auth.isAuthorized -> msg(R.string.ui_signed_out)
            devices.isEmpty() -> msg(R.string.ui_tap_to_sync)
            else -> msg(R.string.ui_online_394, online)
        }
        tile.contentDescription = tile.label.toString() + "，" + tile.subtitle
        tile.state = if (auth.isAuthorized && MijiaStore.isMasterEnabled(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = TileIconRenderer.createSafeFallbackIcon(this, isScene = false)
        tile.updateTile()
    }
}
