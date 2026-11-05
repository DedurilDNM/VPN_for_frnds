package com.voozduh.vpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConfigBuilderTest {
    private val server = Server("1.2.3.4", 443, "11111111-2222-3333-4444-555555555555", "xtls-rprx-vision",
        "www.microsoft.com", "PUBKEY", "abcd", "chrome")

    @Test
    fun outboundIsVlessRealityVision() {
        val c = JSONObject(ConfigBuilder.build(server))
        val proxy = c.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("proxy", proxy.getString("tag"))
        assertEquals("vless", proxy.getString("protocol"))
        val vnext = proxy.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
        assertEquals("1.2.3.4", vnext.getString("address"))
        assertEquals(443, vnext.getInt("port"))
        val user = vnext.getJSONArray("users").getJSONObject(0)
        assertEquals(server.uuid, user.getString("id"))
        assertEquals("xtls-rprx-vision", user.getString("flow"))
        assertEquals("none", user.getString("encryption"))
        val ss = proxy.getJSONObject("streamSettings")
        assertEquals("reality", ss.getString("security"))
        val r = ss.getJSONObject("realitySettings")
        assertEquals("www.microsoft.com", r.getString("serverName"))
        assertEquals("PUBKEY", r.getString("publicKey"))
        assertEquals("abcd", r.getString("shortId"))
        assertEquals("chrome", r.getString("fingerprint"))
    }

    @Test
    fun xhttpTransportWithoutVision() {
        val x = server.copy(flow = "", network = "xhttp", path = "/abcd")
        val proxy = JSONObject(ConfigBuilder.build(x)).getJSONArray("outbounds").getJSONObject(0)
        val ss = proxy.getJSONObject("streamSettings")
        assertEquals("xhttp", ss.getString("network"))
        assertEquals("/abcd", ss.getJSONObject("xhttpSettings").getString("path"))
        assertEquals("auto", ss.getJSONObject("xhttpSettings").getString("mode"))
        // соединения пересоздаются раньше, чем их обрывает оператор
        assertEquals("300-600", ss.getJSONObject("xhttpSettings").getJSONObject("xmux").getString("hMaxReusableSecs"))
        // потоки делятся на 10–12 постоянных соединений: без залпа новых TLS-соединений, но и не одно медленное
        val xmux = ss.getJSONObject("xhttpSettings").getJSONObject("xmux")
        assertEquals("10-12", xmux.getString("maxConnections"))
        assertTrue(!xmux.has("maxConcurrency")) // в Xray взаимоисключающе с maxConnections
        val user = proxy.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0)
            .getJSONArray("users").getJSONObject(0)
        assertTrue(!user.has("flow")) // Vision не поддерживается поверх XHTTP
    }

    @Test
    fun tlsHelloIsFragmented() {
        val c = JSONObject(ConfigBuilder.build(server))
        val proxy = c.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("fragment", proxy.getJSONObject("streamSettings").getJSONObject("sockopt").getString("dialerProxy"))
        val frag = (0 until c.getJSONArray("outbounds").length()).map { c.getJSONArray("outbounds").getJSONObject(it) }
            .single { it.getString("tag") == "fragment" }
        assertEquals("freedom", frag.getString("protocol"))
        assertEquals("tlshello", frag.getJSONObject("settings").getJSONObject("fragment").getString("packets"))
    }

    @Test
    fun tunInboundAndRouting() {
        val c = JSONObject(ConfigBuilder.build(server))
        val tun = c.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("tun", tun.getString("protocol"))
        assertEquals(ConfigBuilder.MTU, tun.getJSONObject("settings").getInt("MTU"))
        assertTrue(tun.getJSONObject("sniffing").getBoolean("enabled"))
        val rules = c.getJSONObject("routing").getJSONArray("rules")
        assertEquals("direct", rules.getJSONObject(0).getString("outboundTag"))
        // российские сайты — напрямую, до блокировки QUIC
        val ru = rules.getJSONObject(1)
        assertEquals("direct", ru.getString("outboundTag"))
        val domains = (0 until ru.getJSONArray("domain").length()).map { ru.getJSONArray("domain").getString(it) }
        assertTrue(domains.containsAll(listOf("domain:ru", "domain:su", "domain:xn--p1ai", "domain:vk.com", "domain:yandex.net")))
        assertEquals("block", rules.getJSONObject(2).getString("outboundTag")) // QUIC -> TCP
        // первый outbound — дефолтный: всё, что не попало в правила, идёт в прокси
        assertEquals("proxy", c.getJSONArray("outbounds").getJSONObject(0).getString("tag"))
    }

    /** CI e2e: E2E_PROFILE=<json профиля из /api/profile> -> пишет конфиг в E2E_CONFIG_OUT. */
    @Test
    fun dumpForE2E() {
        val src = System.getenv("E2E_PROFILE") ?: return
        val out = System.getenv("E2E_CONFIG_OUT") ?: return
        val p = Profile.fromJson(JSONObject(File(src).readText()))
        File(out).writeText(ConfigBuilder.build(p.server!!))
    }

    @Test
    fun desktopProxyConfigListensOnLoopbackOnly() {
        val cfg = JSONObject(ConfigBuilder.buildProxy(server, 10808, 10809))
        val ins = cfg.getJSONArray("inbounds")
        assertEquals(2, ins.length())
        for (i in 0 until ins.length()) assertEquals("127.0.0.1", ins.getJSONObject(i).getString("listen"))
        assertEquals("socks", ins.getJSONObject(0).getString("protocol"))
        assertEquals(10809, ins.getJSONObject(1).getInt("port"))
        // исходящие и маршрутизация — те же, что на Android
        val android = JSONObject(ConfigBuilder.build(server))
        assertEquals(android.getJSONArray("outbounds").toString(), cfg.getJSONArray("outbounds").toString())
        assertEquals(android.getJSONObject("routing").toString(), cfg.getJSONObject("routing").toString())
    }

    /** CI e2e: конфиг Windows-приложения (прокси) из того же профиля -> E2E_DESKTOP_CONFIG_OUT. */
    @Test
    fun writeDesktopE2eConfig() {
        val src = System.getenv("E2E_PROFILE") ?: return
        val out = System.getenv("E2E_DESKTOP_CONFIG_OUT") ?: return
        val p = Profile.fromJson(JSONObject(java.io.File(src).readText()))
        java.io.File(out).writeText(ConfigBuilder.buildProxy(p.server!!, 2090, 2091))
    }
}
