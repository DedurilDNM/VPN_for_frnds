package com.voozduh.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.voozduh.vpn.AppVersion
import com.voozduh.vpn.LimitDevice
import com.voozduh.vpn.Profile
import com.voozduh.vpn.VpnStatus
import com.voozduh.vpn.ui.HomeScreen
import com.voozduh.vpn.ui.LoginScreen
import com.voozduh.vpn.ui.VoozduhTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Экраны рисуются без окна (в CI и локально): ловит падения при отрисовке во всех состояниях.
 * RENDER_DIR=папка — ещё и сохраняет картинки, чтобы посмотреть глазами.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ScreensRenderTest {
    private val profile = Profile("artem", null, true, null, trafficMonth = 14L * 1024 * 1024 * 1024, monthlyGb = 50)

    private fun shot(name: String, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(780, 1688, Density(2f)) { VoozduhTheme { content() } }
        var t = 0L
        repeat(40) { scene.render(t); t += 100_000_000L } // 4 с анимаций
        val img = scene.render(t)
        val png = img.encodeToData(EncodedImageFormat.PNG)!!.bytes
        assertTrue(png.size > 10_000, name)
        System.getenv("RENDER_DIR")?.let { File(it).mkdirs(); File(it, "$name.png").writeBytes(png) }
        scene.close()
    }

    @Test
    fun allStatesRender() {
        com.voozduh.vpn.ui.Cab.sync = true
        shot("login") { LoginScreen("https://vpn.example", {}, false, null, { _, _ -> }) }
        shot("login-denied") { LoginScreen("https://vpn.example", {}, false, "Неверный логин или пароль", { _, _ -> }) }
        shot("login-limit") {
            LoginScreen("https://vpn.example", {}, false, "Все места заняты", { _, _ -> },
                limit = listOf(LimitDevice("Телефон · Pixel 7", System.currentTimeMillis() / 1000), LimitDevice("Компьютер · DESKTOP-1", 1)))
        }
        shot("home-off") { HomeScreen(profile, VpnStatus.Stopped, {}, {}, version = "52") }
        shot("home-wait") { HomeScreen(profile, VpnStatus.Connecting, {}, {}, version = "52") }
        shot("home-on") { HomeScreen(profile, VpnStatus.Connected(System.currentTimeMillis() - 754_000), {}, {}, version = "52") }
        shot("home-dead") { HomeScreen(profile, VpnStatus.Failed("Сервер не отвечает"), {}, {}, version = "52") }
        shot("home-update") {
            HomeScreen(profile, VpnStatus.Stopped, {}, {}, version = "52", update = AppVersion(53, "53", 1, ""), updateProgress = 0.47f)
        }
        shot("home-revoked") { HomeScreen(profile, VpnStatus.Stopped, {}, {}, version = "52", revoked = "401") }
    }
}
