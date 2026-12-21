package md.thomas.openoura.cards.links

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The 13 DomainCard composables for the Links domain.
 * Every card wraps its pure JVM engine output in the shared [DomainCard] frame with honest sample
 * gates, US Imperial display units, Quiet Ink Canvas visuals, and published method citations.
 */

private fun fmtCompactSteps(v: Double): String = when {
    abs(v) >= 10_000.0 -> "%.1fk".format(v / 1000.0)
    abs(v) >= 1_000.0 -> "%.1fk".format(v / 1000.0)
    else -> "${v.roundToInt()}"
}

private fun fmtSignedSteps(v: Double?): String {
    if (v == null || !v.isFinite()) return "-"
    val clean = if (abs(v) < 1e-9) 0.0 else v
    val sign = if (clean >= 0.0) "+" else "-"
    val mag = abs(clean)
    return if (mag >= 1000.0) "$sign%.1fk".format(mag / 1000.0) else "$sign${mag.roundToInt()}"
}

private fun fmtSignedMinutes(v: Double?): String {
    if (v == null || !v.isFinite()) return "-"
    val clean = if (abs(v) < 1e-9) 0.0 else v
    val sign = if (clean >= 0.0) "+" else "-"
    return "$sign${abs(clean).roundToInt()}m"
}

// ── Section 1: Overview ─────────────────────────────────────────────────────────────────────

@Composable
fun StrongestLinksCard(
    result: StrongestLinksResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val top = result.rankedLinks.firstOrNull()
    val headline = top?.let { item ->
        val rho = item.spearmanRho ?: item.pearsonR
        if (rho != null) "rho ${fmtSigned(rho, 2)}" else null
    }
    DomainCard(
        title = "Strongest Links",
        question = "Which pairs of your daily habits and overnight numbers rise and fall together most reliably?",
        state = result.state,
        source = "summary.nights (wakeYmd, hrv_ms, rhr, in_bed_h, skin_temp, efficiency, start) and summary.activity_daily (steps, active_kcal)",
        method = "Checks 12 pairs with at least 5 shared days using rank correlation (Spearman rho) and straight line correlation (Pearson r), then filters out random false alarms across multiple tests with the Benjamini-Hochberg check. Verified links (q < 0.10) rank first.",
        citation = "Benjamini & Hochberg 1995",
        headline = headline,
        allTimeSeries = allTimeSeries,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatRow(
                listOf(
                    "tested" to "${result.testedCount} pairs",
                    "q < 0.10" to "${result.fdrVerifiedCount}",
                    "max days" to "${result.maxPairN}",
                )
            )
            RankedLinksChart(result)
        }
    }
}

@Composable
fun CorrelationMatrixCard(
    result: CorrelationMatrixResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val headline = result.strongestPair?.let { "${it.rowLabel}/${it.colLabel} ${fmtSigned(it.rho, 2)}" }
    DomainCard(
        title = "Correlation Matrix",
        question = "How do your eight daily sleep, heart, skin warmth, and movement numbers line up together?",
        state = result.state,
        source = "summary.nights (hrv_ms, rhr, in_bed_h, efficiency, skin_temp in °F vs median, bedtime) and summary.activity_daily (steps, active_kcal) matched by wake date",
        method = "Builds an 8 by 8 table of rank correlations (Spearman rho) on wake date D. Each cell needs at least 5 shared days; pairs without enough readings stay as dots instead of blocking the rest of the grid.",
        citation = "Spearman 1904",
        headline = headline,
        allTimeSeries = allTimeSeries,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatRow(
                listOf(
                    "ready cells" to "${result.readyOffDiagonalPairs}/28",
                    "max days" to "${result.maxOffDiagonalN}d",
                    "strongest" to (result.strongestPair?.let { "${it.rowLabel}/${it.colLabel}" } ?: "-"),
                )
            )
            CorrelationMatrixHeatmap(result)
        }
    }
}

// ── Section 2: Drivers ──────────────────────────────────────────────────────────────────────

