package com.khodroyar.app.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 6.8.0: how long a tile must be held to pin / unpin it as the permanent default. */
const val PIN_HOLD_MILLIS = 5_000L

/**
 * Calls [onHold] once a single finger has stayed down on this element for [millis] without lifting
 * or sliding away (a scroll cancels it). Events are only observed, never consumed, so the element's
 * normal tap keeps working; a hold that ends in a release still delivers that tap afterwards.
 */
@Composable
fun Modifier.holdToPin(millis: Long = PIN_HOLD_MILLIS, onHold: () -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    val latest by rememberUpdatedState(onHold)
    return this.pointerInput(millis) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop * 2
            var ended = false
            withTimeoutOrNull(millis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed || event.changes.size > 1 ||
                        (change.position - down.position).getDistance() > slop) { ended = true; break }
                }
            }
            if (!ended) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                latest()
            }
        }
    }
}

/** The «پیش‌فرض» mark of a pinned tile / icon: a filled check plus a short label. */
@Composable
fun PinnedBadge(modifier: Modifier = Modifier, compact: Boolean = false, size: Dp = 16.dp) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(50), color = scheme.primary, contentColor = scheme.onPrimary,
        modifier = modifier.testTag("pinned-badge")) {
        Row(Modifier.padding(horizontal = if (compact) 2.dp else 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, if (compact) "پیش‌فرض" else null, Modifier.size(size))
            if (!compact) Text(" پیش‌فرض", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
