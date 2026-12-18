package md.thomas.openoura.ui.ringdark

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.data.Units
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.Polysomnograph
import md.thomas.openoura.ui.SessionRow
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun RingDarkPillarDetailScreen(
    pillar: RingPillar,
    initialDay: String?,
    ctx: CardContext,
    onBack: () -> Unit,
    onOpenDayReport: (String, Boolean) -> Unit,
    onOpenDomain: (DataDomain) -> Unit,
    onOpenVital: (VitalKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nowHour = remember { LocalTime.now().hour }
    val snapshot = remember(ctx, initialDay, nowHour) {
        buildRingDarkSnapshot(ctx = ctx, selectedDay = initialDay, nowHour = nowHour)
    }
    val model = when (pillar) {
        RingPillar.READINESS -> snapshot.readiness
        RingPillar.SLEEP -> snapshot.sleep
        RingPillar.ACTIVITY -> snapshot.activity
    }
    val accent = RingDarkTokens.pillarColor(pillar)
    val targetDomain = when (pillar) {
        RingPillar.READINESS -> DataDomain.RECOVERY
        RingPillar.SLEEP -> DataDomain.SLEEP
        RingPillar.ACTIVITY -> DataDomain.ACTIVITY
    }
    val activeDay = snapshot.selectedDay

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RingDarkTokens.paper),
    ) {
        // Subtle pillar-colored atmospheric top glow fading into obsidian canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(230.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(accent.copy(alpha = 0.16f), RingDarkTokens.paper),
                    )
                ),
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Back Bar
            item(key = "pillar_back_bar") {
                PillarDetailTopBar(
                    pillarTitle = pillar.title,
                    day = activeDay,
                    onBack = onBack,
                )
            }

            // 2. Hero Score Header Card
            item(key = "pillar_hero_score") {
                PillarHeroScoreCard(
                    model = model,
                    accent = accent,
                )
            }

            // 3. Oura-Style Contributor Status Bars Card
            item(key = "pillar_contributors") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Contributors",
                            fontFamily = Obs.prose,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RingDarkTokens.ink,
                        )
                        Text(
                            text = "Tap a bar for details",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = RingDarkTokens.muted,
                        )
                    }

                    for (contributor in model.contributors) {
                        ContributorBarRow(contributor = contributor)
                    }
                }
            }

            // 4. Pillar-Specific Interactive Hero Graphs
            when (pillar) {
                RingPillar.READINESS -> {
                    item(key = "readiness_overnight_hr") {
                        OvernightHrRecoveryCard(sleepArch = snapshot.sleepArchitecture)
                    }
                    item(key = "readiness_autonomic_compare") {
                        AutonomicComparisonCard(
                            vitals = snapshot.vitals,
                            onOpenVital = onOpenVital,
                        )
                    }
                    item(key = "readiness_symptom_status") {
                        ReadinessSymptomCard(
                            trafficLight = snapshot.symptomTrafficLight,
                            summaryText = snapshot.symptomSummary,
                            onOpenBody = { onOpenDomain(DataDomain.BODY) },
                        )
                    }
                }

                RingPillar.SLEEP -> {
                    item(key = "sleep_hypnogram_detail") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Sleep Stages & Heart Rate",
                                fontFamily = Obs.prose,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = RingDarkTokens.ink,
                            )
                            InteractiveSleepHypnogram(model = snapshot.sleepArchitecture)
                        }
                    }

                    val nightRow = snapshot.sleepArchitecture.nightRow
                    val hasPolyLanes = nightRow != null && (
                        (nightRow.stages?.size ?: 0) > 1 ||
                            (nightRow.series?.hr?.size ?: 0) > 1 ||
                            (nightRow.series?.hrv?.size ?: 0) > 1 ||
                            (nightRow.series?.spo2?.size ?: 0) > 1 ||
                            (nightRow.series?.temp?.size ?: 0) > 1 ||
                            (nightRow.series?.motion?.size ?: 0) > 1
                        )
                    if (nightRow != null && hasPolyLanes) {
                        item(key = "sleep_polysomnograph") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "Multi Lane Polysomnograph",
                                    fontFamily = Obs.prose,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = RingDarkTokens.ink,
                                )
                                Text(
                                    text = "Drag across the lanes to align stages, heart rate, HRV, SpO2, skin temperature, and motion.",
                                    fontFamily = Obs.prose,
                                    fontSize = 12.sp,
                                    color = RingDarkTokens.muted,
                                )
                                Polysomnograph(night = nightRow)
                            }
                        }
                    }

                    if (snapshot.sleepArchitecture.hasNight) {
                        item(key = "sleep_clinical_stats") {
                            SleepClinicalStatsCard(
                                sleepArch = snapshot.sleepArchitecture,
                                day = activeDay,
                                onOpenDayReport = onOpenDayReport,
                            )
                        }
                    }
                }

                RingPillar.ACTIVITY -> {
                    val timeline = snapshot.activitySummary.wakingTimeline
                    if (timeline != null && timeline.points.isNotEmpty()) {
                        item(key = "activity_waking_met") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = "Waking Day Intensity",
                                    fontFamily = Obs.prose,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = RingDarkTokens.ink,
                                )
                                InteractiveWakingMetChart(timeline = timeline)
                            }
                        }
                    }

                    item(key = "activity_goals_card") {
                        ActivityProgressCard(
                            activity = snapshot.activitySummary,
                            day = activeDay,
                            onOpenDayReport = onOpenDayReport,
                        )
                    }

                    item(key = "activity_workouts_card") {
                        ActivityWorkoutsCard(activity = snapshot.activitySummary)
                    }
                }
            }

            // 5. Deep Domain Bridge Footer Card
            item(key = "pillar_deep_bridge") {
                DeepDomainBridgeCard(
                    domain = targetDomain,
                    onClick = { onOpenDomain(targetDomain) },
                )
            }
        }
    }
}

