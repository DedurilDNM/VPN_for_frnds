package com.voozduh.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.voozduh.vpn.ui.AdminScreen
import com.voozduh.vpn.ui.AppScreens
import com.voozduh.vpn.ui.HomeScreen
import com.voozduh.vpn.ui.LoginScreen
import com.voozduh.vpn.ui.VoozduhTheme

fun main() = application {
    val scope = rememberCoroutineScope()
    val state = remember { AppState(scope) }
    val quit = {
        state.shutdown() // вернуть системный прокси и остановить ядро
        exitApplication()
    }
    state.exitApp = quit
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { state.shutdown() } })
    Window(
        onCloseRequest = quit,
        title = "VOOZDUH VPN",
        icon = painterResource("icon.png"),
        state = rememberWindowState(size = DpSize(420.dp, 860.dp)),
    ) {
        val clipboard = LocalClipboardManager.current
        VoozduhTheme {
            val profile = state.profile
            var shown by remember { mutableStateOf(profile) }
            if (profile != null) shown = profile
            AppScreens(
                loggedIn = profile != null,
                login = {
                    LoginScreen(
                        server = state.server,
                        onServerChange = { state.server = it },
                        busy = state.busy,
                        error = state.error,
                        onLogin = state::login,
                        limit = state.limit,
                        onLimitDismiss = { state.limit = emptyList() },
                    )
                },
                home = {
                    val p = shown ?: return@AppScreens
                    if (state.isAdmin && state.adminOpen) AdminScreen(
                        users = state.adminUsers, traffic = state.adminTraffic, busy = state.adminBusy,
                        error = state.adminError, issued = state.issued,
                        onBack = { state.openAdmin(false) }, onRefresh = state::adminLoad,
                        onCreate = state::adminCreate, onToggle = state::adminToggle, onNewPassword = state::adminNewPassword,
                        onExpiry = state::adminExpiry, onRotate = state::adminRotate, onTrusted = state::adminTrusted,
                        onDevices = state::adminDevices, onQuota = state::adminQuota, onDeleteDevice = state::adminDeleteDevice, onCreateLink = state::adminCreateLink, issuedLink = state.issuedLink,
                        onIssuedLinkDismiss = { state.issuedLink = null },
                        onShareText = { clipboard.setText(AnnotatedString(it)) }, onDelete = state::adminDelete,
                        onShare = { name, pw -> clipboard.setText(AnnotatedString(state.shareText(name, pw))) },
                        onIssuedDismiss = { state.issued = null },
                    ) else HomeScreen(
                        p, state.status, onToggle = state::toggle, onLogout = state::logout,
                        onAdmin = if (state.isAdmin) ({ state.openAdmin(true) }) else null,
                        update = state.update, updateProgress = state.updateProgress, updateError = state.updateError,
                        onUpdate = { state.startUpdate(quit) }, version = BuildInfo.versionName,
                        onCheckUpdate = state::checkUpdateManual, updateNote = state.updateNote, onNoteShown = { state.updateNote = null },
                        revoked = state.revoked, onRefresh = state::refresh,
                        fullTunnel = state.fullTunnel, onFullTunnel = state::toggleFullTunnel,
                    )
                },
            )
        }
    }
}
