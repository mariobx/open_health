package md.thomas.openoura.ui.nightspec

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.monotonePath
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val TABULAR = TextStyle(fontFeatureSettings = "tnum")

/**
 * Animated `ContributorProgressBar` honoring the `1..100` valid score invariant and the
 * 5-stop tier linear ramp (`#6FCBFF` -> `#0D1F3B`), `#EEA62F` amber, and `#FC6558` coral.
 */
@Composable
fun ContributorProgressBar(
    contributor: NightSpecContributor,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val validScore = NightSpecScoreTier.sanitizeScore1To100(contributor.score)
    val targetFrac = if (validScore != null) (validScore / 100f).coerceIn(0.01f, 1f) else 0f
    val anim = remember(contributor.id) { Animatable(0f) }

    LaunchedEffect(targetFrac) {
        anim.animateTo(
            targetValue = targetFrac,
            animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
        )
    }

    val valueColor = when (contributor.tier) {
        NightSpecScoreTier.PAY_ATTENTION -> NightSpecPalette.Coral
        NightSpecScoreTier.FAIR -> NightSpecPalette.Amber
        NightSpecScoreTier.CALIBRATING -> NightSpecPalette.GrayLightest
        else -> NightSpecPalette.WarmOffWhite
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = contributor.label,
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = NightSpecPalette.WarmOffWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = contributor.valueText,
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = valueColor,
                style = TABULAR,
                maxLines = 1,
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
        ) {
            val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
            drawRoundRect(
                color = NightSpecPalette.GrayMedium,
                size = size,
                cornerRadius = corner,
            )
            if (validScore != null && anim.value > 0f) {
                val fillW = (size.width * anim.value).coerceAtLeast(size.height)
                when (contributor.tier) {
                    NightSpecScoreTier.PAY_ATTENTION -> drawRoundRect(
                        color = NightSpecPalette.Coral,
                        size = Size(fillW, size.height),
                        cornerRadius = corner,
                    )
                    NightSpecScoreTier.FAIR -> drawRoundRect(
                        color = NightSpecPalette.Amber,
                        size = Size(fillW, size.height),
                        cornerRadius = corner,
                    )
                    else -> drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color(0xFF274D6F), Color(0xFF4683AD), NightSpecPalette.LightBlue),
                            startX = 0f,
                            endX = fillW,
                        ),
                        size = Size(fillW, size.height),
                        cornerRadius = corner,
                    )
                }
            }
        }
    }
}

/**
 * Honest calibration progress arc (`"Calibrating (Day X of 14)"`) rendered whenever a score
 * or baseline does not yet have enough recorded days. Never displays a fabricated score.
 */
@Composable
fun CalibratingArcBadge(
    status: NightSpecCalibrationStatus,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 56.dp,
) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(status.progress01) {
        anim.animateTo(
            targetValue = status.progress01.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        )
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(sizeDp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val strokePx = 4.dp.toPx()
                val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                val inset = strokePx * 0.6f
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                drawArc(
                    color = NightSpecPalette.GrayMedium,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = stroke,
                )
                val sweep = 270f * anim.value.coerceAtLeast(0.04f)
                drawArc(
                    color = NightSpecPalette.LightBlue,
                    startAngle = 135f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = stroke,
                )
            }
            Text(
                text = "${status.haveDays}/${status.needDays}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = NightSpecPalette.CoolOffWhite,
                style = TABULAR,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = status.label,
                fontFamily = Obs.prose,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = NightSpecPalette.CoolOffWhite,
            )
            Text(
                text = "Collecting personal baseline days without fabricating scores.",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = NightSpecPalette.GrayLightest,
            )
        }
    }
}

/**
 * `view_insight_delta_component` / `bg_insights_delta`: solid `#24477B` rounded card (`12.dp` radius)
 * highlighting a contributor's effect on score.
 */
@Composable
fun EffectOnScoreDeltaCard(
    headline: String,
    detail: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(NightSpecPalette.BlueDarkDelta, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = headline,
                fontFamily = Obs.prose,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = NightSpecPalette.CoolOffWhite,
                style = TABULAR,
            )
            Text(
                text = detail,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = NightSpecPalette.WarmOffWhite.copy(alpha = 0.88f),
            )
        }
    }
}

/**
 * `FilledRectangleViewPagerIndicator` + `"Next"` button from `fragment_insights_paged_content`.
 */
