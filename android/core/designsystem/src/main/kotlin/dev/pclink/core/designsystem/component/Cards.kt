package dev.pclink.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pclink.core.designsystem.theme.Motion
import dev.pclink.core.designsystem.theme.PcLinkShapes
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing

/** Static card: surface + 1 px border, no shadow (DESIGN.md elevation rule). */
@Composable
fun PcCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: androidx.compose.ui.unit.Dp = Spacing.l,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = PcLinkTheme.colors
    Surface(
        modifier = modifier.then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        shape = PcLinkShapes.medium,
        color = colors.surface,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun ExpandableCard(
    title: String,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val reduced = PcLinkTheme.reducedMotion
    PcCard(modifier, onClick = { expanded = !expanded }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = PcLinkTheme.typography.headline, modifier = Modifier.weight(1f))
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
        }
        AnimatedVisibility(
            visible = expanded,
            enter = if (reduced) fadeIn(androidx.compose.animation.core.tween(Motion.REDUCED_FADE)) else expandVertically() + fadeIn(),
            exit = if (reduced) fadeOut(androidx.compose.animation.core.tween(Motion.REDUCED_FADE)) else shrinkVertically() + fadeOut(),
        ) {
            Column(Modifier.padding(top = Spacing.m), content = content)
        }
    }
}

/** Row inside a grouped card (settings-style list). */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = PcLinkTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = colors.secondary)
            androidx.compose.foundation.layout.Spacer(Modifier.padding(start = Spacing.l))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = PcLinkTheme.typography.body, color = colors.text)
            if (subtitle != null) Text(subtitle, style = PcLinkTheme.typography.caption, color = colors.textMuted)
        }
        trailing?.invoke()
        if (showChevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textMuted)
    }
}

/** Groups [ListRow]s in a 16 dp rounded card. */
@Composable
fun GroupedCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = PcLinkTheme.colors
    Surface(modifier.fillMaxWidth(), shape = PcLinkShapes.medium, color = colors.surface, border = BorderStroke(1.dp, colors.border)) {
        Column(content = content)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = PcLinkTheme.typography.label,
        color = PcLinkTheme.colors.textMuted,
        modifier = modifier.padding(start = Spacing.xs, top = Spacing.xxl, bottom = Spacing.s),
    )
}
