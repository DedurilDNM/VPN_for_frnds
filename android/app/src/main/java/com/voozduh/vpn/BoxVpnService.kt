package com.voozduh.vpn

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.OsConstants
import android.util.Log
import io.nekohasekai.libbox.BoxService
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.NetworkInterface
import io.nekohasekai.libbox.NetworkInterface as BoxInterface
import io.nekohasekai.libbox.Notification as BoxNotification

class BoxVpnService : VpnService(), PlatformInterface {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var box: BoxService? = null
    private var tun: ParcelFileDescriptor? = null
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }
    private var netCallback: ConnectivityManager.NetworkCallback? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopVpn()
            else -> startVpn()
        }
        return START_NOT_STICKY
    }

    private fun startVpn() {
        if (box != null || VpnState.status.value is VpnStatus.Connecting) {
            // повторный startForegroundService обязан снова вызвать startForeground
            startForegroundCompat(notification(getString(if (box != null) R.string.status_connected else R.string.status_connecting)))
            return
        }
        VpnState.set(VpnStatus.Connecting)
        startForegroundCompat(notification(getString(R.string.status_connecting)))
        scope.launch {
            try {
                val server = Store(this@BoxVpnService).profile?.server
                    ?: error(getString(R.string.err_no_access))
                val service = Libbox.newService(ConfigBuilder.build(server), this@BoxVpnService)
                service.start()
                box = service
                VpnState.set(VpnStatus.Connected(System.currentTimeMillis()))
                getSystemService(android.app.NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, notification(getString(R.string.status_connected)))
                VpnTileService.refresh(this@BoxVpnService)
            } catch (e: Exception) {
                Log.e(TAG, "start failed", e)
                cleanup()
                VpnState.set(VpnStatus.Failed(e.message ?: e.toString()))
                stopSelf()
            }
        }
    }

    private fun stopVpn() {
        if (VpnState.status.value is VpnStatus.Stopped) {
            stopSelf()
            return
        }
        VpnState.set(VpnStatus.Stopping)
        scope.launch {
            cleanup()
            VpnState.set(VpnStatus.Stopped)
            VpnTileService.refresh(this@BoxVpnService)
            stopSelf()
        }
    }

    private fun cleanup() {
        runCatching { box?.close() }
        box = null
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
        val stop = PendingIntent.getService(this, 1, Intent(this, BoxVpnService::class.java).setAction(ACTION_STOP), flags)
        return Notification.Builder(this, App.CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.disconnect), stop).build())
            .build()
    }

    // ---------- PlatformInterface (libbox) ----------

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        if (!protect(fd)) error("protect($fd) failed")
    }

    override fun openTun(options: TunOptions): Int {
        if (prepare(this) != null) error("VPN permission missing")
        val b = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(options.getMTU())
            .setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) b.setMetered(false)

        var has4 = false
        var has6 = false
        options.getInet4Address().let { while (it.hasNext()) { val p = it.next(); b.addAddress(p.address(), p.prefix()); has4 = true } }
        options.getInet6Address().let { while (it.hasNext()) { val p = it.next(); b.addAddress(p.address(), p.prefix()); has6 = true } }

        if (options.getAutoRoute()) {
            b.addDnsServer(options.getDNSServerAddress().value)
            var r4 = false
            var r6 = false
            options.getInet4RouteRange().let { while (it.hasNext()) { val p = it.next(); b.addRoute(p.address(), p.prefix()); r4 = true } }
            options.getInet6RouteRange().let { while (it.hasNext()) { val p = it.next(); b.addRoute(p.address(), p.prefix()); r6 = true } }
            if (!r4 && has4) b.addRoute("0.0.0.0", 0)
            if (!r6 && has6) b.addRoute("::", 0)
            options.getIncludePackage().forEach { runCatching { b.addAllowedApplication(it) } }
            options.getExcludePackage().forEach { runCatching { b.addDisallowedApplication(it) } }
        }
        val pfd = b.establish() ?: error("VPN permission revoked")
        tun = pfd
        return pfd.fd
    }

    override fun writeLog(message: String) {
        Log.i(TAG, message)
    }

    override fun useProcFS(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    override fun findConnectionOwner(
        ipProtocol: Int, sourceAddress: String, sourcePort: Int,
        destinationAddress: String, destinationPort: Int,
    ): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("unsupported")
        return cm.getConnectionOwnerUid(
            ipProtocol,
            InetSocketAddress(sourceAddress, sourcePort),
            InetSocketAddress(destinationAddress, destinationPort),
        )
    }

    override fun packageNameByUid(uid: Int): String =
        packageManager.getPackagesForUid(uid)?.firstOrNull() ?: error("unknown uid $uid")

    override fun uidByPackageName(packageName: String): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageUid(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageUid(packageName, 0)
        }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        val handler = Handler(Looper.getMainLooper())
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = update(network)
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = update(network)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(network)
            override fun onLost(network: Network) {
                listener.updateDefaultInterface("", -1, false, false)
            }

            private fun update(network: Network) {
                val name = cm.getLinkProperties(network)?.interfaceName ?: return
                val index = runCatching { NetworkInterface.getByName(name)?.index }.getOrNull() ?: return
                val caps = cm.getNetworkCapabilities(network)
                val expensive = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
                setUnderlyingNetworks(arrayOf(network))
                listener.updateDefaultInterface(name, index, expensive, false)
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cm.registerBestMatchingNetworkCallback(request, cb, handler)
        } else {
            cm.requestNetwork(request, cb, handler)
        }
        netCallback = cb
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        netCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        netCallback = null
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val list = mutableListOf<BoxInterface>()
        for (network in cm.allNetworks) {
            val lp = cm.getLinkProperties(network) ?: continue
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val name = lp.interfaceName ?: continue
            val ni = runCatching { NetworkInterface.getByName(name) }.getOrNull() ?: continue
            list += BoxInterface().apply {
                setName(name)
                setIndex(ni.index)
                setMTU(runCatching { ni.mtu }.getOrDefault(1500))
                setAddresses(Strings(lp.linkAddresses.map { "${it.address.hostAddress?.substringBefore('%')}/${it.prefixLength}" }))
                setDNSServer(Strings(lp.dnsServers.mapNotNull { it.hostAddress }))
                setFlags(linkFlags(ni))
                setType(
                    when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                        else -> Libbox.InterfaceTypeOther
                    }
                )
                setMetered(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            }
        }
        return Interfaces(list.iterator())
    }

    private fun linkFlags(ni: NetworkInterface): Int {
        var f = 0
        runCatching {
            if (ni.isUp) f = f or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            if (ni.isLoopback) f = f or OsConstants.IFF_LOOPBACK
            if (ni.isPointToPoint) f = f or OsConstants.IFF_POINTOPOINT
            if (ni.supportsMulticast()) f = f or OsConstants.IFF_MULTICAST
        }
        return f
    }

    override fun underNetworkExtension(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun readWIFIState(): WIFIState? = null
    override fun clearDNSCache() {}
    override fun sendNotification(notification: BoxNotification) {}

    private class Strings(values: List<String>) : StringIterator {
        private val it = values.iterator()
        private val size = values.size
        override fun len(): Int = size
        override fun hasNext(): Boolean = it.hasNext()
        override fun next(): String = it.next()
    }

    private class Interfaces(private val it: Iterator<BoxInterface>) : NetworkInterfaceIterator {
        override fun hasNext(): Boolean = it.hasNext()
        override fun next(): BoxInterface = it.next()
    }

    companion object {
        private const val TAG = "VoozduhVpn"
        private const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "com.voozduh.vpn.STOP"

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, BoxVpnService::class.java))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, BoxVpnService::class.java).setAction(ACTION_STOP))
    }
}

private fun StringIterator.forEach(action: (String) -> Unit) {
    while (hasNext()) action(next())
}
