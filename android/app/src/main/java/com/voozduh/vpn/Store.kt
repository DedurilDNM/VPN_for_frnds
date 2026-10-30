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

    fun logout() = prefs.edit().remove("token").remove("profile").apply()
}
