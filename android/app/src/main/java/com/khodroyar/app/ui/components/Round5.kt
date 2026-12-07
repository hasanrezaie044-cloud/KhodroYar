package com.khodroyar.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.ui.theme.LocalAppAccents
import com.khodroyar.app.ui.theme.LocalDarkTheme

/* =====================================================================================
 * 6.0.0 round 5 building blocks shared by the tool screens (B-05 … B-11): the tool header
 * subtitle/actions slot, the 12-month bar chart, sparkline, ring, stacked bar, donut, pill
 * tabs and the extended FAB. Drawing only — every number comes from the caller's real data.
 * ===================================================================================== */

/** Subtitle and trailing actions a tool screen puts into the shell's sub-page header. */
@Stable
class ToolHeaderState {
    var subtitle by mutableStateOf("")
    var actions by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
    internal var owner: Any? = null
}

val LocalToolHeader = staticCompositionLocalOf<ToolHeaderState?> { null }

/** Call from a tool screen; cleared again when the screen (or this sub-view) leaves. */
@Composable
fun ToolHeader(subtitle: String, actions: (@Composable RowScope.() -> Unit)? = null) {
    val state = LocalToolHeader.current ?: return
    val owner = remember { Any() }
    SideEffect {
        state.owner = owner
        state.subtitle = subtitle
        state.actions = actions
    }
    DisposableEffect(state) {
        onDispose {
            if (state.owner === owner) { state.subtitle = ""; state.actions = null; state.owner = null }
        }
    }
}

/** Short Jalali month labels used under the month bars. */
val ShortMonths = listOf("فر", "ار", "خر", "تی", "مر", "شه", "مه", "آب", "آذ", "دی", "به", "اس")

/** Round-5 extended FAB (bottom end): filled primary, 20dp corners, label + icon. */
@Composable
fun RoundFab(text: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Outlined.Add, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        shape = RoundedCornerShape(20.dp),
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { Icon(icon, null) },
        text = { Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1) },
    )
}

/** Small pill tabs (هزینه / لیتر / دفعات). */
@Composable
fun <T> PillTabs(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { option ->
            val on = option == selected
            Surface(
                onClick = { onSelect(option) },
                shape = RoundedCornerShape(50),
                color = if (on) scheme.primary else scheme.surfaceContainerHigh,
                contentColor = if (on) scheme.onPrimary else scheme.onSurfaceVariant,
                modifier = Modifier.heightIn(min = 36.dp).semantics { this.selected = on; role = Role.Tab },
            ) {
                Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(label(option), style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

/** Underlined section tabs used at the top of «مالی» (نمای کلی / وام و اقساط / …). */
@Composable
fun <T> LineTabs(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, tag: (T) -> String = { "" }) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            options.forEach { option ->
                val on = option == selected
                Column(
                    Modifier.weight(1f).clickable(role = Role.Tab) { onSelect(option) }
                        .semantics { this.selected = on }.then(if (tag(option).isNotBlank()) Modifier.testTag(tag(option)) else Modifier)
                        .padding(top = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(label(option), style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) scheme.primary else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 2.dp))
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(0.7f).height(3.dp).background(if (on) scheme.primary else Color.Transparent, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                }
            }
        }
        HorizontalDivider(color = scheme.outlineVariant)
    }
}

/** Section title row with an optional action link («همه»). */
@Composable
fun SectionRow(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action, fontWeight = FontWeight.SemiBold) }
    }
}

