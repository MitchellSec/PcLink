package dev.pclink.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pclink.app.AuthViewModel
import dev.pclink.app.ConnectViewModel
import dev.pclink.app.DashboardViewModel
import dev.pclink.app.DevicesViewModel
import dev.pclink.app.PairViewModel
import dev.pclink.app.R
import dev.pclink.app.ServerViewModel
import dev.pclink.core.designsystem.component.ConnectionBadge
import dev.pclink.core.designsystem.component.ConnectionStatus
import dev.pclink.core.designsystem.component.MetricTile
import dev.pclink.core.designsystem.component.PcButton
import dev.pclink.core.designsystem.component.PcButtonStyle
import dev.pclink.core.designsystem.component.PcCard
import dev.pclink.core.designsystem.component.Sparkline
import dev.pclink.core.designsystem.theme.PcLinkShapes
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import dev.pclink.core.model.DeviceDto
import java.util.Locale
import kotlin.math.roundToInt

// ---------- Connect (code from the PC) ----------

@Composable
fun ConnectScreen(onConnected: () -> Unit, onAdvanced: () -> Unit, vm: ConnectViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onConnected() }
    PcScreen {
        val p = s.preview
        if (p == null) {
            UpdateBanner()
            Headline(stringResource(R.string.connect_eyebrow), stringResource(R.string.connect_title), stringResource(R.string.connect_body))
            Spacer(Modifier.height(Spacing.s))
            PcField(s.code, vm::onCode, stringResource(R.string.connect_code), placeholder = "XXXXX-XXXXX-XXXXX", mono = true, code = true)
            if (s.malformed) Notice(stringResource(R.string.connect_malformed), error = true)
            s.error?.let { Notice(connectErrorText(it), error = true) }
            Spacer(Modifier.weight(1f))
            PcButton(stringResource(R.string.pair_next), vm::next, Modifier.fillMaxWidth(), loading = s.busy, enabled = s.complete)
            PcButton(stringResource(R.string.connect_advanced), onAdvanced, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT)
            PreviewTag()
            AppVersion()
        } else {
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = vm::back) {
                    Text(stringResource(dev.pclink.core.designsystem.R.string.ds_back), color = PcLinkTheme.colors.text)
                }
            }
            Headline(stringResource(R.string.connect_eyebrow), stringResource(R.string.pair_title_check), stringResource(R.string.pair_body_check), topSpace = false)
            PcCard {
                Overline(stringResource(R.string.pair_fingerprint))
                Spacer(Modifier.height(Spacing.xs))
                Text(p.fingerprint.replace("-", " "), style = PcLinkTheme.typography.headline.copy(fontFamily = PcLinkTheme.typography.metric.fontFamily),
                    color = PcLinkTheme.colors.text)
                Spacer(Modifier.height(Spacing.s))
                Text(listOfNotNull(p.hostname, p.manufacturer, p.model, p.osVersion).joinToString(" · "),
                    style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            }
            Text(stringResource(R.string.connect_owner_note), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            s.error?.let { Notice(connectErrorText(it), error = true) }
            Spacer(Modifier.weight(1f))
            PcButton(stringResource(R.string.connect_confirm), vm::confirm, Modifier.fillMaxWidth(), loading = s.busy)
        }
    }
}

/** Errors of the connect flow: an unreachable server is the PC being off, asleep or on another network. */
@Composable
private fun connectErrorText(e: dev.pclink.core.model.AppError): String = when {
    e == dev.pclink.core.model.AppError.Network || e == dev.pclink.core.model.AppError.Timeout ->
        stringResource(R.string.connect_unreachable)
    e is dev.pclink.core.model.AppError.Api && e.code == dev.pclink.core.model.ErrorCode.FORBIDDEN ->
        stringResource(R.string.connect_not_personal)
    else -> errorText(e)
}

// ---------- Server ----------

@Composable
fun ServerScreen(onConnected: () -> Unit, onUseCode: () -> Unit, vm: ServerViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onConnected() }
    PcScreen {
        Headline(stringResource(R.string.server_eyebrow), stringResource(R.string.server_title), stringResource(R.string.server_body))
        Spacer(Modifier.height(Spacing.s))
        PcField(s.url, vm::onUrl, stringResource(R.string.server_label), placeholder = stringResource(R.string.server_hint),
            keyboardType = KeyboardType.Uri, mono = true)
        if (s.error) Notice(stringResource(R.string.server_unreachable), error = true)
        if (s.url.startsWith("http://") && s.url.length > 8) Notice(stringResource(R.string.server_insecure))
        Spacer(Modifier.weight(1f))
        PcButton(stringResource(R.string.server_check), vm::connect, Modifier.fillMaxWidth(), loading = s.busy, enabled = s.url.length > 8)
        PcButton(stringResource(R.string.connect_use_code), onUseCode, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT)
        PreviewTag()
    }
}

