package md.thomas.openoura.ui.ringdark

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.dashboard.DashboardConfig
import md.thomas.openoura.cards.dashboard.DashboardDomainCache
import md.thomas.openoura.cards.dashboard.DashboardPresetStrip
import md.thomas.openoura.cards.dashboard.DashboardPresetsEngine
import md.thomas.openoura.cards.dashboard.DashboardWidgetActions
import md.thomas.openoura.cards.dashboard.DashboardWidgetItem
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.SummaryViewModel
import java.time.LocalTime
import java.util.Locale

@Composable
fun RingDarkVitalsScreen(
    vm: SummaryViewModel,
    dashboardConfig: DashboardConfig,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    onToggleUiMode: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onOpenEditor: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenDay: (String, Boolean) -> Unit,
    onOpenAllDays: () -> Unit,
    onOpenDomain: (DataDomain) -> Unit,
    onOpenTrendMetric: (TrendMetric) -> Unit,
    onOpenDna: () -> Unit,
    onOpenVital: (VitalKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = vm.summary
    val activePreset = remember(dashboardConfig) { DashboardPresetsEngine.activePreset(dashboardConfig) }
    val widgetActions = remember(
        onOpenDay,
        onOpenVital,
        onOpenDomain,
        onOpenTrendMetric,
        onOpenDna,
        onOpenSync,
    ) {
        DashboardWidgetActions(
            onOpenDay = onOpenDay,
            onOpenVital = onOpenVital,
            onOpenDomain = onOpenDomain,
            onOpenTrendMetric = onOpenTrendMetric,
            onOpenDna = onOpenDna,
            onOpenSync = onOpenSync,
        )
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
    val domainCache = remember(cardCtx) { DashboardDomainCache(cardCtx) }
    val nowHour = remember { LocalTime.now().hour }
    val snapshot = remember(cardCtx, nowHour) {
        buildRingDarkSnapshot(ctx = cardCtx, selectedDay = null, nowHour = nowHour)
    }

    val topFourVitals = snapshot.vitals.take(4)
    val respVital = snapshot.vitals.getOrNull(4)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RingDarkTokens.paper),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(RingDarkTokens.heroTop, RingDarkTokens.heroBottom),
                    )
                ),
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "vitals_header") {
                val sub = when {
                    snapshot.outlierCount > 0 -> "${snapshot.outlierCount} vital${if (snapshot.outlierCount == 1) "" else "s"} outside typical range"
                    snapshot.vitals.any { it.calibrated } -> "Personal baseline corridors and presets"
                    else -> "Calibrating personal baseline ranges"
                }
                RingDarkTopHeader(
                    title = "Vitals",
                    subtitle = sub,
                    batteryPct = snapshot.batteryPct,
                    syncBusy = syncBusy,
                    recentlySynced = recentlySynced,
                    onOpenSync = onOpenSync,
                    onToggleUiMode = onToggleUiMode,
                )
            }

            // Symptom Radar Alert Card
            item(key = "symptom_radar_card") {
                SymptomRadarBentoCard(
                    summary = cardCtx.summary,
                    trafficLight = snapshot.symptomTrafficLight,
                    symptomSummary = snapshot.symptomSummary,
                    onOpenBody = { onOpenDomain(DataDomain.BODY) },
                )
            }

            // Apple Vitals / WHOOP 2-column Baseline Corridor Bento Grid
            item(key = "corridor_section_header") {
                RingDarkSectionHeader(
                    title = "Baseline Corridors",
                    actionLabel = "All trends ›",
                    onAction = { onOpenTrendMetric(TrendMetric.HRV) },
                )
            }

            for (pair in topFourVitals.chunked(2)) {
                item(key = "vital_row_${pair.joinToString("_") { it.id }}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        for (vital in pair) {
                            VitalCorridorBentoTile(
                                item = vital,
                                onClick = {
                                    if (vital.vitalKind != null) onOpenVital(vital.vitalKind)
                                    else onOpenDomain(DataDomain.BODY)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (respVital != null) {
                item(key = "vital_resp_full") {
                    RespRateWideCard(
                        item = respVital,
                        onClick = { onOpenDomain(DataDomain.BODY) },
                    )
                }
            }

            // Mario's Full Customizable Dashboard Presets & 128-Widget Engine
            item(key = "presets_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "YOUR DASHBOARD PRESETS",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.3.sp,
                            color = RingDarkTokens.muted,
                        )
                        if (activePreset.tagline.isNotBlank()) {
                            Text(
                                text = activePreset.tagline,
                                fontFamily = Obs.prose,
                                fontSize = 12.sp,
                                color = RingDarkTokens.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    val editShape = RoundedCornerShape(10.dp)
                    Text(
                        text = "+ Customize",
                        modifier = Modifier
                            .clip(editShape)
                            .background(RingDarkTokens.accentAction.copy(alpha = 0.16f), editShape)
                            .border(BorderStroke(0.9.dp, RingDarkTokens.accentAction.copy(alpha = 0.42f)), editShape)
                            .clickable(onClick = onOpenEditor)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RingDarkTokens.link,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            item(key = "preset_strip") {
                DashboardPresetStrip(
                    config = dashboardConfig,
                    onSelectPreset = onSelectPreset,
                    onOpenEditor = onOpenEditor,
                )
            }

            if (summary == null) {
                item(key = "loading_widgets") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .ringDarkCard(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Loading widgets...",
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = RingDarkTokens.muted,
                        )
                    }
                }
            } else if (activePreset.widgetIds.isEmpty()) {
                item(key = "empty_preset") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .ringDarkCard(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = activePreset.name,
                            fontFamily = Obs.prose,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RingDarkTokens.ink,
                        )
                        Text(
                            text = "This preset does not have any widgets pinned yet.",
                            fontFamily = Obs.prose,
                            fontSize = 13.sp,
                            color = RingDarkTokens.ink2,
                        )
                        Text(
                            text = "+ Add widgets ›",
                            modifier = Modifier.clickable(onClick = onOpenEditor),
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = RingDarkTokens.link,
                        )
                    }
                }
            } else {
                items(
                    items = activePreset.widgetIds,
                    key = { widgetId -> "ringdark_${activePreset.id}:$widgetId" },
                ) { widgetId ->
                    DashboardWidgetItem(
                        widgetId = widgetId,
                        ctx = cardCtx,
                        domainCache = domainCache,
                        dnaSuite = dnaSuite,
                        actions = widgetActions,
                    )
                }
            }

            // Footer quick links
            item(key = "vitals_footer") {
                val daysCount = summary?.days?.size ?: 0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (daysCount > 0) {
                        Text(
                            text = "Browse all $daysCount days ›",
                            modifier = Modifier.clickable(onClick = onOpenAllDays),
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = RingDarkTokens.link,
                        )
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Text(
                        text = "Customize dashboard ›",
                        modifier = Modifier.clickable(onClick = onOpenEditor),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = RingDarkTokens.link,
                    )
                }
            }
        }
    }
}

