package com.khodroyar.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.CarType
import com.khodroyar.app.ui.theme.LocalDarkTheme
import com.khodroyar.app.ui.theme.heroBrush

/*
 * 6.6.0 — round 11 form vocabulary (approved design preview v2, boards 1–16):
 * framed white cards, a car segment at the top of forms, 3-column cookie tiles with a check badge,
 * date chips (دیروز / امروز / تاریخ دیگر), big outlined amount fields with quick chips, and a bottom
 * save bar that always shows the running total. Only Material 3 + the existing palette; no new assets.
 */

/** White card with a hairline (the boards' `card`). */
@Composable
fun R11Card(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = LocalDarkTheme.current
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(if (dark) 24.dp else 20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = if (dark) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

/** Section caption: small primary icon, bold title and an optional muted «— hint». */
@Composable
fun R11SectionLabel(title: String, modifier: Modifier = Modifier, icon: ImageVector? = null, hint: String? = null,
                    trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        if (hint != null) Text("— $hint", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
        if (trailing != null) { Spacer(Modifier.weight(1f)); trailing() }
    }
}

/** «سورن / تارا» as one pill segment at the top of a form. */
@Composable
fun R11CarSegment(selected: CarType, onSelect: (CarType) -> Unit, modifier: Modifier = Modifier, tagPrefix: String = "car") {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(50), color = scheme.surfaceContainerHigh) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CarType.entries.forEach { car ->
                val on = car == selected
                Surface(onClick = { onSelect(car) }, shape = RoundedCornerShape(50),
                    color = if (on) scheme.surfaceContainerLowest else Color.Transparent,
                    contentColor = if (on) scheme.onSurface else scheme.onSurfaceVariant,
                    shadowElevation = if (on && !LocalDarkTheme.current) 1.dp else 0.dp,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp).semantics { this.selected = on }.testTag("$tagPrefix-${car.wire}")) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.DirectionsCar, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(car.label, style = MaterialTheme.typography.titleSmall, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}

/** Small round check badge used on selected tiles. */
@Composable
fun R11CheckBadge(size: Dp = 22.dp) {
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Check, null, Modifier.size(size * 0.62f), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/** A cookie tile of a 3-column choice grid (maintenance type, fuel type…); selected = 2dp frame + check. */
@Composable
fun R11ChoiceTile(
    label: String,
    icon: ImageVector,
    tone: Tone,
    selected: Boolean,
    modifier: Modifier = Modifier,
    sub: String? = null,
    /** 6.8.0: pinned as the permanent default (5-second hold) — shows the «پیش‌فرض» badge. */
    pinned: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shapes = listOf(ExpressiveShapes.Cookie9, ExpressiveShapes.Sunny, ExpressiveShapes.Cookie6)
    Surface(onClick = onClick, modifier = modifier.semantics { this.selected = selected; role = Role.RadioButton },
        shape = RoundedCornerShape(18.dp), color = scheme.surfaceContainerLowest,
        border = if (selected) BorderStroke(2.dp, scheme.primary) else BorderStroke(1.dp, scheme.outlineVariant)) {
        Box {
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ShapeIcon(icon, tone = tone, shape = shapes[(label.length) % shapes.size], size = 36.dp)
                Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
            }
            if (selected) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { R11CheckBadge(20.dp) }
            if (pinned) PinnedBadge(Modifier.align(Alignment.TopStart).padding(5.dp), compact = true)
        }
    }
}

/** Pill chip; selected = secondary container with a check (teal in light, indigo in dark, as on the boards). */
@Composable
fun R11Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(50), modifier = modifier.heightIn(min = 36.dp).semantics { this.selected = selected },
        color = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLowest,
        contentColor = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, scheme.outlineVariant)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) else if (icon != null) Icon(icon, null, Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
        }
    }
}

/** Wrapping chip row with an optional muted caption («فاصله:»، «اقساط:»، «اخیر:»). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun R11ChipRow(caption: String? = null, modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        if (caption != null) Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 2.dp))
        content()
    }
}

/** «دیروز / امروز، ۱۶ آذر / تاریخ دیگر»; the third chip opens the Jalali picker (any past or future day). */
@Composable
fun R11DateChips(date: String, onDate: (String) -> Unit, modifier: Modifier = Modifier, tagPrefix: String = "date",
                 isHoliday: (String) -> Boolean = { false }) {
    val today = remember { Jalali.todayString() }
    val yesterday = remember(today) { Jalali.addDays(today, -1) }
    var picker by remember { mutableStateOf(false) }
    fun dm(d: String) = Jalali.parse(d)?.let { "${it.day} ${Jalali.monthName(it.month)}" } ?: d
    val other = date != today && date != yesterday
    R11ChipRow(modifier = modifier) {
        R11Chip(if (date == yesterday) "دیروز، ${dm(yesterday)}" else "دیروز", date == yesterday, Modifier.testTag("$tagPrefix-yesterday")) { onDate(yesterday) }
        R11Chip(if (date == today) "امروز، ${dm(today)}" else "امروز", date == today, Modifier.testTag("$tagPrefix-today")) { onDate(today) }
        R11Chip(if (other) date else "تاریخ دیگر", other, Modifier.testTag("$tagPrefix-other"), icon = Icons.Outlined.CalendarMonth) { picker = true }
    }
    if (picker) JalaliDatePickerDialog(initial = date, isHoliday = isHoliday, onDismiss = { picker = false }) { onDate(it); picker = false }
}

/**
 * Big outlined amount field (boards: «هزینه»، «مبلغ»، «لیتر»، «کیلومترشمار»). [grouped] = money with live thousands
 * separators (value stays the plain digit string); otherwise a decimal number.
 */
