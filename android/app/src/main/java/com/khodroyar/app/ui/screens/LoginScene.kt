package com.khodroyar.app.ui.screens

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SweepGradientShader
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.R
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.CarManagerTheme
import com.khodroyar.app.ui.theme.LocalAppPalette
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val LOGIN_PIN_LENGTH = 5

/** A static vector backdrop replaces the old full-frame animation / image scene. */
@Composable
internal fun GateBackdrop(content: @Composable BoxScope.() -> Unit) {
    val palette = LocalAppPalette.current
    CarManagerTheme(darkTheme = true, palette = palette) {
        SystemChrome(dark = true)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Box(Modifier.fillMaxSize().background(Color(0xFF071B2B))) {
                Image(
                    painter = painterResource(R.drawable.login_background),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(0.42f),
                )
                Box(Modifier.fillMaxSize().background(Color(0x9907192B)))
                Canvas(Modifier.fillMaxSize()) {
                    val origin = Offset(size.width * 0.95f, size.height * 0.04f)
                    listOf(96.dp, 156.dp, 218.dp).forEach { radius ->
                        drawCircle(Color(0xFF35E0B0).copy(alpha = 0.10f), radius.toPx(), origin, style = Stroke(1.dp.toPx()))
                    }
                    drawCircle(Color(0xFF6B9DEB).copy(alpha = 0.05f), size.width * 0.7f, Offset(-size.width * 0.3f, size.height * 0.84f))
                }
                content()
            }
        }
    }
}

@Composable
internal fun GateBrand() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF71DFCC)), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.DirectionsCar, null, tint = Color(0xFF103C36), modifier = Modifier.size(28.dp))
        }
        Column {
            Text("خودرویار", style = MaterialTheme.typography.titleLarge, color = Color.White)
            Text("مدیریت روزهای در حرکت", style = MaterialTheme.typography.labelSmall, color = Color(0xFFAAC1C8))
        }
    }
}

/** Time-of-day greeting shown above the welcome line: text plus which icon goes with it. */
internal enum class LoginGreeting(val text: String) {
    MORNING("صبح بخیر"), NOON("ظهر بخیر"), AFTERNOON("عصر بخیر"), NIGHT("شب بخیر");

    companion object {
        fun forHour(hour: Int): LoginGreeting = when (hour) {
            in 5..11 -> MORNING
            in 12..14 -> NOON
            in 15..18 -> AFTERNOON
            else -> NIGHT
        }
    }
}

/** First letter of the profile name for the avatar, or null when there is no name. */
internal fun welcomeInitial(name: String): String? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null
    return trimmed.substring(0, Character.charCount(trimmed.codePointAt(0))).uppercase()
}

/** How long the unlocked state stays visible: long enough to read the personal welcome. */
internal fun loginSuccessHoldMs(userName: String): Long = if (userName.isBlank()) 320L else 1200L

/**
 * Presentation only: PIN verification, legacy four-digit support and biometrics stay in AuthScreens.
 *
 * The owner's name ([userName], from the profile) is shown ONLY after a successful unlock —
 * before that the screen says just «خوش آمدید», so nobody holding the locked phone sees whose it is.
 */
