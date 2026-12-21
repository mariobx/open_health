package md.thomas.openoura.cards.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.ActivityZonesStackedChart
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchB
import md.thomas.openoura.data.Units
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsStat
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.SessionRow
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtMinutes
import java.util.Locale
import kotlin.math.roundToInt

/**
 * All 13 core Activity domain cards framed with [DomainCard].
 * Organized across 4 sections: Live, Volume, Intensity, Bouts.
 */

private fun formatStepsCompact(steps: Double?): String {
    if (steps == null || !steps.isFinite()) return "n/a"
    return String.format(Locale.US, "%,d", steps.roundToInt())
}

private fun formatKcalCompact(kcal: Double?): String {
    if (kcal == null || !kcal.isFinite()) return "n/a"
    return String.format(Locale.US, "%,d kcal", kcal.roundToInt())
}

private fun formatSignedPct(pct: Double?): String {
    if (pct == null || !pct.isFinite()) return "n/a"
    val sign = if (pct >= 0.0) "+" else ""
    return "$sign${pct.roundToInt()}%"
}

private fun formatDurationClean(seconds: Double?): String =
    Units.fmtDurationSeconds(seconds).replace('\u2014'.toString(), "n/a")

// ── Section 1: Live (Day 1 Ring Telemetry) ───────────────────────────────────────────────────

@Composable
fun LiveMetStreamCard(ctx: CardContext) {
    val result = remember(ctx.events, ctx.nowUnix) { computeLiveMetStream(ctx) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_live_met", ctx) }
    val dayNote = when {
        result.targetDay == null -> null
        result.isToday -> "today"
        else -> result.targetDay.toString()
    }

    DomainCard(
        title = "Live MET Stream",
        question = "How hard are you moving minute by minute today compared with sitting quietly?",
        state = result.state,
        source = "Raw ring tag 80 (activity_information minute met array) placed on local time via RingClock.",
        method = "Deduplicates minute effort readings (0.5 to 25.0 MET, where 1.0 MET is sitting still) on your latest synced day, plots your daily average line, and counts minutes below 1.5 (sitting), 1.5 to 3.0 (light), 3.0 to 6.0 (moderate), and 6.0+ MET (vigorous).",
        citation = "Ainsworth 2011",
        headline = result.latestMet?.let { "%.1f MET".format(Locale.US, it) },
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveMetTimelineChart(result)
            StatRow(
                listOf(
                    "avg" to (result.meanMet?.let { "%.2f".format(Locale.US, it) } ?: "n/a"),
                    "peak" to (result.peakMet?.let { "%.1f".format(Locale.US, it) } ?: "n/a"),
                    "active" to "${result.activeMin}m",
                    "light" to "${result.lightMin}m",
                )
            )
            ObsStat(
                label = "net MET minutes (${dayNote ?: "latest"})",
                value = "%.0f".format(Locale.US, result.netMetMinutes),
            )
        }
    }
}

@Composable
fun LiveMotionCard(ctx: CardContext) {
    val result = remember(ctx.events, ctx.telemetry, ctx.nowUnix) { computeLiveMotion(ctx) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_live_motion", ctx) }
    val headline = when {
        result.motionEventCount > 0 -> formatDurationClean(result.totalMotionSeconds)
        result.meanMotionLevel != null -> "lvl %.1f".format(Locale.US, result.meanMotionLevel)
        else -> null
    }

    DomainCard(
        title = "Live Motion",
        question = "How many seconds of physical movement has your ring picked up today?",
        state = result.state,
        source = "Raw ring tag 71 (motion_event motion_seconds and low_intensity) and tag 107 (motion_period motion_levels).",
        method = "Adds active moving seconds across 30 second accelerometer windows (0 to 30s each) on your latest synced day to compute moving time and active share, paired with periodic motion levels.",
        citation = "Migueles 2017 · Choi 2011",
        headline = headline,
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveMotionTimelineChart(result)
            StatRow(
                listOf(
                    "moving" to (result.movingSharePct?.let { "${it.roundToInt()}%" } ?: "n/a"),
                    "low int." to formatDurationClean(result.totalLowIntensitySeconds),
                    "peak 30s" to (result.peakWindowSeconds?.let { "${it.roundToInt()}s" } ?: "n/a"),
                    "avg level" to (result.meanMotionLevel?.let { "%.1f".format(Locale.US, it) } ?: "n/a"),
                )
            )
            val spanLabel = if (result.motionEventCount > 0) {
                "${result.motionEventCount} windows (${formatDurationClean(result.observedWindowSeconds)})"
            } else {
                "${result.motionPeriodCount} period packets"
            }
            ObsStat("observed today", spanLabel)
        }
    }
}