@Composable
fun FilledRectanglePagerIndicator(
    pageCount: Int,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(NightSpecPalette.CanvasBlack)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in 0 until pageCount) {
                val active = i == currentPage
                Box(
                    modifier = Modifier
                        .width(if (active) 24.dp else 12.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(
                            if (active) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayMedium
                        )
                        .clickable { onSelectPage(i) },
                )
            }
        }

        Text(
            text = "Next",
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClick = onNext)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            fontFamily = Obs.prose,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = NightSpecPalette.LightBlue,
        )
    }
}

/**
 * `view_insight_chart` (`CombinedChart`): combined bar + line trend chart with `#727778` average line.
 */
@Composable
fun CombinedBarLineChart(
    bars: List<Double>,
    line: List<Double>,
    averageLineValue: Double?,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
) {
    val cleanBars = remember(bars) { bars.filter { it.isFinite() && it >= 0.0 } }
    val cleanLine = remember(line) { line.filter { it.isFinite() } }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(cleanBars.size, cleanLine.size) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = 500, easing = FastOutSlowInEasing))
    }

    if (cleanBars.isEmpty() && cleanLine.isEmpty()) {
        EmptyChartPlaceholder("Sync overnight sleep and HRV to populate this combined chart.", height)
        return
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        val padX = 10.dp.toPx()
        val padY = 12.dp.toPx()
        val plotW = max(1f, size.width - padX * 2f)
        val plotH = max(1f, size.height - padY * 2f)

        // Subtle horizontal guides
        for (f in listOf(0f, 0.5f, 1f)) {
            val y = padY + plotH * f
            drawLine(
                color = NightSpecPalette.GrayMedium.copy(alpha = 0.55f),
                start = Offset(padX, y),
                end = Offset(size.width - padX, y),
                strokeWidth = 0.8.dp.toPx(),
            )
        }

        // 1. Bars (background layer, e.g. sleep hours)
        if (cleanBars.isNotEmpty()) {
            val maxBar = max(cleanBars.max(), 1.0) * 1.15
            val count = cleanBars.size
            val slotW = plotW / count.toFloat()
            val barW = (slotW * 0.54f).coerceAtLeast(3.dp.toPx())
            val cr = CornerRadius(3.dp.toPx(), 3.dp.toPx())

            cleanBars.forEachIndexed { idx, v ->
                val frac = ((v / maxBar).coerceIn(0.0, 1.0) * progress.value).toFloat()
                val bh = plotH * frac
                val left = padX + idx * slotW + (slotW - barW) * 0.5f
                drawRoundRect(
                    color = NightSpecPalette.BlueDarkDelta.copy(alpha = 0.82f),
                    topLeft = Offset(left, padY + plotH - bh),
                    size = Size(barW, bh),
                    cornerRadius = cr,
                )
            }
        }

        // 2. Average dashed line (#727778) + Primary line series
        if (cleanLine.isNotEmpty()) {
            val minL = cleanLine.min()
            val maxL = cleanLine.max()
            val span = max(maxL - minL, 1.0)
            val lo = minL - span * 0.15
            val hi = maxL + span * 0.15
            val dSpan = max(hi - lo, 1e-6)

            fun yFor(v: Double): Float {
                val norm = ((v - lo) / dSpan).coerceIn(0.0, 1.0)
                return padY + plotH * (1f - norm.toFloat())
            }

            if (averageLineValue != null && averageLineValue.isFinite()) {
                val avgY = yFor(averageLineValue)
                drawLine(
                    color = NightSpecPalette.ChartAverageLine,
                    start = Offset(padX, avgY),
                    end = Offset(size.width - padX, avgY),
                    strokeWidth = 1.3.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 6f)),
                )
            }

            val pts = cleanLine.mapIndexed { idx, v ->
                val x = if (cleanLine.size == 1) padX + plotW * 0.5f
                else padX + plotW * (idx.toFloat() / (cleanLine.size - 1).toFloat())
                Offset(x, yFor(v))
            }
            clipRect(right = padX + plotW * progress.value + 6.dp.toPx()) {
                if (pts.size == 1) {
                    drawCircle(NightSpecPalette.LightBlue, radius = 4.dp.toPx(), center = pts[0])
                } else {
                    val path = monotonePath(pts)
                    drawPath(
                        path = path,
                        color = NightSpecPalette.LightBlue,
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    for (pt in pts) {
                        drawCircle(NightSpecPalette.LightBlue, radius = 2.4.dp.toPx(), center = pt)
                    }
                }
            }
        }
    }
}

