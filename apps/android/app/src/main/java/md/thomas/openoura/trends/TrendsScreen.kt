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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * Full Trends hub in the Quiet Ink idiom backed by the clean-room evidence-bounded
 * [SummaryTrendAdapter] and 10-layer [LayeredTrendChart].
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

            // ── 2. Selected Metric Header ────────────────────────────────────────────────────
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ObsTag(selectedMetric.group.title)
                Text(
                    text = selectedMetric.title,
                    fontFamily = Obs.serif,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
                Text(
                    text = selectedMetric.caption,
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = colors.ink2,
                )
            }

            // ── 3. Time Range Selector & Resolved Calendar Boundaries ────────────────────────
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Segmented(
                    options = TrendTimeRange.entries.map { it.shortLabel },
                    selectedIndex = TrendTimeRange.entries.indexOf(selectedRange),
                    onSelect = { selectedRange = TrendTimeRange.entries[it] },
                )
                Text(
                    text = "Resolved window: ${bundle.window.startDate} → ${bundle.window.endDate} (${bundle.window.inclusiveDays} calendar days)",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }

            // ── 4. Raw + Reference Band vs Signed Deviation Mode Toggle ──────────────────────
            Segmented(
                options = listOf("Raw + P25–P75", "Deviation (v − base)"),
                selectedIndex = if (showDeviationMode) 1 else 0,
                onSelect = { showDeviationMode = it == 1 },
            )

            // ── 5. Explicit Multi-Session Sleep Reducer Control (Sleep Duration Only) ────────
            if (selectedMetric == TrendMetric.SLEEP_DURATION) {
                Column(
                    modifier = Modifier.fillMaxWidth().obsCard(padding = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ObsTag("daily sleep reduction policy")
                    Segmented(
                        options = SleepDailyReducer.entries.map { it.label },
                        selectedIndex = SleepDailyReducer.entries.indexOf(sleepReducer),
                        onSelect = { sleepReducer = SleepDailyReducer.entries[it] },
                    )
                    Text(
                        text = sleepReducer.description,
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        color = colors.muted,
                    )
                }

                // Highlight the most recent multi-session sleep day in the window (or latest sleep day).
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
                    )
                }
            }

            // ── 6. 10-Layer Evidence-Bounded Trend Chart ─────────────────────────────────────
            LayeredTrendChart(
                bundle = bundle,
                showDeviationMode = showDeviationMode,
            )

            // ── 7. Key Statistics Card ───────────────────────────────────────────────────────
            Column(
                modifier = Modifier.fillMaxWidth().obsCard(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Rule("window statistics")
                ObsStat(
                    label = "latest",
                    value = selectedMetric.formatValue(latestObservedPoint?.value),
                )
                ObsStat(
                    label = "observed-day mean",
                    value = selectedMetric.formatValue(bundle.coverage.observedDayMean),
                )
                ObsStat(
                    label = "prior 14d median",
                    value = selectedMetric.formatValue(latestBaselinePoint?.baselineMedian),
                )
                ObsStat(
                    label = "prior 14d MAD",
                    value = when {
                        latestBaselinePoint == null || latestBaselinePoint.mad == null -> "—"
                        latestBaselinePoint.zeroSpread -> "0 (zero spread)"
                        else -> selectedMetric.formatValue(latestBaselinePoint.mad)
                    },
                )
                ObsStat(
                    label = "robust z",
                    value = when {
                        latestBaselinePoint == null -> "—"
                        latestBaselinePoint.zeroSpread -> "— (zero spread)"
                        latestBaselinePoint.robustZ != null -> {
                            val z = latestBaselinePoint.robustZ
                            val sign = if (z >= 0.0) "+" else ""
                            "$sign${"%.2f".format(z)} (n = ${latestBaselinePoint.sampleCount})"
                        }
                        else -> "— (n = ${latestBaselinePoint.sampleCount}, need ≥5)"
                    },
                )
                ObsStat(
                    label = "coverage",
                    value = "${bundle.coverage.observedDays}/${bundle.coverage.eligibleDays} days (${(bundle.coverage.coverageRatio * 100.0).roundToInt()}%)",
                )
                Text(
                    text = bundle.activePolicyNote,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = colors.muted,
                )
            }

            // ── 8. Active Discovery Markers ──────────────────────────────────────────────────
            Rule("independent discoveries")
            if (bundle.discoveries.isEmpty()) {
                EmptyNote(
                    "No days exceeded |robust z| ≥ 1.5 against the prior 14-day personal median in this window."
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (marker in bundle.discoveries.asReversed()) {
                        val accent = assessmentColor(marker.assessment, colors)
                        Column(
                            modifier = Modifier.fillMaxWidth().obsCard(padding = 12.dp),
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
            Rule("recovery contributor groups")
            Text(
                text = "Presentation grouping only — not weighted score arithmetic.",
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
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            ObsTag(group.title)
                            Text(
                                text = group.subtitle,
                                fontFamily = Obs.prose,
                                fontSize = 12.sp,
                                color = colors.muted,
                            )
                        }
                        for (m in metricsInGroup) {
                            val mb = bundlesByMetric.getValue(m)
                            val isSelected = m == selectedMetric
                            val latestStr = m.formatValue(mb.points.lastOrNull()?.value)
                            val covStr = "${mb.coverage.observedDays}/${mb.coverage.eligibleDays}d"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (isSelected) colors.ink.copy(alpha = 0.06f) else colors.paper,
                                        RoundedCornerShape(6.dp),
                                    )
                                    .clickable { selectedMetric = m }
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
                                    text = latestStr,
                                    fontFamily = Obs.mono,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink,
                                )
                                Spacer(Modifier.width(10.dp))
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
