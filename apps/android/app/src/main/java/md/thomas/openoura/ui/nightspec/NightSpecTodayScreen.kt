package md.thomas.openoura.ui.nightspec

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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.SummaryViewModel
import java.time.LocalTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val TABULAR = TextStyle(fontFeatureSettings = "tnum")

/**
 * Night Spec Tab 1 (`Today`):
 * - Pure `#000000` canvas with live status header (`#6FCBFF` pulsing sync dot, battery pill,
 *   date scrubber, 1-tap `Classic` toggle, and top-right Ring/Settings button).
 * - Swipeable Insights Paged Deck (`HorizontalPager` matching `fragment_insights_paged_content` &
 *   `activity_insights`: hero gradient scrim, combined bar+line trend, sleep stages, nighttime HR,
 *   activity intensity, and bedtime adherence pages, `#24477B` `12dp` `EffectOnScoreDeltaCard`,
 *   and `FilledRectanglePagerIndicator` + `"Next"` button).
 * - Daily pillar snapshot cards (Readiness, Sleep, Activity, Daytime HR & Stress, Timeline events),
 *   each tappable to open full detail or `AllTimeGraphDialog`.
 */
@Composable
fun NightSpecTodayScreen(
    vm: SummaryViewModel,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    syncPhaseText: String,
    onToggleClassic: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPillar: (NightSpecPillar, String?) -> Unit,
    onOpenDayReport: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = vm.summary
    var selectedDayOverride by remember { mutableStateOf<String?>(null) }
    var activeModalSeries by remember { mutableStateOf<AllTimeSeriesData?>(null) }

    val cardCtx = remember(summary, vm.hourlyHrRaw, vm.quickRaw, vm.livePulse, vm.rawTelemetry, vm.rawEvents) {
        CardContext(
            summary = summary ?: md.thomas.openoura.data.Summary(),
            hourlyHrRaw = vm.hourlyHrRaw,
            quickRaw = vm.quickRaw,
            livePulse = vm.livePulse,
            telemetry = vm.rawTelemetry,
            events = vm.rawEvents,
        )
    }
    val nowHour = remember { LocalTime.now().hour }
    val snap = remember(cardCtx, selectedDayOverride, nowHour) {
        buildNightSpecSnapshot(
            ctx = cardCtx,
            selectedDay = selectedDayOverride,
            nowHour = nowHour,
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(NightSpecPalette.CanvasBlack),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "today_top_bar") {
            NightSpecTopBar(
                title = "Today",
                syncBusy = syncBusy,
                recentlySynced = recentlySynced,
                syncPhaseText = syncPhaseText,
                batteryPct = snap.batteryPct,
                onToggleClassic = onToggleClassic,
                onOpenSettings = onOpenSettings,
                selectedDay = snap.selectedDay,
                availableDays = snap.availableDays,
                onSelectDay = { selectedDayOverride = it },
            )
        }

        // Low battery card matching `BatteryLowCardLoader` when <= 25%
        if (snap.batteryPct != null && snap.batteryPct <= 25) {
            item(key = "battery_low_banner") {
                val empty = snap.batteryPct == 0
                val accent = if (snap.batteryPct <= 15) NightSpecPalette.Coral else NightSpecPalette.Amber
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nightSpecCard(border = accent.copy(alpha = 0.65f))
                        .clickable(onClick = onOpenSettings),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (empty) "Battery empty" else "Battery low (${snap.batteryPct}%)",
                        fontFamily = Obs.prose,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                    Text(
                        text = if (empty) {
                            "Charge your ring to restore sensing and syncing capabilities."
                        } else {
                            "Charge your ring soon to maintain sensing and syncing capabilities."
                        },
                        fontFamily = Obs.prose,
                        fontSize = 13.sp,
                        color = NightSpecPalette.WarmOffWhite,
                    )
                }
            }
        }

        // Swipeable Insights Paged Deck (`activity_insights` + `fragment_insights_paged_content`)
        item(key = "insights_paged_deck") {
            InsightsPagedDeck(
                snap = snap,
                onInspectDeckPage = { page ->
                    val s = summary ?: return@InsightsPagedDeck
                    activeModalSeries = when (page.kind) {
                        NightSpecInsightPageKind.COMBINED_TREND -> SummaryAllTimeSeries.forTrend(s, TrendMetric.HRV)
                        NightSpecInsightPageKind.SLEEP_STAGES -> SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION)
                        NightSpecInsightPageKind.NIGHTTIME_HR -> SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR)
                        NightSpecInsightPageKind.ACTIVITY_INTENSITY -> SummaryAllTimeSeries.forTrend(s, TrendMetric.ACTIVE_CALORIES)
                        NightSpecInsightPageKind.BEDTIME_ADHERENCE -> SummaryAllTimeSeries.sleepEfficiency(s)
                    }
                },
            )
        }

        // Quick Pillar Shortcuts Row
        item(key = "pillar_shortcut_chips") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ShortcutScoreChip(
                    title = "Readiness",
                    score = snap.readiness.score,
                    tier = snap.readiness.tier,
                    onClick = { onOpenPillar(NightSpecPillar.READINESS, snap.selectedDay) },
                    modifier = Modifier.weight(1f),
                )
                ShortcutScoreChip(
                    title = "Sleep",
                    score = snap.sleep.score,
                    tier = snap.sleep.tier,
                    onClick = { onOpenPillar(NightSpecPillar.SLEEP, snap.selectedDay) },
                    modifier = Modifier.weight(1f),
                )
                ShortcutScoreChip(
                    title = "Activity",
                    score = snap.activity.score,
                    tier = snap.activity.tier,
                    onClick = { onOpenPillar(NightSpecPillar.ACTIVITY, snap.selectedDay) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Daily Pillar Snapshot Cards
        item(key = "readiness_snapshot") {
            PillarSnapshotCard(
                model = snap.readiness,
                historyLabel = "HRV history ↗",
                onOpenDetail = { onOpenPillar(NightSpecPillar.READINESS, snap.selectedDay) },
                onOpenHistory = {
                    summary?.let { s ->
                        activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.HRV)
                    }
                },
            )
        }

        item(key = "sleep_snapshot") {
            PillarSnapshotCard(
                model = snap.sleep,
                historyLabel = "Sleep history ↗",
                onOpenDetail = {
                    val d = snap.selectedDay
                    if (d != null) onOpenDayReport(d, true) else onOpenPillar(NightSpecPillar.SLEEP, null)
                },
                onOpenHistory = {
                    summary?.let { s ->
                        activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION)
                    }
                },
            )
        }

        item(key = "activity_snapshot") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard()
                    .clickable { onOpenPillar(NightSpecPillar.ACTIVITY, snap.selectedDay) },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Activity",
                            fontFamily = Obs.prose,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = NightSpecPalette.CoolOffWhite,
                        )
                        Text(
                            text = snap.activity.headline,
                            fontFamily = Obs.mono,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = NightSpecPalette.tierAccent(snap.activity.tier),
                            style = TABULAR,
                        )
                    }
                    NightSpecProvenancePill(
                        label = snap.activityDetail.stepsHonestyBadge,
                        accent = NightSpecPalette.Amber,
                    )
                }

                Text(
                    text = snap.activity.subtitle,
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = NightSpecPalette.WarmOffWhite,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    MetricReadoutMini(
                        label = "Active burn",
                        value = snap.activityDetail.activeKcal?.let { "${it.roundToInt()} kcal" } ?: "n/a",
                    )
                    MetricReadoutMini(
                        label = "Med + high",
                        value = "${snap.activityDetail.mediumMin + snap.activityDetail.highMin} min",
                    )
                    MetricReadoutMini(
                        label = "Distance",
                        value = Units.fmtMiles(snap.activityDetail.distanceM),
                    )
                }
            }
        }

        // Daytime Heart Rate & Stress Snapshot Card
        item(key = "daytime_hr_stress_snapshot") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Daytime Heart Rate & Stress",
                            fontFamily = Obs.prose,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = NightSpecPalette.CoolOffWhite,
                        )
                        val latestStr = snap.daytimeHr.latestBpm?.let {
                            val clock = snap.daytimeHr.latestClockLabel?.let { c -> " at $c" } ?: ""
                            "${it.roundToInt()} bpm$clock"
                        } ?: "Wear ring during day"
                        Text(
                            text = "$latestStr · Restorative ${snap.daytimeHr.restorativeMin}m",
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = NightSpecPalette.LightBlue,
                            style = TABULAR,
                        )
                    }

                    summary?.let { s ->
                        val rhrSeries = remember(s) { SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR) }
                        if (rhrSeries != null) {
                            Text(
                                text = "↗ History",
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NightSpecPalette.GrayDark)
                                    .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), RoundedCornerShape(8.dp))
                                    .clickable { activeModalSeries = rhrSeries }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = NightSpecPalette.LightBlue,
                            )
                        }
                    }
                }

                DaytimeHrStickChart(model = snap.daytimeHr, height = 165.dp)

                Text(
                    text = "${snap.symptomStress.stressDayCategory} · ${snap.symptomStress.stressZonesSummary}",
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = NightSpecPalette.GrayLightest,
                )
            }
        }

        // Daily Timeline Events Card
        if (snap.timelineEvents.isNotEmpty()) {
            item(key = "daily_timeline_card") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .nightSpecCard(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Timeline",
                        fontFamily = Obs.prose,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = NightSpecPalette.CoolOffWhite,
                    )
                    for (ev in snap.timelineEvents) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = ev.clockHm,
                                fontFamily = Obs.mono,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = NightSpecPalette.LightBlue,
                                style = TABULAR,
                                modifier = Modifier.width(46.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(NightSpecPalette.BlueMediumBedtime, CircleShape),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ev.title,
                                    fontFamily = Obs.prose,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NightSpecPalette.WarmOffWhite,
                                )
                                Text(
                                    text = ev.subtitle,
                                    fontFamily = Obs.prose,
                                    fontSize = 12.sp,
                                    color = NightSpecPalette.GrayLightest,
                                )
                            }
                        }
                    }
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
private fun InsightsPagedDeck(
    snap: NightSpecSnapshot,
    onInspectDeckPage: (NightSpecInsightPage) -> Unit,
) {
    val pages = snap.insightPages
    if (pages.isEmpty()) return

    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val outerShape = RoundedCornerShape(14.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(NightSpecPalette.CanvasBlack)
            .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), outerShape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(NightSpecPalette.GrayDarkest)
                .background(NightSpecPalette.insightsHeroScrimBrush())
                .padding(top = 14.dp, start = 16.dp, end = 16.dp, bottom = 10.dp),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
            ) { pageIdx ->
                val page = pages[pageIdx]
                val pageOffset = ((pagerState.currentPage - pageIdx) + pagerState.currentPageOffsetFraction)
                val alphaFactor = (1f - abs(pageOffset) * 0.45f).coerceIn(0.45f, 1f)
                val scaleFactor = (1f - abs(pageOffset) * 0.06f).coerceIn(0.92f, 1f)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = alphaFactor
                            scaleX = scaleFactor
                            scaleY = scaleFactor
                        },
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "INSIGHTS DECK · ${pageIdx + 1}/${pages.size}",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                letterSpacing = 1.sp,
                                color = NightSpecPalette.LightBlue,
                            )
                            Text(
                                text = page.title,
                                fontFamily = Obs.prose,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = NightSpecPalette.CoolOffWhite,
                            )
                        }
                        Text(
                            text = "↗ All time",
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(NightSpecPalette.GrayDark)
                                .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), RoundedCornerShape(8.dp))
                                .clickable { onInspectDeckPage(page) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = NightSpecPalette.LightBlue,
                        )
                    }

                    Text(
                        text = page.chartTitle,
                        fontFamily = Obs.prose,
                        fontSize = 13.sp,
                        color = NightSpecPalette.GrayLightest,
                    )

                    when (page.kind) {
                        NightSpecInsightPageKind.COMBINED_TREND -> CombinedBarLineChart(
                            bars = page.barValues,
                            line = page.lineValues,
                            averageLineValue = page.averageValue,
                            height = 175.dp,
                        )

                        NightSpecInsightPageKind.SLEEP_STAGES -> Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SleepDetailChart(
                                stages = snap.sleepDetail.stages,
                                startHm = snap.sleepDetail.startHm,
                                endHm = snap.sleepDetail.endHm,
                                height = 140.dp,
                            )
                            SleepStageDurationChart(sleep = snap.sleepDetail)
                        }

                        NightSpecInsightPageKind.NIGHTTIME_HR -> NighttimeHeartRateChart(
                            hrSeries = page.lineValues,
                            averageBpm = page.averageValue,
                            lowestBpm = snap.sleepDetail.lowestHrBpm,
                            height = 175.dp,
                        )

                        NightSpecInsightPageKind.ACTIVITY_INTENSITY -> ActivityIntensityPhasesChart(
                            buckets96 = page.barValues,
                            height = 170.dp,
                        )

                        NightSpecInsightPageKind.BEDTIME_ADHERENCE -> BedtimeAdherenceView(
                            nights = snap.myHealth.bedtimeNights,
                            idealStartHour24 = snap.myHealth.idealBedStartHour24,
                            idealEndHour24 = snap.myHealth.idealBedEndHour24,
                            height = 180.dp,
                        )
                    }

                    // `#24477B` 12dp corner radius `EffectOnScoreDeltaCard`
                    EffectOnScoreDeltaCard(
                        headline = page.deltaHeadline,
                        detail = page.deltaDetail,
                    )

                    Text(
                        text = page.hintText,
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = NightSpecPalette.GrayLightest,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(NightSpecPalette.pagerShadowBrush()),
        )

        FilledRectanglePagerIndicator(
            pageCount = pages.size,
            currentPage = pagerState.currentPage,
            onSelectPage = { target ->
                scope.launch { pagerState.animateScrollToPage(target) }
            },
            onNext = {
                val next = (pagerState.currentPage + 1) % pages.size
                scope.launch { pagerState.animateScrollToPage(next) }
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ShortcutScoreChip(
    title: String,
    score: Int?,
    tier: NightSpecScoreTier,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = NightSpecScoreTier.sanitizeScore1To100(score)
    val accent = NightSpecPalette.tierAccent(tier)
    Column(
        modifier = modifier
            .nightSpecCard(padding = 12.dp, radius = 12.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title.uppercase(Locale.US),
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            letterSpacing = 0.8.sp,
            color = NightSpecPalette.GrayLightest,
            maxLines = 1,
        )
        Text(
            text = valid?.toString() ?: "Cal",
            fontFamily = Obs.mono,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = if (valid != null) NightSpecPalette.WarmOffWhite else NightSpecPalette.GrayLightest,
            style = TABULAR,
        )
        Text(
            text = tier.label,
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PillarSnapshotCard(
    model: NightSpecPillarModel,
    historyLabel: String,
    onOpenDetail: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard()
            .clickable(onClick = onOpenDetail),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = model.pillar.title,
                    fontFamily = Obs.prose,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = NightSpecPalette.CoolOffWhite,
                )
                Text(
                    text = model.headline,
                    fontFamily = Obs.mono,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NightSpecPalette.tierAccent(model.tier),
                    style = TABULAR,
                )
            }
            Text(
                text = historyLabel,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(NightSpecPalette.GrayDark)
                    .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenHistory)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = NightSpecPalette.LightBlue,
            )
        }

        if (!model.calibration.calibrated) {
            CalibratingArcBadge(status = model.calibration)
        } else {
            Text(
                text = model.subtitle,
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = NightSpecPalette.WarmOffWhite,
            )
        }

        for (contrib in model.contributors.take(3)) {
            ContributorProgressBar(contributor = contrib)
        }
    }
}

@Composable
internal fun MetricReadoutMini(
    label: String,
    value: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label.uppercase(Locale.US),
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            letterSpacing = 0.7.sp,
            color = NightSpecPalette.GrayLightest,
        )
        Text(
            text = value,
            fontFamily = Obs.mono,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = NightSpecPalette.WarmOffWhite,
            style = TABULAR,
        )
    }
}
