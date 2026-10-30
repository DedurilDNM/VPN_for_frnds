package com.voozduh.vpn

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoTest {
    @Test
    fun onlyExactDemoCredentials() {
        assertTrue(Demo.matches(" Demo ", "demo"))
        assertTrue(Demo.matches("demo", "Demo ")) // автозаглавная буква и пробел от клавиатуры
        assertFalse(Demo.matches("demo", "Demo1"))
        assertFalse(Demo.matches("vasya", "demo"))
        assertNull(Demo.profile.server) // в демо нет сервера — VPN-сервис не запускается
    }
}
