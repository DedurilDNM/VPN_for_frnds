package com.voozduh.vpn.ui

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Откуда брать кадры 3D-рендера (assets/cab); задаётся в App.onCreate. */
object FrameSource {
    var assets: AssetManager? = null
}

/** Кадр шкафа из assets. [lowColor] — 16 бит на пиксель: вдвое меньше памяти, для мелькающих кадров дверей. */
internal fun decodeFrame(name: String, lowColor: Boolean): ImageBitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { if (lowColor) inPreferredConfig = Bitmap.Config.RGB_565 }
    FrameSource.assets!!.open("cab/$name.jpg").use { BitmapFactory.decodeStream(it, null, opts) }?.asImageBitmap()
}.getOrNull()
