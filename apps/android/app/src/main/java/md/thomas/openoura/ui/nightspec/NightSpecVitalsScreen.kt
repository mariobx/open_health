package md.thomas.openoura.ui.nightspec

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.AllTimePoint
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.Sparkline
import md.thomas.openoura.ui.SummaryViewModel
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt

private val TABULAR = TextStyle(fontFeatureSettings = "tnum")

/**
 * Night Spec Tab 2 (`Vitals`) matching `vitals/platform/view` in `ui-catalog-neutral.md`:
 * - `"Customize Vitals"` reorderable section mode persisted atomically to
 *   `filesDir/nightspec-vitals-order.json` with `Move up`, `Move down`, `Position X of Y`,
 *   `Reset`, `Done`, and `"Discard changes?"` confirmation dialog.
 * - 7 Vitals sections:
 *   1. Readiness with the exact 3 contributor groups (`Recovery`, `Sleep`, `Body balance`)
 *   2. Sleep (`SleepHypnogramHeader`, `SleepDetailChart`, `SleepStageDurationChart`, `NightlyMovementsChartBars`)
 *   3. Activity (96-bucket intensity + strict `Uncalibrated / Raw Step Features Recorded` badge)
 *   4. Daytime Heart Rate & Restorative Time (`#2E5C90` grid, `#556FCBFF` sticks)
 *   5. Blood Oxygen & Breathing (honest `Uncalibrated` badge on SpO2)
 *   6. Body Temperature (7-stop ramp)
 *   7. Symptom Radar & Daytime Stress / Resilience (honest `"Calibrating (Day X of 14)"` progress arcs)
 */
