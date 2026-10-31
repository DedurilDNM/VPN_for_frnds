package com.voozduh.vpn

import com.voozduh.vpn.ui.formatBytes
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun bytes() {
        assertEquals("0 Б", formatBytes(0))
        assertEquals("2 КБ", formatBytes(1536))
        assertEquals("5.0 МБ", formatBytes(5L * 1024 * 1024))
        assertEquals("3.5 ГБ", formatBytes(3L * 1024 * 1024 * 1024 + 512L * 1024 * 1024))
    }
}
