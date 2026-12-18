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
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.data.Units
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsStat
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.SessionRow
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtMinutes
import kotlin.math.roundToInt

/**
 * All 13 Activity domain cards framed with [DomainCard].
 * Organized across 4 sections: Live, Volume, Intensity, Bouts.
 */

private fun formatStepsCompact(steps: Double?): String {
    if (steps == null || !steps.isFinite()) return "-"
    val rounded = steps.roundToInt()
    return "%,d".format(rounded)
}

private fun formatSignedPct(pct: Double?): String {
    if (pct == null || !pct.isFinite()) return "-"
    val sign = if (pct >= 0.0) "+" else ""
    return "$sign${pct.roundToInt()}%"
}

// ── Section 1: Live (Day-1 Ring Telemetry) ───────────────────────────────────────────────────

@Composable
fun LiveMetStreamCard(ctx: CardContext) {
    val result = remember(ctx.events, ctx.nowUnix) { computeLiveMetStream(ctx) }
    val dayNote = when {
        result.targetDay == null -> null
        result.isToday -> "today"
        else -> result.targetDay.toString()
    }

    DomainCard(
        title = "Live MET Stream",
        question = "How intensely are you moving minute by minute today?",
        state = result.state,
        source = "Raw ring tag 80 (activity_information met array) placed on local time via RingClock.",
        method = "Deduplicates minute intensity readings (0.5 to 25.0 MET) for your latest synced day, averages intensity, and counts minutes below 1.5 (sitting), 1.5 to 3.0 (light), 3.0 to 6.0 (moderate), and 6.0+ MET (vigorous).",
        citation = "Ainsworth 2011",
        headline = result.latestMet?.let { "%.1f MET".format(it) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveMetTimelineChart(result)
            StatRow(
                listOf(
                    "mean" to (result.meanMet?.let { "%.2f".format(it) } ?: "-"),
                    "peak" to (result.peakMet?.let { "%.1f".format(it) } ?: "-"),
                    "active" to "${result.activeMin}m",
                    "light" to "${result.lightMin}m",
                )
            )
            ObsStat(
                label = "net MET minutes (${dayNote ?: "latest"})",
                value = "%.0f".format(result.netMetMinutes),
            )
        }
    }
}

