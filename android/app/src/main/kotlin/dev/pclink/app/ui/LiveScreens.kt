package dev.pclink.app.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pclink.app.LiveEnd
import dev.pclink.app.LivePhase
import dev.pclink.app.LiveUiState
import dev.pclink.app.LiveViewModel
import dev.pclink.app.LiveZoom
import dev.pclink.app.R
import dev.pclink.app.touchToScreen
import dev.pclink.core.designsystem.component.PcButton
import dev.pclink.core.designsystem.component.PcButtonStyle
import dev.pclink.core.designsystem.theme.PcLinkTheme
import dev.pclink.core.designsystem.theme.Spacing
import kotlin.math.roundToInt

/**
 * Live screen (view since 0.6.0, control since 0.7.0). Portrait: bar on top, picture, keys below. Landscape: the
 * picture takes the full height and the buttons go to a side rail, so nothing covers it. Two fingers always zoom and
 * pan; with control on, one finger is the mouse. Leaving the screen or the app ends the session.
 */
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
    var keyboard by rememberSaveable { mutableStateOf(false) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val stop = { vm.stop(); onBack() }
    val toggleKeyboard = { keyboard = !keyboard }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (landscape) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                LivePicture(s, vm, Modifier.weight(1f).fillMaxHeight())
                Column(
                    Modifier.width(132.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = Spacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LiveBadge(s)
                    TextButton(onClick = stop) { Text(stringResource(R.string.live_stop), color = Color.White) }
                    ControlToggle(s, vm)
                    QualityChoice(s, vm, vertical = true)
                    if (s.control && s.phase == LivePhase.LIVE) ControlKeys(vm, toggleKeyboard)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = stop) { Text(stringResource(R.string.live_stop), color = Color.White) }
                    ControlToggle(s, vm)
                    LiveBadge(s)
                }
                QualityChoice(s, vm, vertical = false, modifier = Modifier.align(Alignment.CenterHorizontally))
                LivePicture(s, vm, Modifier.weight(1f).fillMaxWidth())
                if (s.control && s.phase == LivePhase.LIVE) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { ControlKeys(vm, toggleKeyboard) }
                }
            }
        }
        if (keyboard && s.control && s.phase == LivePhase.LIVE) HiddenKeyboard(vm)
    }
}

