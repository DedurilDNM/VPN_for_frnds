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
    fun outboundIsVlessReality() {
        val c = JSONObject(ConfigBuilder.build(server))
        val proxy = c.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("vless", proxy.getString("type"))
        assertEquals("proxy", proxy.getString("tag"))
        assertEquals("1.2.3.4", proxy.getString("server"))
        assertEquals(443, proxy.getInt("server_port"))
        assertEquals(server.uuid, proxy.getString("uuid"))
        assertEquals("xtls-rprx-vision", proxy.getString("flow"))
        val tls = proxy.getJSONObject("tls")
        assertTrue(tls.getBoolean("enabled"))
        assertEquals("www.microsoft.com", tls.getString("server_name"))
        assertEquals("chrome", tls.getJSONObject("utls").getString("fingerprint"))
        val reality = tls.getJSONObject("reality")
        assertEquals("PUBKEY", reality.getString("public_key"))
        assertEquals("abcd", reality.getString("short_id"))
    }

    @Test
    fun tunCapturesAllTrafficAndDns() {
        val c = JSONObject(ConfigBuilder.build(server))
        val tun = c.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("tun", tun.getString("type"))
        assertTrue(tun.getBoolean("auto_route"))
        assertEquals(2, tun.getJSONArray("address").length()) // v4 + v6, чтобы IPv6 не утекал мимо VPN
        val route = c.getJSONObject("route")
        assertEquals("proxy", route.getString("final"))
        assertTrue(route.getBoolean("auto_detect_interface"))
        val actions = (0 until route.getJSONArray("rules").length()).map {
            route.getJSONArray("rules").getJSONObject(it).optString("action")
        }
        assertTrue("sniff" in actions && "hijack-dns" in actions)
        assertEquals("remote", c.getJSONObject("dns").getString("final"))
    }

    /** CI e2e: E2E_PROFILE=<json профиля из /api/profile> -> пишет конфиг в E2E_CONFIG_OUT. */
    @Test
    fun dumpForE2E() {
        val src = System.getenv("E2E_PROFILE") ?: return
        val out = System.getenv("E2E_CONFIG_OUT") ?: return
        val p = Profile.fromJson(JSONObject(File(src).readText()))
        File(out).writeText(ConfigBuilder.build(p.server!!))
    }
}
