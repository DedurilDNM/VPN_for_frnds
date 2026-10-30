package com.voozduh.vpn

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var profile by mutableStateOf(store.profile.takeIf { store.token != null })
        private set
    var server by mutableStateOf(store.server)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    /** Импорт с незнакомого сервера ждёт подтверждения пользователя. */
    var pendingImport by mutableStateOf<ImportLink?>(null)
        private set

    init {
        refresh()
    }

    fun login(username: String, password: String) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val api = PanelApi(server)
                val r = withContext(Dispatchers.IO) { api.login(username.trim(), password) }
                save(api.baseUrl, r.token, r.profile)
            } catch (e: ApiException) {
                error = e.message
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
            } catch (e: ApiException) {
                if (e.code == 401 && store.token == token) logout()
            }
        }
    }

    fun logout() {
        XrayVpnService.stop(getApplication())
        store.logout()
        profile = null
    }

    private fun save(baseUrl: String, token: String, p: Profile) {
        store.server = baseUrl
        store.token = token
        store.profile = p
        server = baseUrl
        profile = p
    }
}
