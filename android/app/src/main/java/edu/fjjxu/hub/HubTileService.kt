package edu.fjjxu.hub

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** 参考 GKD「Wake via Quick Settings」：下拉通知栏的快捷设置磁贴一键唤醒常驻服务并重排提醒。 */
class HubTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (KeepAliveService.running || KeepAliveService.enabled(this@HubTileService)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "江夏校园通"
            updateTile()
        }
    }
    override fun onClick() {
        super.onClick()
        runCatching {
            if (KeepAliveService.enabled(this)) KeepAliveService.start(this) else KeepAliveService.start(this)
            reschedule(this)
        }
        qsTile?.apply { state = Tile.STATE_ACTIVE; updateTile() }
    }
}
