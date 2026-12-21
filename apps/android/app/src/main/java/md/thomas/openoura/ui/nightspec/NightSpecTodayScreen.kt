package md.thomas.openoura.ui.nightspec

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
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
    selectedDayOverride: String? = null,
    onSelectedDayChange: ((String) -> Unit)? = null,
) {
    val summary = vm.summary
    var localSelectedDay by remember { mutableStateOf<String?>(null) }
    val effectiveSelectedDay = selectedDayOverride ?: localSelectedDay
    val updateSelectedDay: (String) -> Unit = { day ->
        localSelectedDay = day
        onSelectedDayChange?.invoke(day)
    }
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
    val snap = remember(cardCtx, effectiveSelectedDay, nowHour) {
        buildNightSpecSnapshot(
            ctx = cardCtx,
            selectedDay = effectiveSelectedDay,
            nowHour = nowHour,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(NightSpecPalette.backdropBrush()),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 84.dp),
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
                    onSelectDay = updateSelectedDay,
                )
            }

            // Oura 4 circular score shortcut ribbon right below the clean 3-slot header
            item(key = "oura_score_ribbon") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OuraScoreDial(
                        score = snap.readiness.score,
                        label = "Readiness",
                        accent = NightSpecPalette.tierAccent(snap.readiness.tier),
                        onClick = { onOpenPillar(NightSpecPillar.READINESS, snap.selectedDay) },
                    )
                    OuraScoreDial(
                        score = snap.sleep.score,
                        label = "Sleep",
                        accent = NightSpecPalette.tierAccent(snap.sleep.tier),
                        onClick = { onOpenPillar(NightSpecPillar.SLEEP, snap.selectedDay) },
                    )
                    OuraScoreDial(
                        score = snap.activity.score,
                        label = "Activity",
                        accent = NightSpecPalette.Cyan,
                        onClick = { onOpenPillar(NightSpecPillar.ACTIVITY, snap.selectedDay) },
                    )
                    OuraScoreDial(
                        score = snap.daytimeHr.latestBpm?.roundToInt(),
                        label = "Day HR",
                        accent = NightSpecPalette.LightBlue,
                        showCrown = false,
                        onClick = {
                            summary?.let { s ->
                                activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR)
                            }
                        },
                    )
                    OuraScoreDial(
                        score = snap.batteryPct,
                        label = "Ring %",
                        accent = if ((snap.batteryPct ?: 100) <= 20) NightSpecPalette.Coral else NightSpecPalette.GrayLightest,
                        showCrown = false,
                        onClick = onOpenSettings,
                    )
                }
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
                    .nightSpecCard(onClick = { onOpenPillar(NightSpecPillar.ACTIVITY, snap.selectedDay) }),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "Activity",
                                fontFamily = Obs.serif,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                                color = NightSpecPalette.CoolOffWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = snap.activity.headline,
                                fontFamily = Obs.mono,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = NightSpecPalette.tierAccent(snap.activity.tier),
                                style = TABULAR,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetricReadoutMini(
                        label = "Active burn",
                        value = snap.activityDetail.activeKcal?.let { "${it.roundToInt()} kcal" } ?: "n/a",
                        modifier = Modifier.weight(1f),
                    )
                    MetricReadoutMini(
                        label = "Med + high",
                        value = "${snap.activityDetail.mediumMin + snap.activityDetail.highMin} min",
                        modifier = Modifier.weight(1f),
                    )
                    MetricReadoutMini(
                        label = "Distance",
                        value = Units.fmtMiles(snap.activityDetail.distanceM),
                        modifier = Modifier.weight(1f),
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Daytime Heart Rate & Stress",
                            fontFamily = Obs.serif,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Medium,
                            color = NightSpecPalette.CoolOffWhite,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val latestStr = snap.daytimeHr.latestBpm?.let {
                            val clock = snap.daytimeHr.latestClockLabel?.let { c -> " at $c" } ?: ""
                            "${it.roundToInt()} bpm$clock"
                        } ?: "Wear ring during day"
                        Text(
                            text = "$latestStr · Restorative ${snap.daytimeHr.restorativeMin}m",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = NightSpecPalette.LightBlue,
                            style = TABULAR,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    summary?.let { s ->
                        val rhrSeries = remember(s) { SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR) }
                        if (rhrSeries != null) {
                            Text(
                                text = "↗ History",
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NightSpecPalette.NightSpecSurfaceElevated)
                                    .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), RoundedCornerShape(8.dp))
                                    .clickable { activeModalSeries = rhrSeries }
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

                DaytimeHrStickChart(model = snap.daytimeHr, height = 165.dp)

                Text(
                    text = "${snap.symptomStress.stressDayCategory} · ${snap.symptomStress.stressZonesSummary}",
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = NightSpecPalette.GrayLightest,
                )
            }
        }

        // Connected vertical Timeline rail matching Oura 4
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
                        fontFamily = Obs.serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = NightSpecPalette.CoolOffWhite,
                    )
                    snap.timelineEvents.forEachIndexed { idx, ev ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = ev.clockHm,
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = NightSpecPalette.LightBlue,
                                style = TABULAR,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.width(50.dp).padding(top = 2.dp),
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 5.dp)
                                        .size(8.dp)
                                        .background(NightSpecPalette.LightBlue, CircleShape),
                                )
                                if (idx < snap.timelineEvents.lastIndex) {
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height(34.dp)
                                            .background(NightSpecPalette.NightSpecHairline),
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f).padding(bottom = if (idx < snap.timelineEvents.lastIndex) 8.dp else 0.dp),
                            ) {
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
        } // end LazyColumn

        // Floating `+` quick action FAB matching Oura 4
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 18.dp)
                .size(50.dp)
                .clip(CircleShape)
                .background(NightSpecPalette.CoolOffWhite)
                .clickable(role = Role.Button) {
                    val s = summary
                    if (s != null) {
                        activeModalSeries = SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR)
                    } else {
                        onOpenSettings()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "+",
                fontFamily = Obs.prose,
                fontSize = 26.sp,
                fontWeight = FontWeight.Light,
                color = NightSpecPalette.NightSpecBackdropTop,
                textAlign = TextAlign.Center,
            )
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
    val outerShape = RoundedCornerShape(18.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(NightSpecPalette.NightSpecSurfaceSlate)
            .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), outerShape),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(NightSpecPalette.NightSpecSurfaceElevated)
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "INSIGHTS DECK · ${pageIdx + 1}/${pages.size}",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                letterSpacing = 1.sp,
                                color = NightSpecPalette.LightBlue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = page.title,
                                fontFamily = Obs.serif,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Medium,
                                color = NightSpecPalette.CoolOffWhite,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = "↗ All time",
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(NightSpecPalette.NightSpecSurfaceSlate)
                                .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), RoundedCornerShape(8.dp))
                                .clickable { onInspectDeckPage(page) }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = NightSpecPalette.LightBlue,
                            maxLines = 1,
                            softWrap = false,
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
private fun PillarSnapshotCard(
    model: NightSpecPillarModel,
    historyLabel: String,
    onOpenDetail: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(onClick = onOpenDetail),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = model.pillar.title,
                    fontFamily = Obs.serif,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = NightSpecPalette.CoolOffWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = model.headline,
                    fontFamily = Obs.mono,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NightSpecPalette.tierAccent(model.tier),
                    style = TABULAR,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = historyLabel,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(NightSpecPalette.NightSpecSurfaceElevated)
                    .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenHistory)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = NightSpecPalette.LightBlue,
                maxLines = 1,
                softWrap = false,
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
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label.uppercase(Locale.US),
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            letterSpacing = 0.6.sp,
            color = NightSpecPalette.GrayLightest,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            fontFamily = Obs.mono,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = NightSpecPalette.WarmOffWhite,
            style = TABULAR,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