/**
 * `SleepHypnogramHeader` + `SleepDetailChart` (170dp) + `SleepStageDurationChart` +
 * `NightlyMovementsChartBars` (`#30302E`, `#4A4A4A`, `#AEAEAE`, `#F1F1F1`).
 */
@Composable
fun SleepHypnogramHeader(
    sleep: NightSpecSleepModel,
    modifier: Modifier = Modifier,
) {
    val asleepLabel = sleep.asleepMin?.div(60.0)?.let(::formatHoursHm) ?: "No sleep"
    val totalBedLabel = sleep.inBedHours?.let(::formatHoursHm) ?: "n/a"

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Time asleep",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = NightSpecPalette.GrayLightest,
            )
            Text(
                text = asleepLabel,
                fontFamily = Obs.mono,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = NightSpecPalette.WarmOffWhite,
                style = TABULAR,
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "Total duration $totalBedLabel",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = NightSpecPalette.GrayLightest,
                style = TABULAR,
            )
            val span = if (sleep.startHm != null && sleep.endHm != null) {
                "${sleep.startHm} to ${sleep.endHm}"
            } else {
                sleep.efficiencyPct?.let { "${it.roundToInt()}% efficiency" } ?: ""
            }
            if (span.isNotEmpty()) {
                Text(
                    text = span,
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = NightSpecPalette.LightBlue,
                    style = TABULAR,
                )
            }
        }
    }
}

@Composable
fun SleepDetailChart(
    stages: List<Int>,
    startHm: String?,
    endHm: String?,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
) {
    if (stages.isEmpty()) {
        EmptyChartPlaceholder("Sleep stages require full on-device SleepNet staging or synced stage epochs.", height)
        return
    }

    val stageLabels = listOf("Awake", "REM", "Light", "Deep")
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(height),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .height(height)
                    .padding(end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                for (label in stageLabels) {
                    Text(
                        text = label,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = NightSpecPalette.GrayLightest,
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(height),
            ) {
                val padY = 12.dp.toPx()
                val usableH = max(1f, size.height - padY * 2f)
                val rowStep = usableH / 3f

                // 4 horizontal lane guides: 0=Awake(4), 1=REM(3), 2=Light(2), 3=Deep(1)
                for (lane in 0..3) {
                    val y = padY + lane * rowStep
                    drawLine(
                        color = NightSpecPalette.GrayMedium.copy(alpha = 0.5f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 0.75.dp.toPx(),
                    )
                }

                fun laneY(stage: Int): Float = when (stage) {
                    4 -> padY
                    3 -> padY + rowStep
                    2 -> padY + rowStep * 2f
                    else -> padY + rowStep * 3f
                }

                fun stageColor(stage: Int): Color = when (stage) {
                    4 -> NightSpecPalette.CoolOffWhite
                    3 -> NightSpecPalette.LightBlue
                    2 -> NightSpecPalette.BlueMediumBedtime
                    else -> NightSpecPalette.BlueDarkDelta
                }

                val segW = size.width / stages.size.toFloat()
                val barThick = 12.dp.toPx()
                val cr = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                var prevY: Float? = null
                stages.forEachIndexed { idx, code ->
                    val x = idx * segW
                    val y = laneY(code)
                    if (prevY != null && abs(prevY!! - y) > 1f) {
                        drawLine(
                            color = NightSpecPalette.GrayLight.copy(alpha = 0.45f),
                            start = Offset(x, prevY!!),
                            end = Offset(x, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    drawRoundRect(
                        color = stageColor(code),
                        topLeft = Offset(x, y - barThick * 0.5f),
                        size = Size(max(segW + 0.8f, 2f), barThick),
                        cornerRadius = cr,
                    )
                    prevY = y
                }
            }
        }

        if (startHm != null || endHm != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(startHm ?: "", fontFamily = Obs.mono, fontSize = 10.sp, color = NightSpecPalette.GrayLightest, style = TABULAR)
                Text(endHm ?: "", fontFamily = Obs.mono, fontSize = 10.sp, color = NightSpecPalette.GrayLightest, style = TABULAR)
            }
        }
    }
}

@Composable
fun SleepStageDurationChart(
    sleep: NightSpecSleepModel,
    modifier: Modifier = Modifier,
) {
    val rows = listOf(
        Triple("Awake", sleep.wakeMin, sleep.wakePct to NightSpecPalette.CoolOffWhite),
        Triple("REM", sleep.remMin, sleep.remPct to NightSpecPalette.LightBlue),
        Triple("Light", sleep.lightMin, sleep.lightPct to NightSpecPalette.BlueMediumBedtime),
        Triple("Deep", sleep.deepMin, sleep.deepPct to NightSpecPalette.BlueDarkDelta),
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        for ((name, mins, pair) in rows) {
            val (pct, color) = pair
            val frac = ((pct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
            val durStr = mins?.let { formatHoursHm(it / 60.0) } ?: "n/a"
            val pctStr = pct?.let { "${it.roundToInt()}%" } ?: ""

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = name,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = NightSpecPalette.WarmOffWhite,
                    modifier = Modifier.width(46.dp),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(NightSpecPalette.GrayMedium),
                ) {
                    if (frac > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac.coerceAtLeast(0.03f))
                                .height(8.dp)
                                .background(color),
                        )
                    }
                }
                Text(
                    text = if (pctStr.isNotEmpty()) "$durStr · $pctStr" else durStr,
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = NightSpecPalette.GrayLightest,
                    style = TABULAR,
                    modifier = Modifier.width(92.dp),
                )
            }
        }
    }
}

/**
 * `NightlyMovementsChartBars` using the exact monochrome ramp from `UI-VISUAL-SPEC-neutral.md`:
 * `#30302E` (motionless), `#4A4A4A` (restless), `#AEAEAE` (tossing), `#F1F1F1` (active).
 */
@Composable
fun NightlyMovementsChartBars(
    bars: List<NightSpecMovementLevel>,
    modifier: Modifier = Modifier,
) {
    if (bars.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "Nightly movement",
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = NightSpecPalette.GrayLightest,
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp),
        ) {
            val slotW = size.width / bars.size.toFloat()
            val barW = max(1.5f, slotW * 0.68f)
            val baseY = size.height

            // Motionless baseline line (#30302E)
            drawLine(
                color = NightSpecPalette.MovementMotionless,
                start = Offset(0f, baseY - 2.dp.toPx()),
                end = Offset(size.width, baseY - 2.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
            )

            bars.forEachIndexed { i, lvl ->
                val (hFrac, col) = when (lvl) {
                    NightSpecMovementLevel.MOTIONLESS -> 0.14f to NightSpecPalette.MovementMotionless
                    NightSpecMovementLevel.RESTLESS -> 0.42f to NightSpecPalette.MovementRestless
                    NightSpecMovementLevel.TOSSING -> 0.72f to NightSpecPalette.MovementTossing
                    NightSpecMovementLevel.ACTIVE -> 1.00f to NightSpecPalette.MovementActive
                }
                val bh = size.height * hFrac
                drawRect(
                    color = col,
                    topLeft = Offset(i * slotW, baseY - bh),
                    size = Size(barW, bh),
                )
            }
        }
    }
}

