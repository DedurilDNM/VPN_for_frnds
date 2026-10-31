package com.voozduh.vpn

/** Демо-режим: посмотреть приложение без сервера. Настоящий VPN не включается. */
object Demo {
    const val LOGIN = "demo"

    fun matches(username: String, password: String) =
        username.trim().equals(LOGIN, ignoreCase = true) && password.trim().equals(LOGIN, ignoreCase = true)

    val profile = Profile(username = "demo (демо-режим)", expiresAt = null, active = true, server = null)
}