@Composable
fun ActivityRecoveryCard(
    result: ActivityToRecoveryResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val stats = result.primaryToHrv
    val headline = result.slopeHrvPerUnit?.let { "${fmtSigned(it, 1)} ms" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Activity and Recovery",
        question = "Does moving more during the day lift or drain tonight's HRV and resting pulse?",
        state = result.state,
        source = "summary.activity_daily (day D steps, active_kcal) paired with summary.nights waking on D+1 (hrv_ms, rhr)",
        method = "Pairs daytime movement on day D with the sleep ending on morning D+1 so daytime load always comes before tonight's recovery. Fits a straight trend line (ms HRV per ${result.slopeUnitLabel}) alongside rank rho and linear r with a 95% confidence range.",
        citation = "Fisher 1921; Plews 2013",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
                    "slope/${result.slopeUnitLabel}" to (result.slopeHrvPerUnit?.let { "${fmtSigned(it, 1)} ms" } ?: "-"),
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "steps to rhr" to (result.slopeRhrPer1kSteps?.let { "${fmtSigned(it, 2)} bpm/1k" } ?: "-"),
                    "cal to hrv" to fmtSigned(result.calToHrv.spearmanRho, 2),
                    "paired days" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun ActivitySleepCard(
    result: ActivityToSleepResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val stats = result.primaryToSleep
    val headline = result.sleepMinPerUnit?.let { fmtSignedMinutes(it) }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Activity and Sleep",
        question = "Do more active days lead to longer or sounder sleep that night?",
        state = result.state,
        source = "summary.activity_daily (day D active_kcal, steps) and summary.activity_profile (MET min), paired with summary.nights waking on D+1 (in_bed_h, efficiency)",
        method = "Matches daytime movement on day D with that evening's sleep (wake date D+1) to estimate how many sleep minutes change per ${result.slopeUnitLabel}, alongside rank rho, linear r, and a sleep efficiency check when sleep stages exist.",
        citation = "Kline 2014; Fisher 1921",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
                    "steps to slp" to fmtSigned(result.stepsToSleep.spearmanRho, 2),
                    "cal to eff" to (if (result.activeToEfficiency.n >= MIN_LINK_PAIRS) fmtSigned(result.activeToEfficiency.spearmanRho, 2) else "no stages"),
                    "paired days" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun BedtimeRecoveryCard(
    result: BedtimeToRecoveryResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val stats = result.bedtimeToHrv
    val headline = result.hrvMsPerLaterHour?.let { "${fmtSigned(it, 1)} ms/h" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Bedtime and Recovery",
        question = "How much does going to bed an hour later change tonight's HRV, pulse, and sleep hours?",
        state = result.state,
        source = "summary.nights (bedtime continuous across midnight, hrv_ms, in_bed_h, rhr) on the same night",
        method = "Keeps bedtimes continuous across midnight (so 23:30 and 00:30 sit 1 hour apart) and measures how HRV, time in bed, and resting heart rate shift for each hour later you go to sleep.",
        citation = "Werner 2015; Fisher 1921",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
                    "hrv / +1h late" to (result.hrvMsPerLaterHour?.let { "${fmtSigned(it, 1)} ms" } ?: "-"),
                    "sleep / +1h late" to fmtSignedMinutes(result.sleepMinPerLaterHour),
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rhr / +1h" to (result.rhrBpmPerLaterHour?.let { "${fmtSigned(it, 1)} bpm" } ?: "-"),
                    "nights" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun SleepNextActivityCard(
    result: SleepToNextActivityResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val stats = result.sleepToSteps
    val headline = result.stepsPerExtraHour?.let { "${fmtSignedSteps(it)}/h" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Sleep and Next Activity",
        question = "Does getting an extra hour of sleep lead to more steps and active calories the next day?",
        state = result.state,
        source = "summary.nights waking on morning D (in_bed_h) paired with summary.activity_daily on day D (steps, active_kcal)",
        method = "Checks whether sleeping longer into morning D lines up with higher step counts and active calorie burn during that waking day, reporting straight line slopes plus rank rho and linear r.",
        citation = "Baron 2013; Lambiase 2013",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
                    "cal / +1h" to (result.calPerExtraHour?.let { "${fmtSigned(it, 0)} cal" } ?: "-"),
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "cal rho" to fmtSigned(result.sleepToActiveCal.spearmanRho, 2),
                    "mornings" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun ThermalCardiacCard(
    result: ThermalCardiacResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val stats = result.tempToRhr
    val headline = result.bpmPerDegF?.let { "${fmtSigned(it, 1)} bpm/°F" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Thermal Cardiac Coupling",
        question = "How much do your resting pulse and HRV move for each 1°F shift in nightly skin temperature?",
        state = result.state,
        source = "summary.nights (skin_temp °F offset vs median, rhr, hrv_ms) on the same night",
        method = "Compares each night's skin temperature offset (°F vs your usual median) against resting heart rate and HRV. Overlays Karjalainen's clinical fever benchmark (+4.7 bpm per +1°F) and computes your Q10 thermal rate multiplier.",
        citation = "Karjalainen 1986",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
                    "rhr / +1°F" to (result.bpmPerDegF?.let { "${fmtSigned(it, 1)} bpm" } ?: "-"),
                    "hrv / +1°F" to (result.hrvMsPerDegF?.let { "${fmtSigned(it, 1)} ms" } ?: "-"),
                    "q10" to fmt(result.q10, 2),
                )
            )
            StatRow(
                listOf(
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                    "nights" to "${stats.n}",
                )
            )
        }
    }
}

// ── Section 3: Experiments (N of 1) ─────────────────────────────────────────────────────────

@Composable
fun ActivityExperimentCard(
    result: Nof1ExperimentResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val primary = result.outcomes.firstOrNull()
    val headline = primary?.let { "${fmtSigned(it.effect.meanDiff, 1)} ${it.unit}" }
    DomainCard(
        title = "Active vs Quiet Days",
        question = "How does tonight's recovery compare after your higher step days versus quieter days?",
        state = result.state,
        source = "summary.activity_daily (day D steps) split at your median, compared on summary.nights waking D+1 (hrv_ms, rhr)",
        method = "Splits your days at your personal median step count (minimum 3 days per group, keeping ties together) to compare tonight's HRV and resting heart rate. Standardized effect size (Hedges' g) and 95% confidence bars come from 1,000 resamples of your own days.",
        citation = "Hedges 1981; Efron 1993",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
fun BedtimeExperimentCard(
    result: Nof1ExperimentResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val primary = result.outcomes.firstOrNull()
    val headline = primary?.let { "${fmtSigned(it.effect.meanDiff, 1)} ${it.unit}" }
    DomainCard(
        title = "Early vs Late Bedtime",
        question = "Do your earlier bedtimes bring better HRV, lower resting pulse, and longer sleep than late nights?",
        state = result.state,
        source = "summary.nights (bedtime continuous across midnight) split at your median, compared on hrv_ms, rhr, and in_bed_h",
        method = "Divides nights at your median bedtime (at least 3 nights per side) and subtracts Late averages from Early averages, reporting raw differences plus standardized effect size (Hedges' g) and 1,000 resample 95% confidence bars.",
        citation = "Hedges 1981; Efron 1993",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
fun SleepThresholdExperimentCard(
    result: Nof1ExperimentResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val primary = result.outcomes.firstOrNull()
    val headline = primary?.let { row ->
        if (row.unit == "steps") fmtSignedSteps(row.effect.meanDiff)
        else "${fmtSigned(row.effect.meanDiff, row.decimals)} ${row.unit}"
    }
    DomainCard(
        title = "Short vs Full Sleep",
        question = "How do nights under 7 hours compare with 7+ hour nights on next day steps and morning recovery?",
        state = result.state,
        source = "summary.nights (in_bed_h split at 7.0 h, hrv_ms, rhr) paired with summary.activity_daily on wake date D (steps, active_kcal)",
        method = "Uses the 7 hour adult sleep guideline to separate Full (7.0h or more) from Short (under 7.0h) nights (minimum 3 nights per group), showing Full minus Short gaps with standardized effect size (Hedges' g) and 1,000 resample 95% confidence bars.",
        citation = "Watson 2015; Hedges 1981; Efron 1993",
        headline = headline,
        allTimeSeries = allTimeSeries,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Cutoff: 7.0h (${result.nGroupA} full vs ${result.nGroupB} short nights)",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
            Nof1ForestChart(result)
        }
    }
}

// ── Section 4: Dynamics (Day 1 Intraday + Lags) ─────────────────────────────────────────────

@Composable
fun LiveHrMotionCard(
    result: LiveCouplingResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val stats = result.stats
    val headline = result.slopeValue?.let { "${fmtSigned(it, 1)} bpm" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Live HR and Motion",
        question = "How sharply does your pulse climb when you move around in 5 minute windows today?",
        state = result.state,
        source = "Raw ring heart rate (tags 128 and 96) paired in 5 minute bins with MET (tag 80) or motion (tag 71), falling back to hourly HR and activity profiles",
        method = "Matches heart rate and movement readings in 5 minute RingClock windows so this works right on Day 1. Fits your pulse rise (${result.slopeUnitLabel}) alongside linear r (95% confidence range) and rank rho.",
        citation = "Brage 2004; Fisher 1921",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
                    result.slopeUnitLabel to (result.slopeValue?.let { fmtSigned(it, 1) } ?: "-"),
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "quiet pulse" to (result.baselineInterceptBpm?.let { "${fmt(it, 0)} bpm" } ?: "-"),
                    "mode" to result.sourceMode,
                    "windows" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun LiveHrTempCard(
    result: LiveCouplingResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val stats = result.stats
    val headline = result.slopeValue?.let { "${fmtSigned(it, 1)} bpm/°F" }
        ?: stats.spearmanRho?.let { "rho ${fmtSigned(it, 2)}" }
    DomainCard(
        title = "Live HR and Temp",
        question = "How does your live pulse track finger skin warmth changes throughout the day?",
        state = result.state,
        source = "Raw ring heart rate (tags 128 and 96) paired in 5 minute bins with skin temperature (tags 70 and 105 in °F), falling back to the latest night series",
        method = "Pairs median heart rate and finger skin temperature (°F) in 5 minute windows. Cooler fingers paired with a faster pulse point to narrowed finger blood vessels under stress or cold, while warmer fingers with a slower pulse point to relaxed circulation.",
        citation = "Kistler 1998; Fisher 1921",
        headline = headline,
        allTimeSeries = allTimeSeries,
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
                    "slope / +1°F" to (result.slopeValue?.let { "${fmtSigned(it, 1)} bpm" } ?: "-"),
                    "r (95% ci)" to "${fmtSigned(stats.pearsonR, 2)} ${fmtCiRange(stats.fisherCi95, 2)}",
                    "rho" to fmtSigned(stats.spearmanRho, 2),
                )
            )
            StatRow(
                listOf(
                    "mode" to result.sourceMode,
                    "windows" to "${stats.n}",
                )
            )
        }
    }
}

@Composable
fun LagExplorerCard(
    result: LagExplorerResult,
    modifier: Modifier = Modifier,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val headline = "${result.readyPairCount}/${result.pairs.size} ready"
    DomainCard(
        title = "Lag Explorer",
        question = "Do your daily habits hit recovery right away that evening or carry over to the next day?",
        state = result.state,
        source = "summary.activity_daily (steps, active_kcal) and summary.nights (hrv_ms, rhr, in_bed_h) aligned across wake dates D, D+1, and D+2",
        method = "Compares immediate Lag 0 rank correlations (same evening or same morning) side by side with one day delayed Lag 1 carryover across four core pairs, requiring at least 5 shared days each.",
        citation = "Box 1970; Kline 2014",
        headline = headline,
        allTimeSeries = allTimeSeries,
        modifier = modifier,
    ) {
        LagComparisonChart(result)
    }
}
