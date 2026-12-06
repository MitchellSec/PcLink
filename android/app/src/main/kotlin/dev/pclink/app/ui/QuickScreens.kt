package dev.pclink.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pclink.app.ProcessesViewModel
import dev.pclink.app.QuickControlsViewModel
import dev.pclink.app.QuickError
import dev.pclink.app.QuickUiState
import dev.pclink.app.R
import dev.pclink.core.designsystem.component.PcButton
import dev.pclink.core.designsystem.component.PcButtonStyle
import dev.pclink.core.designsystem.component.PcCard
import dev.pclink.core.designsystem.theme.PcLinkShapes
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.MediaKey
import dev.pclink.core.model.Permission
import dev.pclink.core.model.ProcessInfo
import java.util.Locale
import kotlin.math.roundToInt

/** Which tab of the PC page (0.9.7) the cards are for. */
enum class QuickPart { SCREEN, CONTROLS }

/** Media, screenshot and processes on the PC screen (0.4.0); split between two tabs in 0.9.7. */
@Composable
fun QuickControlsSection(part: QuickPart, onProcesses: () -> Unit, onFiles: () -> Unit, onLiveView: (Int) -> Unit, vm: QuickControlsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val d = s.device ?: return
    if (part == QuickPart.SCREEN) {
        LiveViewCard(d, s, vm, onLiveView)
        PhoneOnPcCard(d)
        ScreenshotCard(d, s, vm)
        MediaCard(d, s, vm)
        return
    }
    ClipboardCard(d, s, vm)
    PcCard {
        Overline(stringResource(R.string.quick_proc_title))
        Spacer(Modifier.height(Spacing.s))
        Text(stringResource(R.string.quick_proc_body), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
        Spacer(Modifier.height(Spacing.s))
        PcButton(stringResource(R.string.quick_proc_open), onProcesses, Modifier.fillMaxWidth(), style = PcButtonStyle.OUTLINED)
    }
    PcCard {
        Overline(stringResource(R.string.files_title))
        Spacer(Modifier.height(Spacing.s))
        Text(stringResource(R.string.files_card_body), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
        Spacer(Modifier.height(Spacing.s))
        PcButton(stringResource(R.string.files_open), onFiles, Modifier.fillMaxWidth(), style = PcButtonStyle.OUTLINED)
    }
}

/** Clipboard (0.9.4): text from this phone to the PC and back; the PC shows a notice each time. */
@Composable
private fun ClipboardCard(d: DeviceDto, s: QuickUiState, vm: QuickControlsViewModel) {
    PcCard {
        Overline(stringResource(R.string.quick_clip_title))
        Spacer(Modifier.height(Spacing.s))
        if (Permission.CLIPBOARD !in d.permissions) {
            AllowBlock(stringResource(R.string.quick_clip_allow_body), stringResource(R.string.quick_clip_allow)) {
                vm.setAllowed(Permission.CLIPBOARD, true)
            }
            return@PcCard
        }
        val phone = androidx.compose.ui.platform.LocalClipboardManager.current
        PcField(s.clipText, vm::onClipText, stringResource(R.string.quick_clip_field), Modifier.fillMaxWidth())
        // 0.9.12: space under the field and two buttons of the same shape ("Enviar ao PC" touched the field).
        Spacer(Modifier.height(Spacing.s))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            PcButton(stringResource(R.string.quick_clip_paste_phone), { phone.getText()?.text?.let(vm::onClipText) }, Modifier.weight(1f),
                style = PcButtonStyle.OUTLINED)
            PcButton(stringResource(R.string.quick_clip_send), vm::sendClipboard, Modifier.weight(1f), style = PcButtonStyle.TONAL,
                enabled = d.online && s.clipText.isNotEmpty() && s.clipBusy == null,
                loading = s.clipBusy == dev.pclink.core.model.CommandType.CLIPBOARD_SET)
        }
        if (s.clipSent) Text(stringResource(R.string.quick_clip_sent), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        Spacer(Modifier.height(Spacing.s))
        PcButton(stringResource(R.string.quick_clip_fetch), vm::fetchClipboard, Modifier.fillMaxWidth(), style = PcButtonStyle.OUTLINED,
            enabled = d.online && s.clipBusy == null, loading = s.clipBusy == dev.pclink.core.model.CommandType.CLIPBOARD_GET)
        s.clipFromPc?.let { text ->
            Spacer(Modifier.height(Spacing.xs))
            if (text.isEmpty()) {
                Text(stringResource(R.string.quick_clip_empty), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            } else {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(text, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text, maxLines = 8,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().background(PcLinkTheme.colors.primarySoft, PcLinkShapes.small).padding(Spacing.s))
                }
                Text(stringResource(if (s.clipTruncated) R.string.quick_clip_copied_cut else R.string.quick_clip_copied),
                    style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            }
        }
        // 0.10.1: pictures, through Downloads\PC Link (they also need the Files permission).
        val pickImage = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri -> uri?.let(vm::sendImage) }
        Spacer(Modifier.height(Spacing.s))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            PcButton(stringResource(R.string.quick_clip_image_send), { pickImage.launch("image/*") }, Modifier.weight(1f),
                style = PcButtonStyle.OUTLINED, enabled = d.online && !s.clipImageBusy)
            PcButton(stringResource(R.string.quick_clip_image_fetch), vm::fetchImage, Modifier.weight(1f),
                style = PcButtonStyle.OUTLINED, enabled = d.online && !s.clipImageBusy, loading = s.clipImageBusy)
        }
        s.clipImageOutcome?.let { o ->
            Text(stringResource(when (o) {
                dev.pclink.app.ClipImageOutcome.SENT -> R.string.quick_clip_image_sent
                dev.pclink.app.ClipImageOutcome.SAVED -> R.string.quick_clip_image_saved
                dev.pclink.app.ClipImageOutcome.NONE_ON_PC -> R.string.quick_clip_image_none
                dev.pclink.app.ClipImageOutcome.NEEDS_FILES -> R.string.quick_clip_image_needs_files
            }), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        }
        Spacer(Modifier.height(Spacing.xs))
        Text(stringResource(R.string.quick_clip_note), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        ErrorNote(s.clipError)
        PcButton(stringResource(R.string.quick_clip_disallow), { vm.setAllowed(Permission.CLIPBOARD, false) }, Modifier.fillMaxWidth(),
            style = PcButtonStyle.TEXT)
    }
}

@Composable
internal fun AllowBlock(
body: String, allow: String, onAllow: () -> Unit) {
    Text(body, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
    Spacer(Modifier.height(Spacing.s))
    PcButton(allow, onAllow, Modifier.fillMaxWidth(), style = PcButtonStyle.TONAL)
}

@Composable
internal fun ErrorNote(e: QuickError?) {
    if (e == null) return
    Text(quickErrorText(e), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.error)
}

@Composable
private fun quickErrorText(e: QuickError): String = stringResource(
    when (e) {
        QuickError.OFFLINE -> R.string.quick_err_offline
        QuickError.PAUSED -> R.string.quick_err_paused
        QuickError.DENIED -> R.string.quick_err_denied
        QuickError.TIMEOUT -> R.string.quick_err_timeout
        QuickError.PROTECTED -> R.string.quick_err_protected
        QuickError.LOCKED -> R.string.quick_err_locked
        QuickError.BUSY -> R.string.quick_err_busy
        QuickError.NOT_FOUND -> R.string.quick_err_not_found
        QuickError.FAILED -> R.string.quick_err_failed
        QuickError.FILE_CHANGED -> R.string.files_err_changed
        QuickError.FILE_LOCKED -> R.string.files_err_locked
        QuickError.DISK_FULL -> R.string.files_err_disk_full
        QuickError.EMPTY_FILE -> R.string.files_err_empty
        QuickError.NETWORK -> R.string.quick_err_network
        QuickError.CHECKSUM -> R.string.files_err_checksum
    },
)

@Composable
private fun MediaCard(d: DeviceDto, s: QuickUiState, vm: QuickControlsViewModel) {
    PcCard {
        Overline(stringResource(R.string.quick_media_title))
        Spacer(Modifier.height(Spacing.s))
        if (Permission.MEDIA !in d.permissions) {
            AllowBlock(stringResource(R.string.quick_media_allow_body), stringResource(R.string.quick_media_allow)) {
                vm.setAllowed(Permission.MEDIA, true)
            }
            return@PcCard
        }
        val m = s.media
        val title = m?.title
        Text(title ?: stringResource(R.string.quick_media_nothing), style = PcLinkTheme.typography.headline, color = PcLinkTheme.colors.text)
        listOfNotNull(m?.artist, m?.app).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
            Text(it, style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        }
        Spacer(Modifier.height(Spacing.s))
        val enabled = d.online && s.mediaBusy == null
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            listOf(
                MediaKey.PREVIOUS to R.string.quick_media_prev,
                MediaKey.PLAY_PAUSE to R.string.quick_media_play_pause,
                MediaKey.NEXT to R.string.quick_media_next,
            ).forEach { (key, label) ->
                PcButton(stringResource(label), { vm.mediaKey(key) }, Modifier.weight(1f),
                    style = if (key == MediaKey.PLAY_PAUSE) PcButtonStyle.FILLED else PcButtonStyle.OUTLINED,
                    enabled = enabled, loading = s.mediaBusy == key)
            }
        }
        Spacer(Modifier.height(Spacing.s))
        val volume = m?.volume
        if (volume == null) {
            Text(stringResource(R.string.quick_media_volume_unknown), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        } else {
            var slider by remember(volume) { mutableFloatStateOf(volume.toFloat()) }
            Text(stringResource(R.string.quick_media_volume, slider.roundToInt()), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
            Slider(
                value = slider, onValueChange = { slider = it }, valueRange = 0f..100f, enabled = d.online,
                onValueChangeFinished = { vm.setVolume(slider.roundToInt()) },
                colors = SliderDefaults.colors(thumbColor = PcLinkTheme.colors.primary, activeTrackColor = PcLinkTheme.colors.primary),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                PcButton(stringResource(if (m.muted == true) R.string.quick_media_unmute else R.string.quick_media_mute),
                    { vm.mediaKey(MediaKey.MUTE) }, Modifier.weight(1f), style = PcButtonStyle.OUTLINED, enabled = enabled,
                    loading = s.mediaBusy == MediaKey.MUTE)
                PcButton(stringResource(R.string.quick_media_refresh), vm::refreshMedia, Modifier.weight(1f),
                    style = PcButtonStyle.OUTLINED, enabled = d.online && !s.mediaLoading, loading = s.mediaLoading)
            }
        }
        ErrorNote(s.mediaError)
        PcButton(stringResource(R.string.quick_media_disallow), { vm.setAllowed(Permission.MEDIA, false) }, Modifier.fillMaxWidth(),
            style = PcButtonStyle.TEXT)
    }
}

@Composable
private fun ScreenshotCard(d: DeviceDto, s: QuickUiState, vm: QuickControlsViewModel) {
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    PcCard {
        Overline(stringResource(R.string.quick_shot_title))
        Spacer(Modifier.height(Spacing.s))
        if (Permission.SCREENSHOT !in d.permissions) {
            AllowBlock(stringResource(R.string.quick_shot_allow_body), stringResource(R.string.quick_shot_allow)) {
                vm.setAllowed(Permission.SCREENSHOT, true)
            }
            return@PcCard
        }
        if (s.monitors.size > 1) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                s.monitors.forEach { mon ->
                    FilterChip(
                        selected = s.monitorIndex == mon.index,
                        onClick = { vm.selectMonitor(mon.index) },
                        label = {
                            Text(stringResource(if (mon.primary) R.string.quick_shot_primary else R.string.quick_shot_monitor, mon.index + 1))
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PcLinkTheme.colors.primarySoft,
                            selectedLabelColor = PcLinkTheme.colors.text,
                            labelColor = PcLinkTheme.colors.textMuted,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(Spacing.xs))
        }
        PcButton(stringResource(R.string.quick_shot_take), vm::screenshot, Modifier.fillMaxWidth(), style = PcButtonStyle.TONAL,
            enabled = d.online && !s.shotBusy, loading = s.shotBusy)
        s.shot?.let { bmp ->
            Spacer(Modifier.height(Spacing.s))
            val desc = stringResource(R.string.quick_shot_desc)
            Image(
                bmp.asImageBitmap(), contentDescription = desc, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
                    .clip(PcLinkShapes.small).clickable { fullscreen = true },
            )
        }
        Spacer(Modifier.height(Spacing.xs))
        Text(stringResource(R.string.quick_shot_note), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        ErrorNote(s.shotError)
        PcButton(stringResource(R.string.quick_shot_disallow), { vm.setAllowed(Permission.SCREENSHOT, false) }, Modifier.fillMaxWidth(),
            style = PcButtonStyle.TEXT)
    }
    val bmp = s.shot
    if (fullscreen && bmp != null) {
        Dialog(onDismissRequest = { fullscreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val zoom = rememberTransformableState { z, pan, _ ->
                scale = (scale * z).coerceIn(1f, 6f)
                offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
            }
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                val desc = stringResource(R.string.quick_shot_desc)
                Image(
                    bmp.asImageBitmap(), contentDescription = desc, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().transformable(zoom)
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                )
                TextButton(onClick = { fullscreen = false }, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding()) {
                    Text(stringResource(R.string.quick_shot_close), color = androidx.compose.ui.graphics.Color.White)
                }
                SaveShotBar(s.shotSaved, vm::saveShot, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
            }
        }
    }
}

@Composable
fun ProcessesScreen(onBack: () -> Unit, vm: ProcessesViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<ProcessInfo?>(null) }
    val d = s.device
    PcScreen {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(stringResource(dev.pclink.core.designsystem.R.string.ds_back), color = PcLinkTheme.colors.text) }
            Spacer(Modifier.weight(1f))
            if (d != null && Permission.PROCESSES in d.permissions) {
                PcButton(stringResource(R.string.quick_proc_refresh), vm::refresh, style = PcButtonStyle.TEXT,
                    enabled = d.online && !s.loading, loading = s.loading)
            }
        }
        Overline(d?.name ?: " ")
        Text(stringResource(R.string.quick_proc_title), style = PcLinkTheme.typography.display, color = PcLinkTheme.colors.text)
        if (d == null) return@PcScreen
        if (Permission.PROCESSES !in d.permissions) {
            AllowBlock(stringResource(R.string.quick_proc_allow_body), stringResource(R.string.quick_proc_allow)) { vm.setAllowed(true) }
            return@PcScreen
        }
        PcField(s.query, vm::onQuery, stringResource(R.string.quick_proc_search), Modifier.fillMaxWidth())
        s.ended?.let { Text(stringResource(R.string.quick_proc_ended, it), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted) }
        ErrorNote(s.error)
        val shown = s.shown
        if (shown.isEmpty() && !s.loading) {
            Text(stringResource(R.string.quick_proc_empty), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
        }
        Column {
            shown.forEach { p -> ProcessRow(p, enabled = d.online && s.killing == null, killing = s.killing == p.pid) { confirm = p } }
        }
        if (s.truncated) Text(stringResource(R.string.quick_proc_truncated), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        PcButton(stringResource(R.string.quick_proc_disallow), { vm.setAllowed(false) }, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT)
    }
    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            text = { Text(stringResource(R.string.quick_proc_confirm, p.name), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text) },
            confirmButton = {
                TextButton(onClick = { confirm = null; vm.kill(p) }) { Text(stringResource(R.string.quick_proc_end), color = PcLinkTheme.colors.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.quick_cancel), color = PcLinkTheme.colors.textMuted) } },
            containerColor = PcLinkTheme.colors.surface,
        )
    }
}

@Composable
private fun ProcessRow(p: ProcessInfo, enabled: Boolean, killing: Boolean, onEnd: () -> Unit) {
    val cpu = p.cpuPercent?.let { String.format(Locale.getDefault(), "%.1f%%", it) } ?: "—"
    val mem = p.memoryBytes?.let { String.format(Locale.getDefault(), "%.0f MB", it / 1_048_576.0) } ?: "—"
    Row(
        Modifier.fillMaxWidth().padding(vertical = Spacing.xs).semantics(mergeDescendants = true) { contentDescription = "${p.name}, CPU $cpu, $mem" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(p.name, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text, maxLines = 1)
            Text(stringResource(R.string.quick_proc_line, cpu, mem), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        }
        Spacer(Modifier.width(Spacing.s))
        if (p.protected) {
            Text(stringResource(R.string.quick_proc_protected), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        } else {
            PcButton(stringResource(R.string.quick_proc_end), onEnd, style = PcButtonStyle.TEXT, enabled = enabled, loading = killing)
        }
    }
}

/** "Save to phone" under the full-screen screenshot; on Android 9 and older it asks for the storage permission first. */
@Composable
private fun SaveShotBar(saved: Boolean?, onSave: () -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) onSave() }
    Column(modifier.padding(Spacing.m), horizontalAlignment = Alignment.CenterHorizontally) {
        if (saved != null) {
            Text(
                stringResource(if (saved) R.string.quick_shot_saved else R.string.quick_shot_save_failed),
                style = PcLinkTheme.typography.caption, color = androidx.compose.ui.graphics.Color.White,
            )
            Spacer(Modifier.height(Spacing.xs))
        }
        PcButton(stringResource(R.string.quick_shot_save), {
            val permission = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            if (dev.pclink.app.ScreenshotSaver.needsStoragePermission &&
                androidx.core.content.ContextCompat.checkSelfPermission(context, permission) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) ask.launch(permission) else onSave()
        }, style = PcButtonStyle.TONAL)
    }
}

/** "Tela ao vivo" (0.6.0): view-only, needs REMOTE_CONTROL; the PC shows a notice while it runs. */
@Composable
private fun LiveViewCard(d: DeviceDto, s: QuickUiState, vm: QuickControlsViewModel, onOpen: (Int) -> Unit) {
    PcCard {
        Overline(stringResource(R.string.live_title))
        Spacer(Modifier.height(Spacing.s))
        if (Permission.REMOTE_CONTROL !in d.permissions) {
            AllowBlock(stringResource(R.string.live_allow_body), stringResource(R.string.live_allow)) {
                vm.setAllowed(Permission.REMOTE_CONTROL, true)
            }
            return@PcCard
        }
        if (s.monitors.size > 1) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                s.monitors.forEach { mon ->
                    FilterChip(
                        selected = s.monitorIndex == mon.index,
                        onClick = { vm.selectMonitor(mon.index) },
                        label = {
                            Text(stringResource(if (mon.primary) R.string.quick_shot_primary else R.string.quick_shot_monitor, mon.index + 1))
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PcLinkTheme.colors.primarySoft,
                            selectedLabelColor = PcLinkTheme.colors.text,
                            labelColor = PcLinkTheme.colors.textMuted,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(Spacing.xs))
        }
        PcButton(stringResource(R.string.live_open), { onOpen(s.monitorIndex) }, Modifier.fillMaxWidth(), enabled = d.online && !d.paused)
        Spacer(Modifier.height(Spacing.xs))
        Text(stringResource(if (d.paused) R.string.quick_err_paused else R.string.live_note),
            style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        PcButton(stringResource(R.string.live_disallow), { vm.setAllowed(Permission.REMOTE_CONTROL, false) }, Modifier.fillMaxWidth(),
            style = PcButtonStyle.TEXT)
    }
}

/** "Mostrar o celular no PC" (0.11.0): this phone's screen on the PC Link page, view only, after Android's consent. */
@Composable
private fun PhoneOnPcCard(d: DeviceDto) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val share by dev.pclink.app.PhoneShare.state.collectAsStateWithLifecycle()
    val consent = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            dev.pclink.app.PhoneScreenService.start(context, result.resultCode, data, d.id, d.name)
        }
    }
    val notifications = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        // With or without the notice in the drawer, Android still shows that the screen is being shared.
        consent.launch(context.getSystemService(android.media.projection.MediaProjectionManager::class.java).createScreenCaptureIntent())
    }
    val here = share.deviceId == d.id
    val elsewhere = share.deviceId != null && !here
    PcCard {
        Overline(stringResource(R.string.phone_share_title))
        Spacer(Modifier.height(Spacing.s))
        Text(stringResource(if (here) R.string.phone_share_on else R.string.phone_share_body),
            style = PcLinkTheme.typography.body, color = if (here) PcLinkTheme.colors.text else PcLinkTheme.colors.textMuted)
        Spacer(Modifier.height(Spacing.s))
        if (here) {
            PcButton(stringResource(R.string.phone_share_stop), { dev.pclink.app.PhoneScreenService.stop(context) }, Modifier.fillMaxWidth(),
                style = PcButtonStyle.OUTLINED, loading = share.starting)
        } else {
            PcButton(stringResource(R.string.phone_share_start), {
                dev.pclink.app.PhoneShare.clearError()
                if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context,
                        android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    consent.launch(context.getSystemService(android.media.projection.MediaProjectionManager::class.java).createScreenCaptureIntent())
                }
            }, Modifier.fillMaxWidth(), style = PcButtonStyle.TONAL, enabled = d.online && !d.paused && !elsewhere)
        }
        if (elsewhere) Text(stringResource(R.string.phone_share_elsewhere), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        share.error?.takeIf { share.deviceId == null }?.let { e ->
            Text(stringResource(when (e) {
                dev.pclink.app.PhoneShareError.PC_OFFLINE -> R.string.phone_share_err_offline
                dev.pclink.app.PhoneShareError.PC_PAUSED -> R.string.phone_share_err_paused
                dev.pclink.app.PhoneShareError.PC_ENDED -> R.string.phone_share_err_ended
                dev.pclink.app.PhoneShareError.NETWORK -> R.string.phone_share_err_network
                dev.pclink.app.PhoneShareError.FAILED -> R.string.phone_share_err_failed
                dev.pclink.app.PhoneShareError.LOCKED -> R.string.phone_share_err_locked
            }), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        }
    }
}
