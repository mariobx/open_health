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
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The 13 Quiet Ink Data tab cards for the Body domain.
 *
 * Sections:
 * - Temperature (5 cards: 2 Day-1 live, 3 nightly)
 * - Breathing (2 cards)
 * - Oxygen (2 cards)
 * - Symptoms (1 card)
 * - Build (3 Day-1 profile cards)
 */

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
fun LiveSkinTempCard(data: LiveSkinTempResult) {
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
            else -> "${"%.1f".format(mins / 60.0)}h ago"
        }
    }
    val dayContext = if (data.isToday) "today" else (data.dayLabel ?: "latest day")

    DomainCard(
        title = "Live Skin Temp",
        question = "What is your finger skin temperature right now and today's range?",
        state = data.state,
        source = "Raw ring telemetry tempsC (tags 70 temp_event, 105 temp_period).",
        method = "Converts valid readings (20 to 43°C) to °F for the latest calendar day. Reports today's low, median, high, and trailing 60 minute rate of change (°F/hr) when readings span at least 5 minutes.",
        citation = "Kräuchi 2007",
        headline = data.latestF?.let { "${fmt(it, 1)}°F" },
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
                    "low" to (data.dayMinF?.let { "${fmt(it, 1)}°F" } ?: "—"),
                    "median" to (data.dayMedianF?.let { "${fmt(it, 1)}°F" } ?: "—"),
                    "high" to (data.dayMaxF?.let { "${fmt(it, 1)}°F" } ?: "—"),
                    "rate" to (data.rateFPerHour?.let { "${fmtSignedF(it, 1)}/h" } ?: "—"),
                )
            )
        }
    }
}

@Composable
fun RawThermalTraceCard(data: RawThermalCardData) {
    val t = data.summary
    DomainCard(
        title = "Raw Thermal Trace",
        question = "How has your skin temperature moved across all synced readings?",
        state = data.state,
        source = "Raw ring telemetry tempsC (tags 70 temp_event, 105 temp_period).",
        method = "Keeps valid readings (20 to 43°C), converts them to °F in time order, computes min, median, max, and middle 50% spread (IQR), and downsamples evenly to at most 120 points.",
        citation = "Ring Telemetry",
        headline = t.medianF?.let { "${fmt(it, 1)}°F" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusLine(
                label = t.spanHours?.let { "${fmt(it, 1)}h continuous span" } ?: "continuous stream",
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

    DomainCard(
        title = "Nightly Temp Deviation",
        question = "How far is your nightly skin temperature from your usual baseline?",
        state = data.state,
        source = "Summary nights skin_temp (°C, primary sleep per wake date).",
        method = "Converts nightly skin temperature to °F and compares each night against your median from up to 30 prior days (excluding tonight). Flags shifts outside your usual range at ±0.9°F (±0.5°C) or at least 2.0 MAD scaled standard deviations (1.4826 × MAD).",
        citation = "Mason 2022",
        headline = fmtSignedF(data.latestDeltaF, 1),
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.status ?: "within usual range",
                dotColor = dotTone,
                trailing = maturityNote,
            )
            ThermalDriftBarsChart(points = data.driftPoints)
            StatRow(
                listOf(
                    "latest" to (data.latestTempF?.let { "${fmt(it, 1)}°F" } ?: "—"),
                    "baseline" to (data.latestBaselineF?.let { "${fmt(it, 1)}°F" } ?: "—"),
                    "mad z" to (data.latestRobustZ?.let { "%+.1fσ".format(it) } ?: "—"),
                    "nights" to "${data.validNights}",
                )
            )
            if (data.outsideUsualRange) {
                CaveatText("Wellness shift indicator only, not a fever or medical diagnosis.")
            }
        }
    }
}

@Composable
fun ThermalStabilityCard(data: ThermalStabilityResult) {
    val colors = Obs.colors
    val dotTone = when {
        data.warmStreakNights >= 3 -> colors.bad
        data.stabilityLabel == "very steady" -> colors.good
        data.stabilityLabel == "variable" -> colors.bad.copy(alpha = 0.8f)
        else -> colors.chart
    }
    val headline = data.slopeFPerWeek?.let { "${fmtSignedF(it, 1)}/wk" }
        ?: data.sdF?.let { "±${fmt(it, 2)}°F" }

    DomainCard(
        title = "Thermal Stability & Slope",
        question = "Is your nightly skin temperature steady or drifting this week?",
        state = data.state,
        source = "Summary nights skin_temp (°C, primary sleep per wake date).",
        method = "Measures night to night spread (SD and IQR in °F) over the last 14 nights. Fits a straight trend line over the past 7 days (minimum 4 nights) to report drift in °F/week, and counts consecutive warm nights at +0.5°F or higher over baseline.",
        citation = "Maijala 2019 · Mason 2022",
        headline = headline,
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
                    "14d sd" to (data.sdF?.let { "${fmt(it, 2)}°F" } ?: "—"),
                    "14d iqr" to (data.iqrF?.let { "${fmt(it, 2)}°F" } ?: "—"),
                    "7d slope" to (data.slopeFPerWeek?.let { "${fmtSignedF(it, 1)}/wk" } ?: "—"),
                    "warm streak" to "${data.warmStreakNights}d",
                )
            )
        }
    }
}