// ---------- Auth ----------

@Composable
fun AuthScreen(onSignedIn: () -> Unit, onChangeServer: () -> Unit, vm: AuthViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onSignedIn() }
    PcScreen {
        Headline(
            stringResource(R.string.auth_eyebrow),
            stringResource(if (s.register) R.string.auth_title_register else R.string.auth_title_login),
            s.server,
        )
        Spacer(Modifier.height(Spacing.s))
        if (s.register) PcField(s.name, { v -> vm.update { it.copy(name = v) } }, stringResource(R.string.auth_name))
        PcField(s.email, { v -> vm.update { it.copy(email = v) } }, stringResource(R.string.auth_email), keyboardType = KeyboardType.Email)
        PcField(s.password, { v -> vm.update { it.copy(password = v) } }, stringResource(R.string.auth_password), password = true)
        if (s.register) Text(stringResource(R.string.auth_password_rules), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        s.error?.let {
            val closed = s.register && it is dev.pclink.core.model.AppError.Api && it.code == dev.pclink.core.model.ErrorCode.FORBIDDEN
            Notice(if (closed) stringResource(R.string.auth_registration_closed) else errorText(it), error = true)
        }
        Spacer(Modifier.weight(1f))
        val valid = s.email.contains('@') && s.password.length >= (if (s.register) 10 else 1) && (!s.register || s.name.isNotBlank())
        PcButton(stringResource(if (s.register) R.string.auth_register else R.string.auth_login), vm::submit,
            Modifier.fillMaxWidth(), loading = s.busy, enabled = valid)
        PcButton(stringResource(if (s.register) R.string.auth_switch_to_login else R.string.auth_switch_to_register),
            { vm.update { it.copy(register = !it.register) } }, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT)
        PcButton(stringResource(R.string.auth_change_server), onChangeServer, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT)
    }
}

// ---------- Devices ----------

@Composable
fun DevicesScreen(onOpen: (String) -> Unit, onPair: () -> Unit, onProfile: () -> Unit, onLoggedOut: () -> Unit, vm: DevicesViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.loggedOut) { if (s.loggedOut) onLoggedOut() }
    // Reload whenever the list becomes visible again (e.g. back from pairing or the dashboard).
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    // While the PC is unavailable, check again every 10 s so it comes back by itself when the PC is turned on.
    if (s.reach == dev.pclink.app.Reach.PC_UNAVAILABLE) {
        LaunchedEffect(s.reach) {
            while (true) { kotlinx.coroutines.delay(10_000); vm.refresh() }
        }
    }
    // 0.9.10: the Tailscale VPN switch sits next to "Atualizar" when Tailscale is on this phone.
    val context = androidx.compose.ui.platform.LocalContext.current
    var tailscale by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(dev.pclink.app.TailscaleApp.installed(context)) }
    LifecycleResumeEffect(context) {
        tailscale = dev.pclink.app.TailscaleApp.installed(context)
        onPauseOrDispose { }
    }
    val vpn by vm.vpn.collectAsStateWithLifecycle()
    val toggle = rememberVpnToggle(vm.vpn, onSettled = vm::refresh)
    // 0.11.1: touching "VPN" offers to hide the switch; once confirmed it stays hidden (Perfil brings it back).
    val vpnShown by vm.vpnSwitchShown.collectAsStateWithLifecycle()
    var askHideVpn by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (askHideVpn) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { askHideVpn = false },
            title = { Text(stringResource(R.string.vpn_hide_title)) },
            text = { Text(stringResource(R.string.vpn_hide_body)) },
            confirmButton = {
                TextButton(onClick = { askHideVpn = false; vm.hideVpnSwitch() }) { Text(stringResource(R.string.vpn_hide_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { askHideVpn = false }) { Text(stringResource(R.string.quick_cancel)) }
            },
        )
    }
    PcScreen {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (tailscale && vpnShown) {
                Text(stringResource(R.string.devices_vpn), style = PcLinkTheme.typography.label, color = PcLinkTheme.colors.text,
                    modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = stringResource(R.string.vpn_hide_confirm)) { askHideVpn = true }.padding(Spacing.xs))
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = Spacing.xs))
                VpnSwitch(toggle, vpn)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = Spacing.xs))
            }
            TextButton(onClick = vm::refresh) { Text(stringResource(R.string.devices_refresh), color = PcLinkTheme.colors.text) }
            TextButton(onClick = onProfile) { Text(stringResource(R.string.devices_profile), color = PcLinkTheme.colors.text) }
        }
        Spacer(Modifier.height(40.dp))
        Overline(pluralStringResource(R.plurals.devices_count, s.devices.size, s.devices.size, s.devices.count { it.online }))
        Text(stringResource(R.string.devices_title), style = PcLinkTheme.typography.display, color = PcLinkTheme.colors.text)
        s.error?.let { Notice(errorText(it), error = true) }
        UpdateBanner()
        if (toggle.openedByHand) Notice(stringResource(R.string.ts_vpn_by_hand))
        when (s.reach) {
            dev.pclink.app.Reach.PC_UNAVAILABLE -> Notice(stringResource(R.string.devices_pc_unavailable), error = false)
            dev.pclink.app.Reach.NO_NETWORK -> Notice(stringResource(R.string.devices_no_network), error = true)
            dev.pclink.app.Reach.OK -> Unit
        }
        if (!s.loading && s.devices.isEmpty() && s.error == null && s.reach == dev.pclink.app.Reach.OK) {
            PcCard {
                Text(stringResource(R.string.devices_empty_title), style = PcLinkTheme.typography.headline, color = PcLinkTheme.colors.text)
                Spacer(Modifier.height(Spacing.xs))
                Text(stringResource(R.string.devices_empty_body), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
            }
        }
        s.devices.forEach { d -> DeviceCard(d) { onOpen(d.id) } }
        Spacer(Modifier.weight(1f))
        PcButton(stringResource(R.string.devices_pair), onPair, Modifier.fillMaxWidth())
        AppVersion()
    }
}

