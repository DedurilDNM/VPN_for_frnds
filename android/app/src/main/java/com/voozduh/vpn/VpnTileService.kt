package com.voozduh.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.app.PendingIntent

/** Плитка в шторке: включить/выключить VPN без открытия приложения. */
class VpnTileService : TileService() {
    override fun onStartListening() = update()

    override fun onClick() {
        if (VpnState.isActive) {
            XrayVpnService.stop(this)
        } else if (VpnService.prepare(this) != null || Store(this).profile?.server == null) {
            openApp()
        } else {
            // Android 12+ может не дать запустить foreground-сервис из плитки — тогда открываем приложение
            try {
                XrayVpnService.start(this)
            } catch (e: IllegalStateException) {
                openApp()
            }
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        tile.state = if (VpnState.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        fun refresh(ctx: Context) =
            requestListeningState(ctx, ComponentName(ctx, VpnTileService::class.java))
    }
}