@Composable
fun OvernightTempCurveCard(data: OvernightTempCurveResult) {
    val colors = Obs.colors
    val hasComposite = data.compositeMedianF.size >= 2
    val phaseNote = if (hasComposite) {
        "dashed: ${data.qualifyingNights} night median"
    } else {
        "n=${data.tempsF.size} overnight pts"
    }

    DomainCard(
        title = "Overnight Temp Curve",
        question = "How does your skin temperature warm at sleep onset and cool before waking?",
        state = data.state,
        source = "Latest primary night series.temp (°C) and series.temp_span coverage.",
        method = "Converts overnight finger skin temperatures to °F and splits the night into sleep onset (first 25%), plateau (middle 50%), and before waking (final 25%) following Kräuchi (2007). Respects temp_span coverage and overlays a 20 bin personal median curve once 3+ nights exist.",
        citation = "Kräuchi 2007",
        headline = data.plateauMedianF?.let { "${fmt(it, 1)}°F" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.amplitudeF?.let { "${fmt(it, 1)}°F overnight range" } ?: "overnight profile",
                dotColor = colors.chart,
                trailing = phaseNote,
            )
            OvernightTempCurveChart(data)
            StatRow(
                listOf(
                    "onset" to fmtSignedF(data.onsetChangeF, 1),
                    "plateau" to (data.plateauMedianF?.let { "${fmt(it, 1)}°F" } ?: "—"),
                    "pre wake" to fmtSignedF(data.preWakeChangeF, 1),
                    "peak at" to (data.peakFraction?.let { "${(it * 100.0).roundToInt()}%" } ?: "—"),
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
        question = "How fast are you breathing during sleep compared to your usual baseline?",
        state = data.state,
        source = "Summary nights breath_rate (median overnight breaths/min).",
        method = "Keeps valid sleep rates (6 to 40 br/min), compares the latest night against your prior 30 day median, and plots against the typical healthy adult sleep range (12 to 20 br/min).",
        citation = "Natarajan 2021 · Chourpiliadis 2023",
        headline = data.latestRpm?.let { "${fmt(it, 1)} br/m" },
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
                    "baseline" to (data.causalBaselineRpm?.let { "${fmt(it, 1)}" } ?: "—"),
                    "vs base" to (data.deltaFromBaselineRpm?.let { fmtSignedValue(it, "br/m", 1) } ?: "—"),
                    "min" to (data.minRpm?.let { fmt(it, 1) } ?: "—"),
                    "max" to (data.maxRpm?.let { fmt(it, 1) } ?: "—"),
                )
            )
        }
    }
}

@Composable
fun BreathRateStabilityCard(data: RespiratoryStabilityResult) {
    val colors = Obs.colors
    val dotTone = when {
        data.sustainedShift -> colors.bad
        data.status == "very steady" || data.status == "steady" -> colors.good
        else -> colors.chart
    }

    DomainCard(
        title = "Breath Rate Stability",
        question = "How steady is your overnight breathing rate from night to night?",
        state = data.state,
        source = "Summary nights breath_rate (median overnight breaths/min).",
        method = "Computes 14 night spread (SD, IQR, and CV%) and compares your last 3 nights against your prior 30 day median, highlighting sustained shifts of +1.5 br/min or more.",
        citation = "Miller 2020 · Natarajan 2021",
        headline = data.sdRpm?.let { "±${fmt(it, 2)} br/m" },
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
                    "14d sd" to (data.sdRpm?.let { "${fmt(it, 2)}" } ?: "—"),
                    "14d iqr" to (data.iqrRpm?.let { "${fmt(it, 2)}" } ?: "—"),
                    "cv" to (data.cvPct?.let { "${fmt(it, 1)}%" } ?: "—"),
                    "3d shift" to (data.recent3NightShiftRpm?.let { fmtSignedValue(it, "", 1).trim() } ?: "—"),
                )
            )
            if (data.sustainedShift) {
                CaveatText("Sustained shift above your usual range. Wellness indicator only, not a diagnosis.")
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
        question = "What are your overnight blood oxygen average, low point, and time in band?",
        state = data.state,
        source = "Summary nights spo2_mean and series.spo2 (%).",
        method = "Keeps valid readings (70 to 100%) and reports your latest nightly average SpO2, overnight low point, personal multi night median, share at or above 95%, and wearable T90 (share below 90%).",
        citation = "Gries & Brooks 1996",
        headline = data.latestMeanPct?.let { "${fmt(it, 0)}%" },
        allTimeSeries = allTimeSeries,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.status ?: "typical nocturnal range",
                dotColor = dotTone,
                trailing = "n=${data.validNights} nights",
            )
            BloodOxygenRangeChart(data)
            StatRow(
                listOf(
                    "min nadir" to (data.latestMinPct?.let { "${fmt(it, 0)}%" } ?: "—"),
                    "median" to (data.personalMedianPct?.let { "${fmt(it, 1)}%" } ?: "—"),
                    "≥95%" to (data.latestPctAtOrAbove95?.let { "${fmt(it, 0)}%" } ?: "—"),
                    "<90% (t90)" to (data.latestT90Pct?.let { "${fmt(it, 1)}%" } ?: "—"),
                )
            )
        }
    }
}

