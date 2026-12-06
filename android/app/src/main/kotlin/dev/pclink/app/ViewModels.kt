package dev.pclink.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ConnectPreviewDto
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.DeviceStatusPayload
import dev.pclink.core.model.PairingPreviewDto
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.TelemetrySample
import dev.pclink.core.model.WsTypes
import dev.pclink.core.network.AuthState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class StartDestination { LOADING, CONNECT, DEVICES }

@HiltViewModel
class AppViewModel @Inject constructor(private val repo: PcLinkRepository) : ViewModel() {
    private val started = MutableStateFlow(false)

    val destination: StateFlow<StartDestination> = repo.authState.map { state ->
        when {
            state is AuthState.Unknown -> StartDestination.LOADING
            state is AuthState.LoggedIn && repo.savedServer != null -> StartDestination.DEVICES
            else -> StartDestination.CONNECT
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StartDestination.LOADING)

    init {
        viewModelScope.launch { repo.start(); started.value = true }
    }
}

data class ConnectUiState(
    val code: String = "",
    val busy: Boolean = false,
    /** The typed text is not a connection code. */
    val malformed: Boolean = false,
    val error: AppError? = null,
    val preview: ConnectPreviewDto? = null,
    val done: Boolean = false,
) {
    val complete: Boolean get() = ConnectionCode.clean(code).length == ConnectionCode.LENGTH
}

@HiltViewModel
class ConnectViewModel @Inject constructor(private val repo: PcLinkRepository) : ViewModel() {
    private val _state = MutableStateFlow(ConnectUiState())
    val state: StateFlow<ConnectUiState> = _state.asStateFlow()

    // Kept exactly as typed: rewriting the text while the keyboard composes drops characters. Case, dashes and
    // spaces are ignored when parsing.
    fun onCode(v: String) = _state.update { it.copy(code = v.take(24), malformed = false, error = null) }

    fun next() {
        val s = _state.value
        if (s.busy) return
        val code = ConnectionCode.parse(s.code) ?: return _state.update { it.copy(malformed = true) }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val r = repo.connectPreview(code)) {
                is AppResult.Success -> _state.update { it.copy(busy = false, preview = r.value) }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    fun confirm() {
        val code = ConnectionCode.parse(_state.value.code) ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val r = repo.connectConfirm(code)) {
                is AppResult.Success -> _state.update { it.copy(busy = false, done = true) }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    fun back() = _state.update { it.copy(preview = null, error = null) }
}

data class ServerUiState(val url: String = "", val busy: Boolean = false, val error: Boolean = false, val done: Boolean = false)

@HiltViewModel
class ServerViewModel @Inject constructor(private val repo: PcLinkRepository) : ViewModel() {
    private val _state = MutableStateFlow(ServerUiState(url = repo.savedServer ?: "http://"))
    val state: StateFlow<ServerUiState> = _state.asStateFlow()

    fun onUrl(v: String) = _state.update { it.copy(url = v, error = false) }

    fun connect() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = false) }
        viewModelScope.launch {
            val ok = repo.connect(_state.value.url)
            _state.update { it.copy(busy = false, error = !ok, done = ok) }
        }
    }
}

data class AuthUiState(
    val register: Boolean = false,
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: AppError? = null,
    val server: String? = null,
    val done: Boolean = false,
)

@HiltViewModel
class AuthViewModel @Inject constructor(private val repo: PcLinkRepository) : ViewModel() {
    private val _state = MutableStateFlow(AuthUiState(server = repo.savedServer))
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    fun update(f: (AuthUiState) -> AuthUiState) = _state.update { f(it).copy(error = null) }

    fun submit() {
        val s = _state.value
        if (s.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val r = if (s.register) repo.register(s.name, s.email, s.password) else repo.login(s.email, s.password)
            _state.update { it.copy(busy = false, error = (r as? AppResult.Failure)?.error, done = r is AppResult.Success) }
        }
    }
}

/** Whether the app can reach the PC Link server (which runs on the user's PC). */
enum class Reach { OK, PC_UNAVAILABLE, NO_NETWORK }