/** Negative amount in the error colour, «-330,000». */
@Composable
fun NegativeAmount(value: Double, modifier: Modifier = Modifier) {
    val privacy = LocalPrivacyMode.current
    Text(if (privacy) "••••••" else "-" + money(value), modifier, color = LocalAppAccents.current.negative,
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
}

/**
 * Twelve Jalali month bars (فروردین at the start edge). The selected month is filled with the primary colour and
 * gets a dark tooltip; months without data show a dot. Tapping a bar selects it.
 */
@Composable
fun MonthBars(
    values: List<Double>,
    selected: Int?,
    onSelect: (Int) -> Unit,
    tooltip: String?,
    modifier: Modifier = Modifier,
    barsHeight: Dp = 128.dp,
    description: String = "",
) {
    val scheme = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val idle = if (dark) scheme.primary.copy(alpha = 0.22f) else scheme.primaryContainer.copy(alpha = 0.75f)
    Column(modifier.fillMaxWidth().semantics { if (description.isNotBlank()) contentDescription = description }) {
        Box(Modifier.fillMaxWidth().height(34.dp)) {
            if (tooltip != null && selected != null) {
                val bias = (((selected - 1) + 0.5f) / 12f * 2f - 1f).coerceIn(-0.55f, 0.55f)
                Surface(Modifier.align(BiasAlignment(bias, 0f)), shape = RoundedCornerShape(10.dp), color = scheme.inverseSurface,
                    contentColor = scheme.inverseOnSurface) {
                    Text(tooltip, Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().height(barsHeight), verticalAlignment = Alignment.Bottom) {
            (1..12).forEach { m ->
                val v = values.getOrElse(m - 1) { 0.0 }
                Box(Modifier.weight(1f).fillMaxHeight().clickable(enabled = v > 0) { onSelect(m) }.testTag("month-bar-$m"),
                    contentAlignment = Alignment.BottomCenter) {
                    if (v > 0) {
                        val f = (v / max).toFloat().coerceIn(0.06f, 1f)
                        Box(Modifier.fillMaxWidth(0.62f).fillMaxHeight(f)
                            .background(if (m == selected) scheme.primary else idle, RoundedCornerShape(50)))
                    } else Box(Modifier.padding(bottom = 2.dp).size(5.dp).background(scheme.outline.copy(alpha = 0.6f), CircleShape))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            (1..12).forEach { m ->
                Text(ShortMonths[m - 1], Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    fontWeight = if (m == selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (m == selected) scheme.onSurface else scheme.onSurfaceVariant)
            }
        }
    }
}

/** Small trend line, newest point at the right with a dot (matches the boards). */
@Composable
fun Sparkline(values: List<Double>, color: Color, modifier: Modifier = Modifier) {
    if (values.size < 2) return
    Canvas(modifier) {
        val min = values.min(); val max = values.max()
        val span = (max - min).takeIf { it > 0 } ?: 1.0
        val pad = 5.dp.toPx()
        fun x(i: Int) = pad + (size.width - 2 * pad) * i / (values.size - 1)
        fun y(v: Double) = pad + ((max - v) / span).toFloat() * (size.height - 2 * pad)
        val path = Path().apply {
            moveTo(x(0), y(values[0]))
            for (i in 1 until values.size) lineTo(x(i), y(values[i]))
        }
        drawPath(path, color, style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, 4.dp.toPx(), Offset(x(values.size - 1), y(values.last())))
    }
}

/** Progress ring with an optional centre label. */
@Composable
fun ProgressRing(
    fraction: Float,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    stroke: Dp = 5.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    center: (@Composable () -> Unit)? = null,
) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = stroke.toPx()
            val inset = sw / 2
            val arcSize = Size(this.size.width - sw, this.size.height - sw)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(sw))
            val sweep = 360f * fraction.coerceIn(0f, 1f)
            if (sweep > 0f) drawArc(color, -90f, sweep, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round))
        }
        center?.invoke()
    }
}

/** One coloured part of a stacked bar or donut. */
data class ChartPart(val label: String, val value: Double, val color: Color)

/** Rounded stacked bar, largest parts first as given. */
@Composable
fun StackedBar(parts: List<ChartPart>, modifier: Modifier = Modifier, height: Dp = 12.dp) {
    val total = parts.sumOf { it.value }
    Row(modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (total <= 0) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50)))
        else parts.filter { it.value > 0 }.forEach { part ->
            Box(Modifier.weight((part.value / total).toFloat().coerceAtLeast(0.02f)).fillMaxHeight().background(part.color, RoundedCornerShape(3.dp)))
        }
    }
}

/** Donut with gaps between parts and an optional centre label. */
@Composable
fun Donut(parts: List<ChartPart>, modifier: Modifier = Modifier, stroke: Dp = 16.dp, center: (@Composable () -> Unit)? = null) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = stroke.toPx()
            val inset = sw / 2
            val arcSize = Size(size.minDimension - sw, size.minDimension - sw)
            val total = parts.sumOf { it.value }
            if (total <= 0) {
                drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(sw))
            } else {
                val gap = if (parts.count { it.value > 0 } > 1) 3f else 0f
                var start = -90f
                parts.filter { it.value > 0 }.forEach { part ->
                    val sweep = (360f * (part.value / total)).toFloat()
                    drawArc(part.color, start + gap / 2, (sweep - gap).coerceAtLeast(0.5f), false, Offset(inset, inset), arcSize, style = Stroke(sw))
                    start += sweep
                }
            }
        }
        center?.invoke()
    }
}

