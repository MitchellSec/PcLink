package dev.pclink.core.designsystem.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

object Motion {
    const val MICRO = 120
    const val COMPONENT = 220
    const val SCREEN = 320
    const val METRIC_TWEEN = 300
    const val REDUCED_FADE = 100
    const val CONNECTING_PULSE = 1_600
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

/** True when the user disabled animations (ANIMATOR_DURATION_SCALE == 0). */
val LocalReducedMotion = compositionLocalOf { false }

@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/** Standard tween honoring reduced motion (instant). */
fun <T> pcTween(durationMillis: Int, reduced: Boolean, enter: Boolean = false): FiniteAnimationSpec<T> =
    if (reduced) snap() else tween(durationMillis, easing = if (enter) Motion.EmphasizedDecelerate else Motion.Standard)