@Composable
internal fun AnimatedLoginScreen(
    pin: String, onPinChange: (String) -> Unit, welcome: String, prompt: String, errorMessage: String,
    errorTick: Int, success: Boolean, showFingerprint: Boolean, onFingerprint: () -> Unit,
    userName: String = "",
) {
    val context = LocalContext.current
    // "Remove animations" in Android's accessibility settings sets the animator scale to 0.
    val reducedMotion = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val shake = remember { Animatable(0f) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(errorTick) {
        if (errorTick > 0) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            for (offset in listOf(-8f, 7f, -5f, 3f, 0f)) shake.animateTo(offset, tween(50))
        }
    }
    val hasError = errorMessage.isNotBlank()
    val name = userName.trim()
    val greetByName = success && name.isNotEmpty()

    // One shared clock drives every ambient loop. It is read only inside draw/graphicsLayer
    // lambdas, so the loops redraw without recomposing the screen. Periods divide CLOCK_SECONDS.
    val clockState: State<Float> = if (reducedMotion) {
        remember { mutableFloatStateOf(0f) }
    } else {
        rememberInfiniteTransition(label = "login-clock").animateFloat(
            initialValue = 0f, targetValue = CLOCK_SECONDS,
            animationSpec = infiniteRepeatable(tween((CLOCK_SECONDS * 1000).toInt(), easing = LinearEasing)),
            label = "login-clock-seconds",
        )
    }
    val clock: () -> Float = { clockState.value }
    val appear = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reducedMotion) appear.animateTo(1f, tween(ENTRANCE_MS, easing = LinearEasing)) }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    GateBackdrop {
        LoginSky(clock, reducedMotion)
        // BoxWithConstraints gives the scrolling column a minimum height of one screen, so the
        // top bar sits at the top, the PIN card is vertically centred and the footer rests at the
        // bottom — yet everything still scrolls when the keyboard or a large font needs room.
        BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            val viewport = maxHeight
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = viewport)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.fillMaxWidth().entrance(appear, 0, EntranceStyle.Side),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GateBrand()
                    Spacer(Modifier.weight(1f))
                    DateChip()
                }
                Spacer(Modifier.height(24.dp))
                Spacer(Modifier.weight(1f))

                LoginHero(
                    filled = pin.length, success = success, error = hasError,
                    initial = if (greetByName) welcomeInitial(name) else null,
                    clock = clock, reducedMotion = reducedMotion,
                    modifier = Modifier.entrance(appear, 140, EntranceStyle.Pop),
                )
                GreetingLine(Modifier.padding(top = 10.dp).entrance(appear, 220))
                WelcomeTitle(
                    welcome = welcome, name = name, success = success,
                    modifier = Modifier.padding(top = 4.dp).entrance(appear, 260),
                )
                Text(
                    if (greetByName) "قفل باز شد · در حال ورود به برنامه" else prompt,
                    Modifier.padding(top = 4.dp).entrance(appear, 320),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (greetByName) FontWeight.Medium else FontWeight.Normal,
                    color = if (greetByName) LoginEmerald else LoginMist, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))

                Column(
                    Modifier.widthIn(max = 420.dp).fillMaxWidth().entrance(appear, 380)
                        .clip(LoginCardShape).background(CardFill).border(1.dp, CardEdge, LoginCardShape)
                        .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 14.dp),
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "رمز عبور", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                            color = when { hasError -> LoginCoral; focused && !success -> LoginEmerald; else -> LoginMist },
                        )
                        Text(
                            "۵ رقم",
                            Modifier.clip(CircleShape).background(LoginMint.copy(alpha = 0.12f)).padding(horizontal = 9.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall, color = LoginMint,
                        )
                    }
                    PinSlots(
                        pin = pin, onPinChange = onPinChange, enabled = !success, error = hasError, success = success,
                        focused = focused, interaction = interaction, clock = clock, reducedMotion = reducedMotion,
                        modifier = Modifier.offset { IntOffset(shake.value.dp.roundToPx(), 0) },
                    )
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 20.dp).padding(start = 4.dp, end = 4.dp, top = 9.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (hasError) Icon(Icons.Outlined.ErrorOutline, null, tint = LoginCoral, modifier = Modifier.size(16.dp))
                        // Live region: TalkBack reads the digit count and, above all, the error.
                        Text(
                            errorMessage.ifBlank { "${pin.length} از $LOGIN_PIN_LENGTH رقم وارد شده" },
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall, color = if (hasError) LoginCoral else LoginMist,
                        )
                    }
                    AnimatedVisibility(
                        visible = showFingerprint && !success,
                        enter = fadeIn(tween(200)), exit = fadeOut(tween(200)) + shrinkVertically(tween(260)),
                    ) {
                        Column {
                            OrDivider(Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 10.dp))
                            FingerprintButton(onFingerprint, clock, reducedMotion)
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
                Spacer(Modifier.weight(1f))
                LoginFooter(Modifier.entrance(appear, 720))
            }
        }
    }
}

// Brand colours for the lock screen (inline, as before; no resources are added).
private val LoginNavy = Color(0xFF071B2B)
private val LoginCard = Color(0xFF0C2A40)
private val LoginEmerald = Color(0xFF35E0B0)
private val LoginMint = Color(0xFF71DFCC)
private val LoginIndigo = Color(0xFF6B9DEB)
private val LoginMist = Color(0xFFAAC1C8)
private val LoginCoral = Color(0xFFFF8E85)
private val LoginFieldEdge = Color(0xFF5F7F96)
private val LoginErrorWell = Color(0xFF1A1A26)