@Composable
private fun DeviceCard(d: DeviceDto, onClick: () -> Unit) {
    PcCard(onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(d.name, style = PcLinkTheme.typography.headline, color = PcLinkTheme.colors.text, modifier = Modifier.weight(1f))
            ConnectionBadge(if (d.online) ConnectionStatus.ONLINE else ConnectionStatus.OFFLINE)
        }
        Spacer(Modifier.height(Spacing.xs))
        Overline(listOfNotNull(d.hostname, d.osVersion).joinToString(" · "))
    }
}

// ---------- Pair ----------

@Composable
fun PairScreen(onClose: () -> Unit, onPaired: (String) -> Unit, vm: PairViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.pairedId) { s.pairedId?.let(onPaired) }
    PcScreen {
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = { if (s.preview != null) vm.back() else onClose() }) {
                Text(stringResource(dev.pclink.core.designsystem.R.string.ds_back), color = PcLinkTheme.colors.text)
            }
        }
        val p = s.preview
        if (p == null) {
            Headline(stringResource(R.string.pair_eyebrow), stringResource(R.string.pair_title_code), stringResource(R.string.pair_body_code), topSpace = false)
            Spacer(Modifier.height(Spacing.s))
            PcField(s.code, vm::onCode, stringResource(R.string.pair_code), placeholder = "ABCD2345", mono = true, code = true)
            s.error?.let { Notice(errorText(it), error = true) }
            Spacer(Modifier.weight(1f))
            PcButton(stringResource(R.string.pair_next), vm::next, Modifier.fillMaxWidth(), loading = s.busy,
                enabled = dev.pclink.app.ConnectionCode.clean(s.code).length.let { it == 8 || it == dev.pclink.app.ConnectionCode.LENGTH })
        } else {
            Headline(stringResource(R.string.pair_eyebrow), stringResource(R.string.pair_title_check), stringResource(R.string.pair_body_check), topSpace = false)
            PcCard {
                Overline(stringResource(R.string.pair_fingerprint))
                Spacer(Modifier.height(Spacing.xs))
                Text(p.fingerprint.replace("-", " "), style = PcLinkTheme.typography.headline.copy(fontFamily = PcLinkTheme.typography.metric.fontFamily),
                    color = PcLinkTheme.colors.text)
                Spacer(Modifier.height(Spacing.s))
                Text(listOfNotNull(p.hostname, p.manufacturer, p.model, p.osVersion).joinToString(" · "),
                    style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            }
            PcField(s.name, vm::onName, stringResource(R.string.pair_name))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = true, onCheckedChange = null, enabled = false,
                    colors = CheckboxDefaults.colors(disabledCheckedColor = PcLinkTheme.colors.primary))
                Spacer(Modifier.padding(start = Spacing.s))
                Text(stringResource(R.string.pair_perm_monitor), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text)
            }
            s.error?.let { Notice(errorText(it), error = true) }
            Spacer(Modifier.weight(1f))
            PcButton(stringResource(R.string.pair_confirm), vm::confirm, Modifier.fillMaxWidth(), loading = s.busy)
        }
    }
}

