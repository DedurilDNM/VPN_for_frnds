package com.voozduh.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class UpdateApiTest {
    private val apk = "PK-fake-apk-body-".repeat(1000)
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun server(hasApk: Boolean) = FakeHttp { _, path, headers, _ ->
        when {
            headers["authorization"] != "Bearer TOK" -> 401 to """{"error":"Сессия недействительна"}"""
            !hasApk -> 404 to """{"error":"Приложение не загружено"}"""
            path == "/api/app/version" ->
                200 to """{"version_code":42,"version_name":"1.0.42","size":${apk.length},"sha256":"$sha"}"""
            path == "/api/app.apk" -> 200 to apk
            else -> 404 to "{}"
        }
    }

    @Test
    fun noApkOnServerMeansNoUpdate() = server(hasApk = false).use { srv ->
        assertNull(PanelApi("http://127.0.0.1:${srv.port}").appVersion("TOK"))
    }

    @Test
    fun downloadVerifiesChecksum() = server(hasApk = true).use { srv ->
        val api = PanelApi("http://127.0.0.1:${srv.port}")
        val v = api.appVersion("TOK")!!
        assertEquals(42, v.code)
        assertEquals("1.0.42", v.name)
        val dest = File.createTempFile("upd", ".apk")
        var last = 0f
        api.downloadApk("TOK", v, dest) { last = it }
        assertEquals(apk, dest.readText())
        assertEquals(1f, last)

        // подменённый/битый файл не ставим
        try {
            api.downloadApk("TOK", v.copy(sha256 = "00"), dest) {}
            fail()
        } catch (e: ApiException) {
            assertEquals(0, e.code)
        }
        assertFalse(dest.exists())
    }

    @Test
    fun wrongTokenIs401() = server(hasApk = true).use { srv ->
        try {
            PanelApi("http://127.0.0.1:${srv.port}").appVersion("BAD")
            fail()
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
    }
}