@Composable
fun OvernightOxygenDipsCard(data: OvernightOxygenDipsResult) {
    val colors = Obs.colors
    val dotTone = when {
        data.dipCount == 0 -> colors.good
        data.dipsPerHour != null && data.dipsPerHour >= 5.0 -> colors.bad
        else -> colors.chart
    }
    val headline = data.dipsPerHour?.let { "${fmt(it, 1)} /hr" } ?: "${data.dipCount} dips"

    DomainCard(
        title = "Overnight O2 Dips",
        question = "How many temporary blood oxygen dips happened while you slept?",
        state = data.state,
        source = "Latest primary night series.spo2 (%) and in_bed_h.",
        method = "Counts temporary drops of 3% or more below a rolling 10 sample 90th percentile baseline until recovery, then divides total dips by hours in bed.",
        citation = "Berry 2012 · Chung 2012",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = if (data.dipCount == 0) "no ≥3% drops detected" else "${data.dipCount} wearable ≥3% dips",
                dotColor = dotTone,
                trailing = data.durationHours?.let { "${fmt(it, 1)}h window" } ?: "n=${data.samples.size} pts",
            )
            OvernightOxygenDipsChart(data)
            StatRow(
                listOf(
                    "dips" to "${data.dipCount}",
                    "est. /hr" to (data.dipsPerHour?.let { fmt(it, 1) } ?: "—"),
                    "max drop" to (data.deepestDropPct?.let { "-${fmt(it, 0)}%" } ?: "0%"),
                    "lowest" to (data.lowestNadirPct?.let { "${fmt(it, 0)}%" } ?: "—"),
                )
            )
            CaveatText("Wearable PPG estimate only. This is not a clinical Oxygen Desaturation Index (ODI) or sleep apnea diagnosis.")
        }
    }
}

// ── Section 4: Symptoms ─────────────────────────────────────────────────────────────────────

@Composable
fun SymptomRadarCard(data: SymptomRadarResult) {
    val colors = Obs.colors
    val dotTone = when (data.statusCode) {
        "MAJOR_SIGNS" -> colors.alert
        "MINOR_SIGNS" -> colors.bad
        else -> colors.good
    }

    DomainCard(
        title = "Symptom Radar",
        question = "Are multiple overnight body signals outside your usual range today?",
        state = data.state,
        source = "Summary activeSymptoms (uses the on device model when present, else local baseline checks).",
        method = "Checks four overnight signals (skin temperature offset in ±°F, breathing rate, lowest resting HR, and HRV) against each signal's prior personal median and MAD scaled spread (1.4826 × MAD).",
        citation = "Mishra 2020 · Radin 2020",
        headline = data.headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = "${data.flaggedCount}/${data.totalCount} signals shifted · ${data.sourceKind}",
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

            // Composite strain score bar (0..100%)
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

            // Per-biomarker tracks in US Imperial units
            for (b in data.biomarkers) {
                val zText = b.zScore?.let { " · %+.1fσ".format(it) } ?: ""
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
                            text = "${b.formattedValue}$zText$dirText",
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
                (data.basis?.let { "Basis: $it. " } ?: "") +
                    "Wellness check over noisy overnight biometrics, not a medical diagnosis."
            )
        }
    }
}

// ── Section 5: Build (Day-1 Live from Profile) ──────────────────────────────────────────────

