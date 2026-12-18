package md.thomas.openoura.cards.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    val hrDrop = computeOvernightHrDrop(summary)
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
                question = "What does an open weighted formula suggest for today's training intensity?",
                state = state,
                source = "summary.nights (hrv_ms, rhr, in_bed_h), summary.sleep_debt (need_h), summary.activity_daily (steps, active_kcal)",
                method = "Transparent open readiness estimate (not Oura's proprietary score). Combines causal 60d ln(RMSSD) z-score (35%), inverted causal 60d RHR z-score (30%), sleep shortfall vs target (20%), and EWMA workload ratio (15%), re-normalized over available inputs. Maps to Push (>= 80), Normal (60-79), Easy (40-59), or Rest (< 40). Not medical advice.",
                citation = "Kiviniemi 2007 / Plews 2013",
                headline = headline,
            ) {
                OpenReadinessChart(readiness = readiness)
            }
        },

        DomainCardEntry(key = "overnight_hr_drop", section = "Readiness") {
            val state = CardState.gate(
                what = "nights with overnight HR trace",
                have = hrDrop.qualifyingNights,
                need = OVERNIGHT_HR_DROP_MIN_NIGHTS,
            )
            val latest = hrDrop.latest
            DomainCard(
                title = "Overnight HR Drop",
                question = "How early in the night did resting heart rate settle to its lowest point?",
                state = state,
                source = "summary.nights[].series.hr (nocturnal HR curve), summary.nights[].in_bed_h",
                method = "Smooths each night's HR curve with a 3-point moving average, locates the minimum HR nadir as a percent of the sleep span, and classifies settling shape: Early (< 25%), Hammock (25-65%), Downward slope (> 65%), or Elevated / flat (drop < 2 bpm after 55%). Compares against your causal 14-night median nadir timing.",
                citation = "Myllymaki 2011 / Trinder 2001",
                headline = latest?.let { "${it.nadirPct.roundToInt()}% night" },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OvernightHrDropChart(drop = hrDrop)
                    if (latest != null) {
                        val dropLabel = if (latest.dropFromStartBpm >= 0.05) {
                            "-${fmt(latest.dropFromStartBpm, 1)} bpm"
                        } else {
                            "0.0 bpm"
                        }
                        StatRow(
                            items = listOf(
                                "nadir hr" to "${fmt(latest.nadirBpm)} bpm",
                                "initial drop" to dropLabel,
                                "time to low" to (latest.nadirHours?.let { "${fmt(it, 1)}h" } ?: "—"),
                                "14d med" to (hrDrop.priorMedianNadirPct?.let { "${it.roundToInt()}%" } ?: "—"),
                            )
                        )
                    }
                }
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
                question = "Is my 7-day rolling HRV trend inside my personal normal band?",
                state = state,
                source = "summary.nights[].hrv_ms (primary sleep RMSSD, ms)",
                method = "Transforms nightly RMSSD via natural log ln(RMSSD), plots the 7-day rolling mean (>= 4 nights) against a strictly causal prior 28-day Smallest Worthwhile Change corridor (mean +/- 0.5 SD, >= 7 prior nights).",
                citation = "Plews 2013 / Buchheit 2014",
                headline = corridor.state,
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
                question = "Is my autonomic response adapting smoothly or swinging day to day?",
                state = state,
                source = "summary.nights[].hrv_ms (7-day rolling ln(RMSSD) CV%)",
                method = "Computes 7-day coefficient of variation (100 * SD / mean of ln(RMSSD)) alongside 7-day mean slope. Low CV% (<= 4%) with steady or rising mean indicates smooth adaptation; elevated CV% indicates unabsorbed stress; compressed CV% (< 1.8%) or high CV% alongside falling mean triggers an overload watch.",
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
                question = "Is tonight's resting heart rate elevated outside my usual range?",
                state = state,
                source = "summary.nights[].rhr (nightly lowest heart rate, bpm)",
                method = "Compares tonight's RHR against strictly causal prior 14-day and 60-day medians and computes a robust z-score using 1.4826 * MAD (minimum scale 1.5 bpm). Flags Rested (<= -0.5 SD), Normal, Elevated (1.0-2.0 SD), or High strain (>= 2.0 SD above usual range).",
                citation = "Buchheit 2014",
                headline = rhrDev.delta60Bpm?.let { "%+.1f bpm".format(it) },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RhrDeviationChart(rhr = rhrDev)
                    StatRow(
                        items = listOf(
                            "tonight" to "${fmt(rhrDev.latestRhrBpm)} bpm",
                            "vs 14d" to (rhrDev.delta14Bpm?.let { "%+.1f".format(it) } ?: "—"),
                            "60d base" to "${fmt(rhrDev.baseline60Bpm, 1)} bpm",
                            "z-score" to (rhrDev.latestZ?.let { "%+.1f".format(it) } ?: "—"),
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
                question = "Where does tonight sit across resting heart rate and HRV together?",
                state = state,
                source = "summary.nights[] (paired rhr and hrv_ms on primary sleeps)",
                method = "Plots paired nightly RHR (x-axis) against HRV (y-axis) split at personal medians into four quadrants: Primed (low RHR, high HRV), Active recovery (high RHR, high HRV), Low HR / low HRV (check fatigue vs vagal saturation), and Strained (high RHR, low HRV).",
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
                question = "Is my 7-day acute workload ramping safely versus my 28-day chronic base?",
                state = state,
                source = "summary.activity_daily (steps, active_kcal)",
                method = "Exponentially weighted moving average (EWMA) Acute:Chronic Workload Ratio using lambda = 2/(7+1) for 7-day acute load and 2/(28+1) for 28-day chronic load. Sweet spot sits between 0.8 and 1.3; above 1.3 flags caution and above 1.5 flags a load spike.",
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
                question = "Am I varying hard and easy days enough to avoid staleness?",
                state = state,
                source = "summary.activity_daily (active_kcal, fallback steps) or summary.activity_profile (MET-min)",
                method = "Computes 7-day Training Monotony = mean daily load / SD of daily load, and Weekly Strain = 7-day load sum * Monotony. Monotony above 2.0 flags repetitive loading with too little hard/easy contrast.",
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
                question = "Does my long-term conditioning outweigh short-term training fatigue?",
                state = state,
                source = "summary.activity_daily (active_kcal / 10, fallback MET-min / 6 or steps / 200)",
                method = "Banister impulse-response Performance Management model on a daily Training Load Index (500 active cal = 50 TLI). Tracks 42-day EWMA Fitness (CTL), 7-day EWMA Fatigue (ATL), Form (TSB = prior CTL - prior ATL), and 7-day CTL ramp rate (flags > +7/wk).",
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
                question = "Is my nervous system absorbing the last 3 days of physical load?",
                state = state,
                source = "summary.activity_daily / activity_profile paired with next-morning summary.nights (hrv_ms, rhr)",
                method = "Compares the 3-day average external load z-score against the 3-day internal autonomic response z-score (average of +z(lnRMSSD) and -z(RHR)), each scaled against strictly causal prior 28-day baselines to separate absorbing load, supercompensation, unabsorbed load, and non-training strain.",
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
                question = "How many nights in a row have my recovery vitals stayed on baseline?",
                state = state,
                source = "summary.nights[] (paired hrv_ms and rhr)",
                method = "Evaluates each night causally against its prior 28-night baseline (>= 7 prior nights). A night counts as recovered when ln(RMSSD) stays at or above the Plews lower SWC bound (mean - 0.5 SD) and RHR stays within usual bounds (median + max(2 bpm, 1 robust SD)).",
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
                what = "high-load days with HRV follow-up",
                have = rebound.eventCount,
                need = REBOUND_MIN_EVENTS,
            )
            val headline = rebound.medianDaysToBaseline?.let { med ->
                if (med > 3.0) "> 3d" else "${fmt(med, 1)}d"
            }
            DomainCard(
                title = "Rebound Speed",
                question = "How quickly does my HRV bounce back after a high-load day?",
                state = state,
                source = "summary.activity_daily / activity_profile paired with follow-up summary.nights[].hrv_ms",
                method = "Detects high-load blocks (>= 1.25x your causal prior 14-day median load) and tracks follow-up nightly HRV on D+1, D+2, and D+3 as a percent of pre-load 14-day median HRV. Measures median days to return to >= 95% of baseline plus your latest 3-night ln(RMSSD) slope.",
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
    )
}

private fun formatCompactLoad(v: Double?): String {
    if (v == null || !v.isFinite()) return "—"
    return when {
        v >= 10_000.0 -> "%.1fk".format(v / 1000.0)
        v >= 1_000.0 -> "%.1fk".format(v / 1000.0)
        else -> "${v.roundToInt()}"
    }
}
