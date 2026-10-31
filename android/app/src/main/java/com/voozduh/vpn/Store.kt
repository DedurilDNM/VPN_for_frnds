package com.voozduh.vpn

import android.content.Context
import org.json.JSONObject

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("voozduh", Context.MODE_PRIVATE)

    var server: String
        get() = prefs.getString("server", null) ?: BuildConfig.PANEL_URL
        set(v) = prefs.edit().putString("server", v).apply()

    var token: String?
        get() = prefs.getString("token", null)
        set(v) = prefs.edit().putString("token", v).apply()

    var profile: Profile?
        get() = prefs.getString("profile", null)?.let { runCatching { Profile.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) = prefs.edit().putString("profile", v?.toJson()?.toString()).apply()

    /** Токен админа (только когда вошёл с логином/паролем админки). */
    var adminToken: String?
        get() = prefs.getString("admin_token", null)
        set(v) = prefs.edit().putString("admin_token", v).apply()

    /** Случайный id этой установки: сервер считает по нему устройства (лимит на аккаунт). При выходе не меняется. */
    val deviceId: String
        get() = prefs.getString("device_id", null)
            ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }

    fun logout() = prefs.edit().remove("token").remove("profile").remove("admin_token").apply()
}
