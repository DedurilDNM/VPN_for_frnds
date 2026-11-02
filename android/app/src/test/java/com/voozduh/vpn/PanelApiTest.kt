package com.voozduh.vpn

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class PanelApiTest {
    private lateinit var http: FakeHttp
    private lateinit var base: String
    private var lastAuth: String? = null
    private var lastBody: String? = null

    private val profile = """{"username":"vasya","expires_at":null,"active":true,"server":{"host":"1.2.3.4","port":443,
        "uuid":"u","flow":"xtls-rprx-vision","sni":"s","public_key":"pk","short_id":"sid","fingerprint":"chrome"}}"""

    @Before
    fun start() {
        http = FakeHttp { method, path, headers, body ->
            when (path) {
                "/api/login" -> {
                    lastBody = body
                    if (body.contains("\"password\":\"right\"")) 200 to """{"token":"TOK","profile":$profile}"""
                    else 401 to """{"error":"Неверный логин или пароль"}"""
                }
                "/api/profile" -> {
                    lastAuth = headers["authorization"]
                    if (lastAuth == "Bearer TOK") 200 to profile else 401 to """{"error":"Сессия недействительна"}"""
                }
                else -> 404 to "{}"
            }
        }
        base = "http://127.0.0.1:${http.port}"
    }

    @After
    fun stop() = http.close()

    @Test
    fun loginOk() {
        val r = PanelApi("$base/").login("vasya", "right")
        assertEquals("TOK", r.token)
        assertEquals("pk", r.profile.server!!.publicKey)
        assertEquals(true, lastBody!!.contains("\"username\":\"vasya\""))
    }

    @Test
    fun loginWrongPasswordGivesServerMessage() {
        try {
            PanelApi(base).login("vasya", "wrong")
            fail()
        } catch (e: ApiException) {
            assertEquals(401, e.code)
            assertEquals("Неверный логин или пароль", e.message)
        }
    }

    @Test
    fun profileSendsBearer() {
        PanelApi(base).profile("TOK")
        assertEquals("Bearer TOK", lastAuth)
        try {
            PanelApi(base).profile("BAD")
            fail()
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
    }

    @Test
    fun malformedResponseIsApiExceptionNotCrash() {
        FakeHttp { _, _, _, _ -> 200 to """{"token":"x"}""" }.use { bad ->
            try {
                PanelApi("http://127.0.0.1:${bad.port}").login("a", "b")
                fail()
            } catch (e: ApiException) {
                assertEquals(0, e.code)
            }
        }
    }

    @Test
    fun networkErrorIsCodeZero() {
        try {
            // порт 1 на loopback никто не слушает — соединение гарантированно отвергнуто
            // (освобождённый случайный порт мог успеть занять другой процесс)
            PanelApi("http://127.0.0.1:1", timeoutMs = 2000).profile("TOK")
            fail()
        } catch (e: ApiException) {
            assertEquals(0, e.code)
        }
    }

    @Test
    fun normalizeUrl() {
        assertEquals("https://1-2-3-4.sslip.io:8443", PanelApi.normalizeUrl(" 1-2-3-4.sslip.io:8443/ "))
        assertEquals("http://x", PanelApi.normalizeUrl("http://x/"))
        assertEquals("", PanelApi.normalizeUrl("  "))
    }

    @Test
    fun importLink() {
        val l = ImportLink.parse("voozduh://import?server=https%3A%2F%2Fvpn.test%3A8443&token=abc-_1")
        assertEquals(ImportLink("https://vpn.test:8443", "abc-_1"), l)
        assertNull(ImportLink.parse("voozduh://import?server=javascript%3Aalert(1)&token=x"))
        assertNull(ImportLink.parse("voozduh://import?server=https%3A%2F%2Fa"))
        assertNull(ImportLink.parse("https://import?server=https%3A%2F%2Fa&token=x"))
        assertNull(ImportLink.parse(null))
        assertNull(ImportLink.parse("voozduh://import?server=http%3A%2F%2Fvpn.test&token=x")) // только https
    }

    @Test
    fun importNeedsConfirmationUnlessTrustedHost() {
        val l = ImportLink.parse("voozduh://import?server=https%3A%2F%2Fvpn.test%3A8443&token=t")!!
        assertEquals("vpn.test", l.host)
        assertEquals(false, l.needsConfirmation(trusted = "https://vpn.test:8443"))
        assertEquals(false, l.needsConfirmation(trusted = "vpn.test:8443"))
        assertEquals(true, l.needsConfirmation(trusted = "https://other.example"))
        assertEquals(true, l.needsConfirmation(trusted = ""))
    }

    @Test
    fun adminLoginAndUsers() {
        FakeHttp { method, path, headers, _ ->
            when {
                path == "/api/login" -> 200 to """{"token":"T","profile":$profile,"admin":true,"admin_token":"ADM"}"""
                path == "/api/admin/users" && headers["authorization"] == "Bearer ADM" ->
                    200 to """{"users":[{"id":1,"username":"vasya","enabled":true,"active":true,"expires_at":null,"note":"","created_at":1,"traffic_month":5,"traffic_total":7}],"xray":true,"traffic":{"month":50,"total":70}}"""
                path == "/api/admin/users/1/password" && method == "POST" ->
                    200 to """{"user":{"id":1,"username":"vasya","enabled":true,"active":true,"expires_at":null,"note":"","created_at":1},"password":"NEWPASS123"}"""
                else -> 401 to """{"error":"Нужен вход администратора"}"""
            }
        }.use { srv ->
            val api = PanelApi("http://127.0.0.1:${srv.port}")
            assertEquals("ADM", api.login("admin", "x").adminToken)
            val users = api.adminUsers("ADM")
            assertEquals(listOf("vasya"), users.map { it.username })
            assertNull(users[0].expiresAt)
            assertEquals(5L to 7L, users[0].trafficMonth to users[0].trafficTotal)
            val o = api.adminOverview("ADM")
            assertEquals(50L to 70L, o.trafficMonth to o.trafficTotal)
            assertEquals("NEWPASS123", api.adminPassword("ADM", 1).password)
            try {
                api.adminUsers("WRONG")
                fail()
            } catch (e: ApiException) {
                assertEquals(401, e.code)
            }
        }
    }

    @Test
    fun loginSendsDeviceIdAndPlatform() {
        PanelApi(base).login("vasya", "right", "dev-1234567890", "android", "Pixel")
        val b = lastBody!!
        assertEquals(true, b.contains("\"device_id\":\"dev-1234567890\"") && b.contains("\"platform\":\"android\""))
    }

    @Test
    fun regularLoginHasNoAdminToken() {
        assertNull(PanelApi(base).login("vasya", "right").adminToken)
    }

    /** CI: админ на настоящей панели — полный цикл управления пользователем. */
    @Test
    fun adminContractWithRealPanel() {
        val url = System.getenv("PANEL_TEST_URL") ?: return
        val api = PanelApi(url)
        val r = api.login(System.getenv("PANEL_TEST_ADMIN_USER")!!, System.getenv("PANEL_TEST_ADMIN_PASS")!!)
        val adm = r.adminToken!!
        assertEquals(true, r.profile.active) // у админа свой VPN-профиль
        val created = api.adminCreate(adm, "kt-friend", "", 30, "из теста")
        val id = created.user!!.id
        assertEquals(10, created.password!!.length)
        assertEquals(true, api.login("kt-friend", created.password!!, "kt-device-0001", "android").profile.active)
        val dev = api.adminUsers(adm).first { it.id == id }.deviceList.single()
        assertEquals("android", dev.platform)
        assertEquals(0, api.adminDeleteDevice(adm, id, dev.id).user!!.devices)
        val link = api.adminCreateLink(adm, id, "iPhone теста")
        assertEquals(true, link.url.contains("/sub/"))
        val ld = link.user!!.deviceList.single()
        assertEquals(true, ld.isLink && ld.linkUrl == link.url)
        assertEquals(0, api.adminDeleteDevice(adm, id, ld.id).user!!.devices)
        assertEquals(false, api.adminToggle(adm, id).user!!.enabled)
        assertEquals(null, api.adminExpiry(adm, id, null).user!!.expiresAt)
        assertEquals("secret777", api.adminPassword(adm, id, "secret777").password)
        assertEquals(3, api.adminDevices(adm, id, 3).user!!.maxDevices)
        assertEquals(30, api.adminQuota(adm, id, 30).user!!.monthlyGb)
        assertEquals(null, api.adminQuota(adm, id, null).user!!.monthlyGb)
        assertEquals(true, api.adminTrusted(adm, id).user!!.trusted)
        assertEquals(false, api.adminTrusted(adm, id).user!!.trusted)
        api.adminRotate(adm, id)
        api.adminDelete(adm, id)
        assertEquals(false, api.adminUsers(adm).any { it.username == "kt-friend" })
    }

    /** CI: настоящая панель (PANEL_TEST_URL/USER/PASS). */
    @Test
    fun contractWithRealPanel() {
        val url = System.getenv("PANEL_TEST_URL") ?: return
        val api = PanelApi(url)
        val r = api.login(System.getenv("PANEL_TEST_USER")!!, System.getenv("PANEL_TEST_PASS")!!)
        val p = api.profile(r.token)
        assertEquals(r.profile, p)
        assertEquals(true, p.active)
        try {
            api.login(System.getenv("PANEL_TEST_USER")!!, "definitely-wrong")
            fail()
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
    }
}
