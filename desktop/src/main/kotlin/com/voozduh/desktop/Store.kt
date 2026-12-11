package com.voozduh.desktop

import com.voozduh.vpn.Profile
import org.json.JSONObject
import java.io.File
import java.util.Properties
import java.util.UUID

/** Настройки и вход — в %APPDATA%\VOOZDUH\store.properties (только для текущего пользователя Windows). */
class Store(val dir: File = defaultDir()) {
    private val file = File(dir, "store.properties")
    private val props = Properties().also { p -> if (file.exists()) file.inputStream().use(p::load) }

    private fun get(key: String): String? = props.getProperty(key)
    private fun set(key: String, value: String?) {
        if (value == null) props.remove(key) else props.setProperty(key, value)
        dir.mkdirs()
        file.outputStream().use { props.store(it, "VOOZDUH") }
    }

    /** Токены и профиль (ключ VLESS) — зашифрованы DPAPI: расшифровать может только этот пользователь Windows. */
    private fun getSecret(key: String): String? = get(key)?.let { v ->
        if (v.startsWith(DPAPI)) Secrets.unprotect(v.removePrefix(DPAPI))
        else v.also { setSecret(key, it) }  // старое значение открытым текстом — сразу шифруем
    }

    private fun setSecret(key: String, value: String?) =
        set(key, value?.let { v -> Secrets.protect(v)?.let { DPAPI + it } ?: v })

    var server: String
        get() = get("server") ?: BuildInfo.panelUrl
        set(v) = set("server", v)

    var token: String?
        get() = getSecret("token")
        set(v) = setSecret("token", v)

    var profile: Profile?
        get() = getSecret("profile")?.let { runCatching { Profile.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) = setSecret("profile", v?.toJson()?.toString())

    var adminToken: String?
        get() = getSecret("admin_token")
        set(v) = setSecret("admin_token", v)

    /** Режим «Весь трафик» (TUN): через VPN идёт и UDP — голос Discord, игры. Нужны права администратора. */
    var fullTunnel: Boolean
        get() = get("full_tunnel") == "1"
        set(v) = set("full_tunnel", if (v) "1" else null)

    /** Подключиться сразу после перезапуска с правами администратора. */
    var connectAfterRelaunch: Boolean
        get() = get("connect_after_relaunch") == "1"
        set(v) = set("connect_after_relaunch", if (v) "1" else null)

    /** Случайный id этой установки — сервер считает по нему устройства. */
    val deviceId: String
        get() = get("device_id") ?: UUID.randomUUID().toString().also { set("device_id", it) }

    fun logout() {
        props.remove("token"); props.remove("profile"); props.remove("admin_token")
        set("token", null)
    }

    companion object {
        private const val DPAPI = "dpapi:"

        fun defaultDir(): File {
            val appData = System.getenv("APPDATA")
            return if (appData != null) File(appData, "VOOZDUH") else File(System.getProperty("user.home"), ".voozduh")
        }
    }
}
