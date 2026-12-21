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
import md.thomas.openoura.cards.core.WidgetMetadataBatchA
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

// 1. Live Heart Rate

@Composable
private fun LiveHeartRateCard(ctx: CardContext) {
    val data = remember(ctx) { computeLiveHeartRate(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:live_hr", ctx) }
    DomainCard(
        title = "Live Heart Rate",
        question = "What is your newest pulse reading, and how many heartbeats were logged today?",
        state = data.state,
        source = "Live pulse readings, hourly heart rate, daily vitals, and raw ring beat packets (tag 128).",
        method = "Picks the newest clean pulse reading between 30 and 240 bpm, counts beats logged on today's local date, and plots up to 32 recent readings with their average.",
        headline = data.latestBpm?.let { "${it.roundToInt()} bpm" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LivePulseStripChart(data)
            StatRow(
                listOf(
                    "beats today" to "%,d".format(data.beatsToday),
                    "recent min" to (data.recentMinBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "recent max" to (data.recentMaxBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "updated" to formatAgeMinutes(data.ageMinutes),
                )
            )
            data.rangeBand?.let { band ->
                CardFootnote("Latest reading sits in the $band band (n = ${data.readingCount} readings).")
            }
        }
    }
}

// 2. Hourly Heart Rate

@Composable
private fun HourlyHeartRateCard(ctx: CardContext) {
    val showcase = remember(ctx.hourlyHrRaw) { buildHourlyHrShowcase(decodeHourlyHr(ctx.hourlyHrRaw)) }
    val state = CardState.gate("hourly HR bins", have = showcase.recentBins.size, need = 1)
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:hourly_hr", ctx) }
    DomainCard(
        title = "Hourly Heart Rate",
        question = "How did your heart rate rise and fall across each hour of the last day?",
        state = state,
        source = "Hourly heart rate bins built from raw ring beat packets (tag 128) and 5 minute firmware averages.",
        method = "Groups clean pulse readings into local clock hours, showing the full min to max range, 5th to 95th percentile spread, and hourly medians across up to 24 recent hours.",
        headline = showcase.overallMedian?.let { "${it.roundToInt()} bpm" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HourlyHrRangeChart(bins = showcase.recentBins)
            StatRow(
                listOf(
                    "min" to (showcase.overallMin?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "avg med" to (showcase.overallMedian?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "max" to (showcase.overallMax?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "beats" to "%,d".format(showcase.totalBeats),
                )
            )
        }
    }
}

// 3. Daytime HR Spread

@Composable
private fun DaytimeHrSpreadCard(ctx: CardContext) {
    val data = remember(ctx) { computeHrDistribution(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:hr_spread", ctx) }
    DomainCard(
        title = "Daytime HR Spread",
        question = "Which pulse speeds do you spend most of your day in?",
        state = data.state,
        source = "Clean pulse samples from raw ring beat packets (tag 128), falling back to synced heart rate samples and hourly bins.",
        method = "Keeps readings between 30 and 240 bpm, groups them into 5 bpm buckets, and computes your 10th, 25th, 50th (median), 75th, and 90th percentiles plus the middle 50% spread (IQR).",
        headline = data.medianBpm?.let { "${it.roundToInt()} bpm" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HrDistributionHistogramChart(data)
            StatRow(
                listOf(
                    "p10" to (data.p10Bpm?.let { "${it.roundToInt()}" } ?: "n/a"),
                    "median" to (data.medianBpm?.let { "${it.roundToInt()}" } ?: "n/a"),
                    "avg" to (data.meanBpm?.let { "${it.roundToInt()}" } ?: "n/a"),
                    "p90" to (data.p90Bpm?.let { "${it.roundToInt()}" } ?: "n/a"),
                )
            )
            data.modeBin?.let { m ->
                CardFootnote("Most frequent band: ${m.startBpm} to ${m.endBpm} bpm (${fmt(m.sharePct, 0)}%, n = ${data.sampleCount}).")
            }
        }
    }
}

// 4. Heart Rate Zones

@Composable
private fun HeartRateZonesCard(ctx: CardContext) {
    val data = remember(ctx) { computeHrZones(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:hr_zones", ctx) }
    val citation = if (data.method == HrZoneMethod.KARVONEN_HRR) {
        "Tanaka 2001 · Karvonen 1957"
    } else {
        "Tanaka 2001"
    }
    DomainCard(
        title = "Heart Rate Zones",
        question = "How do your logged heartbeats divide between easy rest and harder effort zones?",
        state = data.state,
        source = "Raw ring pulse readings (tag 128), your profile age, and nightly resting heart rate.",
        method = "Estimates maximum heart rate as 208 minus 0.7 times age (Tanaka 2001). When resting HR is available, zone cutoffs use Karvonen Heart Rate Reserve (RHR plus 50%, 60%, 70%, 80%, and 90% of HRmax minus RHR); otherwise cutoffs use those percentages of HRmax.",
        citation = citation,
        headline = "${fmt(data.activeZoneSharePct, 0)}% Z1+",
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HrZonesChart(data)
            StatRow(
                listOf(
                    "est hrmax" to "${data.estimatedHrMax.roundToInt()} bpm",
                    "method" to data.method.label,
                    "z2+ share" to "${fmt(data.aerobicPlusSharePct, 0)}%",
                    "peak" to (data.peakBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                )
            )
            val ageNote = if (data.usedDefaultAge) "default age 30" else "age ${data.ageYears.roundToInt()}"
            val rhrNote = data.restingHrUsed?.let { ", RHR ${it.roundToInt()} bpm" } ?: ""
            CardFootnote("Age formula HRmax for $ageNote$rhrNote (n = ${data.sampleCount} samples).")
        }
    }
}

// 5. Time-Domain HRV & Triangular Index

@Composable
private fun TimeDomainHrvCard(ctx: CardContext) {
    val data = remember(ctx) { computeTimeDomainHrv(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:time_domain_hrv", ctx) }
    DomainCard(
        title = "IBI Spread & HTI",
        question = "How much does the gap in milliseconds between heartbeats naturally flex?",
        state = data.state,
        source = "Raw beat to beat intervals (ibi_ms) from clean ring beat packets (tag 128).",
        method = "Keeps beat intervals between 300 and 2000 ms, drops sudden jumps over 20%, and bins normal intervals into 7.8125 ms Task Force buckets to compute HRV Triangular Index (HTI) and TINN base width alongside SDNN, RMSSD, pNN50, and CVNN.",
        citation = "Task Force 1996",
        headline = data.triangularIndex?.let { "HTI ${fmt(it, 1)}" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IbiTriangularHistogramChart(data)
            StatRow(
                listOf(
                    "sdnn" to (data.sdnnMs?.let { "${fmt(it, 1)} ms" } ?: "n/a"),
                    "rmssd" to (data.rmssdMs?.let { "${fmt(it, 1)} ms" } ?: "n/a"),
                    "pnn50" to (data.pnn50Pct?.let { "${fmt(it, 1)}%" } ?: "n/a"),
                    "tinn" to (data.tinnMs?.let { "${it.roundToInt()} ms" } ?: "n/a"),
                )
            )
            CardFootnote(
                "Avg gap ${fmt(data.meanNnMs, 0)} ms · CVNN ${data.cvnnPct?.let { "${fmt(it, 1)}%" } ?: "n/a"} · n = ${data.beatCount} beats (${data.validPairCount} pairs)."
            )
        }
    }
}

// 6. Poincare & Stress Index

@Composable
private fun PoincareStressCard(ctx: CardContext) {
    val cardiology = remember(ctx.telemetry.ibiMs) { computeCardiologyHrv(ctx.telemetry.ibiMs) }
    val state = CardState.gate("valid beat pairs", have = cardiology.validPairCount, need = POINCARE_MIN_VALID_PAIRS)
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:poincare_stress", ctx) }
    val headline = cardiology.baevskyStressIndex?.let { "SI ${fmt(it, 0)}" }
        ?: cardiology.sd1Ms?.let { "SD1 ${fmt(it, 1)} ms" }

    DomainCard(
        title = "Poincare & Stress",
        question = "Do back to back heartbeats open into a relaxed cloud or squeeze tight under tension?",
        state = state,
        source = "Raw ring beat intervals (tags 128 and 96).",
        method = "Plots each beat interval against the next beat (IBI[n] vs IBI[n+1]) after filtering out invalid beats and jumps over 30%. Fits short term beat to beat width (SD1) and longer wave length (SD2), and computes the Baevsky Stress Index over 50 ms buckets.",
        citation = "Task Force 1996 · Baevsky 2009",
        headline = headline,
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PoincarePlotChart(cardiology = cardiology)
            val zoneText = cardiology.stressZone ?: "unclassified"
            val ratioText = cardiology.sd2OverSd1?.let { fmt(it, 2) } ?: "n/a"
            CardFootnote(
                "SD2/SD1 ratio $ratioText · tension band: $zoneText · n = ${cardiology.beatCount} beats (${cardiology.validPairCount} pairs)."
            )
        }
    }
}

// 7. Autonomic Spectrum (Lomb-Scargle LF/HF)

@Composable
private fun AutonomicSpectrumCard(ctx: CardContext) {
    val data = remember(ctx) { computeLombScargleHrv(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:lomb_scargle", ctx) }
    DomainCard(
        title = "Autonomic Spectrum",
        question = "How does your heartbeat rhythm split between fast breathing waves and slower pressure waves?",
        state = data.state,
        source = "Timestamped beat intervals from raw ring beat packets (tag 128).",
        method = "Detrends your latest cluster of beats (up to 600 beats over at least 45 s) and runs a Lomb-Scargle periodogram directly on the uneven beat times from 0.04 to 0.40 Hz. Compares slow pressure wave LF power (0.04 to 0.15 Hz) with fast breathing linked HF power (0.15 to 0.40 Hz) to report LF/HF, LFnu, and HFnu.",
        citation = "Lomb 1976 · Task Force 1996",
        headline = data.lfHfRatio?.let { "LF/HF ${fmt(it, 2)}" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LombScargleSpectrumChart(data)
            StatRow(
                listOf(
                    "lf share" to (data.lfNuPct?.let { "${fmt(it, 0)}%" } ?: "n/a"),
                    "hf share" to (data.hfNuPct?.let { "${fmt(it, 0)}%" } ?: "n/a"),
                    "lf power" to (data.lfPowerMs2?.let { "${it.roundToInt()} ms2" } ?: "n/a"),
                    "hf power" to (data.hfPowerMs2?.let { "${it.roundToInt()} ms2" } ?: "n/a"),
                )
            )
            val balance = data.balanceLabel ?: "flat spectrum"
            CardFootnote("Wave balance: $balance · span ${fmt(data.spanSeconds, 0)} s (n = ${data.beatCount} beats).")
        }
    }
}

// 8. Fractal DFA Alpha1

@Composable
private fun FractalDfaCard(ctx: CardContext) {
    val data = remember(ctx) { computeDfaAlpha1(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:dfa_alpha1", ctx) }
    DomainCard(
        title = "Fractal DFA Alpha1",
        question = "Does your beat to beat pattern look smoothly coordinated or flattened by heavy effort?",
        state = data.state,
        source = "Clean contiguous beat bursts (at least 16 beats each) from raw ring beat packets (tag 128).",
        method = "Measures how heartbeat fluctuations scale across windows of 4 to 16 beats using Detrended Fluctuation Analysis (DFA alpha1) on clean contiguous bursts. Values near 1.0 reflect relaxed coordination, values near 0.75 align with the aerobic workout threshold, and values near 0.50 look like random noise under heavy strain.",
        citation = "Peng 1995 · Gronwald 2020",
        headline = data.alpha1?.let { "a1 ${fmt(it, 2)}" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DfaAlpha1Chart(data)
            StatRow(
                listOf(
                    "alpha1" to fmt(data.alpha1, 2),
                    "fit r2" to fmt(data.rSquared, 2),
                    "bursts" to "${data.runCount}",
                    "beats" to "${data.pooledBeats}",
                )
            )
            data.regime?.let { regime ->
                CardFootnote("Rhythm pattern: $regime (window sizes n = 4 to 16 beats).")
            }
        }
    }
}

// 9. Vagal Braking (PRSA DC & AC)

@Composable
private fun VagalBrakingCard(ctx: CardContext) {
    val data = remember(ctx) { computePrsaCapacity(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:prsa_dc_ac", ctx) }
    DomainCard(
        title = "Vagal Braking (PRSA)",
        question = "How strongly can your heart tap the brakes versus press the gas from beat to beat?",
        state = data.state,
        source = "Contiguous beat sequences (4+ beats) from raw ring beat packets (tag 128).",
        method = "Uses Phase Rectified Signal Averaging (Bauer 2006) to separate heartbeats that slow down (RR[i] > RR[i-1]) from beats that speed up (RR[i] < RR[i-1]), skipping windows with beat jumps over 20%. Reports braking capacity (DC) and speeding capacity (AC) in ms as (X(0) + X(1) - X(-1) - X(-2)) / 4.",
        citation = "Bauer 2006",
        headline = data.decelerationCapacityMs?.let { "DC ${fmt(it, 1)} ms" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PrsaWaveformChart(data)
            StatRow(
                listOf(
                    "brake dc" to (data.decelerationCapacityMs?.let { "+${fmt(it, 1)} ms" } ?: "n/a"),
                    "gas ac" to (data.accelerationCapacityMs?.let { "${fmt(it, 1)} ms" } ?: "n/a"),
                    "dc/|ac|" to fmt(data.dcAcRatio, 2),
                    "anchors" to "${data.decelerationAnchorCount}/${data.accelerationAnchorCount}",
                )
            )
            data.vagalBand?.let { band ->
                CardFootnote("Braking strength: $band (n = ${data.beatCount} contiguous beats).")
            }
        }
    }
}

// 10. Resting Heart Rate

@Composable
private fun RestingHrCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeRestingHrHistory(ctx.summary) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:resting_hr", ctx) }
    DomainCard(
        title = "Resting Heart Rate",
        question = "How low does your sleeping pulse drop, and where does it sit among adults your age?",
        state = data.state,
        source = "Primary nightly lowest HR paired with your profile age and sex.",
        method = "Tracks one lowest sleeping heart rate per wake date, calculates your median, range, and 30 day drift (with 7+ nights), and compares your median with Ostchega (2011) NHANES adult resting pulse percentiles. Sleeping lows are usually 5 to 8 bpm slower than seated daytime readings.",
        citation = "Ostchega 2011",
        headline = data.latestRhrBpm?.let { "${it.roundToInt()} bpm" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RestingHrHistoryChart(data)
            StatRow(
                listOf(
                    "median" to (data.medianRhrBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "range" to if (data.minRhrBpm != null && data.maxRhrBpm != null) {
                        "${data.minRhrBpm.roundToInt()} to ${data.maxRhrBpm.roundToInt()}"
                    } else "n/a",
                    "nhanes pct" to (data.nhanesPercentile?.let { "p${it.roundToInt()}" } ?: "n/a"),
                    "30d drift" to (data.slopeBpmPer30d?.let { formatSigned(it, 1) } ?: "n/a"),
                )
            )
            CardFootnote(
                "Lower NHANES percentile means a slower resting pulse than peers (n = ${data.nightCount} nights)."
            )
        }
    }
}

// 11. Nocturnal HR Dip

@Composable
private fun NocturnalDipCard(ctx: CardContext) {
    val data = remember(ctx) { computeNocturnalHrDip(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:nocturnal_dip", ctx) }
    DomainCard(
        title = "Nocturnal HR Dip",
        question = "How much does your pulse slow down overnight compared with your waking day?",
        state = data.state,
        source = "Sleeping heart rate paired with daytime 08:00 to 21:59 hourly heart rate bins.",
        method = "Calculates overnight heart rate drop as (daytime HR minus sleeping HR) divided by daytime HR times 100. Following O'Brien (1988) and Ben-Dov (2007), a drop of 10% or more is healthy dipping and below 10% is blunted dipping.",
        citation = "O'Brien 1988 · Ben-Dov 2007",
        headline = data.meanDipPct?.let { "${fmt(it, 1)}%" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NocturnalDipChart(data)
            StatRow(
                listOf(
                    "avg day" to (data.meanDaytimeBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "avg sleep" to (data.meanSleepingBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "avg drop" to (data.meanDropBpm?.let { "${fmt(it, 1)} bpm" } ?: "n/a"),
                    "pattern" to (data.dipPattern ?: "n/a"),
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

// 12. Nocturnal HR Curve

@Composable
private fun NocturnalCurveCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeNocturnalHrCurve(ctx.summary) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:nocturnal_curve", ctx) }
    DomainCard(
        title = "Nocturnal HR Curve",
        question = "When during the night does your sleeping pulse hit its lowest point?",
        state = data.state,
        source = "Overnight heart rate traces and sleep start and wake times.",
        method = "Maps each night with 6 or more heart rate readings onto a 0% to 100% sleep progress scale, finds the lowest heart rate and its clock time, compares first half vs second half averages, and labels the curve shape (hammock, downward slope, early drop, or flat).",
        citation = "Trinder 2001 · Boudreau 2013",
        headline = data.nadirProgressPct?.let { "${it.roundToInt()}% in" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NocturnalHrCurveChart(data)
            val halfDelta = if (data.firstHalfMeanBpm != null && data.secondHalfMeanBpm != null) {
                data.secondHalfMeanBpm - data.firstHalfMeanBpm
            } else null
            StatRow(
                listOf(
                    "low time" to (data.nadirClockLabel ?: "n/a"),
                    "lowest hr" to (data.nadirBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                    "2nd vs 1st" to (halfDelta?.let { formatSigned(it, 1) } ?: "n/a"),
                    "shape" to (data.shape ?: "n/a"),
                )
            )
            val multiNote = if (data.nightCount >= 3 && data.medianNadirProgressPct != null) {
                "Typical lowest point at ${data.medianNadirProgressPct.roundToInt()}% into sleep across ${data.nightCount} nights."
            } else {
                "Showing latest night (${data.latestDate ?: "n/a"}). Multi night band appears at 3+ nights."
            }
            CardFootnote(multiNote)
        }
    }
}

// 13. VO2max Fitness (FRIEND Registry Norms)

@Composable
private fun Vo2MaxFitnessCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeVo2MaxFitness(ctx.summary) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:vo2max_fitness", ctx) }
    DomainCard(
        title = "VO2max Fitness",
        question = "Where does your estimated aerobic engine sit compared with people your age and sex?",
        state = data.state,
        source = "Profile and heart rate VO2max estimate (Jackson non exercise model) with your profile age and sex.",
        method = "Compares your estimated VO2max (mL/kg/min) with age and sex treadmill percentiles from the FRIEND registry (Kaminsky 2015) and converts peak capacity into METs (VO2max divided by 3.5). Estimated from profile stats and resting pulse rather than a lab breath gas test.",
        citation = "Kaminsky 2015",
        headline = data.vo2Max?.let { "${fmt(it, 1)} ml/kg" },
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Vo2MaxNormChart(data)
            StatRow(
                listOf(
                    "percentile" to (data.percentile?.let { "p${it.roundToInt()}" } ?: "n/a"),
                    "tier" to (data.tier ?: "n/a"),
                    "age median" to fmt(data.bracket.p50, 1),
                    "max mets" to fmt(data.maxMets, 1),
                )
            )
            val ageNote = if (data.usedDefaultAge) "default age 30" else "age ${data.ageYears.roundToInt()}"
            CardFootnote("FRIEND ${data.bracket.sexLabel} ${data.bracket.decadeLabel} norms ($ageNote). Estimate from profile and heart rate, not a breath gas mask.")
        }
    }
}

// 14. Vascular Age & PWV (EHJ Arterial Stiffness Norms)

@Composable
private fun VascularAgeCard(ctx: CardContext) {
    val data = remember(ctx.summary) { computeVascularAgeSummary(ctx.summary) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:vascular_age", ctx) }
    val headline = data.vascularAgeYears?.let { "${fmt(it, 1)} yr" }
        ?: data.pwvMs?.let { "${fmt(it, 1)} m/s" }
    val gapText = data.ageGapYears?.let { g ->
        when {
            abs(g) < 0.05 -> "matches age"
            g < 0.0 -> "${fmt(abs(g), 1)} yr younger"
            else -> "${fmt(g, 1)} yr older"
        }
    } ?: "n/a"

    DomainCard(
        title = "Vascular Age",
        question = "How flexible do your blood vessels look compared with typical norms for your age?",
        state = data.state,
        source = "Optical finger pulse wave estimate of vascular age and pulse wave velocity (PWV), paired with your profile age.",
        method = "Compares your estimated vascular age with your actual age and plots pulse wave velocity (m/s) against the Reference Values for Arterial Stiffness Collaboration (2010) median and 10th to 90th percentile curve. Optical ring estimate rather than a clinical artery cuff.",
        citation = "Arterial Stiffness Collab 2010",
        headline = headline,
        allTimeSeries = inspector,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VascularPwvChart(data)
            StatRow(
                listOf(
                    "vs age" to gapText,
                    "pwv" to (data.pwvMs?.let { "${fmt(it, 1)} m/s" } ?: "n/a"),
                    "age median" to (data.ageNorm?.let { "${fmt(it.medianMs, 1)} m/s" } ?: "n/a"),
                    "segments" to (data.segments?.toString() ?: "n/a"),
                )
            )
            val standNote = data.pwvStanding?.let { "PWV standing for age ${data.ageNorm?.ageLabel ?: ""}: $it. " } ?: ""
            CardFootnote("${standNote}Optical finger pulse estimate.")
        }
    }
}
