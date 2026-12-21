package md.thomas.openoura.trends

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.WidgetMetadataBatchC
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsStat
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.Segmented
import md.thomas.openoura.ui.Sheet
import md.thomas.openoura.ui.obsCard
import kotlin.math.roundToInt

/**
 * Full Trends hub in the Quiet Ink idiom backed by [SummaryTrendAdapter], [LayeredTrendChart]
 * with prominent window Average line, and 1-tap [AllTimeGraphDialog] full-history explorer.
 */
@Composable
fun TrendsScreen(
    s: Summary,
    initialMetric: TrendMetric = TrendMetric.HRV,
    onBack: () -> Unit,
) {
    val colors = Obs.colors
    var selectedMetric by remember(initialMetric) { mutableStateOf(initialMetric) }
    var selectedRange by remember { mutableStateOf(TrendTimeRange.DAYS_30) }
    var showDeviationMode by remember { mutableStateOf(false) }
    var sleepReducer by remember { mutableStateOf(SleepDailyReducer.OVERLAP_MERGED_SUM) }
    var allTimeOpen by remember { mutableStateOf(false) }

    val bundlesByMetric = remember(s, selectedRange, sleepReducer) {
        TrendMetric.entries.associateWith { metric ->
            SummaryTrendAdapter.buildBundle(
                summary = s,
                metric = metric,
                range = selectedRange,
                sleepReducer = sleepReducer,
            )
        }
    }
    val bundle = bundlesByMetric.getValue(selectedMetric)
    val allTimeSeries = remember(s, selectedMetric, sleepReducer) {
        WidgetMetadataBatchC.buildTrendInspector(s, selectedMetric, sleepReducer)
    }
    val latestObservedPoint = bundle.points.lastOrNull()
    val latestBaselinePoint = remember(bundle) {
        bundle.baselinePoints.lastOrNull { it.observed != null }
    }

    Sheet("Trends", onBack) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // ── 1. Metric Selector Strip ─────────────────────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (metric in TrendMetric.entries) {
                    val active = metric == selectedMetric
                    val shape = RoundedCornerShape(6.dp)
                    Text(
                        text = metric.title,
                        modifier = Modifier
                            .border(
                                BorderStroke(1.dp, if (active) colors.ink2 else colors.rule),
                                shape,
                            )
                            .background(
                                if (active) colors.ink.copy(alpha = 0.08f) else colors.paper,
                                shape,
                            )
                            .clickable { selectedMetric = metric }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        color = if (active) colors.ink else colors.muted,
                    )
                }
            }

            // ── 2. Selected Metric Header + Full-Screen All-Time Inspector Button ────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ObsTag(selectedMetric.group.title)
                    Text(
                        text = selectedMetric.title,
                        fontFamily = Obs.serif,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                    Text(
                        text = compactMetricCaption(selectedMetric),
                        fontFamily = Obs.prose,
                        fontSize = 13.sp,
                        color = colors.ink2,
                    )
                }

                Column(
                    modifier = Modifier.padding(start = 10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "Avg ${selectedMetric.formatValue(bundle.coverage.observedDayMean)}",
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.chart,
                    )
                    val pillShape = RoundedCornerShape(6.dp)
                    Text(
                        text = "↗ All time",
                        modifier = Modifier
                            .clip(pillShape)
                            .background(colors.paper)
                            .border(BorderStroke(0.9.dp, colors.rule), pillShape)
                            .clickable(role = Role.Button) { allTimeOpen = true }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.link,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // ── 3. Time Range Selector & Resolved Calendar Boundaries ────────────────────────
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Segmented(
                    options = TrendTimeRange.entries.map { it.shortLabel },
                    selectedIndex = TrendTimeRange.entries.indexOf(selectedRange),
                    onSelect = { selectedRange = TrendTimeRange.entries[it] },
                )
                Text(
                    text = "${bundle.window.startDate} to ${bundle.window.endDate} (${bundle.window.inclusiveDays}d)",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }

            // ── 4. Raw + Reference Band vs Signed Deviation Mode Toggle ──────────────────────
            Segmented(
                options = listOf("Raw + P25 to P75", "Offset vs 14d base"),
                selectedIndex = if (showDeviationMode) 1 else 0,
                onSelect = { showDeviationMode = it == 1 },
            )

            // ── 5. Explicit Multi-Session Sleep Reducer Control (Sleep Duration Only) ────────
            if (selectedMetric == TrendMetric.SLEEP_DURATION) {
                Column(
                    modifier = Modifier.fillMaxWidth().obsCard(padding = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ObsTag("sleep session policy")
                    Segmented(
                        options = SleepDailyReducer.entries.map { it.label },
                        selectedIndex = SleepDailyReducer.entries.indexOf(sleepReducer),
                        onSelect = { sleepReducer = SleepDailyReducer.entries[it] },
                    )
                }

                val inspectedSleepDay = remember(s, bundle) {
                    val windowDaysDesc = bundle.points.map { it.localDay }.asReversed()
                    windowDaysDesc.firstOrNull { d ->
                        SummaryTrendAdapter.sleepNightsForDay(s, d).size > 1
                    } ?: windowDaysDesc.firstOrNull()
                }
                if (inspectedSleepDay != null) {
                    SleepSessionsBarView(
                        nights = s.nights,
                        day = inspectedSleepDay,
                        reducer = sleepReducer,
                        allTimeSeries = allTimeSeries,
                    )
                }
            }

            // ── 6. Evidence-Bounded Trend Chart with Average Line & All-Time Zoom ────────────
            LayeredTrendChart(
                bundle = bundle,
                showDeviationMode = showDeviationMode,
                allTimeSeries = allTimeSeries,
            )

            // ── 7. Key Statistics Card (Tappable to open Full All-Time Inspector) ────────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .obsCard()
                    .clickable { allTimeOpen = true },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Rule("window statistics")
                ObsStat(
                    label = "latest",
                    value = selectedMetric.formatValue(latestObservedPoint?.value),
                )
                ObsStat(
                    label = "Avg (window)",
                    value = selectedMetric.formatValue(bundle.coverage.observedDayMean),
                    accent = colors.chart,
                )
                ObsStat(
                    label = "prior 14d median",
                    value = selectedMetric.formatValue(latestBaselinePoint?.baselineMedian),
                )
                ObsStat(
                    label = "typical 14d spread",
                    value = when {
                        latestBaselinePoint == null || latestBaselinePoint.mad == null -> "n/a"
                        latestBaselinePoint.zeroSpread -> "0 (steady)"
                        else -> selectedMetric.formatValue(latestBaselinePoint.mad)
                    },
                )
                ObsStat(
                    label = "shift vs baseline",
                    value = when {
                        latestBaselinePoint == null -> "n/a"
                        latestBaselinePoint.zeroSpread -> "no spread"
                        latestBaselinePoint.robustZ != null -> {
                            val z = latestBaselinePoint.robustZ
                            val sign = if (z >= 0.0) "+" else ""
                            "$sign${"%.2f".format(z)}z (n = ${latestBaselinePoint.sampleCount})"
                        }
                        else -> "need 5+ days (have ${latestBaselinePoint.sampleCount})"
                    },
                )
                ObsStat(
                    label = "recorded days",
                    value = "${bundle.coverage.observedDays}/${bundle.coverage.eligibleDays} days (${(bundle.coverage.coverageRatio * 100.0).roundToInt()}%)",
                )
                Text(
                    text = "Prior 14 day baseline needs 5+ prior days; missing days stay blank and never count as zero.",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }

            // ── 8. Active Discovery Markers ──────────────────────────────────────────────────
            Rule("notable shifts")
            if (bundle.discoveries.isEmpty()) {
                EmptyNote("No unusual jumps or drops outside your normal 14 day range in this window.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (marker in bundle.discoveries.asReversed()) {
                        val accent = assessmentColor(marker.assessment, colors)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .obsCard(padding = 12.dp)
                                .clickable { allTimeOpen = true },
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = marker.direction.symbol,
                                        fontFamily = Obs.mono,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = accent,
                                    )
                                    ObsTag(marker.assessment.label, color = accent)
                                }
                                Text(
                                    text = marker.day.toString(),
                                    fontFamily = Obs.mono,
                                    fontSize = 11.sp,
                                    color = colors.ink2,
                                )
                            }
                            Text(
                                text = marker.label,
                                fontFamily = Obs.prose,
                                fontSize = 12.sp,
                                color = colors.ink,
                            )
                            Text(
                                text = "prior n = ${marker.sampleCount} · ${marker.referenceInterval}",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = colors.muted,
                            )
                        }
                    }
                }
            }

            // ── 9. Recovery Contributor Groups (Presentation Grouping Only) ──────────────────
            Rule("contributor groups")
            Text(
                text = "Grouped by body system for quick switching, not combined into a hidden score.",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = colors.muted,
            )
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (group in RecoveryContributorGroup.entries) {
                    val metricsInGroup = TrendMetric.entries.filter { it.group == group }
                    Column(
                        modifier = Modifier.fillMaxWidth().obsCard(padding = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ObsTag(group.title)
                        for (m in metricsInGroup) {
                            val mb = bundlesByMetric.getValue(m)
                            val isSelected = m == selectedMetric
                            val latestStr = m.formatValue(mb.points.lastOrNull()?.value)
                            val avgStr = m.formatValue(mb.coverage.observedDayMean)
                            val covStr = "${mb.coverage.observedDays}/${mb.coverage.eligibleDays}d"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (isSelected) colors.ink.copy(alpha = 0.06f) else colors.paper,
                                        RoundedCornerShape(6.dp),
                                    )
                                    .clickable {
                                        if (isSelected) {
                                            allTimeOpen = true
                                        } else {
                                            selectedMetric = m
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = m.title,
                                    fontFamily = Obs.mono,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                    color = if (isSelected) colors.ink else colors.ink2,
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = "Avg $avgStr",
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    color = colors.muted,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = latestStr,
                                    fontFamily = Obs.mono,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = covStr,
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    color = colors.muted,
                                )
                            }
                        }
                    }
                }
            }

            // ── 10. Provenance Legend ────────────────────────────────────────────────────────
            ProvenanceLegend(
                provenances = setOf(
                    DataProvenance.MEASURED_STORED,
                    DataProvenance.STORED_DERIVED,
                    DataProvenance.LOCALLY_DERIVED,
                    DataProvenance.GEOMETRIC_GUIDE,
                ),
            )
        }
    }

    if (allTimeOpen) {
        AllTimeGraphDialog(
            data = allTimeSeries,
            onDismiss = { allTimeOpen = false },
        )
    }
}

