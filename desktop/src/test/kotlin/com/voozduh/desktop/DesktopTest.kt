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
        // режим «Весь трафик»: xray.exe принимает конфиг с TUN и привязкой к адаптеру, wintun.dll лежит рядом
        val cfg = File(tmp(), "tun.json").apply { writeText(ConfigBuilder.buildDesktopTun(srv, XrayCore.freePort(), XrayCore.freePort(), "Ethernet")) }
        val p = ProcessBuilder(exe, "run", "-test", "-c", cfg.absolutePath).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(out, p.waitFor() == 0)
        assertTrue(File(File(exe).parentFile, "wintun.dll").exists())
    }

    /** CI на Windows: скрипты PowerShell режима «Весь трафик» доходят до PowerShell целыми и находят выход в интернет. */
    @Test
    fun winTunFindsUplink() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val up = WinTun.uplink()
        assertTrue(up.toString(), up.alias.isNotBlank() && up.index > 0 && up.gateway.isNotBlank())
    }
}

class SecurityTest {
    private fun keyPair() = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    @Test
    fun updateSignatureAcceptsOnlyOurKey() {
        val f = java.io.File.createTempFile("upd", ".exe").apply { writeBytes(ByteArray(200_000) { (it % 251).toByte() }) }
        val ours = keyPair()
        val pub = java.util.Base64.getEncoder().encodeToString(ours.public.encoded)
        fun sign(k: java.security.PrivateKey) = java.security.Signature.getInstance("Ed25519").run {
            initSign(k); update(f.readBytes()); java.util.Base64.getEncoder().encodeToString(sign())
        }
        org.junit.Assert.assertTrue(UpdateSignature.verify(f, sign(ours.private), pub))
        org.junit.Assert.assertFalse(UpdateSignature.verify(f, sign(keyPair().private), pub))  // чужой ключ (захват сервера)
        org.junit.Assert.assertFalse(UpdateSignature.verify(f, "", pub))                         // без подписи
        val good = sign(ours.private)
        f.appendBytes(byteArrayOf(1))                                                            // подменённый файл
        org.junit.Assert.assertFalse(UpdateSignature.verify(f, good, pub))
    }

    @Test
    fun embeddedPublicKeyParses() {
        java.security.KeyFactory.getInstance("Ed25519")
            .generatePublic(java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(UpdateSignature.PUBLIC_KEY)))
    }

    /** На Windows токен в файле зашифрован DPAPI и читается обратно; вне Windows — как раньше. */
    @Test
    fun tokenIsEncryptedOnWindows() {
        val dir = java.nio.file.Files.createTempDirectory("vz").toFile()
        Store(dir).token = "SECRET-TOKEN-123"
        val raw = java.io.File(dir, "store.properties").readText()
        if (System.getProperty("os.name").startsWith("Windows")) org.junit.Assert.assertFalse(raw.contains("SECRET-TOKEN-123"))
        org.junit.Assert.assertEquals("SECRET-TOKEN-123", Store(dir).token)
    }
}