private val LoginCardShape = RoundedCornerShape(28.dp)
private val CardFill = Brush.verticalGradient(listOf(Color(0xE610324A), LoginCard.copy(alpha = 0.86f)))
private val CardEdge = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.28f), 0.4f to Color.White.copy(alpha = 0.04f), 1f to LoginEmerald.copy(alpha = 0.25f),
)
private val NameBrush = Brush.linearGradient(listOf(LoginEmerald, LoginMint, LoginIndigo))
private val ChipFill = LoginCard.copy(alpha = 0.7f)
private val ChipEdge = Color.White.copy(alpha = 0.10f)

private const val CLOCK_SECONDS = 360f
private const val ENTRANCE_MS = 1250

private enum class EntranceStyle { Rise, Side, Pop }

/** Staggered entrance (fade + rise / slide / pop), applied in the draw phase only. */
private fun Modifier.entrance(progress: Animatable<Float, *>, delayMs: Int, style: EntranceStyle = EntranceStyle.Rise) =
    graphicsLayer {
        val t = ((progress.value * ENTRANCE_MS - delayMs) / 520f).coerceIn(0f, 1f)
        val e = 1f - (1f - t) * (1f - t) * (1f - t)
        when (style) {
            EntranceStyle.Rise -> translationY = (1f - e) * 14.dp.toPx()
            EntranceStyle.Side -> translationX = (1f - e) * 18.dp.toPx()
            EntranceStyle.Pop -> { scaleX = 0.8f + 0.2f * e; scaleY = 0.8f + 0.2f * e }
        }
        alpha = e
    }

private fun easeOut(t: Float): Float = 1f - (1f - t) * (1f - t) * (1f - t)

/** Positive modulo for the shared clock. */
private fun phase(seconds: Float, period: Float, delay: Float = 0f): Float {
    val p = ((seconds - delay) % period) / period
    return if (p < 0f) p + 1f else p
}

/** Mock-up style pseudo random in [0, 1): stable star positions without a Random instance. */
private fun hash01(n: Int): Float {
    val x = sin(n * 99.13) * 43758.5453
    return (x - kotlin.math.floor(x)).toFloat()
}

/** Ambient layer: drifting aurora, twinkling stars and light trails crossing the road. */
@Composable
private fun LoginSky(clock: () -> Float, reducedMotion: Boolean) {
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        val s = clock()
        val u = 1.dp.toPx()
        // Aurora: alternate (ping-pong) drift with an ease-in-out curve.
        fun drift(period: Float) = 0.5f - 0.5f * cos(2f * PI.toFloat() * phase(s, period))
        val d1 = drift(36f)
        val c1 = Offset(size.width - 30 * u - 60 * u * d1, 270 * u + 50 * u * d1)
        drawCircle(Brush.radialGradient(0f to LoginEmerald.copy(alpha = 0.16f), 0.68f to Color.Transparent, center = c1, radius = 150 * u), 150 * u, c1)
        val d2 = drift(45f)
        val c2 = Offset(20 * u + 70 * u * d2, 430 * u - 40 * u * d2)
        drawCircle(Brush.radialGradient(0f to LoginIndigo.copy(alpha = 0.16f), 0.68f to Color.Transparent, center = c2, radius = 130 * u), 130 * u, c2)
        // Stars in the night-sky part of the artwork.
        val periods = floatArrayOf(2.5f, 3f, 3.6f, 4f, 4.5f, 5f)
        for (i in 0 until 18) {
            val x = hash01(i + 7) * size.width
            val y = hash01(i + 13) * size.height * 0.45f
            val r = (hash01(i + 1) * 1.6f + 0.8f) * u / 2f
            val a = if (reducedMotion) 0.4f
            else 0.08f + 0.67f * (0.5f - 0.5f * cos(2f * PI.toFloat() * phase(s, periods[i % periods.size], hash01(i + 5) * 3f)))
            drawCircle(Color.White.copy(alpha = a), r, Offset(x, y))
        }
        if (reducedMotion) return@Canvas
        // Light trails, like headlights on the road in the background picture.
        trail(s, 9f, 0.8f, 0.64f, 150 * u, LoginMint, 0.65f)
        trail(s, 12f, 3.4f, 0.76f, 110 * u, LoginMint, 0.65f)
        trail(s, 15f, 6.2f, 0.88f, 190 * u, LoginIndigo, 0.55f)
    }
}