/**
 * `view_insight_night_time_heart_rate`: overnight resting HR curve with `#727778` average line.
 */
@Composable
fun NighttimeHeartRateChart(
    hrSeries: List<Double>,
    averageBpm: Double?,
    lowestBpm: Double?,
    modifier: Modifier = Modifier,
    height: Dp = 180.dp,
) {
    val clean = remember(hrSeries) { hrSeries.filter { it.isFinite() && it in 25.0..200.0 } }
    if (clean.size < 2) {
        EmptyChartPlaceholder("Wear your ring overnight to plot your sleeping heart rate curve.", height)
        return
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        val padX = 10.dp.toPx()
        val padY = 14.dp.toPx()
        val plotW = max(1f, size.width - padX * 2f)
        val plotH = max(1f, size.height - padY * 2f)

        val lo = clean.min() - 3.0
        val hi = clean.max() + 3.0
        val span = max(hi - lo, 1.0)
        fun yFor(v: Double): Float = padY + plotH * (1f - ((v - lo) / span).coerceIn(0.0, 1.0).toFloat())

        for (f in listOf(0f, 0.5f, 1f)) {
            drawLine(
                color = NightSpecPalette.GrayMedium.copy(alpha = 0.5f),
                start = Offset(padX, padY + plotH * f),
                end = Offset(size.width - padX, padY + plotH * f),
                strokeWidth = 0.75.dp.toPx(),
            )
        }

        if (averageBpm != null && averageBpm.isFinite()) {
            val avgY = yFor(averageBpm)
            drawLine(
                color = NightSpecPalette.ChartAverageLine,
                start = Offset(padX, avgY),
                end = Offset(size.width - padX, avgY),
                strokeWidth = 1.25.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
            )
        }

        val pts = clean.mapIndexed { idx, v ->
            Offset(padX + plotW * (idx.toFloat() / (clean.size - 1).toFloat()), yFor(v))
        }
        val path = monotonePath(pts)
        val area = Path().apply {
            addPath(path)
            lineTo(pts.last().x, padY + plotH)
            lineTo(pts.first().x, padY + plotH)
            close()
        }
        drawPath(
            path = area,
            brush = Brush.verticalGradient(
                colors = listOf(NightSpecPalette.LightBlue.copy(alpha = 0.24f), Color.Transparent),
                startY = padY,
                endY = padY + plotH,
            ),
        )
        drawPath(
            path = path,
            color = NightSpecPalette.LightBlue,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val minIdx = clean.indices.minByOrNull { clean[it] } ?: 0
        val minPt = pts[minIdx]
        drawCircle(NightSpecPalette.Cyan.copy(alpha = 0.30f), radius = 8.dp.toPx(), center = minPt)
        drawCircle(NightSpecPalette.Cyan, radius = 3.8.dp.toPx(), center = minPt)
    }
}

/**
 * `ActivityIntensityPhasesChart` (`170.dp`): 96-bucket daily movement intensity profile.
 */
@Composable
fun ActivityIntensityPhasesChart(
    buckets96: List<Double>,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
) {
    if (buckets96.isEmpty()) {
        EmptyChartPlaceholder("No 96-slot accelerometer intensity profile recorded for this day.", height)
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height),
        ) {
            val padY = 10.dp.toPx()
            val plotH = max(1f, size.height - padY * 2f)
            val peak = max(buckets96.maxOrNull() ?: 1.0, 5.5)
            val slotW = size.width / buckets96.size.toFloat()
            val barW = max(1.2f, slotW * 0.72f)

            for (f in listOf(0.25f, 0.5f, 0.75f, 1f)) {
                val y = padY + plotH * f
                drawLine(
                    color = NightSpecPalette.GrayMedium.copy(alpha = 0.45f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.7.dp.toPx(),
                )
            }

            buckets96.forEachIndexed { idx, met ->
                val v = if (met.isFinite() && met >= 0.0) met else 0.0
                val frac = (v / peak).coerceIn(0.04, 1.0).toFloat()
                val bh = plotH * frac
                val col = when {
                    v >= 5.0 -> NightSpecPalette.Cyan
                    v >= 2.0 -> NightSpecPalette.LightBlue
                    v >= 0.5 -> NightSpecPalette.BlueMediumBedtime
                    else -> NightSpecPalette.GrayMedium
                }
                drawRect(
                    color = col,
                    topLeft = Offset(idx * slotW, padY + plotH - bh),
                    size = Size(barW, bh),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (t in listOf("00:00", "06:00", "12:00", "18:00", "24:00")) {
                Text(t, fontFamily = Obs.mono, fontSize = 10.sp, color = NightSpecPalette.GrayLightest, style = TABULAR)
            }
        }
    }
}

/**
 * Interactive Daytime Heart Rate & Restorative Time stick chart using `#2E5C90` gridlines,
 * `#556FCBFF` range sticks, `#F6ECE7` median markers, and `#0EE8EB` / `#6FCBFF` restorative highlights.
 */
@Composable
fun DaytimeHrStickChart(
    model: NightSpecDaytimeHrModel,
    modifier: Modifier = Modifier,
    height: Dp = 185.dp,
) {
    val sticks = model.sticks
    if (sticks.isEmpty()) {
        EmptyChartPlaceholder("Wear your ring throughout the day to populate daytime heart rate and Restorative Time.", height)
        return
    }

    var scrubIdx by remember(sticks) { mutableStateOf<Int?>(null) }
    val latestOnScrub by rememberUpdatedState<(Int?) -> Unit> { scrubIdx = it }
    val activeStick = scrubIdx?.let { sticks.getOrNull(it) } ?: sticks.last()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(NightSpecPalette.GrayDarkest)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val zoneTag = when {
                activeStick.isRestorative -> "Restorative"
                activeStick.isActive -> "Activity"
                activeStick.isSleeping -> "Sleep"
                else -> "Daytime"
            }
            Text(
                text = "${activeStick.clockLabel} · ${activeStick.medianBpm.roundToInt()} bpm (${activeStick.minBpm.roundToInt()} to ${activeStick.maxBpm.roundToInt()})",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = NightSpecPalette.WarmOffWhite,
                style = TABULAR,
            )
            Text(
                text = zoneTag,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (activeStick.isRestorative) NightSpecPalette.Cyan else NightSpecPalette.LightBlue,
            )
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .pointerInput(sticks) {
                    fun idxAt(x: Float): Int {
                        val frac = (x / max(1f, size.width.toFloat())).coerceIn(0f, 1f)
                        return (frac * (sticks.size - 1)).roundToInt().coerceIn(0, sticks.lastIndex)
                    }
                    detectTapGestures { pos ->
                        val next = idxAt(pos.x)
                        latestOnScrub(if (scrubIdx == next) null else next)
                    }
                }
                .pointerInput(sticks) {
                    fun idxAt(x: Float): Int {
                        val frac = (x / max(1f, size.width.toFloat())).coerceIn(0f, 1f)
                        return (frac * (sticks.size - 1)).roundToInt().coerceIn(0, sticks.lastIndex)
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { pos -> latestOnScrub(idxAt(pos.x)) },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            latestOnScrub(idxAt(change.position.x))
                        },
                    )
                },
        ) {
            val padY = 10.dp.toPx()
            val plotH = max(1f, size.height - padY * 2f)
            val lo = (sticks.minOf { it.minBpm } - 6.0).coerceAtLeast(30.0)
            val hi = (sticks.maxOf { it.maxBpm } + 6.0).coerceAtMost(220.0)
            val span = max(hi - lo, 10.0)
            fun yFor(bpm: Double): Float = padY + plotH * (1f - ((bpm - lo) / span).coerceIn(0.0, 1.0).toFloat())

            // `#2E5C90` daytime_hr_details_segment_grid horizontal & 6-hour vertical segments
            for (f in listOf(0f, 0.33f, 0.66f, 1f)) {
                val y = padY + plotH * f
                drawLine(
                    color = NightSpecPalette.DaytimeHrGrid.copy(alpha = 0.55f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.8.dp.toPx(),
                )
            }
            for (vf in listOf(0.25f, 0.5f, 0.75f)) {
                val x = size.width * vf
                drawLine(
                    color = NightSpecPalette.DaytimeHrGrid.copy(alpha = 0.40f),
                    start = Offset(x, padY),
                    end = Offset(x, padY + plotH),
                    strokeWidth = 0.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)),
                )
            }

            val stickW = (size.width / max(24, sticks.size).toFloat() * 0.58f).coerceIn(2.5.dp.toPx(), 8.dp.toPx())
            sticks.forEachIndexed { idx, s ->
                val x = if (sticks.size == 1) size.width * 0.5f
                else (s.hourFraction / 24.0).toFloat().coerceIn(0.02f, 0.98f) * size.width
                val yTop = yFor(s.maxBpm)
                val yBot = yFor(s.minBpm)
                val yMed = yFor(s.medianBpm)

                val stickColor = when {
                    s.isRestorative -> NightSpecPalette.Cyan.copy(alpha = 0.75f)
                    else -> NightSpecPalette.DaytimeHrStickBase
                }
                drawLine(
                    color = stickColor,
                    start = Offset(x, yTop),
                    end = Offset(x, max(yTop + 2.dp.toPx(), yBot)),
                    strokeWidth = stickW,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = if (s.isRestorative) NightSpecPalette.Cyan else NightSpecPalette.WarmOffWhite,
                    radius = 2.2.dp.toPx(),
                    center = Offset(x, yMed),
                )

                if (scrubIdx == idx) {
                    drawLine(
                        color = NightSpecPalette.CoolOffWhite.copy(alpha = 0.7f),
                        start = Offset(x, padY),
                        end = Offset(x, padY + plotH),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawCircle(NightSpecPalette.LightBlue, radius = 4.5.dp.toPx(), center = Offset(x, yMed))
                }
            }
        }
    }
}

