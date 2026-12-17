package md.thomas.openoura.aggregations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.StrokeJoin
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
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtMinutes
import md.thomas.openoura.ui.monotonePath
import md.thomas.openoura.ui.obsCard
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ── Quiet Ink Research Lab Showcases ───────────────────────────────────────────────────
// Hand-drawn Compose Canvas visualizations (zero external charting libraries).
// Every card follows one scannable rhythm:
//   tag + citation pill → ONE big hero value + semantic/honesty badge → short plain-English
//   subtitle → ONE crisp visual chart → compact mono readouts → exact sample count (n = ...).

private val INV_SQRT2 = 1.0 / sqrt(2.0)

private enum class ResearchCardId {
    CARDIOLOGY_HRV,
    RAW_THERMAL,
    RING_BATTERY,
    LN_RMSSD_CORRIDOR,
    EWMA_ACWR,
    CIRCADIAN_COSINOR,
    SLEEP_CHRONOBIOLOGY,
}

private fun visibleCardsFor(categoryFilter: String): List<ResearchCardId> {
    val norm = categoryFilter.trim().lowercase()
    return when {
        norm.isEmpty() ||
            norm == "all" ||
            norm == "overview" ||
            norm == "research" ||
            norm == "lab" ||
            norm == "research lab" ||
            norm == "biomedical" -> ResearchCardId.entries

        norm.contains("cardio") ||
            norm.contains("vital") ||
            norm.contains("heart") ||
            norm.contains("hrv") ||
            norm.contains("autonom") ||
            norm.contains("recover") -> listOf(
            ResearchCardId.CARDIOLOGY_HRV,
            ResearchCardId.LN_RMSSD_CORRIDOR,
            ResearchCardId.RAW_THERMAL,
        )

        norm.contains("sleep") || norm.contains("chrono") -> listOf(
            ResearchCardId.SLEEP_CHRONOBIOLOGY,
            ResearchCardId.CIRCADIAN_COSINOR,
            ResearchCardId.RAW_THERMAL,
        )

        norm.contains("circad") || norm.contains("rhythm") -> listOf(
            ResearchCardId.CIRCADIAN_COSINOR,
            ResearchCardId.SLEEP_CHRONOBIOLOGY,
        )

        norm.contains("activ") ||
            norm.contains("sport") ||
            norm.contains("work") ||
            norm.contains("train") ||
            norm.contains("load") ||
            norm.contains("readiness") ||
            norm.contains("fitness") -> listOf(
            ResearchCardId.EWMA_ACWR,
            ResearchCardId.LN_RMSSD_CORRIDOR,
            ResearchCardId.CIRCADIAN_COSINOR,
        )

        norm.contains("batt") ||
            norm.contains("live") ||
            norm.contains("device") ||
            norm.contains("ring") ||
            norm.contains("sensor") ||
            norm.contains("telemetry") ||
            norm.contains("hardware") ||
            norm.contains("raw") -> listOf(
            ResearchCardId.CARDIOLOGY_HRV,
            ResearchCardId.RAW_THERMAL,
            ResearchCardId.RING_BATTERY,
        )

        norm.contains("link") || norm.contains("correl") -> listOf(
            ResearchCardId.LN_RMSSD_CORRIDOR,
            ResearchCardId.EWMA_ACWR,
            ResearchCardId.CARDIOLOGY_HRV,
        )

        norm.contains("therm") || norm.contains("temp") -> listOf(
            ResearchCardId.RAW_THERMAL,
        )

        else -> ResearchCardId.entries
    }
}

/**
 * Drop-in Quiet Ink showcase section rendering all 7 research-grade biomedical,
 * cardiology, sports science, telemetry, and circadian cards filtered by [categoryFilter].
 */
