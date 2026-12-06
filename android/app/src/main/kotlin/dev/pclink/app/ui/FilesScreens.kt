package dev.pclink.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pclink.app.FileTransferProgress
import dev.pclink.app.FilesViewModel
import dev.pclink.app.R
import dev.pclink.core.designsystem.component.PcButton
import dev.pclink.core.designsystem.component.PcButtonStyle
import dev.pclink.core.designsystem.component.PcCard
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import dev.pclink.core.model.FileEntry
import dev.pclink.core.model.FileRoot
import dev.pclink.core.model.Permission
import java.util.Locale

/** "Arquivos do PC" (0.9.5): the PC user's folders; download to the phone, send a file to the PC. */
@Composable
fun FilesScreen(onBack: () -> Unit, vm: FilesViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val d = s.device
    var pending by remember { mutableStateOf<FileEntry?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val e = pending
        pending = null
        if (uri != null && e != null) vm.download(e, uri)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.upload(uris) }
    // 0.10.1: whole folders, both ways.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::uploadFolder) }
    val saveFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::downloadFolder) }
    PcScreen {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(stringResource(dev.pclink.core.designsystem.R.string.ds_back), color = PcLinkTheme.colors.text) }
            Spacer(Modifier.weight(1f))
            if (d != null && Permission.FILES in d.permissions && s.root != null) {
                PcButton(stringResource(R.string.files_refresh), vm::refresh, style = PcButtonStyle.TEXT,
                    enabled = d.online && !s.loading, loading = s.loading)
            }
        }
        Overline(d?.name ?: " ")
        Text(stringResource(R.string.files_screen_title), style = PcLinkTheme.typography.display, color = PcLinkTheme.colors.text)
        if (d == null) return@PcScreen
        if (Permission.FILES !in d.permissions) {
            AllowBlock(stringResource(R.string.files_allow_body), stringResource(R.string.files_allow)) { vm.setAllowed(true) }
            return@PcScreen
        }

        TransferCard(s.transfer, s.finished, s.finishedCount, s.finishedFolder, vm::cancel)
        if (s.scanning) {
            Text(stringResource(R.string.files_scanning), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (s.folderCut) Text(stringResource(R.string.files_folder_cut), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        val idle = d.online && s.transfer == null && !s.scanning
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.s)) {
            PcButton(stringResource(R.string.files_send), { pick.launch(arrayOf("*/*")) }, Modifier.weight(1f), style = PcButtonStyle.TONAL,
                enabled = idle)
            PcButton(stringResource(R.string.files_send_folder), { pickFolder.launch(null) }, Modifier.weight(1f), style = PcButtonStyle.OUTLINED,
                enabled = idle)
        }
        ErrorNote(s.error)

        val root = s.root
        if (root == null) {
            Column {
                FileRoot.entries.forEach { r ->
                    FileRow(rootLabel(r), stringResource(R.string.files_folder), enabled = d.online) { vm.openRoot(r) }
                }
            }
        } else {
            Text(
                (listOf(rootLabel(root)) + s.path.split('/').filter { it.isNotEmpty() }).joinToString(" / "),
                style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PcButton(stringResource(R.string.files_up), vm::up, style = PcButtonStyle.TEXT)
                Spacer(Modifier.weight(1f))
                PcButton(stringResource(R.string.files_download_folder), { saveFolder.launch(null) }, style = PcButtonStyle.TEXT,
                    enabled = d.online && s.transfer == null && !s.scanning && !s.loading)
            }
            if (!s.loading && s.entries.isEmpty() && s.error == null) {
                Text(stringResource(R.string.files_empty), style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
            }
            Column {
                s.entries.forEach { e ->
                    val detail = if (e.dir) stringResource(R.string.files_folder) else formatBytes(e.size)
                    FileRow(e.name, detail, enabled = d.online && (e.dir || s.transfer == null)) {
                        if (e.dir) vm.open(e) else { pending = e; save.launch(e.name) }
                    }
                }
            }
            if (s.truncated) Text(stringResource(R.string.files_truncated), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        }
        Text(stringResource(R.string.files_note), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        PcButton(stringResource(R.string.files_disallow), { vm.setAllowed(false) }, Modifier.fillMaxWidth(), style = PcButtonStyle.TEXT)
    }
}

@Composable
private fun TransferCard(t: FileTransferProgress?, finished: Pair<String, Boolean>?, finishedCount: Int, folder: Boolean, onCancel: () -> Unit) {
    if (t == null) {
        finished?.let { (name, upload) ->
            Text(if (folder) stringResource(if (upload) R.string.files_folder_sent else R.string.files_folder_saved, name)
                else if (upload && finishedCount > 1) androidx.compose.ui.res.pluralStringResource(R.plurals.files_sent_many, finishedCount, finishedCount)
                else stringResource(if (upload) R.string.files_sent else R.string.files_saved, name),
                style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text)
        }
        return
    }
    PcCard {
        if (t.count > 1) Overline(stringResource(R.string.files_queue, t.index, t.count))
        Text(stringResource(if (t.upload) R.string.files_sending else R.string.files_downloading, t.name),
            style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.text, maxLines = 2)
        Spacer(Modifier.height(Spacing.s))
        val total = t.total
        if (total != null && total > 0) {
            LinearProgressIndicator(progress = { (t.done.toFloat() / total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
            Text(stringResource(R.string.files_progress, formatBytes(t.done), formatBytes(total)),
                style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(formatBytes(t.done), style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
        }
        PcButton(stringResource(R.string.quick_cancel), onCancel, style = PcButtonStyle.TEXT)
    }
}

@Composable
private fun FileRow(name: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = Spacing.s)
            .semantics(mergeDescendants = true) { contentDescription = "$name, $detail" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), style = PcLinkTheme.typography.body,
            color = if (enabled) PcLinkTheme.colors.text else PcLinkTheme.colors.textMuted, maxLines = 2)
        Spacer(Modifier.width(Spacing.s))
        Text(detail, style = PcLinkTheme.typography.caption, color = PcLinkTheme.colors.textMuted)
    }
}

@Composable
private fun rootLabel(r: FileRoot): String = stringResource(
    when (r) {
        FileRoot.DESKTOP -> R.string.files_root_desktop
        FileRoot.DOCUMENTS -> R.string.files_root_documents
        FileRoot.DOWNLOADS -> R.string.files_root_downloads
        FileRoot.PICTURES -> R.string.files_root_pictures
        FileRoot.MUSIC -> R.string.files_root_music
        FileRoot.VIDEOS -> R.string.files_root_videos
    },
)

private fun formatBytes(b: Long?): String = when {
    b == null -> "—"
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> String.format(Locale.getDefault(), "%.0f KB", b / 1024.0)
    b < 1024L * 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f MB", b / 1_048_576.0)
    else -> String.format(Locale.getDefault(), "%.2f GB", b / 1_073_741_824.0)
}