data class DevicesUiState(
    val loading: Boolean = true,
    val devices: List<DeviceDto> = emptyList(),
    val error: AppError? = null,
    val loggedOut: Boolean = false,
    val reach: Reach = Reach.OK,
)

@HiltViewModel
class DevicesViewModel @Inject constructor(private val repo: PcLinkRepository, private val vpnSwitch: VpnSwitchStore) : ViewModel() {
    /** The VPN switch on the list (0.11.1): hidden after the person confirmed, until Perfil turns it back on. */
    val vpnSwitchShown: StateFlow<Boolean> = vpnSwitch.shown
    fun hideVpnSwitch() = vpnSwitch.set(false)
    private val _state = MutableStateFlow(DevicesUiState())
    val state: StateFlow<DevicesUiState> = _state.asStateFlow()
    /** A VPN (Tailscale's) is up on this phone: the switch next to "Atualizar" (0.9.10). */
    val vpn: StateFlow<Boolean> = repo.network.vpn

    init {
        // The first load comes from DevicesScreen's resume effect, which also reloads on every return to the list.
        viewModelScope.launch {
            repo.realtime.events.filter { it.type == WsTypes.DEVICE_STATUS }.collect { env ->
                val p = runCatching { PcLinkJson.decodeFromJsonElement(DeviceStatusPayload.serializer(), env.payload) }.getOrNull()
                    ?: return@collect
                _state.update { s -> s.copy(devices = s.devices.map { if (it.id == p.deviceId) it.copy(online = p.online, lastSeenAt = p.lastSeenAt ?: it.lastSeenAt, paused = p.paused, locked = p.locked) else it }) }
            }
        }
        // Back on a network: try the server again right away.
        viewModelScope.launch {
            repo.network.online.collect { online ->
                if (online && _state.value.reach != Reach.OK) refresh()
                else if (!online) _state.update { it.copy(reach = Reach.NO_NETWORK, devices = it.devices.map { d -> d.copy(online = false) }) }
            }
        }
        // Another Wi-Fi, mobile data or the VPN came up: the PC may now answer at another address.
        viewModelScope.launch {
            repo.network.changes.collect { if (it > 0 && _state.value.reach != Reach.OK) refresh() }
        }
    }

    private var refreshing: kotlinx.coroutines.Job? = null

    fun refresh() {
        if (refreshing?.isActive == true) return
        _state.update { it.copy(loading = true, error = null) }
        refreshing = viewModelScope.launch {
            // "Atualizar" starts over: fresh connections and realtime, then the PC's other addresses (LAN, Tailscale).
            repo.reconnect()
            var r = repo.devices()
            if (r is AppResult.Failure && (r.error is AppError.Network || r.error is AppError.Timeout) && repo.ensureServer()) {
                r = repo.devices()
            }
            when (r) {
                is AppResult.Success -> _state.update { it.copy(loading = false, devices = r.value, reach = Reach.OK) }
                is AppResult.Failure -> _state.update { s ->
                    if (r.error is AppError.Network || r.error is AppError.Timeout) {
                        // The PC (and its server) is off, asleep or on another network — or the phone has no network.
                        // The phone stays signed in; only "Sair" signs out.
                        s.copy(
                            loading = false,
                            devices = s.devices.map { it.copy(online = false) }.ifEmpty { repo.cachedDevices() },
                            reach = if (repo.network.online.value) Reach.PC_UNAVAILABLE else Reach.NO_NETWORK,
                        )
                    } else {
                        s.copy(loading = false, error = r.error)
                    }
                }
            }
        }
    }

    fun logout() { viewModelScope.launch { repo.logout(); _state.update { it.copy(loggedOut = true) } } }
}

data class PairUiState(
    val code: String = "",
    val preview: PairingPreviewDto? = null,
    val name: String = "",
    val busy: Boolean = false,
    val error: AppError? = null,
    val pairedId: String? = null,
)

@HiltViewModel
class PairViewModel @Inject constructor(private val repo: PcLinkRepository) : ViewModel() {
    private val _state = MutableStateFlow(PairUiState())
    val state: StateFlow<PairUiState> = _state.asStateFlow()