@Composable
fun R11BigField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    suffix: String = "تومان",
    grouped: Boolean = true,
    imeAction: ImeAction = ImeAction.Next,
    maxDigits: Int = 15,
) {
    val scheme = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
    val colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = scheme.surfaceContainerLowest, unfocusedContainerColor = scheme.surfaceContainerLowest,
        focusedBorderColor = scheme.primary, unfocusedBorderColor = scheme.outlineVariant,
        focusedLabelColor = scheme.primary, unfocusedLabelColor = scheme.onSurfaceVariant,
    )
    val suffixSlot: (@Composable () -> Unit)? = if (suffix.isBlank()) null else {
        { Text(suffix, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant) }
    }
    if (grouped) {
        val digits = value.digitsOnly()
        val formatted = groupDigits(digits)
        OutlinedTextField(
            value = TextFieldValue(formatted, TextRange(formatted.length)),
            onValueChange = { new -> onValue(new.text.digitsOnly().take(maxDigits)) },
            modifier = modifier.fillMaxWidth(), label = { Text(label) }, textStyle = style, singleLine = true,
            shape = RoundedCornerShape(18.dp), colors = colors, suffix = suffixSlot,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = imeAction),
        )
    } else {
        OutlinedTextField(
            value = value, onValueChange = { onValue(it.decimalInput()) },
            modifier = modifier.fillMaxWidth(), label = { Text(label) }, textStyle = style, singleLine = true,
            shape = RoundedCornerShape(18.dp), colors = colors, suffix = suffixSlot,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = imeAction),
        )
    }
}

/** Framed text tile (boards: «قطعات تعویض‌شده»، «توضیحات»، «یادداشت — اختیاری»). */
@Composable
fun R11TextTile(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    imeAction: ImeAction = ImeAction.Next,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailingIcon: ImageVector? = null,
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedTextField(
        value = value, onValueChange = onValue, modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = scheme.outline) } },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
        singleLine = singleLine, shape = RoundedCornerShape(16.dp),
        trailingIcon = trailingIcon?.let { { Icon(it, null, tint = scheme.onSurfaceVariant) } },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerLowest, unfocusedContainerColor = scheme.surfaceContainerLowest,
            focusedBorderColor = scheme.primary, unfocusedBorderColor = scheme.outlineVariant,
            focusedLabelColor = scheme.primary, unfocusedLabelColor = scheme.onSurfaceVariant,
        ),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = if (singleLine) imeAction else ImeAction.Default),
    )
}

/** Bottom save bar: caption + running amount at the start, «انصراف» and the filled save pill at the end. */
@Composable
fun R11BottomBar(
    caption: String,
    amountText: String?,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    unit: String = "تومان",
    saveLabel: String = "ذخیره",
    saveEnabled: Boolean = true,
    saveTag: String = "r11-save",
    cancelTag: String = "r11-cancel",
) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), color = scheme.surfaceContainerLow, shadowElevation = 6.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(caption, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(amountText ?: "—", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (amountText != null && unit.isNotBlank()) Text(unit, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
            OutlinedButton(onClick = onCancel, shape = RoundedCornerShape(50), modifier = Modifier.heightIn(min = 48.dp).testTag(cancelTag),
                contentPadding = PaddingValues(horizontal = 16.dp)) { Text("انصراف", maxLines = 1) }
            Button(onClick = onSave, enabled = saveEnabled, shape = RoundedCornerShape(50), modifier = Modifier.heightIn(min = 48.dp).testTag(saveTag),
                contentPadding = PaddingValues(horizontal = 18.dp), colors = ButtonDefaults.buttonColors()) {
                Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(saveLabel, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

/** Ink-indigo (light) / deep-petrol (dark) hero card of the boards. */
@Composable
fun R11Hero(modifier: Modifier = Modifier, contentPadding: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    GradientCard(brush = heroBrush(), contentPadding = contentPadding, modifier = modifier, content = content)
}

/** Translucent pill inside a hero card. */
@Composable
fun R11HeroPill(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    val hero = heroColors()
    Surface(modifier, shape = RoundedCornerShape(50), color = Color.White.copy(alpha = 0.12f),
        contentColor = if (accent) hero.accent else hero.text) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Stat tile of the three-up rows («سرویس / ساعت کارکرد / کیلومتر», «رسمی / دستی / بعدی»). */
@Composable
fun R11StatTile(label: String, value: String, icon: ImageVector, tone: Tone, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    Surface(modifier, shape = RoundedCornerShape(18.dp), color = scheme.surfaceContainerLowest,
        border = if (dark) null else BorderStroke(1.dp, scheme.outlineVariant)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ShapeIcon(icon, tone = tone, shape = RoundedCornerShape(8.dp), size = 24.dp)
                Text(label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Settings-style row: cookie icon, title + subtitle, trailing slot (switch, chevron, menu…). */
@Composable
fun R11Row(
    title: String,
    icon: ImageVector,
    tone: Tone,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val body: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapeIcon(icon, tone = tone, shape = ExpressiveShapes.Cookie9, size = 38.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            trailing?.invoke(this)
        }
    }
    if (onClick != null) Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), color = Color.Transparent, shape = RoundedCornerShape(14.dp), content = body)
    else Box(modifier.fillMaxWidth()) { body() }
}

/** Primary full-width pill action at the bottom of a card («افزودن تعطیل»، «ذخیره هدف»). */
@Composable
fun R11WideButton(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50), modifier = modifier.fillMaxWidth().heightIn(min = 50.dp)) {
        Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
        Text(text, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Keeps the bottom bar above the system navigation bar when the screen draws edge to edge. */
fun Modifier.r11BarInsets(): Modifier = this.navigationBarsPadding()
