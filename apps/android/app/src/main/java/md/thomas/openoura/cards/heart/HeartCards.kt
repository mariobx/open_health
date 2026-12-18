package md.thomas.openoura.cards.heart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.HourlyHrRangeChart
import md.thomas.openoura.aggregations.PoincarePlotChart
import md.thomas.openoura.aggregations.buildHourlyHrShowcase
import md.thomas.openoura.aggregations.computeCardiologyHrv
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val HEART_SECTION_RATE = "Rate"
internal const val HEART_SECTION_HRV = "HRV"
internal const val HEART_SECTION_NIGHT = "Night"
internal const val HEART_SECTION_FITNESS = "Fitness"

internal val HEART_SECTIONS = listOf(
    HEART_SECTION_RATE,
    HEART_SECTION_HRV,
    HEART_SECTION_NIGHT,
    HEART_SECTION_FITNESS,
)

private const val POINCARE_MIN_VALID_PAIRS = 20

/** Builds the complete ordered list of 14 Heart domain cards across 4 sections. */
fun buildHeartCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // Section 1: Rate (all 4 work immediately on Day 1)
    DomainCardEntry("live_hr", HEART_SECTION_RATE) { LiveHeartRateCard(ctx) },
    DomainCardEntry("hourly_hr", HEART_SECTION_RATE) { HourlyHeartRateCard(ctx) },
    DomainCardEntry("hr_spread", HEART_SECTION_RATE) { DaytimeHrSpreadCard(ctx) },
    DomainCardEntry("hr_zones", HEART_SECTION_RATE) { HeartRateZonesCard(ctx) },

    // Section 2: HRV (all 5 work immediately on Day 1 from tag 128 IBIs)
    DomainCardEntry("time_domain_hrv", HEART_SECTION_HRV) { TimeDomainHrvCard(ctx) },
    DomainCardEntry("poincare_stress", HEART_SECTION_HRV) { PoincareStressCard(ctx) },
    DomainCardEntry("lomb_scargle", HEART_SECTION_HRV) { AutonomicSpectrumCard(ctx) },
    DomainCardEntry("dfa_alpha1", HEART_SECTION_HRV) { FractalDfaCard(ctx) },
    DomainCardEntry("prsa_dc_ac", HEART_SECTION_HRV) { VagalBrakingCard(ctx) },

    // Section 3: Night (lights up automatically as sleeping nights arrive)
    DomainCardEntry("resting_hr", HEART_SECTION_NIGHT) { RestingHrCard(ctx) },
    DomainCardEntry("nocturnal_dip", HEART_SECTION_NIGHT) { NocturnalDipCard(ctx) },
    DomainCardEntry("nocturnal_curve", HEART_SECTION_NIGHT) { NocturnalCurveCard(ctx) },

    // Section 4: Fitness (inherited VO2max and vascular age enriched with reference norms)
    DomainCardEntry("vo2max_fitness", HEART_SECTION_FITNESS) { Vo2MaxFitnessCard(ctx) },
    DomainCardEntry("vascular_age", HEART_SECTION_FITNESS) { VascularAgeCard(ctx) },
) + buildExtraHeartCards(ctx)

@Composable
private fun CardFootnote(text: String) {
    Text(
        text = text,
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        color = Obs.colors.muted,
    )
}

private fun formatAgeMinutes(ageMin: Long?): String = when {
    ageMin == null -> "-"
    ageMin < 1L -> "just now"
    ageMin < 60L -> "${ageMin}m ago"
    ageMin < 24L * 60L -> "${ageMin / 60L}h ${ageMin % 60L}m ago"
    else -> "${ageMin / (24L * 60L)}d ago"
}

private fun formatSigned(value: Double?, decimals: Int = 1, suffix: String = ""): String {
    if (value == null || !value.isFinite()) return "-"
    val sign = if (value >= 0.0) "+" else "-"
    return "$sign${fmt(abs(value), decimals)}$suffix"
}

// ── 1. Live Heart Rate ───────────────────────────────────────────────────────────────────────

