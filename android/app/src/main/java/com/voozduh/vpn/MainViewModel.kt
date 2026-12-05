package com.voozduh.vpn

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var profile by mutableStateOf(store.profile.takeIf { store.token != null })
        private set
    var server by mutableStateOf(store.server)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    /** Вход отклонён: все места устройств заняты — окно «МЕСТ НЕТ» со списком. */
    var limit by mutableStateOf<List<LimitDevice>>(emptyList())
    /** Доступ отозван (сменили пароль/ключи, устройство отключили): табличка «ДОСТУП ЗАКРЫТ». */
    var revoked by mutableStateOf<String?>(null)
        private set
    /** Короткое сообщение о проверке обновлений. */
    var updateNote by mutableStateOf<String?>(null)
    /** Импорт с незнакомого сервера ждёт подтверждения пользователя. */
    var pendingImport by mutableStateOf<ImportLink?>(null)
        private set

    init {
        refresh()
    }

    /** Демо-режим живёт только в памяти: ничего не сохраняется, сервер не нужен. */
    var demo by mutableStateOf(false)
        private set

    fun login(username: String, password: String) {
        if (busy) return
        if (Demo.matches(username, password)) {
            demo = true
            error = null
            profile = Demo.profile
            return
        }
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val api = PanelApi(server)
                val r = withContext(Dispatchers.IO) {
                    api.login(username.trim(), password, store.deviceId, "android", android.os.Build.MODEL ?: "")
                }
                save(api.baseUrl, r.token, r.profile)
                store.adminToken = r.adminToken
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

    fun import(link: ImportLink) {
        val trusted = store.server.takeIf { it.isNotBlank() } ?: BuildConfig.PANEL_URL
        if (link.needsConfirmation(trusted)) pendingImport = link else doImport(link)
    }

    fun confirmImport(accept: Boolean) {
        val link = pendingImport ?: return
        pendingImport = null
        if (accept) doImport(link)
    }

    private fun doImport(link: ImportLink) {
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val api = PanelApi(link.server)
                val p = withContext(Dispatchers.IO) { api.profile(link.token) }
                save(api.baseUrl, link.token, p)
            } catch (e: ApiException) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }

    /** Обновить профиль с сервера (срок, ключи). 401 = доступ отозван -> выход. */
    fun refresh() {
        val token = store.token ?: return
        viewModelScope.launch {
            try {
                val p = withContext(Dispatchers.IO) { PanelApi(store.server).profile(token) }
                if (store.token != token) return@launch // за время запроса вышли или вошли заново
                store.profile = p
                profile = p
                checkUpdate()
                renewAdmin()
            } catch (e: ApiException) {
                if (e.code == 401 && store.token == token) {
                    XrayVpnService.stop(getApplication())
                    revoked = e.message // табличка «ДОСТУП ЗАКРЫТ» → «Войти заново»
                }
            }
        }
    }

    /** Продлить права админа: иначе через 30 дней без входа раздел «Пользователи» молча пропадал. */
    private fun renewAdmin() {
        val t = store.adminToken ?: return
        viewModelScope.launch {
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

    // ---------- обновление приложения ----------
    /** Новая версия на сервере (админ загрузил APK с большим номером) — показать «Обновить». */
    var update by mutableStateOf<AppVersion?>(null)
        private set
    /** Доля скачивания 0..1; null — не качаем. */
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    var updateError by mutableStateOf<String?>(null)
        private set

    fun checkUpdate() {
        val token = store.token ?: return
        viewModelScope.launch {
            val v = runCatching { withContext(Dispatchers.IO) { PanelApi(store.server).appVersion(token) } }.getOrNull()
            update = v?.takeIf { it.code > BuildConfig.VERSION_CODE }
        }
    }

    /** «Проверить» в меню: есть новая версия — появится листок «Обновить», нет — сообщение. */
    fun checkUpdateManual() {
        val token = store.token ?: return
        updateNote = "Проверяю…"
        viewModelScope.launch {
            val v = runCatching { withContext(Dispatchers.IO) { PanelApi(store.server).appVersion(token) } }
            update = v.getOrNull()?.takeIf { it.code > BuildConfig.VERSION_CODE }
            updateNote = when {
                v.isFailure -> "Нет связи с сервером"
                update != null -> "Вышла версия ${update!!.name}"
                else -> "У тебя последняя версия ✓"
            }
        }
    }

    /** Скачивает новую версию и открывает системную установку поверх текущей. */
    fun startUpdate() {
        val v = update ?: return
        val token = store.token ?: return
        if (updateProgress != null) return
        val app = getApplication<Application>()
        if (!app.packageManager.canRequestPackageInstalls()) {
            // один раз: Android спрашивает, можно ли VOOZDUH устанавливать приложения
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            updateError = "Разреши установку из VOOZDUH и нажми «Обновить» ещё раз"
            return
        }
        updateError = null
        updateProgress = 0f
        viewModelScope.launch {
            try {
                val file = File(app.cacheDir, "updates/voozduh.apk")
                var shown = -1
                withContext(Dispatchers.IO) {
                    PanelApi(store.server).downloadApk(token, v, file) { p ->
                        val pct = (p * 100).toInt()
                        if (pct != shown) { shown = pct; updateProgress = p } // не дёргаем UI на каждый блок
                    }
                }
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", file)
                app.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: ApiException) {
                updateError = e.message
            } catch (e: Exception) {
                updateError = "Не удалось открыть установку: ${e.message}"
            } finally {
                updateProgress = null
            }
        }
    }

    /** Имитация подключения в демо-режиме. */
    fun demoToggle() {
        when (VpnState.status.value) {
            is VpnStatus.Connected -> VpnState.set(VpnStatus.Stopped)
            is VpnStatus.Stopped, is VpnStatus.Failed -> viewModelScope.launch {
                VpnState.set(VpnStatus.Connecting)
                kotlinx.coroutines.delay(1500)
                if (demo) VpnState.set(VpnStatus.Connected(System.currentTimeMillis()))
            }
            else -> Unit
        }
    }

    fun logout() {
        revoked = null
        if (demo) {
            demo = false
            VpnState.set(VpnStatus.Stopped)
            profile = null
            return
        }
        XrayVpnService.stop(getApplication())
        store.logout()
        profile = null
        isAdmin = false
        adminUsers = emptyList()
        adminTraffic = 0L to 0L
        adminOpen = false
    }

    // ---------- админка ----------
    /** Вошёл с логином/паролем админки: в приложении доступно управление пользователями. */
    var isAdmin by mutableStateOf(store.adminToken != null && store.token != null)
        private set
    var adminOpen by mutableStateOf(false)
    var adminUsers by mutableStateOf<List<AdminUser>>(emptyList())
        private set
    /** Трафик сервера: за месяц to за всё время, байт. */
    var adminTraffic by mutableStateOf(0L to 0L)
        private set
    var adminBusy by mutableStateOf(false)
        private set
    var adminError by mutableStateOf<String?>(null)
    /** Выданный доступ (логин + пароль) — показать и предложить «Поделиться». */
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

    fun adminNewPassword(u: AdminUser) = adminCall { api, t ->
        issued = u.username to api.adminPassword(t, u.id).password!!
    }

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

    /** Текст для отправки другу: где скачать, адрес сервера, логин и пароль. */
    fun shareText(username: String, password: String): String {
        val url = store.server
        return "VOOZDUH VPN\n" +
            "1. Скачай приложение: $url/ (войди и нажми «Скачать VOOZDUH VPN»)\n" +
            "2. Сервер: ${url.removePrefix("https://")}\n" +
            "Логин: $username\nПароль: $password"
    }

    private fun adminCall(block: suspend (PanelApi, String) -> Unit) {
        val token = store.adminToken ?: return
        if (adminBusy) return
        adminBusy = true
        adminError = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block(PanelApi(store.server), token) }
            } catch (e: ApiException) {
                if (e.code == 401) { // сменился пароль админа — права пропали, VPN остаётся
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

    private fun save(baseUrl: String, token: String, p: Profile) {
        store.server = baseUrl
        store.token = token
        store.profile = p
        server = baseUrl
        profile = p
    }
}
