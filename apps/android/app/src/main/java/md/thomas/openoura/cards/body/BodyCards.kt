package md.thomas.openoura.cards.body

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.RawThermalTraceChart
import md.thomas.openoura.aggregations.ThermalDriftBarsChart
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.RangeTrack
import md.thomas.openoura.ui.fmt
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The 13 Quiet Ink Data tab cards for the Body domain.
 *
 * Sections:
 * - Temperature (5 cards: 2 Day 1 live, 3 nightly)
 * - Breathing (2 cards)
 * - Oxygen (2 cards)
 * - Symptoms (1 card)
 * - Build (3 Day 1 profile cards)
 */

private fun fmtClean(value: Double?, decimals: Int = 1): String =
    fmt(value, decimals).replace('\u2014'.toString(), "n/a")

@Composable
private fun StatusLine(
    label: String,
    dotColor: Color,
    trailing: String? = null,
) {
    val colors = Obs.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(7.dp).background(dotColor, CircleShape))
        Text(
            text = label,
            fontFamily = Obs.mono,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
        )
        Spacer(Modifier.weight(1f))
        if (trailing != null) {
            Text(
                text = trailing,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun CaveatText(text: String) {
    Text(
        text = text,
        fontFamily = Obs.prose,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = Obs.colors.muted,
    )
}

// ── Section 1: Temperature ──────────────────────────────────────────────────────────────────

@Composable
fun LiveSkinTempCard(
    data: LiveSkinTempResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when (data.peripheralBand) {
        "warm periphery" -> colors.bad
        "cool periphery" -> colors.deep
        else -> colors.good
    }
    val ageText = data.ageMinutes?.let { mins ->
        when {
            mins < 1.5 -> "just synced"
            mins < 90.0 -> "${mins.roundToInt()}m ago"
            else -> "${"%.1f".format(Locale.US, mins / 60.0)}h ago"
        }
    }
    val dayContext = if (data.isToday) "today" else (data.dayLabel ?: "latest day")

    DomainCard(
        title = "Live Skin Temp",
        question = "What is your finger skin temperature right now, and how far has it swung today?",
        state = data.state,
        source = "Raw ring thermistor telemetry (tags 70 temp_event and 105 temp_period, displayed in °F).",
        method = "Converts valid skin readings (68.0 to 109.4°F) to °F on your latest calendar day, reporting today's low, median, high, and trailing 60 minute warming or cooling rate in °F/hr across spans of 5+ minutes.",
        citation = "Kräuchi 2007 · Kistler 1998",
        headline = data.latestF?.let { "${fmtClean(it, 1)}°F" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.peripheralBand ?: "typical range",
                dotColor = dotTone,
                trailing = listOfNotNull(dayContext, ageText, "n=${data.daySampleCount}").joinToString(" · "),
            )
            LiveSkinTempGaugeChart(data)
            StatRow(
                listOf(
                    "low" to (data.dayMinF?.let { "${fmtClean(it, 1)}°F" } ?: "n/a"),
                    "median" to (data.dayMedianF?.let { "${fmtClean(it, 1)}°F" } ?: "n/a"),
                    "high" to (data.dayMaxF?.let { "${fmtClean(it, 1)}°F" } ?: "n/a"),
                    "rate" to (data.rateFPerHour?.let { "${fmtSignedF(it, 1)}/h" } ?: "n/a"),
                )
            )
        }
    }
}

@Composable
fun RawThermalTraceCard(
    data: RawThermalCardData,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val t = data.summary
    DomainCard(
        title = "Raw Thermal Trace",
        question = "How has your finger skin temperature moved across all synced readings?",
        state = data.state,
        source = "Raw ring thermistor telemetry (tags 70 temp_event and 105 temp_period, displayed in °F).",
        method = "Keeps valid finger skin readings (68.0 to 109.4°F) in time order, computes min, median, max, and middle 50% spread (IQR) in °F, and downsamples evenly to at most 120 points.",
        citation = "Kräuchi 2007 · Harding 2019",
        headline = t.medianF?.let { "${fmtClean(it, 1)}°F" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusLine(
                label = t.spanHours?.let { "${fmtClean(it, 1)}h continuous span" } ?: "continuous stream",
                dotColor = Obs.colors.chart,
                trailing = "n=${t.sampleCount} readings",
            )
            RawThermalTraceChart(thermal = t)
        }
    }
}

@Composable
fun NightlyTempDeviationCard(
    data: NightlyTempDeviationResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when {
        data.outsideUsualRange -> colors.bad
        data.status == "slightly warm" -> colors.bad.copy(alpha = 0.75f)
        data.status == "slightly cool" -> colors.deep
        else -> colors.good
    }
    val maturityNote = if (data.baselineMature) {
        "${data.latestPriorCount} prior nights"
    } else {
        "maturing (${data.latestPriorCount}/14 prior)"
    }
    val avgDelta = if (data.driftPoints.isNotEmpty()) {
        data.driftPoints.map { it.deltaF }.average()
    } else {
        null
    }

    DomainCard(
        title = "Nightly Temp Deviation",
        question = "How many degrees °F warmer or cooler did you sleep compared with your usual baseline?",
        state = data.state,
        source = "summary.nights skin_temp (primary sleep per wake date, displayed in °F).",
        method = "Compares each night's sleeping finger temperature in °F against your median from up to 30 prior days (excluding tonight). Flags shifts outside your usual band at ±0.9°F or at least 2.0 MAD scaled standard deviations (1.4826 * MAD).",
        citation = "Mason 2022",
        headline = data.latestDeltaF?.let { fmtSignedF(it, 1) },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.status ?: "within usual range",
                dotColor = dotTone,
                trailing = listOfNotNull(
                    avgDelta?.let { "Avg ${fmtSignedF(it, 1)}" },
                    maturityNote,
                ).joinToString(" · "),
            )
            ThermalDriftBarsChart(points = data.driftPoints)
            StatRow(
                listOf(
                    "latest" to (data.latestTempF?.let { "${fmtClean(it, 1)}°F" } ?: "n/a"),
                    "baseline" to (data.latestBaselineF?.let { "${fmtClean(it, 1)}°F" } ?: "n/a"),
                    "mad z" to (data.latestRobustZ?.let { "%+.1fσ".format(Locale.US, it) } ?: "n/a"),
                    "nights" to "${data.validNights}",
                )
            )
            if (data.outsideUsualRange) {
                CaveatText("Wellness shift check only, not an oral fever thermometer or medical diagnosis.")
            }
        }
    }
}

