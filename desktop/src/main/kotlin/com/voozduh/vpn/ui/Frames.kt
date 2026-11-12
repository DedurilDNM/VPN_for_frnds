package com.voozduh.vpn.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image

/** Кадр шкафа из ресурсов (cab/…); на Android — свой Frames.kt с тем же именем. */
internal fun decodeFrame(name: String, @Suppress("UNUSED_PARAMETER") lowColor: Boolean): ImageBitmap? = runCatching {
    val bytes = Thread.currentThread().contextClassLoader.getResourceAsStream("cab/$name.jpg")!!.use { it.readBytes() }
    Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()