@Composable
private fun PillarDetailTopBar(
    pillarTitle: String,
    day: String?,
    onBack: () -> Unit,
) {
    val pillShape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "‹ Today",
            modifier = Modifier
                .clip(pillShape)
                .background(RingDarkTokens.surfaceElevated, pillShape)
                .border(BorderStroke(1.dp, RingDarkTokens.rule), pillShape)
                .clickable(onClick = onBack)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = RingDarkTokens.ink,
        )

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = pillarTitle,
                fontFamily = Obs.serif,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = RingDarkTokens.ink,
            )
            if (day != null) {
                val parsed = parseIsoDay(day)
                val label = parsed?.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)) ?: day
                Text(
                    text = label,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = RingDarkTokens.muted,
                )
            }
        }
    }
}

@Composable
private fun PillarHeroScoreCard(
    model: PillarScoreModel,
    accent: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(
                padding = 18.dp,
                radius = RingDarkTokens.heroRadius,
                glowTop = accent.copy(alpha = 0.48f),
                glowBottom = RingDarkTokens.borderGlowBottom,
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RadialScoreArc(
                score = model.score,
                tier = model.tier,
                label = model.pillar.title,
                accentColor = accent,
                size = 116.dp,
                strokeWidth = 7.dp,
                calibratingProgress = model.calibratingProgress,
                showLabel = false,
                showTierLabel = true,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RingDarkStatusPill(
                        text = model.tier.label,
                        accent = RingDarkTokens.tierColor(model.tier),
                    )
                    model.dayTypeLabel?.let { dt ->
                        RingDarkStatusPill(
                            text = dt,
                            accent = accent,
                        )
                    }
                }
                Text(
                    text = model.headline,
                    fontFamily = Obs.prose,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = RingDarkTokens.ink,
                )
                Text(
                    text = model.subtitle,
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = RingDarkTokens.muted,
                )
            }
        }
    }
}

@Composable
private fun OvernightHrRecoveryCard(
    sleepArch: SleepArchitectureModel,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Overnight Heart Rate Recovery",
                fontFamily = Obs.prose,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
            )
            sleepArch.lowestHrBpm?.takeIf { it.isFinite() }?.let { low ->
                RingDarkStatusPill(
                    text = "Low ${low.roundToInt()} bpm",
                    accent = RingDarkTokens.good,
                )
            }
        }

        if (sleepArch.hrSeries.size >= 2) {
            GlowingAreaSparkline(
                series = sleepArch.hrSeries,
                accent = RingDarkTokens.accentSleep,
                height = 76.dp,
            )
            val timingText = when {
                sleepArch.lowestHrBpm != null && sleepArch.lowestHrClockLabel != null ->
                    "Your heart rate reached its lowest point of ${sleepArch.lowestHrBpm.roundToInt()} bpm around ${sleepArch.lowestHrClockLabel}. Earlier dips generally reflect smoother overnight recovery."
                sleepArch.lowestHrBpm != null ->
                    "Your lowest overnight heart rate was ${sleepArch.lowestHrBpm.roundToInt()} bpm."
                else -> "Overnight heart rate curve recorded from your ring."
            }
            Text(
                text = timingText,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = RingDarkTokens.ink2,
            )
        } else {
            Text(
                text = "Overnight heart rate series will appear here once a full night of ring data is stored.",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = RingDarkTokens.muted,
            )
        }
    }
}