@Composable
fun NightSpecVitalsScreen(
    vm: SummaryViewModel,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    syncPhaseText: String,
    onToggleClassic: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPillar: (NightSpecPillar, String?) -> Unit,
    modifier: Modifier = Modifier,
    selectedDayOverride: String? = null,
    onSelectedDayChange: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val summary = vm.summary
    var localSelectedDay by remember { mutableStateOf<String?>(null) }
    val effectiveSelectedDay = selectedDayOverride ?: localSelectedDay
    val updateSelectedDay: (String) -> Unit = { day ->
        localSelectedDay = day
        onSelectedDayChange?.invoke(day)
    }

    var savedOrder by remember { mutableStateOf(NightSpecVitalsOrderStore.load(context)) }
    var customizing by remember { mutableStateOf(false) }
    var draftOrder by remember { mutableStateOf(savedOrder) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var activeModalSeries by remember { mutableStateOf<AllTimeSeriesData?>(null) }

    fun requestExitCustomize() {
        if (draftOrder != savedOrder) {
            showDiscardDialog = true
        } else {
            customizing = false
        }
    }

    BackHandler(enabled = customizing) {
        requestExitCustomize()
    }

    val cardCtx = remember(summary, vm.hourlyHrRaw, vm.quickRaw, vm.livePulse, vm.rawTelemetry, vm.rawEvents) {
        CardContext(
            summary = summary ?: Summary(),
            hourlyHrRaw = vm.hourlyHrRaw,
            quickRaw = vm.quickRaw,
            livePulse = vm.livePulse,
            telemetry = vm.rawTelemetry,
            events = vm.rawEvents,
        )
    }
    val nowHour = remember { LocalTime.now().hour }
    val snap = remember(cardCtx, effectiveSelectedDay, nowHour) {
        buildNightSpecSnapshot(cardCtx, selectedDay = effectiveSelectedDay, nowHour = nowHour)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(NightSpecPalette.backdropBrush()),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "vitals_top_bar") {
            NightSpecTopBar(
                title = if (customizing) "Customize Vitals" else "Vitals",
                syncBusy = syncBusy,
                recentlySynced = recentlySynced,
                syncPhaseText = syncPhaseText,
                batteryPct = snap.batteryPct,
                onToggleClassic = onToggleClassic,
                onOpenSettings = onOpenSettings,
                selectedDay = if (customizing) null else snap.selectedDay,
                availableDays = snap.availableDays,
                onSelectDay = if (customizing) null else updateSelectedDay,
            )
        }

        item(key = "customize_vitals_toolbar") {
            val btnShape = RoundedCornerShape(10.dp)
            if (!customizing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${savedOrder.size} sections · Reorder",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = NightSpecPalette.GrayLightest,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Customize Vitals",
                        modifier = Modifier
                            .clip(btnShape)
                            .background(NightSpecPalette.NightSpecSurfaceSlate)
                            .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), btnShape)
                            .clickable(role = Role.Button) {
                                draftOrder = savedOrder
                                customizing = true
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = NightSpecPalette.LightBlue,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Cancel",
                            modifier = Modifier
                                .clip(btnShape)
                                .background(NightSpecPalette.GrayDark)
                                .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), btnShape)
                                .clickable(role = Role.Button, onClick = ::requestExitCustomize)
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = NightSpecPalette.WarmOffWhite,
                        )
                        Text(
                            text = "Reset",
                            modifier = Modifier
                                .clip(btnShape)
                                .background(NightSpecPalette.GrayDark)
                                .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), btnShape)
                                .clickable(role = Role.Button) {
                                    draftOrder = NightSpecVitalsSection.defaultOrder()
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = NightSpecPalette.Amber,
                        )
                    }

                    Text(
                        text = "Done",
                        modifier = Modifier
                            .clip(btnShape)
                            .background(NightSpecPalette.LightBlue)
                            .clickable(role = Role.Button) {
                                val clean = NightSpecVitalsOrderStore.sanitizeOrder(draftOrder)
                                NightSpecVitalsOrderStore.save(context, clean)
                                savedOrder = clean
                                customizing = false
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = NightSpecPalette.CanvasBlack,
                    )
                }
            }
        }

        if (customizing) {
            items(
                items = draftOrder,
                key = { "reorder:${it.id}" },
            ) { section ->
                val idx = draftOrder.indexOf(section)
                val total = draftOrder.size
                val canUp = idx > 0
                val canDown = idx < total - 1
                val btnShape = RoundedCornerShape(8.dp)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nightSpecCard(padding = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "Position ${idx + 1} of $total",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = NightSpecPalette.LightBlue,
                            style = TABULAR,
                        )
                        Text(
                            text = section.title,
                            fontFamily = Obs.prose,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = NightSpecPalette.CoolOffWhite,
                        )
                        Text(
                            text = section.subtitle,
                            fontFamily = Obs.prose,
                            fontSize = 12.sp,
                            color = NightSpecPalette.GrayLightest,
                        )
                    }

                    Spacer(Modifier.width(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(btnShape)
                                .background(NightSpecPalette.NightSpecSurfaceElevated)
                                .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), btnShape)
                                .semantics { contentDescription = "Move up" }
                                .then(
                                    if (canUp) Modifier.clickable(role = Role.Button) {
                                        draftOrder = NightSpecVitalsOrderStore.moveUp(draftOrder, idx)
                                    } else Modifier
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "▲",
                                fontFamily = Obs.mono,
                                fontSize = 12.sp,
                                color = if (canUp) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLight.copy(alpha = 0.35f),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(btnShape)
                                .background(NightSpecPalette.NightSpecSurfaceElevated)
                                .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), btnShape)
                                .semantics { contentDescription = "Move down" }
                                .then(
                                    if (canDown) Modifier.clickable(role = Role.Button) {
                                        draftOrder = NightSpecVitalsOrderStore.moveDown(draftOrder, idx)
                                    } else Modifier
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "▼",
                                fontFamily = Obs.mono,
                                fontSize = 12.sp,
                                color = if (canDown) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLight.copy(alpha = 0.35f),
                            )
                        }
                    }
                }
            }
        } else {
            items(
                items = savedOrder,
                key = { "vital:${it.id}" },
            ) { section ->
                when (section) {
                    NightSpecVitalsSection.READINESS -> VitalsReadinessSection(
                        snap = snap,
                        onOpenDetail = { onOpenPillar(NightSpecPillar.READINESS, snap.selectedDay) },
                        onOpenHistory = {
                            summary?.let { s ->
                                activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.HRV)
                            }
                        },
                    )

                    NightSpecVitalsSection.SLEEP -> VitalsSleepSection(
                        snap = snap,
                        onOpenDetail = { onOpenPillar(NightSpecPillar.SLEEP, snap.selectedDay) },
                        onOpenHistory = {
                            summary?.let { s ->
                                activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION)
                            }
                        },
                    )

                    NightSpecVitalsSection.ACTIVITY -> VitalsActivitySection(
                        snap = snap,
                        onOpenDetail = { onOpenPillar(NightSpecPillar.ACTIVITY, snap.selectedDay) },
                        onOpenHistory = {
                            summary?.let { s ->
                                activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.ACTIVE_CALORIES)
                            }
                        },
                    )

                    NightSpecVitalsSection.DAYTIME_HR -> VitalsDaytimeHrSection(
                        snap = snap,
                        onOpenHistory = {
                            summary?.let { s ->
                                activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR)
                            }
                        },
                    )

                    NightSpecVitalsSection.OXYGEN_BREATHING -> VitalsOxygenBreathingSection(
                        snap = snap,
                        onOpenBreathHistory = {
                            summary?.let { s ->
                                activeModalSeries = SummaryAllTimeSeries.breathRate(s)
                            }
                        },
                        onOpenSpo2History = {
                            summary?.let { s ->
                                val pts = s.nightlySeries { n -> n.spo2Mean?.takeIf { it in 70.0..100.0 } }
                                    .map { dv -> AllTimePoint(dv.date, dv.value, String.format(Locale.US, "%.1f%%", dv.value)) }
                                if (pts.isNotEmpty()) {
                                    activeModalSeries = AllTimeSeriesData(
                                        title = "Blood Oxygen All Time (Uncalibrated)",
                                        unit = "%",
                                        points = pts,
                                        higherIsBetter = true,
                                    )
                                }
                            }
                        },
                    )

                    NightSpecVitalsSection.BODY_TEMPERATURE -> VitalsTemperatureSection(
                        snap = snap,
                        onOpenHistory = {
                            summary?.let { s ->
                                activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.SKIN_TEMP)
                            }
                        },
                    )

                    NightSpecVitalsSection.SYMPTOM_STRESS -> VitalsSymptomStressSection(snap = snap)
                }
            }
        }
    }

    // Discard confirmation dialog matching `vitals/platform/view` strings
    if (showDiscardDialog) {
        val btnShape = RoundedCornerShape(8.dp)
        Dialog(onDismissRequest = { showDiscardDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(padding = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Discard changes?",
                    fontFamily = Obs.prose,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = NightSpecPalette.CoolOffWhite,
                )
                Text(
                    text = "Your changes to the section order have not been saved.",
                    fontFamily = Obs.prose,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = NightSpecPalette.GrayLightest,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Text(
                        text = "Cancel",
                        modifier = Modifier
                            .clip(btnShape)
                            .background(NightSpecPalette.GrayDark)
                            .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), btnShape)
                            .clickable(role = Role.Button) { showDiscardDialog = false }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = NightSpecPalette.WarmOffWhite,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Discard",
                        modifier = Modifier
                            .clip(btnShape)
                            .background(NightSpecPalette.Coral)
                            .clickable(role = Role.Button) {
                                showDiscardDialog = false
                                draftOrder = savedOrder
                                customizing = false
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = NightSpecPalette.CanvasBlack,
                    )
                }
            }
        }
    }

    activeModalSeries?.let { modalData ->
        AllTimeGraphDialog(
            data = modalData,
            onDismiss = { activeModalSeries = null },
        )
    }
}