@Composable
fun VigorousBurstsCard(ctx: CardContext) {
    val result = remember(ctx.events, ctx.nowUnix) { computeVigorousBursts(ctx) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_vilpa", ctx) }

    DomainCard(
        title = "Vigorous Bursts",
        question = "How many short 1 to 2 minute bursts of hard everyday effort did you log today?",
        state = result.state,
        source = "Raw ring tag 80 (activity_information minute met array) on your latest synced day.",
        method = "Finds unbroken 1 to 2 minute bursts at 6.0 MET or higher (vigorous intermittent lifestyle physical activity, daily target 3 bursts) alongside short 1 to 5 minute brisk bouts at 3.0 MET or higher.",
        citation = "Stamatakis 2022",
        headline = "${result.vilpaBoutCount} / ${result.targetVilpaBouts}",
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VilpaProgressChart(result)
            StatRow(
                listOf(
                    "vilpa" to "${result.vilpaBoutCount}",
                    "vig min" to "${result.vigorousMinutes}m",
                    "brisk" to "${result.briskBurstCount}",
                    "peak met" to (result.peakBurstMet?.let { "%.1f".format(Locale.US, it) } ?: "n/a"),
                )
            )
            ObsStat(
                label = "longest vigorous burst",
                value = if (result.longestVigorousBoutMin > 0) "${result.longestVigorousBoutMin} min" else "none yet",
            )
        }
    }
}

// ── Section 2: Volume ────────────────────────────────────────────────────────────────────────

@Composable
fun StepsTierCard(ctx: CardContext) {
    val rawStepPackets = remember(ctx.events) { countRawStepFeaturePackets(ctx) }
    val result = remember(ctx.summary, rawStepPackets) { computeStepsAndTier(ctx.summary, rawStepPackets) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_steps_tier", ctx) }
    val colors = Obs.colors
    val tierTone = when (result.latestTier) {
        StepTier.HIGHLY_ACTIVE, StepTier.ACTIVE -> colors.good
        StepTier.SOMEWHAT_ACTIVE -> colors.ink
        StepTier.LOW_ACTIVE, StepTier.SEDENTARY -> colors.ink2
        null -> colors.muted
    }

    DomainCard(
        title = "Steps & Tier",
        question = "How many verified steps did you take, and where does that sit on the Tudor-Locke scale?",
        state = result.state,
        source = "summary.activity_daily (verified steps), summary.profile (age), and ring tags 126 and 127 status.",
        method = "Places verified daily step totals on the Tudor-Locke scale (<5k Sedentary, 5k to 7.5k Low Active, 7.5k to 10k Somewhat Active, 10k to 12.5k Active, 12.5k+ Highly Active) with 7 day and 30 day averages. Ring 5 stores encoded gait packets in tags 126 and 127; when verified step decoding is not enabled yet, steps stay null rather than guessing steps from METs.",
        citation = "Tudor-Locke 2011 · Saint-Maurice 2020",
        headline = result.latestSteps?.let(::formatStepsCompact),
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            result.latestTier?.let { tier ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${tier.label.uppercase(Locale.US)} (${tier.rangeLabel})",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = tierTone,
                    )
                    Text(
                        text = "vs 7d avg ${formatSignedPct(result.deltaVs7dPct)}",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                }
            }
            StepsTierChart(result)
            StatRow(
                listOf(
                    "7d avg (${result.avg7dDays}d)" to formatStepsCompact(result.avg7d),
                    "30d avg (${result.avg30dDays}d)" to formatStepsCompact(result.avg30d),
                    "adult ref" to "${result.paluchTargetLow / 1000}k to ${result.paluchTargetHigh / 1000}k",
                )
            )
        }
    }
}

