package com.voozduh.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.io.File
import java.util.Properties

/**
 * Системный прокси Windows (HKCU\...\Internet Settings): через него в VPN идут браузеры и большинство программ.
 * Прежние настройки сохраняются в файл и возвращаются при отключении — и после аварийного выхода при следующем запуске.
 */
class SystemProxy(dir: File) {
    private val backup = File(dir, "proxy-backup.properties")
    val supported = System.getProperty("os.name").startsWith("Windows")

    fun enable(httpPort: Int) {
        if (!supported) return
        if (!backup.exists()) {
            val p = Properties()
            p.setProperty("enable", (intValue("ProxyEnable") ?: 0).toString())
            stringValue("ProxyServer")?.let { p.setProperty("server", it) }
            stringValue("ProxyOverride")?.let { p.setProperty("override", it) }
            backup.parentFile.mkdirs()
            backup.outputStream().use { p.store(it, "VOOZDUH: системный прокси до подключения") }
        }
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, "ProxyServer", "127.0.0.1:$httpPort")
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, "ProxyOverride", BYPASS)
        Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, KEY, "ProxyEnable", 1)
        refresh()
    }

    /** Вернуть, как было до подключения. Безопасно вызывать повторно. */
    fun disable() {
        if (!supported) return
        val p = Properties().also { if (backup.exists()) backup.inputStream().use(it::load) }
        Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, KEY, "ProxyEnable", p.getProperty("enable", "0").toInt())
        restore("ProxyServer", p.getProperty("server"))
        restore("ProxyOverride", p.getProperty("override"))
        backup.delete()
        refresh()
    }

    /** После аварийного выхода прокси мог остаться включённым на мёртвый порт — вернуть как было. */
    fun recoverAfterCrash() {
        if (supported && backup.exists()) disable()
    }

    private fun restore(name: String, value: String?) {
        if (value != null) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, name, value)
        else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, name))
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, name)
    }

    private fun intValue(name: String): Int? =
        if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, name))
            Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, KEY, name) else null

    private fun stringValue(name: String): String? =
        if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, name))
            Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, KEY, name) else null

    /** Сообщить программам, что настройки прокси изменились (иначе браузер подхватит их только после перезапуска). */
    private fun refresh() {
        runCatching {
            WinInet.INSTANCE.InternetSetOptionW(null, INTERNET_OPTION_SETTINGS_CHANGED, null, 0)
            WinInet.INSTANCE.InternetSetOptionW(null, INTERNET_OPTION_REFRESH, null, 0)
        }
    }

    private interface WinInet : StdCallLibrary {
        fun InternetSetOptionW(hInternet: Pointer?, option: Int, buffer: Pointer?, length: Int): Boolean

        companion object {
            val INSTANCE: WinInet by lazy { Native.load("wininet", WinInet::class.java, W32APIOptions.DEFAULT_OPTIONS) }
        }
    }

    companion object {
        private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
        private const val INTERNET_OPTION_SETTINGS_CHANGED = 39
        private const val INTERNET_OPTION_REFRESH = 37
        /** Мимо VPN: локальные адреса и домашняя сеть. */
        const val BYPASS = "localhost;127.*;10.*;172.16.*;172.17.*;172.18.*;172.19.*;172.2*;172.30.*;172.31.*;192.168.*;<local>"
    }
}
