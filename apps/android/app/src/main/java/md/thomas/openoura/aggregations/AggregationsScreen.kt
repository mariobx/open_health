package md.thomas.openoura.aggregations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsStat
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Readout
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.Segmented
import md.thomas.openoura.ui.Sheet
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtHours
import md.thomas.openoura.ui.obsCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class AggFilter(val label: String) {
    ALL("All"),
    LIVE("Live"),
    HEART("Heart"),
    ACTIVITY("Activity"),
    SLEEP("Sleep"),
    RHYTHM("Rhythm"),
    LINKS("Links"),
}

private enum class RhythmMetric(val label: String, val unit: String, val decimals: Int) {
    STEPS("Steps", "steps", 0),
    MILES("Miles", "mi", 1),
    SLEEP("Sleep", "h", 1),
    HRV("HRV", "ms", 0),
}

private val SYNC_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun formatUnixLocal(unix: Long?): String {
    if (unix == null || unix <= 0L) return "—"
    return try {
        Instant.ofEpochSecond(unix).atZone(ZoneId.systemDefault()).format(SYNC_FMT)
    } catch (_: Exception) {
        "—"
    }
}

private fun formatCompactSteps(steps: Double?): String {
    if (steps == null || !steps.isFinite()) return "—"
    return when {
        steps >= 10_000.0 -> "%.1fk".format(steps / 1000.0)
        else -> "%,d".format(steps.roundToInt())
    }
}

private fun formatSignedCoeff(v: Double?): String {
    if (v == null || !v.isFinite()) return "—"
    val sign = if (v >= 0.0) "+" else "-"
    return "$sign%.2f".format(abs(v))
}

private fun formatCompactInt(n: Long?): String {
    if (n == null) return "—"
    return when {
        n >= 1_000_000L -> "%.1fM".format(n / 1_000_000.0)
        n >= 10_000L -> "%.1fk".format(n / 1_000.0)
        else -> "%,d".format(n)
    }
}

/**
 * Aggregations hub in the Quiet Ink idiom: live ring stream telemetry, hourly & circadian HR,
 * 24h MET rhythm & intensity zones, sleep timing regularity, Mon–Sun weekday rhythm, autonomic
 * quadrant, US Imperial thermal drift (°F), and Pearson/Spearman cross-metric links.
 */
@Composable
fun AggregationsScreen(
    s: Summary,
    hourlyHrRaw: String?,
    quickRaw: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    var filter by remember { mutableStateOf(AggFilter.ALL) }
    var rhythmMetricIdx by remember { mutableIntStateOf(0) }

    val quickPayload = remember(quickRaw) { decodeQuickSummary(quickRaw) }
    val hourlyPayload = remember(hourlyHrRaw) { decodeHourlyHr(hourlyHrRaw) }
    val streams = remember(quickPayload) { buildSensorStreamBreakdown(quickPayload) }
    val heart = remember(hourlyPayload) { buildHourlyHrShowcase(hourlyPayload) }
    val activity = remember(s) { buildCircadianActivity(s) }
    val rhythm = remember(s) { buildDayOfWeekRhythm(s) }
    val sleep = remember(s) { buildSleepTimingShowcase(s) }
    val physiology = remember(s) { buildPhysiologyAndCorrelations(s) }

    fun show(section: AggFilter): Boolean = filter == AggFilter.ALL || filter == section

    Box(modifier.fillMaxSize()) {
        Sheet("Aggregations", onBack) {
            Column(Modifier.fillMaxSize()) {
                // Compact horizontal filter strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (tab in AggFilter.entries) {
                        val active = tab == filter
                        val shape = RoundedCornerShape(6.dp)
                        Text(
                            text = tab.label,
                            modifier = Modifier
                                .border(
                                    BorderStroke(1.dp, if (active) colors.ink2 else colors.rule),
                                    shape,
                                )
                                .background(
                                    if (active) colors.ink.copy(alpha = 0.08f) else colors.paper,
                                    shape,
                                )
                                .clickable { filter = tab }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                            color = if (active) colors.ink else colors.muted,
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (show(AggFilter.LIVE)) {
                        item(key = "live") {
                            LiveStreamsCard(streams = streams, latestBpm = heart.latestBpm)
                        }
                    }

                    if (show(AggFilter.HEART)) {
                        item(key = "heart") {
                            HourlyHeartCard(heart = heart)
                        }
                    }

                    if (show(AggFilter.ACTIVITY)) {
                        item(key = "activity") {
                            CircadianActivityCard(activity = activity)
                        }
                    }

                    if (show(AggFilter.SLEEP)) {
                        item(key = "sleep") {
                            SleepTimingCard(sleep = sleep)
                        }
                    }

                    if (show(AggFilter.RHYTHM)) {
                        item(key = "rhythm") {
                            DayOfWeekCard(
                                rhythm = rhythm,
                                selectedIdx = rhythmMetricIdx,
                                onSelectMetric = { rhythmMetricIdx = it },
                            )
                        }
                    }

                    if (show(AggFilter.LINKS)) {
                        item(key = "autonomic") {
                            AutonomicQuadrantCard(physiology = physiology)
                        }
                        item(key = "thermal") {
                            ThermalDriftCard(physiology = physiology)
                        }
                        item(key = "correlations") {
                            CorrelationsCard(correlations = physiology.correlations)
                        }
                    }
                }
            }
        }
    }
}