    fun onCode(v: String) = _state.update { it.copy(code = v.take(24), error = null) }
    fun onName(v: String) = _state.update { it.copy(name = v.take(64)) }

    fun next() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val r = repo.preview(_state.value.code)) {
                is AppResult.Success -> _state.update { it.copy(busy = false, preview = r.value, name = r.value.hostname ?: "PC") }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    fun confirm() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val s = _state.value
            when (val r = repo.confirm(s.code, s.name.ifBlank { s.preview?.hostname ?: "PC" })) {
                is AppResult.Success -> _state.update { it.copy(busy = false, pairedId = r.value.id) }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    fun back() = _state.update { it.copy(preview = null, error = null) }
}

data class DashboardUiState(
    val device: DeviceDto? = null,
    val sample: TelemetrySample? = null,
    val cpuHistory: List<Float?> = emptyList(),
    val removed: Boolean = false,
    /** The power action in flight, if any. */
    val powerBusy: dev.pclink.core.model.CommandType? = null,
    val powerOutcome: PowerOutcome? = null,
)

/** Result of the last power action, shown under the buttons. */
sealed interface PowerOutcome {
    data class Done(val type: dev.pclink.core.model.CommandType) : PowerOutcome
    data object Offline : PowerOutcome
    data object Paused : PowerOutcome
    data object Denied : PowerOutcome
    data object TimedOut : PowerOutcome
    data object Failed : PowerOutcome
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repo: PcLinkRepository,
    savedState: androidx.lifecycle.SavedStateHandle,
    private val layout: TileLayoutStore,
) : ViewModel() {
    private val deviceId: String = checkNotNull(savedState["id"])

    /** The tile order chosen for this PC (0.9.3); null = the default rows. */
    val tileOrder: StateFlow<List<String>?> = layout.orders.map { it[deviceId] }
        .stateIn(viewModelScope, SharingStarted.Eagerly, layout.orders.value[deviceId])

    /** Long press and drag: [from] and [to] swap places among the tiles [shown] now. */
    fun moveTile(shown: List<String>, from: String, to: String) {
        layout.save(deviceId, dev.pclink.app.moveTile(shown, from, to))
    }

    fun resetTiles() = layout.reset(deviceId)
    private val _state = MutableStateFlow(DashboardUiState())
    val state: StateFlow<DashboardUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            (repo.device(deviceId) as? AppResult.Success)?.let { r -> _state.update { it.copy(device = r.value) } }
        }
        viewModelScope.launch {
            repo.realtime.events.collect { env ->
                when (env.type) {
                    WsTypes.TELEMETRY_SAMPLE -> {
                        val s = runCatching { PcLinkJson.decodeFromJsonElement(TelemetrySample.serializer(), env.payload) }.getOrNull()
                        if (s != null && (s.deviceId == deviceId || env.deviceId == deviceId)) {
                            _state.update { st ->
                                st.copy(sample = s, cpuHistory = (st.cpuHistory + s.cpu?.usagePercent?.toFloat()).takeLast(30))
                            }
                        }
                    }
                    WsTypes.DEVICE_STATUS -> {
                        val p = runCatching { PcLinkJson.decodeFromJsonElement(DeviceStatusPayload.serializer(), env.payload) }.getOrNull()
                        if (p?.deviceId == deviceId) _state.update { it.copy(device = it.device?.copy(online = p.online, paused = p.paused, locked = p.locked)) }
                    }
                }
            }
        }
        repo.realtime.subscribeTelemetry(deviceId)
    }

    fun remove() {
        viewModelScope.launch {
            if (repo.removeDevice(deviceId) is AppResult.Success) _state.update { it.copy(removed = true) }
        }
    }

    /** The owner allows (or stops allowing) power actions from this account. */
    fun setPowerAllowed(allowed: Boolean) {
        val d = _state.value.device ?: return
        viewModelScope.launch {
            val r = repo.setPermission(d, dev.pclink.core.model.Permission.POWER, allowed)
            if (r is AppResult.Success) _state.update { it.copy(device = r.value.copy(online = it.device?.online ?: r.value.online), powerOutcome = null) }
        }
    }

    fun power(type: dev.pclink.core.model.CommandType) {
        if (_state.value.powerBusy != null) return
        _state.update { it.copy(powerBusy = type, powerOutcome = null) }
        viewModelScope.launch {
            val params = if (type == dev.pclink.core.model.CommandType.POWER_SHUTDOWN || type == dev.pclink.core.model.CommandType.POWER_RESTART)
                kotlinx.serialization.json.buildJsonObject { put("delaySeconds", kotlinx.serialization.json.JsonPrimitive(0)) }
            else kotlinx.serialization.json.JsonObject(emptyMap())
            val outcome = powerOutcome(type, repo.runCommand(deviceId, type, params))
            _state.update { it.copy(powerBusy = null, powerOutcome = outcome) }
        }
    }

    override fun onCleared() {
        repo.realtime.unsubscribeTelemetry(deviceId)
    }
}

