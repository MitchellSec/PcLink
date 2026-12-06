package dev.pclink.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pclink.app.AlertNotifications
import dev.pclink.app.AlertSettings
import dev.pclink.app.AlertsViewModel
import dev.pclink.app.HistoryRange
import dev.pclink.app.HistoryViewModel
import dev.pclink.app.R
import dev.pclink.app.seriesStats
import dev.pclink.core.designsystem.component.PcCard
import dev.pclink.core.designsystem.component.Sparkline
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import kotlin.math.roundToInt

/** Last 24 hours / 7 days from the server's 5-minute snapshots (0.5.0). */
@Composable
fun HistoryCard(vm: HistoryViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    PcCard {
        Overline(stringResource(R.string.history_title))
        Spacer(Modifier.height(Spacing.s))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            HistoryRange.entries.forEach { r ->
                FilterChip(
                    selected = s.range == r,
                    onClick = { vm.select(r) },
                    label = { Text(stringResource(if (r == HistoryRange.DAY) R.string.history_day else R.string.history_week)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = PcLinkTheme.colors.primarySoft,
                        selectedLabelColor = PcLinkTheme.colors.text,
                        labelColor = PcLinkTheme.colors.textMuted,
                    ),
                )
            }
        }
        val series = s.series
        when {
            s.denied -> Muted(stringResource(R.string.history_denied))
            s.failed -> Muted(stringResource(R.string.history_failed))
            series == null -> Muted(stringResource(R.string.history_loading))
            series.isEmpty -> Muted(stringResource(R.string.history_empty))
            else -> {
                HistoryChart(stringResource(R.string.dash_cpu), series.cpu, "%")
                HistoryChart(stringResource(R.string.dash_ram), series.memory, "%")
                HistoryChart(stringResource(R.string.dash_cpu_temp), series.cpuTemp, "°C", max = 110f)
                HistoryChart(stringResource(R.string.history_disk_free), series.diskFree, "%")
                Text(stringResource(R.string.history_note), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            }
        }
    }
}

@Composable
private fun HistoryChart(label: String, values: List<Float?>, unit: String, max: Float = 100f) {
    val stats = seriesStats(values)
    Spacer(Modifier.height(Spacing.s))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = PcLinkTheme.typography.label, color = PcLinkTheme.colors.text, modifier = Modifier.weight(1f))
        Text(
            if (stats == null) stringResource(R.string.history_unavailable)
            else stringResource(R.string.history_stats, "${stats.average.roundToInt()}$unit", "${stats.peak.roundToInt()}$unit"),
            style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted,
        )
    }
    Sparkline(values, label, stats?.let { "${it.average.roundToInt()}$unit" }, capacity = values.size.coerceAtLeast(2),
        max = max, height = 44.dp)
}

@Composable
private fun Muted(text: String) {
    Spacer(Modifier.height(Spacing.s))
    Text(text, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
}

/** Local notifications when a PC goes offline, runs hot or runs out of disk space (checked every 15 minutes). */
@Composable
fun AlertsCard(vm: AlertsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.update { it.copy(enabled = true) }
    }
    PcCard {
        Overline(stringResource(R.string.alerts_title))
        Spacer(Modifier.height(Spacing.s))
        ToggleRow(stringResource(R.string.alerts_enable), s.enabled) { on ->
            if (on && Build.VERSION.SDK_INT >= 33 && !AlertNotifications.canPost(context)) {
                askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                vm.update { it.copy(enabled = on) }
            }
        }
        Text(stringResource(R.string.alerts_body), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        if (!s.enabled) return@PcCard
        if (!AlertNotifications.canPost(context)) {
            Spacer(Modifier.height(Spacing.s))
            Notice(stringResource(R.string.alerts_blocked))
        }
        Spacer(Modifier.height(Spacing.s))
        ToggleRow(stringResource(R.string.alerts_offline), s.offline) { on -> vm.update { it.copy(offline = on) } }
        ChoiceRow(stringResource(R.string.alerts_cpu_temp), AlertSettings.CPU_TEMP_CHOICES, s.cpuTempThreshold, { "$it°C" }) { v ->
            vm.update { it.copy(cpuTempThreshold = v) }
        }
        ChoiceRow(stringResource(R.string.alerts_disk_free), AlertSettings.DISK_FREE_CHOICES, s.diskFreeThreshold, { "$it%" }) { v ->
            vm.update { it.copy(diskFreeThreshold = v) }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(
            checkedTrackColor = PcLinkTheme.colors.primary,
        ))
    }
}

@Composable
private fun ChoiceRow(label: String, choices: List<Int>, selected: Int, format: (Int) -> String, onSelect: (Int) -> Unit) {
    Spacer(Modifier.height(Spacing.s))
    Text(label, style = PcLinkTheme.typography.label, color = PcLinkTheme.colors.text)
    // Equal widths, one line each (0.9.8): five choices used to squeeze the last one on narrow phones.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        choices.forEach { v ->
            FilterChip(
                selected = v == selected,
                onClick = { onSelect(v) },
                modifier = Modifier.weight(1f),
                label = {
                    Text(format(v), Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible)
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = PcLinkTheme.colors.primarySoft,
                    selectedLabelColor = PcLinkTheme.colors.text,
                    labelColor = PcLinkTheme.colors.textMuted,
                ),
            )
        }
    }
}