@Composable
fun ThermalStabilityCard(
    data: ThermalStabilityResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when {
        data.warmStreakNights >= 3 -> colors.bad
        data.stabilityLabel == "very steady" -> colors.good
        data.stabilityLabel == "variable" -> colors.bad.copy(alpha = 0.8f)
        else -> colors.chart
    }
    val headline = data.slopeFPerWeek?.let { "${fmtSignedF(it, 1)}/wk" }
        ?: data.sdF?.let { "±${fmtClean(it, 2)}°F" }

    DomainCard(
        title = "Thermal Stability & Slope",
        question = "Is your nightly skin temperature holding steady or drifting across the week?",
        state = data.state,
        source = "summary.nights skin_temp (primary sleep per wake date, displayed in °F).",
        method = "Measures night to night spread (SD and IQR in °F) across your last 14 nights, fits a 7 day trend line (minimum 4 nights) to report drift in °F/week, and counts consecutive warm nights at +0.5°F or higher above baseline.",
        citation = "Maijala 2019 · Mason 2022",
        headline = headline,
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.stabilityLabel ?: "typical",
                dotColor = dotTone,
                trailing = "n=${data.points.size} nights · 7d n=${data.slope7dCount}",
            )
            ThermalStabilityChart(data)
            StatRow(
                listOf(
                    "14d sd" to (data.sdF?.let { "${fmtClean(it, 2)}°F" } ?: "n/a"),
                    "14d iqr" to (data.iqrF?.let { "${fmtClean(it, 2)}°F" } ?: "n/a"),
                    "7d slope" to (data.slopeFPerWeek?.let { "${fmtSignedF(it, 1)}/wk" } ?: "n/a"),
                    "warm streak" to "${data.warmStreakNights}d",
                )
            )
        }
    }
}

