package com.khodroyar.app.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import com.khodroyar.app.core.analytics.Analytics
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.ui.theme.appAccents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/* ------------------------------------------------------------------ formatting */

/** Thousands separator identical to the legacy `formatNumber`. */
fun money(value: Long): String = Analytics.formatNumber(value)
fun money(value: Double): String = Analytics.formatNumber(value)
fun money(value: Int): String = Analytics.formatNumber(value.toLong())

private val PERSIAN_DIGITS = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')
private val ARABIC_DIGITS = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

/** Accepts Persian/Arabic-Indic digits from the keyboard and normalises them. */
fun String.toLatinDigits(): String {
    val sb = StringBuilder(length)
    for (c in this) {
        val p = PERSIAN_DIGITS.indexOf(c)
        val a = ARABIC_DIGITS.indexOf(c)
        when {
            p >= 0 -> sb.append(p)
            a >= 0 -> sb.append(a)
            else -> sb.append(c)
        }
    }
    return sb.toString()
}

fun String.asDouble(): Double =
    toLatinDigits().replace(",", "").replace("٬", "").replace("٫", ".").trim().toDoubleOrNull() ?: 0.0

/**
 * Cleans typed decimal input: Persian/Arabic digits become Latin, the Persian decimal
 * separator «٫» becomes '.', and only the first '.' is kept, so «۷٫۵» → "7.5" and
 * «8.2.5» → "8.25". Used by every decimal field (hours, km, litres).
 */
fun String.decimalInput(): String {
    val raw = toLatinDigits().replace('٫', '.').filter { it.isDigit() || it == '.' }
    val dot = raw.indexOf('.')
    return if (dot < 0) raw else raw.substring(0, dot + 1) + raw.substring(dot + 1).replace(".", "")
}

fun String.asInt(): Int =
    toLatinDigits().replace(",", "").replace("٬", "").trim().toDoubleOrNull()?.toInt() ?: 0

/** Keeps only the digits, so a stored "1500000.0" edits cleanly as money. */
fun String.digitsOnly(): String = toLatinDigits().substringBefore('.').filter { it.isDigit() }

/**
 * A service request number. 6.8.0 (user request): only the necessary validation — every printable
 * character is kept, including spaces and symbols such as `* ﷼ & ; @ ( ) # + . ,`. Persian/Arabic digits
 * are still normalised to Latin; line breaks and tabs become a single space and other control characters
 * are dropped (the value is one line in lists, exports and the database). Leading/trailing spaces are kept
 * while typing and trimmed on save. No length limit by default; [maxLength] only for explicit callers.
 */
fun String.requestNumberChars(maxLength: Int = Int.MAX_VALUE): String {
    val sb = StringBuilder(length)
    for (ch in toLatinDigits()) {
        when {
            ch == '\n' || ch == '\r' || ch == '\t' -> if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            Character.isISOControl(ch) -> Unit
            else -> sb.append(ch)
        }
    }
    return sb.take(maxLength).toString()
}

/**
 * Groups a raw digit string in threes: "1000000" -> "1,000,000".
 * Presentation only — the caller always keeps the ungrouped digits in state, so the
 * stored numeric value can never drift.
 */
fun groupDigits(raw: String): String {
    val s = raw.trimStart('0').ifEmpty { if (raw.isEmpty()) "" else "0" }
    if (s.isEmpty()) return ""
    val sb = StringBuilder(s.length + s.length / 3)
    for ((i, ch) in s.withIndex()) {
        if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
        sb.append(ch)
    }
    return sb.toString()
}

val CardShape = RoundedCornerShape(28.dp)
val FieldShape = RoundedCornerShape(18.dp)
val TileShape = RoundedCornerShape(24.dp)

/**
 * Filled resting fields with a clear focus outline. Input, validation and numeric contracts stay native.
 */
@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = Color.Transparent,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

/* ------------------------------------------------------- round-4 form tiles */

/** How a form field is drawn: the classic outlined field, a framed board-03 tile, or bare (inside another card). */
enum class FieldLook { OUTLINED, TILE, BARE }

/** Board 03 tile frame: white card with a hairline, 16dp corners. */
@Composable
fun FormTile(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val color = MaterialTheme.colorScheme.surfaceContainerLowest
    val body: @Composable () -> Unit = { Column(Modifier.padding(contentPadding), content = content) }
    if (onClick != null) Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape, color = color, border = border, content = body)
    else Surface(modifier.fillMaxWidth(), shape = shape, color = color, border = border, content = body)
}

