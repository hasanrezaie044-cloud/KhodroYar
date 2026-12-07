package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppPalette
import com.khodroyar.app.ui.theme.LocalDarkTheme
import kotlin.math.roundToInt

private const val MIN_SCALE = 0.85f
private const val MAX_SCALE = 1.30f

/** Board 26 «ظاهر برنامه»: theme previews + mode, text size with a live preview, reduce motion, hide amounts. */
@Composable
internal fun AppearanceSettings(repository: AppRepository, settings: AppSettings) {
    val scheme = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    val palette = AppPalette.fromWire(settings.themeColor)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1–2) Two theme previews and the خودکار / روشن / تاریک control.
        PaperCard(Modifier.testTag("appearance-theme"), contentPadding = PaddingValues(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ThemePreview(palette, darkPreview = false, title = palette.label, caption = "روز",
                    selected = !dark, modifier = Modifier.weight(1f)) { repository.updateSettings { it.copy(themeMode = AppSettings.THEME_LIGHT) } }
                ThemePreview(palette, darkPreview = true, title = if (palette.wire == AppPalette.INDIGO_PAPER.wire) "شب نفتی" else palette.label, caption = "شب",
                    selected = dark, modifier = Modifier.weight(1f)) { repository.updateSettings { it.copy(themeMode = AppSettings.THEME_DARK) } }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().testTag("appearance-mode"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    Triple(AppSettings.THEME_SYSTEM, "خودکار", Icons.Outlined.Check),
                    Triple(AppSettings.THEME_LIGHT, "روشن", Icons.Outlined.LightMode),
                    Triple(AppSettings.THEME_DARK, "تاریک", Icons.Outlined.DarkMode),
                ).forEach { (mode, label, icon) ->
                    ModeChip(label, icon, settings.themeMode == mode, Modifier.weight(1f).testTag("appearance-mode-$mode")) {
                        repository.updateSettings { it.copy(themeMode = mode) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("«خودکار» از تنظیم روز/شب گوشی پیروی می‌کند", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }

        // 3) Text size with a live preview on real data (this month's service income).
        val month = remember { Jalali.today() }
        val prefix = "${month.year}/${month.month.toString().padStart(2, '0')}"
        val totals by remember(prefix) { repository.serviceTotals(prefix) }.collectAsState(initial = null)
        var pending by remember(settings.textScale) { mutableFloatStateOf(settings.textScale) }
        PaperCard(Modifier.testTag("appearance-text-size"), contentPadding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("اندازهٔ متن", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(50), color = scheme.secondaryContainer) {
                    Text("${money((pending * 100).roundToInt())}٪", Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = scheme.onSecondaryContainer)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("الف", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = pending,
                    onValueChange = { pending = (it * 20).roundToInt() / 20f },
                    onValueChangeFinished = { val v = pending; repository.updateSettings { it.copy(textScale = v) } },
                    valueRange = MIN_SCALE..MAX_SCALE,
                    steps = ((MAX_SCALE - MIN_SCALE) / 0.05f).roundToInt() - 1,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp).testTag("appearance-text-slider"),
                )
                Text("الف", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            // The app already renders at the saved scale; the preview adds only the not-yet-saved difference.
            val base = MaterialTheme.typography.bodyLarge
            val ratio = pending / settings.textScale.coerceAtLeast(0.01f)
            Surface(shape = RoundedCornerShape(14.dp), color = scheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "پیش‌نمایش: درآمد ${Jalali.monthName(month.month)} ${amount(totals?.totalIncome ?: 0L)} تومان",
                    style = base.copy(fontSize = base.fontSize * ratio, lineHeight = base.lineHeight * ratio),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp).testTag("appearance-text-preview"),
                )
            }
        }

        // 4) Reduce motion and hide amounts.
        PaperCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            ToggleRow(Icons.Outlined.Animation, Tone.SECONDARY, "کاهش حرکت", "انیمیشن‌ها کوتاه و بدون فنر", settings.reduceMotion,
                Modifier.testTag("appearance-reduce-motion")) { v -> repository.updateSettings { it.copy(reduceMotion = v) } }
            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
            ToggleRow(Icons.Outlined.VisibilityOff, Tone.POSITIVE, "پنهان کردن مبالغ", "با دکمهٔ چشم روی کارت درآمد", settings.privacyMode,
                Modifier.testTag("appearance-hide-amounts")) { v -> repository.updateSettings { it.copy(privacyMode = v) } }
            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
            ToggleRow(Icons.AutoMirrored.Outlined.ShowChart, Tone.PRIMARY, "نمودار روند عملکرد در خانه", "نمایش نمودار درآمد، کیلومتر و ساعت در صفحهٔ خانه", settings.showHomeTrend,
                Modifier.testTag("appearance-home-trend")) { v -> repository.updateSettings { it.copy(showHomeTrend = v) } }
        }
    }
}

@Composable
private fun ThemePreview(palette: AppPalette, darkPreview: Boolean, title: String, caption: String, selected: Boolean,
                         modifier: Modifier, onClick: () -> Unit) {
    // Colours of the real scheme for that mode, so the miniature always matches what selecting it shows.
    val colors = com.khodroyar.app.ui.theme.previewColors(palette, darkPreview)
    val scheme = MaterialTheme.colorScheme
    Column(modifier.selectable(selected, role = Role.RadioButton, onClick = onClick).testTag("appearance-preview-${if (darkPreview) "dark" else "light"}"),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(shape = RoundedCornerShape(20.dp), color = colors.background,
            border = if (selected) BorderStroke(2.5.dp, scheme.primary) else BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().aspectRatio(0.95f)) {
            Box(Modifier.padding(10.dp)) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.align(Alignment.Start).fillMaxWidth(0.65f).height(6.dp).clip(CircleShape).background(colors.onBackground.copy(alpha = 0.7f)))
                    Box(Modifier.align(Alignment.Start).fillMaxWidth(0.45f).height(5.dp).clip(CircleShape).background(colors.onBackground.copy(alpha = 0.35f)))
                    Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(colors.hero))) {
                        Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.align(Alignment.Start).fillMaxWidth(0.55f).height(5.dp).clip(CircleShape).background(colors.accent))
                            Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f)))
                        }
                    }
                    Row(Modifier.fillMaxWidth().weight(0.6f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(2) { Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(colors.tile)) }
                    }
                }
                if (selected) Surface(shape = CircleShape, color = scheme.primary, modifier = Modifier.size(22.dp).align(Alignment.TopStart)) {
                    Icon(Icons.Outlined.Check, null, Modifier.padding(3.dp), tint = scheme.onPrimary)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(caption, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
    }
}

@Composable
private fun ModeChip(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = if (selected) scheme.primary else scheme.surfaceContainer,
        contentColor = if (selected) scheme.onPrimary else scheme.onSurface, modifier = modifier.heightIn(min = 44.dp)) {
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(if (selected) Icons.Outlined.Check else icon, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
        }
    }
}

@Composable
private fun ToggleRow(icon: ImageVector, tone: Tone, title: String, subtitle: String, checked: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ShapeIcon(icon, tone = tone, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
