package md.thomas.openoura.cards.links

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.fmt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Quiet Ink dependency-free Jetpack Compose Canvas charts for the Links domain.
 * Follows paper-and-ink restraint (`Obs.colors`, `Obs.mono`, `Obs.prose`) and zero emoji.
 */

private fun DrawScope.drawQuietPlotBox(colors: ObsColors) {
    val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
    drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = r)
    drawRoundRect(
        color = colors.rule.copy(alpha = 0.70f),
        topLeft = Offset.Zero,
        size = size,
        cornerRadius = r,
        style = Stroke(width = 0.75.dp.toPx()),
    )
}

@Composable
private fun AxisTick(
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

internal fun fmtSigned(v: Double?, decimals: Int = 2): String {
    if (v == null || !v.isFinite()) return "—"
    val clean = if (abs(v) < 1e-12) 0.0 else v
    val sign = if (clean >= 0.0) "+" else "-"
    return "$sign%.${decimals}f".format(abs(clean))
}

internal fun fmtCiRange(ci: ConfidenceInterval?, decimals: Int = 2): String {
    if (ci == null) return "—"
    return "[${fmtSigned(ci.low, decimals)}, ${fmtSigned(ci.high, decimals)}]"
}

internal fun fmtPValue(p: Double?): String {
    if (p == null || !p.isFinite()) return "—"
    return when {
        p < 0.001 -> "<.001"
        p < 0.01 -> "%.3f".format(p)
        else -> "%.2f".format(p)
    }
}

private fun correlationTone(rho: Double?, colors: ObsColors): Color {
    if (rho == null || !rho.isFinite() || abs(rho) < 0.25) return colors.chart
    return if (rho > 0.0) colors.good else colors.bad
}

// ── 1. Strongest Links Ranked Diverging Bars (BH FDR) ───────────────────────────────────────

@Composable
fun RankedLinksChart(
    result: StrongestLinksResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val rows = result.rankedLinks.take(7)
    if (rows.isEmpty()) {
        EmptyNote("No pairs have enough variation yet.", modifier)
        return
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (item in rows) {
            val primary = item.spearmanRho ?: item.pearsonR
            val tone = if (item.fdrSignificant) {
                if ((primary ?: 0.0) >= 0.0) colors.good else colors.bad
            } else {
                correlationTone(primary, colors)
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.label,
                        modifier = Modifier.weight(1f).padding(end = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = if (item.fdrSignificant) FontWeight.Medium else FontWeight.Normal,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "rho ${fmtSigned(primary, 2)} | q ${fmtPValue(item.fdrQ)} | n=${item.n}",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = if (item.fdrSignificant) FontWeight.Medium else FontWeight.Normal,
                        color = if (item.fdrSignificant) tone else colors.ink2,
                        maxLines = 1,
                    )
                }

                // Centered diverging bar (-1 .. 0 .. +1)
                Canvas(Modifier.fillMaxWidth().height(9.dp)) {
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(
                        color = colors.rule.copy(alpha = 0.45f),
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = corner,
                    )
                    val midX = size.width * 0.5f
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.55f),
                        start = Offset(midX, 0f),
                        end = Offset(midX, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                    if (primary != null && primary.isFinite()) {
                        val mag = abs(primary).coerceIn(0.0, 1.0).toFloat()
                        val barW = max(2.dp.toPx(), (size.width * 0.5f) * mag)
                        val x0 = if (primary >= 0.0) midX else midX - barW
                        drawRoundRect(
                            color = tone.copy(alpha = if (item.fdrSignificant) 0.90f else 0.65f),
                            topLeft = Offset(x0, 1.dp.toPx()),
                            size = Size(barW, size.height - 2.dp.toPx()),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.directionText,
                        modifier = Modifier.weight(1f).padding(end = 6.dp),
                        fontFamily = Obs.prose,
                        fontSize = 11.sp,
                        color = colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.fdrSignificant) {
                        Text(
                            text = "FDR<0.10",
                            fontFamily = Obs.mono,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            color = tone,
                        )
                    }
                }
            }
        }

        Text(
            text = "Association only, not proof of causation. Ranked across ${result.testedCount} tested pairs with Benjamini-Hochberg FDR control.",
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = colors.muted,
        )
    }
}

// ── 2. Cross-Metric Correlation Matrix Heatmap (8x8 Symmetric Spearman rho) ─────────────────

@Composable
fun CorrelationMatrixHeatmap(
    result: CorrelationMatrixResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val metrics = result.metrics
    val k = metrics.size
    if (k == 0 || result.cells.size != k) {
        EmptyNote("No paired days available for the matrix.", modifier)
        return
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val leftLabelW = 30.dp
            val gridSide = (maxWidth - leftLabelW).coerceAtLeast(160.dp)
            val cellSize = gridSide / k

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // Column headers
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = leftLabelW),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (m in metrics) {
                        Text(
                            text = m.shortLabel,
                            modifier = Modifier.width(cellSize),
                            fontFamily = Obs.mono,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink2,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                // Left row labels + 8x8 Canvas tiles with exact centered value overlay
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Column(Modifier.width(leftLabelW)) {
                        for (m in metrics) {
                            Box(
                                modifier = Modifier.width(leftLabelW).height(cellSize),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Text(
                                    text = m.shortLabel,
                                    modifier = Modifier.padding(end = 4.dp),
                                    fontFamily = Obs.mono,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink2,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }

                    Box(Modifier.size(gridSide)) {
                        Canvas(Modifier.fillMaxSize()) {
                            val cw = size.width / k.toFloat()
                            val ch = size.height / k.toFloat()
                            val gap = 1.dp.toPx()
                            val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                            for (r in 0 until k) {
                                for (c in 0 until k) {
                                    val cell = result.cells[r][c]
                                    val fill = when {
                                        r == c -> colors.rule.copy(alpha = 0.50f)
                                        !cell.ready || cell.spearmanRho == null -> colors.rule.copy(alpha = 0.16f)
                                        abs(cell.spearmanRho) < 0.12 -> colors.chart.copy(alpha = 0.10f)
                                        cell.spearmanRho > 0.0 -> {
                                            val alpha = (0.14f + 0.56f * abs(cell.spearmanRho).toFloat()).coerceIn(0.14f, 0.70f)
                                            colors.good.copy(alpha = alpha)
                                        }
                                        else -> {
                                            val alpha = (0.14f + 0.56f * abs(cell.spearmanRho).toFloat()).coerceIn(0.14f, 0.70f)
                                            colors.bad.copy(alpha = alpha)
                                        }
                                    }
                                    drawRoundRect(
                                        color = fill,
                                        topLeft = Offset(c * cw + gap, r * ch + gap),
                                        size = Size(max(1f, cw - gap * 2f), max(1f, ch - gap * 2f)),
                                        cornerRadius = corner,
                                    )
                                }
                            }
                        }

                        Column(Modifier.fillMaxSize()) {
                            for (r in 0 until k) {
                                Row(Modifier.weight(1f).fillMaxWidth()) {
                                    for (c in 0 until k) {
                                        val cell = result.cells[r][c]
                                        val label = when {
                                            r == c -> "1"
                                            !cell.ready || cell.spearmanRho == null -> "."
                                            else -> compactRhoCell(cell.spearmanRho)
                                        }
                                        val textColor = when {
                                            r == c -> colors.muted
                                            !cell.ready || cell.spearmanRho == null -> colors.muted.copy(alpha = 0.6f)
                                            abs(cell.spearmanRho) >= 0.45 -> colors.ink
                                            else -> colors.ink2
                                        }
                                        Box(
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = label,
                                                fontFamily = Obs.mono,
                                                fontSize = 8.sp,
                                                fontWeight = if (r != c && cell.ready && abs(cell.spearmanRho ?: 0.0) >= 0.50) {
                                                    FontWeight.Medium
                                                } else {
                                                    FontWeight.Normal
                                                },
                                                color = textColor,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Diverging legend bar (-1.0 .. 0 .. +1.0)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Canvas(Modifier.fillMaxWidth().height(7.dp)) {
                val steps = 20
                val segW = size.width / steps.toFloat()
                for (i in 0 until steps) {
                    val v = -1.0 + 2.0 * (i + 0.5) / steps.toDouble()
                    val color = when {
                        abs(v) < 0.12 -> colors.rule.copy(alpha = 0.50f)
                        v > 0.0 -> colors.good.copy(alpha = (0.14f + 0.56f * abs(v).toFloat()).coerceIn(0.14f, 0.70f))
                        else -> colors.bad.copy(alpha = (0.14f + 0.56f * abs(v).toFloat()).coerceIn(0.14f, 0.70f))
                    }
                    drawRect(color = color, topLeft = Offset(i * segW, 0f), size = Size(segW + 0.5f, size.height))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AxisTick("-1.0 inverse", align = TextAlign.Start)
                AxisTick("0 (dot = <5d)", align = TextAlign.Center)
                AxisTick("+1.0 positive", align = TextAlign.End)
            }
        }
    }
}

private fun compactRhoCell(rho: Double): String {
    val clean = if (abs(rho) < 0.05) 0.0 else rho
    val tenths = "%.1f".format(abs(clean))
    val trimmed = if (tenths.startsWith("0.")) tenths.substring(1) else tenths
    return when {
        clean == 0.0 -> "0"
        clean > 0.0 -> "+$trimmed"
        else -> "-$trimmed"
    }
}

// ── 3. Driver Scatter + OLS Regression Fit Chart ────────────────────────────────────────────

@Composable
fun DriverScatterChart(
    points: List<ScatterDatum>,
    ols: OlsFit?,
    xAxisLabel: String,
    yAxisUnit: String,
    xFormatter: (Double) -> String,
    yFormatter: (Double) -> String,
    modifier: Modifier = Modifier,
    pearsonR: Double? = null,
    showZeroX: Boolean = false,
    referenceSlopePerX: Double? = null,
    referenceLabel: String? = null,
) {
    val colors = Obs.colors
    if (points.isEmpty()) {
        EmptyNote("No paired points yet.", modifier)
        return
    }

    val xs = points.map { it.x }
    val ys = points.map { it.y }
    val rawMinX = xs.min()
    val rawMaxX = xs.max()
    val rawMinY = ys.min()
    val rawMaxY = ys.max()

    val spanX = max(rawMaxX - rawMinX, 1e-3)
    val spanY = max(rawMaxY - rawMinY, 1e-3)
    val xLo = if (showZeroX) min(rawMinX - spanX * 0.14, -0.25) else rawMinX - spanX * 0.10
    val xHi = if (showZeroX) max(rawMaxX + spanX * 0.14, 0.25) else rawMaxX + spanX * 0.10
    val yLo = rawMinY - spanY * 0.14
    val yHi = rawMaxY + spanY * 0.14

    val lineTone = correlationTone(pearsonR, colors)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (referenceLabel != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "solid: personal fit",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = lineTone,
                )
                Text(
                    text = "dashed: $referenceLabel",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.muted,
                )
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(42.dp)
                    .height(142.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick(yFormatter(yHi))
                AxisTick(yFormatter((yHi + yLo) / 2.0))
                AxisTick(yFormatter(yLo))
            }

            Canvas(Modifier.weight(1f).height(142.dp)) {
                drawQuietPlotBox(colors)
                val pad = 10.dp.toPx()
                val left = pad
                val right = max(left + 1f, size.width - pad)
                val top = pad
                val bottom = max(top + 1f, size.height - pad)
                val plotW = right - left
                val plotH = bottom - top

                fun xOf(v: Double): Float {
                    val f = ((v - xLo) / max(xHi - xLo, 1e-9)).coerceIn(0.0, 1.0)
                    return left + (plotW * f).toFloat()
                }

                fun yOf(v: Double): Float {
                    val f = ((v - yLo) / max(yHi - yLo, 1e-9)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * f).toFloat()
                }

                // Subtle horizontal guides
                for (frac in listOf(0f, 0.5f, 1f)) {
                    val gy = top + plotH * frac
                    drawLine(
                        color = colors.rule.copy(alpha = 0.50f),
                        start = Offset(left, gy),
                        end = Offset(right, gy),
                        strokeWidth = 0.65.dp.toPx(),
                    )
                }

                // Optional zero vertical reference (e.g. 0.0°F baseline deviation)
                if (showZeroX && 0.0 in xLo..xHi) {
                    val zx = xOf(0.0)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.45f),
                        start = Offset(zx, top),
                        end = Offset(zx, bottom),
                        strokeWidth = 0.85.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                // Optional physiological reference slope anchored at sample mean
                if (referenceSlopePerX != null && referenceSlopePerX.isFinite() && points.size >= 2) {
                    val meanX = xs.sum() / xs.size.toDouble()
                    val meanY = ys.sum() / ys.size.toDouble()
                    val yAtLo = meanY + referenceSlopePerX * (xLo - meanX)
                    val yAtHi = meanY + referenceSlopePerX * (xHi - meanX)
                    val clipped = clipSegmentToY(xLo, yAtLo, xHi, yAtHi, yLo, yHi)
                    if (clipped != null) {
                        drawLine(
                            color = colors.muted.copy(alpha = 0.65f),
                            start = Offset(xOf(clipped.x1), yOf(clipped.y1)),
                            end = Offset(xOf(clipped.x2), yOf(clipped.y2)),
                            strokeWidth = 1.1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
                        )
                    }
                }

                // OLS linear regression line
                if (ols != null) {
                    val yAtLo = ols.intercept + ols.slope * xLo
                    val yAtHi = ols.intercept + ols.slope * xHi
                    val clipped = clipSegmentToY(xLo, yAtLo, xHi, yAtHi, yLo, yHi)
                    if (clipped != null) {
                        drawLine(
                            color = lineTone.copy(alpha = 0.88f),
                            start = Offset(xOf(clipped.x1), yOf(clipped.y1)),
                            end = Offset(xOf(clipped.x2), yOf(clipped.y2)),
                            strokeWidth = 1.6.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // Scatter cloud (highlight latest point cleanly)
                points.forEachIndexed { idx, pt ->
                    val center = Offset(xOf(pt.x), yOf(pt.y))
                    val isLatest = idx == points.lastIndex
                    if (!isLatest) {
                        drawCircle(
                            color = colors.chart.copy(alpha = 0.56f),
                            radius = 2.9.dp.toPx(),
                            center = center,
                        )
                    } else {
                        drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = center)
                        drawCircle(color = colors.ink, radius = 3.5.dp.toPx(), center = center)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(xFormatter(xLo), align = TextAlign.Start)
            AxisTick("$xAxisLabel vs $yAxisUnit", align = TextAlign.Center)
            AxisTick(xFormatter(xHi), align = TextAlign.End)
        }
    }
}

private data class ClippedSegment(val x1: Double, val y1: Double, val x2: Double, val y2: Double)

private fun clipSegmentToY(
    x1: Double,
    y1: Double,
    x2: Double,
    y2: Double,
    yMin: Double,
    yMax: Double,
): ClippedSegment? {
    var ax = x1
    var ay = y1
    var bx = x2
    var by = y2
    if ((ay < yMin && by < yMin) || (ay > yMax && by > yMax)) return null
    val dy = by - ay
    if (abs(dy) > 1e-12) {
        if (ay < yMin) {
            ax += (yMin - ay) * (bx - ax) / dy
            ay = yMin
        } else if (ay > yMax) {
            ax += (yMax - ay) * (bx - ax) / dy
            ay = yMax
        }
        val dy2 = by - ay
        if (abs(dy2) > 1e-12) {
            if (by < yMin) {
                bx += (yMin - by) * (bx - ax) / dy2
                by = yMin
            } else if (by > yMax) {
                bx += (yMax - by) * (bx - ax) / dy2
                by = yMax
            }
        }
    }
    return ClippedSegment(ax, ay.coerceIn(yMin, yMax), bx, by.coerceIn(yMin, yMax))
}

// ── 4. N-of-1 Experiment Hedges' g + 95% Bootstrap CI Forest Chart ──────────────────────────

@Composable
fun Nof1ForestChart(
    result: Nof1ExperimentResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (result.outcomes.isEmpty()) {
        EmptyNote("Need at least 3 paired observations in each group.", modifier)
        return
    }

    var maxAbsG = 1.2
    for (row in result.outcomes) {
        row.effect.hedgesG?.let { maxAbsG = max(maxAbsG, abs(it) * 1.15) }
        row.effect.hedgesGCi95?.let { ci ->
            maxAbsG = max(maxAbsG, max(abs(ci.low), abs(ci.high)) * 1.10)
        }
    }
    maxAbsG = min(maxAbsG, 4.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in result.outcomes) {
            val eff = row.effect
            val ci = eff.hedgesGCi95
            val g = eff.hedgesG
            val diffCi = eff.meanDiffCi95
            val significant = (ci?.excludesZero == true) || diffCi.excludesZero
            val favorable = if (eff.meanDiff >= 0.0) row.goodWhenPositive else !row.goodWhenPositive
            val tone = when {
                !significant -> colors.chart
                favorable -> colors.good
                else -> colors.bad
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.metricLabel,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                    Text(
                        text = "${fmtSigned(eff.meanDiff, row.decimals)} ${row.unit} (g ${fmtSigned(g, 2)})",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = if (significant) FontWeight.Medium else FontWeight.Normal,
                        color = if (significant) tone else colors.ink2,
                    )
                }

                Text(
                    text = "${eff.groupALabel} ${fmt(eff.meanA, row.decimals)} (n=${eff.nA}) vs ${eff.groupBLabel} ${fmt(eff.meanB, row.decimals)} (n=${eff.nB}) | 95% CI ${fmtCiRange(diffCi, row.decimals)} ${row.unit}",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.muted,
                )

                // Hedges' g 95% bootstrap CI whisker on symmetric [-maxAbsG, +maxAbsG] track
                Canvas(Modifier.fillMaxWidth().height(22.dp)) {
                    val padX = 6.dp.toPx()
                    val left = padX
                    val right = max(left + 1f, size.width - padX)
                    val plotW = right - left
                    val cy = size.height * 0.5f

                    fun xForG(v: Double): Float {
                        val norm = ((v + maxAbsG) / (2.0 * maxAbsG)).coerceIn(0.0, 1.0)
                        return left + (plotW * norm).toFloat()
                    }

                    // Baseline hairline
                    drawLine(
                        color = colors.rule,
                        start = Offset(left, cy),
                        end = Offset(right, cy),
                        strokeWidth = 1.dp.toPx(),
                    )
                    // Zero vertical dashed guide
                    val zeroX = xForG(0.0)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.55f),
                        start = Offset(zeroX, 2.dp.toPx()),
                        end = Offset(zeroX, size.height - 2.dp.toPx()),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
                    )

                    if (ci != null) {
                        val xLo = xForG(ci.low)
                        val xHi = xForG(ci.high)
                        drawLine(
                            color = tone.copy(alpha = 0.85f),
                            start = Offset(xLo, cy),
                            end = Offset(xHi, cy),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        val capH = 4.dp.toPx()
                        drawLine(tone, Offset(xLo, cy - capH), Offset(xLo, cy + capH), strokeWidth = 1.4.dp.toPx())
                        drawLine(tone, Offset(xHi, cy - capH), Offset(xHi, cy + capH), strokeWidth = 1.4.dp.toPx())
                    }

                    if (g != null && g.isFinite()) {
                        val gx = xForG(g)
                        val r = 4.5.dp.toPx()
                        val diamond = Path().apply {
                            moveTo(gx, cy - r)
                            lineTo(gx + r, cy)
                            lineTo(gx, cy + r)
                            lineTo(gx - r, cy)
                            close()
                        }
                        drawPath(diamond, color = tone)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("-${"%.1f".format(maxAbsG)} g", align = TextAlign.Start)
            AxisTick("0 (no diff)", align = TextAlign.Center)
            AxisTick("+${"%.1f".format(maxAbsG)} g", align = TextAlign.End)
        }
    }
}

// ── 5. Lag-0 vs Lag-1 Cross-Correlation Paired Diverging Bars ───────────────────────────────

@Composable
fun LagComparisonChart(
    result: LagExplorerResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            LegendSwatch(colors.ink, "Lag 0 (immediate)")
            LegendSwatch(colors.chart.copy(alpha = 0.45f), "Lag 1 (carry-over)")
        }

        for (item in result.pairs) {
            val r0 = item.lag0.spearmanRho ?: item.lag0.pearsonR
            val r1 = item.lag1.spearmanRho ?: item.lag1.pearsonR
            val tone0 = correlationTone(r0, colors)
            val tone1 = correlationTone(r1, colors)

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = item.label,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                    Text(
                        text = item.dominantLag,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = if (item.dominantLag == "insufficient") colors.muted else colors.ink2,
                    )
                }

                Canvas(Modifier.fillMaxWidth().height(22.dp)) {
                    val corner = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                    val midX = size.width * 0.5f
                    val barH = 8.dp.toPx()
                    val y0 = 1.dp.toPx()
                    val y1 = size.height - barH - 1.dp.toPx()

                    // Tracks
                    drawRoundRect(colors.rule.copy(alpha = 0.35f), Offset(0f, y0), Size(size.width, barH), corner)
                    drawRoundRect(colors.rule.copy(alpha = 0.25f), Offset(0f, y1), Size(size.width, barH), corner)

                    // Center zero hairline
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.55f),
                        start = Offset(midX, 0f),
                        end = Offset(midX, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )

                    if (r0 != null && r0.isFinite()) {
                        val w = max(2.dp.toPx(), (size.width * 0.5f) * abs(r0).coerceIn(0.0, 1.0).toFloat())
                        val x = if (r0 >= 0.0) midX else midX - w
                        drawRoundRect(tone0.copy(alpha = 0.88f), Offset(x, y0), Size(w, barH), corner)
                    }
                    if (r1 != null && r1.isFinite()) {
                        val w = max(2.dp.toPx(), (size.width * 0.5f) * abs(r1).coerceIn(0.0, 1.0).toFloat())
                        val x = if (r1 >= 0.0) midX else midX - w
                        drawRoundRect(tone1.copy(alpha = 0.38f), Offset(x, y1), Size(w, barH), corner)
                        drawRoundRect(
                            color = tone1.copy(alpha = 0.78f),
                            topLeft = Offset(x, y1),
                            size = Size(w, barH),
                            cornerRadius = corner,
                            style = Stroke(width = 0.8.dp.toPx()),
                        )
                    }
                }

                Text(
                    text = "${item.lag0Detail}: ${fmtSigned(r0, 2)} (n=${item.lag0.n})  |  ${item.lag1Detail}: ${fmtSigned(r1, 2)} (n=${item.lag1.n})",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.muted,
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("-1.0", align = TextAlign.Start)
            AxisTick("0.0 (Spearman rho)", align = TextAlign.Center)
            AxisTick("+1.0", align = TextAlign.End)
        }
    }
}

@Composable
private fun LegendSwatch(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(
            text = label,
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            color = Obs.colors.ink2,
        )
    }
}