/** Tile caption: small primary icon + muted label, optional badge at the far end. */
@Composable
fun TileLabel(label: String, icon: ImageVector?, modifier: Modifier = Modifier, badge: String? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (badge != null) {
            Spacer(Modifier.weight(1f))
            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Text(badge, Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** The tile's big value line. */
val TileValueStyle: androidx.compose.ui.text.TextStyle
    @Composable get() = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)

/** Transparent filled-field colours so a native text field sits inside a tile or card. */
@Composable
fun tileFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent, errorContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    focusedLabelColor = MaterialTheme.colorScheme.primary, unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

/* -------------------------------------------------------------- privacy mode */

/** When on, every amount in the UI renders masked. Restored from the legacy app. */
val LocalPrivacyMode = staticCompositionLocalOf { false }

@Composable
fun amount(value: Long): String = if (LocalPrivacyMode.current) "••••••" else money(value)

@Composable
fun amount(value: Double): String = if (LocalPrivacyMode.current) "••••••" else money(value)

/* --------------------------------------------------------------------- toast */

/** Native stand-in for the legacy ToastContext: one snackbar host, app-wide. */
class ToastController(
    private val host: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    fun show(message: String) {
        scope.launch {
            host.currentSnackbarData?.dismiss()
            host.showSnackbar(message)
        }
    }
}

val LocalToast = staticCompositionLocalOf { ToastController(SnackbarHostState(), NoopScope) }

private object NoopScope : CoroutineScope {
    override val coroutineContext = kotlinx.coroutines.Dispatchers.Main.immediate
}

@Composable
fun rememberToastController(host: SnackbarHostState): ToastController {
    val scope = rememberCoroutineScope()
    return remember(host, scope) { ToastController(host, scope) }
}

/* ------------------------------------------------------------------ keyboard */

/**
 * Taps outside a field clear focus, which is how the keyboard is dismissed naturally.
 * Applied by the form screens to their scroll container.
 */
@Composable
fun Modifier.clearFocusOnTap(): Modifier {
    val focus = LocalFocusManager.current
    return this.pointerInput(Unit) {
        // detectTapGestures only fires on a down event no child consumed, so tapping a
        // field still focuses it while tapping the page background dismisses the keyboard.
        detectTapGestures(onTap = { focus.clearFocus() })
    }
}

/* ---------------------------------------------------------------- containers */

/**
 * Orbit surface: quiet hairline, no stacked shadows, consistent internal spacing.
 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    color: Color? = null,
    contentPadding: Dp = AppDimens.cardPadding,
    outlined: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CardShape,
        color = color ?: MaterialTheme.colorScheme.surfaceContainerLowest,
        border = if (outlined) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)) else null,
        shadowElevation = 0.dp,
    ) { Column(Modifier.padding(contentPadding), content = content) }
}

/** Card with a gradient fill, for hero blocks. Text colour is the caller's business. */
@Composable
fun GradientCard(
    brush: Brush,
    modifier: Modifier = Modifier,
    contentPadding: Dp = 22.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CardShape,
        color = Color.Transparent,
        shadowElevation = 0.dp,
    ) {
        Box(Modifier.background(brush)) {
            // Static vector atmosphere, not a bitmap/blur/animation or a second composition tree.
            Canvas(Modifier.matchParentSize()) {
                val center = Offset(size.width * 0.94f, size.height * 0.05f)
                repeat(3) { ring ->
                    drawCircle(Color.White.copy(alpha = 0.045f), radius = size.width * (0.24f + ring * 0.16f),
                        center = center, style = Stroke(width = 1.2.dp.toPx()))
                }
                drawCircle(Color(0xFF81E1CC).copy(alpha = 0.09f), size.width * 0.23f, Offset(size.width * 0.96f, size.height * 0.08f))
            }
            Column(Modifier.padding(contentPadding), content = content)
        }
    }
}

/** Section header: accent bar + title, with an optional trailing note. */
@Composable
fun CollapsibleSectionTitle(
    title: String, action: String = "", icon: ImageVector? = null,
    expanded: Boolean, onToggle: () -> Unit, englishTitle: String? = null, modifier: Modifier = Modifier,
) {
    Surface(onClick = onToggle, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp), shape = FieldShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                IconBadge(icon, size = 36.dp)
                Spacer(Modifier.width(12.dp))
            }
            Text(if (LocalLanguage.current == "en" && !englishTitle.isNullOrBlank()) englishTitle else title,
                Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (action.isNotBlank()) {
                StatusPill(action)
                Spacer(Modifier.width(8.dp))
            }
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                tr(if (expanded) "بستن" else "باز کردن", if (expanded) "Collapse" else "Expand"),
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun SectionTitle(title: String, action: String = "", icon: ImageVector? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (action.isNotBlank()) Text(action, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Text(
                subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Metric tile. Fixed minimum height and single-line, ellipsised value: two tiles side
 * by side are now always the same size no matter how long the number is. This is the
 * fix for the mismatched-square problem, applied everywhere tiles are used.
 */
@Composable
fun MetricCard(
    label: String, value: String, icon: ImageVector, modifier: Modifier = Modifier,
    accent: Color? = null, compact: Boolean = false, onClick: (() -> Unit)? = null,
) {
    val tint = accent ?: MaterialTheme.colorScheme.primary
    val base = modifier.defaultMinSize(minHeight = if (compact) AppDimens.tileCompactMinHeight else AppDimens.tileMinHeight)
    Surface(modifier = if (onClick == null) base else base.clip(TileShape).clickable(onClick = onClick),
        shape = TileShape, color = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surfaceContainerLowest, tint, 0.045f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.12f))) {
        Column(Modifier.padding(if (compact) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(17.dp))
                Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(value, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!compact) Box(Modifier.width(24.dp).height(3.dp).clip(CircleShape).background(tint.copy(alpha = 0.50f)))
        }
    }
}

/** Two metric tiles on one balanced row. Every screen uses this instead of ad-hoc Rows. */
@Composable
fun MetricPair(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.gap),
        verticalAlignment = Alignment.Top,
    ) {
        first(Modifier.weight(1f).fillMaxHeight())
        second(Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
fun EmptyState(title: String, body: String = "", icon: ImageVector, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(88.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center) {
            IconBadge(icon, size = 56.dp)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (body.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun ActionRow(
    title: String, subtitle: String, icon: ImageVector, trailing: String = "", tint: Color? = null, onClick: () -> Unit,
) {
    val color = tint ?: MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, shape = FieldShape, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = AppDimens.rowMinHeight)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, tint = color)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (trailing.isNotBlank()) StatusPill(trailing, color = color)
            else Icon(if (LocalLayoutDirection.current == LayoutDirection.Rtl) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = FieldShape, color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = AppDimens.rowMinHeight)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)) {
        Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

/** Collapsible block: title + total when closed, full detail when open. */
@Composable
fun Collapsible(
    title: String,
    summary: String,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().animateContentSize(),
    ) {
        Column(Modifier.padding(AppDimens.cardPadding)) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (summary.isNotBlank()) Text(
                        summary,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
            }
            if (expanded) {
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

/** Label / value line. The workhorse of every detail card. */
@Composable
fun InfoRow(label: String, value: String, emphasis: Boolean = false, valueColor: Color? = null) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            style = if (emphasis) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/* -------------------------------------------------------------------- fields */

@Composable
fun TextFieldR(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    imeAction: ImeAction = ImeAction.Next,
) {
    OutlinedTextField(
        colors = fieldColors(),
        value = value,
        onValueChange = onValue,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = singleLine,
        shape = FieldShape,
        keyboardOptions = KeyboardOptions(imeAction = if (singleLine) imeAction else ImeAction.Default),
    )
}

/** Decimal-capable numeric field: kilometres, hours, litres, percentages. */
@Composable
fun NumberField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    suffix: String = "",
    imeAction: ImeAction = ImeAction.Next,
) {
    val support: (@Composable () -> Unit)? = if (suffix.isBlank()) null else {
        { Text(suffix, style = MaterialTheme.typography.bodySmall) }
    }
    OutlinedTextField(
        colors = fieldColors(),
        value = value,
        onValueChange = { raw ->
            val cleaned = raw.decimalInput()
            onValue(cleaned)
        },
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = imeAction),
        singleLine = true,
        shape = FieldShape,
        supportingText = support,
    )
}

/**
 * Money input with live thousands separators.
 *
 * [value] is always the ungrouped digit string, so the numeric value the caller saves
 * is untouched by the formatting; only what the user sees is grouped. The caret is
 * pinned to the end, which is the only stable position once separators are inserted
 * and removed as you type.
 */
@Composable
fun MoneyField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    suffix: String = "تومان",
    imeAction: ImeAction = ImeAction.Next,
    maxDigits: Int = 15,
) {
    val digits = value.digitsOnly()
    val formatted = groupDigits(digits)
    OutlinedTextField(
        colors = fieldColors(),
        value = TextFieldValue(formatted, TextRange(formatted.length)),
        onValueChange = { new -> onValue(new.text.digitsOnly().take(maxDigits)) },
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = imeAction),
        singleLine = true,
        shape = FieldShape,
        supportingText = if (suffix.isBlank()) null else {
            { Text(suffix, style = MaterialTheme.typography.bodySmall) }
        },
    )
}

/**
 * Strict digit field with a hard length cap — used by "شماره درخواست".
 * The numeric keyboard opens on focus, letters and symbols can never be entered (they
 * are filtered even when pasted), and the cap is enforced on input rather than
 * validated afterwards.
 */
@Composable
fun DigitsField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxLength: Int = 12,
    showCounter: Boolean = true,
    imeAction: ImeAction = ImeAction.Done,
) {
    val digits = value.digitsOnly().take(maxLength)
    OutlinedTextField(
        colors = fieldColors(),
        value = digits,
        onValueChange = { raw -> onValue(raw.digitsOnly().take(maxLength)) },
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = imeAction),
        singleLine = true,
        shape = FieldShape,
        // The "N digits entered" counter was a hint; [showCounter] is kept but unused.
    )
}

/**
 * The service form's request-number field. It opens with the same numeric keyboard as
 * [DigitsField]; the «حروف» chip switches to the letter keyboard when a number contains
 * letters and «۱۲۳» switches back. Every new visit to the field starts numeric again.
 * Compose restarts the IME itself when the keyboard type changes while focused.
 */
@Composable
fun RequestNumberField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxLength: Int = Int.MAX_VALUE,
    imeAction: ImeAction = ImeAction.Done,
    look: FieldLook = FieldLook.OUTLINED,
    icon: ImageVector? = null,
) {
    var letters by rememberSaveable { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val text = value.requestNumberChars(maxLength)
    val fieldModifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
        .onFocusChanged { if (!it.isFocused) letters = false }
        .testTag("request-number-field")
    val options = KeyboardOptions(
        keyboardType = if (letters) KeyboardType.Text else KeyboardType.Number,
        imeAction = imeAction,
        autoCorrectEnabled = false,
    )
    val chip: @Composable () -> Unit = {
        KeyboardModeChip(letters = letters, onToggle = {
            letters = !letters
            focusRequester.requestFocus()
            keyboard?.show()
        })
    }
    // 6.0.0 (user request): no helper text under the field — the «حروف»/«۱۲۳» chip says it all,
    // and there is no length counter because request numbers have no length limit.
    if (look == FieldLook.OUTLINED) OutlinedTextField(
        colors = fieldColors(),
        value = text,
        onValueChange = { raw -> onValue(raw.requestNumberChars(maxLength)) },
        modifier = modifier.then(fieldModifier),
        label = { Text(label) },
        keyboardOptions = options,
        singleLine = true,
        shape = FieldShape,
        trailingIcon = chip,
    ) else {
        val field: @Composable () -> Unit = {
            TextField(
                colors = tileFieldColors(),
                value = text,
                onValueChange = { raw -> onValue(raw.requestNumberChars(maxLength)) },
                modifier = fieldModifier,
                label = { TileLabel(label, icon) },
                // Request numbers read left-to-right (board 03), like the digits and Latin letters they hold.
                textStyle = TileValueStyle.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                keyboardOptions = options,
                singleLine = true,
                trailingIcon = chip,
            )
        }
        if (look == FieldLook.TILE) FormTile(modifier, contentPadding = PaddingValues(0.dp)) { field() } else Box(modifier) { field() }
    }
}

/** «حروف» (switch to letters) or «۱۲۳» (back to digits); at least 48dp to touch. */
@Composable
private fun KeyboardModeChip(letters: Boolean, onToggle: () -> Unit) {
    val description = if (letters) "تغییر کیبورد به عدد" else "تغییر کیبورد به حروف"
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onToggle,
        modifier = Modifier.padding(end = 6.dp).heightIn(min = 40.dp).widthIn(min = 72.dp)
            .testTag("request-number-keyboard-toggle")
            // Its own TalkBack button, not merged into the text field: semantics are collected
            // from the inside out and clearAndSetSemantics resets the clickable's merge flag, so
            // the boundary is declared again outside it.
            .semantics(mergeDescendants = true) { }
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick(label = description) { onToggle(); true }
            },
        shape = CircleShape,
        color = if (letters) primary else primary.copy(alpha = 0.08f),
        contentColor = if (letters) MaterialTheme.colorScheme.onPrimary else primary,
        border = if (letters) null else BorderStroke(1.dp, primary.copy(alpha = 0.35f)),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(if (letters) Icons.Outlined.Dialpad else Icons.Outlined.Keyboard, null, Modifier.size(16.dp))
            Text(if (letters) "۱۲۳" else "حروف", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * Text field with previously used values offered inline.
 *
 * The dropdown popup this used to open is gone: it floated over the field, moved the
 * page and fought the keyboard. Suggestions are now chips rendered under the field, in
 * the normal layout flow, so nothing jumps.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SuggestField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    suggestions: List<String>,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    onDeleteSuggestion: ((String) -> Unit)? = null,
    look: FieldLook = FieldLook.OUTLINED,
    icon: ImageVector? = null,
    supporting: String? = null,
    badge: String? = null,
) {
    val matches = remember(value, suggestions) {
        suggestions.filter { it.isNotBlank() && (value.isBlank() || it.contains(value, true)) && it != value }.take(6)
    }
    val onChange: (String) -> Unit = { onValue(if (numeric) it.decimalInput() else it) }
    val options = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text, imeAction = imeAction)
    val chips: @Composable (Modifier) -> Unit = { m ->
        if (matches.isNotEmpty()) FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = m.fillMaxWidth(),
        ) {
            matches.forEach { s ->
                if (onDeleteSuggestion == null) SuggestionChip(onClick = { onValue(s) },
                    label = { Text(s, style = MaterialTheme.typography.labelMedium, maxLines = 1) }, shape = RoundedCornerShape(10.dp))
                else DeletableSuggestion(s, onPick = { onValue(s) }, onDelete = { onDeleteSuggestion(s) })
            }
        }
    }
    if (look == FieldLook.OUTLINED) Column(modifier.fillMaxWidth()) {
        OutlinedTextField(
            colors = fieldColors(),
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            singleLine = true,
            shape = FieldShape,
            keyboardOptions = options,
        )
        if (matches.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            chips(Modifier)
        }
    } else {
        val body: @Composable ColumnScope.() -> Unit = {
            TextField(
                colors = tileFieldColors(),
                value = value,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth(),
                label = { TileLabel(label, icon, Modifier.fillMaxWidth(), badge = badge) },
                textStyle = TileValueStyle,
                singleLine = true,
                keyboardOptions = options,
            )
            if (!supporting.isNullOrBlank()) Text(supporting, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).offset(y = (-6).dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            chips(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp))
        }
        if (look == FieldLook.TILE) FormTile(modifier, contentPadding = PaddingValues(0.dp), content = body)
        else Column(modifier.fillMaxWidth(), content = body)
    }
}

