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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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

// Quiet Ink (Classic): warm paper, serif titles, sans UI, mono numbers.
// Night Spec: pure #000000 monochrome shell, #19191C primary cards, #F6ECE7 warm off-white
// text, #9FA7B8 muted labels, and #6FCBFF light-blue physiological accents.

@Immutable
data class ObsColors(
    val paper: Color,
    val ink: Color,
    val ink2: Color,
    val muted: Color,
    val link: Color,
    val rule: Color,
    val chart: Color,
    val good: Color,
    val bad: Color,
    val alert: Color,
    val deep: Color,
    val light: Color,
    val rem: Color,
    val wake: Color,
    // Night Spec surface and accent extensions (defaulted for Classic compatibility).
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

private val NightSpecObsColors = ObsColors(
    paper = Color(0xFF000000),
    ink = Color(0xFFF6ECE7),
    ink2 = Color(0xFFF2F3F5),
    muted = Color(0xFF9FA7B8),
    link = Color(0xFF6FCBFF),
    rule = Color(0xFF32353B),
    chart = Color(0xFF6FCBFF),
    good = Color(0xFF6FCBFF),
    bad = Color(0xFFEEA62F),
    alert = Color(0xFFFC6558),
    deep = Color(0xFF24477B),
    light = Color(0xFF448DC2),
    rem = Color(0xFF6FCBFF),
    wake = Color(0xFFF2F3F5),
    surface = Color(0xFF19191C),
    surfaceElevated = Color(0xFF222428),
    navGlass = Color(0xFF000000),
    accentSleep = Color(0xFF448DC2),
    accentReadiness = Color(0xFF6FCBFF),
    accentActivity = Color(0xFF0EE8EB),
    accentStress = Color(0xFFEEA62F),
    accentRestorative = Color(0xFF6FCBFF),
    accentAction = Color(0xFF6FCBFF),
    heroTop = Color(0xFF151619),
    heroBottom = Color(0xFF000000),
    borderGlow = Color(0xFF32353B),
    borderGlowBottom = Color(0xFF222428),
)

val LocalObsColors = staticCompositionLocalOf { LightColors }
val LocalUiMode = staticCompositionLocalOf { AppUiMode.CLASSIC }

object Obs {
    val colors: ObsColors
        @Composable @ReadOnlyComposable get() = LocalObsColors.current

    val uiMode: AppUiMode
        @Composable @ReadOnlyComposable get() = LocalUiMode.current

    val isNightSpec: Boolean
        @Composable @ReadOnlyComposable get() = LocalUiMode.current == AppUiMode.NIGHT_SPEC

    val serif = FontFamily.Serif
    val mono = FontFamily.Monospace
    val prose = FontFamily.SansSerif

    val cardRadius = 10.dp
    val nightSpecCardRadius = 12.dp
    val cardPadding = 18.dp
}

@Composable
fun OpenOuraTheme(
    uiMode: AppUiMode = AppUiMode.CLASSIC,
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = when {
        uiMode == AppUiMode.NIGHT_SPEC -> NightSpecObsColors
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
 * Shared card frame: Quiet Ink flat paper in Classic mode, and #19191C primary surface
 * with 12dp corners and a #32353B hairline border in Night Spec mode.
 */
@Composable
fun Modifier.obsCard(padding: Dp = Obs.cardPadding, radius: Dp = Obs.cardRadius): Modifier {
    val c = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val effectiveRadius = if (isNightSpec && radius == Obs.cardRadius) Obs.nightSpecCardRadius else radius
    val shape = RoundedCornerShape(effectiveRadius)
    return if (isNightSpec) {
        this
            .background(c.surface, shape)
            .border(BorderStroke(1.dp, c.rule), shape)
            .padding(padding)
    } else {
        this
            .background(c.paper, shape)
            .border(BorderStroke(1.dp, c.rule), shape)
            .padding(padding)
    }
}

/** Compact one-tap chip switching between Classic Quiet Ink and Night Spec modes. */
@Composable
fun UiModeToggleChip(
    mode: AppUiMode,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isNightSpec = mode == AppUiMode.NIGHT_SPEC
    val shape = RoundedCornerShape(if (isNightSpec) 12.dp else 6.dp)
    val bg = if (isNightSpec) colors.surfaceElevated else colors.paper
    val borderColor = if (isNightSpec) colors.rule else colors.rule
    val glyphColor = if (isNightSpec) Color(0xFFF6ECE7) else Color(0xFF24477B)
    val label = if (isNightSpec) "Classic" else "Night"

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
            if (isNightSpec) {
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
                val r = size.minDimension * 0.40f
                val crescent = Path().apply {
                    arcTo(
                        rect = Rect(c.x - r, c.y - r, c.x + r, c.y + r),
                        startAngleDegrees = 285f,
                        sweepAngleDegrees = -230f,
                        forceMoveTo = true,
                    )
                    cubicTo(
                        size.width * 0.44f, size.height * 0.62f,
                        size.width * 0.40f, size.height * 0.38f,
                        size.width * 0.60f, size.height * 0.13f,
                    )
                    close()
                }
                drawPath(
                    path = crescent,
                    color = glyphColor,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (isNightSpec) colors.ink else colors.ink2,
            maxLines = 1,
            softWrap = false,
        )
    }
}