@Composable
fun OvernightTempCurveCard(
    data: OvernightTempCurveResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val hasComposite = data.compositeMedianF.size >= 2
    val phaseNote = if (hasComposite) {
        "dashed: ${data.qualifyingNights} night median"
    } else {
        "n=${data.tempsF.size} overnight pts"
    }

    DomainCard(
        title = "Overnight Temp Curve",
        question = "How did your finger warm up as you fell asleep and cool down before you woke?",
        state = data.state,
        source = "Latest primary night series.temp (displayed in °F) and series.temp_span coverage.",
        method = "Converts overnight finger temperatures to °F and splits the night into sleep onset warming (first 25%), middle sleep plateau (middle 50%), and pre wake cooling (final 25%) following Kräuchi (2007), overlaying a 20 bin personal median curve once 3+ nights exist.",
        citation = "Kräuchi 2007 · Harding 2019",
        headline = data.plateauMedianF?.let { "${fmtClean(it, 1)}°F" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.amplitudeF?.let { "${fmtClean(it, 1)}°F overnight range" } ?: "overnight profile",
                dotColor = colors.chart,
                trailing = phaseNote,
            )
            OvernightTempCurveChart(data)
            StatRow(
                listOf(
                    "onset" to fmtSignedF(data.onsetChangeF, 1),
                    "plateau" to (data.plateauMedianF?.let { "${fmtClean(it, 1)}°F" } ?: "n/a"),
                    "pre wake" to fmtSignedF(data.preWakeChangeF, 1),
                    "peak at" to (data.peakFraction?.let { "${(it * 100.0).roundToInt()}%" } ?: "n/a"),
                )
            )
        }
    }
}

// ── Section 2: Breathing ────────────────────────────────────────────────────────────────────

@Composable
fun NocturnalBreathRateCard(
    data: RespiratoryRateResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when (data.status) {
        "outside typical adult range", "above personal baseline" -> colors.bad
        "below personal baseline" -> colors.deep
        else -> colors.good
    }

    DomainCard(
        title = "Nocturnal Breath Rate",
        question = "How many breaths per minute did you average asleep compared with your usual baseline?",
        state = data.state,
        source = "summary.nights breath_rate (median sleeping breaths per minute).",
        method = "Keeps valid sleeping rates (6 to 40 br/min), compares last night against your prior 30 day median, and plots against the typical healthy adult sleep band (12 to 20 br/min).",
        citation = "Natarajan 2021 · Chourpiliadis 2023",
        headline = data.latestRpm?.let { "${fmtClean(it, 1)} br/m" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.status ?: "within usual range",
                dotColor = dotTone,
                trailing = "n=${data.validNights} nights",
            )
            RespiratoryRateTrendChart(data)
            StatRow(
                listOf(
                    "baseline" to (data.causalBaselineRpm?.let { fmtClean(it, 1) } ?: "n/a"),
                    "vs base" to (data.deltaFromBaselineRpm?.let { fmtSignedValue(it, "br/m", 1) } ?: "n/a"),
                    "min" to (data.minRpm?.let { fmtClean(it, 1) } ?: "n/a"),
                    "max" to (data.maxRpm?.let { fmtClean(it, 1) } ?: "n/a"),
                )
            )
        }
    }
}

@Composable
fun BreathRateStabilityCard(
    data: RespiratoryStabilityResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when {
        data.sustainedShift -> colors.bad
        data.status == "very steady" || data.status == "steady" -> colors.good
        else -> colors.chart
    }

    DomainCard(
        title = "Breath Rate Stability",
        question = "How steady is your sleeping breath rate from night to night?",
        state = data.state,
        source = "summary.nights breath_rate (median sleeping breaths per minute).",
        method = "Computes 14 night spread (SD, IQR, and CV%) and compares your last 3 nights against your strictly preceding 30 day median, highlighting sustained rises of +1.5 br/min or more.",
        citation = "Miller 2020 · Natarajan 2021",
        headline = data.sdRpm?.let { "±${fmtClean(it, 2)} br/m" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.status ?: "steady",
                dotColor = dotTone,
                trailing = "n=${data.validNights} nights",
            )
            RespiratoryDeltaCorridorChart(data)
            StatRow(
                listOf(
                    "14d sd" to (data.sdRpm?.let { fmtClean(it, 2) } ?: "n/a"),
                    "14d iqr" to (data.iqrRpm?.let { fmtClean(it, 2) } ?: "n/a"),
                    "cv" to (data.cvPct?.let { "${fmtClean(it, 1)}%" } ?: "n/a"),
                    "3d shift" to (data.recent3NightShiftRpm?.let { fmtSignedValue(it, "", 1).trim() } ?: "n/a"),
                )
            )
            if (data.sustainedShift) {
                CaveatText("Sustained rise above your usual sleeping rate. Wellness trend indicator only, not a diagnosis.")
            }
        }
    }
}

