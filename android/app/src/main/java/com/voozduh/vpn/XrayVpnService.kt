package com.voozduh.vpn

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.voozduh.core.xraycore.Xraycore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class XrayVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // старт и стоп выполняются строго по очереди: стоп во время подключения дождётся его и всё закроет
    @OptIn(ExperimentalCoroutinesApi::class)
    private val serial = Dispatchers.IO.limitedParallelism(1)
    private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false
    @Volatile private var stopRequested = false
    // сторож: проверяет туннель и пересоздаёт его, если соединения «зависли» или сменилась сеть
    private var watchdog: Job? = null
    private var pendingReconnect: Job? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var hasNetwork = true
    @Volatile private var lastReconnect = 0L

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
                watchNetwork()
                startWatchdog()
            } catch (e: Exception) {
                Log.e(TAG, "start failed", e)
                cleanup()
                VpnState.set(VpnStatus.Failed(e.message ?: e.toString()))
                stopSelf()
            }
        }
    }

    /**
     * Перезапускает ядро Xray на том же TUN — то же, что выкл/вкл, но VPN-интерфейс в системе не трогается
     * (пересоздание интерфейса сбрасывает сеть у всех приложений). Дескриптор TUN ядро не закрывает
     * (AndroidTun.Close в Xray пустой), поэтому новое ядро просто подхватывает тот же fd.
     */
    private fun reconnect(reason: String, force: Boolean = false) {
        pendingReconnect?.cancel()
        pendingReconnect = scope.launch {
            delay(RECONNECT_DEBOUNCE_MS) // сеть при переключении «дребезжит» — ждём, пока успокоится
            launch(serial) {
                val pfd = tun
                if (!running || stopRequested || pfd == null) return@launch
                val now = System.currentTimeMillis()
                if (!force && now - lastReconnect < MIN_RECONNECT_GAP_MS) return@launch // по пробе — не чаще раза в минуту
                lastReconnect = now
                Log.w(TAG, "restart core: $reason")
                try {
                    val server = Store(this@XrayVpnService).profile?.server ?: error(getString(R.string.err_no_access))
                    Xraycore.start(ConfigBuilder.build(server), pfd.fd) // Start сам останавливает прежнее ядро
                } catch (e: Exception) {
                    Log.e(TAG, "restart failed", e)
                    cleanup()
                    VpnState.set(VpnStatus.Failed(e.message ?: e.toString()))
                    VpnTileService.refresh(this@XrayVpnService)
                    stopSelf()
                }
            }.join()
        }
    }

    /**
     * Раз в [CHECK_EVERY_MS] проверяет туннель; две неудачи подряд — перезапуск ядра.
     * Действует, только если проба хоть раз прошла с момента подключения: сломанная проба не должна
     * дёргать рабочий туннель.
     */
    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            var fails = 0
            var probeWorks = false
            while (isActive) {
                delay(if (fails == 0) CHECK_EVERY_MS else RETRY_MS)
                if (!running || stopRequested || !hasNetwork) { fails = 0; continue }
                val ok = runCatching { Xraycore.probe(PROBE_URL, PROBE_TIMEOUT_MS) in 200..399 }.getOrDefault(false)
                if (ok) probeWorks = true
                fails = if (ok) 0 else fails + 1
                // ключи могли отозвать (вход на другом устройстве сверх лимита, «Новые ключи») — проверяем сразу,
                // чтобы не показывать «ПОДКЛЮЧЕНО», когда сервер уже не пускает
                if (!ok) accessRevoked()?.let { msg -> revoke(msg); return@launch }
                if (fails >= 2) {
                    fails = 0
                    if (probeWorks) {
                        reconnect("probe failed")
                        pendingReconnect?.join()
                    }
                }
            }
        }
    }

    /** Текст ошибки, если сервер отозвал доступ (401 на профиль); null — доступ есть или сервер недоступен. */
    private fun accessRevoked(): String? {
        val store = Store(this)
        val token = store.token ?: return null
        return try {
            PanelApi(store.server).profile(token)
            null
        } catch (e: ApiException) {
            if (e.code == 401) e.message else null
        }
    }

    private fun revoke(message: String) {
        scope.launch(serial) {
            cleanup()
            VpnState.set(VpnStatus.Failed(message))
            VpnTileService.refresh(this@XrayVpnService)
            stopSelf()
        }
    }

    /** Смена сети (Wi-Fi ↔ мобильная): соединения ядра через старую сеть мертвы — перезапускаем ядро. */
    private fun watchNetwork() {
        if (netCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null   // приложение вне VPN, поэтому это физическая сеть
            override fun onAvailable(network: Network) {
                // свой же VPN сменой сети не считаем — иначе перезапуск ядра мог бы зациклиться
                if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
                hasNetwork = true
                val prev = last
                last = network
                if (prev != null && prev != network) reconnect("network changed", force = true)
            }
            override fun onLost(network: Network) {
                if (network == last) hasNetwork = false
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }.onSuccess { netCallback = cb }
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
        watchdog?.cancel()
        watchdog = null
        pendingReconnect?.cancel()
        pendingReconnect = null
        netCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        netCallback = null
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
        private const val PROBE_URL = "http://www.gstatic.com/generate_204"
        private const val PROBE_TIMEOUT_MS = 8_000
        private const val CHECK_EVERY_MS = 40_000L
        private const val RETRY_MS = 10_000L
        private const val RECONNECT_DEBOUNCE_MS = 1_500L
        private const val MIN_RECONNECT_GAP_MS = 60_000L

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, XrayVpnService::class.java))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, XrayVpnService::class.java).setAction(ACTION_STOP))
    }
}
