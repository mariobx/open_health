package md.thomas.openoura.cards.activity

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchB
import md.thomas.openoura.ui.Obs
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Extended visual graph cards for the Activity domain:
 * - Widget 11 (`intraday_pace_cone`): Day-1 live cumulative daily movement pace curve vs
 *   14-day P25-P75 ghost corridor and bedtime projection cone.
 */
fun buildExtraActivityCards(ctx: CardContext): List<DomainCardEntry> = listOf(
    DomainCardEntry("intraday_pace_cone", "Live") { IntradayPaceConeCard(ctx) },
)

private fun fmtSignedPacePct(pct: Double?): String {
    if (pct == null || !pct.isFinite()) return "n/a"
    val clean = if (abs(pct) < 0.5) 0.0 else pct
    val sign = if (clean >= 0.0) "+" else "-"
    return "$sign${abs(clean).roundToInt()}%"
}

@Composable
fun IntradayPaceConeCard(ctx: CardContext, modifier: Modifier = Modifier) {
    val data = remember(ctx) { computeIntradayPaceCone(ctx) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:intraday_pace_cone", ctx) }
    val headline = when {
        data.hasPersonalCorridor && data.paceDeltaPct != null -> "${fmtSignedPacePct(data.paceDeltaPct)} pace"
        else -> "${data.currentCumMetMin.roundToInt()} MET-m"
    }

    DomainCard(
        title = "Daily Movement Pace",
        question = "Are you running ahead of or behind your usual movement pace for this hour of the day?",
        state = data.state,
        source = "Raw ring tag 80 minute MET stream, summary.activity_profile (96 x 15 min buckets), and waking bounds from summary.nights.",
        method = "Adds up net active MET minutes above rest from wake through your latest synced hour, overlays your prior 14 day 25th to 75th percentile band once 3 prior days exist, and projects a bedtime range from your historical afternoon pace.",
        citation = "Saint-Maurice 2020 · Tudor-Locke 2011",
        headline = headline,
        allTimeSeries = allTime,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntradayPaceConeChart(data)
            StatRow(
                listOf(
                    "so far" to "${data.currentCumMetMin.roundToInt()} MET-m",
                    "proj bed" to "${data.projectedEndMid.roundToInt()}",
                    "proj range" to "${data.projectedEndLow.roundToInt()} to ${data.projectedEndHigh.roundToInt()}",
                    "status" to data.status.label,
                )
            )
            val footer = if (data.hasPersonalCorridor) {
                "Band uses your last ${data.historyDayCount} days (${data.targetDay ?: "today"}). Target line marks your median day (${data.dailyTargetMetMin.roundToInt()} MET-m)."
            } else {
                "Day 1 live pace compared with a ${data.dailyTargetMetMin.roundToInt()} MET-m daily reference line. Your personal band unlocks after 3 prior days."
            }
            Text(
                text = footer,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }
    }
}

@Composable
private fun IntradayPaceConeChart(
    data: IntradayPaceConeSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = data.points
    if (pts.size < 2) return

    var selectedIdx by remember(data.targetDay, pts.size) { mutableStateOf<Int?>(null) }
    val nowIdx = data.nowPointIndex.coerceIn(0, pts.lastIndex)

    val maxVal = buildList {
        add(data.dailyTargetMetMin)
        for (p in pts) {
            p.todayCumMetMin?.takeIf { it.isFinite() }?.let(::add)
            p.p75CumMetMin?.takeIf { it.isFinite() }?.let(::add)
            p.p50CumMetMin?.takeIf { it.isFinite() }?.let(::add)
            p.projHighMetMin?.takeIf { it.isFinite() }?.let(::add)
        }
    }.maxOrNull() ?: 100.0

    val domHi = max(maxVal * 1.12, 30.0)
    val domMid = domHi * 0.5

    val lineAccent = when (data.status) {
        PaceStatus.AHEAD -> colors.good
        PaceStatus.BEHIND -> colors.bad
        PaceStatus.ON_PACE, PaceStatus.DAY_ONE -> colors.ink
    }

    val activeIdx = selectedIdx?.coerceIn(0, pts.lastIndex)
    val activePoint = activeIdx?.let { pts[it] }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Monospace scrub callout bar
        val calloutText = if (activePoint != null) {
            if (activeIdx <= nowIdx && activePoint.todayCumMetMin != null) {
                val refLabel = if (data.hasPersonalCorridor) "typical" else "ref"
                val refVal = activePoint.p50CumMetMin
                val pctPart = if (refVal != null && refVal >= 5.0) {
                    val dPct = ((activePoint.todayCumMetMin - refVal) / refVal) * 100.0
                    " (${fmtSignedPacePct(dPct)})"
                } else {
                    ""
                }
                val refStr = refVal?.let { " · $refLabel ${it.roundToInt()}$pctPart" } ?: ""
                "${activePoint.clockLabel} · ${activePoint.todayCumMetMin.roundToInt()} MET-m$refStr"
            } else {
                val mid = activePoint.projMidMetMin?.roundToInt() ?: 0
                val lo = activePoint.projLowMetMin?.roundToInt() ?: mid
                val hi = activePoint.projHighMetMin?.roundToInt() ?: mid
                "${activePoint.clockLabel} · projected $mid MET-m (band $lo to $hi)"
            }
        } else {
            val typicalStr = data.typicalAtNowMetMin?.let { " vs ${it.roundToInt()} typical" } ?: ""
            "At ${data.nowLabel}: ${data.currentCumMetMin.roundToInt()} MET-m$typicalStr · bed proj ${data.projectedEndMid.roundToInt()}"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(5.dp))
                .background(colors.rule.copy(alpha = 0.35f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = calloutText,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (activeIdx != null) {
                Text(
                    text = "reset",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.link,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clickable { selectedIdx = null },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(160.dp)
                    .padding(end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                PaceTick("${domHi.roundToInt()}")
                PaceTick("${domMid.roundToInt()}")
                PaceTick("0")
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(160.dp)
                    .pointerInput(pts.size) {
                        detectTapGestures { offset ->
                            val w = max(1f, size.width.toFloat())
                            val padX = 10.dp.toPx()
                            val innerW = max(1f, w - 2f * padX)
                            val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                            selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                        }
                    }
                    .pointerInput(pts.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 10.dp.toPx()
                                val innerW = max(1f, w - 2f * padX)
                                val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                                selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                            },
                            onHorizontalDrag = { change, _ ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 10.dp.toPx()
                                val innerW = max(1f, w - 2f * padX)
                                val frac = ((change.position.x - padX) / innerW).coerceIn(0f, 1f)
                                selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                            },
                        )
                    },
            ) {
                val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = r)
                drawRoundRect(
                    color = colors.rule.copy(alpha = 0.70f),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = r,
                    style = Stroke(width = 0.75.dp.toPx()),
                )

                val padX = 10.dp.toPx()
                val padTop = 12.dp.toPx()
                val padBot = 12.dp.toPx()
                val plotW = max(1f, size.width - 2f * padX)
                val plotH = max(1f, size.height - padTop - padBot)
                val baseY = padTop + plotH

                fun xFor(idx: Int): Float {
                    val f = idx.toFloat() / max(1, pts.size - 1).toFloat()
                    return (padX + f * plotW).coerceIn(padX, padX + plotW)
                }

                fun yFor(v: Double): Float {
                    if (!v.isFinite()) return baseY
                    val norm = (v / domHi).toFloat().coerceIn(0f, 1f)
                    return padTop + (1f - norm) * plotH
                }

                // Horizontal grid hairlines
                for (f in listOf(0f, 0.5f, 1f)) {
                    val gy = padTop + plotH * f
                    drawLine(
                        color = colors.rule.copy(alpha = 0.45f),
                        start = Offset(padX, gy),
                        end = Offset(padX + plotW, gy),
                        strokeWidth = 0.65.dp.toPx(),
                    )
                }

                // Horizontal daily target goal line
                val goalY = yFor(data.dailyTargetMetMin)
                drawLine(
                    color = colors.good.copy(alpha = 0.42f),
                    start = Offset(padX, goalY),
                    end = Offset(padX + plotW, goalY),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                )

                // Historical 14-day P25-P75 ghost corridor polygon
                if (data.hasPersonalCorridor && pts.all { it.p25CumMetMin != null && it.p75CumMetMin != null }) {
                    val corridorPath = Path().apply {
                        moveTo(xFor(0), yFor(pts[0].p75CumMetMin!!))
                        for (i in 1 until pts.size) {
                            lineTo(xFor(i), yFor(pts[i].p75CumMetMin!!))
                        }
                        for (i in pts.lastIndex downTo 0) {
                            lineTo(xFor(i), yFor(pts[i].p25CumMetMin!!))
                        }
                        close()
                    }
                    drawPath(corridorPath, color = colors.chart.copy(alpha = 0.14f))
                }

                // Dotted typical median pace curve (or linear WHO reference on Day 1)
                if (pts.all { it.p50CumMetMin != null }) {
                    val refPath = Path().apply {
                        moveTo(xFor(0), yFor(pts[0].p50CumMetMin!!))
                        for (i in 1 until pts.size) {
                            lineTo(xFor(i), yFor(pts[i].p50CumMetMin!!))
                        }
                    }
                    drawPath(
                        path = refPath,
                        color = colors.muted.copy(alpha = 0.75f),
                        style = Stroke(
                            width = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                        ),
                    )
                }

                // Projection cone from nowIdx to bedSlot
                if (nowIdx < pts.lastIndex) {
                    val coneValid = (nowIdx..pts.lastIndex).all {
                        pts[it].projLowMetMin != null && pts[it].projHighMetMin != null && pts[it].projMidMetMin != null
                    }
                    if (coneValid) {
                        val conePath = Path().apply {
                            moveTo(xFor(nowIdx), yFor(pts[nowIdx].projHighMetMin!!))
                            for (i in (nowIdx + 1)..pts.lastIndex) {
                                lineTo(xFor(i), yFor(pts[i].projHighMetMin!!))
                            }
                            for (i in pts.lastIndex downTo nowIdx) {
                                lineTo(xFor(i), yFor(pts[i].projLowMetMin!!))
                            }
                            close()
                        }
                        drawPath(conePath, color = lineAccent.copy(alpha = 0.14f))

                        val projMidPath = Path().apply {
                            moveTo(xFor(nowIdx), yFor(pts[nowIdx].projMidMetMin!!))
                            for (i in (nowIdx + 1)..pts.lastIndex) {
                                lineTo(xFor(i), yFor(pts[i].projMidMetMin!!))
                            }
                        }
                        drawPath(
                            path = projMidPath,
                            color = lineAccent.copy(alpha = 0.85f),
                            style = Stroke(
                                width = 1.6.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                            ),
                        )
                    }
                }

                // Solid observed cumulative curve from wake to nowIdx
                val obsPath = Path().apply {
                    val y0 = yFor(pts[0].todayCumMetMin ?: 0.0)
                    moveTo(xFor(0), y0)
                    for (i in 1..nowIdx) {
                        lineTo(xFor(i), yFor(pts[i].todayCumMetMin ?: 0.0))
                    }
                }
                drawPath(
                    path = obsPath,
                    color = lineAccent,
                    style = Stroke(
                        width = 2.4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )

                // Glowing current-time endpoint dot
                val nowPt = Offset(xFor(nowIdx), yFor(pts[nowIdx].todayCumMetMin ?: 0.0))
                drawCircle(color = lineAccent.copy(alpha = 0.22f), radius = 8.dp.toPx(), center = nowPt)
                drawCircle(color = colors.paper, radius = 4.8.dp.toPx(), center = nowPt)
                drawCircle(color = lineAccent, radius = 3.4.dp.toPx(), center = nowPt)

                // Active scrub crosshair & dot
                if (activeIdx != null) {
                    val activeYVal = if (activeIdx <= nowIdx) {
                        pts[activeIdx].todayCumMetMin ?: 0.0
                    } else {
                        pts[activeIdx].projMidMetMin ?: 0.0
                    }
                    val selPt = Offset(xFor(activeIdx), yFor(activeYVal))
                    drawLine(
                        color = colors.ink.copy(alpha = 0.65f),
                        start = Offset(selPt.x, padTop),
                        end = Offset(selPt.x, baseY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawCircle(color = colors.paper, radius = 4.5.dp.toPx(), center = selPt)
                    drawCircle(color = colors.ink, radius = 3.dp.toPx(), center = selPt)
                }
            }
        }

        // X-axis clock ticks
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PaceTick("wake ${data.wakeLabel}", align = TextAlign.Start)
            PaceTick("now ${data.nowLabel}", align = TextAlign.Center)
            PaceTick("bed ${data.bedLabel}", align = TextAlign.End)
        }

        // Legend
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaceLegendDot(lineAccent, "today")
            PaceLegendDot(lineAccent.copy(alpha = 0.35f), "cone")
            if (data.hasPersonalCorridor) {
                PaceLegendDot(colors.chart.copy(alpha = 0.45f), "14d P25 to P75")
            } else {
                PaceLegendDot(colors.muted, "WHO pace")
            }
        }
    }
}

@Composable
private fun PaceTick(
    text: String,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.End,
) {
    Text(
        text = text,
        modifier = modifier,
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = Obs.colors.muted,
        textAlign = align,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun PaceLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, fontFamily = Obs.mono, fontSize = 9.sp, color = Obs.colors.ink2, maxLines = 1)
    }
}