@Composable
private fun LiveHeartRateCard(ctx: CardContext) {
    val data = remember(ctx) { computeLiveHeartRate(ctx) }
    DomainCard(
        title = "Live Heart Rate",
        question = "What is your most recent pulse, and how many beats were logged today?",
        state = data.state,
        source = "Live pulse readings, hourly heart rate, daily vitals, and raw ring IBI packets (tag 128).",
        method = "Picks the newest clean pulse reading between 30 and 240 bpm, counts today's logged beats on your local date, and plots up to 32 recent readings.",
        headline = data.latestBpm?.let { "${it.roundToInt()} bpm" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LivePulseStripChart(data)
            StatRow(
                listOf(
                    "beats today" to "%,d".format(data.beatsToday),
                    "recent min" to (data.recentMinBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "recent max" to (data.recentMaxBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "updated" to formatAgeMinutes(data.ageMinutes),
                )
            )
            data.rangeBand?.let { band ->
                CardFootnote("Latest reading sits in the $band band (n = ${data.readingCount} readings).")
            }
        }
    }
}

// ── 2. Hourly Heart Rate (Inherited) ─────────────────────────────────────────────────────────

@Composable
private fun HourlyHeartRateCard(ctx: CardContext) {
    val showcase = remember(ctx.hourlyHrRaw) { buildHourlyHrShowcase(decodeHourlyHr(ctx.hourlyHrRaw)) }
    val state = CardState.gate("hourly HR bins", have = showcase.recentBins.size, need = 1)
    DomainCard(
        title = "Hourly Heart Rate",
        question = "How has your heart rate shifted hour by hour recently?",
        state = state,
        source = "Hourly heart rate bins built from raw ring IBI packets (tag 128) and 5 minute firmware averages.",
        method = "Groups clean pulse readings into local clock hours, showing min to max range, 5th to 95th percentile boxes, and hourly medians across up to 24 recent hours.",
        headline = showcase.overallMedian?.let { "${it.roundToInt()} bpm" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HourlyHrRangeChart(bins = showcase.recentBins)
            StatRow(
                listOf(
                    "min" to (showcase.overallMin?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "median" to (showcase.overallMedian?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "max" to (showcase.overallMax?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "beats" to "%,d".format(showcase.totalBeats),
                )
            )
        }
    }
}

// ── 3. Daytime HR Spread ─────────────────────────────────────────────────────────────────────

@Composable
private fun DaytimeHrSpreadCard(ctx: CardContext) {
    val data = remember(ctx) { computeHrDistribution(ctx) }
    DomainCard(
        title = "Daytime HR Spread",
        question = "What heart rates do you spend the most time at?",
        state = data.state,
        source = "Clean pulse samples from raw ring IBI packets (tag 128), falling back to synced heart rate samples and hourly bins.",
        method = "Keeps readings between 30 and 240 bpm, groups them into 5 bpm buckets, and computes your 10th, 25th, 50th (median), 75th, and 90th percentiles plus the middle 50% spread (IQR).",
        headline = data.medianBpm?.let { "${it.roundToInt()} bpm" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HrDistributionHistogramChart(data)
            StatRow(
                listOf(
                    "p10" to (data.p10Bpm?.let { "${it.roundToInt()}" } ?: "-"),
                    "median" to (data.medianBpm?.let { "${it.roundToInt()}" } ?: "-"),
                    "p90" to (data.p90Bpm?.let { "${it.roundToInt()}" } ?: "-"),
                    "iqr" to (data.iqrBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                )
            )
            data.modeBin?.let { m ->
                CardFootnote("Most frequent band: ${m.startBpm} to ${m.endBpm} bpm (${fmt(m.sharePct, 0)}%, n = ${data.sampleCount}).")
            }
        }
    }
}

// ── 4. Heart Rate Zones ──────────────────────────────────────────────────────────────────────

@Composable
private fun HeartRateZonesCard(ctx: CardContext) {
    val data = remember(ctx) { computeHrZones(ctx) }
    val citation = if (data.method == HrZoneMethod.KARVONEN_HRR) {
        "Tanaka 2001 · Karvonen 1957"
    } else {
        "Tanaka 2001"
    }
    DomainCard(
        title = "Heart Rate Zones",
        question = "How do your heartbeats split across heart rate intensity zones?",
        state = data.state,
        source = "Raw ring pulse readings (tag 128), your profile age, and nightly resting heart rate.",
        method = "Estimates maximum heart rate as 208 minus 0.7 times age (Tanaka 2001). When resting HR is available, zone cutoffs use Karvonen Heart Rate Reserve (RHR plus 50%, 60%, 70%, 80%, and 90% of HRmax minus RHR); otherwise cutoffs use those percentages of HRmax.",
        citation = citation,
        headline = "${fmt(data.activeZoneSharePct, 0)}% Z1+",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HrZonesChart(data)
            StatRow(
                listOf(
                    "est hrmax" to "${data.estimatedHrMax.roundToInt()} bpm",
                    "method" to data.method.label,
                    "z2+ share" to "${fmt(data.aerobicPlusSharePct, 0)}%",
                    "peak" to (data.peakBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                )
            )
            val ageNote = if (data.usedDefaultAge) "default age 30" else "age ${data.ageYears.roundToInt()}"
            val rhrNote = data.restingHrUsed?.let { ", RHR ${it.roundToInt()} bpm" } ?: ""
            CardFootnote("Zones calibrated for $ageNote$rhrNote (n = ${data.sampleCount} samples).")
        }
    }
}

// ── 5. Time-Domain HRV & Triangular Index ────────────────────────────────────────────────────

@Composable
private fun TimeDomainHrvCard(ctx: CardContext) {
    val data = remember(ctx) { computeTimeDomainHrv(ctx) }
    DomainCard(
        title = "IBI Spread & HTI",
        question = "How much does the time between heartbeats vary?",
        state = data.state,
        source = "Raw beat to beat intervals (ibi_ms) from clean ring IBI packets (tag 128).",
        method = "Keeps beat intervals between 300 and 2000 ms, drops sudden jumps over 20%, and bins normal intervals into 7.8125 ms Task Force buckets to compute HRV Triangular Index (HTI) and TINN base width alongside SDNN, RMSSD, pNN50, and CVNN.",
        citation = "Task Force 1996",
        headline = data.triangularIndex?.let { "HTI ${fmt(it, 1)}" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IbiTriangularHistogramChart(data)
            StatRow(
                listOf(
                    "sdnn" to (data.sdnnMs?.let { "${fmt(it, 1)} ms" } ?: "-"),
                    "rmssd" to (data.rmssdMs?.let { "${fmt(it, 1)} ms" } ?: "-"),
                    "pnn50" to (data.pnn50Pct?.let { "${fmt(it, 1)}%" } ?: "-"),
                    "tinn" to (data.tinnMs?.let { "${it.roundToInt()} ms" } ?: "-"),
                )
            )
            CardFootnote(
                "Mean NN ${fmt(data.meanNnMs, 0)} ms · CVNN ${data.cvnnPct?.let { "${fmt(it, 1)}%" } ?: "-"} · n = ${data.beatCount} beats (${data.validPairCount} pairs)."
            )
        }
    }
}

// ── 6. Poincare & Stress Index (Inherited) ───────────────────────────────────────────────────

@Composable
private fun PoincareStressCard(ctx: CardContext) {
    val cardiology = remember(ctx.telemetry.ibiMs) { computeCardiologyHrv(ctx.telemetry.ibiMs) }
    val state = CardState.gate("valid beat pairs", have = cardiology.validPairCount, need = POINCARE_MIN_VALID_PAIRS)
    val headline = cardiology.baevskyStressIndex?.let { "SI ${fmt(it, 0)}" }
        ?: cardiology.sd1Ms?.let { "SD1 ${fmt(it, 1)} ms" }

    DomainCard(
        title = "Poincare & Stress",
        question = "How tightly do back to back heartbeats cluster, and what is your Baevsky stress index?",
        state = state,
        source = "Raw ring beat intervals (tags 128 and 96).",
        method = "Plots each beat interval against the next beat (IBI[n] vs IBI[n+1]) after filtering out invalid beats and jumps over 30%. Fits short term vagal spread (SD1) and longer term spread (SD2), and computes the Baevsky Stress Index over 50 ms buckets.",
        citation = "Task Force 1996 · Baevsky 2009",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PoincarePlotChart(cardiology = cardiology)
            val zoneText = cardiology.stressZone ?: "unclassified"
            val ratioText = cardiology.sd2OverSd1?.let { fmt(it, 2) } ?: "-"
            CardFootnote(
                "SD2/SD1 ratio $ratioText · strain band: $zoneText · n = ${cardiology.beatCount} beats (${cardiology.validPairCount} pairs)."
            )
        }
    }
}

// ── 7. Autonomic Spectrum (Lomb-Scargle LF/HF) ───────────────────────────────────────────────

@Composable
private fun AutonomicSpectrumCard(ctx: CardContext) {
    val data = remember(ctx) { computeLombScargleHrv(ctx) }
    DomainCard(
        title = "Autonomic Spectrum",
        question = "How does your heartbeat rhythm split between slow (LF) and fast (HF) waves?",
        state = data.state,
        source = "Timestamped beat intervals from raw ring IBI packets (tag 128).",
        method = "Detrends your latest cluster of beats (up to 600 beats over at least 45 s) and runs a Lomb-Scargle periodogram directly on the uneven beat times from 0.04 to 0.40 Hz. Compares slow LF power (0.04 to 0.15 Hz) with fast breathing linked HF power (0.15 to 0.40 Hz) to report LF/HF, LFnu, and HFnu.",
        citation = "Lomb 1976 · Task Force 1996",
        headline = data.lfHfRatio?.let { "LF/HF ${fmt(it, 2)}" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LombScargleSpectrumChart(data)
            StatRow(
                listOf(
                    "lf nu" to (data.lfNuPct?.let { "${fmt(it, 0)}%" } ?: "-"),
                    "hf nu" to (data.hfNuPct?.let { "${fmt(it, 0)}%" } ?: "-"),
                    "lf power" to (data.lfPowerMs2?.let { "${it.roundToInt()} ms2" } ?: "-"),
                    "hf power" to (data.hfPowerMs2?.let { "${it.roundToInt()} ms2" } ?: "-"),
                )
            )
            val balance = data.balanceLabel ?: "flat spectrum"
            CardFootnote("Spectral tilt: $balance · span ${fmt(data.spanSeconds, 0)} s (n = ${data.beatCount} beats).")
        }
    }
}

// ── 8. Fractal DFA Alpha1 ────────────────────────────────────────────────────────────────────

@Composable
private fun FractalDfaCard(ctx: CardContext) {
    val data = remember(ctx) { computeDfaAlpha1(ctx) }
    DomainCard(
        title = "Fractal DFA Alpha1",
        question = "Is your heartbeat rhythm organized or noisy under load?",
        state = data.state,
        source = "Clean contiguous beat bursts (at least 16 beats each) from raw ring IBI packets (tag 128).",
        method = "Measures how heartbeat fluctuations scale across windows of 4 to 16 beats using Detrended Fluctuation Analysis (DFA alpha1) on clean contiguous bursts. Values near 1.0 reflect healthy autonomic complexity, values near 0.75 align with the aerobic threshold, and values near 0.50 look like random noise.",
        citation = "Peng 1995 · Gronwald 2020",
        headline = data.alpha1?.let { "a1 ${fmt(it, 2)}" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DfaAlpha1Chart(data)
            StatRow(
                listOf(
                    "alpha1" to fmt(data.alpha1, 2),
                    "log fit r2" to fmt(data.rSquared, 2),
                    "bursts" to "${data.runCount}",
                    "beats" to "${data.pooledBeats}",
                )
            )
            data.regime?.let { regime ->
                CardFootnote("Scaling regime: $regime (box sizes n = 4 to 16 beats).")
            }
        }
    }
}

// ── 9. Vagal Braking (PRSA DC & AC) ──────────────────────────────────────────────────────────

@Composable
private fun VagalBrakingCard(ctx: CardContext) {
    val data = remember(ctx) { computePrsaCapacity(ctx) }
    DomainCard(
        title = "Vagal Braking (PRSA)",
        question = "How strongly does your heart slow down vs speed up from beat to beat?",
        state = data.state,
        source = "Contiguous beat sequences (4+ beats) from raw ring IBI packets (tag 128).",
        method = "Uses Phase Rectified Signal Averaging (Bauer 2006) to separate heartbeats that slow down (RR[i] > RR[i-1]) from beats that speed up (RR[i] < RR[i-1]), skipping windows with beat jumps over 20%. Reports deceleration capacity (DC) and acceleration capacity (AC) in ms as (X(0) + X(1) - X(-1) - X(-2)) / 4.",
        citation = "Bauer 2006",
        headline = data.decelerationCapacityMs?.let { "DC ${fmt(it, 1)} ms" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrsaWaveformChart(data)
            StatRow(
                listOf(
                    "decel dc" to (data.decelerationCapacityMs?.let { "+${fmt(it, 1)} ms" } ?: "-"),
                    "accel ac" to (data.accelerationCapacityMs?.let { "${fmt(it, 1)} ms" } ?: "-"),
                    "dc/|ac|" to fmt(data.dcAcRatio, 2),
                    "anchors" to "${data.decelerationAnchorCount}/${data.accelerationAnchorCount}",
                )
            )
            data.vagalBand?.let { band ->
                CardFootnote("Autonomic braking strength: $band (n = ${data.beatCount} contiguous beats).")
            }
        }
    }
}

// ── 10. Resting Heart Rate ───────────────────────────────────────────────────────────────────

@Composable
private fun RestingHrCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeRestingHrHistory(ctx.summary) }
    DomainCard(
        title = "Resting Heart Rate",
        question = "What is your nightly lowest heart rate, and how does it compare with adult norms?",
        state = data.state,
        source = "Primary nightly lowest HR paired with your profile age and sex.",
        method = "Tracks one lowest sleeping heart rate per wake date, calculates your median, range, and 30 day trend (with 7+ nights), and compares your median with Ostchega (2011) NHANES adult resting pulse percentiles. Sleeping lows are usually 5 to 8 bpm lower than seated daytime readings.",
        citation = "Ostchega 2011",
        headline = data.latestRhrBpm?.let { "${it.roundToInt()} bpm" },
        allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.forTrend(ctx.summary, TrendMetric.RESTING_HR) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RestingHrHistoryChart(data)
            StatRow(
                listOf(
                    "median" to (data.medianRhrBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "range" to if (data.minRhrBpm != null && data.maxRhrBpm != null) {
                        "${data.minRhrBpm.roundToInt()} to ${data.maxRhrBpm.roundToInt()}"
                    } else "-",
                    "nhanes pct" to (data.nhanesPercentile?.let { "p${it.roundToInt()}" } ?: "-"),
                    "30d drift" to (data.slopeBpmPer30d?.let { formatSigned(it, 1) } ?: "-"),
                )
            )
            CardFootnote(
                "Lower NHANES percentile reflects a slower resting pulse (n = ${data.nightCount} nights)."
            )
        }
    }
}

// ── 11. Nocturnal HR Dip ─────────────────────────────────────────────────────────────────────

@Composable
private fun NocturnalDipCard(ctx: CardContext) {
    val data = remember(ctx) { computeNocturnalHrDip(ctx) }
    DomainCard(
        title = "Nocturnal HR Dip",
        question = "How much does your heart rate drop during sleep compared with daytime?",
        state = data.state,
        source = "Sleeping heart rate paired with daytime 08:00 to 21:59 hourly heart rate bins.",
        method = "Calculates overnight heart rate drop as (daytime HR minus sleeping HR) divided by daytime HR times 100. Following O'Brien (1988) and Ben-Dov (2007), a drop of 10% or more is typical dipping and below 10% is blunted dipping.",
        citation = "O'Brien 1988 · Ben-Dov 2007",
        headline = data.meanDipPct?.let { "${fmt(it, 1)}%" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NocturnalDipChart(data)
            StatRow(
                listOf(
                    "daytime" to (data.meanDaytimeBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "sleeping" to (data.meanSleepingBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "drop" to (data.meanDropBpm?.let { "${fmt(it, 1)} bpm" } ?: "-"),
                    "pattern" to (data.dipPattern ?: "-"),
                )
            )
            val pairingNote = if (data.isDateMatched) {
                "Date matched day and night pairs (n = ${data.pairCount})."
            } else {
                "Overall daytime vs sleep estimate until same day bins overlap."
            }
            CardFootnote(pairingNote)
        }
    }
}

// ── 12. Nocturnal HR Curve ───────────────────────────────────────────────────────────────────

@Composable
private fun NocturnalCurveCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeNocturnalHrCurve(ctx.summary) }
    DomainCard(
        title = "Nocturnal HR Curve",
        question = "When during the night does your heart rate hit its lowest point?",
        state = data.state,
        source = "Overnight heart rate traces and sleep start and wake times.",
        method = "Maps each night with 6 or more heart rate readings onto a 0% to 100% sleep progress scale, finds the lowest heart rate and its clock time, compares first half vs second half averages, and labels the curve shape (hammock, downward slope, early drop, or flat).",
        citation = "Trinder 2001 · Boudreau 2013",
        headline = data.nadirProgressPct?.let { "${it.roundToInt()}% in" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NocturnalHrCurveChart(data)
            val halfDelta = if (data.firstHalfMeanBpm != null && data.secondHalfMeanBpm != null) {
                data.secondHalfMeanBpm - data.firstHalfMeanBpm
            } else null
            StatRow(
                listOf(
                    "nadir time" to (data.nadirClockLabel ?: "-"),
                    "lowest hr" to (data.nadirBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "2nd vs 1st" to (halfDelta?.let { formatSigned(it, 1) } ?: "-"),
                    "shape" to (data.shape ?: "-"),
                )
            )
            val multiNote = if (data.nightCount >= 3 && data.medianNadirProgressPct != null) {
                "Median nadir at ${data.medianNadirProgressPct.roundToInt()}% across ${data.nightCount} nights."
            } else {
                "Showing latest night (${data.latestDate ?: "-"}). IQR band appears at 3+ nights."
            }
            CardFootnote(multiNote)
        }
    }
}

// ── 13. VO2max Fitness (Inherited + FRIEND Registry Norms) ───────────────────────────────────

@Composable
private fun Vo2MaxFitnessCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeVo2MaxFitness(ctx.summary) }
    DomainCard(
        title = "VO2max Fitness",
        question = "Where does your estimated aerobic fitness sit for your age and sex?",
        state = data.state,
        source = "Estimated VO2max (Jackson non exercise model) with your profile age and sex.",
        method = "Compares your VO2max (mL/kg/min) with age and sex treadmill percentiles from the FRIEND registry (Kaminsky 2015) and converts peak aerobic fitness into METs (VO2max divided by 3.5).",
        citation = "Kaminsky 2015",
        headline = data.vo2Max?.let { "${fmt(it, 1)} ml/kg" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Vo2MaxNormChart(data)
            StatRow(
                listOf(
                    "percentile" to (data.percentile?.let { "p${it.roundToInt()}" } ?: "-"),
                    "tier" to (data.tier ?: "-"),
                    "age median" to fmt(data.bracket.p50, 1),
                    "max mets" to fmt(data.maxMets, 1),
                )
            )
            val ageNote = if (data.usedDefaultAge) "default age 30" else "age ${data.ageYears.roundToInt()}"
            CardFootnote("FRIEND ${data.bracket.sexLabel} ${data.bracket.decadeLabel} norms ($ageNote). Non exercise estimate from profile and heart rate.")
        }
    }
}

// ── 14. Vascular Age & PWV (Inherited + EHJ Arterial Stiffness Norms) ────────────────────────

@Composable
private fun VascularAgeCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeVascularAgeSummary(ctx.summary) }
    val headline = data.vascularAgeYears?.let { "${fmt(it, 1)} yr" }
        ?: data.pwvMs?.let { "${fmt(it, 1)} m/s" }
    val gapText = data.ageGapYears?.let { g ->
        when {
            abs(g) < 0.05 -> "matches age"
            g < 0.0 -> "${fmt(abs(g), 1)} yr younger"
            else -> "${fmt(g, 1)} yr older"
        }
    } ?: "-"

    DomainCard(
        title = "Vascular Age",
        question = "How does your estimated artery stiffness compare with norms for your age?",
        state = data.state,
        source = "Estimated vascular age, pulse wave velocity (PWV), and your profile age.",
        method = "Compares your estimated vascular age with your actual age and plots pulse wave velocity (m/s) against the Reference Values for Arterial Stiffness Collaboration (2010) normal median and 10th to 90th percentile curve.",
        citation = "Arterial Stiffness Collab 2010",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VascularPwvChart(data)
            StatRow(
                listOf(
                    "vs age" to gapText,
                    "pwv" to (data.pwvMs?.let { "${fmt(it, 1)} m/s" } ?: "-"),
                    "age median" to (data.ageNorm?.let { "${fmt(it.medianMs, 1)} m/s" } ?: "-"),
                    "segments" to (data.segments?.toString() ?: "-"),
                )
            )
            data.pwvStanding?.let { standing ->
                CardFootnote("PWV standing for age ${data.ageNorm?.ageLabel ?: ""}: $standing.")
            }
        }
    }
}