@Composable
fun ResearchLabCards(
    bundle: ResearchLabBundle,
    categoryFilter: String = "all",
    modifier: Modifier = Modifier,
) {
    val cards = visibleCardsFor(categoryFilter)
    val colors = Obs.colors

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Rule("research lab")

        for (card in cards) {
            when (card) {
                ResearchCardId.CARDIOLOGY_HRV -> {
                    val c = bundle.cardiology
                    val statusText = when {
                        c.beatCount == 0 -> "Need 2+ beats (n=0)"
                        c.validPairCount == 0 -> "Need 2+ beats (n=${c.beatCount})"
                        c.stressZone != null -> c.stressZone
                        else -> "valid beats"
                    }
                    val statusTone = when (c.stressZone) {
                        "low strain", "normal" -> colors.good
                        "elevated" -> colors.bad
                        "high stress" -> colors.alert
                        else -> colors.muted
                    }
                    ResearchCardShell(
                        tag = "cardiology · poincaré",
                        citation = "Task Force 1996",
                        heroValue = fmt(c.rmssdMs, decimals = 1),
                        heroUnit = "ms RMSSD",
                        statusBadge = statusText,
                        statusColor = statusTone,
                        subtitle = "Parasympathetic vs sympathetic beat scatter",
                        sampleCountLabel = "n = ${c.beatCount} beats (${c.validPairCount} pairs)",
                        footerRight = c.meanBpm?.let { "${fmt(it)} bpm mean" }
                            ?: if (c.rejectedArtifacts > 0) "${c.rejectedArtifacts} filtered" else null,
                    ) {
                        PoincarePlotChart(cardiology = c)
                    }
                }

                ResearchCardId.RAW_THERMAL -> {
                    val t = bundle.rawThermal
                    val statusText = when {
                        t.sampleCount == 0 -> "Need 1+ sample (n=0)"
                        t.spanHours != null && t.spanHours >= 1.0 -> "${fmt(t.spanHours, 1)}h trace"
                        else -> "live sensor"
                    }
                    ResearchCardShell(
                        tag = "raw thermal · skin temp",
                        citation = "Ring Telemetry",
                        heroValue = fmt(t.latestF, decimals = 1),
                        heroUnit = "°F",
                        statusBadge = statusText,
                        statusColor = if (t.sampleCount > 0) colors.chart else colors.muted,
                        subtitle = "Continuous ring skin temperature trace",
                        sampleCountLabel = "n = ${t.sampleCount} readings",
                        footerRight = t.iqrF?.let { "IQR ${fmt(it, 1)}°F" },
                    ) {
                        RawThermalTraceChart(thermal = t)
                    }
                }

                ResearchCardId.RING_BATTERY -> {
                    val b = bundle.battery
                    val heroVal = when {
                        b.estimatedDaysLeft != null -> fmt(b.estimatedDaysLeft, decimals = 1)
                        b.latestPct != null -> "${b.latestPct}%"
                        else -> "—"
                    }
                    val heroUnit = when {
                        b.estimatedDaysLeft != null -> "days left"
                        b.latestPct != null -> "charge"
                        else -> ""
                    }
                    val statusText = when {
                        b.samplesCount == 0 -> "No telemetry (n=0)"
                        b.pctPerDay != null -> "${fmt(b.pctPerDay, 1)}%/day"
                        else -> "Need 1h+ drop (n=${b.samplesCount})"
                    }
                    val statusTone = when {
                        b.latestPct == null -> colors.muted
                        b.latestPct < 15 -> colors.alert
                        b.latestPct < 30 -> colors.bad
                        b.pctPerDay != null -> colors.good
                        else -> colors.muted
                    }
                    ResearchCardShell(
                        tag = "ring health · battery",
                        citation = "Ring Telemetry",
                        heroValue = heroVal,
                        heroUnit = heroUnit,
                        statusBadge = statusText,
                        statusColor = statusTone,
                        subtitle = "Continuous discharge slope & autonomy",
                        sampleCountLabel = "n = ${b.samplesCount} packets",
                        footerRight = b.latestVoltageMv?.let { "$it mV" },
                    ) {
                        BatteryDrainChart(battery = b)
                    }
                }

                ResearchCardId.LN_RMSSD_CORRIDOR -> {
                    val ln = bundle.lnRmssd
                    val displayVal = ln.latestLnRmssd7d ?: ln.latestLnRmssd
                    val statusText = when {
                        ln.state != null -> ln.state
                        ln.validNights < 4 -> "Need 4+ nights (n=${ln.validNights})"
                        else -> "Need 8+ nights (n=${ln.validNights})"
                    }
                    val statusTone = when (ln.state) {
                        "above SWC", "within SWC" -> colors.good
                        "below SWC" -> colors.bad
                        else -> colors.muted
                    }
                    ResearchCardShell(
                        tag = "readiness · ln(rmssd)",
                        citation = "Plews 2013",
                        heroValue = fmt(displayVal, decimals = 2),
                        heroUnit = if (ln.latestLnRmssd7d != null) "7d mean" else "ln ms",
                        statusBadge = statusText,
                        statusColor = statusTone,
                        subtitle = "7-day autonomic trend vs personal SWC band",
                        sampleCountLabel = "n = ${ln.validNights} nights",
                        footerRight = ln.latestHrvCv7d?.let { "CV ${fmt(it, 1)}%" },
                    ) {
                        LnRmssdCorridorChart(corridor = ln)
                    }
                }

                ResearchCardId.EWMA_ACWR -> {
                    val a = bundle.acwr
                    val statusText = a.zone ?: "Need 7+ days (n=${a.observedDays})"
                    val statusTone = acwrZoneColor(a.zone, colors)
                    ResearchCardShell(
                        tag = "workload · ewma acwr",
                        citation = "Gabbett 2016",
                        heroValue = fmt(a.latestAcwr, decimals = 2),
                        heroUnit = "ratio",
                        statusBadge = statusText,
                        statusColor = statusTone,
                        subtitle = "Acute 7d vs chronic 28d step load ratio",
                        sampleCountLabel = "n = ${a.observedDays} days",
                        footerRight = a.activeCalAcwr?.let { "cal ACWR ${fmt(it, 2)}" },
                    ) {
                        AcwrGaugeBar(acwr = a)
                    }
                }

                ResearchCardId.CIRCADIAN_COSINOR -> {
                    val ci = bundle.circadian
                    val fit = ci.cosinor
                    val statusText = when {
                        ci.daysCount == 0 -> "Need 1+ days (n=0)"
                        ci.interdailyStability != null -> "IS ${fmt(ci.interdailyStability, 2)}"
                        ci.daysCount < 3 -> "IS: 3+d (n=${ci.daysCount})"
                        else -> "rhythm fit"
                    }
                    val statusTone = when {
                        ci.interdailyStability != null && ci.interdailyStability >= 0.6 -> colors.good
                        ci.interdailyStability != null -> colors.chart
                        else -> colors.muted
                    }
                    ResearchCardShell(
                        tag = "circadian · cosinor",
                        citation = "Refinetti 2007",
                        heroValue = fit?.let { fmtResearchClockHour(it.acrophaseHour) } ?: "—",
                        heroUnit = "peak",
                        statusBadge = statusText,
                        statusColor = statusTone,
                        subtitle = "24-hour activity rhythm & acrophase fit",
                        sampleCountLabel = "n = ${ci.daysCount} days",
                        footerRight = fit?.rSquared?.let { "R² ${fmt(it, 2)}" },
                    ) {
                        CosinorClockChart(circadian = ci)
                    }
                }

                ResearchCardId.SLEEP_CHRONOBIOLOGY -> {
                    ChronobiologyCard(chrono = bundle.chronobiology)
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 1. Cardiology Poincaré Plot (IBI[n] vs IBI[n+1] + SD1/SD2 Ellipse)
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
fun PoincarePlotChart(
    cardiology: CardiologyHrvSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pairs = cardiology.poincarePairs

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (pairs.isEmpty()) {
            EmptyNote("Waiting for raw beat-to-beat IBI packets from the ring.")
        } else {
            val meanIbi = cardiology.meanIbiMs ?: pairs.map { it.first.toDouble() }.average()
            val sd1 = cardiology.sd1Ms ?: 0.0
            val sd2 = cardiology.sd2Ms ?: 0.0
            val extent = max(sd1, sd2) * 2.2

            var minVal = pairs.minOf { min(it.first, it.second) }.toDouble()
            var maxVal = pairs.maxOf { max(it.first, it.second) }.toDouble()
            if (sd1 > 0.0 || sd2 > 0.0) {
                minVal = min(minVal, meanIbi - extent)
                maxVal = max(maxVal, meanIbi + extent)
            }
            val rawSpan = max(maxVal - minVal, 80.0)
            val domainMin = floor((minVal - rawSpan * 0.08) / 50.0) * 50.0
            val domainMax = (floor((maxVal + rawSpan * 0.08) / 50.0) + 1.0) * 50.0
            val domainSpan = max(domainMax - domainMin, 100.0)

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(212.dp)) {
                    val pad = 8.dp.toPx()
                    val plotW = max(1f, size.width - pad * 2f)
                    val plotH = max(1f, size.height - pad * 2f)

                    fun toScreen(ibiX: Double, ibiY: Double): Offset {
                        val nx = ((ibiX - domainMin) / domainSpan).toFloat().coerceIn(0f, 1f)
                        val ny = ((ibiY - domainMin) / domainSpan).toFloat().coerceIn(0f, 1f)
                        return Offset(pad + nx * plotW, pad + (1f - ny) * plotH)
                    }

                    // Hairline frame & subtle quartiles
                    drawRect(
                        color = colors.rule,
                        topLeft = Offset(pad, pad),
                        size = Size(plotW, plotH),
                        style = Stroke(width = 0.8.dp.toPx()),
                    )
                    for (frac in listOf(0.25f, 0.5f, 0.75f)) {
                        val x = pad + plotW * frac
                        val y = pad + plotH * frac
                        drawLine(
                            color = colors.rule.copy(alpha = 0.45f),
                            start = Offset(x, pad),
                            end = Offset(x, pad + plotH),
                            strokeWidth = 0.5.dp.toPx(),
                        )
                        drawLine(
                            color = colors.rule.copy(alpha = 0.45f),
                            start = Offset(pad, y),
                            end = Offset(pad + plotW, y),
                            strokeWidth = 0.5.dp.toPx(),
                        )
                    }

                    // 45° identity line (IBI[n] == IBI[n+1])
                    drawLine(
                        color = colors.muted.copy(alpha = 0.55f),
                        start = Offset(pad, pad + plotH),
                        end = Offset(pad + plotW, pad),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)),
                    )

                    // Beat-to-beat scatter cloud
                    val dotRadius = 2.0.dp.toPx()
                    val recentStart = max(0, pairs.size - 16)
                    pairs.forEachIndexed { idx, (xMs, yMs) ->
                        val p = toScreen(xMs.toDouble(), yMs.toDouble())
                        val dotColor = if (idx >= recentStart) {
                            colors.ink.copy(alpha = 0.65f)
                        } else {
                            colors.chart.copy(alpha = 0.42f)
                        }
                        drawCircle(color = dotColor, radius = dotRadius, center = p)
                    }

                    // SD1 / SD2 rotated ellipse centered on (meanIbi, meanIbi)
                    if (sd1 > 1.0 && sd2 > 1.0) {
                        val steps = 72
                        val ellipsePath = Path()
                        for (k in 0..steps) {
                            val theta = 2.0 * PI * k / steps
                            val u = sd2 * cos(theta) // along identity axis
                            val v = sd1 * sin(theta) // perpendicular to identity axis
                            val dx = meanIbi + (u - v) * INV_SQRT2
                            val dy = meanIbi + (u + v) * INV_SQRT2
                            val pt = toScreen(dx, dy)
                            if (k == 0) ellipsePath.moveTo(pt.x, pt.y) else ellipsePath.lineTo(pt.x, pt.y)
                        }
                        ellipsePath.close()
                        drawPath(ellipsePath, colors.good.copy(alpha = 0.11f))
                        drawPath(
                            ellipsePath,
                            colors.good.copy(alpha = 0.85f),
                            style = Stroke(width = 1.4.dp.toPx()),
                        )

                        // SD2 axis (long-term) & SD1 axis (parasympathetic short-term)
                        val sd2A = toScreen(meanIbi - sd2 * INV_SQRT2, meanIbi - sd2 * INV_SQRT2)
                        val sd2B = toScreen(meanIbi + sd2 * INV_SQRT2, meanIbi + sd2 * INV_SQRT2)
                        val sd1A = toScreen(meanIbi + sd1 * INV_SQRT2, meanIbi - sd1 * INV_SQRT2)
                        val sd1B = toScreen(meanIbi - sd1 * INV_SQRT2, meanIbi + sd1 * INV_SQRT2)
                        drawLine(colors.good.copy(alpha = 0.65f), sd2A, sd2B, strokeWidth = 1.0.dp.toPx())
                        drawLine(colors.good.copy(alpha = 0.90f), sd1A, sd1B, strokeWidth = 1.2.dp.toPx())
                    }

                    // Center mean marker
                    val center = toScreen(meanIbi, meanIbi)
                    drawCircle(color = colors.ink, radius = 2.8.dp.toPx(), center = center)
                }
            }

            // Crisp axis min/max bounds
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${domainMin.roundToInt()} ms",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.muted,
                )
                Text(
                    text = "IBI[n] vs IBI[n+1] · SD1 ${fmt(cardiology.sd1Ms, 1)} / SD2 ${fmt(cardiology.sd2Ms, 1)}",
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.ink2,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${domainMax.roundToInt()} ms",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.muted,
                )
            }
        }

        val siTone = when (cardiology.stressZone) {
            "low strain", "normal" -> colors.good
            "elevated" -> colors.bad
            "high stress" -> colors.alert
            else -> colors.ink
        }
        ResearchReadoutRow(
            items = listOf(
                Triple(fmt(cardiology.rmssdMs, 1), "rmssd ms", colors.ink),
                Triple(fmt(cardiology.sdnnMs, 1), "sdnn ms", colors.ink),
                Triple(cardiology.pnn50Pct?.let { "${fmt(it, 1)}%" } ?: "—", "pnn50", colors.ink),
                Triple(fmt(cardiology.baevskyStressIndex, 0), "stress si", siTone),
            ),
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 2. Continuous Raw Skin Temperature Trace (°F)
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
fun RawThermalTraceChart(
    thermal: RawThermalSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val trace = thermal.traceF

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (trace.isEmpty()) {
            EmptyNote("No continuous ring temperature packets recorded yet.")
        } else {
            val lo = thermal.minF ?: trace.minOf { it.second }
            val hi = thermal.maxF ?: trace.maxOf { it.second }
            val span = max(hi - lo, 1.0)
            val padDom = span * 0.14
            val domLo = lo - padDom
            val domSpan = max((hi + padDom) - domLo, 1.0)

            Canvas(modifier = Modifier.fillMaxWidth().height(114.dp)) {
                val inset = 6.dp.toPx()
                val chartW = max(1f, size.width - inset * 2f)
                val chartH = max(1f, size.height - inset * 2f)

                drawResearchGrid(colors.rule)

                fun yFor(tempF: Double): Float {
                    val norm = ((tempF - domLo) / domSpan).toFloat().coerceIn(0f, 1f)
                    return inset + chartH * (1f - norm)
                }

                // Dashed median °F line
                thermal.medianF?.takeIf { it.isFinite() }?.let { med ->
                    val yMed = yFor(med)
                    drawLine(
                        color = colors.muted.copy(alpha = 0.65f),
                        start = Offset(inset, yMed),
                        end = Offset(inset + chartW, yMed),
                        strokeWidth = 1.0.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                if (trace.size == 1) {
                    val pt = Offset(inset + chartW * 0.5f, yFor(trace[0].second))
                    drawCircle(color = colors.ink, radius = 3.2.dp.toPx(), center = pt)
                } else {
                    val tMin = trace.first().first
                    val tSpan = max(1L, trace.last().first - tMin)
                    val useTimeAxis = trace.last().first > tMin
                    val pts = trace.mapIndexed { idx, (ts, tempF) ->
                        val frac = if (useTimeAxis) {
                            (ts - tMin).toFloat() / tSpan.toFloat()
                        } else {
                            idx.toFloat() / (trace.size - 1).toFloat()
                        }
                        Offset(inset + chartW * frac, yFor(tempF))
                    }

                    val curve = monotonePath(pts)
                    val area = Path().apply {
                        addPath(curve)
                        lineTo(pts.last().x, inset + chartH)
                        lineTo(pts.first().x, inset + chartH)
                        close()
                    }
                    drawPath(area, colors.chart.copy(alpha = 0.11f))
                    drawPath(
                        curve,
                        colors.ink.copy(alpha = 0.88f),
                        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawCircle(color = colors.ink, radius = 3.0.dp.toPx(), center = pts.last())
                }
            }
        }

        ResearchReadoutRow(
            items = listOf(
                Triple(thermal.minF?.let { "${fmt(it, 1)}°F" } ?: "—", "min", colors.ink2),
                Triple(thermal.medianF?.let { "${fmt(it, 1)}°F" } ?: "—", "median", colors.ink),
                Triple(thermal.maxF?.let { "${fmt(it, 1)}°F" } ?: "—", "max", colors.ink2),
                Triple(thermal.iqrF?.let { "${fmt(it, 1)}°F" } ?: "—", "iqr", colors.ink2),
            ),
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 3. Ring Battery % & Voltage Step Chart + Drain Forecast
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
fun BatteryDrainChart(
    battery: BatteryForecastSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val trace = battery.trace
    val accent = when {
        battery.latestPct == null -> colors.chart
        battery.latestPct < 15 -> colors.alert
        battery.latestPct < 30 -> colors.bad
        else -> colors.good
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (trace.isEmpty()) {
            EmptyNote("No battery telemetry packets decoded from the ring yet.")
        } else {
            Canvas(modifier = Modifier.fillMaxWidth().height(106.dp)) {
                val inset = 6.dp.toPx()
                val chartW = max(1f, size.width - inset * 2f)
                val chartH = max(1f, size.height - inset * 2f)

                // Horizontal reference grid at 100%, 50%, 20%
                for (pctRef in listOf(100f, 50f, 20f)) {
                    val y = inset + chartH * (1f - pctRef / 100f)
                    val refColor = if (pctRef == 20f) colors.bad.copy(alpha = 0.40f) else colors.rule.copy(alpha = 0.50f)
                    drawLine(
                        color = refColor,
                        start = Offset(inset, y),
                        end = Offset(inset + chartW, y),
                        strokeWidth = 0.7.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                    )
                }

                val tMin = trace.first().unixSec
                val tMax = trace.last().unixSec
                val useTimeAxis = tMax > tMin
                val tSpan = max(1L, tMax - tMin)

                fun xFor(idx: Int, ts: Long): Float {
                    if (trace.size == 1) return inset + chartW * 0.5f
                    val frac = if (useTimeAxis) {
                        (ts - tMin).toFloat() / tSpan.toFloat()
                    } else {
                        idx.toFloat() / (trace.size - 1).toFloat()
                    }
                    return inset + chartW * frac
                }

                fun yPct(pct: Int): Float =
                    inset + chartH * (1f - (pct.coerceIn(0, 100) / 100f))

                // Optional voltage overlay (3500..4250 mV)
                val mvSamples = trace.mapIndexedNotNull { idx, s ->
                    s.voltageMv?.takeIf { it > 0 }?.let { mv ->
                        val norm = ((mv - 3500f) / 750f).coerceIn(0f, 1f)
                        Offset(xFor(idx, s.unixSec), inset + chartH * (1f - norm))
                    }
                }
                if (mvSamples.size >= 2) {
                    val mvPath = Path().apply {
                        moveTo(mvSamples[0].x, mvSamples[0].y)
                        for (i in 1 until mvSamples.size) lineTo(mvSamples[i].x, mvSamples[i].y)
                    }
                    drawPath(
                        mvPath,
                        colors.muted.copy(alpha = 0.45f),
                        style = Stroke(
                            width = 1.0.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
                        ),
                    )
                }

                // Battery % step line
                if (trace.size == 1) {
                    drawCircle(
                        color = accent,
                        radius = 3.4.dp.toPx(),
                        center = Offset(xFor(0, trace[0].unixSec), yPct(trace[0].pct)),
                    )
                } else {
                    val stepLine = Path()
                    val stepArea = Path()
                    val firstX = xFor(0, trace[0].unixSec)
                    val firstY = yPct(trace[0].pct)
                    stepLine.moveTo(firstX, firstY)
                    stepArea.moveTo(firstX, inset + chartH)
                    stepArea.lineTo(firstX, firstY)

                    var prevY = firstY
                    for (i in 1 until trace.size) {
                        val xi = xFor(i, trace[i].unixSec)
                        val yi = yPct(trace[i].pct)
                        // Horizontal hold then vertical step
                        stepLine.lineTo(xi, prevY)
                        stepLine.lineTo(xi, yi)
                        stepArea.lineTo(xi, prevY)
                        stepArea.lineTo(xi, yi)
                        prevY = yi
                    }
                    val lastX = xFor(trace.lastIndex, trace.last().unixSec)
                    stepArea.lineTo(lastX, inset + chartH)
                    stepArea.close()

                    drawPath(stepArea, accent.copy(alpha = 0.10f))
                    drawPath(
                        stepLine,
                        accent.copy(alpha = 0.90f),
                        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Miter),
                    )
                    drawCircle(color = accent, radius = 3.2.dp.toPx(), center = Offset(lastX, prevY))
                }
            }
        }

        ResearchReadoutRow(
            items = listOf(
                Triple(battery.latestPct?.let { "$it%" } ?: "—", "charge", accent),
                Triple(battery.latestVoltageMv?.let { "$it mV" } ?: "—", "voltage", colors.ink2),
                Triple(battery.pctPerDay?.let { "${fmt(it, 1)}%/d" } ?: "—", "drain", colors.ink),
                Triple(battery.estimatedDaysLeft?.let { "${fmt(it, 1)} d" } ?: "—", "est. left", colors.ink),
            ),
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 4. Sports Science ln(RMSSD) & ±0.5 SD SWC Corridor (Plews et al. 2013)
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
fun LnRmssdCorridorChart(
    corridor: LnRmssdCorridorSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val recent = corridor.points.takeLast(30)
    val curveTone = when (corridor.state) {
        "above SWC" -> colors.good
        "below SWC" -> colors.bad
        else -> colors.ink
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (recent.isEmpty()) {
            EmptyNote("No nocturnal HRV nights available yet for ln(RMSSD) tracking.")
        } else {
            val allVals = ArrayList<Double>()
            for (p in recent) {
                allVals.add(p.lnRmssd)
                p.lnRmssd7d?.let { allVals.add(it) }
                p.swcLow?.let { allVals.add(it) }
                p.swcHigh?.let { allVals.add(it) }
            }
            val lo = allVals.min()
            val hi = allVals.max()
            val span = max(hi - lo, 0.25)
            val domLo = lo - span * 0.14
            val domSpan = max((hi + span * 0.14) - domLo, 0.25)

            Canvas(modifier = Modifier.fillMaxWidth().height(126.dp)) {
                val inset = 8.dp.toPx()
                val chartW = max(1f, size.width - inset * 2f)
                val chartH = max(1f, size.height - inset * 2f)

                drawResearchGrid(colors.rule)

                fun xFor(idx: Int): Float =
                    if (recent.size == 1) inset + chartW * 0.5f
                    else inset + chartW * idx.toFloat() / (recent.size - 1).toFloat()

                fun yFor(v: Double): Float {
                    val norm = ((v - domLo) / domSpan).toFloat().coerceIn(0f, 1f)
                    return inset + chartH * (1f - norm)
                }

                // Shaded ±0.5 SD SWC corridor band across contiguous segments
                val bandIndices = recent.indices.filter {
                    recent[it].swcLow != null && recent[it].swcHigh != null
                }
                if (bandIndices.size >= 2) {
                    val bandPath = Path()
                    val upperPath = Path()
                    val lowerPath = Path()
                    bandIndices.forEachIndexed { k, idx ->
                        val x = xFor(idx)
                        val yHi = yFor(recent[idx].swcHigh!!)
                        val yLo = yFor(recent[idx].swcLow!!)
                        if (k == 0) {
                            bandPath.moveTo(x, yHi)
                            upperPath.moveTo(x, yHi)
                            lowerPath.moveTo(x, yLo)
                        } else {
                            bandPath.lineTo(x, yHi)
                            upperPath.lineTo(x, yHi)
                            lowerPath.lineTo(x, yLo)
                        }
                    }
                    for (k in bandIndices.indices.reversed()) {
                        val idx = bandIndices[k]
                        bandPath.lineTo(xFor(idx), yFor(recent[idx].swcLow!!))
                    }
                    bandPath.close()

                    drawPath(bandPath, colors.good.copy(alpha = 0.13f))
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                    drawPath(upperPath, colors.good.copy(alpha = 0.45f), style = Stroke(0.9.dp.toPx(), pathEffect = dash))
                    drawPath(lowerPath, colors.good.copy(alpha = 0.45f), style = Stroke(0.9.dp.toPx(), pathEffect = dash))
                } else if (bandIndices.size == 1) {
                    val idx = bandIndices[0]
                    val yHi = yFor(recent[idx].swcHigh!!)
                    val yLo = yFor(recent[idx].swcLow!!)
                    drawRect(
                        color = colors.good.copy(alpha = 0.13f),
                        topLeft = Offset(inset, min(yHi, yLo)),
                        size = Size(chartW, max(2f, abs(yLo - yHi))),
                    )
                }

                // Daily ln(RMSSD) dots
                val dotR = 2.4.dp.toPx()
                recent.forEachIndexed { idx, p ->
                    drawCircle(
                        color = colors.chart.copy(alpha = 0.52f),
                        radius = dotR,
                        center = Offset(xFor(idx), yFor(p.lnRmssd)),
                    )
                }

                // 7-day rolling ln(RMSSD) curve
                val rollingPts = recent.mapIndexedNotNull { idx, p ->
                    p.lnRmssd7d?.let { Offset(xFor(idx), yFor(it)) }
                }
                if (rollingPts.size >= 2) {
                    val path = monotonePath(rollingPts)
                    drawPath(
                        path,
                        curveTone.copy(alpha = 0.92f),
                        style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawCircle(color = curveTone, radius = 3.2.dp.toPx(), center = rollingPts.last())
                } else if (rollingPts.size == 1) {
                    drawCircle(color = curveTone, radius = 3.2.dp.toPx(), center = rollingPts[0])
                }
            }
        }

        val swcBandText = if (corridor.latestSwcLow != null && corridor.latestSwcHigh != null) {
            "${fmt(corridor.latestSwcLow, 2)}–${fmt(corridor.latestSwcHigh, 2)}"
        } else {
            "—"
        }

        ResearchReadoutRow(
            items = listOf(
                Triple(fmt(corridor.latestLnRmssd, 2), "latest ln", colors.ink),
                Triple(fmt(corridor.latestLnRmssd7d, 2), "7d mean", curveTone),
                Triple(corridor.latestHrvCv7d?.let { "${fmt(it, 1)}%" } ?: "—", "hrv cv%", colors.ink2),
                Triple(swcBandText, "swc band", colors.ink2),
            ),
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 5. EWMA Acute:Chronic Workload Ratio Gauge (0.0 → 2.0)
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
fun AcwrGaugeBar(
    acwr: AcwrSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val markerColor = acwrZoneColor(acwr.zone, colors)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(50.dp)) {
            val inset = 6.dp.toPx()
            val barW = max(1f, size.width - inset * 2f)
            val barTop = 14.dp.toPx()
            val barH = 18.dp.toPx()
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            fun xRatio(r: Double): Float =
                inset + barW * (r.coerceIn(0.0, 2.0) / 2.0).toFloat()

            // Base track
            drawRoundRect(
                color = colors.rule.copy(alpha = 0.55f),
                topLeft = Offset(inset, barTop),
                size = Size(barW, barH),
                cornerRadius = corner,
            )

            // Sweet spot: 0.8 – 1.3 (green)
            val x08 = xRatio(0.8)
            val x13 = xRatio(1.3)
            drawRect(
                color = colors.good.copy(alpha = 0.28f),
                topLeft = Offset(x08, barTop),
                size = Size(x13 - x08, barH),
            )
            drawLine(colors.good, Offset(x08, barTop), Offset(x13, barTop), strokeWidth = 1.4.dp.toPx())
            drawLine(colors.good, Offset(x08, barTop + barH), Offset(x13, barTop + barH), strokeWidth = 1.4.dp.toPx())

            // Caution: 1.3 – 1.5 (amber/orange)
            val x15 = xRatio(1.5)
            drawRect(
                color = colors.bad.copy(alpha = 0.24f),
                topLeft = Offset(x13, barTop),
                size = Size(x15 - x13, barH),
            )

            // Spike: 1.5 – 2.0 (alert red)
            val x20 = xRatio(2.0)
            drawRect(
                color = colors.alert.copy(alpha = 0.24f),
                topLeft = Offset(x15, barTop),
                size = Size(x20 - x15, barH),
            )

            // Crisp threshold ticks
            for (tick in listOf(0.8, 1.0, 1.3, 1.5)) {
                val tx = xRatio(tick)
                val alpha = if (tick == 1.0) 0.55f else 0.75f
                drawLine(
                    color = colors.ink2.copy(alpha = alpha),
                    start = Offset(tx, barTop - 3.dp.toPx()),
                    end = Offset(tx, barTop + barH + 3.dp.toPx()),
                    strokeWidth = if (tick == 1.0) 0.8.dp.toPx() else 1.0.dp.toPx(),
                )
            }

            // Current ACWR needle & dot
            acwr.latestAcwr?.takeIf { it.isFinite() }?.let { ratio ->
                val mx = xRatio(ratio)
                drawLine(
                    color = markerColor,
                    start = Offset(mx, barTop - 8.dp.toPx()),
                    end = Offset(mx, barTop + barH + 7.dp.toPx()),
                    strokeWidth = 2.0.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = colors.paper,
                    radius = 5.2.dp.toPx(),
                    center = Offset(mx, barTop + barH / 2f),
                )
                drawCircle(
                    color = markerColor,
                    radius = 3.8.dp.toPx(),
                    center = Offset(mx, barTop + barH / 2f),
                )
            }
        }

        // Scale axis labels
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (label in listOf("0.0", "0.8", "1.3", "1.5", "2.0")) {
                Text(
                    text = label,
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = if (label == "0.8" || label == "1.3") colors.good else colors.muted,
                )
            }
        }

        ResearchReadoutRow(
            items = listOf(
                Triple(fmtResearchSteps(acwr.latestAcuteSteps), "acute 7d", colors.ink),
                Triple(fmtResearchSteps(acwr.latestChronicSteps), "chronic 28d", colors.ink2),
                Triple(fmt(acwr.activeCalAcwr, 2), "cal acwr", colors.ink2),
            ),
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 6. 24-Hour Circadian Cosinor Clock & IS / IV Readouts
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
fun CosinorClockChart(
    circadian: CircadianBiomarkersSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val observed = circadian.observedHourly
    val fit = circadian.cosinor

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (observed.size != 24 || fit == null) {
            EmptyNote("Need at least one full 24-hour activity profile to fit circadian cosinor.")
        } else {
            val peakObs = observed.max()
            val peakFit = fit.mesor + fit.amplitude
            val yMax = max(max(peakObs, peakFit) * 1.14, 0.5)
            val yMin = min(0.0, min(observed.min(), fit.mesor - fit.amplitude))
            val ySpan = max(yMax - yMin, 0.5)

            Canvas(modifier = Modifier.fillMaxWidth().height(128.dp)) {
                val inset = 6.dp.toPx()
                val chartW = max(1f, size.width - inset * 2f)
                val chartH = max(1f, size.height - inset * 2f)

                drawResearchGrid(colors.rule)

                fun xHour(hour: Double): Float =
                    inset + chartW * (hour / 24.0).toFloat().coerceIn(0f, 1f)

                fun yVal(v: Double): Float {
                    val norm = ((v - yMin) / ySpan).toFloat().coerceIn(0f, 1f)
                    return inset + chartH * (1f - norm)
                }

                // 24 observed hourly bars
                val barSlotW = chartW / 24f
                val barW = max(2f, barSlotW * 0.62f)
                val zeroY = yVal(0.0)
                for (h in 0 until 24) {
                    val topY = yVal(observed[h])
                    val leftX = inset + h * barSlotW + (barSlotW - barW) / 2f
                    drawRect(
                        color = colors.chart.copy(alpha = 0.30f),
                        topLeft = Offset(leftX, min(topY, zeroY)),
                        size = Size(barW, max(1f, abs(zeroY - topY))),
                    )
                }

                // Dashed MESOR horizontal line
                val mesorY = yVal(fit.mesor)
                drawLine(
                    color = colors.muted.copy(alpha = 0.60f),
                    start = Offset(inset, mesorY),
                    end = Offset(inset + chartW, mesorY),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )

                // Smooth fitted cosine curve sampled at 96 points across 0..24h
                val omega = 2.0 * PI / 24.0
                val curve = Path()
                val steps = 96
                for (k in 0..steps) {
                    val t = 24.0 * k / steps
                    val y = fit.mesor + fit.amplitude * cos(omega * (t - fit.acrophaseHour))
                    val px = xHour(t)
                    val py = yVal(y)
                    if (k == 0) curve.moveTo(px, py) else curve.lineTo(px, py)
                }
                drawPath(
                    curve,
                    colors.ink.copy(alpha = 0.92f),
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Vertical Acrophase peak marker
                val peakX = xHour(fit.acrophaseHour)
                val peakY = yVal(fit.mesor + fit.amplitude)
                drawLine(
                    color = colors.good.copy(alpha = 0.75f),
                    start = Offset(peakX, peakY),
                    end = Offset(peakX, inset + chartH),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f)),
                )
                drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = Offset(peakX, peakY))
                drawCircle(color = colors.good, radius = 3.2.dp.toPx(), center = Offset(peakX, peakY))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (lbl in listOf("00h", "06h", "12h", "18h", "24h")) {
                    Text(text = lbl, fontFamily = Obs.mono, fontSize = 9.sp, color = colors.muted)
                }
            }
        }

        ResearchReadoutRow(
            items = listOf(
                Triple(fmt(fit?.amplitude, 2), "amplitude", colors.ink),
                Triple(fmt(fit?.rSquared, 2), "r² fit", colors.ink2),
                Triple(fmt(circadian.interdailyStability, 2), "is (0–1)", colors.ink),
                Triple(fmt(circadian.intradailyVariability, 2), "iv", colors.ink2),
            ),
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 7. Sleep Chronobiology Card (Phillips SRI 0–100 Bar + Wittmann Social Jetlag)
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
fun ChronobiologyCard(
    chrono: SleepChronobiologySummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val sriTone = when {
        chrono.sriScore == null -> colors.muted
        chrono.sriScore >= 75.0 -> colors.good
        chrono.sriScore >= 60.0 -> colors.chart
        else -> colors.bad
    }
    val statusText = when {
        chrono.sriState != null -> chrono.sriState
        else -> "Need 3+ nights (n=${chrono.nightsCount})"
    }

    ResearchCardShell(
        tag = "chronobiology · sri",
        citation = "Phillips 2017",
        heroValue = fmt(chrono.sriScore, decimals = 0),
        heroUnit = "/ 100 SRI",
        statusBadge = statusText,
        statusColor = sriTone,
        subtitle = "24h sleep-wake regularity & weekend midpoint shift",
        sampleCountLabel = "n = ${chrono.nightsCount} nights (${chrono.weekdayCount} wk / ${chrono.weekendCount} we)",
        footerRight = chrono.socialJetlagMin?.let { "SJL ${fmtMinutes(it)}" } ?: "Wittmann 2006",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // SRI 0..100 horizontal bar
            Canvas(modifier = Modifier.fillMaxWidth().height(28.dp)) {
                val inset = 4.dp.toPx()
                val barW = max(1f, size.width - inset * 2f)
                val barH = 12.dp.toPx()
                val barTop = (size.height - barH) / 2f
                val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

                drawRoundRect(
                    color = colors.rule.copy(alpha = 0.65f),
                    topLeft = Offset(inset, barTop),
                    size = Size(barW, barH),
                    cornerRadius = corner,
                )

                // Clinical reference ticks at 60, 75, 85
                for (mark in listOf(60f, 75f, 85f)) {
                    val mx = inset + barW * (mark / 100f)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.45f),
                        start = Offset(mx, barTop - 3.dp.toPx()),
                        end = Offset(mx, barTop + barH + 3.dp.toPx()),
                        strokeWidth = 0.9.dp.toPx(),
                    )
                }

                chrono.sriScore?.takeIf { it.isFinite() }?.let { score ->
                    val frac = (score / 100.0).toFloat().coerceIn(0f, 1f)
                    val fillW = max(2f, barW * frac)
                    drawRoundRect(
                        color = sriTone.copy(alpha = 0.85f),
                        topLeft = Offset(inset, barTop),
                        size = Size(fillW, barH),
                        cornerRadius = corner,
                    )
                    drawCircle(
                        color = colors.paper,
                        radius = 4.5.dp.toPx(),
                        center = Offset(inset + fillW, barTop + barH / 2f),
                    )
                    drawCircle(
                        color = sriTone,
                        radius = 3.2.dp.toPx(),
                        center = Offset(inset + fillW, barTop + barH / 2f),
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (lbl in listOf("0", "60", "75", "85", "100")) {
                    Text(
                        text = lbl,
                        fontFamily = Obs.mono,
                        fontSize = 9.sp,
                        color = if (lbl == "75" || lbl == "85") colors.good else colors.muted,
                    )
                }
            }

            val sjlTone = when {
                chrono.socialJetlagMin == null -> colors.ink2
                chrono.socialJetlagMin <= 45.0 -> colors.good
                chrono.socialJetlagMin <= 90.0 -> colors.chart
                else -> colors.bad
            }
            ResearchReadoutRow(
                items = listOf(
                    Triple(fmtMinutes(chrono.socialJetlagMin), "jetlag", sjlTone),
                    Triple(chrono.weekdayMidpointHour?.let(::fmtResearchClockHour) ?: "—", "wkday mid", colors.ink2),
                    Triple(chrono.weekendMidpointHour?.let(::fmtResearchClockHour) ?: "—", "wkend mid", colors.ink2),
                ),
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// Shared Quiet Ink Card Shell & Formatting Helpers
// ═══════════════════════════════════════════════════════════════════════════════════════

@Composable
private fun ResearchCardShell(
    tag: String,
    citation: String,
    heroValue: String,
    heroUnit: String,
    statusBadge: String,
    statusColor: Color,
    subtitle: String,
    sampleCountLabel: String,
    footerRight: String? = null,
    modifier: Modifier = Modifier,
    chartContent: @Composable () -> Unit,
) {
    val colors = Obs.colors

    Column(
        modifier = modifier
            .fillMaxWidth()
            .obsCard(padding = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Header: Category Tag + Citation Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag(tag, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            CitationPill(citation)
        }

        // 2. Hero Value + Semantic/Sufficiency Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = heroValue,
                    fontFamily = Obs.mono,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false,
                )
                if (heroUnit.isNotEmpty()) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = heroUnit,
                        modifier = Modifier.padding(bottom = 3.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.ink2,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            StatusPill(text = statusBadge, color = statusColor)
        }

        // 3. One short plain-English subtitle
        Text(
            text = subtitle,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            color = colors.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        // 4. Visual Chart + Compact Readouts
        chartContent()

        // 5. Hairline + Exact Sample Count Footer
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(colors.rule.copy(alpha = 0.7f)),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = sampleCountLabel,
                modifier = Modifier.weight(1f),
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (footerRight != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = footerRight,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun CitationPill(text: String) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(4.dp)
    Text(
        text = text,
        modifier = Modifier
            .border(BorderStroke(0.75.dp, colors.rule), shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = colors.muted,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun StatusPill(text: String, color: Color) {
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = text,
        modifier = Modifier
            .background(color.copy(alpha = 0.11f), shape)
            .border(BorderStroke(0.75.dp, color.copy(alpha = 0.35f)), shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun ResearchReadoutRow(items: List<Triple<String, String, Color>>) {
    val colors = Obs.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((value, caption, accent) in items) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = value,
                    fontFamily = Obs.mono,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = accent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = caption.uppercase(),
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    letterSpacing = 0.8.sp,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun DrawScope.drawResearchGrid(ruleColor: Color) {
    val stroke = 0.5.dp.toPx()
    for (f in listOf(0.08f, 0.50f, 0.92f)) {
        val y = size.height * f
        drawLine(
            color = ruleColor.copy(alpha = 0.45f),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = stroke,
        )
    }
}

private fun acwrZoneColor(zone: String?, colors: ObsColors): Color = when (zone) {
    "sweet spot" -> colors.good
    "caution" -> colors.bad
    "spike" -> colors.alert
    "underload" -> colors.chart
    else -> colors.muted
}

private fun fmtResearchClockHour(hour: Double): String {
    if (!hour.isFinite()) return "—"
    val totalMin = ((((hour % 24.0) + 24.0) % 24.0) * 60.0).roundToInt() % 1440
    return "%02d:%02d".format(totalMin / 60, totalMin % 60)
}

private fun fmtResearchSteps(steps: Double?): String {
    if (steps == null || !steps.isFinite()) return "—"
    return if (steps >= 10_000.0) "%.1fk".format(steps / 1000.0) else "${steps.roundToInt()}"
}
