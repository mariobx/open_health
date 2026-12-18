package md.thomas.openoura.ui.ringdark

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.SummaryViewModel
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun RingDarkTodayScreen(
    vm: SummaryViewModel,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    syncStatus: String,
    lastHubSyncStatus: String,
    onToggleUiMode: () -> Unit,
    onOpenPillar: (RingPillar, String?) -> Unit,
    onOpenDay: (String, Boolean) -> Unit,
    onOpenVital: (VitalKind) -> Unit,
    onOpenDomain: (DataDomain) -> Unit,
    onOpenSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = vm.summary
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }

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
    val snapshot = remember(cardCtx, selectedDay, nowHour) {
        buildRingDarkSnapshot(
            ctx = cardCtx,
            selectedDay = selectedDay,
            nowHour = nowHour,
        )
    }

    val days = snapshot.availableDays
    val activeDay = snapshot.selectedDay
    val currentDayIndex = remember(days, activeDay) {
        if (activeDay == null) -1 else days.indexOf(activeDay)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RingDarkTokens.paper),
    ) {
        // Atmospheric midnight gradient behind header and top score rings
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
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
            item(key = "today_header") {
                val statusSub = when {
                    syncBusy -> syncStatus.ifBlank { "Syncing ring data..." }
                    vm.modelProgress != null -> vm.modelProgress
                    vm.loading -> "Updating summary..."
                    snapshot.syncedHm != null -> "Last synced at ${snapshot.syncedHm}"
                    else -> formatFriendlyDaySubtitle(activeDay)
                }
                RingDarkTopHeader(
                    title = "Today",
                    subtitle = statusSub,
                    batteryPct = snapshot.batteryPct,
                    syncBusy = syncBusy,
                    recentlySynced = recentlySynced,
                    onOpenSync = onOpenSync,
                    onToggleUiMode = onToggleUiMode,
                )
            }

            if (days.isNotEmpty() && activeDay != null) {
                item(key = "day_switcher") {
                    DaySwitcherBar(
                        activeDay = activeDay,
                        canGoOlder = currentDayIndex in 0 until days.lastIndex,
                        canGoNewer = currentDayIndex > 0,
                        onOlder = {
                            if (currentDayIndex in 0 until days.lastIndex) {
                                selectedDay = days[currentDayIndex + 1]
                            }
                        },
                        onNewer = {
                            if (currentDayIndex > 0) {
                                selectedDay = days[currentDayIndex - 1]
                            }
                        },
                        onResetLatest = { selectedDay = days.firstOrNull() },
                    )
                }
            }

            if (lastHubSyncStatus.isNotBlank() && !syncBusy) {
                item(key = "hub_banner") {
                    val trimmed = lastHubSyncStatus.trim()
                    Text(
                        text = if (trimmed.startsWith("hub", ignoreCase = true)) trimmed else "Hub: $trimmed",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = RingDarkTokens.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            // 1. Three Glowing Radial Score Rings Hero Card
            item(key = "score_rings") {
                ScoreRingsHeroCard(
                    readiness = snapshot.readiness,
                    sleep = snapshot.sleep,
                    activity = snapshot.activity,
                    onOpenPillar = { pillar -> onOpenPillar(pillar, activeDay) },
                )
            }

            // 2. Contextual Daily Focus Hero Card
            item(key = "daily_focus") {
                DailyFocusHeroCard(
                    focus = snapshot.dailyFocus,
                    onAction = { kind ->
                        when (kind) {
                            FocusActionKind.OPEN_VITALS -> onOpenVital(VitalKind.HRV)
                            FocusActionKind.OPEN_READINESS -> onOpenPillar(RingPillar.READINESS, activeDay)
                            FocusActionKind.OPEN_SLEEP -> onOpenPillar(RingPillar.SLEEP, activeDay)
                            FocusActionKind.OPEN_ACTIVITY -> onOpenPillar(RingPillar.ACTIVITY, activeDay)
                            FocusActionKind.OPEN_SYNC -> onOpenSync()
                        }
                    },
                )
            }

            // 3. Interactive 24h Heart Rate & Physiological State Timeline Card
            item(key = "daytime_hr_timeline") {
                DaytimeHrHeroCard(
                    timeline = snapshot.daytimeTimeline,
                    onOpenHeart = { onOpenDomain(DataDomain.HEART) },
                )
            }

            // 4. Interactive Sleep Architecture Hero Card
            item(key = "sleep_architecture") {
                SleepArchitectureHeroCard(
                    sleepArch = snapshot.sleepArchitecture,
                    sleepPillar = snapshot.sleep,
                    onOpenSleepPillar = { onOpenPillar(RingPillar.SLEEP, activeDay) },
                    onOpenFullReport = {
                        val reportDay = snapshot.sleepArchitecture.day ?: activeDay
                        if (reportDay != null) onOpenDay(reportDay, true)
                    },
                    onOpenSleepDomain = { onOpenDomain(DataDomain.SLEEP) },
                )
            }

            // 5. Five-Vital Outlier Snapshot Strip
            item(key = "vitals_strip") {
                VitalsOutlierSnapshotCard(
                    vitals = snapshot.vitals,
                    outlierCount = snapshot.outlierCount,
                    onOpenVital = onOpenVital,
                    onOpenBodyDomain = { onOpenDomain(DataDomain.BODY) },
                )
            }
        }
    }
}

@Composable
private fun DaySwitcherBar(
    activeDay: String,
    canGoOlder: Boolean,
    canGoNewer: Boolean,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
    onResetLatest: () -> Unit,
) {
    val barShape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(RingDarkTokens.surface.copy(alpha = 0.88f), barShape)
            .border(BorderStroke(1.dp, RingDarkTokens.rule), barShape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "‹ Prev",
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .then(if (canGoOlder) Modifier.clickable(onClick = onOlder) else Modifier)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            fontFamily = Obs.mono,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (canGoOlder) RingDarkTokens.ink else RingDarkTokens.muted.copy(alpha = 0.4f),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = formatDayChipLabel(activeDay),
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
                maxLines = 1,
            )
            if (canGoNewer) {
                Text(
                    text = "Latest",
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(RingDarkTokens.accentAction.copy(alpha = 0.18f), RoundedCornerShape(999.dp))
                        .clickable(onClick = onResetLatest)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.link,
                )
            }
        }

        Text(
            text = "Next ›",
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .then(if (canGoNewer) Modifier.clickable(onClick = onNewer) else Modifier)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            fontFamily = Obs.mono,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (canGoNewer) RingDarkTokens.ink else RingDarkTokens.muted.copy(alpha = 0.4f),
        )
    }
}