/** Maps a command's result to what the dashboard shows; pure so it is unit-tested. */
internal fun powerOutcome(type: dev.pclink.core.model.CommandType, r: AppResult<dev.pclink.core.model.CommandDto>): PowerOutcome = when (r) {
    is AppResult.Success -> when (r.value.status) {
        dev.pclink.core.model.CommandStatus.SUCCEEDED -> PowerOutcome.Done(type)
        dev.pclink.core.model.CommandStatus.EXPIRED -> PowerOutcome.TimedOut
        else -> when {
            r.value.error?.toString()?.contains("PERMISSION_DENIED") == true -> PowerOutcome.Denied
            r.value.error?.toString()?.contains("DEVICE_PAUSED") == true -> PowerOutcome.Paused
            else -> PowerOutcome.Failed
        }
    }
    is AppResult.Failure -> when (val e = r.error) {
        dev.pclink.core.model.AppError.Timeout -> PowerOutcome.TimedOut
        is dev.pclink.core.model.AppError.Api -> when (e.code) {
            dev.pclink.core.model.ErrorCode.DEVICE_OFFLINE -> PowerOutcome.Offline
            dev.pclink.core.model.ErrorCode.DEVICE_PAUSED -> PowerOutcome.Paused
            dev.pclink.core.model.ErrorCode.PERMISSION_DENIED -> PowerOutcome.Denied
            else -> PowerOutcome.Failed
        }
        else -> PowerOutcome.Failed
    }
}

data class ProfileUiState(
    val server: String? = null,
    val pcs: List<DeviceDto> = emptyList(),
    /** The phone reaches the PC at its Tailscale address; null = not checked (no address known yet). */
    val viaTailscale: Boolean? = null,
    val checking: Boolean = false,
    val loggedOut: Boolean = false,
)

/** Profile (0.9.9): this phone, the PC's Tailscale (state and account) and the phone's Tailscale VPN. */
@HiltViewModel
class ProfileViewModel @Inject constructor(private val repo: PcLinkRepository, private val vpnSwitch: VpnSwitchStore) : ViewModel() {
    /** Whether the VPN switch shows on the PC list (0.11.1). */
    val vpnSwitchShown: StateFlow<Boolean> = vpnSwitch.shown
    fun setVpnSwitchShown(shown: Boolean) = vpnSwitch.set(shown)
    private val _state = MutableStateFlow(ProfileUiState(server = repo.savedServer, pcs = repo.cachedDevices()))
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()
    /** A VPN is up on this phone (Tailscale's, when it is the one installed). */
    val vpn: StateFlow<Boolean> = repo.network.vpn

    init {
        load()
        viewModelScope.launch { repo.network.changes.collect { if (it > 0) load() } }
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(checking = true) }
            val pcs = (repo.devices() as? AppResult.Success)?.value ?: repo.cachedDevices()
            _state.update { it.copy(server = repo.savedServer, pcs = pcs) }
            val ip = pcs.firstNotNullOfOrNull { it.tailscale?.ip ?: it.tailscaleIp }
            val reach = ip?.let { repo.answersAt(it) }
            _state.update { it.copy(viaTailscale = reach, checking = false) }
        }
    }

    fun logout() { viewModelScope.launch { repo.logout(); _state.update { it.copy(loggedOut = true) } } }
}
