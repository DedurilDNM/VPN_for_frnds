package com.voozduh.vpn

import org.json.JSONObject

data class Server(
    val host: String,
    val port: Int,
    val uuid: String,
    val flow: String,
    val sni: String,
    val publicKey: String,
    val shortId: String,
    val fingerprint: String,
    val network: String = "tcp",   // "xhttp" | "tcp"
    val path: String = "",         // путь xhttp
) {
    fun toJson(): JSONObject = JSONObject()
        .put("host", host).put("port", port).put("uuid", uuid).put("flow", flow)
        .put("sni", sni).put("public_key", publicKey).put("short_id", shortId)
        .put("fingerprint", fingerprint)
        .put("network", network).put("path", path)

    companion object {
        fun fromJson(o: JSONObject) = Server(
            host = o.getString("host"),
            port = o.getInt("port"),
            uuid = o.getString("uuid"),
            flow = o.optString("flow", "xtls-rprx-vision"),
            sni = o.getString("sni"),
            publicKey = o.getString("public_key"),
            shortId = o.optString("short_id", ""),
            fingerprint = o.optString("fingerprint", "chrome"),
            network = o.optString("network", "tcp"),
            path = o.optString("path", ""),
        )
    }
}

data class Profile(
    val username: String,
    val expiresAt: Long?,   // unix-время, null = бессрочно
    val active: Boolean,
    val server: Server?,
    val reason: String? = null,      // почему нет доступа: disabled / expired / quota
    val trafficMonth: Long = 0,      // байт за текущий месяц
    val monthlyGb: Int? = null,      // лимит ГБ в месяц, null — без лимита
) {
    fun toJson(): JSONObject = JSONObject()
        .put("username", username)
        .put("expires_at", expiresAt ?: JSONObject.NULL)
        .put("active", active)
        .put("server", server?.toJson() ?: JSONObject.NULL)
        .put("reason", reason ?: JSONObject.NULL)
        .put("traffic_month", trafficMonth)
        .put("monthly_gb", monthlyGb ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            username = o.getString("username"),
            expiresAt = if (o.isNull("expires_at")) null else o.getLong("expires_at"),
            active = o.getBoolean("active"),
            server = if (o.isNull("server")) null else Server.fromJson(o.getJSONObject("server")),
            reason = if (o.isNull("reason")) null else o.optString("reason").ifBlank { null },
            trafficMonth = o.optLong("traffic_month", 0),
            monthlyGb = if (o.isNull("monthly_gb") || !o.has("monthly_gb")) null else o.getInt("monthly_gb"),
        )
    }
}
