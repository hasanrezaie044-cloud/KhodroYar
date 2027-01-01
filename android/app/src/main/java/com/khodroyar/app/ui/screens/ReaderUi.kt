package com.khodroyar.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.ui.theme.LocalDarkTheme
import com.khodroyar.app.ui.theme.LocalReduceMotion
import com.khodroyar.app.vision.ReportCell
import com.khodroyar.app.vision.ReportVisionPipeline

/**
 * 7.3.0 shared pieces of the redesigned «گزارش‌خوان هوشمند آفلاین» (final design package, direction A «نیلی مدرن»):
 * the four-step bar, the cell colours of the form review and the laser scan screen (board 04).
 */
internal object ReaderColors {
    val uncertain = Color(0xFFE5A50A)
    val unread = Color(0xFFD93636)
    val edited = Color(0xFF7051E0)
    val checked = Color(0xFF2E9E62)
    val laserCore = Color(0xFFF2FBFF)
    val laserGlow = Color(0xFF388CFF)
    val laserSoft = Color(0xFF7CC4FF)
    val night = Color(0xFF0B1130)
    val nightDeep = Color(0xFF070A1C)
    val nightCard = Color(0xFF141B44)

    @Composable fun paper(): Color = if (LocalDarkTheme.current) Color(0xFF1E2030) else Color.White
    @Composable fun ink(): Color = if (LocalDarkTheme.current) Color(0xFFE6E7F2) else Color(0xFF1A1B24)
    @Composable fun rule(): Color = if (LocalDarkTheme.current) Color(0xFF5A5D78) else Color(0xFF2B2D3A)
    @Composable fun headerFill(): Color = if (LocalDarkTheme.current) Color(0xFF2A2D48) else Color(0xFFEEF0FF)
}

/** What a cell of the form review shows (board 06 legend). */
internal enum class CellTone { PLAIN, UNCERTAIN, UNREAD, EDITED, CHECKED }

internal fun ReportCell.tone(): CellTone = when {
    !readable -> CellTone.UNREAD
    needsReview -> CellTone.UNCERTAIN
    edited -> CellTone.EDITED
    checked -> CellTone.CHECKED
    else -> CellTone.PLAIN
}

internal fun CellTone.fill(): Color = when (this) {
    CellTone.PLAIN -> Color.Transparent
    CellTone.UNCERTAIN -> ReaderColors.uncertain.copy(alpha = 0.28f)
    CellTone.UNREAD -> ReaderColors.unread.copy(alpha = 0.20f)
    CellTone.EDITED -> ReaderColors.edited.copy(alpha = 0.16f)
    CellTone.CHECKED -> ReaderColors.checked.copy(alpha = 0.14f)
}

/** Steps of the reader: 1 تصویر · 2 خواندن · 3 بازبینی · 4 مقایسه · 5 ثبت (7.7 merged design, board 02 top bar). */
internal enum class ReaderStep(val labelFa: String) { IMAGE("تصویر"), READ("خواندن"), REVIEW("بازبینی"), COMPARE("مقایسه"), REGISTER("ثبت") }

