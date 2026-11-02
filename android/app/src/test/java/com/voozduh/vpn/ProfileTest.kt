package com.voozduh.vpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileTest {
    private val json = """
        {"username":"vasya","expires_at":1767225600,"active":true,
         "server":{"host":"1.2.3.4","port":443,"uuid":"u","flow":"xtls-rprx-vision","sni":"www.microsoft.com",
                   "public_key":"pk","short_id":"sid","fingerprint":"chrome"}}
    """.trimIndent()

    @Test
    fun parsesPanelResponse() {
        val p = Profile.fromJson(JSONObject(json))
        assertEquals("vasya", p.username)
        assertEquals(1767225600L, p.expiresAt)
        assertEquals("pk", p.server!!.publicKey)
        assertEquals("tcp", p.server!!.network) // старый сервер без поля network
        assertEquals(p, Profile.fromJson(p.toJson())) // хранение в prefs
    }

    @Test
    fun parsesInactiveUnlimited() {
        val p = Profile.fromJson(JSONObject("""{"username":"a","expires_at":null,"active":false,"server":null}"""))
        assertNull(p.expiresAt)
        assertNull(p.server)
        assertEquals(p, Profile.fromJson(p.toJson()))
    }

    @Test
    fun quotaFieldsRoundTrip() {
        val o = JSONObject("""{"username":"a","expires_at":null,"active":false,"server":null,
            "reason":"quota","traffic_month":1234,"monthly_gb":30}""")
        val p = Profile.fromJson(o)
        org.junit.Assert.assertEquals("quota", p.reason)
        org.junit.Assert.assertEquals(1234L, p.trafficMonth)
        org.junit.Assert.assertEquals(30, p.monthlyGb)
        org.junit.Assert.assertEquals(p, Profile.fromJson(p.toJson()))
        // старый сервер без этих полей
        val old = Profile.fromJson(JSONObject("""{"username":"a","expires_at":null,"active":true,"server":null}"""))
        org.junit.Assert.assertEquals(null, old.monthlyGb)
        org.junit.Assert.assertEquals(null, old.reason)
    }
}