// ---------- Dashboard ----------

/** The tabs of the PC page (0.9.7), in bar order. */
enum class DashTab(val label: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    SUMMARY(R.string.dash_tab_summary, androidx.compose.material.icons.Icons.Outlined.Speed),
    SCREEN(R.string.dash_tab_screen, androidx.compose.material.icons.Icons.Outlined.DesktopWindows),
    CONTROLS(R.string.dash_tab_controls, androidx.compose.material.icons.Icons.Outlined.Tune),
    POWER(R.string.dash_tab_power, androidx.compose.material.icons.Icons.Outlined.PowerSettingsNew),
    SETTINGS(R.string.dash_tab_settings, androidx.compose.material.icons.Icons.Outlined.Settings),
}

@Composable
fun DashboardScreen(onBack: () -> Unit, onRemoved: () -> Unit, onProcesses: () -> Unit, onFiles: () -> Unit, onLiveView: (Int) -> Unit, vm: DashboardViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.removed) { if (s.removed) onRemoved() }
    val d = s.device
    val t = s.sample
    // Kept across rotation and coming back from the live view.
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(DashTab.SUMMARY) }
    Column(Modifier.fillMaxSize()) {
        // One scroll position per tab, so switching tabs does not jump.
        val scroll = DashTab.entries.associateWith { rememberScrollState() }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .imePadding()
                .verticalScroll(scroll.getValue(tab))
                .padding(horizontal = Spacing.gutterPhone, vertical = Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text(stringResource(dev.pclink.core.designsystem.R.string.ds_back), color = PcLinkTheme.colors.text) }
                Spacer(Modifier.weight(1f))
                if (d != null) ConnectionBadge(if (d.online) ConnectionStatus.ONLINE else ConnectionStatus.OFFLINE)
            }
            if (tab == DashTab.SUMMARY) {
                Overline(listOfNotNull(d?.osVersion, t?.cpu?.name).joinToString(" · ").ifEmpty { " " })
                Text(d?.name ?: "", style = PcLinkTheme.typography.display, color = PcLinkTheme.colors.text)
                Overline(
                    when {
                        d != null && !d.online -> stringResource(R.string.dash_offline)
                        t == null -> stringResource(R.string.dash_waiting)
                        else -> stringResource(R.string.dash_live)
                    },
                )
            } else {
                Overline(d?.name ?: " ")
                Text(stringResource(tab.label), style = PcLinkTheme.typography.display, color = PcLinkTheme.colors.text)
            }
            if (d != null && d.online && d.paused) Notice(stringResource(R.string.dash_paused))
            when (tab) {
                DashTab.SUMMARY -> {
                    val order by vm.tileOrder.collectAsStateWithLifecycle()
                    val tiles = dashTiles(t)
                    val byKey = tiles.flatten().associateBy { it.key }
                    val rows = dev.pclink.app.arrangeTiles(tiles.map { r -> r.map { it.key } }, order).map { r -> r.mapNotNull(byKey::get) }
                    TileGrid(rows) { from, to -> vm.moveTile(rows.flatten().map { it.key }, from, to) }
                    if (order != null) {
                        TextButton(onClick = vm::resetTiles, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text(stringResource(R.string.dash_tiles_reset), color = PcLinkTheme.colors.textMuted)
                        }
                    } else {
                        Text(stringResource(R.string.dash_tiles_hint), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
                    }
                    PcCard {
                        Overline(stringResource(R.string.dash_cpu_history))
                        Spacer(Modifier.height(Spacing.s))
                        Sparkline(s.cpuHistory, stringResource(R.string.dash_cpu), t?.cpu?.usagePercent?.let { pct(it.toFloat()) }, capacity = 30, height = 56.dp)
                    }
                    if (d != null && dev.pclink.core.model.Permission.MONITOR in d.permissions) HistoryCard()
                }
                DashTab.SCREEN -> if (d != null) {
                    // 0.9.9: the phone cannot unlock Windows (the lock screen is the secure desktop); it says so.
                    if (d.online && d.locked) Notice(stringResource(R.string.dash_locked))
                    QuickControlsSection(QuickPart.SCREEN, onProcesses, onFiles, onLiveView)
                }
                DashTab.CONTROLS -> if (d != null) QuickControlsSection(QuickPart.CONTROLS, onProcesses, onFiles, onLiveView)
                DashTab.POWER -> if (d != null) PowerCard(d, s.powerBusy, s.powerOutcome, vm::power, vm::setPowerAllowed)
                DashTab.SETTINGS -> {
                    if (d != null) AlertsCard()
                    PcButton(stringResource(R.string.dash_remove), vm::remove, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT)
                }
            }
        }
        DashTabBar(tab) { tab = it }
    }
}