// ── Section 3: Oxygen ───────────────────────────────────────────────────────────────────────

@Composable
fun BloodOxygenSummaryCard(
    data: BloodOxygenSummaryResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when (data.status) {
        "below typical range" -> colors.alert
        "slightly below typical" -> colors.bad
        else -> colors.good
    }

    DomainCard(
        title = "Nightly Blood Oxygen",
        question = "How did your overnight blood oxygen compare with your own personal ring median?",
        state = data.state,
        source = "summary.nights spo2_mean and series.spo2 from uncalibrated Ring 5 red to infrared light ratios (spo2_r_pi_event).",
        method = "Converts raw red to infrared light ratios with an uncalibrated generic quadratic curve (105.2 - 5.1*R - 13.4*R²) and reports your nightly average, overnight low, personal multi night median, share at 95% or higher, and time below 90% (T90).",
        citation = "Gries & Brooks 1996",
        headline = data.latestMeanPct?.let { "${fmtClean(it, 0)}%" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = "${data.status ?: "typical nocturnal range"} · uncalibrated curve",
                dotColor = dotTone,
                trailing = "n=${data.validNights} nights",
            )
            BloodOxygenRangeChart(data)
            StatRow(
                listOf(
                    "min low" to (data.latestMinPct?.let { "${fmtClean(it, 0)}%" } ?: "n/a"),
                    "my median" to (data.personalMedianPct?.let { "${fmtClean(it, 1)}%" } ?: "n/a"),
                    ">=95%" to (data.latestPctAtOrAbove95?.let { "${fmtClean(it, 0)}%" } ?: "n/a"),
                    "<90% (t90)" to (data.latestT90Pct?.let { "${fmtClean(it, 1)}%" } ?: "n/a"),
                )
            )
            CaveatText(
                "Uncalibrated Ring 5 red to infrared light curve: a 92% to 93% reading here can sit several points lower than a medical fingertip oximeter. Read night to night shifts against your own median rather than treating this as an absolute clinical number."
            )
        }
    }
}

@Composable
fun OvernightOxygenDipsCard(
    data: OvernightOxygenDipsResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when {
        data.dipCount == 0 -> colors.good
        data.dipsPerHour != null && data.dipsPerHour >= 5.0 -> colors.bad
        else -> colors.chart
    }
    val headline = data.dipsPerHour?.let { "${fmtClean(it, 1)} /hr" } ?: "${data.dipCount} dips"

    DomainCard(
        title = "Overnight O2 Dips",
        question = "How many temporary 3% blood oxygen drops showed up across your sleep trace?",
        state = data.state,
        source = "Latest primary night series.spo2 (%) from Ring 5 optical ratios and in_bed_h.",
        method = "Counts temporary drops of 3% or more below a rolling 10 sample 90th percentile baseline until recovery, then divides total dips by hours in bed.",
        citation = "Berry 2012 · Chung 2012",
        headline = headline,
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = if (data.dipCount == 0) "no >=3% drops detected" else "${data.dipCount} relative >=3% dips",
                dotColor = dotTone,
                trailing = data.durationHours?.let { "${fmtClean(it, 1)}h window" } ?: "n=${data.samples.size} pts",
            )
            OvernightOxygenDipsChart(data)
            StatRow(
                listOf(
                    "dips" to "${data.dipCount}",
                    "est. /hr" to (data.dipsPerHour?.let { fmtClean(it, 1) } ?: "n/a"),
                    "max drop" to (data.deepestDropPct?.let { "-${fmtClean(it, 0)}%" } ?: "0%"),
                    "lowest" to (data.lowestNadirPct?.let { "${fmtClean(it, 0)}%" } ?: "n/a"),
                )
            )
            CaveatText(
                "Uncalibrated Ring 5 optical estimate: counts relative 3% dips against your rolling sleep level. Finger motion or cold hands can mimic dips, and this is not a clinical Oxygen Desaturation Index or sleep apnea test."
            )
        }
    }
}

// ── Section 4: Symptoms ─────────────────────────────────────────────────────────────────────

