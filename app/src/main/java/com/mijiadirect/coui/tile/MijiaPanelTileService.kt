package com.mijiadirect.coui.tile

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mijiadirect.coui.R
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
            !auth.isAuthorized -> "未登录"
            devices.isEmpty() -> "点击同步"
            else -> "${online}台在线"
        }
        tile.contentDescription = tile.label.toString() + "，" + tile.subtitle
        tile.state = if (auth.isAuthorized && MijiaStore.isMasterEnabled(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = TileIconRenderer.createSafeFallbackIcon(this, isScene = false)
        tile.updateTile()
    }
}
