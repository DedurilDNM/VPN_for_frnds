package com.voozduh.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.voozduh.vpn.AdminUser
import com.voozduh.vpn.ApiException
import com.voozduh.vpn.AppVersion
import com.voozduh.vpn.ConfigBuilder
import com.voozduh.vpn.Demo
import com.voozduh.vpn.PanelApi
import com.voozduh.vpn.Profile
import com.voozduh.vpn.VpnStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/** Подробный лог ядра (%APPDATA%\VOOZDUH\xray.log, перезаписывается при подключении): видны ошибки связи с сервером. */
private const val LOG_LEVEL = "info"

/** Состояние приложения для Windows — то же, что MainViewModel + XrayVpnService на Android. */
class AppState(private val scope: CoroutineScope, val store: Store = Store()) {
    private val core = XrayCore(store.dir)
    private val proxy = SystemProxy(store.dir)
    private var httpPort = 0
    private var socksPort = 0
    private var watchdog: Job? = null
    /** Закрыть приложение (задаёт окно): нужно, чтобы перезапуститься с правами администратора. */
    var exitApp: () -> Unit = {}
    /** Хост сервера, к которому сейчас проложен маршрут мимо TUN. */
    private var tunServer: String? = null

    var fullTunnel by mutableStateOf(store.fullTunnel)
        private set

    var profile by mutableStateOf(store.profile.takeIf { store.token != null })
        private set
    var server by mutableStateOf(store.server)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var status by mutableStateOf<VpnStatus>(VpnStatus.Stopped)
        private set
    /** Вход отклонён: все места устройств заняты — окно «МЕСТ НЕТ» со списком. */
    var limit by mutableStateOf<List<com.voozduh.vpn.LimitDevice>>(emptyList())
    /** Доступ отозван (сменили пароль/ключи, устройство отключили): табличка «ДОСТУП ЗАКРЫТ». */
    var revoked by mutableStateOf<String?>(null)
        private set
    /** Короткое сообщение о проверке обновлений. */
    var updateNote by mutableStateOf<String?>(null)

    init {
        runCatching { proxy.recoverAfterCrash() }
        refresh()
        if (store.connectAfterRelaunch) {
            store.connectAfterRelaunch = false
            if (profile != null) connect()
        }
    }

    // ---------- вход ----------
    fun login(username: String, password: String) {
        if (busy) return
        if (Demo.matches(username, password)) { error = "Демо есть только на телефоне"; return }
        busy = true
        error = null
        scope.launch {
            try {
                val api = PanelApi(server)
                val name = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("Windows")
                val r = withContext(Dispatchers.IO) { api.login(username.trim(), password, store.deviceId, "windows", name) }
                store.server = api.baseUrl
                store.token = r.token
                store.profile = r.profile
                store.adminToken = r.adminToken
                server = api.baseUrl
                profile = r.profile
                isAdmin = r.adminToken != null
                checkUpdate()
            } catch (e: ApiException) {
                error = e.message
                limit = e.limitDevices
            } finally {
                busy = false
            }
        }
    }