@Composable
fun SymptomRadarCard(
    data: SymptomRadarResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when (data.statusCode) {
        "MAJOR_SIGNS" -> colors.alert
        "MINOR_SIGNS" -> colors.bad
        else -> colors.good
    }
    val sourceLabel = data.sourceKind.replace("on-device", "on device").replace("z-score", "z score")

    DomainCard(
        title = "Symptom Radar",
        question = "Did multiple overnight body signals move outside your usual range together?",
        state = data.state,
        source = "summary.activeSymptoms (on device model when bundled, else local causal baseline checks).",
        method = "Checks four overnight signals (skin temperature offset in °F, sleeping breath rate, lowest resting HR, and HRV) against each signal's prior personal median and MAD scaled spread (1.4826 * MAD).",
        citation = "Mishra 2020 · Radin 2020 · Mason 2022",
        headline = data.headline,
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = "${data.flaggedCount}/${data.totalCount} signals shifted · $sourceLabel",
                dotColor = dotTone,
                trailing = data.date?.takeLast(5) ?: "${data.daysWithData}d base",
            )

            data.summaryCopy?.let {
                Text(
                    text = it,
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = colors.ink,
                )
            }

            data.scorePct?.let { pct ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("COMPOSITE SHIFT SCORE", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
                        Text("${pct.roundToInt()}%", fontFamily = Obs.mono, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = dotTone)
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(colors.rule),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.02f, 1f))
                                .height(5.dp)
                                .background(dotTone),
                        )
                    }
                }
            }

            for (b in data.biomarkers) {
                val zText = b.zScore?.let { " · %+.1fσ".format(Locale.US, it) } ?: ""
                val dirText = b.directionLabel?.let { " · $it" } ?: ""
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = b.label,
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = colors.ink2,
                        )
                        Text(
                            text = "${b.formattedValue.replace('\u2014'.toString(), "n/a")}$zText$dirText",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            fontWeight = if (b.outsideUsualRange) FontWeight.Medium else FontWeight.Normal,
                            color = if (b.outsideUsualRange) colors.bad else colors.ink,
                        )
                    }
                    RangeTrack(
                        value = b.valueDisplay,
                        lower = b.lowerDisplay,
                        upper = b.upperDisplay,
                        outOfRange = b.outsideUsualRange,
                    )
                }
            }

            CaveatText(
                (data.basis?.let { "Basis: ${it.replace('\u2014', ' ')}. " } ?: "") +
                    "Wellness check over overnight biometrics, not a medical diagnosis."
            )
        }
    }
}

// ── Section 5: Build (Day 1 Live from Profile) ──────────────────────────────────────────────

@Composable
fun BodyMassRangeCard(
    data: BodyMassRangeResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val dotTone = when (data.bmiBand) {
        WhoBmiBand.HEALTHY -> colors.good
        WhoBmiBand.UNDERWEIGHT -> colors.light
        WhoBmiBand.OVERWEIGHT -> colors.bad
        WhoBmiBand.OBESE -> colors.alert
        null -> colors.chart
    }
    val heightStr = if (data.heightFeet != null && data.heightInches != null) {
        "${data.heightFeet}' ${data.heightInches}\""
    } else {
        "n/a"
    }
    val healthyRangeStr = if (data.healthyMinLbs != null && data.healthyMaxLbs != null) {
        "${data.healthyMinLbs.roundToInt()} to ${data.healthyMaxLbs.roundToInt()} lbs"
    } else {
        "n/a"
    }
    val devineStr = when {
        data.devineRefLbs != null -> "${data.devineRefLbs.roundToInt()} lbs"
        data.devineFemaleLbs != null && data.devineMaleLbs != null ->
            "${data.devineFemaleLbs.roundToInt()} to ${data.devineMaleLbs.roundToInt()} lbs"
        else -> "n/a"
    }

    DomainCard(
        title = "Body Mass & Range",
        question = "Where does your profile weight in lbs sit on the BMI scale and healthy range?",
        state = data.state,
        source = "Profile height, weight, and sex (displayed in ft/in and lbs).",
        method = "Computes Body Mass Index from your profile weight and height alongside WHO (2000) bands, maps the 18.5 to 24.9 healthy BMI band into lbs for your height, and shows Devine (1974) clinical reference weight in lbs.",
        citation = "WHO 2000 · Devine 1974",
        headline = data.bmi?.let { "${fmtClean(it, 1)} BMI" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.bmiBand?.label ?: "BMI",
                dotColor = dotTone,
                trailing = "$heightStr · ${data.weightLbs?.let { "${it.roundToInt()} lbs" } ?: "n/a"}",
            )
            WhoBmiScaleBar(data)
            StatRow(
                listOf(
                    "height" to heightStr,
                    "weight" to (data.weightLbs?.let { "${it.roundToInt()} lbs" } ?: "n/a"),
                    "who range" to healthyRangeStr,
                    "devine ref" to devineStr,
                )
            )
            CaveatText("BMI scales weight against height only and cannot separate muscle mass from body fat.")
        }
    }
}