/** The PC picture with its zoom; the start / wait / end states are shown inside the same area. */
@Composable
private fun LivePicture(s: LiveUiState, vm: LiveViewModel, modifier: Modifier) {
    val desc = stringResource(R.string.live_desc)
    var zoom by remember { mutableStateOf(LiveZoom()) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val pinch: (Offset, Offset, Float) -> Unit = { c, pan, z ->
        zoom = zoom.transform(c.x, c.y, pan.x, pan.y, z, box.width.toFloat(), box.height.toFloat())
    }
    Box(modifier.onSizeChanged { box = it; zoom = LiveZoom() }) {
        if (s.video) VideoSurface(vm, s.videoSize, zoom)
        val bmp = s.frame
        val pic = if (bmp != null) bmp.width to bmp.height else if (s.video) s.videoSize else null
        if (pic != null) {
            // Normalized PC coordinates under a touch, given the current zoom and pan.
            val at: (Offset) -> Pair<Float, Float>? = { o ->
                touchToScreen(o.x, o.y, box.width.toFloat(), box.height.toFloat(), pic.first, pic.second, zoom.scale, zoom.panX, zoom.panY)
            }
            val gestures = if (s.control) {
                Modifier.pointerInput("control") { controlGestures({ at(it) }, vm, pinch) }
            } else {
                Modifier
                    .pointerInput("zoom") { detectTransformGestures { c, pan, z, _ -> pinch(c, pan, z) } }
                    .pointerInput("reset") { detectTapGestures(onDoubleTap = { zoom = LiveZoom() }) }
            }
            if (bmp != null) {
                Image(
                    bmp.asImageBitmap(), contentDescription = stringResource(R.string.live_desc), contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().then(gestures)
                        .graphicsLayer(scaleX = zoom.scale, scaleY = zoom.scale, translationX = zoom.panX, translationY = zoom.panY),
                )
            } else {
                // Video: the surface draws the picture; touches land on this layer above it.
                Box(Modifier.fillMaxSize().then(gestures).semantics { contentDescription = desc })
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
            LivePhase.LIVE -> Unit
        }
    }
}

/**
 * Control mode touches. One finger: tap = click (two quick taps = double click on the PC), hold = right click,
 * move = drag with the left button. Two fingers: pinch and pan the picture; nothing is sent to the PC.
 */
private suspend fun PointerInputScope.controlGestures(
    at: (Offset) -> Pair<Float, Float>?,
    vm: LiveViewModel,
    pinch: (Offset, Offset, Float) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val slop = viewConfiguration.touchSlop
    val longPressAt = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
    var multi = false
    var dragging = false
    var longPressed = false
    var last = down.position
    try {
        while (true) {
            val waitingForHold = !multi && !dragging && !longPressed
            val event = if (waitingForHold) {
                val left = longPressAt - (currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis)
                withTimeoutOrNull(left.coerceAtLeast(1L)) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }
            if (event == null) { // held still: right click where the finger is
                longPressed = true
                at(down.position)?.let { (x, y) -> vm.click(x, y, button = "right") }
                continue
            }
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) {
                if (dragging) {
                    at(last)?.let { (x, y) -> vm.move(x, y, force = true) }
                    vm.button(false)
                    dragging = false
                } else if (!multi && !longPressed) {
                    at(down.position)?.let { (x, y) -> vm.click(x, y) }
                }
                break
            }
            if (pressed.size >= 2 && !dragging) {
                multi = true
                pinch(event.calculateCentroid(useCurrent = true), event.calculatePan(), event.calculateZoom())
                event.changes.forEach { it.consume() }
                continue
            }
            if (multi || longPressed) continue // a finger left over from a pinch or a right click does nothing
            val p = pressed.first().position
            if (!dragging && (p - down.position).getDistance() > slop) {
                dragging = true
                at(down.position)?.let { (x, y) -> vm.move(x, y, force = true) }
                vm.button(true)
            }
            if (dragging) {
                last = p
                at(p)?.let { (x, y) -> vm.move(x, y) }
                pressed.first().consume()
            }
        }
    } finally {
        if (dragging) vm.button(false) // gesture cancelled mid-drag: never leave the PC's button held
    }
}

@Composable
private fun LiveBadge(s: LiveUiState) {
    if (s.phase != LivePhase.LIVE) return
    Text(
        stringResource(R.string.live_badge, s.fps.roundToInt()),
        style = PcLinkTheme.typography.caption, color = Color.White,
        modifier = Modifier.background(Color(0xCCB3261E), RoundedCornerShape(50)).padding(horizontal = Spacing.s, vertical = Spacing.xs),
    )
}

/** Auto / Nítida / Rápida (0.8.0): frame size and quality on the PC. */
@Composable
private fun QualityChoice(s: LiveUiState, vm: LiveViewModel, vertical: Boolean, modifier: Modifier = Modifier) {
    if (s.phase != LivePhase.LIVE) return
    val options = listOf("AUTO" to R.string.live_quality_auto, "SHARP" to R.string.live_quality_sharp, "FAST" to R.string.live_quality_fast)
    @Composable
    fun chip(value: String, label: Int) {
        val selected = s.quality == value
        Text(
            stringResource(label), style = PcLinkTheme.typography.caption,
            color = if (selected) Color.Black else Color.White,
            modifier = Modifier.padding(2.dp)
                .background(if (selected) Color.White else Color(0x33FFFFFF), RoundedCornerShape(50))
                .clickable { vm.setQuality(value) }
                .padding(horizontal = Spacing.s, vertical = Spacing.xs),
        )
    }
    // Sound (0.9.1): shown once the PC sends it; white = on, like the chosen quality.
    @Composable
    fun sound() {
        if (!s.audio) return
        Text(
            stringResource(if (s.sound) R.string.live_sound_on else R.string.live_sound_off), style = PcLinkTheme.typography.caption,
            color = if (s.sound) Color.Black else Color.White,
            modifier = Modifier.padding(start = Spacing.s, top = 2.dp, bottom = 2.dp, end = 2.dp)
                .background(if (s.sound) Color.White else Color(0x33FFFFFF), RoundedCornerShape(50))
                .clickable { vm.setSound(!s.sound) }
                .padding(horizontal = Spacing.s, vertical = Spacing.xs),
        )
    }
    if (vertical) {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) { options.forEach { (v, l) -> chip(v, l) }; sound() }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) { options.forEach { (v, l) -> chip(v, l) }; sound() }
    }
}

@Composable
private fun ControlToggle(s: LiveUiState, vm: LiveViewModel) {
    if (s.phase != LivePhase.LIVE) return
    TextButton(onClick = { vm.setControl(!s.control) }) {
        Text(stringResource(if (s.control) R.string.live_control_on else R.string.live_control_off), color = Color.White,
            textAlign = TextAlign.Center)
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

/** Scroll, keyboard and the keys a phone keyboard lacks; laid out by the caller's Row (portrait) or Column (landscape). */
@Composable
private fun ControlKeys(vm: LiveViewModel, onKeyboard: () -> Unit) {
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

/**
 * The H.264 picture (0.9.0): a TextureView fitted to the PC's aspect ratio in the middle of the box, zoomed and moved
 * like the JPEG image, so touches map the same way. Its surface goes to the ViewModel's decoder.
 */
@Composable
private fun BoxScope.VideoSurface(vm: LiveViewModel, size: Pair<Int, Int>?, zoom: LiveZoom) {
    val ratio = size?.let { it.first.toFloat() / it.second.coerceAtLeast(1) } ?: (16f / 9f)
    AndroidView(
        factory = { ctx ->
            android.view.TextureView(ctx).apply {
                surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                    private var surface: android.view.Surface? = null
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                        surface = android.view.Surface(st).also(vm::attachSurface)
                    }
                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        vm.attachSurface(null)
                        surface?.release()
                        surface = null
                        return true
                    }
                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) = Unit
                }
            }
        },
        modifier = Modifier.align(Alignment.Center).aspectRatio(ratio)
            .graphicsLayer(scaleX = zoom.scale, scaleY = zoom.scale, translationX = zoom.panX, translationY = zoom.panY),
    )
}