/** Long press opens an explicit deletion action; the field itself is not edited. */
@OptIn(ExperimentalFoundationApi::class)
@Composable private fun DeletableSuggestion(value: String, onPick: () -> Unit, onDelete: () -> Unit) {
    var menu by remember(value) { mutableStateOf(false) }
    Box {
        Surface(shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.combinedClickable(onClick = onPick, onLongClick = { menu = true }, onLongClickLabel = "حذف پیشنهاد")) {
            Text(value, Modifier.padding(horizontal = 12.dp, vertical = 10.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("حذف پیشنهاد") }, onClick = { menu = false; onDelete() })
        }
    }
}

/* ------------------------------------------------------------------ selection */

/** Single-choice chip row. Wraps, so it never overflows on a narrow screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        options.forEach { option ->
            val isSelected = selected == option
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(option) },
                label = { Text(label(option), maxLines = 1) },
                shape = RoundedCornerShape(12.dp),
                leadingIcon = if (!isSelected) null else {
                    { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        }
    }
}

/**
 * Single-choice horizontal bar — one scrollable row of chips instead of [ChipRow]'s
 * wrapping flow. It never wraps to a second line and never shrinks an option to fit; it
 * scrolls, and scrolls the selected chip into view when the selection changes. [T] may be
 * nullable (null = an "automatic" option), as the service-type override uses.
 */
