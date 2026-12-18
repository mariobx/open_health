package md.thomas.openoura.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.store.AppUiMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// thomas.md Quiet Ink: warm paper, serif titles, sans UI, mono numbers.
// Color is semantic, not decorative: gray when nothing is going on, green when
// something is genuinely good, orange/red when there is a problem.
//
// Ring Dark extends this system with an obsidian OLED palette, lifted dark surfaces,
// top-lit sheen borders, and luminous physiological accents switchable at runtime.

@Immutable
data class ObsColors(
    // Paper / ink — same values as thomas.md.
    val paper: Color,
    val ink: Color,
    val ink2: Color,
    val muted: Color,
    val link: Color,
    val rule: Color,
    // Diagrams sit in the same ink family. Status uses the investing-post green/orange.
    val chart: Color,
    val good: Color,
    val bad: Color,
    val alert: Color,
    // Sleep stages keep distinct hues (deep / light / REM / wake). Other charts
    // stay gray unless a value is actually good or a problem.
    val deep: Color,
    val light: Color,
    val rem: Color,
    val wake: Color,
    // Ring Dark surface and semantic accent extensions (defaulted for Classic compatibility).
    val surface: Color = paper,
    val surfaceElevated: Color = paper,
    val navGlass: Color = paper,
    val accentSleep: Color = light,
    val accentReadiness: Color = good,
    val accentActivity: Color = bad,
    val accentStress: Color = alert,
    val accentRestorative: Color = rem,
    val accentAction: Color = ink,
    val heroTop: Color = paper,
    val heroBottom: Color = paper,
    val borderGlow: Color = rule,
    val borderGlowBottom: Color = rule,
) {
    fun stage(s: Int): Color = when (s) {
        1 -> deep
        2 -> light
        3 -> rem
        else -> wake
    }

    /** Color a delta only when it is large enough to be worth noticing. */
    fun tone(delta: Double?, goodWhenPositive: Boolean = true, threshold: Double = 8.0): Color {
        if (delta == null) return chart
        if (kotlin.math.abs(delta) < threshold) return chart
        val isGood = if (delta >= 0) goodWhenPositive else !goodWhenPositive
        return if (isGood) good else bad
    }

    fun debt(state: String): Color = when (state) {
        "none" -> good
        "low" -> chart
        "moderate" -> bad
        "high" -> alert
        else -> chart
    }
}

private val LightColors = ObsColors(
    paper = Color(0xFFFBFAF6),
    ink = Color(0xFF26231E),
    ink2 = Color(0xFF57534B),
    muted = Color(0xFF6E695F),
    link = Color(0xFF2E2B26),
    rule = Color(0xFFE7E3DA),
    chart = Color(0xFF6E695F),
    good = Color(0xFF1BAF7A),
    bad = Color(0xFFEB6834),
    alert = Color(0xFFC4472C),
    deep = Color(0xFF104281),
    light = Color(0xFF6DA7EC),
    rem = Color(0xFF1BAF7A),
    wake = Color(0xFFEDA100),
)

private val DarkColors = ObsColors(
    paper = Color(0xFF131110),
    ink = Color(0xFFEFEBE2),
    ink2 = Color(0xFFCFC9BF),
    muted = Color(0xFFA8A195),
    link = Color(0xFFE3DDD2),
    rule = Color(0xFF2C2925),
    chart = Color(0xFFA8A195),
    good = Color(0xFF2EC48C),
    bad = Color(0xFFE07A4A),
    alert = Color(0xFFE06A4F),
    deep = Color(0xFF5598E7),
    light = Color(0xFF9EC5F4),
    rem = Color(0xFF2EC48C),
    wake = Color(0xFFEDA100),
)

private val RingDarkColors = ObsColors(
    paper = Color(0xFF080B12),
    ink = Color(0xFFF3F6FC),
    ink2 = Color(0xFFBAC4D8),
    muted = Color(0xFF7E8BA3),
    link = Color(0xFF7DB2FF),
    rule = Color(0xFF222C40),
    chart = Color(0xFF60A5FA),
    good = Color(0xFF34D399),
    bad = Color(0xFFF59E0B),
    alert = Color(0xFFF43F5E),
    deep = Color(0xFF4F7DF3),
    light = Color(0xFF82B8FF),
    rem = Color(0xFF2DD4BF),
    wake = Color(0xFFFBBF24),
    surface = Color(0xFF111622),
    surfaceElevated = Color(0xFF161D2C),
    navGlass = Color(0xFF0B101B),
    accentSleep = Color(0xFF6FA8FF),
    accentReadiness = Color(0xFF34D399),
    accentActivity = Color(0xFFFB923C),
    accentStress = Color(0xFFF472B6),
    accentRestorative = Color(0xFFA78BFA),
    accentAction = Color(0xFF4B8BFF),
    heroTop = Color(0xFF0F182D),
    heroBottom = Color(0xFF080B12),
    borderGlow = Color(0xFF2E3D5C),
    borderGlowBottom = Color(0xFF192235),
)

