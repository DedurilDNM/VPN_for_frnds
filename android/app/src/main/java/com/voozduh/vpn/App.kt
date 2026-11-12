package com.voozduh.vpn

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        com.voozduh.vpn.ui.FrameSource.assets = assets   // кадры 3D-шкафа
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        const val CHANNEL = "vpn"
    }
}