/** Plain card with a hairline in both themes (wizard/tool tiles). */
@Composable
fun LineCard(modifier: Modifier = Modifier, radius: Dp = 20.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val border = BorderStroke(1.dp, scheme.outlineVariant)
    if (onClick != null) Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(radius), color = scheme.surfaceContainerLowest, border = border) {
        Column(content = content)
    } else Surface(modifier, shape = RoundedCornerShape(radius), color = scheme.surfaceContainerLowest, border = border) { Column(content = content) }
}

/** «امروز ۰۸:۲۰» / «دیروز» / «۹ آذر» label for a record date. */
fun shortDayLabel(date: String, time: String = ""): String {
    val today = Jalali.todayString()
    val day = when (date) {
        today -> "امروز"
        Jalali.addDays(today, -1) -> "دیروز"
        else -> Jalali.parse(date)?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: date
    }
    return if (time.isNotBlank()) "$day $time" else day
}

/**
 * «‹ آذر ۱۴۰۵ ›» month pill. 6.5.0: chronological like every other month header in the app — the start-side
 * (right in Persian) button goes back in time and points outward, the end-side (left) button goes forward.
 * The arrows are auto-mirrored, so English (LTR) reads the same way. Tapping the label opens [onPickMonth].
 */
@Composable
fun MonthPill(label: String, onPrevious: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier, onPickMonth: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier, shape = RoundedCornerShape(50), color = scheme.surfaceContainer) {
        Row(Modifier.padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = onPrevious, shape = CircleShape, color = scheme.surfaceContainerLowest, modifier = Modifier.size(36.dp).testTag("month-pill-prev")) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, tr("ماه قبل", "Previous month"), Modifier.size(20.dp))
                }
            }
            val labelModifier = Modifier.padding(horizontal = 4.dp).then(
                if (onPickMonth != null) Modifier.clip(RoundedCornerShape(50)).clickable(onClickLabel = tr("انتخاب ماه و سال", "Choose month and year"), onClick = onPickMonth)
                else Modifier
            ).padding(horizontal = 8.dp, vertical = 6.dp).testTag("month-pill-label")
            Text(label, labelModifier, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            Surface(onClick = onNext, shape = CircleShape, color = scheme.surfaceContainerLowest, modifier = Modifier.size(36.dp).testTag("month-pill-next")) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, tr("ماه بعد", "Next month"), Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Round-5 segmented tabs: a pill track with the selected tab as a raised white pill (مالی). */
@Composable
fun <T> PillSegmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier,
                      /** 6.5.0: icon-only tabs (مالی); the label stays the accessible name of each tab. */
                      icon: ((T) -> ImageVector)? = null) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(50), color = scheme.surfaceContainer) {
        Row(Modifier.selectableGroup().padding(5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEach { option ->
                val on = option == selected
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp).clip(RoundedCornerShape(50))
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(option) })
                        .then(if (icon != null) Modifier.semantics { contentDescription = label(option) } else Modifier),
                    shape = RoundedCornerShape(50),
                    color = if (on) scheme.surfaceContainerLowest else Color.Transparent,
                    shadowElevation = if (on) 1.dp else 0.dp,
                ) {
                    if (icon != null) Box(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Icon(icon(option), null, Modifier.size(24.dp), tint = if (on) scheme.primary else scheme.onSurfaceVariant)
                    } else Box(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(label(option), style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on) scheme.primary else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** Two-line «label / value» tile without an icon (جمع اصل وام‌ها، جمع سود). */
@Composable
fun ValueTile(label: String, value: String, modifier: Modifier = Modifier) {
    PaperCard(modifier, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/** Mint advice card with a sparkle (نکتهٔ مالی). */
@Composable
fun TipCard(text: androidx.compose.ui.text.AnnotatedString, modifier: Modifier = Modifier) {
    val pair = toneColors(Tone.POSITIVE)
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = pair.container, contentColor = pair.content) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(24.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
    }
}