val LocalObsColors = staticCompositionLocalOf { LightColors }
val LocalUiMode = staticCompositionLocalOf { AppUiMode.CLASSIC }

object Obs {
    val colors: ObsColors
        @Composable @ReadOnlyComposable get() = LocalObsColors.current

    val uiMode: AppUiMode
        @Composable @ReadOnlyComposable get() = LocalUiMode.current

    val isRingDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalUiMode.current == AppUiMode.RING_DARK

    // iOS uses New York (system serif) and SF Mono. Android has neither, so we take
    // the platform's closest equivalents rather than shipping lookalike webfonts.
    val serif = FontFamily.Serif
    val mono = FontFamily.Monospace
    val prose = FontFamily.SansSerif

    val cardRadius = 10.dp
    val ringDarkCardRadius = 16.dp
    val cardPadding = 18.dp
}

@Composable
fun OpenOuraTheme(
    uiMode: AppUiMode = AppUiMode.CLASSIC,
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = when {
        uiMode == AppUiMode.RING_DARK -> RingDarkColors
        dark -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(
        LocalObsColors provides palette,
        LocalUiMode provides uiMode,
        content = content,
    )
}

/**
 * Shared card frame: Quiet Ink flat paper in Classic mode, and lifted obsidian surface
 * with 16dp corners and a subtle vertical sheen border in Ring Dark mode.
 */
@Composable
fun Modifier.obsCard(padding: Dp = Obs.cardPadding, radius: Dp = Obs.cardRadius): Modifier {
    val c = Obs.colors
    val isRingDark = Obs.isRingDark
    val effectiveRadius = if (isRingDark && radius == Obs.cardRadius) Obs.ringDarkCardRadius else radius
    val shape = RoundedCornerShape(effectiveRadius)
    return if (isRingDark) {
        this
            .background(c.surface, shape)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(c.borderGlow, c.borderGlowBottom)),
                shape = shape,
            )
            .padding(padding)
    } else {
        this
            .background(c.paper, shape)
            .border(BorderStroke(1.dp, c.rule), shape)
            .padding(padding)
    }
}

/** Compact one-tap chip switching between Classic Quiet Ink and Ring Dark OLED modes. */
@Composable
fun UiModeToggleChip(
    mode: AppUiMode,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isRingDark = mode == AppUiMode.RING_DARK
    val shape = RoundedCornerShape(if (isRingDark) 16.dp else 6.dp)
    val bg = if (isRingDark) colors.surfaceElevated else colors.paper
    val borderColor = if (isRingDark) colors.borderGlow else colors.rule
    val glyphColor = if (isRingDark) colors.wake else Color(0xFF4B8BFF)
    val label = if (isRingDark) "Classic" else "Ring"

    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(1.dp, borderColor), shape)
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Canvas(modifier = Modifier.size(11.dp)) {
            val strokePx = 1.35.dp.toPx()
            val c = Offset(size.width / 2f, size.height / 2f)
            if (isRingDark) {
                // Minimal sun glyph inviting a switch to Classic mode.
                val coreR = size.minDimension * 0.23f
                drawCircle(glyphColor, radius = coreR, center = c, style = Stroke(strokePx))
                val innerR = size.minDimension * 0.36f
                val outerR = size.minDimension * 0.48f
                for (i in 0 until 8) {
                    val angle = i * (PI / 4.0)
                    val dx = cos(angle).toFloat()
                    val dy = sin(angle).toFloat()
                    drawLine(
                        color = glyphColor,
                        start = Offset(c.x + dx * innerR, c.y + dy * innerR),
                        end = Offset(c.x + dx * outerR, c.y + dy * outerR),
                        strokeWidth = 1.05.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            } else {
                // Glowing ring glyph inviting a switch to Ring Dark OLED mode.
                val r = size.minDimension * 0.38f
                drawCircle(glyphColor.copy(alpha = 0.25f), radius = r + strokePx * 0.7f, center = c)
                drawCircle(glyphColor, radius = r, center = c, style = Stroke(strokePx))
            }
        }
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (isRingDark) colors.ink else colors.ink2,
            maxLines = 1,
            softWrap = false,
        )
    }
}
