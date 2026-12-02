package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.nav.ToolDestination
import com.khodroyar.app.ui.theme.AppDimens

/**
 * 6.0.0 tools hub (the «ابزارها» tab), replacing the side drawer: every module as a large tile,
 * then the app-level entries (calendar, notification centre, search, settings).
 * Company work report stays a child of Reports, so it is deliberately not listed here.
 */
@Composable
fun ToolsHubScreen(
    activeTool: ToolDestination?,
    attentionCount: Int,
    onPick: (ToolDestination) -> Unit,
    onQuickAdd: () -> Unit,
    onCalendar: () -> Unit,
    onNotifications: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val en = LocalLanguage.current == "en"
    Column(
        Modifier.fillMaxSize().testTag("tools-hub").verticalScroll(rememberScrollState())
            .padding(horizontal = AppDimens.screenPadding, vertical = AppDimens.gutter),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("ابزارهای شما", "Your toolkit"), style = MaterialTheme.typography.titleMedium)
        ToolDestination.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { item ->
                    ToolTile(
                        title = if (en) item.englishTitle else item.title,
                        subtitle = if (en) item.englishSubtitle else item.subtitle,
                        icon = item.icon,
                        active = item == activeTool,
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("tool-${item.name}"),
                        onClick = { onPick(item) },
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(tr("میان‌برها", "Shortcuts"), style = MaterialTheme.typography.titleMedium)
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))) {
            Column {
                HubRow(Icons.Outlined.Bolt, tr("ثبت سریع", "Quick add"), tr("هزینه، سوخت، تعمیر یا درآمد", "Expense, fuel, repair or income"), onQuickAdd, "hub-quick-add")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                HubRow(Icons.Outlined.CalendarMonth, tr("تقویم ماهانه", "Monthly calendar"), tr("روزهای کاری، تعطیلات و ثبت‌های هر روز", "Work days, holidays and each day's records"), onCalendar, "hub-calendar")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                HubRow(Icons.Outlined.NotificationsNone, tr("مرکز اعلان‌ها", "Notification centre"),
                    if (attentionCount > 0) tr("$attentionCount مورد نیاز به توجه", "$attentionCount items need attention") else tr("موردی نیست", "Nothing due"),
                    onNotifications, "hub-notifications")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                HubRow(Icons.Outlined.Search, tr("جستجو", "Search"), tr("در همهٔ ثبت‌ها، بدون اینترنت", "Across all records, offline"), onSearch, "hub-search")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                HubRow(Icons.Outlined.Settings, tr("تنظیمات", "Settings"), tr("ظاهر، پشتیبان، حریم خصوصی و یادآورها", "Appearance, backup, privacy and reminders"), onSettings, "hub-settings")
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ToolTile(title: String, subtitle: String, icon: ImageVector, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 112.dp).semantics { role = Role.Button },
        shape = RoundedCornerShape(20.dp),
        color = if (active) scheme.primaryContainer else scheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, if (active) scheme.primary.copy(alpha = 0.4f) else scheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IconBadge(icon, size = 40.dp)
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (active) scheme.onPrimaryContainer else scheme.onSurface)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                overflow = TextOverflow.Ellipsis, color = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HubRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit, tag: String) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconBadge(icon, size = 36.dp, tint = MaterialTheme.colorScheme.secondary)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
        }
    }
}