@Composable
fun BodyMassRangeCard(data: BodyMassRangeResult) {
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
        "—"
    }
    val healthyRangeStr = if (data.healthyMinLbs != null && data.healthyMaxLbs != null) {
        "${data.healthyMinLbs.roundToInt()}-${data.healthyMaxLbs.roundToInt()} lbs"
    } else {
        "—"
    }
    val devineStr = when {
        data.devineRefLbs != null -> "${data.devineRefLbs.roundToInt()} lbs"
        data.devineFemaleLbs != null && data.devineMaleLbs != null ->
            "${data.devineFemaleLbs.roundToInt()}-${data.devineMaleLbs.roundToInt()} lbs"
        else -> "—"
    }

    DomainCard(
        title = "Body Mass & Range",
        question = "Where does your weight sit on the BMI scale and healthy weight range?",
        state = data.state,
        source = "Profile height_m, weight_kg, and sex (shown in ft/in and lbs).",
        method = "Computes Body Mass Index (kg/m²) with WHO (2000) bands, the 18.5 to 24.9 healthy weight range in lbs for your height, and Devine (1974) clinical reference weight.",
        citation = "WHO 2000 · Devine 1974",
        headline = data.bmi?.let { "${fmt(it, 1)} BMI" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.bmiBand?.label ?: "BMI",
                dotColor = dotTone,
                trailing = "$heightStr · ${data.weightLbs?.let { "${it.roundToInt()} lbs" } ?: "—"}",
            )
            WhoBmiScaleBar(data)
            StatRow(
                listOf(
                    "height" to heightStr,
                    "weight" to (data.weightLbs?.let { "${it.roundToInt()} lbs" } ?: "—"),
                    "who range" to healthyRangeStr,
                    "devine ref" to devineStr,
                )
            )
            CaveatText("BMI scales weight to height and does not separate muscle mass from body fat.")
        }
    }
}

@Composable
fun RestingMetabolismCard(data: RestingMetabolismResult) {
    val colors = Obs.colors
    val bsaNote = data.bsaVsClinicalRefPct?.let { pct ->
        val sign = if (pct >= 0.0) "+" else "-"
        "$sign${"%.0f".format(abs(pct))}% vs 1.73 m² ref"
    }

    DomainCard(
        title = "Resting Metabolism & BSA",
        question = "How many calories does your body burn at complete rest?",
        state = data.state,
        source = "Profile height_m, weight_kg, age, and sex.",
        method = "Estimates Basal Metabolic Rate with Mifflin-St Jeor (1990) in cal/day and Body Surface Area with Mosteller (1987) in ft² and m², plus resting burn per square meter per hour.",
        citation = "Mifflin-St Jeor 1990 · Mosteller 1987",
        headline = data.bmrCalPerDay?.let { "%,d cal/d".format(it.roundToInt()) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = data.bsaFt2?.let {
                    "BSA ${fmt(it, 1)} ft² (${fmt(data.bsaM2, 2)} m²)"
                } ?: "resting baseline",
                dotColor = colors.chart,
                trailing = bsaNote,
            )
            BsaReferenceGauge(data)
            StatRow(
                listOf(
                    "bmr / hr" to (data.bmrCalPerHour?.let { "${fmt(it, 0)} cal" } ?: "—"),
                    "per lb / d" to (data.bmrCalPerLbDay?.let { "${fmt(it, 1)} cal" } ?: "—"),
                    "bsa ft²" to (data.bsaFt2?.let { fmt(it, 1) } ?: "—"),
                    "cal/m²/h" to (data.bmrPerM2PerHour?.let { fmt(it, 1) } ?: "—"),
                )
            )
            if (data.sexMidpointUsed) {
                CaveatText("Uses the midpoint of male and female Mifflin-St Jeor offsets because profile sex is set to Other or unset.")
            }
        }
    }
}

@Composable
fun BodyCompartmentsCard(data: BodyCompartmentsResult) {
    val colors = Obs.colors

    DomainCard(
        title = "Body Compartments",
        question = "How much of your weight is estimated as lean mass, body water, and fat?",
        state = data.state,
        source = "Profile height_m, weight_kg, age, and sex.",
        method = "Uses three standard body size equations: Boer (1984) for lean body mass, Watson (1980) for total body water, and Deurenberg (1991) for adult body fat percentage.",
        citation = "Boer 1984 · Watson 1980 · Deurenberg 1991",
        headline = data.leanMassLbs?.let { "${it.roundToInt()} lbs lean" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusLine(
                label = if (data.sexMidpointUsed) "sex midpoint equation estimates" else "clinical equation estimates",
                dotColor = colors.chart,
                trailing = data.totalBodyWaterLiters?.let { "TBW ${fmt(it, 1)} L" },
            )
            BodyCompartmentBars(data)
            StatRow(
                listOf(
                    "lean mass" to (data.leanMassLbs?.let { "${it.roundToInt()} lbs" } ?: "—"),
                    "lean %" to (data.leanMassPct?.let { "${fmt(it, 0)}%" } ?: "—"),
                    "water" to (data.totalBodyWaterGallons?.let { "${fmt(it, 1)} gal" } ?: "—"),
                    "fat est." to (data.deurenbergBodyFatPct?.let { "${fmt(it, 1)}%" } ?: "—"),
                )
            )
            CaveatText("Estimates from height, weight, age, and sex only, not a direct DEXA or bioimpedance scan.")
        }
    }
}