@Composable
fun DistanceMilesCard(ctx: CardContext) {
    val rawStepPackets = remember(ctx.events) { countRawStepFeaturePackets(ctx) }
    val result = remember(ctx.summary, rawStepPackets) { computeDistanceMiles(ctx.summary, rawStepPackets) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_distance_miles", ctx) }

    DomainCard(
        title = "Distance in Miles",
        question = "How many miles have you covered on foot over the last week and month?",
        state = result.state,
        source = "summary.activity_daily (distance_m converted to mi, and verified steps for stride in ft).",
        method = "Converts daily distance to US miles (meters / 1609.344), sums observed days in rolling 7 day and 30 day windows, and calculates average stride length in feet when verified steps exist. Stays gated when steps and distance are null rather than guessing miles from METs.",
        citation = "Tudor-Locke 2011 · Saint-Maurice 2020",
        headline = result.latestMiles?.let { "%.1f mi".format(Locale.US, it) },
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DistanceMilesBarChart(result)
            StatRow(
                listOf(
                    "7d total (${result.rolling7dDays}d)" to "%.1f mi".format(Locale.US, result.rolling7dMiles),
                    "7d avg/day" to (result.avg7dMilesPerDay?.let { "%.1f mi".format(Locale.US, it) } ?: "n/a"),
                    "30d total" to "%.1f mi".format(Locale.US, result.rolling30dMiles),
                    "stride" to (result.avgStrideFeet?.let { "%.1f ft".format(Locale.US, it) } ?: "n/a"),
                )
            )
        }
    }
}

@Composable
fun EnergyPalCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeEnergyPal(ctx.summary) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_energy_pal", ctx) }
    val colors = Obs.colors
    val bandTone = when (result.latestBand) {
        PalBand.MODERATELY_ACTIVE, PalBand.VIGOROUSLY_ACTIVE -> colors.good
        PalBand.EXTREME -> colors.bad
        PalBand.SEDENTARY_LIGHT, PalBand.VERY_LOW -> colors.ink2
        null -> colors.muted
    }

    DomainCard(
        title = "Energy & PAL",
        question = "How much of your daily kcal burn comes from movement on top of resting metabolism?",
        state = result.state,
        source = "summary.activity_daily (active_kcal and total_kcal in kcal, using Schofield resting estimate).",
        method = "Computes resting burn as total_kcal minus active_kcal (Schofield weight and age estimate) and checks your Physical Activity Level (PAL = total / resting) against FAO/WHO/UNU bands: <1.40 Very Low, 1.40 to 1.69 Sedentary or Light, 1.70 to 1.99 Moderately Active, and 2.00 to 2.40 Vigorously Active.",
        citation = "FAO/WHO/UNU 2004",
        headline = result.latestPal?.let { "%.2f PAL".format(Locale.US, it) },
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            result.latestBand?.let { band ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${band.label.uppercase(Locale.US)} (${band.rangeLabel})",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = bandTone,
                    )
                    Text(
                        text = "7d avg ${fmt(result.avg7dPal, 2).replace('\u2014'.toString(), "n/a")}",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                }
            }
            EnergyPalChart(result)
            StatRow(
                listOf(
                    "active" to formatKcalCompact(result.latestActiveCal),
                    "resting" to formatKcalCompact(result.latestRestingCal),
                    "total" to formatKcalCompact(result.latestTotalCal),
                    "active %" to (result.latestActiveSharePct?.let { "${it.roundToInt()}%" } ?: "n/a"),
                )
            )
        }
    }
}