@Composable
fun RestingMetabolismCard(
    data: RestingMetabolismResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors
    val bsaNote = data.bsaVsClinicalRefPct?.let { pct ->
        val sign = if (pct >= 0.0) "+" else "-"
        "$sign${"%.0f".format(Locale.US, abs(pct))}% vs 18.6 ft² ref"
    }
    val kcalPerFt2Hr = if (data.bmrCalPerHour != null && data.bsaFt2 != null && data.bsaFt2 > 0.0) {
        data.bmrCalPerHour / data.bsaFt2
    } else {
        null
    }

    DomainCard(
        title = "Resting Metabolism & BSA",
        question = "How many kcal per day does your body burn at complete rest?",
        state = data.state,
        source = "Profile height (ft/in), weight (lbs), age, and sex.",
        method = "Estimates Basal Metabolic Rate with Mifflin-St Jeor (1990) in kcal/day and Body Surface Area with Mosteller (1987) in ft², plus resting burn per pound and per square foot.",
        citation = "Mifflin-St Jeor 1990 · Mosteller 1987",
        headline = data.bmrCalPerDay?.let { "%,d kcal/d".format(Locale.US, it.roundToInt()) },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.bsaFt2?.let { "BSA ${fmtClean(it, 1)} ft²" } ?: "resting baseline",
                dotColor = colors.chart,
                trailing = bsaNote,
            )
            BsaReferenceGauge(data)
            StatRow(
                listOf(
                    "bmr / hr" to (data.bmrCalPerHour?.let { "${fmtClean(it, 0)} kcal" } ?: "n/a"),
                    "per lb / d" to (data.bmrCalPerLbDay?.let { "${fmtClean(it, 1)} kcal" } ?: "n/a"),
                    "bsa ft²" to (data.bsaFt2?.let { fmtClean(it, 1) } ?: "n/a"),
                    "kcal/ft²/h" to (kcalPerFt2Hr?.let { fmtClean(it, 2) } ?: "n/a"),
                )
            )
            if (data.sexMidpointUsed) {
                CaveatText("Uses the midpoint of male and female Mifflin-St Jeor offsets because profile sex is set to Other or unset.")
            }
        }
    }
}

@Composable
fun BodyCompartmentsCard(
    data: BodyCompartmentsResult,
    allTimeSeries: AllTimeSeriesData? = null,
) {
    val colors = Obs.colors

    DomainCard(
        title = "Body Compartments",
        question = "How much of your weight is estimated as lean mass in lbs, body water, and fat?",
        state = data.state,
        source = "Profile height (ft/in), weight (lbs), age, and sex.",
        method = "Applies three standard body size equations in US units: Boer (1984) for lean body mass in lbs, Watson (1980) for total body water in US gallons, and Deurenberg (1991) for adult body fat share.",
        citation = "Boer 1984 · Watson 1980 · Deurenberg 1991",
        headline = data.leanMassLbs?.let { "${it.roundToInt()} lbs lean" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = if (data.sexMidpointUsed) "sex midpoint equation estimates" else "profile equation estimates",
                dotColor = colors.chart,
                trailing = data.totalBodyWaterGallons?.let { "TBW ${fmtClean(it, 1)} gal" },
            )
            BodyCompartmentBars(data)
            StatRow(
                listOf(
                    "lean mass" to (data.leanMassLbs?.let { "${it.roundToInt()} lbs" } ?: "n/a"),
                    "lean %" to (data.leanMassPct?.let { "${fmtClean(it, 0)}%" } ?: "n/a"),
                    "water" to (data.totalBodyWaterGallons?.let { "${fmtClean(it, 1)} gal" } ?: "n/a"),
                    "fat est." to (data.deurenbergBodyFatPct?.let { "${fmtClean(it, 1)}%" } ?: "n/a"),
                )
            )
            CaveatText("Profile estimates from height, weight, age, and sex only, not a direct DEXA or bioimpedance scan.")
        }
    }
}
