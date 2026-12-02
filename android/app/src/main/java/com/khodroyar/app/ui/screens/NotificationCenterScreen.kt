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
import androidx.compose.runtime.Composable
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
    val urgent = items.filter { it.level == AttentionLevel.URGENT }
    val soon = items.filter { it.level == AttentionLevel.SOON }
    LazyColumn(
        Modifier.fillMaxSize().testTag("notification-center"),
        contentPadding = PaddingValues(horizontal = AppDimens.screenPadding, vertical = AppDimens.gutter),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
            items(urgent, key = { it.id }) { AttentionRow(it) { onOpen(it) } }
        }
        if (soon.isNotEmpty()) {
            item { SectionLabel(tr("به‌زودی", "Coming up"), soon.size) }
            items(soon, key = { it.id }) { AttentionRow(it) { onOpen(it) } }
        }
        if (items.isNotEmpty()) item {
            Text(tr("این فهرست روی همین گوشی و بدون اینترنت ساخته می‌شود. اعلان‌های گوشی از «تنظیمات › یادآورها» تنظیم می‌شوند.",
                "Built on this phone, offline. Phone notifications are configured in Settings › Reminders."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp))
        }
    }
}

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
internal fun AttentionRow(item: AttentionItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tone: Color = if (item.level == AttentionLevel.URGENT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().testTag("attention-${item.id}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(item.kind.icon, size = 38.dp, tint = tone)
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            StatusPill(if (item.level == AttentionLevel.URGENT) tr("فوری", "Urgent") else tr("به‌زودی", "Soon"), color = tone)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
        }
    }
}