@Composable
fun LiveMotionCard(ctx: CardContext) {
    val result = remember(ctx.events, ctx.telemetry, ctx.nowUnix) { computeLiveMotion(ctx) }
    val headline = when {
        result.motionEventCount > 0 -> Units.fmtDurationSeconds(result.totalMotionSeconds)
        result.meanMotionLevel != null -> "lvl %.1f".format(result.meanMotionLevel)
        else -> null
    }

    DomainCard(
        title = "Live Motion",
        question = "How much movement is your ring capturing today?",
        state = result.state,
        source = "Raw ring tag 71 (motion_event motion_seconds, low_intensity) and tag 107 (motion_period motion_levels).",
        method = "Sums active movement seconds across 30 second windows (0 to 30s) on your latest synced day to compute moving time and active share, paired with periodic motion levels.",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LiveMotionTimelineChart(result)
            StatRow(
                listOf(
                    "moving" to (result.movingSharePct?.let { "${it.roundToInt()}%" } ?: "-"),
                    "low int." to Units.fmtDurationSeconds(result.totalLowIntensitySeconds),
                    "peak 30s" to (result.peakWindowSeconds?.let { "${it.roundToInt()}s" } ?: "-"),
                    "avg level" to (result.meanMotionLevel?.let { "%.1f".format(it) } ?: "-"),
                )
            )
            val spanLabel = if (result.motionEventCount > 0) {
                "${result.motionEventCount} windows (${Units.fmtDurationSeconds(result.observedWindowSeconds)})"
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

    DomainCard(
        title = "Vigorous Bursts",
        question = "How many short vigorous bursts of everyday movement did you hit today?",
        state = result.state,
        source = "Raw ring tag 80 (activity_information minute level met array) on the latest synced day.",
        method = "Finds unbroken 1 to 2 minute vigorous bursts at 6.0 MET or higher (VILPA) against a 3 to 4 daily burst target, plus short 1 to 5 minute brisk bursts at 3.0 MET or higher.",
        citation = "Stamatakis 2022",
        headline = "${result.vilpaBoutCount} / ${result.targetVilpaBouts}",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VilpaProgressChart(result)
            StatRow(
                listOf(
                    "vilpa" to "${result.vilpaBoutCount}",
                    "vig min" to "${result.vigorousMinutes}m",
                    "brisk" to "${result.briskBurstCount}",
                    "peak met" to (result.peakBurstMet?.let { "%.1f".format(it) } ?: "-"),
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
    val result = remember(ctx.summary) { computeStepsAndTier(ctx.summary) }
    val colors = Obs.colors
    val tierTone = when (result.latestTier) {
        StepTier.HIGHLY_ACTIVE, StepTier.ACTIVE -> colors.good
        StepTier.SOMEWHAT_ACTIVE -> colors.ink
        StepTier.LOW_ACTIVE, StepTier.SEDENTARY -> colors.ink2
        null -> colors.muted
    }

    DomainCard(
        title = "Steps & Tier",
        question = "How many steps did you take and which activity tier are you in?",
        state = result.state,
        source = "summary.activityDaily (steps) and summary.profile (age for longevity band).",
        method = "Places your latest daily step count on the Tudor-Locke scale (<5k Sedentary, 5k to 7.5k Low Active, 7.5k to 10k Somewhat Active, 10k to 12.5k Active, 12.5k+ Highly Active) alongside 7 day and 30 day averages.",
        citation = "Tudor-Locke 2011",
        headline = formatStepsCompact(result.latestSteps),
        allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.forTrend(ctx.summary, TrendMetric.STEPS) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            result.latestTier?.let { tier ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${tier.label.uppercase()} (${tier.rangeLabel})",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = tierTone,
                    )
                    Text(
                        text = "vs 7d ${formatSignedPct(result.deltaVs7dPct)}",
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
                    "longevity ref" to "${result.paluchTargetLow / 1000}k to ${result.paluchTargetHigh / 1000}k",
                )
            )
        }
    }
}

@Composable
fun DistanceMilesCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeDistanceMiles(ctx.summary) }

    DomainCard(
        title = "Distance in Miles",
        question = "How many miles have you covered recently?",
        state = result.state,
        source = "Daily distance and step totals from your synced activity summary.",
        method = "Converts daily meters to US miles (meters / 1609.344), totals a rolling 7 calendar day window from your latest day, and estimates stride length in feet when both distance and steps are recorded.",
        headline = result.latestMiles?.let { "%.1f mi".format(it) },
        allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.forTrend(ctx.summary, TrendMetric.DISTANCE) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DistanceMilesBarChart(result)
            StatRow(
                listOf(
                    "7d total (${result.rolling7dDays}d)" to "%.1f mi".format(result.rolling7dMiles),
                    "7d avg/day" to (result.avg7dMilesPerDay?.let { "%.1f mi".format(it) } ?: "-"),
                    "30d total" to "%.1f mi".format(result.rolling30dMiles),
                    "stride" to (result.avgStrideFeet?.let { "%.1f ft".format(it) } ?: "-"),
                )
            )
        }
    }
}

@Composable
fun EnergyPalCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeEnergyPal(ctx.summary) }
    val colors = Obs.colors
    val bandTone = when (result.latestBand) {
        PalBand.MODERATELY_ACTIVE, PalBand.VIGOROUSLY_ACTIVE -> colors.good
        PalBand.EXTREME -> colors.bad
        PalBand.SEDENTARY_LIGHT, PalBand.VERY_LOW -> colors.ink2
        null -> colors.muted
    }

    DomainCard(
        title = "Energy & PAL",
        question = "How much of your daily calorie burn comes from movement vs resting metabolism?",
        state = result.state,
        source = "summary.activityDaily (active_kcal, total_kcal), displayed in US calories (cal).",
        method = "Computes resting calories as total minus active and checks your Physical Activity Level (PAL = total / resting) against FAO/WHO/UNU bands: <1.40 Very Low, 1.40 to 1.69 Sedentary or Light, 1.70 to 1.99 Moderately Active, and 2.00 to 2.40 Vigorously Active.",
        citation = "FAO/WHO/UNU 2004",
        headline = result.latestPal?.let { "%.2f PAL".format(it) },
        allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.forTrend(ctx.summary, TrendMetric.ACTIVE_CALORIES) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            result.latestBand?.let { band ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${band.label.uppercase()} (${band.rangeLabel})",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = bandTone,
                    )
                    Text(
                        text = "7d avg ${fmt(result.avg7dPal, 2)}",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                }
            }
            EnergyPalChart(result)
            StatRow(
                listOf(
                    "active" to Units.fmtCal(result.latestActiveCal),
                    "resting" to Units.fmtCal(result.latestRestingCal),
                    "total" to Units.fmtCal(result.latestTotalCal),
                    "active %" to (result.latestActiveSharePct?.let { "${it.roundToInt()}%" } ?: "-"),
                )
            )
        }
    }
}

