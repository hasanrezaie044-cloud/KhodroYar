package com.khodroyar.app.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * 6.0.0 motion tokens. Short, purposeful and never longer than 300 ms. When the system
 * "remove animations" setting is on (animator duration scale 0), every token snaps instead.
 * No continuously running animation is introduced anywhere.
 */
object AppMotion {
    const val SHORT_MS = 150
    const val MEDIUM_MS = 220
    const val LONG_MS = 300

    /** Movement/size changes (cards expanding, sheets): critically damped, no visible overshoot. */
    fun <T> spatial(reduce: Boolean): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

    /** Colour/alpha changes (selection, chips, tabs). */
    fun <T> effects(reduce: Boolean): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(durationMillis = MEDIUM_MS, easing = FastOutSlowInEasing)

    /** One-off reveal of charts and numbers on first display. */
    fun <T> reveal(reduce: Boolean): AnimationSpec<T> =
        if (reduce) snap() else tween(durationMillis = LONG_MS, easing = FastOutSlowInEasing)
}

val LocalReduceMotion = staticCompositionLocalOf { false }

/** True when the user asked the system to remove animations. */
val reduceMotion: Boolean @Composable @ReadOnlyComposable get() = LocalReduceMotion.current

@Composable
internal fun rememberSystemReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Board 26 «کاهش حرکت»: short tweens and no springs for every Material component (switches, sheets,
 * indicators). Used instead of [androidx.compose.material3.MotionScheme.standard] when the in-app toggle or
 * the system setting asks for less motion.
 */
internal object ReducedMotionScheme : androidx.compose.material3.MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = tween(AppMotion.SHORT_MS)
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = tween(100)
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = tween(AppMotion.SHORT_MS)
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = tween(100)
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = tween(80)
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = tween(AppMotion.SHORT_MS)
}
