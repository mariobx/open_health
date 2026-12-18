package md.thomas.openoura.cards.sleep

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.SleepTimingBarsChart
import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtHours
import md.thomas.openoura.ui.fmtMinutes
import kotlin.math.abs
import kotlin.math.roundToInt

// ── Sleep domain cards (13 cards across 4 sections: Duration, Timing, Continuity, Stages) ───

private fun fmtSignedMinutes(min: Double?): String {
    if (min == null || !min.isFinite()) return "—"
    val rounded = min.roundToInt()
    val sign = if (rounded > 0) "+" else if (rounded < 0) "-" else ""
    val a = abs(rounded)
    return if (a >= 60) "$sign${a / 60}h ${"%02d".format(a % 60)}m" else "$sign${a}m"
}

// ── Section 1: Duration ─────────────────────────────────────────────────────────────────────

@Composable
fun SleepDurationNeedCard(
    result: SleepDurationNeedResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    DomainCard(
        title = "Sleep vs Need",
        question = "Are you meeting your nightly sleep need?",
        state = result.state,
        source = "summary.nights (metrics.asleep_min, stages, in_bed_h), summary.sleep_debt.need_h, summary.profile.age",
        method = "Sums your sleep per wake date over the latest 14 recorded days (time asleep when staged, otherwise time in bed) and compares each night with your 90 day personal need or age matched NSF target and the 7 hour adult minimum.",
        citation = "Watson 2015",
        headline = fmtHours(result.meanHours),
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepDurationNeedChart(result)
            StatRow(
                listOf(
                    "need" to fmtHours(result.needHours),
                    "avg gap" to fmtSignedMinutes(result.meanGapMin),
                    ">= ${fmt(result.band.recommendedLowH, 0)}h" to "${result.nightsMeetingFloor}/${result.days.size}",
                    "basis" to result.basis,
                )
            )
            if (result.basis != "asleep") {
                Text(
                    text = "Using time in bed where staging is absent; need uses ${result.needSource}.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
fun SleepDebtCard(result: SleepDebtCardResult) {
    val colors = Obs.colors
    val recoveryText = result.recoveryDaysEstimate?.let { d ->
        if (d == 0) "clear" else "~${d}d"
    } ?: "—"
    val recentText = result.recentShortfallMin?.let { sf ->
        when {
            sf > 0.5 -> "+${fmtMinutes(sf)} short"
            sf < -0.5 -> "${fmtMinutes(abs(sf))} extra"
            else -> "on target"
        }
    } ?: "—"

    DomainCard(
        title = "Sleep Debt",
        question = "How much sleep shortfall have you built up over 14 days?",
        state = result.state,
        source = "summary.sleep_debt (debt_min, recent_shortfall_min, need_h, state, days), summary.nights.stages",
        method = "Tracks daily sleep shortfalls over 14 days against your 90 day personal sleep need (between 7 and 9 hours), fading older nights linearly and capping debt at 10 hours. Recovery pace estimates roughly 4 full nights per hour of built up debt.",
        citation = "Kitamura 2016",
        headline = fmtMinutes(result.debtMin),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepDebtCurveChart(result)
            StatRow(
                listOf(
                    "state" to (result.debtState ?: "—"),
                    "last night" to recentText,
                    "need" to fmtHours(result.needHours),
                    "est. clear" to recoveryText,
                )
            )
            val extra = result.extraMinPerNight7d
            if (extra != null && extra >= 5.0) {
                Text(
                    text = "Adding about ${fmtMinutes(extra)} per night over the next week offsets the current balance.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
fun DurationSpreadCard(result: DurationSpreadResult) {
    DomainCard(
        title = "Duration Spread",
        question = "How consistent is your sleep length from night to night?",
        state = result.state,
        source = "summary.nights (metrics.asleep_min, stages, in_bed_h), summary.profile.age",
        method = "Groups each main night into short, borderline, recommended (7 to 9 hours for adults), and long bands, then computes your median, middle 50% spread (IQR), shortest, and longest night.",
        citation = "Hirshkowitz 2015",
        headline = result.targetPct?.let { "${it.roundToInt()}% target" },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DurationSpreadChart(result)
            StatRow(
                listOf(
                    "shortest" to fmtHours(result.shortest?.hours),
                    "median" to fmtHours(result.medianHours),
                    "longest" to fmtHours(result.longest?.hours),
                    "iqr" to fmtMinutes(result.iqrMin),
                )
            )
        }
    }
}

@Composable
fun DaytimeNapsCard(result: DaytimeNapsResult) {
    val colors = Obs.colors
    DomainCard(
        title = "Daytime Naps",
        question = "How often do you nap and how much do naps add to sleep?",
        state = result.state,
        source = "summary.nights (in_bed_h, metrics.asleep_min, start, end, ymd)",
        method = "Separates daytime naps (under 3 hours and at least 10 minutes) from main nights, tracks weekly nap count and share of total sleep, and labels nap length by grogginess risk (10 to 30 min power nap, 31 to 60 min inertia zone, over 60 min extended).",
        citation = "Lovato 2010",
        headline = "${result.napCount} naps",
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DaytimeNapsChart(result)
            StatRow(
                listOf(
                    "per week" to (result.napsPerWeek?.let { fmt(it, 1) } ?: "—"),
                    "avg nap" to fmtMinutes(result.meanNapMin),
                    "day share" to "${fmt(result.daytimeSharePct, 1)}%",
                    "after 3pm" to "${result.lateNapCount}",
                )
            )
            if (result.lateNapCount > 0) {
                Text(
                    text = "Red dots mark naps starting at or after 15:00, which can lower evening sleep pressure.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

// ── Section 2: Timing ───────────────────────────────────────────────────────────────────────

@Composable
fun BedWakeWindowCard(result: BedWakeWindowResult) {
    DomainCard(
        title = "Bed & Wake Window",
        question = "When did your sleep start and end across recent nights?",
        state = result.state,
        source = "summary.nights (ymd, start, end, in_bed_h)",
        method = "Plots up to 14 recent main nights on a continuous 20:00 to 12:00 timeline, wrapping nights cleanly across midnight, with dashed guides for your median bedtime and wake time.",
        citation = "Fischer 2021",
        headline = fmtHours(result.avgInBedHours),
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepTimingBarsChart(result.showcase)
            StatRow(
                listOf(
                    "med bed" to result.medianBedLabel,
                    "med wake" to result.medianWakeLabel,
                    "bed mad" to (result.showcase.bedtimeMadMin?.let { "±${fmtMinutes(it)}" } ?: "—"),
                    "wake mad" to (result.showcase.wakeMadMin?.let { "±${fmtMinutes(it)}" } ?: "—"),
                )
            )
        }
    }
}

@Composable
fun ScheduleConsistencyCard(result: ScheduleConsistencyResult) {
    DomainCard(
        title = "Schedule Consistency",
        question = "How tightly clustered are your bedtimes and wake times?",
        state = result.state,
        source = "summary.nights (start, end, ymd, in_bed_h)",
        method = "Measures how tightly your bedtimes and wake times cluster around a 24 hour clock using circular averages (so times crossing midnight do not skew the math), alongside your typical night to night shift.",
        citation = "Fischer 2021",
        headline = result.combinedSdMin?.let { "±${fmtMinutes(it)}" },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ScheduleClockDialChart(result)
            StatRow(
                listOf(
                    "avg bed" to formatClockHour(result.bedtime?.meanHour),
                    "avg wake" to formatClockHour(result.wakeTime?.meanHour),
                    "bed shift/d" to fmtMinutes(result.bedDayToDayShiftMin),
                    "wake shift/d" to fmtMinutes(result.wakeDayToDayShiftMin),
                )
            )
        }
    }
}

@Composable
fun SleepRegularityCard(result: SleepRegularityCardResult) {
    DomainCard(
        title = "Sleep Regularity Index",
        question = "How likely are you to be asleep at the same clock times on consecutive days?",
        state = result.state,
        source = "summary.nights (ymd, start, end, in_bed_h)",
        method = "Checks every 30 minute slot across consecutive 24 hour days to measure how often you are asleep or awake at the same clock time (SRI = 200 * match rate - 100). Scores of 75 or higher reflect a steady schedule.",
        citation = "Phillips 2017",
        headline = result.sriScore?.let { "${fmt(it, 0)} / 100" },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepRegularityChart(result)
            StatRow(
                listOf(
                    "status" to (result.sriState ?: "—"),
                    "day pairs" to "${result.consecutivePairs}",
                    "nights" to "${result.nightsCount}",
                    "target" to ">= 75",
                )
            )
        }
    }
}

// ── Section 3: Continuity ───────────────────────────────────────────────────────────────────

@Composable
fun SleepEfficiencyCard(
    result: SleepEfficiencyResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    DomainCard(
        title = "Sleep Efficiency",
        question = "What share of your time in bed is spent actually asleep?",
        state = result.state,
        source = "summary.nights (efficiency, metrics.asleep_min, stages, in_bed_h)",
        method = "Tracks the share of time in bed you spend actually asleep (using stored efficiency or smoothed sleep stages) against the 85% target and 75% low efficiency line.",
        citation = "Ohayon 2017",
        headline = result.meanEfficiencyPct?.let { "${fmt(it, 0)}%" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepEfficiencyChart(result)
            StatRow(
                listOf(
                    "status" to (result.status ?: "—"),
                    "latest" to (result.latestEfficiencyPct?.let { "${fmt(it, 0)}%" } ?: "—"),
                    ">= 85%" to "${result.meetingTargetCount}/${result.nightCount}",
                    "in bed" to fmtMinutes(result.meanInBedMin),
                )
            )
        }
    }
}

@Composable
fun LatencyWasoCard(result: LatencyAndWasoResult) {
    val colors = Obs.colors
    val headlineText = if (result.meanSolMin != null && result.meanWasoMin != null) {
        "${result.meanSolMin.roundToInt()}m / ${result.meanWasoMin.roundToInt()}m"
    } else {
        null
    }

    DomainCard(
        title = "Latency & WASO",
        question = "How fast do you fall asleep, and how long are you awake during the night?",
        state = result.state,
        source = "summary.nights (metrics.sol_min, metrics.waso_min, stages, in_bed_h), summary.profile.age",
        method = "Reads Sleep Onset Latency (time from getting into bed to falling asleep) and Wake After Sleep Onset (awake minutes between falling asleep and final wake) from stored sleep metrics or smoothed stages against age adjusted National Sleep Foundation guidelines.",
        citation = "Ohayon 2017",
        headline = headlineText,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LatencyWasoChart(result)
            StatRow(
                listOf(
                    "avg sol" to fmtMinutes(result.meanSolMin),
                    "avg waso" to fmtMinutes(result.meanWasoMin),
                    "sol <=30m" to "${result.solWithinGoodCount}/${result.nightCount}",
                    "waso <=${result.wasoGoodLimitMin.roundToInt()}m" to "${result.wasoWithinGoodCount}/${result.nightCount}",
                )
            )
            if (result.solStatus == "elevated" || result.wasoStatus == "elevated") {
                Text(
                    text = "Average wake time sits above the typical NSF guideline range for your age group.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
fun SleepFragmentationCard(result: SleepFragmentationResult) {
    DomainCard(
        title = "Sleep Fragmentation",
        question = "How broken up is your sleep by awakenings and stage shifts?",
        state = result.state,
        source = "summary.nights (metrics.frag_index, metrics.awakenings, stages, in_bed_h)",
        method = "Counts sleep stage switches per hour asleep and wake bouts lasting at least 1 minute from stored sleep metrics or smoothed stages, compared against typical community ranges (7.7 to 13.5 switches per hour).",
        citation = "Swihart 2008",
        headline = result.meanFragIndex?.let { "${fmt(it, 1)} /h" },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepFragmentationChart(result)
            val fourthStat = if (result.meanLongAwakenings5m != null) {
                ">=5m wake" to fmt(result.meanLongAwakenings5m, 1)
            } else {
                "quietest" to (result.quietestNight?.let { "${fmt(it.fragIndex, 1)}/h" } ?: "—")
            }
            StatRow(
                listOf(
                    "status" to (result.status ?: "—"),
                    "wakes/nt" to fmt(result.meanAwakenings, 1),
                    "peak" to (result.mostFragmentedNight?.let { "${fmt(it.fragIndex, 1)}/h" } ?: "—"),
                    fourthStat,
                )
            )
        }
    }
}

// ── Section 4: Stages ───────────────────────────────────────────────────────────────────────

@Composable
fun StageAgeNormsCard(result: SleepArchitectureResult) {
    val colors = Obs.colors
    DomainCard(
        title = "Stages vs Age Norms",
        question = "How does your sleep stage mix compare with healthy norms for your age?",
        state = result.state,
        source = "summary.nights (deep_pct, light_pct, rem_pct, wake_pct, stages), summary.profile.age",
        method = "Averages deep, REM, light, and awake shares across staged main nights and compares each stage with age matched lab sleep study (PSG) norms (Ohayon 2004, Boulos 2019). Ring staging agrees best with sleep labs on sleep vs wake and is noisier on deep sleep (de Zambotti 2019).",
        citation = "Ohayon 2004",
        headline = "${result.stagesInNormCount}/4 in norm",
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StageAgeNormsChart(result)
            StatRow(
                listOf(
                    "age band" to result.norms.ageBandLabel,
                    "deep" to (result.meanDeepPct?.let { "${fmt(it, 0)}%" } ?: "—"),
                    "rem" to (result.meanRemPct?.let { "${fmt(it, 0)}%" } ?: "—"),
                    "nights" to "${result.nightCount}",
                )
            )
            Text(
                text = "Shaded bars mark typical PSG ranges for age ${result.norms.ageBandLabel}.",
                fontFamily = Obs.prose,
                fontSize = 11.sp,
                color = colors.muted,
            )
        }
    }
}

@Composable
fun UltradianBalanceCard(result: UltradianBalanceResult) {
    val headlineText = if (result.meanDeepFirstHalfPct != null && result.meanRemSecondHalfPct != null) {
        "${result.meanDeepFirstHalfPct.roundToInt()}% / ${result.meanRemSecondHalfPct.roundToInt()}%"
    } else {
        result.meanRestorativePct?.let { "${it.roundToInt()}% rest." }
    }

    DomainCard(
        title = "Night Half Balance",
        question = "Do you get most deep sleep in the first half of the night and REM in the second half?",
        state = result.state,
        source = "summary.nights (metrics.deep_first_half_pct, metrics.rem_first_half_pct, deep_pct, rem_pct, stages)",
        method = "Splits each night at its midpoint to measure deep sleep share in the first half (typically 60% or higher) and REM share in the second half (typically 60% or higher), plus combined deep and REM restorative sleep.",
        citation = "Carskadon 2011",
        headline = headlineText,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            UltradianBalanceChart(result)
            StatRow(
                listOf(
                    "pattern" to (result.patternLabel ?: "—"),
                    "deep+rem" to (result.meanRestorativePct?.let { "${fmt(it, 0)}%" } ?: "—"),
                    "rest./nt" to fmtMinutes(result.meanRestorativeMin),
                    "nights" to "${result.nightCount}",
                )
            )
        }
    }
}

@Composable
fun CyclesRemLatencyCard(result: CyclesAndRemLatencyResult) {
    val colors = Obs.colors
    DomainCard(
        title = "Cycles & REM Latency",
        question = "Are you completing normal sleep cycles and reaching REM on time?",
        state = result.state,
        source = "summary.nights (metrics.cycles, metrics.rem_latency_min, metrics.asleep_min, stages, in_bed_h)",
        method = "Reads sleep cycle counts (REM periods of at least 3 minutes merged across gaps under 15 minutes) and REM latency (minutes from sleep onset to first REM) from stored sleep metrics or smoothed stages against typical 4 to 6 cycles and 70 to 120 minute ranges.",
        citation = "Carskadon 2011",
        headline = result.meanCycles?.let { "${fmt(it, 1)} cycles" },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CyclesRemLatencyChart(result)
            StatRow(
                listOf(
                    "avg cycles" to fmt(result.meanCycles, 1),
                    "rem lat" to fmtMinutes(result.meanRemLatencyMin),
                    "cycle len" to fmtMinutes(result.meanCycleLenMin),
                    "4 to 6 cyc" to "${result.normalCycleNights}/${result.nightCount}",
                )
            )
            if (result.remLatencyStatus != null && result.remLatencyStatus != "typical range") {
                Text(
                    text = "Mean REM latency sits outside the typical 70 to 120 minute range.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}