@Composable
private fun SymptomRadarBentoCard(
    summary: Summary,
    trafficLight: String?,
    symptomSummary: String,
    onOpenBody: () -> Unit,
) {
    val accent = when (trafficLight) {
        "MAJOR_SIGNS" -> RingDarkTokens.alert
        "MINOR_SIGNS" -> RingDarkTokens.bad
        "NO_SIGNS" -> RingDarkTokens.good
        else -> RingDarkTokens.muted
    }
    val statusLabel = when (trafficLight) {
        "MAJOR_SIGNS" -> "Major Signs"
        "MINOR_SIGNS" -> "Minor Signs"
        "NO_SIGNS" -> "No Signs"
        else -> "Calibrating"
    }
    val flagged = summary.activeSymptoms?.takeIf { it.available }?.biomarkers?.filter { it.indicatesSymptoms }.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(
                padding = 16.dp,
                radius = RingDarkTokens.heroRadius,
                glowTop = accent.copy(alpha = 0.45f),
                glowBottom = RingDarkTokens.borderGlowBottom,
            )
            .clickable(onClick = onOpenBody),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Symptom Radar",
                fontFamily = Obs.prose,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
            )
            RingDarkStatusPill(text = statusLabel, accent = accent)
        }

        Text(
            text = symptomSummary,
            fontFamily = Obs.prose,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = RingDarkTokens.ink2,
        )

        if (flagged.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (b in flagged.take(3)) {
                    val label = when (b.type) {
                        "AverageBreath" -> "Breathing"
                        "LowestHeartRate" -> "RHR"
                        "AverageHrv" -> "HRV"
                        "TemperatureDeviation" -> "Temp"
                        else -> b.type
                    }
                    val reason = b.reason?.lowercase(Locale.US)?.replaceFirstChar { it.uppercaseChar() } ?: "Shifted"
                    RingDarkStatusPill(
                        text = "$label $reason",
                        accent = accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun VitalCorridorBentoTile(
    item: VitalBaselineItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = vitalAccentColor(item)
    val glowTop = if (item.isOutlier) RingDarkTokens.alert.copy(alpha = 0.50f) else RingDarkTokens.borderGlowTop
    val tileShape = RoundedCornerShape(RingDarkTokens.cardRadius)

    Column(
        modifier = modifier
            .clip(tileShape)
            .ringDarkCard(
                padding = 14.dp,
                radius = RingDarkTokens.cardRadius,
                glowTop = glowTop,
                glowBottom = RingDarkTokens.borderGlowBottom,
            )
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = item.title,
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                val badgeLabel = when {
                    !item.calibrated -> "Cal"
                    item.isOutlier -> item.outlierDirection ?: "Out"
                    else -> "OK"
                }
                val badgeColor = when {
                    !item.calibrated -> RingDarkTokens.muted
                    item.isOutlier -> RingDarkTokens.alert
                    else -> RingDarkTokens.good
                }
                RingDarkStatusPill(text = badgeLabel, accent = badgeColor)
            }

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.latestText,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.prose,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.4).sp,
                    color = if (item.isOutlier) RingDarkTokens.alert else RingDarkTokens.ink,
                    maxLines = 1,
                )
                if (item.latestValue != null) {
                    Text(
                        text = item.unit,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = RingDarkTokens.muted,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }

            VitalRangeCorridorTrack(item = item)
        }

        Column(
            modifier = Modifier.padding(top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (item.series14d.size >= 2) {
                GlowingAreaSparkline(
                    series = item.series14d,
                    accent = accent,
                    baseline = item.baselineMedian,
                    height = 38.dp,
                )
            }
            Text(
                text = item.rangeText,
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = if (item.isOutlier) RingDarkTokens.bad else RingDarkTokens.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RespRateWideCard(
    item: VitalBaselineItem,
    onClick: () -> Unit,
) {
    val accent = vitalAccentColor(item)
    val glowTop = if (item.isOutlier) RingDarkTokens.alert.copy(alpha = 0.50f) else RingDarkTokens.borderGlowTop
    val cardShape = RoundedCornerShape(RingDarkTokens.cardRadius)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .ringDarkCard(
                padding = 14.dp,
                radius = RingDarkTokens.cardRadius,
                glowTop = glowTop,
                glowBottom = RingDarkTokens.borderGlowBottom,
            )
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier.weight(1.25f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = item.title,
                    fontFamily = Obs.prose,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.ink,
                )
                val statusText = when {
                    !item.calibrated -> "Calibrating"
                    item.isOutlier -> item.outlierDirection ?: "Outlier"
                    else -> "Typical"
                }
                val statusColor = when {
                    !item.calibrated -> RingDarkTokens.muted
                    item.isOutlier -> RingDarkTokens.alert
                    else -> RingDarkTokens.good
                }
                RingDarkStatusPill(text = statusText, accent = statusColor)
            }

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.latestText,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.prose,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.isOutlier) RingDarkTokens.alert else RingDarkTokens.ink,
                )
                if (item.latestValue != null) {
                    Text(
                        text = item.unit,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = RingDarkTokens.muted,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }

            VitalRangeCorridorTrack(item = item)

            Text(
                text = item.rangeText,
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = if (item.isOutlier) RingDarkTokens.bad else RingDarkTokens.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (item.series14d.size >= 2) {
            Box(modifier = Modifier.weight(1f)) {
                GlowingAreaSparkline(
                    series = item.series14d,
                    accent = accent,
                    baseline = item.baselineMedian,
                    height = 54.dp,
                )
            }
        }
    }
}

private fun vitalAccentColor(item: VitalBaselineItem): Color {
    if (item.isOutlier) return RingDarkTokens.alert
    return when (item.id) {
        "hrv" -> RingDarkTokens.good
        "rhr" -> RingDarkTokens.accentSleep
        "temp" -> RingDarkTokens.accentActivity
        "spo2" -> RingDarkTokens.rem
        else -> RingDarkTokens.accentRestorative
    }
}
