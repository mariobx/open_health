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

// Sleep domain cards (13 cards across 4 sections: Duration, Timing, Continuity, Stages)

private fun fmtSignedMinutes(min: Double?): String {
    if (min == null || !min.isFinite()) return "n/a"
    val rounded = min.roundToInt()
    val sign = if (rounded > 0) "+" else if (rounded < 0) "-" else ""
    val a = abs(rounded)
    return if (a >= 60) "$sign${a / 60}h ${"%02d".format(a % 60)}m" else "$sign${a}m"
}

private fun cleanDash(raw: String): String = raw.replace("\u2014", "n/a")

// Section 1: Duration

@Composable
fun SleepDurationNeedCard(
    result: SleepDurationNeedResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    DomainCard(
        title = "Sleep vs Need",
        question = "How many hours did you actually sleep compared with what your body needs?",
        state = result.state,
        source = "summary.nights (metrics.asleep_min, stages, in_bed_h), summary.sleep_debt.need_h, summary.profile.age",
        method = "Sums your sleep per wake date over the latest 14 recorded days (time asleep when staged, otherwise time in bed) and compares each night with your 90 day personal sleep need or age norm plus the 7 hour adult floor.",
        citation = "Watson 2015",
        headline = fmtHours(result.meanHours),
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepDurationNeedChart(result)
            StatRow(
                listOf(
                    "need" to cleanDash(fmtHours(result.needHours)),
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
fun SleepDebtCard(
    result: SleepDebtCardResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val recoveryText = result.recoveryDaysEstimate?.let { d ->
        if (d == 0) "clear" else "~${d}d"
    } ?: "n/a"
    val recentText = result.recentShortfallMin?.let { sf ->
        when {
            sf > 0.5 -> "+${cleanDash(fmtMinutes(sf))} short"
            sf < -0.5 -> "${cleanDash(fmtMinutes(abs(sf)))} extra"
            else -> "on target"
        }
    } ?: "n/a"

    DomainCard(
        title = "Sleep Debt",
        question = "How much unpaid sleep have you built up over the past two weeks?",
        state = result.state,
        source = "summary.sleep_debt (debt_min, recent_shortfall_min, need_h, state, days), summary.nights.stages",
        method = "Tracks daily sleep shortfalls over 14 days against your 90 day personal sleep need (7 to 9 hours), fading older nights linearly and capping debt at 10 hours. Recovery pace estimates roughly 4 full nights per hour of built up debt.",
        citation = "Kitamura 2016",
        headline = result.debtMin?.let { cleanDash(fmtMinutes(it)) },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepDebtCurveChart(result)
            StatRow(
                listOf(
                    "state" to (result.debtState ?: "n/a"),
                    "last night" to recentText,
                    "need" to cleanDash(fmtHours(result.needHours)),
                    "est. clear" to recoveryText,
                )
            )
            val extra = result.extraMinPerNight7d
            if (extra != null && extra >= 5.0) {
                Text(
                    text = "Adding about ${cleanDash(fmtMinutes(extra))} per night over the next week pays down the current balance.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
fun DurationSpreadCard(
    result: DurationSpreadResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    DomainCard(
        title = "Duration Spread",
        question = "Does your sleep length stay steady night to night, or swing between short crashes and long catch ups?",
        state = result.state,
        source = "summary.nights (metrics.asleep_min, stages, in_bed_h), summary.profile.age",
        method = "Groups each main night into short, borderline, recommended (7 to 9 hours for adults), and long bands, then computes your median, middle 50% spread (IQR), shortest, and longest night.",
        citation = "Hirshkowitz 2015",
        headline = result.targetPct?.let { "${it.roundToInt()}% target" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DurationSpreadChart(result)
            StatRow(
                listOf(
                    "shortest" to cleanDash(fmtHours(result.shortest?.hours)),
                    "median" to cleanDash(fmtHours(result.medianHours)),
                    "longest" to cleanDash(fmtHours(result.longest?.hours)),
                    "iqr" to cleanDash(fmtMinutes(result.iqrMin)),
                )
            )
        }
    }
}

@Composable
fun DaytimeNapsCard(
    result: DaytimeNapsResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    DomainCard(
        title = "Daytime Naps",
        question = "How often do you nap, and are late naps cutting into bedtime sleep drive?",
        state = result.state,
        source = "summary.nights (in_bed_h, metrics.asleep_min, start, end, ymd)",
        method = "Separates daytime naps (10 minutes up to 3 hours) from main nights, tracks weekly nap count and share of total sleep, and groups nap length into 10 to 30 min power naps, 31 to 60 min grogginess zone, and over 60 min extended naps.",
        citation = "Lovato 2010",
        headline = "${result.napCount} naps",
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DaytimeNapsChart(result)
            StatRow(
                listOf(
                    "per week" to (result.napsPerWeek?.let { fmt(it, 1) } ?: "n/a"),
                    "avg nap" to cleanDash(fmtMinutes(result.meanNapMin)),
                    "day share" to "${fmt(result.daytimeSharePct, 1)}%",
                    "after 3pm" to "${result.lateNapCount}",
                )
            )
            if (result.lateNapCount > 0) {
                Text(
                    text = "Red dots mark naps starting at or after 15:00, which can make falling asleep at night harder.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

// Section 2: Timing

@Composable
fun BedWakeWindowCard(
    result: BedWakeWindowResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    DomainCard(
        title = "Bed & Wake Window",
        question = "What clock times did you go to bed and wake up across recent nights?",
        state = result.state,
        source = "summary.nights (ymd, start, end, in_bed_h)",
        method = "Plots up to 14 recent main nights on a continuous 20:00 to 12:00 timeline, wrapping nights cleanly across midnight, with dashed guides for your median bedtime and wake time.",
        citation = "Fischer 2021",
        headline = result.avgInBedHours?.let { cleanDash(fmtHours(it)) },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepTimingBarsChart(result.showcase)
            StatRow(
                listOf(
                    "med bed" to cleanDash(result.medianBedLabel),
                    "med wake" to cleanDash(result.medianWakeLabel),
                    "bed spread" to (result.showcase.bedtimeMadMin?.let { "+/-${cleanDash(fmtMinutes(it))}" } ?: "n/a"),
                    "wake spread" to (result.showcase.wakeMadMin?.let { "+/-${cleanDash(fmtMinutes(it))}" } ?: "n/a"),
                )
            )
        }
    }
}

@Composable
fun ScheduleConsistencyCard(
    result: ScheduleConsistencyResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    DomainCard(
        title = "Schedule Consistency",
        question = "How tightly do your bedtimes and wake times cluster around the clock?",
        state = result.state,
        source = "summary.nights (start, end, ymd, in_bed_h)",
        method = "Measures how tightly your bedtimes and wake times cluster around a 24 hour clock using circular averages (so times crossing midnight do not skew the math), alongside your typical night to night shift.",
        citation = "Fischer 2021",
        headline = result.combinedSdMin?.let { "+/-${cleanDash(fmtMinutes(it))}" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ScheduleClockDialChart(result)
            StatRow(
                listOf(
                    "avg bed" to cleanDash(formatClockHour(result.bedtime?.meanHour)),
                    "avg wake" to cleanDash(formatClockHour(result.wakeTime?.meanHour)),
                    "bed shift/d" to cleanDash(fmtMinutes(result.bedDayToDayShiftMin)),
                    "wake shift/d" to cleanDash(fmtMinutes(result.wakeDayToDayShiftMin)),
                )
            )
        }
    }
}

@Composable
fun SleepRegularityCard(
    result: SleepRegularityCardResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    DomainCard(
        title = "Sleep Regularity Index",
        question = "Are you asleep and awake at the same clock hours from one day to the next?",
        state = result.state,
        source = "summary.nights (ymd, start, end, in_bed_h)",
        method = "Checks every 30 minute slot across consecutive 24 hour days to measure how often you are in the same sleep or wake state 24 hours apart (SRI = 200 * match rate - 100). Scores of 75 or higher reflect a steady body clock.",
        citation = "Phillips 2017",
        headline = result.sriScore?.let { "${fmt(it, 0)} / 100" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepRegularityChart(result)
            StatRow(
                listOf(
                    "status" to (result.sriState ?: "n/a"),
                    "day pairs" to "${result.consecutivePairs}",
                    "nights" to "${result.nightsCount}",
                    "target" to ">= 75",
                )
            )
        }
    }
}

// Section 3: Continuity

@Composable
fun SleepEfficiencyCard(
    result: SleepEfficiencyResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    DomainCard(
        title = "Sleep Efficiency",
        question = "What share of your time in bed is spent actually sleeping?",
        state = result.state,
        source = "summary.nights (efficiency, metrics.asleep_min, stages, in_bed_h)",
        method = "Tracks the percentage of time in bed spent actually asleep (using stored efficiency or smoothed sleep stages) against the 85% target benchmark and 75% low efficiency line.",
        citation = "Ohayon 2017",
        headline = result.meanEfficiencyPct?.let { "${fmt(it, 0)}%" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepEfficiencyChart(result)
            StatRow(
                listOf(
                    "status" to (result.status ?: "n/a"),
                    "latest" to (result.latestEfficiencyPct?.let { "${fmt(it, 0)}%" } ?: "n/a"),
                    ">= 85%" to "${result.meetingTargetCount}/${result.nightCount}",
                    "avg bed" to cleanDash(fmtMinutes(result.meanInBedMin)),
                )
            )
        }
    }
}

@Composable
fun LatencyWasoCard(
    result: LatencyAndWasoResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val headlineText = if (result.meanSolMin != null && result.meanWasoMin != null) {
        "${result.meanSolMin.roundToInt()}m / ${result.meanWasoMin.roundToInt()}m"
    } else {
        null
    }

    DomainCard(
        title = "Latency & WASO",
        question = "How quickly do you fall asleep, and how many minutes do you lie awake overnight?",
        state = result.state,
        source = "summary.nights (metrics.sol_min, metrics.waso_min, stages, in_bed_h), summary.profile.age",
        method = "Reads fall asleep time (Sleep Onset Latency) and middle of the night wake time (Wake After Sleep Onset) from stored sleep metrics or smoothed stages against age adjusted National Sleep Foundation guidelines.",
        citation = "Ohayon 2017",
        headline = headlineText,
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LatencyWasoChart(result)
            StatRow(
                listOf(
                    "avg onset" to cleanDash(fmtMinutes(result.meanSolMin)),
                    "avg wake" to cleanDash(fmtMinutes(result.meanWasoMin)),
                    "onset <=30m" to "${result.solWithinGoodCount}/${result.nightCount}",
                    "wake <=${result.wasoGoodLimitMin.roundToInt()}m" to "${result.wasoWithinGoodCount}/${result.nightCount}",
                )
            )
            if (result.solStatus == "elevated" || result.wasoStatus == "elevated") {
                Text(
                    text = "Average awake time sits above the typical NSF guideline range for your age group.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
fun SleepFragmentationCard(
    result: SleepFragmentationResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    DomainCard(
        title = "Sleep Fragmentation",
        question = "Does your sleep run smoothly, or get broken up by wake ups and stage jumps?",
        state = result.state,
        source = "summary.nights (metrics.frag_index, metrics.awakenings, stages, in_bed_h)",
        method = "Counts sleep stage switches per hour asleep and wake bouts lasting at least 1 minute from stored sleep metrics or smoothed stages, compared against typical adult ranges (7.7 to 13.5 switches per hour).",
        citation = "Swihart 2008",
        headline = result.meanFragIndex?.let { "${fmt(it, 1)} /h" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SleepFragmentationChart(result)
            val fourthStat = if (result.meanLongAwakenings5m != null) {
                ">=5m wake" to fmt(result.meanLongAwakenings5m, 1)
            } else {
                "quietest" to (result.quietestNight?.let { "${fmt(it.fragIndex, 1)}/h" } ?: "n/a")
            }
            StatRow(
                listOf(
                    "status" to (result.status ?: "n/a"),
                    "wakes/nt" to cleanDash(fmt(result.meanAwakenings, 1)),
                    "peak" to (result.mostFragmentedNight?.let { "${fmt(it.fragIndex, 1)}/h" } ?: "n/a"),
                    fourthStat,
                )
            )
        }
    }
}

// Section 4: Stages

@Composable
fun StageAgeNormsCard(
    result: SleepArchitectureResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    DomainCard(
        title = "Stages vs Age Norms",
        question = "How does your mix of Deep, REM, Light, and Awake time compare with people your age?",
        state = result.state,
        source = "summary.nights (deep_pct, light_pct, rem_pct, wake_pct, stages), summary.profile.age",
        method = "Averages Deep, REM, Light, and Awake shares across staged main nights and compares each stage with age matched sleep lab norms (Ohayon 2004). Wearable staging is sharpest on sleep vs wake and has moderate scatter between deep and light sleep.",
        citation = "Ohayon 2004",
        headline = "${result.stagesInNormCount}/4 in norm",
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StageAgeNormsChart(result)
            StatRow(
                listOf(
                    "age band" to result.norms.ageBandLabel,
                    "avg deep" to (result.meanDeepPct?.let { "${fmt(it, 0)}%" } ?: "n/a"),
                    "avg rem" to (result.meanRemPct?.let { "${fmt(it, 0)}%" } ?: "n/a"),
                    "nights" to "${result.nightCount}",
                )
            )
            Text(
                text = "Shaded bars mark typical sleep lab ranges for age ${result.norms.ageBandLabel}.",
                fontFamily = Obs.prose,
                fontSize = 11.sp,
                color = colors.muted,
            )
        }
    }
}

@Composable
fun UltradianBalanceCard(
    result: UltradianBalanceResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val headlineText = if (result.meanDeepFirstHalfPct != null && result.meanRemSecondHalfPct != null) {
        "${result.meanDeepFirstHalfPct.roundToInt()}% / ${result.meanRemSecondHalfPct.roundToInt()}%"
    } else {
        result.meanRestorativePct?.let { "${it.roundToInt()}% rest." }
    }

    DomainCard(
        title = "Night Half Balance",
        question = "Are you getting physical Deep sleep early in the night and dream REM sleep toward morning?",
        state = result.state,
        source = "summary.nights (metrics.deep_first_half_pct, metrics.rem_first_half_pct, deep_pct, rem_pct, stages)",
        method = "Splits each night at its midpoint to measure Deep sleep share in the first half (typically 60% or higher) and REM share in the second half (typically 60% or higher), plus combined Deep and REM restorative time.",
        citation = "Carskadon 2011",
        headline = headlineText,
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            UltradianBalanceChart(result)
            StatRow(
                listOf(
                    "pattern" to (result.patternLabel ?: "n/a"),
                    "deep+rem" to (result.meanRestorativePct?.let { "${fmt(it, 0)}%" } ?: "n/a"),
                    "rest./nt" to cleanDash(fmtMinutes(result.meanRestorativeMin)),
                    "nights" to "${result.nightCount}",
                )
            )
        }
    }
}

@Composable
fun CyclesRemLatencyCard(
    result: CyclesAndRemLatencyResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    DomainCard(
        title = "Cycles & REM Latency",
        question = "Are you finishing full 90 minute sleep cycles and reaching dream sleep on schedule?",
        state = result.state,
        source = "summary.nights (metrics.cycles, metrics.rem_latency_min, metrics.asleep_min, stages, in_bed_h)",
        method = "Counts completed sleep cycles (REM periods of at least 3 minutes merged across gaps under 15 minutes) and minutes from falling asleep to first REM against typical 4 to 6 cycle and 70 to 120 minute norms.",
        citation = "Carskadon 2011",
        headline = result.meanCycles?.let { "${fmt(it, 1)} cycles" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CyclesRemLatencyChart(result)
            StatRow(
                listOf(
                    "avg cycles" to cleanDash(fmt(result.meanCycles, 1)),
                    "first rem" to cleanDash(fmtMinutes(result.meanRemLatencyMin)),
                    "cycle len" to cleanDash(fmtMinutes(result.meanCycleLenMin)),
                    "4 to 6 cyc" to "${result.normalCycleNights}/${result.nightCount}",
                )
            )
            if (result.remLatencyStatus != null && result.remLatencyStatus != "typical range") {
                Text(
                    text = "Average time to first REM sits outside the typical 70 to 120 minute window.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }
        }
    }
}