// ── 1. Live Sensor Streams Card (Day-1 Showcase) ─────────────────────────────────────────────

@Composable
private fun LiveStreamsCard(streams: SensorStreamBreakdown, latestBpm: Double?) {
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Rule("live ring streams")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Readout(
                value = formatCompactInt(streams.totalEvents.takeIf { it > 0L }),
                caption = "events",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = "${streams.streams.size}",
                caption = "streams",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = latestBpm?.let { "${fmt(it)} bpm" } ?: formatCompactInt(streams.decodedEvents),
                caption = if (latestBpm != null) "latest hr" else "decoded",
                accent = if (latestBpm != null) Obs.colors.good else Obs.colors.ink,
                modifier = Modifier.weight(1f),
            )
        }

        SensorStreamBars(breakdown = streams)

        if (streams.lastSyncUnix != null || streams.nextCursor != null || streams.deviceFirmware != null) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(Obs.colors.rule))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                streams.lastSyncUnix?.let { ObsStat("last sync", formatUnixLocal(it)) }
                streams.nextCursor?.let { ObsStat("ring cursor", "%,d".format(it)) }
                streams.decodedEvents?.let { ObsStat("decoded events", "%,d".format(it)) }
                streams.deviceFirmware?.let { ObsStat("firmware", it) }
            }
        }
    }
}

// ── 2. Hourly & Circadian Heart-Rate Card (Day-1 Showcase) ───────────────────────────────────

@Composable
private fun HourlyHeartCard(heart: HourlyHrShowcase) {
    val colors = Obs.colors
    val rangeText = if (heart.overallMin != null && heart.overallMax != null) {
        "${fmt(heart.overallMin)}–${fmt(heart.overallMax)}"
    } else {
        "—"
    }

    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("hourly heart rate")
            Text(
                text = "n=${heart.observedBinCount}h · ${heart.observedDayCount}d",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Readout(
                value = fmt(heart.latestBpm ?: heart.overallMedian),
                caption = if (heart.latestBpm != null) "latest bpm" else "median bpm",
                accent = if (heart.latestBpm != null) colors.good else colors.ink,
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = rangeText,
                caption = "min–max",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = formatCompactInt(heart.totalBeats.toLong().takeIf { it > 0L }),
                caption = "beats",
                modifier = Modifier.weight(1f),
            )
        }

        HourlyHrRangeChart(bins = heart.recentBins)

        if (heart.peakHour != null || heart.lowestHour != null || heart.overallMedian != null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                heart.overallMedian?.let { ObsStat("median hr", "${fmt(it)} bpm") }
                heart.peakHour?.let { h ->
                    val bpm = heart.circadianHours.getOrNull(h)?.medianBpm
                    ObsStat("peak hour", "%02d:00 (${fmt(bpm)} bpm)".format(h))
                }
                heart.lowestHour?.let { h ->
                    val bpm = heart.circadianHours.getOrNull(h)?.medianBpm
                    ObsStat("lowest hour", "%02d:00 (${fmt(bpm)} bpm)".format(h))
                }
            }
        }

        val populatedCircadianHours = heart.circadianHours.count { it.medianBpm != null }
        if (heart.observedDayCount >= 2 && populatedCircadianHours >= 2) {
            Rule("24h circadian hr · ${heart.observedDayCount}d")
            CircadianHrRangeChart(buckets = heart.circadianHours)
        }
    }
}

// ── 3. Circadian Activity & Intensity Zones Card ─────────────────────────────────────────────