/** The bar at the bottom of the PC page (0.9.7): one item per [DashTab]. */
@Composable
private fun DashTabBar(selected: DashTab, onSelect: (DashTab) -> Unit) {
    val c = PcLinkTheme.colors
    Column(Modifier.fillMaxWidth().background(c.surface)) {
        androidx.compose.material3.HorizontalDivider(color = c.border)
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .selectableGroup()
                .padding(vertical = Spacing.xs),
        ) {
            DashTab.entries.forEach { item ->
                val on = item == selected
                val label = stringResource(item.label)
                Column(
                    Modifier
                        .weight(1f)
                        .selectable(selected = on, role = androidx.compose.ui.semantics.Role.Tab) { onSelect(item) }
                        .padding(vertical = Spacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) c.primarySoft else androidx.compose.ui.graphics.Color.Transparent)
                            .padding(horizontal = 14.dp, vertical = 3.dp),
                    ) {
                        androidx.compose.material3.Icon(item.icon, contentDescription = null, tint = if (on) c.primary else c.textMuted)
                    }
                    Text(
                        label, style = PcLinkTheme.typography.caption, color = if (on) c.primary else c.textMuted,
                        maxLines = 1, softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun TileRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s), content = content)

/** [key] names the tile for the order the person chose (0.9.3): stable across samples. */
private data class DashTile(val key: String, val label: String, val value: Float?, val format: (Float) -> String, val caption: String? = null)

/**
 * The GPU shown beside the CPU: the first one with a temperature sensor (usually the dedicated card), else the first;
 * -1 when there is none. Pure, so it is unit-tested.
 */
internal fun mainGpuIndex(gpus: List<dev.pclink.core.model.GpuInfo>): Int =
    gpus.indexOfFirst { it.temperatureC != null }.takeIf { it >= 0 } ?: if (gpus.isEmpty()) -1 else 0

/**
 * Rows of tiles for what the PC really reports: CPU % beside GPU %, CPU temperature beside GPU temperature (only when a
 * sensor gives one), then RAM, other GPUs, disks and network two by two. While no sample has arrived the basic tiles
 * show as unavailable.
 */
@Composable
private fun dashTiles(t: dev.pclink.core.model.TelemetrySample?): List<List<DashTile>> {
    val rows = mutableListOf<List<DashTile>>()
    val tiles = mutableListOf<DashTile>()
    val cpu = t?.cpu
    val gpus = t?.gpus.orEmpty()
    val main = mainGpuIndex(gpus)
    val gpuLabel = stringResource(R.string.dash_gpu)
    val gpuTempLabel = stringResource(R.string.dash_gpu_temp)
    fun gpuPct(i: Int) = DashTile("gpu:$i:${gpus[i].name}", gpuLabel, gpus[i].usagePercent?.toFloat(), ::pct, shortGpuName(gpus[i].name))
    fun gpuTemp(i: Int) = gpus[i].temperatureC?.let { DashTile("gpu_temp:$i:${gpus[i].name}", gpuTempLabel, it.toFloat(), ::temp, shortGpuName(gpus[i].name)) }
    rows += listOfNotNull(
        DashTile("cpu", stringResource(R.string.dash_cpu), cpu?.usagePercent?.toFloat(), ::pct,
            cpu?.clockMhz?.let { String.format(Locale.getDefault(), "%.1f GHz", it / 1000) }),
        if (main >= 0) gpuPct(main) else null,
    )
    rows += listOfNotNull(
        if (t == null || cpu?.temperatureC != null) DashTile("cpu_temp", stringResource(R.string.dash_cpu_temp), cpu?.temperatureC?.toFloat(), ::temp,
            if (cpu?.temperatureSource == "ACPI") stringResource(R.string.dash_temp_acpi) else null) else null,
        if (main >= 0) gpuTemp(main) else null,
    )
    val mem = t?.memory
    val memPct = mem?.usagePercent ?: mem?.let { m -> if (m.totalBytes != null && m.usedBytes != null && m.totalBytes!! > 0) m.usedBytes!! * 100.0 / m.totalBytes!! else null }
    tiles += DashTile("ram", stringResource(R.string.dash_ram), memPct?.toFloat(), ::pct,
        mem?.let { m -> if (m.usedBytes != null && m.totalBytes != null) "${gb(m.usedBytes!!)} / ${gb(m.totalBytes!!)}" else null })
    gpus.indices.filter { it != main }.forEach { i ->
        tiles += gpuPct(i)
        gpuTemp(i)?.let { tiles += it }
    }
    val disks = t?.disks.orEmpty().ifEmpty { if (t == null) listOf(dev.pclink.core.model.DiskInfo()) else emptyList() }
    disks.forEach { disk ->
        val used = disk.totalBytes?.let { total -> disk.freeBytes?.let { free -> if (total > 0) (total - free) * 100.0 / total else null } }
        tiles += DashTile("disk:${disk.name}", stringResource(R.string.dash_disk, disk.name?.trimEnd('\\') ?: ""), used?.toFloat(), ::pct,
            disk.freeBytes?.let { stringResource(R.string.dash_free, gb(it)) })
    }
    val nets = t?.network.orEmpty().filter { it.rxBytesPerSec != null || it.txBytesPerSec != null }
    if (nets.isNotEmpty()) {
        val rx = nets.sumOf { it.rxBytesPerSec ?: 0L }
        val tx = nets.sumOf { it.txBytesPerSec ?: 0L }
        tiles += DashTile("net", stringResource(R.string.dash_net), (rx + tx).toFloat(), ::speed, "↓ ${speed(rx.toFloat())} · ↑ ${speed(tx.toFloat())}")
    }
    return (rows + tiles.chunked(2)).filter { it.isNotEmpty() }
}

/**
 * One or two tiles per row, every tile in a row as tall as the tallest one; a single tile takes the whole row.
 * Long press a tile and drag it onto another to swap places (0.9.3); screen readers get "move earlier / later" actions.
 */
@Composable
private fun TileGrid(rows: List<List<DashTile>>, onMove: (from: String, to: String) -> Unit) {
    val move by androidx.compose.runtime.rememberUpdatedState(onMove)
    val bounds = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    var dragging by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var offset by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var target by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val keys = rows.flatten().map { it.key }
    val earlier = stringResource(R.string.dash_tiles_earlier)
    val later = stringResource(R.string.dash_tiles_later)
    val outline = PcLinkTheme.colors.primary
    rows.forEach { row ->
        Row(
            Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                .zIndex(if (row.any { it.key == dragging }) 1f else 0f),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            row.forEach { tile ->
                val key = tile.key
                val lifted = dragging == key
                val i = keys.indexOf(key)
                MetricTile(
                    tile.label, tile.value, tile.format,
                    Modifier.weight(1f).fillMaxHeight()
                        .zIndex(if (lifted) 1f else 0f)
                        .onGloballyPositioned { if (dragging != key) bounds[key] = it.boundsInRoot() }
                        .graphicsLayer {
                            if (lifted) {
                                translationX = offset.x
                                translationY = offset.y
                                scaleX = 1.04f
                                scaleY = 1.04f
                                shadowElevation = 24f
                            }
                        }
                        .then(if (target == key) Modifier.border(2.dp, outline, PcLinkShapes.medium) else Modifier)
                        .semantics {
                            customActions = listOfNotNull(
                                keys.getOrNull(i - 1)?.let { prev -> androidx.compose.ui.semantics.CustomAccessibilityAction(earlier) { move(key, prev); true } },
                                keys.getOrNull(i + 1)?.let { next -> androidx.compose.ui.semantics.CustomAccessibilityAction(later) { move(key, next); true } },
                            )
                        }
                        .pointerInput(key) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    dragging = key
                                    offset = androidx.compose.ui.geometry.Offset.Zero
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    offset += amount
                                    val at = bounds[key]?.center?.plus(offset)
                                    target = at?.let { p -> bounds.entries.firstOrNull { it.key != key && it.key in keys && it.value.contains(p) }?.key }
                                },
                                onDragEnd = {
                                    val to = target
                                    dragging = null
                                    target = null
                                    offset = androidx.compose.ui.geometry.Offset.Zero
                                    if (to != null) move(key, to)
                                },
                                onDragCancel = {
                                    dragging = null
                                    target = null
                                    offset = androidx.compose.ui.geometry.Offset.Zero
                                },
                            )
                        },
                    caption = tile.caption,
                )
            }
        }
    }
}

