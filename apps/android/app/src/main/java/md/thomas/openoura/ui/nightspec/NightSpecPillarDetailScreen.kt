package md.thomas.openoura.ui.nightspec

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import java.time.LocalTime
import java.util.Locale

private val TABULAR = TextStyle(fontFeatureSettings = "tnum")

/**
 * Full-screen Night Spec drill-in detail view for Readiness, Sleep, or Activity.
 */
@Composable
fun NightSpecPillarDetailScreen(
    pillar: NightSpecPillar,
    initialDay: String?,
    ctx: CardContext,
    onBack: () -> Unit,
    onOpenDayReport: (String, Boolean) -> Unit,
    onOpenDomain: (DataDomain) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeDay by remember(initialDay) { mutableStateOf(initialDay) }
    var activeModalSeries by remember { mutableStateOf<AllTimeSeriesData?>(null) }

    val nowHour = remember { LocalTime.now().hour }
    val snap = remember(ctx, activeDay, nowHour) {
        buildNightSpecSnapshot(ctx, selectedDay = activeDay, nowHour = nowHour)
    }
    val model = when (pillar) {
        NightSpecPillar.READINESS -> snap.readiness
        NightSpecPillar.SLEEP -> snap.sleep
        NightSpecPillar.ACTIVITY -> snap.activity
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(NightSpecPalette.backdropBrush()),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "detail_top_bar") {
            val days = snap.availableDays
            val idx = snap.selectedDay?.let { days.indexOf(it).coerceAtLeast(0) } ?: 0
            val hasOlder = days.isNotEmpty() && idx < days.lastIndex
            val hasNewer = days.isNotEmpty() && idx > 0

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "‹ Back",
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(NightSpecPalette.NightSpecSurfaceSlate)
                        .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), RoundedCornerShape(10.dp))
                        .clickable(onClick = onBack)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = NightSpecPalette.CoolOffWhite,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = pillar.title,
                    fontFamily = Obs.serif,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = NightSpecPalette.CoolOffWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (days.isNotEmpty() && snap.selectedDay != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "‹",
                            modifier = Modifier
                                .then(if (hasOlder) Modifier.clickable { activeDay = days[idx + 1] } else Modifier)
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            fontSize = 18.sp,
                            color = if (hasOlder) NightSpecPalette.LightBlue else NightSpecPalette.GrayLight.copy(alpha = 0.3f),
                        )
                        Text(
                            text = snap.selectedDay.takeLast(5),
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = NightSpecPalette.GrayLightest,
                            style = TABULAR,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = "›",
                            modifier = Modifier
                                .then(if (hasNewer) Modifier.clickable { activeDay = days[idx - 1] } else Modifier)
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            fontSize = 18.sp,
                            color = if (hasNewer) NightSpecPalette.LightBlue else NightSpecPalette.GrayLight.copy(alpha = 0.3f),
                        )
                    }
                }
            }
        }

        // Hero score / calibration card
        item(key = "pillar_hero") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!model.calibration.calibrated) {
                    CalibratingArcBadge(status = model.calibration)
                } else {
                    Text(
                        text = model.headline,
                        fontFamily = Obs.mono,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = NightSpecPalette.tierAccent(model.tier),
                        style = TABULAR,
                    )
                }
                Text(
                    text = model.subtitle,
                    fontFamily = Obs.prose,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = NightSpecPalette.WarmOffWhite,
                )
            }
        }

        // Pillar-specific primary chart
        item(key = "pillar_primary_chart") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (pillar) {
                    NightSpecPillar.READINESS -> {
                        val hrv14 = ctx.summary.nightlySeries { it.hrvMs?.takeIf { v -> v > 0.0 } }.map { it.value }.takeLast(14)
                        val sleep14 = ctx.summary.nightlySeries { (it.metrics?.asleepMin?.div(60.0) ?: it.inBedH)?.takeIf { v -> v > 0.0 } }.map { it.value }.takeLast(14)
                        Text(
                            text = "14-day HRV and sleep recovery balance",
                            fontFamily = Obs.prose,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = NightSpecPalette.CoolOffWhite,
                        )
                        CombinedBarLineChart(
                            bars = sleep14,
                            line = hrv14,
                            averageLineValue = hrv14.takeIf { it.isNotEmpty() }?.average(),
                        )
                    }

                    NightSpecPillar.SLEEP -> {
                        SleepHypnogramHeader(sleep = snap.sleepDetail)
                        SleepDetailChart(
                            stages = snap.sleepDetail.stages,
                            startHm = snap.sleepDetail.startHm,
                            endHm = snap.sleepDetail.endHm,
                        )
                        SleepStageDurationChart(sleep = snap.sleepDetail)
                        val hrNight = snap.insightPages.firstOrNull { it.kind == NightSpecInsightPageKind.NIGHTTIME_HR }
                        if (hrNight != null && hrNight.lineValues.size >= 2) {
                            Text(
                                text = "Overnight Heart Rate",
                                fontFamily = Obs.prose,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = NightSpecPalette.CoolOffWhite,
                            )
                            NighttimeHeartRateChart(
                                hrSeries = hrNight.lineValues,
                                averageBpm = hrNight.averageValue,
                                lowestBpm = snap.sleepDetail.lowestHrBpm,
                                height = 148.dp,
                            )
                        }
                        NightlyMovementsChartBars(bars = snap.sleepDetail.movementBars)
                    }

                    NightSpecPillar.ACTIVITY -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "96-slot intensity phases",
                                fontFamily = Obs.serif,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Medium,
                                color = NightSpecPalette.CoolOffWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            NightSpecProvenancePill(
                                label = snap.activityDetail.stepsHonestyBadge,
                                accent = NightSpecPalette.Amber,
                            )
                        }
                        ActivityIntensityPhasesChart(buckets96 = snap.activityDetail.buckets96)
                        if (snap.activityDetail.workoutSummaries.isNotEmpty()) {
                            for (w in snap.activityDetail.workoutSummaries) {
                                Text(
                                    text = w,
                                    fontFamily = Obs.mono,
                                    fontSize = 12.sp,
                                    color = NightSpecPalette.LightBlue,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Contributors list (grouped into Recovery / Sleep / Body balance for Readiness)
        item(key = "pillar_contributors") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Contributors",
                    fontFamily = Obs.prose,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = NightSpecPalette.CoolOffWhite,
                )

                if (pillar == NightSpecPillar.READINESS) {
                    for (group in ReadinessContributorGroupKind.entries) {
                        val items = model.contributors.filter { it.group == group }
                        if (items.isNotEmpty()) {
                            Text(
                                text = group.title.uppercase(Locale.US),
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                                color = NightSpecPalette.LightBlue,
                            )
                            for (c in items) {
                                ContributorDetailBlock(
                                    contributor = c,
                                    onClick = {
                                        activeModalSeries = contributorAllTimeSeries(c.id, ctx.summary)
                                    },
                                )
                            }
                        }
                    }
                } else {
                    for (c in model.contributors) {
                        ContributorDetailBlock(
                            contributor = c,
                            onClick = {
                                activeModalSeries = contributorAllTimeSeries(c.id, ctx.summary)
                            },
                        )
                    }
                }
            }
        }

        // Deep-dive action buttons
        item(key = "pillar_actions") {
            val targetDomain = when (pillar) {
                NightSpecPillar.READINESS -> DataDomain.RECOVERY
                NightSpecPillar.SLEEP -> DataDomain.SLEEP
                NightSpecPillar.ACTIVITY -> DataDomain.ACTIVITY
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                snap.selectedDay?.let { day ->
                    if (pillar == NightSpecPillar.SLEEP || pillar == NightSpecPillar.ACTIVITY) {
                        Text(
                            text = "Full Day Report ›",
                            modifier = Modifier
                                .fillMaxWidth()
                                .nightSpecCard(
                                    padding = 14.dp,
                                    onClick = { onOpenDayReport(day, pillar == NightSpecPillar.SLEEP) },
                                ),
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = NightSpecPalette.LightBlue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = "Open ${targetDomain.title} Domain ›",
                    modifier = Modifier
                        .fillMaxWidth()
                        .nightSpecCard(padding = 14.dp, onClick = { onOpenDomain(targetDomain) }),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NightSpecPalette.LightBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
private fun ContributorDetailBlock(
    contributor: NightSpecContributor,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        ContributorProgressBar(contributor = contributor)
        Text(
            text = contributor.detail,
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = NightSpecPalette.GrayLightest,
        )
    }
}

private fun contributorAllTimeSeries(
    contributorId: String,
    summary: md.thomas.openoura.data.Summary,
): AllTimeSeriesData? = when (contributorId) {
    "hrv_balance" -> SummaryAllTimeSeries.forTrend(summary, TrendMetric.HRV)
    "resting_heart_rate", "time_in_recovery_state" -> SummaryAllTimeSeries.forTrend(summary, TrendMetric.RESTING_HR)
    "total_sleep" -> SummaryAllTimeSeries.forTrend(summary, TrendMetric.SLEEP_DURATION)
    "deep_sleep", "restorative_sleep" -> SummaryAllTimeSeries.deepSleep(summary)
    "rem_sleep" -> SummaryAllTimeSeries.remSleep(summary)
    "efficiency", "time_awake", "sleep_fragmentation", "restfulness", "latency" ->
        SummaryAllTimeSeries.sleepEfficiency(summary)
    "body_temperature" -> SummaryAllTimeSeries.forTrend(summary, TrendMetric.SKIN_TEMP)
    "respiratory_rate", "nighttime_breathing" -> SummaryAllTimeSeries.breathRate(summary)
    "meet_daily_goals", "move_every_hour", "stay_active", "training_frequency" ->
        SummaryAllTimeSeries.forTrend(summary, TrendMetric.ACTIVE_CALORIES)
    else -> null
}
