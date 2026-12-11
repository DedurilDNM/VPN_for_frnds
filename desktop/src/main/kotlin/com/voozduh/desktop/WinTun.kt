package com.voozduh.desktop

import com.voozduh.vpn.ConfigBuilder
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Режим «Весь трафик» на Windows: маршруты в TUN-адаптер, который создаёт xray.exe (wintun.dll рядом с ним).
 * Нужны права администратора. Маршруты временные (ActiveStore): пропадают при перезагрузке и вместе с адаптером.
 */
object WinTun {
    /** Физический выход в интернет: имя адаптера (для привязки соединений ядра) и шлюз. */
    data class Uplink(val alias: String, val index: Int, val gateway: String)

    fun isAdmin(): Boolean = runCatching {
        ProcessBuilder("net", "session").redirectErrorStream(true).start().let { p ->
            p.inputStream.readAllBytes()
            p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0
        }
    }.getOrDefault(false)

    /** Перезапустить приложение с правами администратора (окно UAC). true — новый экземпляр запущен. */
    fun relaunchAsAdmin(): Boolean {
        val exe = ProcessHandle.current().info().command().orElse(null) ?: return false
        if (!exe.endsWith(".exe", ignoreCase = true) || exe.endsWith("java.exe", ignoreCase = true)) return false
        return runCatching { ps("Start-Process -FilePath '${exe.replace("'", "''")}' -Verb RunAs"); true }.getOrDefault(false)
    }

    fun wintunPresent(): Boolean = File(XrayCore.binary().parentFile, "wintun.dll").exists()

    fun uplink(): Uplink {
        val out = ps(
            "\$r = Get-NetRoute -AddressFamily IPv4 -DestinationPrefix 0.0.0.0/0 | Where-Object { \$_.InterfaceAlias -ne '${ConfigBuilder.WIN_TUN_NAME}' } |" +
                " Sort-Object { \$_.RouteMetric + (Get-NetIPInterface -InterfaceIndex \$_.ifIndex -AddressFamily IPv4).InterfaceMetric } | Select-Object -First 1;" +
                " 'UPLINK|' + \$r.InterfaceAlias + '|' + \$r.ifIndex + '|' + \$r.NextHop",
        )
        val line = out.lines().map { it.trim() }.lastOrNull { it.startsWith("UPLINK|") }
        val parts = line?.split("|").orEmpty()
        val idx = parts.getOrNull(2)?.toIntOrNull()
        if (parts.size != 4 || parts[1].isBlank() || idx == null) throw IllegalStateException("Нет подключения к интернету: ${out.takeLast(300)}")
        return Uplink(parts[1], idx, parts[3])
    }

    /** После запуска xray: адрес адаптеру, весь трафик (IPv4 и IPv6) — в него, кроме самого сервера. */
    fun up(serverHost: String, up: Uplink) {
        val server = InetAddress.getByName(serverHost).hostAddress
        val tun = ConfigBuilder.WIN_TUN_NAME
        val deadline = System.currentTimeMillis() + 10_000
        var idx = ""
        while (idx.isBlank()) {
            idx = runCatching { ps("(Get-NetAdapter -Name '$tun' -ErrorAction Stop).ifIndex").trim() }.getOrDefault("")
            if (idx.isBlank()) {
                if (System.currentTimeMillis() > deadline) throw IllegalStateException("Адаптер VPN не появился")
                Thread.sleep(300)
            }
        }
        ps(
            "\$ErrorActionPreference='Stop'; \$t=$idx;" +
                // сервер — мимо TUN, через обычный шлюз
                " Remove-NetRoute -DestinationPrefix '$server/32' -Confirm:\$false -ErrorAction SilentlyContinue;" +
                " New-NetRoute -DestinationPrefix '$server/32' -InterfaceIndex ${up.index} -NextHop '${up.gateway}' -RouteMetric 1 -PolicyStore ActiveStore | Out-Null;" +
                " New-NetIPAddress -InterfaceIndex \$t -IPAddress ${ConfigBuilder.TUN_ADDRESS4} -PrefixLength 24 -PolicyStore ActiveStore -ErrorAction SilentlyContinue | Out-Null;" +
                " New-NetIPAddress -InterfaceIndex \$t -IPAddress ${ConfigBuilder.TUN_ADDRESS6} -PrefixLength 64 -PolicyStore ActiveStore -ErrorAction SilentlyContinue | Out-Null;" +
                // две половины адресов вместо 0.0.0.0/0: точнее обычного маршрута по умолчанию, его не трогаем
                " foreach (\$p in '0.0.0.0/1','128.0.0.0/1') { New-NetRoute -DestinationPrefix \$p -InterfaceIndex \$t -NextHop 0.0.0.0 -RouteMetric 1 -PolicyStore ActiveStore | Out-Null };" +
                " foreach (\$p in '::/1','8000::/1') { New-NetRoute -DestinationPrefix \$p -InterfaceIndex \$t -NextHop :: -RouteMetric 1 -PolicyStore ActiveStore -ErrorAction SilentlyContinue | Out-Null };" +
                " Set-DnsClientServerAddress -InterfaceIndex \$t -ServerAddresses ${ConfigBuilder.DNS}",
        )
    }

    /** Убрать маршрут к серверу (маршруты TUN исчезают вместе с адаптером, когда xray останавливается). */
    fun down(serverHost: String) {
        runCatching {
            val server = InetAddress.getByName(serverHost).hostAddress
            ps("Remove-NetRoute -DestinationPrefix '$server/32' -Confirm:\$false -ErrorAction SilentlyContinue")
        }
    }

    private fun ps(script: String): String {
        // -EncodedCommand (UTF-16LE в base64): Java на Windows портит кавычки внутри аргументов командной строки
        // без полосок прогресса: иначе PowerShell пишет их в вывод как CLIXML
        val full = "\$ProgressPreference='SilentlyContinue'; " + script
        val encoded = java.util.Base64.getEncoder().encodeToString(full.toByteArray(Charsets.UTF_16LE))
        val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-OutputFormat", "Text", "-EncodedCommand", encoded)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(30, TimeUnit.SECONDS)) { p.destroyForcibly(); throw IllegalStateException("PowerShell не ответил") }
        if (p.exitValue() != 0) throw IllegalStateException(out.trim().lines().lastOrNull { it.isNotBlank() } ?: "PowerShell: ошибка")
        return out
    }
}