/**
 * 7-stop temperature deviation ramp (`#175EC9` -> `#EA4B4B`).
 */
@Composable
fun TemperatureRampBar(
    position01: Float,
    modifier: Modifier = Modifier,
) {
    val anim = remember { Animatable(0.5f) }
    LaunchedEffect(position01) {
        anim.animateTo(
            targetValue = position01.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp),
        ) {
            val barH = 7.dp.toPx()
            val barTop = (size.height - barH) * 0.5f
            val corner = CornerRadius(barH * 0.5f, barH * 0.5f)
            drawRoundRect(
                brush = Brush.horizontalGradient(NightSpecPalette.TemperatureRampColors),
                topLeft = Offset(0f, barTop),
                size = Size(size.width, barH),
                cornerRadius = corner,
            )
            // Center 0.0 baseline tick
            drawLine(
                color = NightSpecPalette.CanvasBlack.copy(alpha = 0.65f),
                start = Offset(size.width * 0.5f, barTop),
                end = Offset(size.width * 0.5f, barTop + barH),
                strokeWidth = 1.5.dp.toPx(),
            )
            val markerX = (size.width * anim.value).coerceIn(6.dp.toPx(), size.width - 6.dp.toPx())
            val center = Offset(markerX, size.height * 0.5f)
            drawCircle(NightSpecPalette.CanvasBlack, radius = 6.5.dp.toPx(), center = center)
            drawCircle(NightSpecPalette.CoolOffWhite, radius = 4.8.dp.toPx(), center = center)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("-1.8°F", fontFamily = Obs.mono, fontSize = 10.sp, color = NightSpecPalette.GrayLightest, style = TABULAR)
            Text("Baseline 0.0°F", fontFamily = Obs.mono, fontSize = 10.sp, color = NightSpecPalette.GrayLightest, style = TABULAR)
            Text("+1.8°F", fontFamily = Obs.mono, fontSize = 10.sp, color = NightSpecPalette.GrayLightest, style = TABULAR)
        }
    }
}

