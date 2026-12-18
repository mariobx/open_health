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
)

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
        question = "What is your most recent pulse and how many beats were logged today?",
        state = data.state,
        source = "livePulse (latestBpm, beatsToday), hourlyHrRaw, summary.vitals.hr, and tag 128 green_ibi_quality_event.",
        method = "Selects the newest quality-gated pulse between 30 and 240 bpm, counts today's logged beats on the local calendar date, and plots up to 32 recent readings.",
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
        source = "hourlyHrRaw built from tag 128 green_ibi_quality_event beats and firmware hrv_event 5-minute averages.",
        method = "Groups quality-gated pulse estimates into local clock hours, showing min to max whiskers, 5th to 95th percentile range boxes, and hourly medians across up to 24 recent hours.",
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
        source = "Quality-gated tag 128 green_ibi_quality_event hr_bpm samples, falling back to telemetry.hrBpmSamples and hourlyHrRaw.",
        method = "Filters finite readings in 30 to 240 bpm, bins them into 5 bpm histogram buckets, and computes exact type-7 empirical quantiles (P10, P25, median, P75, P90) and interquartile range.",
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
                CardFootnote("Most frequent band: ${m.startBpm}-${m.endBpm} bpm (${fmt(m.sharePct, 0)}%, n = ${data.sampleCount}).")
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
        question = "How do your heartbeats split across physiological heart rate zones?",
        state = data.state,
        source = "Tag 128 hr_bpm readings (or telemetry.hrBpmSamples), profile.age, and resting heart rate from summary.vitals.rhr or summary.nights.",
        method = "Estimates maximum heart rate as 208 minus 0.7 times age (Tanaka 2001). When resting HR is available, boundaries use Karvonen Heart Rate Reserve (RHR plus 50%, 60%, 70%, 80%, and 90% of HRmax minus RHR); otherwise thresholds use the same percentages of HRmax.",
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
        question = "How wide is the time-domain distribution of your beat-to-beat intervals?",
        state = data.state,
        source = "Raw beat intervals (ibi_ms) from tag 128 green_ibi_quality_event (quality == 1) or telemetry.ibiMs.",
        method = "Filters intervals to 300 to 2000 ms, rejects beat-to-beat jumps over 20% within contiguous bursts, bins NN intervals into 7.8125 ms (1/128 s) Task Force buckets for HRV Triangular Index (total NN divided by peak bin count) and least-squares TINN base width, alongside SDNN, RMSSD, pNN50, and CVNN.",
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
        question = "How do consecutive beats cluster and what is your Baevsky stress index?",
        state = state,
        source = "telemetry.ibiMs extracted from raw ring IBI packets (tags 128 and 96).",
        method = "Plots adjacent normal beat pairs IBI[n] against IBI[n+1] after filtering non-physiological beats and jumps over 30%. Fits short-term vagal dispersion (SD1) and long-term dispersion (SD2), and computes Baevsky Stress Index over 50 ms bins: AMo% divided by (2 times mode in seconds times range in seconds).",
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
        question = "How is your beat-to-beat variability split between LF and HF bands?",
        state = data.state,
        source = "Timestamped beat intervals from tag 128 green_ibi_quality_event (or cumulative telemetry.ibiMs).",
        method = "Linearly detrends the most recent beat cluster (up to 600 beats, span at least 45 s) and evaluates the Lomb-Scargle least-squares periodogram directly on uneven beat timestamps from 0.04 to 0.40 Hz. Integrates LF power (0.04 to 0.15 Hz) and HF power (0.15 to 0.40 Hz) to derive LF/HF ratio and normalized units (LFnu, HFnu).",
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
        question = "Does your short-term heartbeat rhythm show fractal correlation or random noise?",
        state = data.state,
        source = "Contiguous ectopic-clean beat bursts (at least 16 beats each) from tag 128 green_ibi_quality_event or telemetry.ibiMs.",
        method = "Integrates mean-centered NN intervals within each contiguous burst, linearly detrends forward and backward non-overlapping boxes of size n = 4 to 16 beats, pools RMS fluctuations F(n), and fits the log-log slope alpha1. Values near 1.0 indicate fractal autonomic complexity; values near 0.75 align with the aerobic threshold and 0.50 with uncorrelated noise.",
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
        question = "How strongly does your heart slow down versus speed up from beat to beat?",
        state = data.state,
        source = "Contiguous beat sequences (4+ beats) from tag 128 green_ibi_quality_event or telemetry.ibiMs.",
        method = "Applies Phase-Rectified Signal Averaging (Bauer 2006) across deceleration anchors (RR[i] > RR[i-1]) and acceleration anchors (RR[i] < RR[i-1]), excluding stencils with beat jumps above 20%. Computes DC and AC as (X(0) + X(1) - X(-1) - X(-2)) / 4 in milliseconds.",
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
        question = "What is your nightly lowest heart rate and how does it compare with adult norms?",
        state = data.state,
        source = "Primary nightly lowest HR (summary.nights.rhr) paired with profile.age and profile.sex.",
        method = "Tracks one primary sleep minimum HR per wake date, computes median, range, and 30-day linear trend slope (with 7+ nights), and interpolates your median level against Ostchega (2011) NHANES seated adult resting pulse percentiles. Note that sleeping nadir is typically 5 to 8 bpm lower than seated daytime pulse.",
        citation = "Ostchega 2011",
        headline = data.latestRhrBpm?.let { "${it.roundToInt()} bpm" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RestingHrHistoryChart(data)
            StatRow(
                listOf(
                    "median" to (data.medianRhrBpm?.let { "${it.roundToInt()} bpm" } ?: "-"),
                    "range" to if (data.minRhrBpm != null && data.maxRhrBpm != null) {
                        "${data.minRhrBpm.roundToInt()}-${data.maxRhrBpm.roundToInt()}"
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
        question = "How much does your heart rate drop during sleep compared to daytime?",
        state = data.state,
        source = "Sleeping HR from summary.nights (series.hr mean or rhr) paired with daytime 08:00 to 21:59 hourlyHrRaw bins (or telemetry.hrBpmSamples).",
        method = "Computes cardiac dipping percentage as (daytime HR minus sleeping HR) divided by daytime HR times 100. Following O'Brien (1988) and Ben-Dov (2007), a nocturnal drop of 10% or more is classified as typical dipping and below 10% as blunted dipping.",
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
                "Date-matched day and night pairs (n = ${data.pairCount})."
            } else {
                "Aggregate daytime vs sleep estimate until same-day bins overlap."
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
        question = "When during the night does your heart rate reach its lowest point?",
        state = data.state,
        source = "Per-night heart rate traces (summary.nights.series.hr) and bedtime/wake clock bounds.",
        method = "Resamples each qualifying night (6+ HR points) onto a 0% to 100% sleep progress grid, locates the lowest heart rate nadir and its estimated wall-clock time, compares first-half versus second-half mean HR, and classifies the shape (hammock, downward slope, early drop, or flat).",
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
        question = "Where does your estimated aerobic capacity sit for your age and sex?",
        state = data.state,
        source = "summary.fitness.vo2max (Jackson non-exercise estimate) with summary.profile.age and sex.",
        method = "Interpolates your VO2max (mL/kg/min) across the age-decade and sex-specific treadmill percentile tables from the FRIEND registry (Kaminsky 2015) and converts peak aerobic capacity into METs (VO2max divided by 3.5).",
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
            CardFootnote("FRIEND ${data.bracket.sexLabel} ${data.bracket.decadeLabel} norms ($ageNote). Non-exercise anthropometric estimate.")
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
        question = "How does your arterial stiffness compare with healthy norms for your age?",
        state = data.state,
        source = "summary.cardio (vascularAge, chronologicalAge, pwvMs, segments) and summary.profile.age.",
        method = "Displays model-estimated vascular age versus chronological age and plots pulse wave velocity (m/s) against the Reference Values for Arterial Stiffness Collaboration (2010) normal-population median and 10th to 90th percentile age curve.",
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
