package com.voozduh.vpn

import org.json.JSONArray
import org.json.JSONObject

/** Конфиг Xray-core: вход (TUN на Android / прокси на Windows) -> VLESS+Reality (XHTTP или TCP+Vision). Локальные сети — напрямую. */
object ConfigBuilder {
    const val TUN_ADDRESS4 = "172.19.0.1"
    const val TUN_ADDRESS6 = "fdfe:dcba:9876::1"
    const val DNS = "1.1.1.1"
    const val MTU = 1500
    const val FRAGMENT_TAG = "fragment"
    val PRIVATE_NETS = listOf(
        "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8",
        "169.254.0.0/16", "100.64.0.0/10", "fc00::/7", "fe80::/10", "::1/128",
    )

    private fun sniffing() = JSONObject().put("enabled", true)
        .put("destOverride", JSONArray().put("http").put("tls").put("quic"))

    /** Android: вход — TUN (fd от VpnService). */
    /**
     * Мимо VPN (домен с суффиксом). Зоны .ru/.su/.рф и российские сервисы на других доменах.
     * Работает и на Android (TUN, домен берётся из sniffing), и на Windows (прокси знает домен).
     */
    val RU_DIRECT = listOf(
        "domain:ru", "domain:su", "domain:xn--p1ai", // .рф
        // Яндекс
        "domain:yandex.net", "domain:yastatic.net", "domain:yandex.com", "domain:yandexcloud.net", "domain:ya.cc",
        "domain:kinopoisk.dev",
        // VK, Одноклассники, Mail.ru, Дзен
        "domain:vk.com", "domain:vk.me", "domain:vk.link", "domain:vk.company", "domain:userapi.com",
        "domain:vk-cdn.net", "domain:vkuser.net", "domain:vkuseraudio.net", "domain:vkuservideo.net",
        "domain:vkuseraudio.com", "domain:vkuservideo.com", "domain:mycdn.me", "domain:ok.me", "domain:odnoklassniki.com",
        // маркетплейсы, сервисы, банки, связь
        "domain:avito.st", "domain:wbstatic.net", "domain:wbbasket.ru", "domain:ozone.ru", "domain:ozon.travel",
        "domain:2gis.com", "domain:2gis.io", "domain:qiwi.com", "domain:okko.tv", "domain:more.tv", "domain:premier.one",
        "domain:sber.games", "domain:sberdevices.com", "domain:tinkoffjournal.com", "domain:tochka.com",
        "domain:megafon.tv", "domain:wink.tv", "domain:start.ru",
    )

    fun build(s: Server): String {
        val tun = JSONObject()
            .put("tag", "tun-in")
            .put("port", 0)
            .put("protocol", "tun")
            .put("settings", JSONObject().put("name", "xray0").put("MTU", MTU))
            .put("sniffing", sniffing())
        return build(s, JSONArray().put(tun))
    }

    /** Windows: локальные SOCKS и HTTP (системный прокси) — только 127.0.0.1. */
    fun buildProxy(s: Server, socksPort: Int, httpPort: Int, logLevel: String = "warning"): String {
        val socks = JSONObject().put("tag", "socks-in").put("listen", "127.0.0.1").put("port", socksPort)
            .put("protocol", "socks").put("settings", JSONObject().put("udp", true)).put("sniffing", sniffing())
        val http = JSONObject().put("tag", "http-in").put("listen", "127.0.0.1").put("port", httpPort)
            .put("protocol", "http").put("sniffing", sniffing())
        return build(s, JSONArray().put(socks).put(http), logLevel)
    }