@Composable
fun StreaksAndBestsCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeStreaksAndBests(ctx.summary) }
    val rawStepPackets = remember(ctx.events) { countRawStepFeaturePackets(ctx) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_streaks_bests", ctx) }
    val headline = when {
        result.observedStepDays > 0 && result.currentStreak7500 > 0 -> "${result.currentStreak7500}d streak"
        result.observedStepDays > 0 -> "best ${result.longestStreak7500}d"
        result.bestActiveCal != null -> formatKcalCompact(result.bestActiveCal.value)
        else -> null
    }

    DomainCard(
        title = "Streaks & Bests",
        question = "How long are your active step streaks, and what are your single day highs?",
        state = result.state,
        source = "summary.activity_daily (verified steps, distance_m in mi, and active_kcal).",
        method = "Counts consecutive calendar days clearing 7,500 and 10,000 verified steps (missing days reset a current streak) and tracks your all time single day highs for steps, miles, and active kcal. When steps are null, step streaks pause rather than reporting 0 day streaks.",
        citation = "Tudor-Locke 2011 · Saint-Maurice 2020",
        headline = headline,
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (result.observedStepDays > 0) {
                StreakStripChart(result.calendarStrip)
                StatRow(
                    listOf(
                        "7.5k cur / max" to "${result.currentStreak7500}d / ${result.longestStreak7500}d",
                        "10k cur / max" to "${result.currentStreak10000}d / ${result.longestStreak10000}d",
                        "7.5k hit rate" to (result.hitRate7500Pct?.let { "${it.roundToInt()}%" } ?: "n/a"),
                    )
                )
            } else {
                val packetNote = if (rawStepPackets > 0) {
                    " ($rawStepPackets raw tag 126 and 127 gait packets stored)"
                } else {
                    " (raw gait packets live in ring tags 126 and 127)"
                }
                Text(
                    text = "Step streaks pause until verified step decoding is enabled$packetNote. OpenHealth never uses MET step guesses for streak counts.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = Obs.colors.muted,
                )
            }
            Rule("personal bests (${result.observedDays}d)")
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                result.bestSteps?.let { b ->
                    ObsStat("peak steps (${b.date})", formatStepsCompact(b.value))
                }
                result.bestMiles?.let { b ->
                    ObsStat("peak distance (${b.date})", "%.1f mi".format(Locale.US, b.value))
                }
                result.bestActiveCal?.let { b ->
                    ObsStat("peak active energy (${b.date})", formatKcalCompact(b.value))
                }
            }
        }
    }
}

// ── Section 3: Intensity ─────────────────────────────────────────────────────────────────────

@Composable
fun DailyIntensityZonesCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeIntensityZonesDetail(ctx.summary) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_intensity_zones", ctx) }
    val inherited = result.inherited

    DomainCard(
        title = "Daily Intensity Zones",
        question = "How does each day divide across sitting, light, moderate, and vigorous movement?",
        state = result.state,
        source = "summary.activity_profile (96 x 15 min buckets) and summary.activity_daily (7 day rolling totals).",
        method = "Sorts each day's 15 minute movement buckets into sitting or rest (<1.5), light (1.5 to 3.0), moderate (3.0 to 6.0), and vigorous (6.0+), paired with 7 day averages and verified rolling totals.",
        citation = "Ainsworth 2011 · Troiano 2008",
        headline = result.latestDay?.let { "${it.activeMin.roundToInt()}m active" },
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (inherited.rolling7dDays > 0) {
                StatRow(
                    listOf(
                        "7d steps" to formatStepsCompact(result.rolling7dVerifiedSteps),
                        "7d miles" to (result.rolling7dVerifiedMiles?.let { "%.1f mi".format(Locale.US, it) } ?: "n/a"),
                        "7d active" to formatKcalCompact(inherited.rolling7dActiveCal),
                    )
                )
            }
            ActivityZonesStackedChart(days = inherited.dailyIntensity)
            result.latestDay?.let { latest ->
                Rule("latest 4 zone split (${latest.date})")
                FourZoneProportionBar(latest)
            }
            StatRow(
                listOf(
                    "7d avg mod" to (result.avg7dModerateMin?.let { "${it.roundToInt()}m" } ?: "n/a"),
                    "7d avg vig" to (result.avg7dVigorousMin?.let { "${it.roundToInt()}m" } ?: "n/a"),
                    "7d avg light" to (result.avg7dLightMin?.let { fmtMinutes(it).replace('\u2014'.toString(), "n/a") } ?: "n/a"),
                )
            )
        }
    }
}

