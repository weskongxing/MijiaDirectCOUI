package com.mijiadirect.coui.tile

import android.service.quicksettings.TileService

abstract class BaseDeviceTileService(private val slot: Int) : TileService() {
    override fun onTileAdded() {
        super.onTileAdded()
        TileSlotManager.onDeviceTileAdded(this, slot)
    }

    override fun onTileRemoved() {
        super.onTileRemoved()
        TileSlotManager.onDeviceTileRemoved(this, slot)
    }

    override fun onStartListening() {
        super.onStartListening()
        TileSlotManager.onDeviceTileStartListening(this, slot)
    }

    override fun onClick() {
        super.onClick()
        TileSlotManager.onDeviceTileClick(this, slot)
    }
}

abstract class BaseSceneTileService(private val slot: Int) : TileService() {
    override fun onTileAdded() {
        super.onTileAdded()
        TileSlotManager.onSceneTileAdded(this, slot)
    }

    override fun onTileRemoved() {
        super.onTileRemoved()
        TileSlotManager.onSceneTileRemoved(this, slot)
    }

    override fun onStartListening() {
        super.onStartListening()
        TileSlotManager.onSceneTileStartListening(this, slot)
    }

    override fun onClick() {
        super.onClick()
        TileSlotManager.onSceneTileClick(this, slot)
    }
}
