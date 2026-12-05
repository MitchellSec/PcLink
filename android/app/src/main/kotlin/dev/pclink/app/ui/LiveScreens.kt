package dev.pclink.app.ui

import androidx.compose.foundation.Image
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
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val bmp = s.frame
        if (bmp != null) {
            Image(
                bmp.asImageBitmap(), contentDescription = stringResource(R.string.live_desc), contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().transformable(zoom)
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
            LivePhase.LIVE -> Unit
        }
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