private fun DrawScope.trail(s: Float, period: Float, delay: Float, top: Float, length: Float, color: Color, peak: Float) {
    if (s < delay) return
    val p = phase(s, period, delay)
    val u = 1.dp.toPx()
    val alpha = when {
        p < 0.08f -> p / 0.08f * 0.55f
        p < 0.7f -> 0.55f - (p - 0.08f) / 0.62f * 0.15f
        else -> 0.4f * (1f - (p - 0.7f) / 0.3f)
    }
    // Right edge travels from 200dp beyond the right side to 110% across, rising 150dp.
    val right = -200 * u + p * (size.width * 1.1f + 200 * u)
    val cx = size.width - right - length / 2f
    val cy = size.height * top - 150 * u * p
    val dx = cos(22.0 * PI / 180).toFloat() * length / 2f
    val dy = sin(22.0 * PI / 180).toFloat() * length / 2f
    val start = Offset(cx - dx, cy + dy)
    val end = Offset(cx + dx, cy - dy)
    drawLine(
        Brush.linearGradient(listOf(color.copy(alpha = 0f), color.copy(alpha = peak), color.copy(alpha = 0f)), start, end),
        start, end, strokeWidth = 2 * u, cap = StrokeCap.Round, alpha = alpha.coerceIn(0f, 1f),
    )
}

/** Persian date chip, e.g. «دوشنبه ۲۵ آبان». */
@Composable
private fun DateChip() {
    val label = remember {
        val t = Jalali.today()
        "${Jalali.weekdayName(t.year, t.month, t.day)} ${t.day.toPersianDigits()} ${Jalali.monthName(t.month)}"
    }
    Row(
        Modifier.heightIn(min = 30.dp).clip(CircleShape).background(ChipFill).border(1.dp, ChipEdge, CircleShape)
            .padding(horizontal = 11.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Outlined.CalendarMonth, null, tint = LoginMint, modifier = Modifier.size(14.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xFFDBE7EA), maxLines = 1)
    }
}

private fun Int.toPersianDigits(): String = toString().map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")

@Composable
private fun GreetingLine(modifier: Modifier = Modifier) {
    val greeting = remember { LoginGreeting.forHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val (icon, tint) = when (greeting) {
            LoginGreeting.NIGHT -> Icons.Outlined.NightsStay to Color(0xFFB9CCFF)
            LoginGreeting.AFTERNOON -> Icons.Outlined.WbSunny to Color(0xFFFFB38A)
            else -> Icons.Outlined.WbSunny to Color(0xFFFFD27A)
        }
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Text(greeting.text, style = MaterialTheme.typography.bodySmall, color = LoginMist)
    }
}

/**
 * «خوش آمدید» while locked; «خوش آمدید، {name}» (name in the brand gradient, fading in) once
 * unlocked; «قفل باز شد» when unlocked without a profile name.
 */