@Composable
private fun CircadianActivityCard(activity: CircadianActivityShowcase) {
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("circadian activity")
            Text(
                text = "7d n=${activity.rolling7dDays}d",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Readout(
                value = if (activity.rolling7dDays > 0) formatCompactSteps(activity.rolling7dSteps) else "—",
                caption = "7d steps",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = if (activity.rolling7dDays > 0) "%.1f mi".format(activity.rolling7dMiles) else "—",
                caption = "7d miles",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = if (activity.rolling7dDays > 0) Units.fmtCal(activity.rolling7dActiveCal) else "—",
                caption = "7d active",
                modifier = Modifier.weight(1f),
            )
        }

        Rule("24h met · p25–p75 · n=${activity.profileDayCount}d")
        CircadianMetChart(buckets = activity.circadianHours)

        activity.peakActiveHour?.let { h ->
            val peakMet = activity.circadianHours.getOrNull(h)?.medianMet
            ObsStat("peak active hour", "%02d:00 (${"%.1f".format(peakMet ?: 0.0)} MET)".format(h))
        }

        Rule("daily zones · last ${activity.dailyIntensity.size}d")
        ActivityZonesStackedChart(days = activity.dailyIntensity)
    }
}

// ── 4. Sleep Timing & Regularity Card ────────────────────────────────────────────────────────

@Composable
private fun SleepTimingCard(sleep: SleepTimingShowcase) {
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("sleep timing")
            Text(
                text = "n=${sleep.nightCount} nights",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Readout(
                value = formatClockHour(sleep.medianBedHour),
                caption = "median bed",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = formatClockHour(sleep.medianWakeHour),
                caption = "median wake",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = fmtHours(sleep.avgInBedH),
                caption = "avg in bed",
                modifier = Modifier.weight(1f),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ObsStat(
                "bedtime regularity (MAD)",
                sleep.bedtimeMadMin?.let { "±${it.roundToInt()}m" } ?: "—",
            )
            ObsStat(
                "wake regularity (MAD)",
                sleep.wakeMadMin?.let { "±${it.roundToInt()}m" } ?: "—",
            )
        }

        SleepTimingBarsChart(showcase = sleep)
    }
}

// ── 5. Day-of-Week Rhythm Card ───────────────────────────────────────────────────────────────

@Composable
private fun DayOfWeekCard(
    rhythm: DayOfWeekShowcase,
    selectedIdx: Int,
    onSelectMetric: (Int) -> Unit,
) {
    val activeMetric = RhythmMetric.entries.getOrElse(selectedIdx) { RhythmMetric.STEPS }
    val valueOf: (WeekdayBucket) -> Double? = when (activeMetric) {
        RhythmMetric.STEPS -> { b -> b.avgSteps }
        RhythmMetric.MILES -> { b -> b.avgDistanceMi }
        RhythmMetric.SLEEP -> { b -> b.avgInBedH }
        RhythmMetric.HRV -> { b -> b.avgHrvMs }
    }
    val totalObserved = when (activeMetric) {
        RhythmMetric.STEPS -> rhythm.buckets.sumOf { it.stepsCount }
        RhythmMetric.MILES -> rhythm.buckets.sumOf { it.distanceCount }
        RhythmMetric.SLEEP -> rhythm.buckets.sumOf { it.inBedCount }
        RhythmMetric.HRV -> rhythm.buckets.sumOf { it.hrvCount }
    }

    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("day-of-week rhythm")
            Text(
                text = "n=${totalObserved}d",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }

        Segmented(
            options = RhythmMetric.entries.map { it.label },
            selectedIndex = selectedIdx.coerceIn(0, RhythmMetric.entries.lastIndex),
            onSelect = onSelectMetric,
        )

        DayOfWeekBarsChart(
            buckets = rhythm.buckets,
            unit = activeMetric.unit,
            decimals = activeMetric.decimals,
            valueOf = valueOf,
        )

        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Obs.colors.rule))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ObsStat(
                "steps · wkday / wkend",
                "${formatCompactSteps(rhythm.weekdayAvgSteps)} / ${formatCompactSteps(rhythm.weekendAvgSteps)}",
            )
            ObsStat(
                "in bed · wkday / wkend",
                "${fmtHours(rhythm.weekdayAvgSleepH)} / ${fmtHours(rhythm.weekendAvgSleepH)}",
            )
            ObsStat(
                "hrv · wkday / wkend",
                "${fmt(rhythm.weekdayAvgHrv)} / ${fmt(rhythm.weekendAvgHrv)} ms",
            )
        }
    }
}

// ── 6. Autonomic Quadrant Card ───────────────────────────────────────────────────────────────