@Composable
fun <T> HorizontalChipSelector(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val selectedIndex = options.indexOf(selected)
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) listState.animateScrollToItem(selectedIndex)
    }
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(options) { option ->
            val isSelected = option == selected
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(option) },
                label = { Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                shape = RoundedCornerShape(14.dp),
                leadingIcon = if (!isSelected) null else {
                    { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        }
    }
}

/**
 * Inline single-choice selector: a labelled block of selectable cards laid out in the
 * page, replacing the dialogs and dropdown popups these fields used to open.
 *
 * Nothing floats, nothing steals focus, and the keyboard never covers the choice —
 * which was the whole complaint about the old pickers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> OptionSelector(
    label: String,
    options: List<T>,
    selected: T?,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    optionIcon: ((T) -> ImageVector)? = null,
    optionHint: ((T) -> String)? = null,
    columns: Int = 2,
) {
    Column(modifier.fillMaxWidth()) {
        if (label.isNotBlank()) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
        }
        val perRow = columns.coerceAtLeast(1)
        options.chunked(perRow).forEach { rowOptions ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowOptions.forEach { option ->
                    OptionCard(
                        text = optionLabel(option),
                        hint = optionHint?.invoke(option) ?: "",
                        icon = optionIcon?.invoke(option),
                        selected = option == selected,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect(option) },
                    )
                }
                // Keeps the last row's cards the same width as every other row.
                repeat(perRow - rowOptions.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun OptionCard(
    text: String,
    hint: String,
    icon: ImageVector?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 56.dp)
            .clip(FieldShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        shape = FieldShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, border),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    icon, null,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hint.isNotBlank()) {
                    Text(
                        hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (selected) {
                Icon(
                    Icons.Outlined.Check, null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** Segmented control for 2–4 short options: tabs, ranges, modes. */
