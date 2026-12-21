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
import md.thomas.openoura.cards.core.WidgetMetadataBatchA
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
        // Section 1: Readiness
        DomainCardEntry(key = "open_readiness", section = "Readiness") {
            val state = CardState.gate(
                what = "nights with HRV and RHR",
                have = readiness.pairedNights,
                need = OPEN_READINESS_MIN_NIGHTS,
            )
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:open_readiness", ctx) }
            val headline = if (readiness.score != null && readiness.dayType != null) {
                "${readiness.score.roundToInt()} · ${readiness.dayType.label}"
            } else {
                null
            }
            DomainCard(
                title = "Open Readiness",
                question = "How ready is your body to push harder today based on your own history?",
                state = state,
                source = "summary.nights (hrv_ms, rhr, in_bed_h), summary.sleep_debt (need_h), summary.activity_daily (steps, active_kcal)",
                method = "Open readiness estimate (not Oura's closed score). Combines 60 day ln(RMSSD) z score (35%), inverted 60 day resting HR z score (30%), sleep duration vs target (20%), and EWMA workload ratio (15%), rescaled over available inputs. Bands: Push (>= 80), Normal (60 to 79), Easy (40 to 59), and Rest (< 40). Not medical advice.",
                citation = "Kiviniemi 2007 / Plews 2013",
                headline = headline,
                allTimeSeries = inspector,
            ) {
                OpenReadinessChart(readiness = readiness)
            }
        },

        // Section 2: Autonomic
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:hrv_swc_corridor", ctx) }
            DomainCard(
                title = "HRV SWC Corridor",
                question = "Is your 7 night HRV average staying inside your 28 night normal tunnel?",
                state = state,
                source = "summary.nights[].hrv_ms (primary sleep RMSSD, ms)",
                method = "Takes the natural log of nightly RMSSD and plots your 7 day rolling average (at least 4 nights) against a prior 28 day Smallest Worthwhile Change band (mean +/- 0.5 SD, using at least 7 prior nights).",
                citation = "Plews 2013 / Buchheit 2014",
                headline = corridor.state,
                allTimeSeries = inspector,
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:hrv_cv_stability", ctx) }
            DomainCard(
                title = "HRV Stability",
                question = "Are your nightly HRV readings holding steady across the week or swinging wildly?",
                state = state,
                source = "Nightly HRV (7 day rolling ln(RMSSD) CV%).",
                method = "Tracks the 7 day day to day bounce of nightly HRV (CV% = 100 * SD / mean of ln(RMSSD)) alongside your 7 day average trend. Low CV% (<= 4%) with a steady or rising average points to smooth adaptation, higher CV% points to unabsorbed stress, and very flat CV% (< 1.8%) or high CV% with a falling average flags overload.",
                citation = "Plews 2012 / Flatt & Esco 2016",
                headline = stability.latestCv7Pct?.let { "${fmt(it, 1)}% CV" },
                allTimeSeries = inspector,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HrvStabilityChart(stability = stability)
                    StatRow(
                        items = listOf(
                            "7d cv%" to (stability.latestCv7Pct?.let { "${fmt(it, 1)}%" } ?: "n/a"),
                            "base cv%" to (stability.baselineCvPct?.let { "${fmt(it, 1)}%" } ?: "n/a"),
                            "7d avg" to fmt(stability.latestMean7Ln, 2).replace("\u2014", "n/a"),
                            "7d shift" to (stability.mean7DeltaLn?.let { "%+.2f".format(it) } ?: "n/a"),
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:rhr_baseline_deviation", ctx) }
            DomainCard(
                title = "Resting HR Shift",
                question = "Did tonight's sleeping pulse settle below or jump above your 60 day norm?",
                state = state,
                source = "summary.nights[].rhr (nightly lowest heart rate, bpm)",
                method = "Compares tonight's resting HR against your prior 14 day and 60 day medians using a MAD scaled z score (1.4826 * MAD, minimum scale 1.5 bpm). Flags Rested (<= -0.5 SD), Normal, Elevated (1.0 to 2.0 SD), or High strain (>= 2.0 SD above usual).",
                citation = "Buchheit 2014",
                headline = rhrDev.delta60Bpm?.let { "%+.1f bpm".format(it) },
                allTimeSeries = inspector,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RhrDeviationChart(rhr = rhrDev)
                    StatRow(
                        items = listOf(
                            "tonight" to "${fmt(rhrDev.latestRhrBpm).replace("\u2014", "n/a")} bpm",
                            "vs 14d" to (rhrDev.delta14Bpm?.let { "%+.1f".format(it) } ?: "n/a"),
                            "60d avg" to "${fmt(rhrDev.baseline60Bpm, 1).replace("\u2014", "n/a")} bpm",
                            "z score" to (rhrDev.latestZ?.let { "%+.1f".format(it) } ?: "n/a"),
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:autonomic_quadrant", ctx) }
            val quad = autonomic.latestQuadrant
            val colors = Obs.colors
            DomainCard(
                title = "Autonomic Balance",
                question = "When you pair resting pulse and HRV together, does tonight land primed or strained?",
                state = state,
                source = "summary.nights[] (paired rhr and hrv_ms on primary sleeps)",
                method = "Plots tonight's resting HR (horizontal) against HRV (vertical), split at your personal medians into four zones: Primed (low RHR, high HRV), Active recovery (high RHR, high HRV), Low HR / low HRV (check deep fatigue vs saturation), and Strained (high RHR, low HRV).",
                citation = "Kiviniemi 2007",
                headline = quad?.label,
                allTimeSeries = inspector,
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
                            "latest" to "${fmt(autonomic.latestRhrBpm).replace("\u2014", "n/a")} / ${fmt(autonomic.latestHrvMs).replace("\u2014", "n/a")}",
                            "median" to "${fmt(autonomic.medianRhrBpm).replace("\u2014", "n/a")} / ${fmt(autonomic.medianHrvMs).replace("\u2014", "n/a")}",
                            "14d primed" to (autonomic.primedPct14d?.let { "${it.roundToInt()}%" } ?: "n/a"),
                            "14d strained" to (autonomic.strainedPct14d?.let { "${it.roundToInt()}%" } ?: "n/a"),
                        )
                    )
                }
            }
        },

        // Section 3: Load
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:ewma_acwr", ctx) }
            val headline = if (acwr.latestAcwr != null && acwr.zone != null) {
                "${fmt(acwr.latestAcwr, 2)} · ${acwr.zone}"
            } else {
                null
            }
            DomainCard(
                title = "Workload Ratio",
                question = "Is your last 7 days of movement ramping safely against your 28 day base?",
                state = state,
                source = "summary.activity_daily (steps, active_kcal)",
                method = "Computes an exponentially weighted Acute:Chronic Workload Ratio (EWMA ACWR) comparing your 7 day recent average against your 28 day baseline. Staying between 0.8 and 1.3 keeps weekly ramps gentle; above 1.3 flags caution and above 1.5 flags a sudden jump.",
                citation = "Gabbett 2016 / Williams 2017",
                headline = headline,
                allTimeSeries = inspector,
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:foster_monotony_strain", ctx) }
            DomainCard(
                title = "Training Monotony",
                question = "Does your week mix genuinely hard and easy days, or repeat the same daily grind?",
                state = state,
                source = "Daily activity calories (or steps) and activity profile (MET-min).",
                method = "Computes 7 day Training Monotony (average daily load divided by daily SD) and Weekly Strain (7 day load total times Monotony). Monotony above 2.0 flags repetitive daily effort without enough easy recovery contrast.",
                citation = "Foster 1998",
                headline = foster.latestMonotony?.let {
                    if (foster.isConstantLoad) "> 2.0" else fmt(it, 2)
                },
                allTimeSeries = inspector,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FosterMonotonyChart(foster = foster)
                    val unit = foster.loadSource.unit
                    StatRow(
                        items = listOf(
                            "monotony" to (foster.latestMonotony?.let { fmt(it, 2) } ?: "n/a"),
                            "daily avg" to "${formatCompactLoad(foster.latestMeanLoad)} $unit",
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:banister_pmc", ctx) }
            DomainCard(
                title = "Fitness & Form",
                question = "Does your 42 day fitness base outweigh your last 7 days of fatigue?",
                state = state,
                source = "Daily active calories (active_kcal / 10, fallback MET-min / 6 or steps / 200).",
                method = "Uses the Banister Performance Management model on a daily Training Load Index (500 active cal = 50 TLI). Tracks 42 day Fitness (CTL), 7 day Fatigue (ATL), and Form (TSB = prior CTL - prior ATL), flagging 7 day fitness ramps above +7 per week.",
                citation = "Banister 1975 / Allen & Coggan 2006",
                headline = pmc.latestTsb?.let { "TSB %+.0f".format(it) },
                allTimeSeries = inspector,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BanisterPmcChart(pmc = pmc)
                    StatRow(
                        items = listOf(
                            "ctl 42d" to fmt(pmc.latestCtl, 1).replace("\u2014", "n/a"),
                            "atl 7d" to fmt(pmc.latestAtl, 1).replace("\u2014", "n/a"),
                            "tsb form" to (pmc.latestTsb?.let { "%+.1f".format(it) } ?: "n/a"),
                            "7d ramp" to (pmc.rampRate7d?.let { "%+.1f".format(it) } ?: "n/a"),
                        )
                    )
                }
            }
        },

        // Section 4: Balance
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:strain_vs_recovery", ctx) }
            DomainCard(
                title = "Strain vs Recovery",
                question = "Are your sleeping vitals absorbing the physical effort of the last 3 days?",
                state = state,
                source = "Daily activity load paired with next morning nightly HRV and resting HR.",
                method = "Pairs your 3 day physical effort z score with your 3 day overnight recovery response (average of +z(lnRMSSD) and -z(RHR)), both scaled against prior 28 day baselines. Separates absorbing load, supercompensation, unabsorbed load, and non workout strain.",
                citation = "Bourdon 2017 / Meeusen 2013",
                headline = strainRec.state?.label,
                allTimeSeries = inspector,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StrainRecoveryChart(balance = strainRec)
                    StatRow(
                        items = listOf(
                            "3d strain" to (strainRec.strain3dZ?.let { "%+.2f SD".format(it) } ?: "n/a"),
                            "3d recov" to (strainRec.recovery3dZ?.let { "%+.2f SD".format(it) } ?: "n/a"),
                            "balance" to (strainRec.balanceGap?.let { "%+.2f SD".format(it) } ?: "n/a"),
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:recovery_streaks", ctx) }
            val headline = if (streaks.currentStreak > 0) {
                "${streaks.currentStreak}d streak"
            } else {
                "0d streak"
            }
            DomainCard(
                title = "Recovery Streaks",
                question = "How many mornings in a row have both HRV and resting pulse held inside your normal bounds?",
                state = state,
                source = "summary.nights[] (paired hrv_ms and rhr)",
                method = "Checks each night against your prior 28 night baseline (at least 7 prior nights). A night counts as recovered when ln(RMSSD) stays at or above your lower SWC limit (mean - 0.5 SD) and resting HR stays within your usual range (median + max(2 bpm, 1 MAD scaled SD)).",
                citation = "Plews 2013",
                headline = headline,
                allTimeSeries = inspector,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RecoveryStreaksChart(streaks = streaks)
                    StatRow(
                        items = listOf(
                            "current" to "${streaks.currentStreak}d",
                            "best" to "${streaks.longestStreak}d",
                            "14d rate" to (streaks.last14Pct?.let { "${it.roundToInt()}%" } ?: "n/a"),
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
            val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:parasympathetic_rebound", ctx) }
            val headline = rebound.medianDaysToBaseline?.let { med ->
                if (med > 3.0) "> 3d" else "${fmt(med, 1)}d"
            }
            DomainCard(
                title = "Rebound Speed",
                question = "How many nights does your HRV typically need to bounce back after a heavy active day?",
                state = state,
                source = "Daily activity load paired with follow up nightly HRV.",
                method = "Finds heavy active days (>= 1.25x your prior 14 day median load) and tracks nightly HRV over the next 3 nights (D+1, D+2, D+3) as a percentage of your pre load 14 day median HRV. Reports median days to reach >= 95% of baseline plus your latest 3 night HRV slope.",
                citation = "Stanley 2013",
                headline = headline,
                allTimeSeries = inspector,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReboundCurveChart(rebound = rebound)
                    StatRow(
                        items = listOf(
                            "med rebound" to (rebound.medianDaysToBaseline?.let { if (it > 3.0) "> 3d" else "${fmt(it, 1)}d" } ?: "n/a"),
                            "d+1 dip" to (rebound.avgDay1DipPct?.let { "%+.0f%%".format(it) } ?: "n/a"),
                            "3d slope" to (rebound.latest3dLnSlope?.let { "%+.2f/d".format(it) } ?: "n/a"),
                            "events" to "${rebound.eventCount}",
                        )
                    )
                }
            }
        },
    ) + buildExtraRecoveryCards(ctx)
}

private fun formatCompactLoad(v: Double?): String {
    if (v == null || !v.isFinite()) return "n/a"
    return when {
        v >= 10_000.0 -> "%.1fk".format(v / 1000.0)
        v >= 1_000.0 -> "%.1fk".format(v / 1000.0)
        else -> "${v.roundToInt()}"
    }
}