@Composable
private fun AutonomicComparisonCard(
    vitals: List<VitalBaselineItem>,
    onOpenVital: (VitalKind) -> Unit,
) {
    val hrvItem = vitals.firstOrNull { it.id == "hrv" }
    val rhrItem = vitals.firstOrNull { it.id == "rhr" }
    if (hrvItem == null && rhrItem == null) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "14 Day Autonomic Trends",
            fontFamily = Obs.prose,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.ink,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            hrvItem?.let { item ->
                MiniVitalCompareTile(
                    item = item,
                    accent = RingDarkTokens.good,
                    onClick = { onOpenVital(VitalKind.HRV) },
                    modifier = Modifier.weight(1f),
                )
            }
            rhrItem?.let { item ->
                MiniVitalCompareTile(
                    item = item,
                    accent = RingDarkTokens.accentSleep,
                    onClick = { onOpenVital(VitalKind.HEART_RATE) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MiniVitalCompareTile(
    item: VitalBaselineItem,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.72f), shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = item.title,
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            color = RingDarkTokens.muted,
            maxLines = 1,
        )
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = item.latestText,
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.prose,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
            )
            if (item.latestValue != null) {
                Text(
                    text = item.unit,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = RingDarkTokens.muted,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
        }
        VitalRangeCorridorTrack(item = item)
        if (item.series14d.size >= 2) {
            GlowingAreaSparkline(
                series = item.series14d,
                accent = if (item.isOutlier) RingDarkTokens.alert else accent,
                baseline = item.baselineMedian,
                height = 36.dp,
            )
        }
        Text(
            text = item.rangeText,
            style = RingDarkTokens.tabularStyle,
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            color = RingDarkTokens.ink2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReadinessSymptomCard(
    trafficLight: String?,
    summaryText: String,
    onOpenBody: () -> Unit,
) {
    val accent = when (trafficLight) {
        "MAJOR_SIGNS" -> RingDarkTokens.alert
        "MINOR_SIGNS" -> RingDarkTokens.bad
        "NO_SIGNS" -> RingDarkTokens.good
        else -> RingDarkTokens.muted
    }
    val label = when (trafficLight) {
        "MAJOR_SIGNS" -> "Major Signs"
        "MINOR_SIGNS" -> "Minor Signs"
        "NO_SIGNS" -> "No Signs"
        else -> "Calibrating"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.cardRadius)
            .clickable(onClick = onOpenBody),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Symptom Radar",
                fontFamily = Obs.prose,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
            )
            RingDarkStatusPill(text = label, accent = accent)
        }
        Text(
            text = summaryText,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = RingDarkTokens.ink2,
        )
    }
}

@Composable
private fun SleepClinicalStatsCard(
    sleepArch: SleepArchitectureModel,
    day: String?,
    onOpenDayReport: (String, Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.cardRadius),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Night Summary",
            fontFamily = Obs.prose,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.ink,
        )

        val rows = buildList {
            sleepArch.asleepMin?.let { add("Total asleep" to formatMinutesShort(it)) }
            sleepArch.inBedHours?.let { add("Time in bed" to formatHoursShort(it)) }
            sleepArch.efficiencyPct?.let { add("Efficiency" to "${it.roundToInt()}%") }
            sleepArch.solMin?.let { add("Sleep latency" to "${it.roundToInt()}m") }
            sleepArch.wasoMin?.let { add("Wake after onset" to "${it.roundToInt()}m") }
            sleepArch.cycles?.let { add("Sleep cycles" to "$it") }
            sleepArch.fragIndex?.let { add("Fragmentation" to String.format(Locale.US, "%.1f/h", it)) }
        }

        for ((k, v) in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(k, fontFamily = Obs.prose, fontSize = 13.sp, color = RingDarkTokens.ink2)
                Text(
                    v,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.ink,
                )
            }
        }

        if (day != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Open full clinical sleep report ›",
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenDayReport(day, true) }
                    .padding(vertical = 4.dp),
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.link,
            )
        }
    }
}