@Composable
private fun ScoreRingsHeroCard(
    readiness: PillarScoreModel,
    sleep: PillarScoreModel,
    activity: PillarScoreModel,
    onOpenPillar: (RingPillar) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PillarRingTile(
                model = readiness,
                accent = RingDarkTokens.accentReadiness,
                onClick = { onOpenPillar(RingPillar.READINESS) },
                modifier = Modifier.weight(1f),
            )
            PillarRingTile(
                model = sleep,
                accent = RingDarkTokens.accentSleep,
                onClick = { onOpenPillar(RingPillar.SLEEP) },
                modifier = Modifier.weight(1f),
            )
            PillarRingTile(
                model = activity,
                accent = RingDarkTokens.accentActivity,
                onClick = { onOpenPillar(RingPillar.ACTIVITY) },
                modifier = Modifier.weight(1f),
            )
        }

        // Bottom context line: Readiness day type or calibration progress
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val statusText = when {
                readiness.dayTypeLabel != null -> "Suggested day pace: ${readiness.dayTypeLabel}"
                else -> readiness.subtitle
            }
            Text(
                text = statusText,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = RingDarkTokens.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Tap any ring ›",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = RingDarkTokens.link,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PillarRingTile(
    model: PillarScoreModel,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileShape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .clip(tileShape)
            .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.65f), tileShape)
            .border(BorderStroke(0.8.dp, accent.copy(alpha = 0.22f)), tileShape)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        RadialScoreArc(
            score = model.score,
            tier = model.tier,
            label = model.pillar.shortLabel,
            accentColor = accent,
            size = 82.dp,
            strokeWidth = 5.dp,
            calibratingProgress = model.calibratingProgress,
        )
    }
}

@Composable
private fun DailyFocusHeroCard(
    focus: DailyFocusHero,
    onAction: (FocusActionKind) -> Unit,
) {
    val accent = RingDarkTokens.focusToneColor(focus.tone)
    val glowTop = accent.copy(alpha = 0.50f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(
                padding = 18.dp,
                radius = RingDarkTokens.heroRadius,
                glowTop = glowTop,
                glowBottom = RingDarkTokens.borderGlowBottom,
            ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            RingDarkStatusPill(text = focus.tag, accent = accent)
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(accent, CircleShape),
            )
        }

        Text(
            text = focus.title,
            fontFamily = Obs.serif,
            fontSize = 20.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 26.sp,
            color = RingDarkTokens.ink,
        )

        Text(
            text = focus.body,
            fontFamily = Obs.prose,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = RingDarkTokens.ink2,
        )

        if (focus.highlights.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((k, v) in focus.highlights) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(RingDarkTokens.surfaceElevated, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = k.uppercase(),
                            fontFamily = Obs.mono,
                            fontSize = 9.sp,
                            letterSpacing = 0.8.sp,
                            color = RingDarkTokens.muted,
                            maxLines = 1,
                        )
                        Text(
                            text = v,
                            style = RingDarkTokens.tabularStyle,
                            fontFamily = Obs.mono,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RingDarkTokens.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        val ctaShape = RoundedCornerShape(10.dp)
        Row(
            modifier = Modifier
                .clip(ctaShape)
                .background(accent.copy(alpha = 0.18f), ctaShape)
                .border(BorderStroke(0.9.dp, accent.copy(alpha = 0.45f)), ctaShape)
                .clickable { onAction(focus.actionKind) }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "${focus.ctaLabel} ›",
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent,
            )
        }
    }
}

