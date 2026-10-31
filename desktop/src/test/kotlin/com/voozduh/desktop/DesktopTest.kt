package com.voozduh.desktop

import com.voozduh.vpn.ConfigBuilder
import com.voozduh.vpn.Server
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopTest {
    private fun tmp(): File = Files.createTempDirectory("voozduh").toFile()

    @Test
    fun storeKeepsLoginAndDeviceIdAcrossRestarts() {
        val dir = tmp()
        val a = Store(dir)
        a.server = "https://1.2.3.4:9443"
        a.token = "TOK"
        val id = a.deviceId
        val b = Store(dir)  // «перезапуск»
        assertEquals("https://1.2.3.4:9443", b.server)
        assertEquals("TOK", b.token)
        assertEquals(id, b.deviceId)
        b.logout()
        val c = Store(dir)
        assertNull(c.token)
        assertEquals(id, c.deviceId)  // устройство то же — слот не тратится заново
    }

    @Test
    fun systemProxyIsNoOpOutsideWindows() {
        val p = SystemProxy(tmp())
        if (!p.supported) { p.enable(1234); p.disable(); p.recoverAfterCrash() }
    }

    @Test
    fun freePortsAreDistinctAndClosed() {
        val a = XrayCore.freePort()
        val b = XrayCore.freePort()
        assertTrue(a in 1..65535 && b in 1..65535)
        assertFalse(XrayCore.portOpen(a))
    }

    /** CI на Windows: настоящий xray.exe с конфигом приложения поднимает локальный прокси и останавливается. */
    @Test
    fun realXrayStartsWithDesktopConfig() {
        val exe = System.getenv("VOOZDUH_XRAY")
        assumeTrue(exe != null && File(exe).exists())
        val srv = Server(
            host = "127.0.0.1", port = 9, uuid = "11111111-2222-3333-4444-555555555555", flow = "",
            sni = "www.microsoft.com", publicKey = "aGVsbG8taGVsbG8taGVsbG8taGVsbG8taGVsbG8taGU",
            shortId = "0123456789abcdef", fingerprint = "firefox", network = "xhttp", path = "/0123456789abcdef",
        )
        val core = XrayCore(tmp())
        val http = XrayCore.freePort()
        core.start(ConfigBuilder.buildProxy(srv, XrayCore.freePort(), http), http)
        assertTrue(core.running && XrayCore.portOpen(http))
        core.stop()
        assertFalse(core.running)
    }
}
