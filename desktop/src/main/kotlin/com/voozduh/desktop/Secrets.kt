package com.voozduh.desktop

import com.sun.jna.platform.win32.Crypt32Util
import java.util.Base64

/** DPAPI Windows (CryptProtectData, область текущего пользователя). Вне Windows — null: хранится как есть. */
object Secrets {
    private val windows = System.getProperty("os.name").startsWith("Windows")

    fun protect(plain: String): String? = if (!windows) null else runCatching {
        Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(plain.toByteArray(Charsets.UTF_8)))
    }.getOrNull()

    fun unprotect(enc: String): String? = if (!windows) null else runCatching {
        String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(enc)), Charsets.UTF_8)
    }.getOrNull()
}
