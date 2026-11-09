package com.voozduh.vpn

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voozduh.vpn.ui.AdminScreen
import com.voozduh.vpn.ui.AppScreens
import com.voozduh.vpn.ui.HomeScreen
import com.voozduh.vpn.ui.ImportConfirmDialog
import com.voozduh.vpn.ui.LoginScreen
import com.voozduh.vpn.ui.VoozduhTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) XrayVpnService.start(this)
        else VpnState.set(VpnStatus.Failed(getString(R.string.err_vpn_permission)))
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        connect()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // тёмная комната и плакат на стене — светлые значки в статус- и нав-баре
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT))
        if (savedInstanceState == null) handleIntent(intent) // при повороте экрана ссылку не импортируем снова
        setContent {
            VoozduhTheme {
                val status by VpnState.status.collectAsStateWithLifecycle()
                val profile = vm.profile
                // во время перехода «плакат падает» экран приложения ещё виден — держим последний профиль
                var shown by remember { mutableStateOf(profile) }
                if (profile != null) shown = profile
                // доступ мог закрыться, пока VPN работал: сторож ядра отключился с ошибкой — проверяем профиль
                LaunchedEffect(status) { if (status is VpnStatus.Failed) vm.refresh() }
                // тёмная комната — светлые значки статус-бара; бумажная админка — тёмные
                val lightBars = vm.isAdmin && vm.adminOpen
                LaunchedEffect(lightBars) {
                    val style = if (lightBars) SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT) else SystemBarStyle.dark(AColor.TRANSPARENT)
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
                vm.pendingImport?.let { link ->
                    ImportConfirmDialog(link.host, onResult = vm::confirmImport)
                }
                AppScreens(
                    loggedIn = profile != null,
                    login = {
                        LoginScreen(
                            server = vm.server,
                            onServerChange = { vm.server = it },
                            busy = vm.busy,
                            error = vm.error,
                            onLogin = vm::login,
                            limit = vm.limit,
                            onLimitDismiss = { vm.limit = emptyList() },
                        )
                    },
                    home = {
                        val p = shown ?: return@AppScreens
                        if (vm.isAdmin && vm.adminOpen) {
                            BackHandler { vm.openAdmin(false) }
                            AdminScreen(
                                users = vm.adminUsers, traffic = vm.adminTraffic, busy = vm.adminBusy, error = vm.adminError, issued = vm.issued,
                                onBack = { vm.openAdmin(false) }, onRefresh = vm::adminLoad,
                                onCreate = vm::adminCreate, onToggle = vm::adminToggle, onNewPassword = vm::adminNewPassword,
                                onExpiry = vm::adminExpiry, onRotate = vm::adminRotate, onTrusted = vm::adminTrusted, onDevices = vm::adminDevices, onQuota = vm::adminQuota, onDeleteDevice = vm::adminDeleteDevice, onCreateLink = vm::adminCreateLink, issuedLink = vm.issuedLink,
                                onIssuedLinkDismiss = { vm.issuedLink = null }, onShareText = ::share, onDelete = vm::adminDelete,
                                onShare = { name, pw -> share(vm.shareText(name, pw)) },
                                onIssuedDismiss = { vm.issued = null },
                            )
                        } else {
                            HomeScreen(
                                p, status, onToggle = ::toggle, onLogout = vm::logout,
                                onAdmin = if (vm.isAdmin) ({ vm.openAdmin(true) }) else null,
                                update = vm.update, updateProgress = vm.updateProgress, updateError = vm.updateError,
                                onUpdate = vm::startUpdate, version = BuildConfig.VERSION_NAME,
                                onCheckUpdate = vm::checkUpdateManual, updateNote = vm.updateNote, onNoteShown = { vm.updateNote = null },
                                revoked = vm.revoked, onRefresh = vm::refresh,
                            )
                        }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.refresh()
    }

    private fun share(text: String) {
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
            "Поделиться доступом",
        ))
    }

    private fun handleIntent(intent: Intent?) {
        ImportLink.parse(intent?.dataString)?.let { vm.import(it) }
    }

    private fun toggle() {
        if (vm.demo) return vm.demoToggle()
        if (VpnState.isActive) {
            XrayVpnService.stop(this)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("asked_notif", false)
        ) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notif", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        connect()
    }

    private fun connect() {
        val request = VpnService.prepare(this)
        if (request != null) vpnPermission.launch(request) else XrayVpnService.start(this)
    }
}
