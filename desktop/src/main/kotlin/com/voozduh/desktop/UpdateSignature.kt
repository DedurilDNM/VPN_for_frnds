package com.voozduh.desktop

import java.io.File
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Подпись обновлений Windows (Ed25519). Закрытый ключ — только в секретах GitHub (CI подписывает установщик);
 * здесь открытый. Даже захватив панель или токен автозагрузки, чужой установщик не подсунуть.
 */
object UpdateSignature {
    const val PUBLIC_KEY = "MCowBQYDK2VwAyEA+wH2C4NQCOmdm8MgPknTIQXxr5FuIKHbgwquyWO5E5I="

    fun verify(file: File, signatureB64: String, publicKeyB64: String = PUBLIC_KEY): Boolean = runCatching {
        if (signatureB64.isBlank()) return false
        val key: PublicKey = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64)))
        val sig = Signature.getInstance("Ed25519")
        sig.initVerify(key)
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                sig.update(buf, 0, n)
            }
        }
        sig.verify(Base64.getDecoder().decode(signatureB64))
    }.getOrDefault(false)
}