/**
 * Drop-in replacement for `Route.Vital(kind)` opening [TrendsScreen] directly on the
 * corresponding [TrendMetric].
 */
@Composable
fun LayeredVitalTrendView(
    s: Summary,
    kind: VitalKind,
    onBack: () -> Unit,
) {
    TrendsScreen(
        s = s,
        initialMetric = SummaryTrendAdapter.fromVitalKind(kind),
        onBack = onBack,
    )
}

private fun compactMetricCaption(metric: TrendMetric): String = when (metric) {
    TrendMetric.HRV -> "Nightly heartbeat bounce (HRV in ms). Higher than your 14 day band points to better recovery."
    TrendMetric.RESTING_HR -> "Nightly resting heart rate in bpm. Lower than your 14 day band points to easier recovery."
    TrendMetric.SLEEP_DURATION -> "Daily sleep hours grouped by morning wake date."
    TrendMetric.POST_ONSET_AWAKE -> "Minutes spent awake in the middle of the night after first falling asleep."
    TrendMetric.SKIN_TEMP -> "Nightly average finger skin temperature in °F."
    TrendMetric.BLOOD_OXYGEN -> "Nightly average finger blood oxygen percentage (SpO2)."
    TrendMetric.STEPS -> "Total steps counted each calendar day."
    TrendMetric.DISTANCE -> "Estimated daily walking and running distance in miles."
    TrendMetric.ACTIVE_CALORIES -> "Estimated daily calories burned through movement."
}
