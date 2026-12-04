package dev.pclink.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.pclink.app.R
import dev.pclink.core.designsystem.theme.PcLinkShapes
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import dev.pclink.core.model.AppError
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.designsystem.R as DsR

/** Screen scaffold: calm header in the upper area, content scrolls, primary action stays reachable. */
@Composable
fun PcScreen(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.gutterPhone, vertical = Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
        content = content,
    )
}

@Composable
fun Overline(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = PcLinkTheme.typography.overline, color = PcLinkTheme.colors.textMuted, modifier = modifier)
}

@Composable
fun Headline(eyebrow: String?, title: String, body: String? = null, topSpace: Boolean = true) {
    if (topSpace) Spacer(Modifier.height(56.dp))
    if (eyebrow != null) Overline(eyebrow)
    Text(title, style = PcLinkTheme.typography.display, color = PcLinkTheme.colors.text)
    if (body != null) Text(body, style = PcLinkTheme.typography.body, color = PcLinkTheme.colors.textMuted)
}

@Composable
fun PcField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    mono: Boolean = false,
    /** A code typed by hand: upper-case keyboard, no autocorrect or suggestions. */
    code: Boolean = false,
) {
    val c = PcLinkTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        textStyle = if (mono) PcLinkTheme.typography.headline.copy(fontFamily = PcLinkTheme.typography.metric.fontFamily) else PcLinkTheme.typography.body,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (code) {
            KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)
        } else {
            KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType)
        },
        shape = PcLinkShapes.small,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.primary, unfocusedBorderColor = c.borderStrong, cursorColor = c.primary,
            focusedLabelColor = c.primary, focusedContainerColor = c.surface, unfocusedContainerColor = c.surface,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun Notice(text: String, error: Boolean = false) {
    val c = PcLinkTheme.colors
    val tint = if (error) c.error else c.warning
    Text(
        text,
        style = PcLinkTheme.typography.label,
        color = c.text,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, tint.copy(alpha = 0.45f), PcLinkShapes.small)
            .padding(Spacing.m),
    )
}

@Composable
fun errorText(e: AppError): String = when (e) {
    AppError.Network -> stringResource(DsR.string.ds_error_network)
    AppError.Timeout -> stringResource(DsR.string.ds_error_timeout)
    is AppError.Unexpected -> stringResource(DsR.string.ds_error_generic)
    is AppError.Api -> when (e.code) {
        ErrorCode.INVALID_CREDENTIALS -> stringResource(R.string.auth_invalid_credentials)
        ErrorCode.PAIRING_CODE_INVALID, ErrorCode.PAIRING_CODE_EXPIRED -> stringResource(R.string.pair_code_invalid)
        ErrorCode.PAIRING_LOCKED -> stringResource(R.string.pair_locked)
        ErrorCode.RATE_LIMITED -> stringResource(DsR.string.ds_error_rate_limited)
        ErrorCode.VALIDATION_FAILED -> e.fieldErrors["password"]?.let { stringResource(R.string.auth_password_rules) }
            ?: stringResource(DsR.string.ds_error_validation)
        ErrorCode.CONFLICT -> stringResource(DsR.string.ds_error_conflict)
        ErrorCode.UNAUTHORIZED, ErrorCode.TOKEN_EXPIRED, ErrorCode.TOKEN_REUSED -> stringResource(DsR.string.ds_error_unauthorized)
        ErrorCode.FORBIDDEN, ErrorCode.PERMISSION_DENIED -> stringResource(DsR.string.ds_error_forbidden)
        ErrorCode.NOT_FOUND -> stringResource(DsR.string.ds_error_not_found)
        ErrorCode.DEVICE_OFFLINE -> stringResource(DsR.string.ds_error_device_offline)
        else -> stringResource(DsR.string.ds_error_generic)
    }
}