    /**
     * Windows, режим «Весь трафик»: к прокси добавляется TUN-адаптер (wintun) — через VPN идёт и UDP (голос Discord, игры).
     * Свои соединения ядро привязывает к физическому адаптеру [iface], иначе они ушли бы в тот же TUN по кругу.
     */
    fun buildDesktopTun(s: Server, socksPort: Int, httpPort: Int, iface: String, logLevel: String = "warning"): String {
        val socks = JSONObject().put("tag", "socks-in").put("listen", "127.0.0.1").put("port", socksPort)
            .put("protocol", "socks").put("settings", JSONObject().put("udp", true)).put("sniffing", sniffing())
        val http = JSONObject().put("tag", "http-in").put("listen", "127.0.0.1").put("port", httpPort)
            .put("protocol", "http").put("sniffing", sniffing())
        val tun = JSONObject().put("tag", "tun-in").put("port", 0).put("protocol", "tun")
            .put("settings", JSONObject().put("name", WIN_TUN_NAME).put("MTU", MTU))
            .put("sniffing", sniffing())
        return build(s, JSONArray().put(socks).put(http).put(tun), logLevel, iface)
    }

    const val WIN_TUN_NAME = "VOOZDUH"

    private fun build(s: Server, inbounds: JSONArray, logLevel: String = "warning", bindInterface: String? = null): String {
        val bound = bindInterface?.let { JSONObject().put("sockopt", JSONObject().put("interface", it)) }

        val reality = JSONObject()
            .put("serverName", s.sni)
            .put("fingerprint", s.fingerprint)
            .put("publicKey", s.publicKey)
            .put("shortId", s.shortId)

        val user = JSONObject().put("id", s.uuid).put("encryption", "none")
        if (s.flow.isNotEmpty()) user.put("flow", s.flow)
        val stream = JSONObject()
            .put("network", s.network).put("security", "reality").put("realitySettings", reality)
            // соединение с сервером идёт через outbound "fragment": первый пакет TLS режется на куски,
            // DPI не может распознать и выбросить его
            .put("sockopt", JSONObject().put("dialerProxy", FRAGMENT_TAG))
        if (s.network == "xhttp") stream.put("xhttpSettings", JSONObject().put("path", s.path).put("mode", "auto")
            // соединения с сервером пересоздаются каждые 5–10 мин (по умолчанию 30–50): долгоживущие
            // соединения оператор со временем тихо обрывает. Постоянно 10–12 соединений, потоки делятся между ними:
            // без залпа из десятков новых TLS-соединений (его оператор режет целиком — «всё по нулям»),
            // но и не одно соединение (одно оператор ограничивает ~10 Мбит/с, загрузка падала с 60–85 до 10).
            .put("xmux", JSONObject()
                .put("maxConnections", "10-12")
                .put("hMaxRequestTimes", "600-900")
                .put("hMaxReusableSecs", "300-600")))

        val proxy = JSONObject()
            .put("tag", "proxy")
            .put("protocol", "vless")
            .put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject()
                .put("address", s.host)
                .put("port", s.port)
                .put("users", JSONArray().put(user)))))
            .put("streamSettings", stream)

        val rules = JSONArray()
            .put(JSONObject().put("type", "field").put("ip", JSONArray(PRIVATE_NETS)).put("outboundTag", "direct"))
            // российские сайты — напрямую: настоящий российский IP для банков/Госуслуг, быстрее, канал сервера свободнее
            .put(JSONObject().put("type", "field").put("domain", JSONArray(RU_DIRECT)).put("outboundTag", "direct"))
            // QUIC через Vision не идёт — блок заставляет приложения перейти на TCP
            .put(JSONObject().put("type", "field").put("network", "udp").put("port", "443").put("outboundTag", "block"))

        return JSONObject()
            .put("log", JSONObject().put("loglevel", logLevel))
            .put("inbounds", inbounds)
            .put("outbounds", JSONArray()
                .put(proxy)
                .put(JSONObject().put("tag", FRAGMENT_TAG).put("protocol", "freedom")
                    .put("settings", JSONObject().put("fragment", JSONObject()
                        .put("packets", "tlshello").put("length", "100-200").put("interval", "10-20")))
                    .apply { bound?.let { put("streamSettings", JSONObject(it.toString())) } })
                .put(JSONObject().put("tag", "direct").put("protocol", "freedom")
                    .apply { bound?.let { put("streamSettings", JSONObject(it.toString())) } })
                .put(JSONObject().put("tag", "block").put("protocol", "blackhole")))
            .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
            .toString()
    }
}