@Composable
fun <T> SegmentedSelector(
    options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.selectableGroup().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { option ->
                val active = option == selected
                Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (active) MaterialTheme.colorScheme.surfaceContainerLowest else Color.Transparent)
                    .selectable(selected = active, role = Role.Tab, onClick = { onSelect(option) })
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Text(label(option), style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- data table */

/**
 * Compact report table.
 *
 * Column widths are fixed and the table scrolls horizontally, so six numeric columns
 * stay readable on a phone instead of being squeezed into unreadable slivers or
 * pushing the card out of the screen.
 */
data class TableColumn(val title: String, val width: Dp, val numeric: Boolean = true)

@Composable
fun DataTable(
    columns: List<TableColumn>,
    rows: List<List<String>>,
    totalsRow: List<String>? = null,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(scroll)) {
            Column {
                // header
                Row(
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .heightIn(min = 48.dp).padding(vertical = 10.dp),
                ) {
                    columns.forEach { column ->
                        Text(
                            column.title,
                            modifier = Modifier.width(column.width).padding(horizontal = 6.dp),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = if (column.numeric) TextAlign.Center else TextAlign.Start,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                rows.forEachIndexed { index, row ->
                    Row(
                        Modifier
                            .background(
                                if (index % 2 == 1) MaterialTheme.colorScheme.surfaceContainer
                                else MaterialTheme.colorScheme.surfaceContainerLowest
                            )
                            .heightIn(min = 48.dp).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        columns.forEachIndexed { i, column ->
                            Text(
                                row.getOrElse(i) { "" },
                                modifier = Modifier.width(column.width).padding(horizontal = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = if (column.numeric) TextAlign.Center else TextAlign.Start,
                                maxLines = if (column.numeric) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                totalsRow?.let { totals ->
                    Row(
                        Modifier
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        columns.forEachIndexed { i, column ->
                            Text(
                                totals.getOrElse(i) { "" },
                                modifier = Modifier.width(column.width).padding(horizontal = 6.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = if (column.numeric) TextAlign.Center else TextAlign.Start,
                                maxLines = if (column.numeric) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- delta chip */

/** Up/down indicator against a reference value. Returns a muted dash when there is no base. */
@Composable
fun DeltaChip(current: Double, reference: Double, modifier: Modifier = Modifier) {
    if (reference <= 0.0) {
        Text("—", modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val delta = ((current - reference) / reference) * 100.0
    val positive = delta >= 0
    val color = if (positive) appAccents.positive else appAccents.negative
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.13f),
    ) {
        Text(
            (if (positive) "+" else "−") + money(kotlin.math.abs(delta)) + "٪",
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            color = color,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "تأیید",
    dismissLabel: String = "انصراف",
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(message, modifier = Modifier.heightIn(max = 280.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), style = MaterialTheme.typography.bodyLarge) },
        shape = MaterialTheme.shapes.extraLarge,
        confirmButton = {
            if (destructive) {
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    shape = FieldShape,
                ) { Text(confirmLabel) }
            } else {
                Button(onClick = onConfirm, shape = FieldShape) { Text(confirmLabel) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissLabel) } },
    )
}
