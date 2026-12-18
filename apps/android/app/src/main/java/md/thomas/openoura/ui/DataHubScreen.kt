package md.thomas.openoura.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Summary
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The left "Data" tab: a 2-column square-tile hub with one tile per [DataDomain] (each card
 * lives in exactly one domain) plus Trends, DNA Lab and All Days, in the Quiet Ink idiom.
 */
@Composable
fun DataHubScreen(
    s: Summary?,
    livePulse: Core.LivePulse,
    dnaMatchedCount: Int?,
    onOpenDomain: (DataDomain) -> Unit,
    onOpenTrends: () -> Unit,
    onOpenDna: () -> Unit,
    onOpenAllDays: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val validBpm = (livePulse.latestBpm ?: s?.vitals?.hr?.latest)?.takeIf { it.isFinite() }
    val hasLiveBpm = validBpm != null
    val heartBadge = when {
        validBpm != null -> "${validBpm.roundToInt()} BPM"
        livePulse.beatsToday > 0 -> formatBeatsBadge(livePulse.beatsToday)
        else -> "HR · HRV"
    }
    val nightsCount = s?.nights?.size ?: 0
    val validDebt = s?.sleepDebt?.takeIf { it.valid }
    val sleepBadge = validDebt?.let { "${fmtMinutes(it.debtMin)} DEBT" }
        ?: if (nightsCount > 0) "$nightsCount NIGHTS" else "NO NIGHTS YET"
    val todaySteps = s?.activityDaily?.entries?.maxByOrNull { it.key }?.value?.steps
    val activityBadge = todaySteps?.takeIf { it.isFinite() }?.let { "${it.roundToInt()} STEPS" } ?: "STEPS · MI"
    val hrvLatest = s?.vitals?.hrv?.latest?.takeIf { it.isFinite() && it > 0 }
    val recoveryBadge = hrvLatest?.let { "HRV ${it.roundToInt()} MS" } ?: "BASELINES"
    val battery = s?.device?.batteryPct
    val ringBadge = battery?.let { "$it% BATTERY" } ?: "DEVICE"
    val dnaBadge = dnaMatchedCount?.let { "$it TRAITS" } ?: "595K SNPS"

    fun domainTile(domain: DataDomain, badge: String, glyph: DataTileGlyph, live: Boolean = false) = DataHubTileSpec(
        title = domain.title,
        badge = badge,
        description = domain.description,
        glyph = glyph,
        accentColor = colors.ink,
        badgeColor = if (live) colors.good else colors.muted,
        showLiveDot = live,
        onClick = { onOpenDomain(domain) },
    )

    val tiles = listOf(
        domainTile(DataDomain.HEART, heartBadge, DataTileGlyph.HEART, live = hasLiveBpm),
        domainTile(DataDomain.SLEEP, sleepBadge, DataTileGlyph.SLEEP_DEBT),
        domainTile(DataDomain.ACTIVITY, activityBadge, DataTileGlyph.ACTIVITY),
        domainTile(DataDomain.RECOVERY, recoveryBadge, DataTileGlyph.RECOVERY),
        domainTile(DataDomain.BODY, "TEMP · SPO2", DataTileGlyph.BODY),
        domainTile(DataDomain.RHYTHM, "24H · WEEK", DataTileGlyph.AGGREGATIONS),
        domainTile(DataDomain.LINKS, "CORRELATIONS", DataTileGlyph.LINKS),
        DataHubTileSpec(
            title = "Trends",
            badge = "9 METRICS",
            description = "Track any metric from 7 days to all time against your personal baseline.",
            glyph = DataTileGlyph.TRENDS,
            accentColor = colors.ink,
            badgeColor = colors.muted,
            onClick = onOpenTrends,
        ),
        DataHubTileSpec(
            title = "DNA Lab",
            badge = dnaBadge,
            description = "Genetic traits, APOE and MTHFR, polygenic scores, and rsID lookup.",
            glyph = DataTileGlyph.DNA_LAB,
            accentColor = colors.ink,
            badgeColor = if (dnaMatchedCount != null && dnaMatchedCount > 0) colors.ink2 else colors.muted,
            onClick = onOpenDna,
        ),
        DataHubTileSpec(
            title = "All Days",
            badge = "${s?.days?.size ?: 0} DAYS",
            description = "Every recorded day's sleep and activity report.",
            glyph = DataTileGlyph.ALL_DAYS,
            accentColor = colors.ink,
            badgeColor = colors.muted,
            onClick = onOpenAllDays,
        ),
        domainTile(DataDomain.RING, ringBadge, DataTileGlyph.RING),
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.paper),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Data",
                    fontFamily = Obs.serif,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                )
                Text(
                    text = "Metrics, genetics, and history",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }

        for (pair in tiles.chunked(2)) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (tile in pair) {
                        DataHubTile(
                            spec = tile,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private enum class DataTileGlyph {
    TRENDS,
    AGGREGATIONS,
    RESEARCH_LAB,
    DNA_LAB,
    ALL_DAYS,
    SLEEP_DEBT,
    HEART,
    ACTIVITY,
    RECOVERY,
    BODY,
    LINKS,
    RING,
}

private data class DataHubTileSpec(
    val title: String,
    val badge: String,
    val description: String,
    val glyph: DataTileGlyph,
    val accentColor: Color,
    val badgeColor: Color,
    val showLiveDot: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun DataHubTile(
    spec: DataHubTileSpec,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    Column(
        modifier = modifier
            .heightIn(min = 152.dp)
            .obsCard(padding = 0.dp)
            .clip(RoundedCornerShape(Obs.cardRadius))
            .clickable(onClick = spec.onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .background(colors.ink.copy(alpha = 0.04f), RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                DataTileIcon(glyph = spec.glyph, color = spec.accentColor)
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (spec.showLiveDot) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(spec.badgeColor, CircleShape)
                        )
                    }
                    ObsTag(text = spec.badge, color = spec.badgeColor)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = spec.title,
                fontFamily = Obs.serif,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = spec.description,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = colors.ink2,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DataTileIcon(
    glyph: DataTileGlyph,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val strokePx = 1.4.dp.toPx()
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (glyph) {
            DataTileGlyph.TRENDS -> {
                drawLine(
                    color = color.copy(alpha = 0.28f),
                    start = Offset(w * 0.10f, h * 0.56f),
                    end = Offset(w * 0.90f, h * 0.56f),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5f, 2.5f)),
                )
                val curve = Path().apply {
                    moveTo(w * 0.12f, h * 0.74f)
                    lineTo(w * 0.38f, h * 0.60f)
                    lineTo(w * 0.62f, h * 0.36f)
                    lineTo(w * 0.86f, h * 0.24f)
                }
                drawPath(curve, color = color, style = stroke)
                drawCircle(
                    color = color,
                    radius = 1.9.dp.toPx(),
                    center = Offset(w * 0.86f, h * 0.24f),
                )
            }

            DataTileGlyph.AGGREGATIONS -> {
                val center = Offset(w * 0.5f, h * 0.5f)
                val radius = w * 0.41f
                drawCircle(color = color, radius = radius, center = center, style = stroke)
                // Subtle 12/3/6/9 ticks
                val tickIn = radius * 0.76f
                val tickOut = radius * 0.96f
                val tickStroke = 1.0.dp.toPx()
                drawLine(color.copy(alpha = 0.45f), Offset(center.x, center.y - tickOut), Offset(center.x, center.y - tickIn), tickStroke, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.45f), Offset(center.x, center.y + tickIn), Offset(center.x, center.y + tickOut), tickStroke, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.45f), Offset(center.x - tickOut, center.y), Offset(center.x - tickIn, center.y), tickStroke, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.45f), Offset(center.x + tickIn, center.y), Offset(center.x + tickOut, center.y), tickStroke, StrokeCap.Round)
                // Clock hands
                drawLine(color, center, Offset(center.x, center.y - radius * 0.52f), strokePx, StrokeCap.Round)
                drawLine(color, center, Offset(center.x + radius * 0.46f, center.y + radius * 0.18f), strokePx, StrokeCap.Round)
                drawCircle(color, radius = 1.2.dp.toPx(), center = center)
            }

            DataTileGlyph.RESEARCH_LAB -> {
                // Clean L-axes + diagonal identity line + Poincaré scatter cluster
                val axes = Path().apply {
                    moveTo(w * 0.14f, h * 0.14f)
                    lineTo(w * 0.14f, h * 0.86f)
                    lineTo(w * 0.86f, h * 0.86f)
                }
                drawPath(axes, color = color.copy(alpha = 0.65f), style = stroke)
                drawLine(
                    color = color.copy(alpha = 0.30f),
                    start = Offset(w * 0.22f, h * 0.78f),
                    end = Offset(w * 0.82f, h * 0.18f),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5f, 2.5f)),
                )
                val dotRadius = 1.4.dp.toPx()
                val pts = listOf(
                    Offset(w * 0.36f, h * 0.62f),
                    Offset(w * 0.46f, h * 0.50f),
                    Offset(w * 0.54f, h * 0.58f),
                    Offset(w * 0.60f, h * 0.38f),
                    Offset(w * 0.70f, h * 0.42f),
                    Offset(w * 0.44f, h * 0.68f),
                )
                for (pt in pts) {
                    drawCircle(color = color, radius = dotRadius, center = pt)
                }
            }

            DataTileGlyph.DNA_LAB -> {
                val rungStroke = 1.0.dp.toPx()
                drawLine(color.copy(alpha = 0.45f), Offset(w * 0.30f, h * 0.16f), Offset(w * 0.70f, h * 0.16f), rungStroke, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.45f), Offset(w * 0.30f, h * 0.50f), Offset(w * 0.70f, h * 0.50f), rungStroke, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.45f), Offset(w * 0.30f, h * 0.84f), Offset(w * 0.70f, h * 0.84f), rungStroke, StrokeCap.Round)

                val strandA = Path().apply {
                    moveTo(w * 0.26f, h * 0.10f)
                    cubicTo(w * 0.26f, h * 0.32f, w * 0.74f, h * 0.30f, w * 0.74f, h * 0.50f)
                    cubicTo(w * 0.74f, h * 0.70f, w * 0.26f, h * 0.68f, w * 0.26f, h * 0.90f)
                }
                val strandB = Path().apply {
                    moveTo(w * 0.74f, h * 0.10f)
                    cubicTo(w * 0.74f, h * 0.32f, w * 0.26f, h * 0.30f, w * 0.26f, h * 0.50f)
                    cubicTo(w * 0.26f, h * 0.70f, w * 0.74f, h * 0.68f, w * 0.74f, h * 0.90f)
                }
                drawPath(strandA, color = color, style = stroke)
                drawPath(strandB, color = color.copy(alpha = 0.72f), style = stroke)
            }

            DataTileGlyph.ALL_DAYS -> {
                val cr = CornerRadius(2.2.dp.toPx(), 2.2.dp.toPx())
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.14f, h * 0.20f),
                    size = Size(w * 0.72f, h * 0.66f),
                    cornerRadius = cr,
                    style = stroke,
                )
                drawLine(color, Offset(w * 0.34f, h * 0.10f), Offset(w * 0.34f, h * 0.24f), strokePx, StrokeCap.Round)
                drawLine(color, Offset(w * 0.66f, h * 0.10f), Offset(w * 0.66f, h * 0.24f), strokePx, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.5f), Offset(w * 0.16f, h * 0.42f), Offset(w * 0.84f, h * 0.42f), 1.0.dp.toPx())
                val dot = 1.25.dp.toPx()
                drawCircle(color, dot, Offset(w * 0.36f, h * 0.57f))
                drawCircle(color, dot, Offset(w * 0.64f, h * 0.57f))
                drawCircle(color, dot, Offset(w * 0.36f, h * 0.73f))
                drawCircle(color.copy(alpha = 0.45f), dot, Offset(w * 0.64f, h * 0.73f))
            }

            DataTileGlyph.HEART -> {
                val pulse = Path().apply {
                    moveTo(w * 0.06f, h * 0.56f)
                    lineTo(w * 0.28f, h * 0.56f)
                    lineTo(w * 0.40f, h * 0.22f)
                    lineTo(w * 0.55f, h * 0.84f)
                    lineTo(w * 0.67f, h * 0.44f)
                    lineTo(w * 0.76f, h * 0.56f)
                    lineTo(w * 0.94f, h * 0.56f)
                }
                drawPath(pulse, color = color, style = stroke)
            }

            DataTileGlyph.ACTIVITY -> {
                val cr = CornerRadius(1.2.dp.toPx(), 1.2.dp.toPx())
                val barW = w * 0.16f
                val heights = listOf(0.34f, 0.58f, 0.46f, 0.78f)
                heights.forEachIndexed { i, frac ->
                    val left = w * 0.10f + i * (barW + w * 0.07f)
                    drawRoundRect(
                        color = if (i == heights.lastIndex) color else color.copy(alpha = 0.55f),
                        topLeft = Offset(left, h * (0.88f - frac)),
                        size = Size(barW, h * frac),
                        cornerRadius = cr,
                    )
                }
            }

            DataTileGlyph.RECOVERY -> {
                val r = w * 0.38f
                val c = Offset(w * 0.5f, h * 0.5f)
                drawArc(
                    color = color,
                    startAngle = 150f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(c.x - r, c.y - r),
                    size = Size(r * 2, r * 2),
                    style = stroke,
                )
                drawLine(color, Offset(w * 0.30f, h * 0.54f), Offset(w * 0.45f, h * 0.68f), strokePx, StrokeCap.Round)
                drawLine(color, Offset(w * 0.45f, h * 0.68f), Offset(w * 0.70f, h * 0.38f), strokePx, StrokeCap.Round)
            }

            DataTileGlyph.BODY -> {
                val cx = w * 0.5f
                drawLine(color, Offset(cx, h * 0.10f), Offset(cx, h * 0.62f), strokePx * 2.2f, StrokeCap.Round)
                drawCircle(color, radius = w * 0.17f, center = Offset(cx, h * 0.76f))
                for (i in 0..2) {
                    val y = h * (0.20f + i * 0.14f)
                    drawLine(color.copy(alpha = 0.5f), Offset(cx + w * 0.14f, y), Offset(cx + w * 0.30f, y), 1.0.dp.toPx(), StrokeCap.Round)
                }
            }

            DataTileGlyph.LINKS -> {
                val a = Offset(w * 0.24f, h * 0.70f)
                val b = Offset(w * 0.76f, h * 0.30f)
                val m = Offset(w * 0.50f, h * 0.58f)
                drawLine(color.copy(alpha = 0.6f), a, m, strokePx, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.6f), m, b, strokePx, StrokeCap.Round)
                drawCircle(color, radius = w * 0.11f, center = a, style = stroke)
                drawCircle(color, radius = w * 0.11f, center = b, style = stroke)
                drawCircle(color, radius = 1.6.dp.toPx(), center = m)
            }

            DataTileGlyph.RING -> {
                val c = Offset(w * 0.5f, h * 0.5f)
                drawCircle(color, radius = w * 0.38f, center = c, style = stroke)
                drawCircle(color.copy(alpha = 0.45f), radius = w * 0.24f, center = c, style = Stroke(width = 1.0.dp.toPx()))
                drawCircle(color, radius = 1.9.dp.toPx(), center = Offset(c.x, c.y - w * 0.38f))
            }

            DataTileGlyph.SLEEP_DEBT -> {
                val r = w * 0.37f
                val cx = w * 0.50f
                val cy = h * 0.50f
                val moon = Path().apply {
                    arcTo(
                        rect = Rect(cx - r, cy - r, cx + r, cy + r),
                        startAngleDegrees = 285f,
                        sweepAngleDegrees = -230f,
                        forceMoveTo = true,
                    )
                    cubicTo(
                        w * 0.45f, h * 0.61f,
                        w * 0.41f, h * 0.40f,
                        w * 0.596f, h * 0.143f,
                    )
                    close()
                }
                drawPath(moon, color = color, style = stroke)
            }
        }
    }
}

private fun formatBeatsBadge(beats: Int): String =
    if (beats >= 1_000) String.format(Locale.US, "%.1fK BEATS", beats / 1000.0)
    else "$beats BEATS"
