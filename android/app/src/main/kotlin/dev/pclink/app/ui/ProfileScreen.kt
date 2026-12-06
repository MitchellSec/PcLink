package dev.pclink.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pclink.app.ProfileViewModel
import dev.pclink.app.R
import dev.pclink.app.TailscaleApp
import dev.pclink.core.designsystem.component.PcButton
import dev.pclink.core.designsystem.component.PcButtonStyle
import dev.pclink.core.designsystem.component.PcCard
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import dev.pclink.core.model.DeviceDto

// ---------- Profile (0.9.9) ----------

@Composable
fun ProfileScreen(onBack: () -> Unit, onLoggedOut: () -> Unit, vm: ProfileViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val vpn by vm.vpn.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(s.loggedOut) { if (s.loggedOut) onLoggedOut() }
    // Back from the Tailscale app (signed in, VPN switched by hand): read everything again.
    var installed by remember { mutableStateOf(TailscaleApp.installed(context)) }
    LifecycleResumeEffect(vm) {
        installed = TailscaleApp.installed(context)
        onPauseOrDispose { }
    }
    val toggle = rememberVpnToggle(vm.vpn, onSettled = vm::load)

    PcScreen {
        Row(Modifier.fillMaxWidth()) {
            TextButton(onClick = onBack) {
                Text(stringResource(dev.pclink.core.designsystem.R.string.ds_back), color = PcLinkTheme.colors.text)
            }
        }
        Headline(null, stringResource(R.string.profile_title), stringResource(R.string.profile_body), topSpace = false)

        PcCard(Modifier.fillMaxWidth()) {
            Overline(stringResource(R.string.profile_phone))
            Spacer(Modifier.height(Spacing.xs))
            Text(stringResource(R.string.app_version, dev.pclink.app.BuildConfig.VERSION_NAME), style = PcLinkTheme.typography.caption,
                color = PcLinkTheme.colors.textMuted)
        }

        PcCard {
            Text(stringResource(R.string.ts_title), style = PcLinkTheme.typography.headline, color = PcLinkTheme.colors.text)
            Spacer(Modifier.height(Spacing.xs))
            Text(stringResource(R.string.ts_body), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)

            Spacer(Modifier.height(Spacing.m))
            Overline(stringResource(R.string.ts_on_pc))
            if (s.pcs.isEmpty()) Text(stringResource(R.string.ts_no_pc), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
            // 0.9.11: only the state. No PC name, address or account on screen (privacy).
            s.pcs.map { tailscaleStatus(it) }.distinct().forEach {
                Text(it, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text)
            }

            Spacer(Modifier.height(Spacing.m))
            Overline(stringResource(R.string.ts_on_phone))
            Spacer(Modifier.height(Spacing.xs))
            if (!installed) {
                Text(stringResource(R.string.ts_same_account), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
                Spacer(Modifier.height(Spacing.xs))
                Text(stringResource(R.string.ts_phone_missing), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text)
                Spacer(Modifier.height(Spacing.s))
                PcButton(stringResource(R.string.ts_install), { TailscaleApp.install(context) }, Modifier.fillMaxWidth())
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.ts_vpn), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text,
                        modifier = Modifier.weight(1f))
                    VpnSwitch(toggle, vpn)
                }
                if (toggle.openedByHand) Notice(stringResource(R.string.ts_vpn_by_hand))
                // 0.11.1: the switch next to "Atualizar" on the PC list, hidden from there after a confirmation.
                val onList by vm.vpnSwitchShown.collectAsStateWithLifecycle()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.vpn_on_list), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text,
                        modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = onList, onCheckedChange = vm::setVpnSwitchShown)
                }
                Text(stringResource(R.string.ts_same_account), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
                Spacer(Modifier.height(Spacing.s))
                PcButton(stringResource(R.string.ts_open), { TailscaleApp.open(context) }, Modifier.fillMaxWidth(), style = PcButtonStyle.OUTLINED)
            }
            // Only with Tailscale on this phone: an emulator reaches the PC through the PC's own Tailscale.
            if (installed) when (s.viaTailscale) {
                true -> Notice(stringResource(R.string.ts_reach_ok))
                false -> if (!s.checking) Notice(stringResource(R.string.ts_reach_fail), error = true)
                null -> Unit
            }
        }

        Spacer(Modifier.weight(1f))
        PcButton(stringResource(R.string.devices_logout), vm::logout, Modifier.fillMaxWidth(), style = PcButtonStyle.OUTLINED)
    }
}

@Composable
private fun tailscaleStatus(d: DeviceDto): String =
    when (d.tailscale?.state) {
        "RUNNING" -> stringResource(R.string.ts_running)
        "STOPPED" -> stringResource(R.string.ts_stopped)
        "NEEDS_LOGIN" -> stringResource(R.string.ts_needs_login)
        "NOT_INSTALLED" -> stringResource(R.string.ts_not_installed)
        else -> stringResource(R.string.ts_unknown)
    }

/** The "VPN do Tailscale" switch (0.9.9 Perfil, 0.9.10 also on the PC list): asks the Tailscale app, opens it when ignored. */
class VpnToggle {
    var wanted by mutableStateOf<Boolean?>(null)
    var openedByHand by mutableStateOf(false)
}

@Composable
fun rememberVpnToggle(vpn: kotlinx.coroutines.flow.StateFlow<Boolean>, onSettled: () -> Unit = {}): VpnToggle {
    val context = LocalContext.current
    val toggle = remember { VpnToggle() }
    // When the VPN has not followed after a few seconds, Tailscale is opened to switch it there.
    LaunchedEffect(toggle.wanted) {
        val w = toggle.wanted ?: return@LaunchedEffect
        kotlinx.coroutines.delay(3_000)
        if (vpn.value != w) toggle.openedByHand = TailscaleApp.open(context)
        toggle.wanted = null
        onSettled()
    }
    return toggle
}

@Composable
fun VpnSwitch(toggle: VpnToggle, vpn: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Switch(
        checked = toggle.wanted ?: vpn,
        onCheckedChange = { on -> toggle.openedByHand = false; toggle.wanted = on; TailscaleApp.setVpn(context, on) },
        modifier = modifier,
        colors = SwitchDefaults.colors(checkedTrackColor = PcLinkTheme.colors.primary),
    )
}