/** "Intel(R) UHD Graphics 630" → "Intel UHD Graphics 630"; null for a blank name. */
internal fun shortGpuName(name: String?): String? =
    name?.replace("(R)", "")?.replace("(TM)", "")?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }

/** Bytes per second as "820 B/s", "12 KB/s", "3.4 MB/s". */
internal fun speed(bytesPerSec: Float): String = when {
    bytesPerSec >= 1_048_576f -> String.format(Locale.getDefault(), "%.1f MB/s", bytesPerSec / 1_048_576f)
    bytesPerSec >= 1024f -> "${(bytesPerSec / 1024f).roundToInt()} KB/s"
    else -> "${bytesPerSec.roundToInt()} B/s"
}

private fun pct(v: Float) = "${v.roundToInt()}%"
private fun temp(v: Float) = "${v.roundToInt()}°C"
private fun gb(bytes: Long) = String.format(Locale.getDefault(), "%.1f GB", bytes / 1_073_741_824.0)

@Composable
private fun PreviewTag() {
    Box(
        Modifier
            .border(1.dp, PcLinkTheme.colors.border, PcLinkShapes.pill)
            .padding(horizontal = Spacing.m, vertical = Spacing.xs),
    ) { Overline(stringResource(R.string.preview_badge)) }
}

