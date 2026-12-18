package md.thomas.openoura.cards.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.AcwrGaugeBar
import md.thomas.openoura.aggregations.AutonomicQuadrantChart
import md.thomas.openoura.aggregations.LnRmssdCorridorChart
import md.thomas.openoura.aggregations.buildPhysiologyAndCorrelations
import md.thomas.openoura.aggregations.computeAcwr
import md.thomas.openoura.aggregations.computeLnRmssdCorridor
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import kotlin.math.roundToInt

/** Section names for the Recovery domain chip bar. */
val RECOVERY_SECTIONS: List<String> = listOf("Readiness", "Autonomic", "Load", "Balance")

/**
 * Builds all 12 Recovery domain cards cleanly split across 4 sections.
 * Every card enforces an honest [CardState] gate so empty / Day-1 data renders a progress
 * indicator rather than garbage.
 */
fun buildRecoveryCards(ctx: CardContext): List<DomainCardEntry> {
    val summary = ctx.summary

    // Compute pure JVM engines once per composition pass
    val readiness = computeOpenReadiness(summary)
    val corridor = computeLnRmssdCorridor(summary)
    val stability = computeHrvStability(summary)
    val rhrDev = computeRhrDeviation(summary)
    val physiology = buildPhysiologyAndCorrelations(summary)
    val autonomic = classifyAutonomicQuadrant(physiology)
    val acwr = computeAcwr(summary)
    val foster = computeFosterMonotony(summary)
    val pmc = computeBanisterPmc(summary)
    val strainRec = computeStrainRecoveryBalance(summary)
    val streaks = computeRecoveryStreaks(summary)
    val rebound = computeReboundSpeed(summary)

    return listOf(
        // ── Section 1: Readiness ────────────────────────────────────────────────────────────
        DomainCardEntry(key = "open_readiness", section = "Readiness") {
            val state = CardState.gate(
                what = "nights with HRV and RHR",
                have = readiness.pairedNights,
                need = OPEN_READINESS_MIN_NIGHTS,
            )
            val headline = if (readiness.score != null && readiness.dayType != null) {
                "${readiness.score.roundToInt()} · ${readiness.dayType.label}"
            } else {
                null
            }
            DomainCard(
                title = "Open Readiness",
                question = "How ready is your body for harder training today?",
                state = state,
                source = "summary.nights (hrv_ms, rhr, in_bed_h), summary.sleep_debt (need_h), summary.activity_daily (steps, active_kcal)",
                method = "Open readiness estimate (not Oura's proprietary score). Combines 60 day ln(RMSSD) z score (35%), inverted 60 day resting HR z score (30%), sleep shortfall vs target (20%), and EWMA workload ratio (15%), rescaled over available inputs. Bands: Push (>= 80), Normal (60 to 79), Easy (40 to 59), and Rest (< 40). Not medical advice.",
                citation = "Kiviniemi 2007 / Plews 2013",
                headline = headline,
            ) {
                OpenReadinessChart(readiness = readiness)
            }
        },

        // ── Section 2: Autonomic ────────────────────────────────────────────────────────────
        DomainCardEntry(key = "hrv_swc_corridor", section = "Autonomic") {
            val state = if (corridor.state != null) {
                CardState.Ready
            } else {
                CardState.gate(
                    what = "recent nights with HRV",
                    have = minOf(corridor.validNights, 7),
                    need = 8,
                )
            }
            DomainCard(
                title = "HRV SWC Corridor",
                question = "Is your 7 day HRV trend sitting inside your normal range?",
                state = state,
                source = "summary.nights[].hrv_ms (primary sleep RMSSD, ms)",
                method = "Takes the natural log of nightly RMSSD and plots your 7 day rolling average (at least 4 nights) against a prior 28 day Smallest Worthwhile Change band (mean +/- 0.5 SD, using at least 7 prior nights).",
                citation = "Plews 2013 / Buchheit 2014",
                headline = corridor.state,
                allTimeSeries = remember(summary) { SummaryAllTimeSeries.forTrend(summary, TrendMetric.HRV) },
            ) {
                LnRmssdCorridorChart(corridor = corridor)
            }
        },

        DomainCardEntry(key = "hrv_cv_stability", section = "Autonomic") {
            val state = if (stability.state != null) {
                CardState.Ready
            } else {
                CardState.gate(
                    what = "nights with HRV",
                    have = minOf(stability.validNights, HRV_STABILITY_MIN_NIGHTS - 1),
                    need = HRV_STABILITY_MIN_NIGHTS,
                )
            }
            DomainCard(
                title = "HRV Stability",
                question = "Is your nervous system adapting smoothly or swinging from day to day?",
                state = state,
                source = "Nightly HRV (7 day rolling ln(RMSSD) CV%).",
                method = "Tracks the 7 day spread of nightly HRV (CV% = 100 * SD / mean of ln(RMSSD)) alongside your 7 day average trend. Low CV% (<= 4%) with a steady or rising average points to smooth adaptation, higher CV% points to unabsorbed stress, and very flat CV% (< 1.8%) or high CV% with a falling average flags overload.",
                citation = "Plews 2012 / Flatt & Esco 2016",
                headline = stability.latestCv7Pct?.let { "${fmt(it, 1)}% CV" },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HrvStabilityChart(stability = stability)
                    StatRow(
                        items = listOf(
                            "7d cv%" to (stability.latestCv7Pct?.let { "${fmt(it, 1)}%" } ?: "—"),
                            "base cv%" to (stability.baselineCvPct?.let { "${fmt(it, 1)}%" } ?: "—"),
                            "7d mean" to fmt(stability.latestMean7Ln, 2),
                            "7d shift" to (stability.mean7DeltaLn?.let { "%+.2f".format(it) } ?: "—"),
                        )
                    )
                }
            }
        },

        DomainCardEntry(key = "rhr_baseline_deviation", section = "Autonomic") {
            val state = if (rhrDev.state != null) {
                CardState.Ready
            } else {
                CardState.gate(
                    what = "recent nights with RHR",
                    have = minOf(rhrDev.validNights, RHR_DEVIATION_MIN_NIGHTS - 1),
                    need = RHR_DEVIATION_MIN_NIGHTS,
                )
            }
            DomainCard(
                title = "Resting HR Shift",
                question = "Is tonight's resting heart rate higher than your usual range?",
                state = state,
                source = "summary.nights[].rhr (nightly lowest heart rate, bpm)",
                method = "Compares tonight's resting HR against your prior 14 day and 60 day medians using a MAD scaled z score (1.4826 * MAD, minimum scale 1.5 bpm). Flags Rested (<= -0.5 SD), Normal, Elevated (1.0 to 2.0 SD), or High strain (>= 2.0 SD above usual).",
                citation = "Buchheit 2014",
                headline = rhrDev.delta60Bpm?.let { "%+.1f bpm".format(it) },
                allTimeSeries = remember(summary) { SummaryAllTimeSeries.forTrend(summary, TrendMetric.RESTING_HR) },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RhrDeviationChart(rhr = rhrDev)
                    StatRow(
                        items = listOf(
                            "tonight" to "${fmt(rhrDev.latestRhrBpm)} bpm",
                            "vs 14d" to (rhrDev.delta14Bpm?.let { "%+.1f".format(it) } ?: "—"),
                            "60d base" to "${fmt(rhrDev.baseline60Bpm, 1)} bpm",
                            "z score" to (rhrDev.latestZ?.let { "%+.1f".format(it) } ?: "—"),
                        )
                    )
                }
            }
        },

        DomainCardEntry(key = "autonomic_quadrant", section = "Autonomic") {
            val state = CardState.gate(
                what = "nights with HRV and RHR",
                have = autonomic.pairedNights,
                need = AUTONOMIC_QUADRANT_MIN_NIGHTS,
            )
            val quad = autonomic.latestQuadrant
            val colors = Obs.colors
            DomainCard(
                title = "Autonomic Balance",
                question = "Where does tonight land when you look at resting heart rate and HRV together?",
                state = state,
                source = "summary.nights[] (paired rhr and hrv_ms on primary sleeps)",
                method = "Plots tonight's resting HR (horizontal) against HRV (vertical), split at your personal medians into four zones: Primed (low RHR, high HRV), Active recovery (high RHR, high HRV), Low HR / low HRV (check fatigue vs vagal saturation), and Strained (high RHR, low HRV).",
                citation = "Kiviniemi 2007",
                headline = quad?.label,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (quad != null) {
                        val tone = when (quad) {
                            AutonomicQuadrant.PRIMED -> colors.good
                            AutonomicQuadrant.ACTIVE_RECOVERY -> colors.ink
                            AutonomicQuadrant.VAGAL_SATURATION -> colors.deep
                            AutonomicQuadrant.STRAINED -> colors.bad
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RecoveryStatusPill(quad.label, tone)
                            Text("n = ${autonomic.pairedNights} nights", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
                        }
                        Text(quad.note, fontFamily = Obs.prose, fontSize = 12.sp, color = colors.ink2)
                    }
                    AutonomicQuadrantChart(
                        points = physiology.autonomicPoints,
                        medianRhr = physiology.medianRhr,
                        medianHrv = physiology.medianHrv,
                    )
                    StatRow(
                        items = listOf(
                            "latest" to "${fmt(autonomic.latestRhrBpm)} / ${fmt(autonomic.latestHrvMs)}",
                            "median" to "${fmt(autonomic.medianRhrBpm)} / ${fmt(autonomic.medianHrvMs)}",
                            "14d primed" to (autonomic.primedPct14d?.let { "${it.roundToInt()}%" } ?: "—"),
                            "14d strained" to (autonomic.strainedPct14d?.let { "${it.roundToInt()}%" } ?: "—"),
                        )
                    )
                }
            }
        },

        // ── Section 3: Load ─────────────────────────────────────────────────────────────────
        DomainCardEntry(key = "ewma_acwr", section = "Load") {
            val state = if (acwr.latestAcwr != null) {
                CardState.Ready
            } else {
                CardState.gate(
                    what = "days with step activity",
                    have = minOf(acwr.observedDays, 6),
                    need = 7,
                )
            }
            val headline = if (acwr.latestAcwr != null && acwr.zone != null) {
                "${fmt(acwr.latestAcwr, 2)} · ${acwr.zone}"
            } else {
                null
            }
            DomainCard(
                title = "Workload Ratio",
                question = "Is your recent 7 day workload ramping safely compared with your 28 day base?",
                state = state,
                source = "summary.activity_daily (steps, active_kcal)",
                method = "Computes an exponentially weighted Acute:Chronic Workload Ratio (EWMA ACWR) using a 7 day recent average against a 28 day baseline. The sweet spot sits between 0.8 and 1.3; above 1.3 flags caution and above 1.5 flags a load spike.",
                citation = "Gabbett 2016 / Williams 2017",
                headline = headline,
            ) {
                AcwrGaugeBar(acwr = acwr)
            }
        },

        DomainCardEntry(key = "foster_monotony_strain", section = "Load") {
            val state = CardState.gate(
                what = "days with daily activity load",
                have = foster.observedDays,
                need = FOSTER_MIN_DAYS,
            )
            DomainCard(
                title = "Training Monotony",
                question = "Are you varying hard and easy days enough to avoid staleness?",
                state = state,
                source = "Daily activity calories (or steps) and activity profile (MET-min).",
                method = "Computes 7 day Training Monotony (average daily load divided by daily SD) and Weekly Strain (7 day load total times Monotony). Monotony above 2.0 flags repetitive daily load without enough hard and easy contrast.",
                citation = "Foster 1998",
                headline = foster.latestMonotony?.let {
                    if (foster.isConstantLoad) "> 2.0" else fmt(it, 2)
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FosterMonotonyChart(foster = foster)
                    val unit = foster.loadSource.unit
                    StatRow(
                        items = listOf(
                            "monotony" to (foster.latestMonotony?.let { fmt(it, 2) } ?: "—"),
                            "7d load" to "${formatCompactLoad(foster.latestWeeklyLoad)} $unit",
                            "7d strain" to formatCompactLoad(foster.latestWeeklyStrain),
                            "daily sd" to "${formatCompactLoad(foster.latestSdLoad)} $unit",
                        )
                    )
                }
            }
        },

        DomainCardEntry(key = "banister_pmc", section = "Load") {
            val state = CardState.gate(
                what = "days with activity load",
                have = pmc.observedDays,
                need = BANISTER_MIN_DAYS,
            )
            DomainCard(
                title = "Fitness & Form",
                question = "Does your fitness base outweigh recent training fatigue?",
                state = state,
                source = "Daily active calories (active_kcal / 10, fallback MET-min / 6 or steps / 200).",
                method = "Uses the Banister Performance Management model on a daily Training Load Index (500 active cal = 50 TLI). Tracks 42 day Fitness (CTL), 7 day Fatigue (ATL), and Form (TSB = prior CTL - prior ATL), flagging 7 day fitness ramps above +7 per week.",
                citation = "Banister 1975 / Allen & Coggan 2006",
                headline = pmc.latestTsb?.let { "TSB %+.0f".format(it) },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BanisterPmcChart(pmc = pmc)
                    StatRow(
                        items = listOf(
                            "ctl 42d" to fmt(pmc.latestCtl, 1),
                            "atl 7d" to fmt(pmc.latestAtl, 1),
                            "tsb form" to (pmc.latestTsb?.let { "%+.1f".format(it) } ?: "—"),
                            "7d ramp" to (pmc.rampRate7d?.let { "%+.1f".format(it) } ?: "—"),
                        )
                    )
                }
            }
        },

        // ── Section 4: Balance ──────────────────────────────────────────────────────────────
        DomainCardEntry(key = "strain_vs_recovery", section = "Balance") {
            val state = if (strainRec.state != null) {
                CardState.Ready
            } else {
                CardState.gate(
                    what = "paired activity and sleep days",
                    have = minOf(strainRec.pairedDays, STRAIN_RECOVERY_MIN_PAIRED_DAYS - 1),
                    need = STRAIN_RECOVERY_MIN_PAIRED_DAYS,
                )
            }
            DomainCard(
                title = "Strain vs Recovery",
                question = "Is your nervous system absorbing the last 3 days of physical load?",
                state = state,
                source = "Daily activity load paired with next morning nightly HRV and resting HR.",
                method = "Pairs your 3 day physical load z score with your 3 day autonomic response (average of +z(lnRMSSD) and -z(RHR)), both scaled against prior 28 day baselines. Separates absorbing load, supercompensation, unabsorbed load, and non training strain.",
                citation = "Bourdon 2017 / Meeusen 2013",
                headline = strainRec.state?.label,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StrainRecoveryChart(balance = strainRec)
                    StatRow(
                        items = listOf(
                            "3d strain" to (strainRec.strain3dZ?.let { "%+.2f SD".format(it) } ?: "—"),
                            "3d recov" to (strainRec.recovery3dZ?.let { "%+.2f SD".format(it) } ?: "—"),
                            "balance" to (strainRec.balanceGap?.let { "%+.2f SD".format(it) } ?: "—"),
                            "pairs" to "${strainRec.pairedDays}d",
                        )
                    )
                }
            }
        },

        DomainCardEntry(key = "recovery_streaks", section = "Balance") {
            val state = if (streaks.evaluatedNights >= 3) {
                CardState.Ready
            } else {
                CardState.gate(
                    what = "paired HRV and RHR nights",
                    have = minOf(streaks.pairedNights, RECOVERY_STREAKS_MIN_NIGHTS - 1),
                    need = RECOVERY_STREAKS_MIN_NIGHTS,
                )
            }
            val headline = if (streaks.currentStreak > 0) {
                "${streaks.currentStreak}d streak"
            } else {
                "0d streak"
            }
            DomainCard(
                title = "Recovery Streaks",
                question = "How many nights in a row have your recovery vitals stayed on baseline?",
                state = state,
                source = "summary.nights[] (paired hrv_ms and rhr)",
                method = "Checks each night against your prior 28 night baseline (at least 7 prior nights). A night counts as recovered when ln(RMSSD) stays at or above your lower SWC limit (mean - 0.5 SD) and resting HR stays within your usual range (median + max(2 bpm, 1 MAD scaled SD)).",
                citation = "Plews 2013",
                headline = headline,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RecoveryStreaksChart(streaks = streaks)
                    StatRow(
                        items = listOf(
                            "current" to "${streaks.currentStreak}d",
                            "best" to "${streaks.longestStreak}d",
                            "14d rate" to (streaks.last14Pct?.let { "${it.roundToInt()}%" } ?: "—"),
                            "14d on" to "${streaks.last14Recovered}/${streaks.last14Total}",
                        )
                    )
                }
            }
        },

        DomainCardEntry(key = "parasympathetic_rebound", section = "Balance") {
            val state = CardState.gate(
                what = "heavy load days with HRV follow up",
                have = rebound.eventCount,
                need = REBOUND_MIN_EVENTS,
            )
            val headline = rebound.medianDaysToBaseline?.let { med ->
                if (med > 3.0) "> 3d" else "${fmt(med, 1)}d"
            }
            DomainCard(
                title = "Rebound Speed",
                question = "How quickly does your HRV bounce back after a heavy load day?",
                state = state,
                source = "Daily activity load paired with follow up nightly HRV.",
                method = "Finds heavy load days (>= 1.25x your prior 14 day median load) and tracks nightly HRV over the next 3 nights (D+1, D+2, D+3) as a percentage of your pre load 14 day median HRV. Reports median days to reach >= 95% of baseline plus your latest 3 night HRV trend.",
                citation = "Stanley 2013",
                headline = headline,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReboundCurveChart(rebound = rebound)
                    StatRow(
                        items = listOf(
                            "med rebound" to (rebound.medianDaysToBaseline?.let { if (it > 3.0) "> 3d" else "${fmt(it, 1)}d" } ?: "—"),
                            "d+1 dip" to (rebound.avgDay1DipPct?.let { "%+.0f%%".format(it) } ?: "—"),
                            "3d slope" to (rebound.latest3dLnSlope?.let { "%+.2f/d".format(it) } ?: "—"),
                            "events" to "${rebound.eventCount}",
                        )
                    )
                }
            }
        },
    ) + buildExtraRecoveryCards(ctx)
}

private fun formatCompactLoad(v: Double?): String {
    if (v == null || !v.isFinite()) return "—"
    return when {
        v >= 10_000.0 -> "%.1fk".format(v / 1000.0)
        v >= 1_000.0 -> "%.1fk".format(v / 1000.0)
        else -> "${v.roundToInt()}"
    }
}