@Composable
fun StreaksAndBestsCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeStreaksAndBests(ctx.summary) }
    val headline = if (result.currentStreak7500 > 0) {
        "${result.currentStreak7500}d streak"
    } else {
        "best ${result.longestStreak7500}d"
    }

    DomainCard(
        title = "Streaks & Bests",
        question = "What are your longest active streaks and all time best days?",
        state = result.state,
        source = "summary.activityDaily (steps, distance_m, active_kcal).",
        method = "Counts consecutive calendar days hitting 7,500 and 10,000 steps (missing days reset a streak) and tracks your all time single day highs for steps, miles, and active calories.",
        citation = "Tudor-Locke 2011",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StreakStripChart(result.calendarStrip)
            StatRow(
                listOf(
                    "7.5k cur / max" to "${result.currentStreak7500}d / ${result.longestStreak7500}d",
                    "10k cur / max" to "${result.currentStreak10000}d / ${result.longestStreak10000}d",
                    "7.5k hit rate" to (result.hitRate7500Pct?.let { "${it.roundToInt()}%" } ?: "-"),
                )
            )
            Rule("personal bests (${result.observedDays}d)")
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                result.bestSteps?.let { b ->
                    ObsStat("peak steps (${b.date})", formatStepsCompact(b.value))
                }
                result.bestMiles?.let { b ->
                    ObsStat("peak distance (${b.date})", "%.1f mi".format(b.value))
                }
                result.bestActiveCal?.let { b ->
                    ObsStat("peak active energy (${b.date})", Units.fmtCal(b.value))
                }
            }
        }
    }
}

// ── Section 3: Intensity ─────────────────────────────────────────────────────────────────────

@Composable
fun DailyIntensityZonesCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeIntensityZonesDetail(ctx.summary) }
    val inherited = result.inherited

    DomainCard(
        title = "Daily Intensity Zones",
        question = "How does each day split across sitting, light, moderate, and vigorous movement?",
        state = result.state,
        source = "summary.activityProfile (96 x 15 min MET bins) and summary.activityDaily (rolling 7 day totals).",
        method = "Classifies each day's 15 minute MET buckets into sedentary (<1.5), light (1.5 to 3.0), moderate (3.0 to 6.0), and vigorous (6.0+ MET), paired with rolling 7 day miles, steps, and active calories.",
        citation = "Ainsworth 2011",
        headline = result.latestDay?.let { "${it.activeMin.roundToInt()}m active" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (inherited.rolling7dDays > 0) {
                StatRow(
                    listOf(
                        "7d steps" to formatStepsCompact(inherited.rolling7dSteps),
                        "7d miles" to "%.1f mi".format(inherited.rolling7dMiles),
                        "7d active" to Units.fmtCal(inherited.rolling7dActiveCal),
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
                    "7d mod/d" to (result.avg7dModerateMin?.let { "${it.roundToInt()}m" } ?: "-"),
                    "7d vig/d" to (result.avg7dVigorousMin?.let { "${it.roundToInt()}m" } ?: "-"),
                    "7d light/d" to (result.avg7dLightMin?.let { fmtMinutes(it) } ?: "-"),
                )
            )
        }
    }
}