// ---------- In-app update ----------

/** "Update available" card: downloads and installs the new version from inside the app (AppUpdater). */
@Composable
fun UpdateBanner(vm: dev.pclink.app.UpdateViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val manifest = when (val st = s) {
        is dev.pclink.app.UpdateState.Available -> st.manifest
        is dev.pclink.app.UpdateState.Downloading -> st.manifest
        is dev.pclink.app.UpdateState.NeedsPermission -> st.manifest
        is dev.pclink.app.UpdateState.Failed -> st.manifest
        dev.pclink.app.UpdateState.None -> return
    }
    PcCard {
        Overline(stringResource(R.string.update_eyebrow))
        Spacer(Modifier.height(Spacing.xs))
        Text(stringResource(R.string.update_title, manifest.versionName), style = PcLinkTheme.typography.headline, color = PcLinkTheme.colors.text)
        val note = when (val st = s) {
            is dev.pclink.app.UpdateState.Downloading -> stringResource(R.string.update_downloading, (st.progress * 100).toInt())
            is dev.pclink.app.UpdateState.NeedsPermission -> stringResource(R.string.update_permission)
            is dev.pclink.app.UpdateState.Failed -> stringResource(R.string.update_failed)
            else -> stringResource(R.string.update_body)
        }
        Spacer(Modifier.height(Spacing.xs))
        Text(note, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
        Spacer(Modifier.height(Spacing.s))
        PcButton(stringResource(R.string.update_action), vm::update, Modifier.fillMaxWidth(),
            loading = s is dev.pclink.app.UpdateState.Downloading, enabled = s !is dev.pclink.app.UpdateState.Downloading)
    }
}

/** Installed version, so the user can see an in-app update took effect. */
@Composable
private fun AppVersion() {
    // Five taps in a row on the version open the credits.
    val streak = androidx.compose.runtime.remember { dev.pclink.app.TapStreak() }
    var showCredits by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    Text(stringResource(R.string.app_version, dev.pclink.app.BuildConfig.VERSION_NAME), style = PcLinkTheme.typography.caption,
        color = PcLinkTheme.colors.textMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { if (streak.tap(android.os.SystemClock.uptimeMillis())) showCredits = true })
    if (showCredits) CreditsDialog { showCredits = false }
}

/** Hidden credits: who made PC Link. */
@Composable
private fun CreditsDialog(onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        containerColor = PcLinkTheme.colors.surface,
        title = { Text(stringResource(R.string.credits_title), style = PcLinkTheme.typography.headline, color = PcLinkTheme.colors.text) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(stringResource(R.string.credits_by), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
                Text(dev.pclink.app.APP_AUTHOR, style = PcLinkTheme.typography.headline, color = PcLinkTheme.colors.text)
                Spacer(Modifier.height(Spacing.s))
                Text(stringResource(R.string.app_version, dev.pclink.app.BuildConfig.VERSION_NAME), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.credits_close), color = PcLinkTheme.colors.primary) } },
    )
}

// ---------- Power ----------

/**
 * Lock / sleep / restart / shut down. Needs the POWER permission, which the owner turns on here; every action asks
 * for confirmation first. The PC re-checks the permission and shows its own notice before a restart or shutdown.
 */
