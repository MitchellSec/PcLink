package dev.pclink.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.pclink.app.touchToScreen
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pclink.app.LiveEnd
import dev.pclink.app.LivePhase
import dev.pclink.app.LiveViewModel
import dev.pclink.app.R
import dev.pclink.core.designsystem.component.PcButton
import dev.pclink.core.designsystem.component.PcButtonStyle
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import kotlin.math.roundToInt

/** View-only live screen (0.6.0). Leaving the screen or the app ends the session, so the PC stops capturing. */
@Composable
fun LiveScreen(onBack: () -> Unit, vm: LiveViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    DisposableEffect(lifecycle) {
        // Leaving the app ends it; turning the phone (the activity is recreated) does not.
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) vm.stop()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val zoom = rememberTransformableState { z, pan, _ ->
        scale = (scale * z).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var keyboard by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val bmp = s.frame
        if (bmp != null) {
            // Normalized PC coordinates under a touch, given the current zoom and pan.
            fun at(o: Offset) = touchToScreen(o.x, o.y, box.width.toFloat(), box.height.toFloat(), bmp.width, bmp.height,
                scale, offset.x, offset.y)
            val gestures = if (s.control) {
                Modifier
                    .pointerInput("tap") {
                        detectTapGestures(
                            onTap = { o -> at(o)?.let { (x, y) -> vm.click(x, y) } },
                            onDoubleTap = { o -> at(o)?.let { (x, y) -> vm.click(x, y, double = true) } },
                            onLongPress = { o -> at(o)?.let { (x, y) -> vm.click(x, y, button = "right") } },
                        )
                    }
                    .pointerInput("drag") {
                        var last: Offset? = null
                        detectDragGestures(
                            onDragStart = { o -> at(o)?.let { (x, y) -> vm.move(x, y, force = true); vm.button(true); last = o } },
                            onDrag = { change, _ -> last = change.position; at(change.position)?.let { (x, y) -> vm.move(x, y) } },
                            onDragEnd = { last?.let(::at)?.let { (x, y) -> vm.move(x, y, force = true) }; vm.button(false); last = null },
                            onDragCancel = { vm.button(false); last = null },
                        )
                    }
            } else {
                Modifier.transformable(zoom)
            }
            Image(
                bmp.asImageBitmap(), contentDescription = stringResource(R.string.live_desc), contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().onSizeChanged { box = it }.then(gestures)
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            )
        }
        Row(
            Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = { vm.stop(); onBack() }) {
                Text(stringResource(R.string.live_stop), color = Color.White)
            }
            if (s.phase == LivePhase.LIVE) {
                TextButton(onClick = { vm.setControl(!s.control) }) {
                    Text(stringResource(if (s.control) R.string.live_control_on else R.string.live_control_off), color = Color.White)
                }
            }
            if (s.phase == LivePhase.LIVE) {
                Text(
                    stringResource(R.string.live_badge, s.fps.roundToInt()),
                    style = PcLinkTheme.typography.caption, color = Color.White,
                    modifier = Modifier.background(Color(0xCCB3261E), RoundedCornerShape(50)).padding(horizontal = Spacing.s, vertical = Spacing.xs),
                )
            }
        }
        when (s.phase) {
            LivePhase.STARTING, LivePhase.WAITING -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                Spacer(Modifier.height(Spacing.s))
                Text(stringResource(if (s.phase == LivePhase.STARTING) R.string.live_starting else R.string.live_waiting),
                    style = PcLinkTheme.typography.body, color = Color.White)
            }
            LivePhase.ENDED -> Column(
                Modifier.align(Alignment.Center).padding(Spacing.l).background(Color(0xE6000000), RoundedCornerShape(16)).padding(Spacing.m),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(liveEndText(s.end)), style = PcLinkTheme.typography.body, color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(Spacing.s))
                PcButton(stringResource(R.string.live_again), vm::start, style = PcButtonStyle.TONAL)
            }
            LivePhase.LIVE -> if (s.control) {
                ControlBar(vm, onKeyboard = { keyboard = !keyboard }, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
        if (keyboard && s.control && s.phase == LivePhase.LIVE) HiddenKeyboard(vm)
    }
}

private fun liveEndText(end: LiveEnd?): Int = when (end) {
    LiveEnd.USER, null -> R.string.live_end_user
    LiveEnd.PC_STOPPED -> R.string.live_end_pc
    LiveEnd.PC_REFUSED -> R.string.live_end_refused
    LiveEnd.NO_PERMISSION -> R.string.live_end_permission
    LiveEnd.OFFLINE -> R.string.live_end_offline
    LiveEnd.PAUSED -> R.string.live_end_paused
    LiveEnd.LOST -> R.string.live_end_lost
    LiveEnd.FAILED -> R.string.live_end_failed
}

/** Scroll, keyboard and the keys a phone keyboard lacks, shown while controlling the PC. */
@Composable
private fun ControlBar(vm: LiveViewModel, onKeyboard: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(Color(0xCC000000)).safeDrawingPadding().horizontalScroll(rememberScrollState())
            .padding(horizontal = Spacing.s, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun key(label: String, onClick: () -> Unit) = TextButton(onClick = onClick) { Text(label, color = Color.White) }
        key(stringResource(R.string.live_keyboard), onKeyboard)
        key("▲") { vm.wheel(360) }
        key("▼") { vm.wheel(-360) }
        key("Esc") { vm.key("ESCAPE") }
        key("Tab") { vm.key("TAB") }
        key("Enter") { vm.key("ENTER") }
        key("←") { vm.key("LEFT") }
        key("→") { vm.key("RIGHT") }
        key("↑") { vm.key("UP") }
        key("↓") { vm.key("DOWN") }
        key("Win") { vm.key("WIN") }
        key(stringResource(R.string.live_copy)) { vm.key("C", listOf("CTRL")) }
        key(stringResource(R.string.live_paste)) { vm.key("V", listOf("CTRL")) }
    }
}

/**
 * An invisible text field that opens the phone keyboard. It always holds one space, so a backspace on "empty" is still
 * seen; typed characters go to the PC as text, Enter as the Enter key.
 */
@Composable
private fun HiddenKeyboard(vm: LiveViewModel) {
    val focus = remember { FocusRequester() }
    var value by remember { mutableStateOf(TextFieldValue(" ", TextRange(1))) }
    BasicTextField(
        value = value,
        onValueChange = { v ->
            val t = v.text
            when {
                t.isEmpty() -> vm.key("BACKSPACE")
                t.length > 1 -> t.substring(1).replace("\n", "").takeIf { it.isNotEmpty() }?.let(vm::text)
            }
            if (t.contains('\n')) vm.key("ENTER")
            value = TextFieldValue(" ", TextRange(1))
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSend = { vm.key("ENTER") }),
        modifier = Modifier.size(1.dp).focusRequester(focus),
    )
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
}