@Composable
private fun DaytimeHrHeroCard(
    timeline: DaytimeTimelineModel,
    onOpenHeart: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Daytime Heart Rate",
                    fontFamily = Obs.prose,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.ink,
                )
                Text(
                    text = "24 hour pulse and physiological zones",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = RingDarkTokens.muted,
                )
            }

            timeline.latestBpm?.takeIf { it.isFinite() }?.let { bpm ->
                Row(
                    modifier = Modifier
                        .background(RingDarkTokens.alert.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                        .border(BorderStroke(0.8.dp, RingDarkTokens.alert.copy(alpha = 0.40f)), RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(7.dp).background(RingDarkTokens.alert, CircleShape))
                    Text(
                        text = "${bpm.roundToInt()} bpm",
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RingDarkTokens.ink,
                    )
                }
            }
        }

        InteractiveDaytimeHrStressChart(model = timeline)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = "Explore Heart metrics ›",
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenHeart)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = RingDarkTokens.link,
            )
        }
    }
}

@Composable
private fun SleepArchitectureHeroCard(
    sleepArch: SleepArchitectureModel,
    sleepPillar: PillarScoreModel,
    onOpenSleepPillar: () -> Unit,
    onOpenFullReport: () -> Unit,
    onOpenSleepDomain: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenSleepPillar),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Sleep Architecture",
                    fontFamily = Obs.prose,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RingDarkTokens.ink,
                )
                val headlineVal = (sleepArch.asleepMin?.let { it / 60.0 } ?: sleepArch.inBedHours)
                    ?.let(::formatHoursShort)
                    ?: "No night recorded"
                val effText = sleepArch.efficiencyPct?.let { " · ${it.roundToInt()}% efficiency" } ?: ""
                Text(
                    text = "$headlineVal$effText",
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = RingDarkTokens.accentSleep,
                )
            }
            sleepPillar.score?.let { sc ->
                RingDarkStatusPill(
                    text = "$sc ${sleepPillar.tier.label}",
                    accent = RingDarkTokens.tierColor(sleepPillar.tier),
                )
            }
        }

        InteractiveSleepHypnogram(model = sleepArch)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Explore Sleep ›",
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenSleepDomain)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = RingDarkTokens.muted,
            )
            if (sleepArch.hasNight) {
                Text(
                    text = "Full sleep report ›",
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onOpenFullReport)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = RingDarkTokens.link,
                )
            }
        }
    }
}

@Composable
private fun VitalsOutlierSnapshotCard(
    vitals: List<VitalBaselineItem>,
    outlierCount: Int,
    onOpenVital: (VitalKind) -> Unit,
    onOpenBodyDomain: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.heroRadius),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Overnight Vitals",
                fontFamily = Obs.prose,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
            )
            val calibratedAny = vitals.any { it.calibrated }
            val badgeText = when {
                !calibratedAny -> "Calibrating"
                outlierCount == 0 -> "All typical"
                outlierCount == 1 -> "1 outlier"
                else -> "$outlierCount outliers"
            }
            val badgeColor = when {
                !calibratedAny -> RingDarkTokens.muted
                outlierCount == 0 -> RingDarkTokens.good
                else -> RingDarkTokens.alert
            }
            RingDarkStatusPill(text = badgeText, accent = badgeColor)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (item in vitals) {
                val pillShape = RoundedCornerShape(12.dp)
                val borderColor = if (item.isOutlier) {
                    RingDarkTokens.alert.copy(alpha = 0.45f)
                } else {
                    RingDarkTokens.rule.copy(alpha = 0.8f)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(pillShape)
                        .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.72f), pillShape)
                        .border(BorderStroke(0.9.dp, borderColor), pillShape)
                        .clickable {
                            if (item.vitalKind != null) onOpenVital(item.vitalKind) else onOpenBodyDomain()
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = item.title,
                            fontFamily = Obs.prose,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = RingDarkTokens.ink,
                        )
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = item.latestText,
                                style = RingDarkTokens.tabularStyle,
                                fontFamily = Obs.mono,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (item.isOutlier) RingDarkTokens.alert else RingDarkTokens.ink,
                            )
                            if (item.latestValue != null) {
                                Text(
                                    text = item.unit,
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    color = RingDarkTokens.muted,
                                )
                            }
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
            }
        }
    }
}

private val FRIENDLY_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

private fun formatDayChipLabel(ymd: String): String {
    val parsed = parseIsoDay(ymd) ?: return ymd
    val today = LocalDate.now()
    return when (parsed) {
        today -> "Today, ${parsed.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))}"
        today.minusDays(1) -> "Yesterday, ${parsed.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))}"
        else -> parsed.format(FRIENDLY_DATE_FMT)
    }
}

private fun formatFriendlyDaySubtitle(ymd: String?): String {
    if (ymd == null) return "Personal telemetry cockpit"
    val parsed = parseIsoDay(ymd) ?: return ymd
    return parsed.format(FRIENDLY_DATE_FMT)
}