@Composable
fun WhoMovementGoalCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeWhoGuidelines(ctx.summary) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_who_goal", ctx) }
    val colors = Obs.colors
    val tierTone = when (result.whoTier) {
        WhoGoalTier.OPTIMAL, WhoGoalTier.MEETING -> colors.good
        WhoGoalTier.BELOW -> colors.ink2
        null -> colors.muted
    }

    DomainCard(
        title = "WHO Movement Goal",
        question = "Are your last 7 days clearing the 150 minute weekly moderate and vigorous target?",
        state = result.state,
        source = "summary.activity_profile across a rolling 7 calendar day window.",
        method = "Adds moderate minutes (3.0 to 6.0) plus 2 times vigorous minutes (6.0+) against the WHO 2020 adult target of 150 to 300 weighted minutes per week, and compares active MET minutes with IPAQ 600 (Moderate) and 3,000 (High) thresholds.",
        citation = "Bull 2020 · IPAQ 2003",
        headline = "${result.weightedMvpaMin.roundToInt()} / 150m",
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                result.whoTier?.let { t ->
                    Text(
                        text = t.label.uppercase(Locale.US),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = tierTone,
                    )
                }
                result.ipaqTier?.let { ipaq ->
                    Text(
                        text = "IPAQ ${ipaq.label}",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                }
            }
            WhoProgressChart(result)
            StatRow(
                listOf(
                    "moderate" to "${result.weeklyModerateMin.roundToInt()}m",
                    "vigorous" to "${result.weeklyVigorousMin.roundToInt()}m",
                    "weighted" to "${result.weightedMvpaMin.roundToInt()}m",
                    "who %" to "${result.whoMinTargetPct.roundToInt()}%",
                )
            )
        }
    }
}

@Composable
fun PeakIntensityMxCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computePeakIntensityMx(ctx.summary) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_peak_mx", ctx) }

    DomainCard(
        title = "Peak Intensity MX",
        question = "What minimum effort level did you hold across your busiest 15, 30, 60, and 120 minutes?",
        state = result.state,
        source = "summary.activity_profile (96 x 15 min movement buckets per day).",
        method = "Ranks each day's 15 minute movement blocks from highest to lowest and reports the effort floor held across your top 15, 30, 60, and 120 minutes (M15, M30, M60, M120) even when spread across separate walks, plotted against your 7 day median.",
        citation = "Rowlands 2019",
        headline = result.latest?.let { "%.1f M30".format(Locale.US, it.m30) },
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PeakIntensityMxChart(result)
            StatRow(
                listOf(
                    "7d m15" to (result.median7dM15?.let { "%.1f".format(Locale.US, it) } ?: "n/a"),
                    "7d m30" to (result.median7dM30?.let { "%.1f".format(Locale.US, it) } ?: "n/a"),
                    "7d m60" to (result.median7dM60?.let { "%.1f".format(Locale.US, it) } ?: "n/a"),
                    "7d m120" to (result.median7dM120?.let { "%.1f".format(Locale.US, it) } ?: "n/a"),
                )
            )
        }
    }
}

// ── Section 4: Bouts (Sitting, Active Hours, Workouts) ───────────────────────────────────────