@Composable
private fun ActivityProgressCard(
    activity: ActivitySummaryModel,
    day: String?,
    onOpenDayReport: (String, Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.cardRadius),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Daily Movement Targets",
            fontFamily = Obs.prose,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.ink,
        )

        GoalTrackRow(
            label = "Steps",
            valueText = activity.steps?.let(::formatStepsCount) ?: "N/A",
            targetText = "10,000 goal",
            progress = ((activity.steps ?: 0.0) / 10_000.0).toFloat().coerceIn(0f, 1f),
            accent = RingDarkTokens.accentActivity,
        )
        GoalTrackRow(
            label = "Active Calories",
            valueText = activity.activeKcal?.let { Units.fmtCal(it) } ?: "N/A",
            targetText = "450 cal ref",
            progress = ((activity.activeKcal ?: 0.0) / 450.0).toFloat().coerceIn(0f, 1f),
            accent = RingDarkTokens.good,
        )
        GoalTrackRow(
            label = "Moderate+ Movement",
            valueText = "${activity.moderatePlusMin}m",
            targetText = "30m daily goal",
            progress = (activity.moderatePlusMin / 30f).coerceIn(0f, 1f),
            accent = RingDarkTokens.accentSleep,
        )

        activity.distanceM?.takeIf { it.isFinite() && it > 0.0 }?.let { distM ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Equivalent distance", fontFamily = Obs.prose, fontSize = 13.sp, color = RingDarkTokens.ink2)
                Text(
                    Units.fmtMiles(distM),
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.ink,
                )
            }
        }

        if (day != null) {
            Text(
                text = "Open full activity report ›",
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenDayReport(day, false) }
                    .padding(vertical = 4.dp),
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.link,
            )
        }
    }
}

@Composable
private fun GoalTrackRow(
    label: String,
    valueText: String,
    targetText: String,
    progress: Float,
    accent: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontFamily = Obs.prose, fontSize = 13.sp, color = RingDarkTokens.ink)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                Text(
                    valueText,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.ink,
                )
                Text(targetText, fontFamily = Obs.mono, fontSize = 10.sp, color = RingDarkTokens.muted)
            }
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp),
        ) {
            val r = size.height / 2f
            val corner = CornerRadius(r, r)
            drawRoundRect(color = RingDarkTokens.trackDark, size = size, cornerRadius = corner)
            val w = (size.width * progress.coerceIn(0f, 1f)).coerceIn(0f, size.width)
            if (w > 1f) {
                drawRoundRect(color = accent, size = Size(w, size.height), cornerRadius = corner)
            }
        }
    }
}

@Composable
private fun ActivityWorkoutsCard(
    activity: ActivitySummaryModel,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.cardRadius),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Detected Sessions",
            fontFamily = Obs.prose,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.ink,
        )
        if (activity.workouts.isEmpty()) {
            Text(
                text = "No automatic workout sessions were detected on this day.",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = RingDarkTokens.muted,
            )
        } else {
            for (session in activity.workouts) {
                SessionRow(
                    label = session.label,
                    durationMin = session.durationMin,
                    startHM = session.startHM,
                )
            }
        }
    }
}

@Composable
private fun DeepDomainBridgeCard(
    domain: DataDomain,
    onClick: () -> Unit,
) {
    val accent = RingDarkTokens.domainColor(domain)
    val shape = RoundedCornerShape(RingDarkTokens.cardRadius)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .ringDarkCard(
                padding = 16.dp,
                radius = RingDarkTokens.cardRadius,
                glowTop = accent.copy(alpha = 0.40f),
                glowBottom = RingDarkTokens.borderGlowBottom,
            )
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = "Explore all ${domain.title} cards and citations",
                fontFamily = Obs.prose,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
            )
            Text(
                text = domain.description,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = RingDarkTokens.ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = "Open ›",
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.link,
        )
    }
}
