package com.khodroyar.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.ui.theme.LocalDarkTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * 6.0.0 round-4 design system: the approved mockups' expressive icon containers ("cookie", "clover",
 * "sunny"), the wavy progress line, tonal colour pairs and the hero colours. Pure vector drawing:
 * no bitmaps, blur or continuously running animation.
 */

/** Polar "cookie" outline: r(θ) = R·(1 − a·(1 − cos(nθ + rot))/2). n = 0 is a circle. */
@Immutable
class CookieShape(private val lobes: Int, private val depth: Float, private val rotation: Float = 0f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = minOf(size.width, size.height) / 2f
        val cx = size.width / 2f
        val cy = size.height / 2f
        val path = Path()
        val steps = 160
        for (k in 0..steps) {
            val th = (2 * PI * k / steps).toFloat()
            val rr = if (lobes == 0) r else r * (1f - depth * (1f - cos(lobes * th + rotation)) / 2f)
            val x = cx + rr * cos(th)
            val y = cy + rr * sin(th)
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

/** The shape vocabulary used across the round-4 boards. */
object ExpressiveShapes {
    val Cookie9: Shape = CookieShape(9, 0.13f)
    val Cookie6: Shape = CookieShape(6, 0.16f)
    val Cookie4: Shape = CookieShape(4, 0.16f, (PI / 4).toFloat())
    val Clover: Shape = CookieShape(4, 0.30f, (PI / 4).toFloat())
    val Sunny: Shape = CookieShape(8, 0.09f)
    val Circle: Shape = CircleShape
}

/** Tonal pairs; colour is never the only signal, so callers always pair a tone with text or an icon. */
enum class Tone { PRIMARY, SECONDARY, WARNING, ERROR, POSITIVE, NEUTRAL }

@Immutable
data class TonePair(val container: Color, val content: Color)

@Composable
@ReadOnlyComposable
fun toneColors(tone: Tone): TonePair {
    val c = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    return when (tone) {
        Tone.PRIMARY -> TonePair(c.primaryContainer, c.onPrimaryContainer)
        Tone.SECONDARY -> TonePair(c.secondaryContainer, c.onSecondaryContainer)
        Tone.WARNING -> TonePair(c.tertiaryContainer, c.onTertiaryContainer)
        Tone.ERROR -> TonePair(c.errorContainer, c.onErrorContainer)
        Tone.POSITIVE -> if (dark) TonePair(Color(0xFF1B3A2C), Color(0xFFB9F2D2)) else TonePair(Color(0xFFD6F2E6), Color(0xFF003D2A))
        Tone.NEUTRAL -> TonePair(c.surfaceContainerHighest, c.onSurface)
    }
}

/** Text colours that sit on the flat hero surface (ink-indigo in light, deep petrol in dark). */
@Immutable
data class HeroColors(val text: Color, val muted: Color, val accent: Color, val tile: Color, val track: Color)

@Composable
@ReadOnlyComposable
fun heroColors(): HeroColors = if (LocalDarkTheme.current)
    HeroColors(Color(0xFFECFFFB), Color(0xFF9DCFC6), Color(0xFF7FE6D6), Color.White.copy(alpha = 0.07f), Color.White.copy(alpha = 0.14f))
else HeroColors(Color.White, Color(0xFFB7BAE8), Color(0xFF79E2D1), Color.White.copy(alpha = 0.07f), Color.White.copy(alpha = 0.14f))

/** Expressive icon container (the boards' `sh(kind, size, tone, icon)`). */
@Composable
fun ShapeIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.PRIMARY,
    shape: Shape = ExpressiveShapes.Cookie9,
    size: Dp = 40.dp,
    container: Color? = null,
    content: Color? = null,
    contentDescription: String? = null,
) {
    val pair = toneColors(tone)
    Box(modifier.size(size).clip(shape).background(container ?: pair.container), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription, tint = content ?: pair.content, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * Wavy progress, filled from the start edge (right in RTL) like the boards. The remaining part is a
 * flat track ending in a small dot; [progress] is clamped to 0..1.
 */
@Composable
fun WavyProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    height: Dp = 16.dp,
    amplitude: Dp = 2.6.dp,
    wavelength: Dp = 17.dp,
    stroke: Dp = 4.dp,
    contentDescription: String? = null,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val p = progress.coerceIn(0f, 1f)
    Canvas(
        modifier.fillMaxWidth().height(height)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
    ) {
        val sw = stroke.toPx()
        val amp = amplitude.toPx()
        val wl = wavelength.toPx()
        val mid = size.height / 2f
        val w = size.width
        // Distance from the start edge; x mirrored for RTL.
        fun x(d: Float) = if (rtl) w - d else d
        val filled = (w - sw) * p
        if (filled > 0f) {
            val path = Path()
            var d = sw / 2f
            path.moveTo(x(d), mid)
            while (d <= sw / 2f + filled) {
                path.lineTo(x(d), mid + amp * sin((d / wl) * 2f * PI.toFloat()))
                d += 1.5f
            }
            drawPath(path, color, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val trackStart = sw / 2f + filled + 7.dp.toPx()
        val trackEnd = w - sw / 2f - 6.dp.toPx()
        if (trackEnd > trackStart) {
            drawLine(track, Offset(x(trackStart), mid), Offset(x(trackEnd), mid), strokeWidth = sw, cap = StrokeCap.Round)
            drawCircle(color, radius = sw / 2f, center = Offset(x(w - sw / 2f), mid))
        }
    }
}

/** The boards' 10dp-radius header chips (vehicle, plate, odometer). */
@Composable
fun InfoChip(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val inner: @Composable () -> Unit = {
        Row(Modifier.heightIn(min = 32.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp), content = content)
    }
    val m = modifier.then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick != null) Surface(onClick = onClick, modifier = m, shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = border, content = inner)
    else Surface(m, shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLowest, border = border, content = inner)
}

/** Iranian licence plate, drawn LTR in the plate's own white/black regardless of theme. */
@Composable
fun IranPlate(two: String, letter: String, three: String, region: String, modifier: Modifier = Modifier) {
    val ink = Color(0xFF1F2433)
    val dark = LocalDarkTheme.current
    androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.height(24.dp).clip(RoundedCornerShape(5.dp)).background(Color.White)
                .border(1.5.dp, if (dark) Color(0xFFCFD8DA) else ink, RoundedCornerShape(5.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.width(11.dp).fillMaxHeight().background(Color(0xFF1E44A8)), verticalArrangement = Arrangement.Bottom) {
                Box(Modifier.padding(horizontal = 2.dp, vertical = 2.dp).fillMaxWidth().height(2.dp).background(Color(0xFF239F40)))
            }
            Text("$two $letter $three", Modifier.padding(horizontal = 6.dp), color = Color(0xFF111111), fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold, maxLines = 1)
            Box(Modifier.fillMaxHeight().width(1.5.dp).background(ink))
            Text(region, Modifier.padding(horizontal = 5.dp), color = Color(0xFF111111), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** Parses a stored plate «24 ص 358 11» (also accepts «24ص358-11»). */
fun parsePlate(raw: String): List<String>? {
    val m = Regex("""^\s*(\d{2})\s*([\u0600-\u06FFA-Za-z]{1,3})\s*(\d{3})\s*[-–|]?\s*(\d{2})\s*$""").find(raw) ?: return null
    return m.groupValues.drop(1)
}

/** KPI tile of the home 2×2 grid and the module overviews. */
@Composable
fun KpiTile(
    title: String,
    value: String,
    supporting: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.PRIMARY,
    shape: Shape = ExpressiveShapes.Cookie9,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShapeIcon(icon, tone = tone, shape = shape, size = 34.dp)
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 26.sp), color = valueColor,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(supporting, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val shapeCard = RoundedCornerShape(if (LocalDarkTheme.current) 18.dp else 14.dp)
    val border = if (LocalDarkTheme.current) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick != null) Surface(onClick = onClick, modifier = modifier, shape = shapeCard, color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = border, content = body)
    else Surface(modifier, shape = shapeCard, color = MaterialTheme.colorScheme.surfaceContainerLowest, border = border, content = body)
}

/** Round-4 card: 20dp (light, hairline) / 26dp (dark, borderless). */
@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = LocalDarkTheme.current
    val shape = RoundedCornerShape(if (dark) 26.dp else 20.dp)
    val color = MaterialTheme.colorScheme.surfaceContainerLowest
    val border = if (dark) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick != null) Surface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape, color = color, border = border) {
        Column(Modifier.padding(contentPadding), content = content)
    } else Surface(modifier.fillMaxWidth(), shape = shape, color = color, border = border) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

/** Small rounded status pill with a tonal background. */
@Composable
fun TonePill(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.PRIMARY, icon: ImageVector? = null) {
    val pair = toneColors(tone)
    Surface(modifier, shape = RoundedCornerShape(50), color = pair.container, contentColor = pair.content) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(14.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** Remember-cached helper so callers can pick shapes by name from data. */
@Composable
fun rememberShape(kind: String): Shape = remember(kind) {
    when (kind) {
        "cookie6" -> ExpressiveShapes.Cookie6
        "cookie4" -> ExpressiveShapes.Cookie4
        "clover" -> ExpressiveShapes.Clover
        "sunny" -> ExpressiveShapes.Sunny
        "circle" -> ExpressiveShapes.Circle
        else -> ExpressiveShapes.Cookie9
    }
}