    fun refresh() {
        val token = store.token ?: return
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) { PanelApi(store.server).profile(token) }
                if (store.token != token) return@launch
                store.profile = p
                profile = p
                checkUpdate()
                renewAdmin()
            } catch (e: ApiException) {
                if (e.code == 401 && store.token == token) {
                    disconnect()
                    revoked = e.message
                }
            }
        }
    }

    /** Продлить права админа: иначе через 30 дней без входа раздел «Пользователи» молча пропадал. */
    private fun renewAdmin() {
        val t = store.adminToken ?: return
        scope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { PanelApi(store.server).adminRenew(t) }
                if (store.adminToken == t) store.adminToken = fresh
            } catch (e: ApiException) {
                if (e.code == 401 && store.adminToken == t) { // пароль админа сменили — права пропали, VPN остаётся
                    store.adminToken = null
                    isAdmin = false
                    adminOpen = false
                }
            } catch (_: Exception) {
            }
        }
    }

    fun logout() {
        revoked = null
        disconnect()
        store.logout()
        profile = null
        isAdmin = false
        adminOpen = false
        adminUsers = emptyList()
    }

    // ---------- подключение ----------
    fun toggle() {
        when (status) {
            is VpnStatus.Connected, is VpnStatus.Connecting -> disconnect()
            else -> connect()
        }
    }

    private fun connect() {
        val srv = profile?.server ?: run { status = VpnStatus.Failed("Нет доступа — войди заново"); return }
        status = VpnStatus.Connecting
        scope.launch {
            try {
                if (fullTunnel && !WinTun.isAdmin()) {
                    // TUN-адаптер и маршруты требуют прав администратора — перезапуск через окно UAC
                    store.connectAfterRelaunch = true
                    if (withContext(Dispatchers.IO) { WinTun.relaunchAsAdmin() }) { exitApp(); return@launch }
                    store.connectAfterRelaunch = false
                    throw IllegalStateException("Для режима «Весь трафик» разреши запуск от администратора или выключи его в меню")
                }
                withContext(Dispatchers.IO) {
                    socksPort = XrayCore.freePort()
                    httpPort = XrayCore.freePort()
                    startCore(srv)
                }
                status = VpnStatus.Connected(System.currentTimeMillis())
                startWatchdog()
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { shutdownCore() }
                status = VpnStatus.Failed(e.message ?: e.toString())
            }
        }
    }

    fun disconnect() {
        watchdog?.cancel()
        if (status is VpnStatus.Stopped) return
        status = VpnStatus.Stopping
        shutdownCore()
        status = VpnStatus.Stopped
    }

    /** Выход из приложения: вернуть системный прокси и остановить ядро. */
    fun shutdown() {
        watchdog?.cancel()
        shutdownCore()
    }

    /** Ядро + способ подключения: системный прокси или TUN со своими маршрутами. */
    private fun startCore(srv: com.voozduh.vpn.Server) {
        if (fullTunnel) {
            if (!WinTun.wintunPresent()) throw IllegalStateException("Нет wintun.dll — переустанови приложение")
            val up = WinTun.uplink()
            core.start(ConfigBuilder.buildDesktopTun(srv, socksPort, httpPort, up.alias, LOG_LEVEL), httpPort)
            WinTun.up(srv.host, up)
            tunServer = srv.host
        } else {
            core.start(ConfigBuilder.buildProxy(srv, socksPort, httpPort, LOG_LEVEL), httpPort)
            proxy.enable(httpPort)
        }
    }

    /** Переключатель «Весь трафик» в меню. Если VPN включён — переподключение в новом режиме. */
    fun toggleFullTunnel() {
        fullTunnel = !fullTunnel
        store.fullTunnel = fullTunnel
        if (status is VpnStatus.Connected || status is VpnStatus.Connecting) {
            disconnect()
            connect()
        }
    }

    private fun shutdownCore() {
        runCatching { proxy.disable() }
        core.stop()
        tunServer?.let { WinTun.down(it) }
        tunServer = null
    }

    /** Раз в 40 с проба через локальный прокси; две неудачи — проверить доступ, иначе перезапустить ядро. */
    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch(Dispatchers.IO) {
            var fails = 0
            var probeWorks = false
            while (isActive) {
                delay(if (fails == 0) 40_000L else 10_000L)
                if (status !is VpnStatus.Connected) continue
                val ok = probe()
                if (ok) probeWorks = true
                fails = if (ok) 0 else fails + 1
                if (ok) continue
                // ключи могли отозвать (вход на другом устройстве сверх лимита) — проверяем сразу после первой неудачи
                val revoked = store.token?.let { t ->
                    try { PanelApi(store.server).profile(t); null } catch (e: ApiException) { if (e.code == 401) e.message else null }
                }
                if (revoked != null) {
                    withContext(Dispatchers.Main) { disconnect(); this@AppState.revoked = revoked }
                    return@launch
                }
                if (fails < 2) continue
                fails = 0
                val srv = profile?.server ?: continue
                if (probeWorks || !core.running) runCatching {
                    shutdownCore()
                    startCore(srv)
                }
            }
        }
    }

    private fun probe(): Boolean = runCatching {
        val c = URL("http://www.gstatic.com/generate_204")
            .openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", httpPort))) as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 8_000
        try { c.responseCode in 200..399 } finally { c.disconnect() }
    }.getOrDefault(false)

    // ---------- обновление ----------
    var update by mutableStateOf<AppVersion?>(null)
        private set
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    var updateError by mutableStateOf<String?>(null)
        private set

    fun checkUpdate() {
        val token = store.token ?: return
        scope.launch {
            val v = runCatching { withContext(Dispatchers.IO) { PanelApi(store.server).appVersion(token, "windows") } }.getOrNull()
            update = v?.takeIf { it.code > BuildInfo.versionCode }
        }
    }

    /** «Проверить» в меню: есть новая версия — появится листок «Обновить», нет — сообщение. */
    fun checkUpdateManual() {
        val token = store.token ?: return
        updateNote = "Проверяю…"
        scope.launch {
            val v = runCatching { withContext(Dispatchers.IO) { PanelApi(store.server).appVersion(token, "windows") } }
            update = v.getOrNull()?.takeIf { it.code > BuildInfo.versionCode }
            updateNote = when {
                v.isFailure -> "Нет связи с сервером"
                update != null -> "Вышла версия ${update!!.name}"
                else -> "У тебя последняя версия ✓"
            }
        }
    }

    /** Скачать установщик, проверить SHA-256, запустить его и закрыть приложение (установщик заменит версию). */
    fun startUpdate(exit: () -> Unit) {
        val v = update ?: return
        val token = store.token ?: return
        if (updateProgress != null) return
        updateError = null
        updateProgress = 0f
        scope.launch {
            try {
                // папка приложения в профиле пользователя, а не общая временная — меньше шансов подмены файла
                val file = File(store.dir, "updates/VOOZDUH-${v.name}.exe").also { it.parentFile.mkdirs() }
                var shown = -1
                withContext(Dispatchers.IO) {
                    PanelApi(store.server).downloadWindows(token, v, file) { p ->
                        val pct = (p * 100).toInt()
                        if (pct != shown) { shown = pct; updateProgress = p }
                    }
                }
                // главное: подпись ключом, которого нет на сервере. Без неё не запускаем, даже если хеш совпал
                if (!withContext(Dispatchers.IO) { UpdateSignature.verify(file, v.signature) }) {
                    file.delete()
                    updateError = "Подпись обновления неверна — установка отменена. Напиши в поддержку."
                    return@launch
                }
                shutdown()
                ProcessBuilder(file.absolutePath).start()
                exit()
            } catch (e: ApiException) {
                updateError = e.message
            } catch (e: Exception) {
                updateError = "Не удалось запустить установку: ${e.message}"
            } finally {
                updateProgress = null
            }
        }
    }

    // ---------- админка ----------
    var isAdmin by mutableStateOf(store.adminToken != null && store.token != null)
        private set
    var adminOpen by mutableStateOf(false)
    var adminUsers by mutableStateOf<List<AdminUser>>(emptyList())
        private set
    var adminTraffic by mutableStateOf(0L to 0L)
        private set
    var adminBusy by mutableStateOf(false)
        private set
    var adminError by mutableStateOf<String?>(null)
    var issued by mutableStateOf<Pair<String, String>?>(null)

    fun openAdmin(open: Boolean) {
        adminOpen = open
        if (open) adminLoad()
    }

    fun adminLoad() = adminCall { api, t -> loadUsers(api, t) }

    private fun loadUsers(api: PanelApi, token: String) {
        val o = api.adminOverview(token)
        adminUsers = o.users
        adminTraffic = o.trafficMonth to o.trafficTotal
    }

    fun adminCreate(username: String, password: String, days: Int?, note: String) = adminCall { api, t ->
        val r = api.adminCreate(t, username.trim(), password.trim(), days, note.trim())
        issued = r.user!!.username to r.password!!
        loadUsers(api, t)
    }

    fun adminToggle(u: AdminUser) = adminCall { api, t -> api.adminToggle(t, u.id); loadUsers(api, t) }
    fun adminNewPassword(u: AdminUser) = adminCall { api, t -> issued = u.username to api.adminPassword(t, u.id).password!! }
    fun adminExpiry(u: AdminUser, days: Int?) = adminCall { api, t -> api.adminExpiry(t, u.id, days); loadUsers(api, t) }
    fun adminDevices(u: AdminUser, max: Int) = adminCall { api, t -> api.adminDevices(t, u.id, max); loadUsers(api, t) }
    /** Выданная ссылка: название устройства и адрес подписки. */
    var issuedLink by mutableStateOf<Pair<String, String>?>(null)

    fun adminCreateLink(u: AdminUser, name: String) = adminCall { api, t ->
        val r = api.adminCreateLink(t, u.id, name)
        issuedLink = r.name to r.url
        loadUsers(api, t)
    }

    fun adminQuota(u: AdminUser, gb: Int?) = adminCall { api, t -> api.adminQuota(t, u.id, gb); loadUsers(api, t) }

    fun adminDeleteDevice(u: AdminUser, d: com.voozduh.vpn.AdminDevice) =
        adminCall { api, t -> api.adminDeleteDevice(t, u.id, d.id); loadUsers(api, t) }
    fun adminTrusted(u: AdminUser) = adminCall { api, t -> api.adminTrusted(t, u.id); loadUsers(api, t) }
    fun adminRotate(u: AdminUser) = adminCall { api, t -> api.adminRotate(t, u.id); loadUsers(api, t) }
    fun adminDelete(u: AdminUser) = adminCall { api, t -> api.adminDelete(t, u.id); loadUsers(api, t) }

    /** Текст для отправки другу — на ПК копируется в буфер обмена. */
    fun shareText(username: String, password: String): String =
        "VOOZDUH VPN\nСкачать: ${store.server}/\nЛогин: $username\nПароль: $password"

    private fun adminCall(block: suspend (PanelApi, String) -> Unit) {
        val token = store.adminToken ?: return
        if (adminBusy) return
        adminBusy = true
        adminError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block(PanelApi(store.server), token) }
            } catch (e: ApiException) {
                if (e.code == 401) {
                    store.adminToken = null
                    isAdmin = false
                    adminOpen = false
                }
                adminError = e.message
            } finally {
                adminBusy = false
            }
        }
    }
}
