package com.voozduh.desktop

import org.json.JSONObject

/** Версия и адрес панели по умолчанию — пишет сборка в ресурс voozduh-build.json (аналог BuildConfig). */
object BuildInfo {
    private val json: JSONObject = runCatching {
        JSONObject(BuildInfo::class.java.getResource("/voozduh-build.json")!!.readText())
    }.getOrElse { JSONObject() }

    val versionCode: Int = json.optInt("code", 0)
    val versionName: String = json.optString("name", "dev")
    val panelUrl: String = json.optString("panel_url", "")
}