@Composable
private fun PowerCard(
    d: DeviceDto,
    busy: dev.pclink.core.model.CommandType?,
    outcome: dev.pclink.app.PowerOutcome?,
    onPower: (dev.pclink.core.model.CommandType) -> Unit,
    onAllowed: (Boolean) -> Unit,
) {
    var confirm by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<dev.pclink.core.model.CommandType?>(null) }
    val allowed = dev.pclink.core.model.Permission.POWER in d.permissions
    PcCard {
        Overline(stringResource(R.string.power_title))
        Spacer(Modifier.height(Spacing.s))
        if (!allowed) {
            Text(stringResource(R.string.power_allow_body), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
            Spacer(Modifier.height(Spacing.s))
            PcButton(stringResource(R.string.power_allow), { onAllowed(true) }, Modifier.fillMaxWidth(), style = PcButtonStyle.TONAL)
            return@PcCard
        }
        val actions = listOf(
            dev.pclink.core.model.CommandType.POWER_LOCK to R.string.power_lock,
            dev.pclink.core.model.CommandType.POWER_SLEEP to R.string.power_sleep,
            dev.pclink.core.model.CommandType.POWER_RESTART to R.string.power_restart,
            dev.pclink.core.model.CommandType.POWER_SHUTDOWN to R.string.power_shutdown,
        )
        actions.chunked(2).forEach { row ->
            TileRow {
                row.forEach { (type, label) ->
                    PcButton(stringResource(label), { confirm = type }, Modifier.weight(1f),
                        style = if (type == dev.pclink.core.model.CommandType.POWER_SHUTDOWN) PcButtonStyle.DESTRUCTIVE else PcButtonStyle.OUTLINED,
                        enabled = d.online && busy == null, loading = busy == type)
                }
            }
            Spacer(Modifier.height(Spacing.xs))
        }
        val note = when {
            busy != null -> stringResource(R.string.power_sending)
            outcome is dev.pclink.app.PowerOutcome.Done -> stringResource(when (outcome.type) {
                dev.pclink.core.model.CommandType.POWER_LOCK -> R.string.power_done_lock
                dev.pclink.core.model.CommandType.POWER_SLEEP -> R.string.power_done_sleep
                dev.pclink.core.model.CommandType.POWER_RESTART -> R.string.power_done_restart
                else -> R.string.power_done_shutdown
            })
            outcome == dev.pclink.app.PowerOutcome.Offline -> stringResource(R.string.power_offline)
            outcome == dev.pclink.app.PowerOutcome.Paused -> stringResource(R.string.quick_err_paused)
            outcome == dev.pclink.app.PowerOutcome.Denied -> stringResource(R.string.power_denied)
            outcome == dev.pclink.app.PowerOutcome.TimedOut -> stringResource(R.string.power_timeout)
            outcome == dev.pclink.app.PowerOutcome.Failed -> stringResource(R.string.power_failed)
            else -> null
        }
        note?.let {
            Text(it, style = PcLinkTheme.typography.caption,
                color = if (outcome != null && outcome !is dev.pclink.app.PowerOutcome.Done) PcLinkTheme.colors.error else PcLinkTheme.colors.textMuted)
        }
        PcButton(stringResource(R.string.power_disallow), { onAllowed(false) }, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT, enabled = busy == null)
    }
    confirm?.let { type ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = null },
            text = {
                Text(stringResource(when (type) {
                    dev.pclink.core.model.CommandType.POWER_LOCK -> R.string.power_confirm_lock
                    dev.pclink.core.model.CommandType.POWER_SLEEP -> R.string.power_confirm_sleep
                    dev.pclink.core.model.CommandType.POWER_RESTART -> R.string.power_confirm_restart
                    else -> R.string.power_confirm_shutdown
                }), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text)
            },
            confirmButton = {
                TextButton(onClick = { confirm = null; onPower(type) }) {
                    Text(stringResource(when (type) {
                        dev.pclink.core.model.CommandType.POWER_LOCK -> R.string.power_lock
                        dev.pclink.core.model.CommandType.POWER_SLEEP -> R.string.power_sleep
                        dev.pclink.core.model.CommandType.POWER_RESTART -> R.string.power_restart
                        else -> R.string.power_shutdown
                    }), color = if (type == dev.pclink.core.model.CommandType.POWER_SHUTDOWN) PcLinkTheme.colors.error else PcLinkTheme.colors.text)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.power_cancel), color = PcLinkTheme.colors.textMuted) } },
            containerColor = PcLinkTheme.colors.surface,
        )
    }
}