@Composable
private fun VitalsReadinessSection(
    snap: NightSpecSnapshot,
    onOpenDetail: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val readiness = snap.readiness
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeaderRow(
            title = "Readiness",
            headline = readiness.headline,
            tier = readiness.tier,
            onInspect = onOpenHistory,
            onDetail = onOpenDetail,
        )

        if (!readiness.calibration.calibrated) {
            CalibratingArcBadge(status = readiness.calibration)
        } else {
            Text(
                text = readiness.subtitle,
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = NightSpecPalette.WarmOffWhite,
            )
        }

        // Exact 3 Readiness contributor groups: Recovery, Sleep, Body balance
        for (group in ReadinessContributorGroupKind.entries) {
            val groupItems = readiness.contributors.filter { it.group == group }
            if (groupItems.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = group.title.uppercase(Locale.US),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = NightSpecPalette.LightBlue,
                    )
                    for (item in groupItems) {
                        ContributorProgressBar(contributor = item)
                    }
                }
            }
        }
    }
}

@Composable
private fun VitalsSleepSection(
    snap: NightSpecSnapshot,
    onOpenDetail: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val sleep = snap.sleepDetail
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeaderRow(
            title = "Sleep",
            headline = snap.sleep.headline,
            tier = snap.sleep.tier,
            onInspect = onOpenHistory,
            onDetail = onOpenDetail,
        )

        SleepHypnogramHeader(sleep = sleep)
        SleepDetailChart(
            stages = sleep.stages,
            startHm = sleep.startHm,
            endHm = sleep.endHm,
            height = 170.dp,
        )
        SleepStageDurationChart(sleep = sleep)
        NightlyMovementsChartBars(bars = sleep.movementBars)
    }
}