@Composable
fun WhoMovementGoalCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeWhoGuidelines(ctx.summary) }
    val colors = Obs.colors
    val tierTone = when (result.whoTier) {
        WhoGoalTier.OPTIMAL, WhoGoalTier.MEETING -> colors.good
        WhoGoalTier.BELOW -> colors.ink2
        null -> colors.muted
    }

    DomainCard(
        title = "WHO Movement Goal",
        question = "Are you meeting weekly moderate and vigorous activity guidelines?",
        state = result.state,
        source = "summary.activityProfile across a rolling 7 calendar day window.",
        method = "Adds moderate minutes (3.0 to 6.0 MET) plus 2 times vigorous minutes (6.0+ MET) against the WHO 2020 adult target of 150 to 300 weighted minutes per week, and compares active MET minutes with IPAQ 600 (Moderate) and 3,000 (High) levels.",
        citation = "Bull 2020 · IPAQ 2003",
        headline = "${result.weightedMvpaMin.roundToInt()} / 150m",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                result.whoTier?.let { t ->
                    Text(
                        text = t.label.uppercase(),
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

    DomainCard(
        title = "Peak Intensity MX",
        question = "How hard do you move during your most active minutes of the day?",
        state = result.state,
        source = "summary.activityProfile (96 x 15 min MET bins per day).",
        method = "Ranks each day's 15 minute activity blocks from highest to lowest and reports the minimum intensity (MET) held across your top 15, 30, 60, and 120 minutes (M15, M30, M60, M120), plotted alongside your 7 day median.",
        citation = "Rowlands 2019",
        headline = result.latest?.let { "%.1f M30".format(it.m30) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PeakIntensityMxChart(result)
            StatRow(
                listOf(
                    "7d m15" to (result.median7dM15?.let { "%.1f".format(it) } ?: "-"),
                    "7d m30" to (result.median7dM30?.let { "%.1f".format(it) } ?: "-"),
                    "7d m60" to (result.median7dM60?.let { "%.1f".format(it) } ?: "-"),
                    "7d m120" to (result.median7dM120?.let { "%.1f".format(it) } ?: "-"),
                )
            )
        }
    }
}

// ── Section 4: Bouts (Sitting, Active Hours, Workouts) ───────────────────────────────────────

@Composable
fun SittingBoutsCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeSittingBouts(ctx.summary) }
    val latest = result.latest

    DomainCard(
        title = "Sitting Bouts",
        question = "How long are your longest unbroken stretches of sitting, and how often do you break them up?",
        state = result.state,
        source = "summary.activityProfile (15 min MET bins) limited to waking hours from summary.nights (default 07:00 to 23:00).",
        method = "Finds consecutive waking 15 minute blocks below 1.5 MET to track total waking sitting time, your longest unbroken stretch, bouts lasting 30+ and 60+ minutes (Diaz 2017 risk thresholds), and transitions back to movement.",
        citation = "Tremblay 2017 · Diaz 2017",
        headline = latest?.let { fmtMinutes(it.longestBoutMin) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SittingBoutsChart(result)
            StatRow(
                listOf(
                    "waking sed" to fmtMinutes(latest?.wakingSedentaryMin),
                    "30m+ / 60m+" to "${latest?.bouts30Plus ?: 0} / ${latest?.bouts60Plus ?: 0}",
                    "breaks" to "${latest?.sedentaryBreaks ?: 0}",
                    "7d avg max" to fmtMinutes(result.avg7dLongestBoutMin),
                )
            )
        }
    }
}

@Composable
fun ActiveHoursCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeActiveHours(ctx.summary) }
    val latest = result.latest

    DomainCard(
        title = "Active Hours",
        question = "In how many waking hours of the day do you get up and move?",
        state = result.state,
        source = "summary.activityProfile (15 min MET bins) within waking hours from summary.nights.",
        method = "Counts waking clock hours with at least one 15 minute block at 1.5 MET or higher (move hours, goal 12 per day) and at least one block at 3.0 MET or higher (brisk hours) over the last 14 days.",
        citation = "Ainsworth 2011",
        headline = latest?.let { "${it.moveHours} / ${result.targetMoveHours}h" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ActiveHoursBarChart(result)
            StatRow(
                listOf(
                    "move hrs" to "${latest?.moveHours ?: 0}h",
                    "brisk hrs" to "${latest?.briskHours ?: 0}h",
                    "7d avg move" to (result.avg7dMoveHours?.let { "%.1fh".format(it) } ?: "-"),
                    "12h goal (7d)" to "${result.targetHitDays7d}/${result.avg7dDays}d",
                )
            )
        }
    }
}

@Composable
fun DetectedWorkoutsCard(ctx: CardContext) {
    val result = remember(ctx.summary) { computeDetectedWorkouts(ctx.summary) }

    DomainCard(
        title = "Detected Workouts",
        question = "Which workouts has your ring automatically detected?",
        state = result.state,
        source = "Automatic workout detection from your local summary (empty in the lite flavor).",
        method = "Keeps detected workouts with confidence >= 0.5 and positive duration, totals sessions and minutes over a rolling 7 day window from your latest session, and breaks down time by workout type.",
        headline = "${result.weeklyMinutes} min",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatRow(
                listOf(
                    "7d sessions" to "${result.weeklySessions}",
                    "7d minutes" to "${result.weeklyMinutes}m",
                    "avg length" to (result.avgDurationMin?.let { "${it.roundToInt()}m" } ?: "-"),
                    "longest" to (result.longestSessionMin?.let { "${it}m" } ?: "-"),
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
