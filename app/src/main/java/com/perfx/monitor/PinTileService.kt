package com.perfx.monitor

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.perfx.monitor.data.Prefs

class PinTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        Prefs.isPinned = !Prefs.isPinned
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        tile.state = if (Prefs.isPinned) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(if (Prefs.isPinned) R.string.tile_pinned else R.string.tile_unpinned)
        tile.updateTile()
    }
}