@Composable
fun SittingBoutsCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeSittingBouts(ctx.summary) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_sitting_bouts", ctx) }
    val latest = result.latest

    DomainCard(
        title = "Sitting Bouts",
        question = "How long was your longest unbroken waking sitting stretch, and how often did you break it up?",
        state = result.state,
        source = "summary.activity_profile (15 min buckets) scoped to waking hours from summary.nights (default 07:00 to 23:00).",
        method = "Finds consecutive waking 15 minute blocks below 1.5 so overnight sleep never counts as sitting, then tracks total waking sitting time, longest unbroken stretch, bouts lasting 30+ and 60+ minutes, and movement breaks.",
        citation = "Tremblay 2017 · Diaz 2017",
        headline = latest?.let { fmtMinutes(it.longestBoutMin).replace('\u2014'.toString(), "n/a") },
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SittingBoutsChart(result)
            StatRow(
                listOf(
                    "waking sit" to fmtMinutes(latest?.wakingSedentaryMin).replace('\u2014'.toString(), "n/a"),
                    "30m+ / 60m+" to "${latest?.bouts30Plus ?: 0} / ${latest?.bouts60Plus ?: 0}",
                    "breaks" to "${latest?.sedentaryBreaks ?: 0}",
                    "7d avg max" to fmtMinutes(result.avg7dLongestBoutMin).replace('\u2014'.toString(), "n/a"),
                )
            )
        }
    }
}

@Composable
fun ActiveHoursCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeActiveHours(ctx.summary) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_active_hours", ctx) }
    val latest = result.latest

    DomainCard(
        title = "Active Hours",
        question = "How many waking clock hours included real movement toward a 12 hour daily goal?",
        state = result.state,
        source = "summary.activity_profile (15 min buckets) within waking hours from summary.nights.",
        method = "Counts distinct waking clock hours containing at least one 15 minute block at 1.5 or higher (move hours, daily goal 12) and at least one block at 3.0 or higher (brisk hours) over your last 14 days.",
        citation = "Ainsworth 2011 · Tremblay 2017",
        headline = latest?.let { "${it.moveHours} / ${result.targetMoveHours}h" },
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ActiveHoursBarChart(result)
            StatRow(
                listOf(
                    "move hrs" to "${latest?.moveHours ?: 0}h",
                    "brisk hrs" to "${latest?.briskHours ?: 0}h",
                    "7d avg move" to (result.avg7dMoveHours?.let { "%.1fh".format(Locale.US, it) } ?: "n/a"),
                    "12h goal (7d)" to "${result.targetHitDays7d}/${result.avg7dDays}d",
                )
            )
        }
    }
}

@Composable
fun DetectedWorkoutsCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeDetectedWorkouts(ctx.summary) }
    val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("activity:activity_workouts", ctx) }

    DomainCard(
        title = "Detected Workouts",
        question = "Which exercise sessions has your ring automatically detected this week?",
        state = result.state,
        source = "summary.workouts from the on device activity detector (empty in the model free lite build).",
        method = "Keeps detected sessions with confidence >= 0.5 and positive duration, totals sessions and minutes across a rolling 7 day window from your latest workout, and breaks down volume by activity type.",
        citation = "Bull 2020 · Ainsworth 2011",
        headline = "${result.weeklyMinutes} min",
        allTimeSeries = allTime,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatRow(
                listOf(
                    "7d sessions" to "${result.weeklySessions}",
                    "7d minutes" to "${result.weeklyMinutes}m",
                    "avg length" to (result.avgDurationMin?.let { "${it.roundToInt()}m" } ?: "n/a"),
                    "longest" to (result.longestSessionMin?.let { "${it}m" } ?: "n/a"),
                )
            )
            if (result.typeMix.isNotEmpty()) {
                Rule("activity mix (${result.totalSessions} total)")
                WorkoutMixBars(result.typeMix)
            }
            if (result.recentSessions.isNotEmpty()) {
                Rule("recent sessions")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (session in result.recentSessions) {
                        SessionRow(
                            label = session.label,
                            durationMin = session.durationMin,
                            startHM = "${session.dayLabel.takeLast(5)} ${session.startHM}",
                        )
                    }
                }
            }
        }
    }
}