@Composable
private fun VitalsActivitySection(
    snap: NightSpecSnapshot,
    onOpenDetail: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val act = snap.activityDetail
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeaderRow(
            title = "Activity",
            headline = snap.activity.headline,
            tier = snap.activity.tier,
            onInspect = onOpenHistory,
            onDetail = onOpenDetail,
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            NightSpecProvenancePill(
                label = act.stepsHonestyBadge,
                accent = NightSpecPalette.Amber,
            )
            if (act.steps != null) {
                Text(
                    text = "${act.steps.roundToInt()} motion-est. steps",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = NightSpecPalette.GrayLightest,
                    style = TABULAR,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Text(
            text = act.stepsHonestyDetail,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = NightSpecPalette.GrayLightest,
        )

        ActivityIntensityPhasesChart(
            buckets96 = act.buckets96,
            height = 170.dp,
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricReadoutMini(
                    label = "Active burn",
                    value = act.activeKcal?.let { "${it.roundToInt()} kcal" } ?: "n/a",
                    modifier = Modifier.weight(1f),
                )
                MetricReadoutMini(
                    label = "Total burn",
                    value = act.totalKcal?.let { "${it.roundToInt()} kcal" } ?: "n/a",
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricReadoutMini(
                    label = "High / Med",
                    value = "${act.highMin}m / ${act.mediumMin}m",
                    modifier = Modifier.weight(1f),
                )
                MetricReadoutMini(
                    label = "Distance",
                    value = Units.fmtMiles(act.distanceM),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun VitalsDaytimeHrSection(
    snap: NightSpecSnapshot,
    onOpenHistory: () -> Unit,
) {
    val dhr = snap.daytimeHr
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeaderRow(
            title = "Daytime Heart Rate",
            headline = dhr.latestBpm?.let { "${it.roundToInt()} bpm" } ?: "No daytime readings",
            tier = NightSpecScoreTier.GOOD,
            onInspect = onOpenHistory,
            onDetail = null,
        )

        DaytimeHrStickChart(model = dhr, height = 185.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetricReadoutMini(
                label = "Lowest avg",
                value = dhr.daytimeLowestAvgBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a",
                modifier = Modifier.weight(1f),
            )
            MetricReadoutMini(
                label = "Restorative",
                value = "${dhr.restorativeMin} min",
                modifier = Modifier.weight(1f),
            )
            MetricReadoutMini(
                label = "Sleep range",
                value = if (dhr.sleepingMinBpm != null && dhr.sleepingMaxBpm != null) {
                    "${dhr.sleepingMinBpm.roundToInt()}-${dhr.sleepingMaxBpm.roundToInt()} bpm"
                } else {
                    "n/a"
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun VitalsOxygenBreathingSection(
    snap: NightSpecSnapshot,
    onOpenBreathHistory: () -> Unit,
    onOpenSpo2History: () -> Unit,
) {
    val ox = snap.oxygenBreathing
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Blood Oxygen & Breathing",
                    fontFamily = Obs.serif,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = NightSpecPalette.CoolOffWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = ox.breathingBand,
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = NightSpecPalette.LightBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            NightSpecProvenancePill(
                label = ox.spo2TrustBadge,
                accent = NightSpecPalette.Coral,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.clickable(onClick = onOpenSpo2History),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("AVG BLOOD OXYGEN ↗", fontFamily = Obs.mono, fontSize = 9.sp, color = NightSpecPalette.GrayLightest)
                Text(
                    text = ox.spo2Pct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "n/a",
                    fontFamily = Obs.mono,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = NightSpecPalette.WarmOffWhite,
                    style = TABULAR,
                )
            }
            Column(
                modifier = Modifier.clickable(onClick = onOpenBreathHistory),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("RESPIRATORY RATE ↗", fontFamily = Obs.mono, fontSize = 9.sp, color = NightSpecPalette.GrayLightest)
                Text(
                    text = ox.respiratoryRateBrMin?.let { String.format(Locale.US, "%.1f /min", it) } ?: "n/a",
                    fontFamily = Obs.mono,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = NightSpecPalette.WarmOffWhite,
                    style = TABULAR,
                )
            }
        }

        if (ox.respSeries14d.size > 1) {
            Sparkline(
                series = ox.respSeries14d,
                accent = NightSpecPalette.LightBlue,
                trace = NightSpecPalette.GrayMedium,
            )
        }

        Text(
            text = ox.spo2TrustNote,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = NightSpecPalette.GrayLightest,
        )
    }
}

@Composable
private fun VitalsTemperatureSection(
    snap: NightSpecSnapshot,
    onOpenHistory: () -> Unit,
) {
    val temp = snap.temperature
    val headline = when {
        temp.deviationF != null -> String.format(Locale.US, "%+.2f°F vs baseline", temp.deviationF)
        temp.latestSkinTempF != null -> String.format(Locale.US, "%.1f°F live finger temp", temp.latestSkinTempF)
        else -> "Calibrating"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeaderRow(
            title = "Body Temperature",
            headline = headline,
            tier = if (temp.calibrated) NightSpecScoreTier.GOOD else NightSpecScoreTier.CALIBRATING,
            onInspect = onOpenHistory,
            onDetail = null,
        )

        TemperatureRampBar(position01 = temp.rampPosition01)

        Text(
            text = temp.bandLabel,
            fontFamily = Obs.prose,
            fontSize = 13.sp,
            color = NightSpecPalette.WarmOffWhite,
        )

        if (temp.series14dF.size > 1) {
            TempDeviationBarChart(valuesC = temp.series14dF)
        }
    }
}

@Composable
private fun VitalsSymptomStressSection(
    snap: NightSpecSnapshot,
) {
    val ss = snap.symptomStress
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Symptom Radar, Stress & Resilience",
            fontFamily = Obs.prose,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = NightSpecPalette.CoolOffWhite,
        )

        // 1. Symptom Radar
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "SYMPTOM RADAR",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                letterSpacing = 0.9.sp,
                color = NightSpecPalette.LightBlue,
            )
            if (!ss.symptomCalibration.calibrated) {
                CalibratingArcBadge(status = ss.symptomCalibration)
            } else {
                val statusAccent = when (ss.symptomTrafficLight) {
                    "MAJOR_SIGNS" -> NightSpecPalette.Coral
                    "MINOR_SIGNS" -> NightSpecPalette.Amber
                    else -> NightSpecPalette.LightBlue
                }
                Text(
                    text = ss.symptomStatusLabel,
                    fontFamily = Obs.prose,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = statusAccent,
                )
                for ((name, status) in ss.biomarkerRows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = name,
                            fontFamily = Obs.prose,
                            fontSize = 12.sp,
                            color = NightSpecPalette.WarmOffWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = status,
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = NightSpecPalette.GrayLightest,
                            style = TABULAR,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        // 2. Daytime Stress
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "DAYTIME STRESS",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                letterSpacing = 0.9.sp,
                color = NightSpecPalette.LightBlue,
            )
            if (!ss.stressCalibration.calibrated) {
                CalibratingArcBadge(status = ss.stressCalibration)
            } else {
                Text(
                    text = ss.stressDayCategory,
                    fontFamily = Obs.prose,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NightSpecPalette.WarmOffWhite,
                )
                Text(
                    text = ss.stressZonesSummary,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = NightSpecPalette.GrayLightest,
                )
                DaytimeStressWaveChart(
                    hrSeries = snap.daytimeHr.sticks.map { it.medianBpm },
                )
            }
        }

        // 3. Long-Term Resilience
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "RESILIENCE",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                letterSpacing = 0.9.sp,
                color = NightSpecPalette.LightBlue,
            )
            if (!ss.resilienceCalibration.calibrated) {
                CalibratingArcBadge(status = ss.resilienceCalibration)
            } else {
                Text(
                    text = "${ss.resilienceLevelLabel} resilience",
                    fontFamily = Obs.prose,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NightSpecPalette.WarmOffWhite,
                )
                ResilienceTierWaveChart(levelLabel = ss.resilienceLevelLabel)
                Text(
                    text = "Balances 14-day daytime stress load against overnight HRV and sleep recovery.",
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = NightSpecPalette.GrayLightest,
                )
            }
        }
    }
}

@Composable
private fun SectionHeaderRow(
    title: String,
    headline: String,
    tier: NightSpecScoreTier,
    onInspect: (() -> Unit)?,
    onDetail: (() -> Unit)?,
) {
    val pillShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .then(if (onDetail != null) Modifier.clickable(onClick = onDetail) else Modifier),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontFamily = Obs.serif,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = NightSpecPalette.CoolOffWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = headline,
                fontFamily = Obs.mono,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = NightSpecPalette.tierAccent(tier),
                style = TABULAR,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (onInspect != null) {
            Text(
                text = "↗ All time",
                modifier = Modifier
                    .clip(pillShape)
                    .background(NightSpecPalette.NightSpecSurfaceElevated)
                    .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), pillShape)
                    .clickable(onClick = onInspect)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = NightSpecPalette.LightBlue,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
