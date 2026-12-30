package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import com.khodroyar.app.notifications.NotificationMutes
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.analytics.AttentionItem
import com.khodroyar.app.core.analytics.AttentionKind
import com.khodroyar.app.core.analytics.AttentionLevel
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens

/**
 * 6.0.0 in-app notification centre. Lists what is due right now, computed on the device
 * (see [com.khodroyar.app.core.analytics.AttentionRules]); tapping an item opens the module
 * that owns it. Push reminders keep their own switches in Settings.
 */
@Composable
fun NotificationCenterScreen(items: List<AttentionItem>, onOpen: (AttentionItem) -> Unit) {
    val context = LocalContext.current
    val mutes = remember { NotificationMutes.get(context) }
    val muteState by mutes.state.collectAsState()
    // A7: the item whose «بی‌صدا» action was revealed by a 3-second hold (one at a time).
    var revealed by remember { mutableStateOf<String?>(null) }
    val urgent = items.filter { it.level == AttentionLevel.URGENT }
    val soon = items.filter { it.level == AttentionLevel.SOON }
    val row: @Composable (AttentionItem) -> Unit = { item -> MutableAttentionRow(
        item = item,
        muted = muteState.isMuted(item.id),
        itemMuted = item.id in muteState.muted,
        revealed = revealed == item.id,
        onOpen = { revealed = null; onOpen(item) },
        onReveal = { revealed = item.id },
        onToggleMute = { mutes.toggle(item.id); revealed = null },
    ) }
    LazyColumn(
        Modifier.fillMaxSize().testTag("notification-center"),
        contentPadding = PaddingValues(horizontal = AppDimens.screenPadding, vertical = AppDimens.gutter),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "mute-all") { MuteAllRow(muteState.muteAll) { mutes.setMuteAll(it) } }
        if (items.isEmpty()) {
            item {
                EmptyState(tr("همه‌چیز مرتب است", "All clear"),
                    tr("قسط نزدیک، سرویس دوره‌ای، مدرک رو به انقضا یا پشتیبان عقب‌افتاده‌ای نیست.",
                        "No upcoming instalment, maintenance, expiring document or overdue backup."),
                    Icons.Outlined.TaskAlt, Modifier.padding(top = 48.dp))
            }
        }
        if (urgent.isNotEmpty()) {
            item { SectionLabel(tr("فوری", "Urgent"), urgent.size) }
            items(urgent, key = { it.id }) { row(it) }
        }
        if (soon.isNotEmpty()) {
            item { SectionLabel(tr("به‌زودی", "Coming up"), soon.size) }
            items(soon, key = { it.id }) { row(it) }
        }
    }
}

/** A7: one switch that silences every notification of the app (they are still shown). */
@Composable
private fun MuteAllRow(muteAll: Boolean, onChange: (Boolean) -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (muteAll) Icons.Outlined.NotificationsOff else Icons.Outlined.NotificationsActive, null,
                tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(tr("بی‌صدا کردن همهٔ اعلان‌ها", "Mute all notifications"), style = MaterialTheme.typography.titleSmall)
                Text(tr("اعلان‌ها نمایش داده می‌شوند، بدون صدا و لرزش. برای بی‌صدا کردن یک مورد، ۳ ثانیه روی آن نگه دارید.",
                    "Still shown, without sound or vibration. Hold an item for 3 seconds to mute only that one."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = muteAll, onCheckedChange = onChange, modifier = Modifier.testTag("notification-mute-all"))
        }
    }
}

/**
 * A7: the centre row with a 3-second hold. A short tap still opens the item; holding for
 * [MUTE_HOLD_MS] reveals «بی‌صدا» (or «صدادار کردن») for that notification only.
 */
@Composable
private fun MutableAttentionRow(
    item: AttentionItem, muted: Boolean, itemMuted: Boolean, revealed: Boolean,
    onOpen: () -> Unit, onReveal: () -> Unit, onToggleMute: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val muteLabel = if (itemMuted) tr("صدادار کردن", "Unmute") else tr("بی‌صدا", "Mute")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AttentionRow(
            item,
            modifier = Modifier
                .pointerInput(item.id) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        // 1 = released (tap), 2 = cancelled/scrolled, null = held for the full 3 seconds.
                        val outcome = withTimeoutOrNull(MUTE_HOLD_MS) {
                            val up = waitForUpOrCancellation()
                            if (up != null) { up.consume(); 1 } else 2
                        }
                        when (outcome) {
                            null -> {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onReveal()
                                waitForUpOrCancellation()?.consume()
                            }
                            1 -> onOpen()
                            else -> Unit
                        }
                    }
                }
                .semantics {
                    onClick(label = item.title) { onOpen(); true }
                    onLongClick(label = muteLabel) { onToggleMute(); true }
                },
            muted = muted,
            onClick = null,
        )
        AnimatedVisibility(visible = revealed) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(onClick = onToggleMute, modifier = Modifier.testTag("attention-mute-${item.id}")) {
                    Icon(if (itemMuted) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff, null,
                        Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(muteLabel)
                }
            }
        }
    }
}

/** How long an item must be held before its «بی‌صدا» action appears (A7: three seconds). */
internal const val MUTE_HOLD_MS = 3_000L

@Composable
private fun SectionLabel(text: String, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(count.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal val AttentionKind.icon: ImageVector get() = when (this) {
    AttentionKind.MAINTENANCE -> Icons.Outlined.Build
    AttentionKind.INSTALLMENT -> Icons.Outlined.Payments
    AttentionKind.DOCUMENT -> Icons.Outlined.Shield
    AttentionKind.BACKUP -> Icons.Outlined.CloudUpload
}

/** Colour is never the only signal: the level is also written as a pill. */
@Composable
internal fun AttentionRow(item: AttentionItem, modifier: Modifier = Modifier, muted: Boolean = false, onClick: (() -> Unit)?) {
    val tone: Color = if (item.level == AttentionLevel.URGENT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
    val rowContent: @Composable () -> Unit = { AttentionRowContent(item, tone, muted) }
    val rowModifier = modifier.fillMaxWidth().testTag("attention-${item.id}")
    val shape = RoundedCornerShape(18.dp)
    val color = MaterialTheme.colorScheme.surfaceContainerLowest
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    if (onClick != null) Surface(onClick = onClick, modifier = rowModifier, shape = shape, color = color, border = border, content = rowContent)
    else Surface(modifier = rowModifier, shape = shape, color = color, border = border, content = rowContent)
}

@Composable
private fun AttentionRowContent(item: AttentionItem, tone: Color, muted: Boolean) {
    run {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(item.kind.icon, size = 38.dp, tint = tone)
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (muted) Icon(Icons.Outlined.NotificationsOff, tr("بی‌صدا", "Muted"),
                Modifier.size(18.dp).testTag("attention-muted-${item.id}"), tint = MaterialTheme.colorScheme.outline)
            StatusPill(if (item.level == AttentionLevel.URGENT) tr("فوری", "Urgent") else tr("به‌زودی", "Soon"), color = tone)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
        }
    }
}
