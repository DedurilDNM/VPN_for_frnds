package com.voozduh.vpn

import org.json.JSONArray
import org.json.JSONObject

/** Конфиг sing-box 1.11: TUN -> VLESS+Reality, DNS через туннель, локальные сети напрямую. */
object ConfigBuilder {
    const val TUN_ADDRESS4 = "172.19.0.1/30"
    const val TUN_ADDRESS6 = "fdfe:dcba:9876::1/126"

    fun build(s: Server): String {
        val dns = JSONObject()
            .put("servers", JSONArray()
                .put(JSONObject().put("tag", "remote").put("address", "tls://1.1.1.1").put("detour", "proxy"))
                .put(JSONObject().put("tag", "local").put("address", "local").put("detour", "direct")))
            .put("rules", JSONArray()
                .put(JSONObject().put("outbound", "any").put("server", "local")))
            .put("final", "remote")
            .put("strategy", "prefer_ipv4")

        val tun = JSONObject()
            .put("type", "tun").put("tag", "tun-in")
            .put("address", JSONArray().put(TUN_ADDRESS4).put(TUN_ADDRESS6))
            .put("mtu", 9000)
            .put("auto_route", true)
            .put("strict_route", true)
            .put("stack", "gvisor")

        val tls = JSONObject()
            .put("enabled", true)
            .put("server_name", s.sni)
            .put("utls", JSONObject().put("enabled", true).put("fingerprint", s.fingerprint))
            .put("reality", JSONObject().put("enabled", true).put("public_key", s.publicKey).put("short_id", s.shortId))

        val proxy = JSONObject()
            .put("type", "vless").put("tag", "proxy")
            .put("server", s.host).put("server_port", s.port)
            .put("uuid", s.uuid).put("flow", s.flow)
            .put("tls", tls)

        val route = JSONObject()
            .put("rules", JSONArray()
                .put(JSONObject().put("action", "sniff"))
                .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
                .put(JSONObject().put("ip_is_private", true).put("outbound", "direct")))
            .put("final", "proxy")
            .put("auto_detect_interface", true)

        return JSONObject()
            .put("log", JSONObject().put("level", "warn"))
            .put("dns", dns)
            .put("inbounds", JSONArray().put(tun))
            .put("outbounds", JSONArray().put(proxy).put(JSONObject().put("type", "direct").put("tag", "direct")))
            .put("route", route)
            .toString()
    }
}