@Composable
private fun WelcomeTitle(welcome: String, name: String, success: Boolean, modifier: Modifier = Modifier) {
    val greetByName = success && name.isNotEmpty()
    val nameAlpha by animateFloatAsState(
        if (greetByName) 1f else 0f, tween(600, delayMillis = 120, easing = FastOutSlowInEasing), label = "name-reveal",
    )
    val text = when {
        greetByName -> buildAnnotatedString {
            append("خوش آمدید، ")
            withStyle(SpanStyle(brush = NameBrush, alpha = nameAlpha)) { append(name) }
        }
        success -> buildAnnotatedString { append("قفل باز شد") }
        else -> buildAnnotatedString { append(welcome) }
    }
    Text(
        text,
        modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
        color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

/**
 * The hero: avatar (car icon while locked, the profile initial once unlocked) inside a rotating
 * gradient ring, sonar ripples, two orbiting satellites, a progress arc that fills per digit and
 * a lock badge that turns into a check with a particle burst on success.
 */
@Composable
private fun LoginHero(
    filled: Int, success: Boolean, error: Boolean, initial: String?,
    clock: () -> Float, reducedMotion: Boolean, modifier: Modifier = Modifier,
) {
    val accent by animateColorAsState(
        targetValue = when { success -> LoginEmerald; error -> LoginCoral; else -> LoginMint },
        animationSpec = tween(220), label = "hero-accent",
    )
    val progress by animateFloatAsState(
        (if (success) LOGIN_PIN_LENGTH else filled.coerceIn(0, LOGIN_PIN_LENGTH)) / LOGIN_PIN_LENGTH.toFloat(),
        tween(300, easing = FastOutSlowInEasing), label = "hero-progress",
    )
    val avatarScale by animateFloatAsState(
        if (success) 1.06f else 1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow), label = "avatar-scale",
    )
    val burst = remember { Animatable(0f) }
    LaunchedEffect(success) {
        if (success && !reducedMotion) burst.animateTo(1f, tween(700, easing = LinearEasing)) else burst.snapTo(0f)
    }
    Box(modifier.size(160.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val s = clock()
            val u = size.minDimension / 160f
            val c = center
            if (!reducedMotion) for (k in 0..1) {
                val e = easeOut(phase(s, 3.6f, k * 1.8f))
                drawCircle(accent.copy(alpha = 0.35f * (1f - e)), 74 * u * (0.62f + 0.5f * e), c, style = Stroke(1.4f * u))
            }
            drawCircle(Color.White.copy(alpha = 0.07f), 70 * u, c, style = Stroke(3 * u))
            if (progress > 0f) drawArc(
                accent, -90f, 360f * progress, useCenter = false,
                topLeft = Offset(c.x - 70 * u, c.y - 70 * u), size = Size(140 * u, 140 * u),
                style = Stroke(3 * u, cap = StrokeCap.Round),
            )
            val ring = when {
                success -> SolidColor(LoginEmerald)
                error -> Brush.sweepGradient(0f to LoginCoral, 0.7f to LoginCoral.copy(alpha = 0.15f), 1f to LoginCoral, center = c)
                else -> Brush.sweepGradient(
                    0f to LoginEmerald, 0.23f to LoginMint, 0.47f to LoginIndigo, 0.7f to LoginIndigo.copy(alpha = 0f), 1f to LoginEmerald,
                    center = c,
                )
            }
            val spin = if (success || reducedMotion) 0f else phase(s, 5f) * 360f
            rotate(spin, c) { drawCircle(ring, 54.5f * u, c, style = Stroke(3 * u)) }
            if (!reducedMotion && !success) {
                satellite(c, 70 * u, phase(s, 9f), 4 * u, LoginEmerald)
                satellite(c, 81 * u, -phase(s, 15f), 3 * u, LoginIndigo)
            }
            val b = burst.value
            if (b > 0f && b < 1f) for (i in 0 until 14) {
                val local = ((b * 700f - (i % 3) * 30f) / 700f).coerceIn(0f, 1f)
                if (local <= 0f) continue
                val e = easeOut(local)
                val angle = i / 14f * 2f * PI.toFloat()
                val distance = (70 + (i % 3) * 14) * u * e
                drawCircle(
                    BurstColors[i % BurstColors.size].copy(alpha = 1f - e), 3.5f * u * (0.4f + 0.6f * e),
                    Offset(c.x + cos(angle) * distance, c.y + sin(angle) * distance),
                )
            }
        }
        Box(
            Modifier.size(96.dp).graphicsLayer { scaleX = avatarScale; scaleY = avatarScale }
                .clip(CircleShape).drawBehind {
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color(0xFF9BF0DE), 0.45f to LoginMint, 1f to Color(0xFF3FC3A6),
                            center = Offset(size.width * 0.3f, size.height * 0.25f), radius = size.width * 0.95f,
                        ),
                    )
                    drawCircle(
                        Brush.verticalGradient(0.6f to Color.Transparent, 1f to LoginNavy.copy(alpha = 0.22f)),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = initial,
                transitionSpec = {
                    (scaleIn(spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.4f) + fadeIn(tween(160)))
                        .togetherWith(fadeOut(tween(120)))
                },
                label = "avatar-content",
            ) { letter ->
                if (letter == null) Icon(Icons.Outlined.DirectionsCar, null, tint = LoginNavy, modifier = Modifier.size(40.dp))
                else Text(letter, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = LoginNavy, maxLines = 1)
            }
        }
        Box(
            Modifier.align(AbsoluteAlignment.BottomLeft).absoluteOffset(x = 22.dp, y = (-22).dp)
                .size(34.dp).clip(CircleShape).background(LoginNavy).border(2.dp, accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = success,
                transitionSpec = {
                    (scaleIn(spring(dampingRatio = 0.5f), initialScale = 0.6f) + fadeIn(tween(200, delayMillis = 200)))
                        .togetherWith(fadeOut(tween(180)))
                },
                label = "lock-badge",
            ) { unlocked ->
                Icon(if (unlocked) Icons.Rounded.Check else Icons.Outlined.Lock, null, tint = accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private val BurstColors = listOf(LoginEmerald, LoginMint, LoginIndigo, Color.White)

/** A glowing satellite on a circular orbit; [turn] is the fraction of a revolution from the top. */
private fun DrawScope.satellite(c: Offset, radius: Float, turn: Float, dot: Float, color: Color) {
    val angle = turn * 2f * PI.toFloat()
    val p = Offset(c.x + sin(angle) * radius, c.y - cos(angle) * radius)
    drawCircle(color.copy(alpha = 0.22f), dot * 2.4f, p)
    drawCircle(color, dot, p)
}

/**
 * Five PIN slots on a native [BasicTextField] (NumberPassword keyboard, password semantics).
 * The visual slots are decoration only; the field itself carries the input and accessibility.
 */
@Composable
private fun PinSlots(
    pin: String, onPinChange: (String) -> Unit, enabled: Boolean, error: Boolean, success: Boolean, focused: Boolean,
    interaction: MutableInteractionSource, clock: () -> Float, reducedMotion: Boolean, modifier: Modifier = Modifier,
) {
    BasicTextField(
        value = pin, onValueChange = onPinChange, enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        visualTransformation = PasswordVisualTransformation(),
        interactionSource = interaction,
        textStyle = TextStyle(color = Color.Transparent),
        cursorBrush = SolidColor(Color.Transparent),
        modifier = modifier.fillMaxWidth().semantics { contentDescription = "رمز عبور" },
        decorationBox = { innerTextField ->
            Box {
                // The real text layout stays in the tree (invisible) so input and selection work.
                Box(Modifier.matchParentSize().alpha(0f)) { innerTextField() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally)) {
                    repeat(LOGIN_PIN_LENGTH) { index ->
                        PinSlot(
                            index = index, filled = success || index < pin.length,
                            active = focused && enabled && !success && index == pin.length,
                            error = error, success = success, clock = clock, reducedMotion = reducedMotion,
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun RowScope.PinSlot(
    index: Int, filled: Boolean, active: Boolean, error: Boolean, success: Boolean,
    clock: () -> Float, reducedMotion: Boolean,
) {
    // Success turns the slots green one after another: a short wave from the first digit.
    val wave = if (success) index * 30 else 0
    val edge by animateColorAsState(
        when { error -> LoginCoral; success -> LoginEmerald; filled -> LoginEmerald.copy(alpha = 0.55f); else -> LoginFieldEdge },
        tween(180, delayMillis = wave), label = "slot-edge",
    )
    val well by animateColorAsState(
        when { error -> LoginErrorWell; success -> LoginEmerald.copy(alpha = 0.14f); filled -> Color(0xFF0B2536); else -> LoginNavy },
        tween(180, delayMillis = wave), label = "slot-well",
    )
    val dotColor by animateColorAsState(
        when { error -> LoginCoral; success -> LoginEmerald; else -> Color.White }, tween(180, delayMillis = wave), label = "slot-dot",
    )
    val dot by animateFloatAsState(
        if (filled) 1f else 0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium), label = "slot-dot-scale",
    )
    val ping = remember { Animatable(1f) }
    LaunchedEffect(filled) {
        if (filled && !success && !reducedMotion) { ping.snapTo(0f); ping.animateTo(1f, tween(450, easing = FastOutSlowInEasing)) }
    }
    Box(
        Modifier.weight(1f).widthIn(max = 56.dp).height(60.dp).drawBehind {
            val u = 1.dp.toPx()
            val radius = CornerRadius(17 * u)
            drawRoundRect(well, cornerRadius = radius)
            if (active && !error) {
                drawRoundRect(LoginEmerald.copy(alpha = 0.14f), Offset(-2 * u, -2 * u), Size(size.width + 4 * u, size.height + 4 * u),
                    CornerRadius(19 * u), style = Stroke(4 * u))
                val shader = SweepGradientShader(center, listOf(LoginEmerald, LoginIndigo, LoginMint, LoginEmerald))
                if (!reducedMotion) shader.setLocalMatrix(android.graphics.Matrix().apply { setRotate(phase(clock(), 2.4f) * 360f, center.x, center.y) })
                drawRoundRect(ShaderBrush(shader), Offset(u, u), Size(size.width - 2 * u, size.height - 2 * u), CornerRadius(16 * u), style = Stroke(2 * u))
            } else {
                drawRoundRect(if (active) LoginCoral else edge, Offset(0.75f * u, 0.75f * u), Size(size.width - 1.5f * u, size.height - 1.5f * u),
                    CornerRadius(16.25f * u), style = Stroke(1.5f * u))
            }
            val pv = ping.value
            if (pv < 1f) {
                val scale = 0.9f + 0.28f * pv
                val w = size.width * scale
                val h = size.height * scale
                drawRoundRect(LoginEmerald.copy(alpha = 0.8f * (1f - pv)), Offset((size.width - w) / 2f, (size.height - h) / 2f), Size(w, h),
                    CornerRadius(19 * u * scale), style = Stroke(2 * u))
            }
            if (dot > 0.01f) drawCircle(dotColor, 7 * u * dot.coerceAtLeast(0f), center)
            if (active && (reducedMotion || phase(clock(), 1f) < 0.5f)) {
                drawRoundRect(if (error) LoginCoral else LoginEmerald, Offset(center.x - u, center.y - 12 * u), Size(2 * u, 24 * u), CornerRadius(u))
            }
        },
    )
}

@Composable
private fun OrDivider(modifier: Modifier = Modifier) {
    val line = Brush.horizontalGradient(listOf(LoginMist.copy(alpha = 0f), LoginMist.copy(alpha = 0.35f), LoginMist.copy(alpha = 0f)))
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f).height(1.dp).background(line))
        Text("یا سریع‌تر", style = MaterialTheme.typography.labelSmall, color = LoginMist)
        Box(Modifier.weight(1f).height(1.dp).background(line))
    }
}

/**
 * The screen's one primary action: an emerald pill with navy text (10.4:1) and a light shimmer.
 * Keyboard focus draws a white ring outside the button (14:1 against the card).
 */
@Composable
private fun FingerprintButton(onClick: () -> Unit, clock: () -> Float, reducedMotion: Boolean) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pill = RoundedCornerShape(percent = 50)
    Box(
        Modifier.fillMaxWidth()
            .border(2.dp, if (focused) Color.White else Color.Transparent, pill)
            .padding(3.dp),
    ) {
        Button(
            onClick = onClick, interactionSource = interaction,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(pill).drawWithContent {
                drawContent()
                if (reducedMotion) return@drawWithContent
                val p = phase(clock(), 4.5f, 1.4f)
                if (p < 0.26f) {
                    val u = 1.dp.toPx()
                    val x = -90 * u + (p / 0.26f) * (size.width + 130 * u)
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.4f), Color.White.copy(alpha = 0f)),
                            start = Offset(x, 0f), end = Offset(x + 60 * u, size.height * 0.36f),
                        ),
                    )
                }
            },
            shape = pill,
            contentPadding = PaddingValues(start = 8.dp, end = 18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = LoginEmerald, contentColor = LoginNavy),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp, focusedElevation = 0.dp),
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(LoginNavy), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Fingerprint, null, tint = LoginEmerald, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text("ورود با اثر انگشت", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun LoginFooter(modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            FooterChip(Icons.Outlined.Shield, "رمزنگاری روی همین دستگاه", Modifier.weight(1f, fill = false))
            FooterChip(Icons.Outlined.WifiOff, "بدون نیاز به اینترنت", Modifier.weight(1f, fill = false))
        }
        Text("نسخه ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = LoginMist.copy(alpha = 0.8f))
    }
}

@Composable
private fun FooterChip(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.heightIn(min = 26.dp).clip(CircleShape).background(ChipFill).border(1.dp, ChipEdge, CircleShape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = LoginMint, modifier = Modifier.size(12.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = LoginMist, textAlign = TextAlign.Center)
    }
}
