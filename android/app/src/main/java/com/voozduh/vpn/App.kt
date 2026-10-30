package com.voozduh.vpn

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val work = File(filesDir, "box").apply { mkdirs() }
        Libbox.setup(SetupOptions().apply {
            basePath = filesDir.path
            workingPath = work.path
            tempPath = cacheDir.path
            fixAndroidStack = true
        })
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        const val CHANNEL = "vpn"
    }
}
