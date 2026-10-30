package com.voozduh.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface VpnStatus {
    data object Stopped : VpnStatus
    data object Connecting : VpnStatus
    data class Connected(val since: Long) : VpnStatus
    data object Stopping : VpnStatus
    data class Failed(val message: String) : VpnStatus
}

object VpnState {
    private val _status = MutableStateFlow<VpnStatus>(VpnStatus.Stopped)
    val status: StateFlow<VpnStatus> = _status
    fun set(s: VpnStatus) { _status.value = s }
    val isActive get() = _status.value.let { it is VpnStatus.Connected || it is VpnStatus.Connecting }
}