@Composable
private fun AutonomicQuadrantCard(physiology: PhysiologyShowcase) {
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("autonomic quadrant")
            Text(
                text = "n=${physiology.autonomicPoints.size}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Readout(
                value = physiology.medianRhr?.let { "${fmt(it)} bpm" } ?: "—",
                caption = "median rhr",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = physiology.medianHrv?.let { "${fmt(it)} ms" } ?: "—",
                caption = "median hrv",
                modifier = Modifier.weight(1f),
            )
        }

        AutonomicQuadrantChart(
            points = physiology.autonomicPoints,
            medianRhr = physiology.medianRhr,
            medianHrv = physiology.medianHrv,
        )
    }
}

// ── 7. Thermal Drift Card (°F) ───────────────────────────────────────────────────────────────

@Composable
private fun ThermalDriftCard(physiology: PhysiologyShowcase) {
    val rangeText = if (physiology.minTempF != null && physiology.maxTempF != null) {
        "%.1f–%.1f°F".format(physiology.minTempF, physiology.maxTempF)
    } else {
        "—"
    }
    val latestDelta = physiology.thermalPoints.lastOrNull()?.deltaF
    val latestDeltaStr = latestDelta?.let {
        val sign = if (it >= 0.0) "+" else "-"
        "$sign%.1f°F".format(abs(it))
    } ?: "—"

    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("thermal drift (°f)")
            Text(
                text = "n=${physiology.thermalPoints.size}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Readout(
                value = physiology.medianTempF?.let { "%.1f°F".format(it) } ?: "—",
                caption = "median",
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = latestDeltaStr,
                caption = "latest Δ",
                accent = when {
                    latestDelta == null -> Obs.colors.ink
                    latestDelta >= 0.5 -> Obs.colors.bad
                    else -> Obs.colors.ink
                },
                modifier = Modifier.weight(1f),
            )
            Readout(
                value = rangeText,
                caption = "range",
                modifier = Modifier.weight(1f),
            )
        }

        ThermalDriftBarsChart(points = physiology.thermalPoints)
    }
}

// ── 8. Cross-Metric Correlations Card (Pearson r & Spearman ρ) ───────────────────────────────

@Composable
private fun CorrelationsCard(correlations: List<CorrelationPair>) {
    val colors = Obs.colors
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Rule("cross-metric links · min n=5")

        correlations.forEachIndexed { idx, pair ->
            if (idx > 0) {
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule.copy(alpha = 0.6f)))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = pair.label,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (pair.sufficientData) {
                        val badgeColor = when (pair.strength) {
                            "strong" -> colors.ink
                            "moderate" -> colors.ink2
                            else -> colors.muted
                        }
                        Text(
                            text = "${pair.strength} · n=${pair.nPairs}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = if (pair.strength == "strong") FontWeight.Medium else FontWeight.Normal,
                            color = badgeColor,
                        )
                    } else {
                        Text(
                            text = "Need 5+ paired days (n=${pair.nPairs})",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            textAlign = TextAlign.End,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = pair.detail,
                        fontFamily = Obs.prose,
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                    if (pair.sufficientData) {
                        Text(
                            text = "r ${formatSignedCoeff(pair.pearsonR)} · ρ ${formatSignedCoeff(pair.spearmanRho)}",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = colors.ink2,
                        )
                    }
                }
            }
        }
    }
}

private val RESEARCH_FILTERS = listOf("All", "Cardio", "Live", "Sports", "Circadian", "Sleep")

/**
 * Dedicated Research Lab destination opened from the Data Hub tile: showcases all 7
 * peer-reviewed raw-sensor and longitudinal models (Poincaré HRV + Baevsky SI, continuous
 * skin temp °F, battery drain forecast, Plews ln(RMSSD) SWC, Gabbett EWMA ACWR, Refinetti
 * 24h Cosinor + IS/IV, and Phillips SRI + Social Jetlag).
 */
@Composable
fun ResearchLabScreen(
    s: Summary,
    telemetry: RawRingTelemetry,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    var selectedFilter by remember { mutableStateOf("All") }
    val bundle = remember(s, telemetry) { buildResearchLab(s, telemetry) }

    Sheet("Research Lab", onBack) {
        Column(modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (tab in RESEARCH_FILTERS) {
                    val active = tab == selectedFilter
                    Text(
                        text = tab,
                        modifier = Modifier
                            .background(
                                if (active) colors.ink else colors.paper,
                                RoundedCornerShape(6.dp),
                            )
                            .border(
                                BorderStroke(1.dp, if (active) colors.ink else colors.rule),
                                RoundedCornerShape(6.dp),
                            )
                            .clickable { selectedFilter = tab }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        color = if (active) colors.paper else colors.ink2,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    ResearchLabCards(
                        bundle = bundle,
                        categoryFilter = selectedFilter,
                    )
                }
            }
        }
    }
}
