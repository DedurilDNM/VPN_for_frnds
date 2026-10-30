package com.voozduh.vpn

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.voozduh.core.xraycore.Xraycore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class XrayVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // старт и стоп выполняются строго по очереди: стоп во время подключения дождётся его и всё закроет
    @OptIn(ExperimentalCoroutinesApi::class)
    private val serial = Dispatchers.IO.limitedParallelism(1)
    private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false
    @Volatile private var stopRequested = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopVpn(startId)
            else -> startVpn()
        }
        return START_NOT_STICKY
    }

    private fun startVpn() {
        if (running || VpnState.status.value is VpnStatus.Connecting) {
            // повторный startForegroundService обязан снова вызвать startForeground
            startForegroundCompat(notification(getString(if (running) R.string.status_connected else R.string.status_connecting)))
            return
        }
        stopRequested = false
        VpnState.set(VpnStatus.Connecting)
        startForegroundCompat(notification(getString(R.string.status_connecting)))
        scope.launch(serial) {
            try {
                val server = Store(this@XrayVpnService).profile?.server
                    ?: error(getString(R.string.err_no_access))
                val pfd = openTun()
                tun = pfd
                if (stopRequested) return@launch cleanup()
                Xraycore.start(ConfigBuilder.build(server), pfd.fd)
                running = true
                if (stopRequested) return@launch cleanup()
                VpnState.set(VpnStatus.Connected(System.currentTimeMillis()))
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, notification(getString(R.string.status_connected)))
                VpnTileService.refresh(this@XrayVpnService)
            } catch (e: Exception) {
                Log.e(TAG, "start failed", e)
                cleanup()
                VpnState.set(VpnStatus.Failed(e.message ?: e.toString()))
                stopSelf()
            }
        }
    }

    private fun openTun(): ParcelFileDescriptor {
        if (prepare(this) != null) error(getString(R.string.err_vpn_permission))
        val b = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(ConfigBuilder.MTU)
            .addAddress(ConfigBuilder.TUN_ADDRESS4, 30)
            .addAddress(ConfigBuilder.TUN_ADDRESS6, 126)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer(ConfigBuilder.DNS)
            // сокеты самого приложения (Xray) идут мимо туннеля — без петли
            .addDisallowedApplication(packageName)
            .setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) b.setMetered(false)
        return b.establish() ?: error(getString(R.string.err_vpn_permission))
    }

    private fun stopVpn(startId: Int = -1) {
        stopRequested = true
        if (VpnState.status.value is VpnStatus.Stopped) {
            stopSelf(startId)
            return
        }
        VpnState.set(VpnStatus.Stopping)
        scope.launch(serial) {
            cleanup()
            VpnState.set(VpnStatus.Stopped)
            VpnTileService.refresh(this@XrayVpnService)
            // stopSelf(startId) не убьёт сервис, если после этого стопа уже пришёл новый старт
            if (startId == -1) stopSelf() else stopSelf(startId)
        }
    }

    @Synchronized
    private fun cleanup() {
        runCatching { Xraycore.stop() } // ядро глобальное в процессе; Stop() идемпотентен
        running = false
        runCatching { tun?.close() }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onRevoke() = stopVpn()

    override fun onDestroy() {
        cleanup()
        if (VpnState.status.value !is VpnStatus.Failed) VpnState.set(VpnStatus.Stopped)
        VpnTileService.refresh(this)
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun notification(text: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, XrayVpnService::class.java).setAction(ACTION_STOP), flags)
        return Notification.Builder(this, App.CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.disconnect), stop).build())
            .build()
    }

    companion object {
        private const val TAG = "VoozduhVpn"
        private const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "com.voozduh.vpn.STOP"

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, XrayVpnService::class.java))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, XrayVpnService::class.java).setAction(ACTION_STOP))
    }
}
