package com.voozduh.vpn

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

class PanelApiTest {
    private lateinit var http: HttpServer
    private lateinit var base: String
    private var lastAuth: String? = null
    private var lastBody: String? = null

    private val profile = """{"username":"vasya","expires_at":null,"active":true,"server":{"host":"1.2.3.4","port":443,
        "uuid":"u","flow":"xtls-rprx-vision","sni":"s","public_key":"pk","short_id":"sid","fingerprint":"chrome"}}"""

    @Before
    fun start() {
        http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/api/login") { ex ->
            lastBody = ex.requestBody.readBytes().decodeToString()
            val ok = lastBody!!.contains("\"password\":\"right\"")
            val body = if (ok) """{"token":"TOK","profile":$profile}""" else """{"error":"Неверный логин или пароль"}"""
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(if (ok) 200 else 401, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        http.createContext("/api/profile") { ex ->
            lastAuth = ex.requestHeaders.getFirst("Authorization")
            val ok = lastAuth == "Bearer TOK"
            val bytes = (if (ok) profile else """{"error":"Сессия недействительна"}""").toByteArray()
            ex.sendResponseHeaders(if (ok) 200 else 401, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        http.start()
        base = "http://127.0.0.1:${http.address.port}"
    }

    @After
    fun stop() = http.stop(0)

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
    fun networkErrorIsCodeZero() {
        stop()
        try {
            PanelApi(base, timeoutMs = 2000).profile("TOK")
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