@Composable
internal fun ReaderStepper(current: ReaderStep, reachable: (ReaderStep) -> Boolean, onStep: (ReaderStep) -> Unit, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    Row(modifier.fillMaxWidth().testTag("vision-steps"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ReaderStep.entries.forEach { step ->
            val done = step.ordinal < current.ordinal
            val on = step == current
            val canGo = !on && reachable(step)
            Column(Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                .then(if (canGo) Modifier.clickable(role = Role.Tab) { onStep(step) } else Modifier)
                .semantics { contentDescription = "مرحلهٔ ${step.ordinal + 1}: ${step.labelFa}" + if (done) " (انجام شد)" else if (on) " (اکنون)" else "" }
                .testTag("vision-step-${step.name.lowercase()}"),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                    .background(if (done || on) primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)))
                Spacer(Modifier.height(5.dp))
                Text(if (done) "${step.labelFa} ✓" else "${step.ordinal + 1}. ${step.labelFa}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    color = if (on) primary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/** A rounded white card of the redesign. */
@Composable
internal fun ReaderCard(modifier: Modifier = Modifier, tag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier),
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, shadowElevation = 1.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** Round tinted icon holder used on the cards. */
@Composable
internal fun ReaderBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** Segmented choice (board 02 «روش خواندن», board 03 «روش اسکن», board 05 filters). Each option is selectable for tests. */
@Composable
internal fun <T> ReaderSegmented(options: List<T>, selected: T, label: (T) -> String, tag: (T) -> String, onSelect: (T) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { o ->
            val on = o == selected
            Surface(
                selected = on, onClick = { if (enabled) onSelect(o) }, enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 40.dp).testTag(tag(o)),
                shape = RoundedCornerShape(12.dp),
                color = if (on) MaterialTheme.colorScheme.surface else Color.Transparent,
                shadowElevation = if (on) 1.dp else 0.dp,
            ) {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 9.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (on) { Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                    Text(label(o), style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1, color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * Board 04 «انیمیشن اسکن لیزری»: the user's own sheet (the page being read — never a fixed picture) with a blue laser
 * line sweeping the whole form, the read steps, and below it the form the app is building, filling row by row.
 */
@Composable
internal fun LaserScanStage(page: Bitmap?, photo: Bitmap?, grid: Pair<Int, Int>?, progress: ReportVisionPipeline.Progress?,
    onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val transition = rememberInfiniteTransition(label = "laser")
    val sweep by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Reverse), label = "sweep")
    val pulse by transition.animateFloat(0.55f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    val total = progress?.total ?: 0
    val fraction = if (total > 0) (progress!!.done.toFloat() / total).coerceIn(0f, 1f) else null
    val y = if (reduce) (fraction ?: 0.5f) else sweep
    val shown = page ?: photo
    val image = remember(shown) { shown?.asImageBitmap() }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Brush.verticalGradient(listOf(ReaderColors.night, ReaderColors.nightDeep)))
        .padding(14.dp).testTag("vision-laser"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // The sheet under the laser.
        Box(Modifier.fillMaxWidth().heightIn(max = 340.dp)
            .aspectRatio(image?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }?.coerceIn(0.45f, 1.6f) ?: 0.72f)
            .align(Alignment.CenterHorizontally).clip(RoundedCornerShape(8.dp)).background(Color.White)) {
            if (image != null) Image(image, "برگهٔ در حال خواندن", Modifier.fillMaxSize().testTag("vision-laser-page"), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize()) {
                val ly = size.height * y
                // Already swept part, softly tinted; a fan of light above the line.
                drawRect(ReaderColors.laserGlow.copy(alpha = 0.10f), size = Size(size.width, ly))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, ReaderColors.laserGlow.copy(alpha = 0.30f)), startY = ly - 70f, endY = ly),
                    topLeft = Offset(0f, (ly - 70f).coerceAtLeast(0f)), size = Size(size.width, ly.coerceAtMost(70f)))
                drawRect(ReaderColors.laserGlow.copy(alpha = 0.35f * pulse), topLeft = Offset(0f, ly - 9f), size = Size(size.width, 18f))
                drawRect(ReaderColors.laserSoft.copy(alpha = 0.8f), topLeft = Offset(0f, ly - 3f), size = Size(size.width, 6f))
                drawRect(ReaderColors.laserCore, topLeft = Offset(0f, ly - 1.2f), size = Size(size.width, 2.4f))
                // Blue frame corners.
                val c = 26f; val w = 5f; val col = ReaderColors.laserSoft
                listOf(Offset(0f, 0f) to Offset(1f, 1f), Offset(size.width, 0f) to Offset(-1f, 1f),
                    Offset(0f, size.height) to Offset(1f, -1f), Offset(size.width, size.height) to Offset(-1f, -1f)).forEach { (o, d) ->
                    drawLine(col, o, Offset(o.x + d.x * c, o.y), w)
                    drawLine(col, o, Offset(o.x, o.y + d.y * c), w)
                }
            }
        }
        // Steps.
        val stages = listOf(ReportVisionPipeline.Stage.PREPARE to "آماده‌سازی", ReportVisionPipeline.Stage.GRID to "خطوط جدول",
            ReportVisionPipeline.Stage.HEADER to "عنوان ستون‌ها", ReportVisionPipeline.Stage.ROWS to "ردیف‌ها")
        val at = progress?.stage?.let { s ->
            when (s) {
                ReportVisionPipeline.Stage.PREPARE -> 0; ReportVisionPipeline.Stage.GRID -> 1
                ReportVisionPipeline.Stage.LOAD, ReportVisionPipeline.Stage.HEADER -> 2
                else -> 3
            }
        } ?: 0
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            stages.forEachIndexed { i, (_, label) ->
                val on = i == at; val ok = i < at
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(28.dp).clip(CircleShape)
                        .background(if (on) Brush.linearGradient(listOf(Color(0xFF3FA0FF), Color(0xFF7B5CFF))) else Brush.linearGradient(listOf(ReaderColors.nightCard, ReaderColors.nightCard)))
                        .border(1.5.dp, if (ok) ReaderColors.laserSoft else if (on) Color.Transparent else Color(0xFF2E3A7A), CircleShape),
                        contentAlignment = Alignment.Center) {
                        if (ok) Icon(Icons.Outlined.Check, null, tint = ReaderColors.laserSoft, modifier = Modifier.size(16.dp))
                        else Text("${i + 1}", color = if (on) Color.White else Color(0xFF7F8FC8), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(label, color = if (on || ok) Color(0xFFE3EBFF) else Color(0xFF8090C0), fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
        }
        Text(progress?.stage?.labelFa ?: "در حال آماده‌سازی…", color = Color(0xFFCFE0FF), style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth().clip(CircleShape).testTag("vision-progress"),
                color = Color(0xFF3FA0FF), trackColor = Color.White.copy(alpha = 0.08f))
            Text(progress!!.detail.ifEmpty { "بخش ${progress.done + 1} از ${progress.total} · ${progress.rowsRead} ردیف خوانده شد" },
                color = Color(0xFFAFC3FF), style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        } else LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape).testTag("vision-progress"),
            color = Color(0xFF3FA0FF), trackColor = Color.White.copy(alpha = 0.08f))
        // The app-built form below the sheet: same rows/columns, filling as rows are read.
        val rows = grid?.first?.minus(1)?.coerceIn(1, 40) ?: 12
        val cols = grid?.second?.coerceIn(3, 14) ?: 11
        val read = progress?.rowsRead ?: 0
        Surface(shape = RoundedCornerShape(14.dp), color = Color.White, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(8.dp)) {
                Text("فرم ساخته‌شده در برنامه · $read از $rows ردیف", color = Color(0xFF1A1B24), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold, modifier = Modifier.testTag("vision-laser-form"))
                Spacer(Modifier.height(6.dp))
                Canvas(Modifier.fillMaxWidth().height((14 + minOf(rows, 14) * 7).dp)) {
                    val shownRows = minOf(rows, 14)
                    val first = (read - shownRows + 2).coerceIn(0, (rows - shownRows).coerceAtLeast(0))
                    val head = 14.dp.toPx(); val rh = (size.height - head) / shownRows; val cw = size.width / cols
                    drawRect(Color(0xFFEEF2FF), size = Size(size.width, head))
                    for (r in 0 until shownRows) {
                        val idx = first + r
                        val top = head + r * rh
                        when {
                            idx < read -> for (c in 0 until cols) drawRoundRect(Color(0xFF4447B5).copy(alpha = if (c == 0) 0.55f else 0.22f),
                                topLeft = Offset(size.width - (c + 1) * cw + cw * 0.18f, top + rh * 0.28f), size = Size(cw * 0.64f, rh * 0.44f), cornerRadius = CornerRadius(4f))
                            idx == read -> drawRect(Color(0xFF49A8FF).copy(alpha = 0.25f * pulse), topLeft = Offset(0f, top), size = Size(size.width, rh))
                        }
                    }
                    val line = Color(0xFF2B2D3A).copy(alpha = 0.55f)
                    for (c in 0..cols) drawLine(line, Offset(c * cw, 0f), Offset(c * cw, size.height), 1f)
                    for (r in 0..shownRows) drawLine(line, Offset(0f, head + r * rh), Offset(size.width, head + r * rh), 1f)
                    drawRect(line, style = Stroke(1.5f))
                }
            }
        }
        OutlinedButton(onCancel, Modifier.fillMaxWidth().testTag("vision-cancel"), border = BorderStroke(1.dp, Color(0x5590A0FF))) {
            Icon(Icons.Outlined.Stop, null, tint = Color(0xFFCFE0FF)); Spacer(Modifier.width(6.dp)); Text("توقف", color = Color(0xFFCFE0FF))
        }
    }
}
