package md.thomas.openoura.cards.links

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The 13 DomainCard composables for the Links domain.
 * Every card wraps its pure-JVM engine output in the shared [DomainCard] frame with honest sample
 * gates, US Imperial display units, Quiet Ink Canvas visuals, and published method citations.
 */

private fun fmtCompactSteps(v: Double): String = when {
    abs(v) >= 10_000.0 -> "%.1fk".format(v / 1000.0)
    abs(v) >= 1_000.0 -> "%.1fk".format(v / 1000.0)
    else -> "${v.roundToInt()}"
}

private fun fmtSignedSteps(v: Double?): String {
    if (v == null || !v.isFinite()) return "—"
    val clean = if (abs(v) < 1e-9) 0.0 else v
    val sign = if (clean >= 0.0) "+" else "-"
    val mag = abs(clean)
    return if (mag >= 1000.0) "$sign%.1fk".format(mag / 1000.0) else "$sign${mag.roundToInt()}"
}

private fun fmtSignedMinutes(v: Double?): String {
    if (v == null || !v.isFinite()) return "—"
    val clean = if (abs(v) < 1e-9) 0.0 else v
    val sign = if (clean >= 0.0) "+" else "-"
    return "$sign${abs(clean).roundToInt()}m"
}

// ── Section 1: Overview ─────────────────────────────────────────────────────────────────────

@Composable
fun StrongestLinksCard(result: StrongestLinksResult, modifier: Modifier = Modifier) {
    val top = result.rankedLinks.firstOrNull()
    val headline = top?.let { item ->
        val rho = item.spearmanRho ?: item.pearsonR
        if (rho != null) "rho ${fmtSigned(rho, 2)}" else null
    }
    DomainCard(
        title = "Strongest Links",
        question = "Which pairs of your metrics move together most reliably?",
        state = result.state,
        source = "summary.nights (wakeYmd, hrv_ms, rhr, in_bed_h, skin_temp, efficiency, start) and summary.activity_daily (steps, active_kcal)",
        method = "Tests 12 metric pairs with at least 5 shared days using Spearman rho, Pearson r, and two sided p values, then adjusts for multiple testing with Benjamini-Hochberg false discovery rate (FDR). Verified links (q < 0.10) rank first, followed by strongest rho.",
        citation = "Benjamini & Hochberg 1995",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatRow(
                listOf(
                    "tested" to "${result.testedCount} pairs",
                    "fdr<0.10" to "${result.fdrVerifiedCount}",
                    "max n" to "${result.maxPairN}",
                )
            )
            RankedLinksChart(result)
        }
    }
}

@Composable
fun CorrelationMatrixCard(result: CorrelationMatrixResult, modifier: Modifier = Modifier) {
    val headline = result.strongestPair?.let { "${it.rowLabel}/${it.colLabel} ${fmtSigned(it.rho, 2)}" }
    DomainCard(
        title = "Correlation Matrix",
        question = "How do your eight daily sleep, heart, temperature, and activity metrics relate?",
        state = result.state,
        source = "summary.nights (hrv_ms, rhr, in_bed_h, efficiency, skin_temp in °F vs median, bedtime) and summary.activity_daily (steps, active_kcal) matched by wake date",
        method = "Builds an 8 by 8 grid of Spearman rank correlations on calendar wake date D. Each cell needs at least 5 shared days; metrics without enough readings (such as efficiency without sleep stages) stay blank without holding back other pairs.",
        citation = "Spearman 1904",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatRow(
                listOf(
                    "ready cells" to "${result.readyOffDiagonalPairs}/28",
                    "max n" to "${result.maxOffDiagonalN}d",
                    "strongest" to (result.strongestPair?.let { "${it.rowLabel}/${it.colLabel}" } ?: "—"),
                )
            )
            CorrelationMatrixHeatmap(result)
        }
    }
}

// ── Section 2: Drivers ──────────────────────────────────────────────────────────────────────