/**
 * `BedtimeClockView`: 24-hour circular clock highlighting the `#448DC2` ideal bedtime window
 * and typical overnight sleep span up to wake time.
 */
@Composable
fun BedtimeClockView(
    idealStartHour24: Double,
    idealEndHour24: Double,
    medianWakeHour24: Double,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 152.dp,
) {
    Box(
        modifier = modifier.size(sizeDp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val c = Offset(size.width * 0.5f, size.height * 0.5f)
            val strokePx = 10.dp.toPx()
            val radius = size.minDimension * 0.5f - strokePx
            val arcRectTopLeft = Offset(c.x - radius, c.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)

            drawCircle(
                color = NightSpecPalette.GrayMedium,
                radius = radius,
                center = c,
                style = Stroke(width = strokePx),
            )

            fun hourToAngle(h: Double): Float = (((h % 24.0) / 24.0) * 360.0 - 90.0).toFloat()
            fun sweepHours(fromH: Double, toH: Double): Float {
                var diff = (toH - fromH) % 24.0
                if (diff <= 0.0) diff += 24.0
                return ((diff / 24.0) * 360.0).toFloat()
            }

            // Typical sleep span arc
            drawArc(
                color = NightSpecPalette.BlueDarkDelta,
                startAngle = hourToAngle(idealEndHour24),
                sweepAngle = sweepHours(idealEndHour24, medianWakeHour24),
                useCenter = false,
                topLeft = arcRectTopLeft,
                size = arcSize,
                style = Stroke(width = strokePx * 0.72f, cap = StrokeCap.Round),
            )

            // Ideal bedtime window arc (#448DC2)
            drawArc(
                color = NightSpecPalette.BlueMediumBedtime,
                startAngle = hourToAngle(idealStartHour24),
                sweepAngle = max(14f, sweepHours(idealStartHour24, idealEndHour24)),
                useCenter = false,
                topLeft = arcRectTopLeft,
                size = arcSize,
                style = Stroke(width = strokePx * 1.15f, cap = StrokeCap.Round),
            )

            // 24h ticks (00, 06, 12, 18)
            for (q in 0 until 4) {
                val rad = (q * 90.0 - 90.0) * PI / 180.0
                val rIn = radius - strokePx * 1.1f
                val rOut = radius - strokePx * 0.7f
                drawLine(
                    color = NightSpecPalette.GrayLightest,
                    start = Offset(c.x + (cos(rad) * rIn).toFloat(), c.y + (sin(rad) * rIn).toFloat()),
                    end = Offset(c.x + (cos(rad) * rOut).toFloat(), c.y + (sin(rad) * rOut).toFloat()),
                    strokeWidth = 1.4.dp.toPx(),
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "Ideal window",
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = NightSpecPalette.GrayLightest,
            )
            Text(
                text = "${formatHourHm(idealStartHour24)}-${formatHourHm(idealEndHour24)}",
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = NightSpecPalette.WarmOffWhite,
                style = TABULAR,
            )
        }
    }
}

/**
 * `view_insights_bedtime_adherence` (`BedtimeAdherenceView`): 250dp adherence chart with
 * `#448DC2` (`24x8dp` swatch) `"Ideal bedtime window"`, `"Hit"`, and `"Miss"` legend.
 */
@Composable
fun BedtimeAdherenceView(
    nights: List<NightSpecBedtimeNight>,
    idealStartHour24: Double,
    idealEndHour24: Double,
    modifier: Modifier = Modifier,
    height: Dp = 210.dp,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (nights.isEmpty()) {
            EmptyChartPlaceholder("Record at least 1 main sleep night (>= 3 h) to plot bedtime adherence.", height)
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height),
            ) {
                val padX = 12.dp.toPx()
                val padY = 12.dp.toPx()
                val plotW = max(1f, size.width - padX * 2f)
                val plotH = max(1f, size.height - padY * 2f)

                // Y-axis maps 19:00 (19.0) at top to 03:00 (27.0) at bottom for onset comparison
                val minUnwrapped = 19.0
                val maxUnwrapped = 27.5
                fun unwrapOnset(h: Double): Double = if (h < 12.0) h + 24.0 else h
                fun yForHour(h: Double): Float {
                    val u = unwrapOnset(h).coerceIn(minUnwrapped, maxUnwrapped)
                    val frac = ((u - minUnwrapped) / (maxUnwrapped - minUnwrapped)).toFloat()
                    return padY + plotH * frac
                }

                val bandTop = yForHour(idealStartHour24)
                val bandBot = yForHour(idealEndHour24)
                val topY = min(bandTop, bandBot)
                val bandH = max(8.dp.toPx(), abs(bandBot - bandTop))

                // Ideal bedtime window horizontal band (#448DC2)
                drawRect(
                    color = NightSpecPalette.BlueMediumBedtime.copy(alpha = 0.28f),
                    topLeft = Offset(padX, topY),
                    size = Size(plotW, bandH),
                )
                drawLine(
                    color = NightSpecPalette.BlueMediumBedtime,
                    start = Offset(padX, topY),
                    end = Offset(padX + plotW, topY),
                    strokeWidth = 1.1.dp.toPx(),
                )
                drawLine(
                    color = NightSpecPalette.BlueMediumBedtime,
                    start = Offset(padX, topY + bandH),
                    end = Offset(padX + plotW, topY + bandH),
                    strokeWidth = 1.1.dp.toPx(),
                )

                val slotW = plotW / nights.size.toFloat()
                nights.forEachIndexed { idx, night ->
                    val cx = padX + idx * slotW + slotW * 0.5f
                    val cy = yForHour(night.onsetHour24)
                    val markerColor = if (night.hitIdealWindow) {
                        NightSpecPalette.LightBlue
                    } else {
                        NightSpecPalette.Amber
                    }

                    drawLine(
                        color = markerColor.copy(alpha = 0.45f),
                        start = Offset(cx, cy),
                        end = Offset(cx, padY + plotH),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    if (night.hitIdealWindow) {
                        drawCircle(markerColor, radius = 4.5.dp.toPx(), center = Offset(cx, cy))
                    } else {
                        drawCircle(
                            color = markerColor,
                            radius = 4.5.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.8.dp.toPx()),
                        )
                    }
                }
            }
        }

        // Exact spec legend from `view_insights_bedtime_adherence`
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(NightSpecPalette.BlueMediumBedtime),
                )
                Text(
                    text = "Ideal bedtime window",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = NightSpecPalette.GrayLightest,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(NightSpecPalette.LightBlue, CircleShape),
                )
                Text(
                    text = "Hit",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = NightSpecPalette.GrayLightest,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .border(BorderStroke(1.6.dp, NightSpecPalette.Amber), CircleShape),
                )
                Text(
                    text = "Miss",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = NightSpecPalette.GrayLightest,
                )
            }
        }
    }
}

@Composable
internal fun EmptyChartPlaceholder(
    message: String,
    height: Dp,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(10.dp))
            .background(NightSpecPalette.GrayDarkest)
            .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), RoundedCornerShape(10.dp))
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = NightSpecPalette.GrayLightest,
        )
    }
}