@Composable
fun ActivityRecoveryCard(result: ActivityToRecoveryResult, modifier: Modifier = Modifier) {
    val stats = result.primaryToHrv
    val headline = result.slopeHrvPerUnit?.let { "${fmtSigned(it, 1)} ms" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Activity and Recovery",
        question = "Does moving more during the day lift or drain tonight's HRV?",
        state = result.state,
        source = "summary.activity_daily (day D steps, active_kcal) paired with summary.nights waking on D+1 (hrv_ms, rhr)",
        method = "Pairs daytime movement on day D with the sleep ending on morning D+1 so daytime load comes before tonight's recovery. Fits a straight trend line (ms HRV per ${result.slopeUnitLabel}) alongside Spearman rho and Pearson r with a 95% Fisher z confidence interval.",
        citation = "Fisher 1921; Plews 2013",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DriverScatterChart(
                points = result.points,
                ols = stats.ols,
                xAxisLabel = result.primaryXLabel,
                yAxisUnit = "HRV ms",
                xFormatter = { if (result.primaryXLabel == "Steps") fmtCompactSteps(it) else "${it.roundToInt()}" },
                yFormatter = { "${it.roundToInt()}" },
                pearsonR = stats.pearsonR,
            )
            StatRow(
                listOf(
                    "slope/${result.slopeUnitLabel}" to (result.slopeHrvPerUnit?.let { "${fmtSigned(it, 1)} ms" } ?: "—"),
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "steps->rhr" to (result.slopeRhrPer1kSteps?.let { "${fmtSigned(it, 2)} bpm/1k" } ?: "—"),
                    "cal->hrv rho" to fmtSigned(result.calToHrv.spearmanRho, 2),
                    "n pairs" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun ActivitySleepCard(result: ActivityToSleepResult, modifier: Modifier = Modifier) {
    val stats = result.primaryToSleep
    val headline = result.sleepMinPerUnit?.let { fmtSignedMinutes(it) }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Activity and Sleep",
        question = "Do more active days lead to longer or more efficient sleep that night?",
        state = result.state,
        source = "summary.activity_daily (day D active_kcal, steps) and summary.activity_profile (MET-min), paired with summary.nights waking on D+1 (in_bed_h, efficiency)",
        method = "Matches daytime effort on day D with that evening's sleep (wake date D+1) to estimate how many sleep minutes change per ${result.slopeUnitLabel}. Reports the linear slope, Spearman rho, Pearson r (95% Fisher z CI), and a sleep efficiency check when staging data exists.",
        citation = "Kline 2014; Fisher 1921",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DriverScatterChart(
                points = result.points,
                ols = stats.ols,
                xAxisLabel = result.primaryXLabel,
                yAxisUnit = "sleep h",
                xFormatter = { if (result.primaryXLabel == "Steps") fmtCompactSteps(it) else "${it.roundToInt()}" },
                yFormatter = { "%.1f".format(it) },
                pearsonR = stats.pearsonR,
            )
            StatRow(
                listOf(
                    "slope/${result.slopeUnitLabel}" to fmtSignedMinutes(result.sleepMinPerUnit),
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "steps->slp" to fmtSigned(result.stepsToSleep.spearmanRho, 2),
                    "cal->eff" to (if (result.activeToEfficiency.n >= MIN_LINK_PAIRS) fmtSigned(result.activeToEfficiency.spearmanRho, 2) else "no staging"),
                    "n pairs" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun BedtimeRecoveryCard(result: BedtimeToRecoveryResult, modifier: Modifier = Modifier) {
    val stats = result.bedtimeToHrv
    val headline = result.hrvMsPerLaterHour?.let { "${fmtSigned(it, 1)} ms/h" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Bedtime and Recovery",
        question = "Does going to bed later hurt tonight's HRV or cut sleep shorter?",
        state = result.state,
        source = "summary.nights (bedtime wrapped across midnight, hrv_ms, in_bed_h, rhr) on the same night",
        method = "Keeps bedtimes continuous across midnight (so 23:30 and 00:30 sit an hour apart) and tracks how HRV, time in bed, and resting HR shift for each hour later you turn in, reporting linear slopes, Spearman rho, and Pearson r (95% Fisher z CI).",
        citation = "Werner 2015; Fisher 1921",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DriverScatterChart(
                points = result.points,
                ols = stats.ols,
                xAxisLabel = "Bedtime",
                yAxisUnit = "HRV ms",
                xFormatter = ::formatClockHourCompact,
                yFormatter = { "${it.roundToInt()}" },
                pearsonR = stats.pearsonR,
            )
            StatRow(
                listOf(
                    "hrv / +1h late" to (result.hrvMsPerLaterHour?.let { "${fmtSigned(it, 1)} ms" } ?: "—"),
                    "sleep / +1h late" to fmtSignedMinutes(result.sleepMinPerLaterHour),
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rhr / +1h" to (result.rhrBpmPerLaterHour?.let { "${fmtSigned(it, 1)} bpm" } ?: "—"),
                    "n nights" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun SleepNextActivityCard(result: SleepToNextActivityResult, modifier: Modifier = Modifier) {
    val stats = result.sleepToSteps
    val headline = result.stepsPerExtraHour?.let { "${fmtSignedSteps(it)}/h" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Sleep and Next Activity",
        question = "Does a longer night of sleep lead to more steps and active calories the next day?",
        state = result.state,
        source = "summary.nights waking on morning D (in_bed_h) paired with summary.activity_daily on day D (steps, active_kcal)",
        method = "Checks the reverse direction: whether sleeping longer into morning D predicts more steps and active calories over that waking day. Reports linear steps and calorie change per extra hour of sleep, plus Spearman rho and Pearson r (95% Fisher z CI).",
        citation = "Baron 2013; Lambiase 2013",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DriverScatterChart(
                points = result.points,
                ols = stats.ols,
                xAxisLabel = "Sleep hours",
                yAxisUnit = "steps",
                xFormatter = { "%.1fh".format(it) },
                yFormatter = ::fmtCompactSteps,
                pearsonR = stats.pearsonR,
            )
            StatRow(
                listOf(
                    "steps / +1h" to fmtSignedSteps(result.stepsPerExtraHour),
                    "cal / +1h" to (result.calPerExtraHour?.let { "${fmtSigned(it, 0)} cal" } ?: "—"),
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "cal rho" to fmtSigned(result.sleepToActiveCal.spearmanRho, 2),
                    "n mornings" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun ThermalCardiacCard(result: ThermalCardiacResult, modifier: Modifier = Modifier) {
    val stats = result.tempToRhr
    val headline = result.bpmPerDegF?.let { "${fmtSigned(it, 1)} bpm/°F" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Thermal Cardiac Coupling",
        question = "How much do resting heart rate and HRV shift for each degree of skin temperature change?",
        state = result.state,
        source = "summary.nights (skin_temp °F offset vs median, rhr, hrv_ms) on the same night",
        method = "Compares each night's skin temperature offset (°F vs personal median) with that night's resting HR (bpm per +1°F) and HRV (ms per +1°F). Estimates the van 't Hoff Q10 rate factor and overlays Karjalainen's fever reference slope (+4.7 bpm per +1°F, or +8.5 bpm per +1°C).",
        citation = "Karjalainen 1986",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DriverScatterChart(
                points = result.points,
                ols = stats.ols,
                xAxisLabel = "Temp delta °F",
                yAxisUnit = "RHR bpm",
                xFormatter = { "${fmtSigned(it, 1)}°F" },
                yFormatter = { "${it.roundToInt()}" },
                pearsonR = stats.pearsonR,
                showZeroX = true,
                referenceSlopePerX = KARJALAINEN_BPM_PER_DEG_F,
                referenceLabel = "Karjalainen +4.7 bpm/°F",
            )
            StatRow(
                listOf(
                    "rhr / +1°F" to (result.bpmPerDegF?.let { "${fmtSigned(it, 1)} bpm" } ?: "—"),
                    "hrv / +1°F" to (result.hrvMsPerDegF?.let { "${fmtSigned(it, 1)} ms" } ?: "—"),
                    "q10" to fmt(result.q10, 2),
                )
            )
            StatRow(
                listOf(
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                    "n nights" to "${stats.n}",
                )
            )
        }
    }
}

// ── Section 3: Experiments (N-of-1) ─────────────────────────────────────────────────────────

@Composable
fun ActivityExperimentCard(result: Nof1ExperimentResult, modifier: Modifier = Modifier) {
    val primary = result.outcomes.firstOrNull()
    val headline = primary?.let { "${fmtSigned(it.effect.meanDiff, 1)} ${it.unit}" }
    DomainCard(
        title = "Active vs Quiet Days",
        question = "How does tonight's recovery differ after higher step days vs quieter days?",
        state = result.state,
        source = "summary.activity_daily (day D steps) split at your median, compared on summary.nights waking D+1 (hrv_ms, rhr)",
        method = "Splits your days at your personal median step count (keeping tied days in the same group, minimum 3 days each) to compare next night HRV and resting HR. Effect sizes use Hedges' g with 95% bootstrap confidence intervals across 1,000 resamples.",
        citation = "Hedges 1981; Efron 1993",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            result.splitThresholdLabel?.let {
                Text(
                    text = "Split: $it (${result.nGroupA} high vs ${result.nGroupB} low days)",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = Obs.colors.muted,
                )
            }
            Nof1ForestChart(result)
        }
    }
}

@Composable
fun BedtimeExperimentCard(result: Nof1ExperimentResult, modifier: Modifier = Modifier) {
    val primary = result.outcomes.firstOrNull()
    val headline = primary?.let { "${fmtSigned(it.effect.meanDiff, 1)} ${it.unit}" }
    DomainCard(
        title = "Early vs Late Bedtime",
        question = "Do earlier bedtimes bring better HRV, resting HR, and sleep length than late nights?",
        state = result.state,
        source = "summary.nights (bedtime wrapped across midnight) split at your median, compared on hrv_ms, rhr, and in_bed_h",
        method = "Divides nights at your median bedtime (at least 3 nights per side) and subtracts Late from Early averages. Reports raw differences alongside Hedges' g and 1,000 resample 95% bootstrap intervals so you can see whether the gap is real or noise.",
        citation = "Hedges 1981; Efron 1993",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            result.splitThresholdLabel?.let {
                Text(
                    text = "Split: $it (${result.nGroupA} early vs ${result.nGroupB} late nights)",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = Obs.colors.muted,
                )
            }
            Nof1ForestChart(result)
        }
    }
}

@Composable
fun SleepThresholdExperimentCard(result: Nof1ExperimentResult, modifier: Modifier = Modifier) {
    val primary = result.outcomes.firstOrNull()
    val headline = primary?.let { row ->
        if (row.unit == "steps") fmtSignedSteps(row.effect.meanDiff)
        else "${fmtSigned(row.effect.meanDiff, row.decimals)} ${row.unit}"
    }
    DomainCard(
        title = "Short vs Full Sleep",
        question = "How do nights under 7 hours compare with 7+ hour nights on next day steps and vitals?",
        state = result.state,
        source = "summary.nights (in_bed_h split at 7.0 h, hrv_ms, rhr) paired with summary.activity_daily on wake date D (steps, active_kcal)",
        method = "Uses the 7 hour AASM/SRS adult sleep benchmark to separate Full (>= 7.0 h) from Short (< 7.0 h) nights (at least 3 nights per group), showing Full minus Short gaps with Hedges' g and 95% bootstrap confidence intervals (1,000 resamples).",
        citation = "Watson 2015; Hedges 1981; Efron 1993",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Threshold: 7h (${result.nGroupA} full vs ${result.nGroupB} short nights)",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
            Nof1ForestChart(result)
        }
    }
}

// ── Section 4: Dynamics (Day-1 Intraday + Lags) ─────────────────────────────────────────────

@Composable
fun LiveHrMotionCard(result: LiveCouplingResult, modifier: Modifier = Modifier) {
    val stats = result.stats
    val headline = result.slopeValue?.let { "${fmtSigned(it, 1)} bpm" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Live HR and Motion",
        question = "How sharply does your heart rate rise with movement today?",
        state = result.state,
        source = "Raw ring heart rate (tag 128/96) paired in 5 minute bins with MET (tag 80) or motion (tag 71), falling back to hourly HR and activity profiles",
        method = "Matches heart rate and movement readings in 5 minute RingClock windows so this works from day 1 without full nights. Fits your heart rate response slope (${result.slopeUnitLabel}) with Pearson r (95% Fisher z CI) and Spearman rho.",
        citation = "Brage 2004; Fisher 1921",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DriverScatterChart(
                points = result.points,
                ols = stats.ols,
                xAxisLabel = result.xLabel,
                yAxisUnit = "HR bpm",
                xFormatter = { "%.1f".format(it) },
                yFormatter = { "${it.roundToInt()}" },
                pearsonR = stats.pearsonR,
            )
            StatRow(
                listOf(
                    result.slopeUnitLabel to (result.slopeValue?.let { fmtSigned(it, 1) } ?: "—"),
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "rest intercept" to (result.baselineInterceptBpm?.let { "${fmt(it, 0)} bpm" } ?: "—"),
                    "mode" to result.sourceMode,
                    "n bins" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun LiveHrTempCard(result: LiveCouplingResult, modifier: Modifier = Modifier) {
    val stats = result.stats
    val headline = result.slopeValue?.let { "${fmtSigned(it, 1)} bpm/°F" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Live HR and Temp",
        question = "How does your live heart rate track finger skin temperature changes?",
        state = result.state,
        source = "Raw ring heart rate (tag 128/96) paired in 5 minute bins with skin temperature (tag 70/105 in °F), falling back to the latest night series",
        method = "Pairs median heart rate and finger skin temperature (°F) in matching 5 minute windows. Cooler fingers with a higher pulse point to narrowed blood vessels under stress (vasoconstriction), while warmer fingers with a lower pulse point to relaxed circulation (vasodilation).",
        citation = "Kistler 1998; Fisher 1921",
        headline = headline,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DriverScatterChart(
                points = result.points,
                ols = stats.ols,
                xAxisLabel = "Skin temp °F",
                yAxisUnit = "HR bpm",
                xFormatter = { "%.1f°F".format(it) },
                yFormatter = { "${it.roundToInt()}" },
                pearsonR = stats.pearsonR,
            )
            StatRow(
                listOf(
                    "slope / +1°F" to (result.slopeValue?.let { "${fmtSigned(it, 1)} bpm" } ?: "—"),
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "mode" to result.sourceMode,
                    "n bins" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun LagExplorerCard(result: LagExplorerResult, modifier: Modifier = Modifier) {
    val headline = "${result.readyPairCount}/${result.pairs.size} ready"
    DomainCard(
        title = "Lag Explorer",
        question = "Do effects between habits and recovery show up the same evening or carry over to the next day?",
        state = result.state,
        source = "summary.activity_daily (steps, active_kcal) and summary.nights (hrv_ms, rhr, in_bed_h) aligned across wake dates D, D+1, and D+2",
        method = "Compares immediate Lag 0 Spearman correlations (same evening or same morning) against carryover Lag 1 (one day later) across four core pairs, requiring at least 5 shared days each.",
        citation = "Box 1970; Kline 2014",
        headline = headline,
        modifier = modifier,
    ) {
        LagComparisonChart(result)
    }
}
