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
import androidx.compose.foundation.layout.width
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
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.SummaryViewModel
import java.time.LocalTime
import java.util.Locale

private val TABULAR = TextStyle(fontFeatureSettings = "tnum")

/**
 * Night Spec Tab 3 (`My Health`):
 * Long-horizon cards matching `cardiovascularage`, `cardiocapacity` (honest Jackson age/weight
 * estimate provenance), `sleepdebt` (14-day window with calibrating state when < 5 days),
 * `sleepregularity`, `BedtimeClockView` + `BedtimeAdherenceView` (`#448DC2` ideal window,
 * Hit/Miss legend), `Typical Ranges`, and `DNA Lab` quick portal.
 */
@Composable
fun NightSpecMyHealthScreen(
    vm: SummaryViewModel,
    dnaMatchedCount: Int?,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    syncPhaseText: String,
    onToggleClassic: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDna: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val summary = vm.summary
    var activeModalSeries by remember { mutableStateOf<AllTimeSeriesData?>(null) }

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
    val snap = remember(cardCtx, nowHour) {
        buildNightSpecSnapshot(cardCtx, nowHour = nowHour)
    }
    val mh = snap.myHealth

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(NightSpecPalette.backdropBrush()),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "my_health_top_bar") {
            NightSpecTopBar(
                title = "My Health",
                syncBusy = syncBusy,
                recentlySynced = recentlySynced,
                syncPhaseText = syncPhaseText,
                batteryPct = snap.batteryPct,
                onToggleClassic = onToggleClassic,
                onOpenSettings = onOpenSettings,
            )
        }

        // 1. Cardiovascular Age
        item(key = "cardiovascular_age_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Cardiovascular Age",
                        fontFamily = Obs.serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = NightSpecPalette.CoolOffWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NightSpecProvenancePill(
                        label = "Derived · Finger PWV",
                        accent = NightSpecPalette.LightBlue,
                    )
                }

                if (!mh.cvaCalibration.calibrated || mh.vascularAgeYears == null) {
                    CalibratingArcBadge(status = mh.cvaCalibration)
                    Text(
                        text = "Data from at least 14 nights within the past 30 nights is needed to estimate pulse wave velocity.",
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = NightSpecPalette.GrayLightest,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.1f yr", mh.vascularAgeYears),
                                fontFamily = Obs.serif,
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Medium,
                                color = NightSpecPalette.CoolOffWhite,
                                style = TABULAR,
                                maxLines = 1,
                            )
                            Text(
                                text = mh.cvaComparisonLabel,
                                fontFamily = Obs.prose,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = NightSpecPalette.LightBlue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (mh.pwvMs != null) {
                            MetricReadoutMini(
                                label = "PWV",
                                value = String.format(Locale.US, "%.2f m/s", mh.pwvMs),
                            )
                        }
                    }
                    val profileAge = summary?.profile?.age?.toDouble()
                    if (profileAge != null && profileAge > 10.0) {
                        CvaDeltaGauge(deltaYears = mh.vascularAgeYears - profileAge)
                    }
                    Text(
                        text = "Estimated from overnight photoplethysmography pulse wave velocity across ${mh.pwvSegments ?: 0} clean segments.",
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = NightSpecPalette.GrayLightest,
                    )
                }
            }
        }

        // 2. Cardio Capacity (VO2max) — strictly labeled as Jackson age/weight estimate
        item(key = "cardio_capacity_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Cardio Capacity",
                        fontFamily = Obs.serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = NightSpecPalette.CoolOffWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NightSpecProvenancePill(
                        label = mh.vo2MaxProvenanceBadge,
                        accent = NightSpecPalette.Amber,
                    )
                }

                Text(
                    text = mh.vo2MaxValue?.let { String.format(Locale.US, "%.1f mL/kg/min", it) } ?: "Needs profile age & weight",
                    fontFamily = Obs.serif,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (mh.vo2MaxValue != null) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLightest,
                    style = TABULAR,
                )

                mh.vo2MaxValue?.let { vo2 ->
                    CardioVo2BandMeter(vo2 = vo2)
                }

                Text(
                    text = mh.vo2MaxSummary,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = NightSpecPalette.GrayLightest,
                )
            }
        }

        // 3. Sleep Debt & Sleep Regularity
        item(key = "sleep_debt_and_regularity") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Sleep Debt & Regularity",
                        fontFamily = Obs.serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = NightSpecPalette.CoolOffWhite,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    summary?.let { s ->
                        val sleepSeries = remember(s) { SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION) }
                        if (sleepSeries != null) {
                            Text(
                                text = "↗ History",
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NightSpecPalette.NightSpecSurfaceElevated)
                                    .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), RoundedCornerShape(8.dp))
                                    .clickable { activeModalSeries = sleepSeries }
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

                // 14-day Sleep Debt
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "14-DAY SLEEP DEBT",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        letterSpacing = 0.9.sp,
                        color = NightSpecPalette.LightBlue,
                    )
                    if (!mh.sleepDebtCalibration.calibrated || mh.sleepDebtMin == null) {
                        CalibratingArcBadge(status = mh.sleepDebtCalibration)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = formatHoursHm(mh.sleepDebtMin / 60.0),
                                fontFamily = Obs.serif,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Medium,
                                color = NightSpecPalette.CoolOffWhite,
                                style = TABULAR,
                            )
                            Text(
                                text = "${mh.sleepDebtStateLabel} · Need ${String.format(Locale.US, "%.1f h", mh.sleepNeedHours)}",
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                color = NightSpecPalette.GrayLightest,
                                style = TABULAR,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 14-day Sleep Regularity
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "SLEEP REGULARITY",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        letterSpacing = 0.9.sp,
                        color = NightSpecPalette.LightBlue,
                    )
                    if (!mh.sleepRegularityCalibration.calibrated || mh.sleepRegularityScore == null) {
                        CalibratingArcBadge(status = mh.sleepRegularityCalibration)
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${mh.sleepRegularityScore} · ${mh.sleepRegularityTier.label}",
                                fontFamily = Obs.mono,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = NightSpecPalette.tierAccent(mh.sleepRegularityTier),
                                style = TABULAR,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "14 nights",
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                color = NightSpecPalette.GrayLightest,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        // 4. Bedtime Clock & Bedtime Adherence (`#448DC2` ideal window, Hit/Miss legend)
        item(key = "bedtime_clock_and_adherence") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Bedtime Guidance",
                            fontFamily = Obs.serif,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                            color = NightSpecPalette.CoolOffWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Ideal ${formatHourHm(mh.idealBedStartHour24)} to ${formatHourHm(mh.idealBedEndHour24)}",
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = NightSpecPalette.BlueMediumBedtime,
                            style = TABULAR,
                            maxLines = 1,
                        )
                    }
                    mh.bedtimeAdherenceHitRatePct?.let { pct ->
                        Text(
                            text = "$pct% hit",
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = NightSpecPalette.LightBlue,
                            style = TABULAR,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    BedtimeClockView(
                        idealStartHour24 = mh.idealBedStartHour24,
                        idealEndHour24 = mh.idealBedEndHour24,
                        medianWakeHour24 = mh.medianWakeHour24,
                        sizeDp = 148.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MetricReadoutMini(
                            label = "Ideal bedtime",
                            value = "${formatHourHm(mh.idealBedStartHour24)} to ${formatHourHm(mh.idealBedEndHour24)}",
                        )
                        MetricReadoutMini(
                            label = "Median wake-up",
                            value = formatHourHm(mh.medianWakeHour24),
                        )
                        Text(
                            text = "Start winding down 45 minutes before your ideal window in dim light.",
                            fontFamily = Obs.prose,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = NightSpecPalette.GrayLightest,
                        )
                    }
                }

                BedtimeAdherenceView(
                    nights = mh.bedtimeNights,
                    idealStartHour24 = mh.idealBedStartHour24,
                    idealEndHour24 = mh.idealBedEndHour24,
                    height = 200.dp,
                )
            }
        }

        // 5. Typical Ranges (each row tappable into AllTimeGraphDialog)
        item(key = "typical_ranges_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Typical Ranges (30-day P25 to P75)",
                    fontFamily = Obs.prose,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = NightSpecPalette.CoolOffWhite,
                )

                for (row in mh.typicalRanges) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NightSpecPalette.NightSpecSurfaceElevated)
                            .clickable {
                                val s = summary ?: return@clickable
                                activeModalSeries = when (row.id) {
                                    "hrv" -> SummaryAllTimeSeries.forTrend(s, TrendMetric.HRV)
                                    "rhr" -> SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR)
                                    "sleep" -> SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION)
                                    "breath" -> SummaryAllTimeSeries.breathRate(s)
                                    "temp" -> SummaryAllTimeSeries.forTrend(s, TrendMetric.SKIN_TEMP)
                                    else -> null
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = row.title,
                                    fontFamily = Obs.prose,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = NightSpecPalette.WarmOffWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Typical ${row.typicalRangeText}",
                                    fontFamily = Obs.mono,
                                    fontSize = 11.sp,
                                    color = NightSpecPalette.GrayLightest,
                                    style = TABULAR,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = row.latestText,
                                    fontFamily = Obs.mono,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = NightSpecPalette.CoolOffWhite,
                                    style = TABULAR,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Text(
                                    text = "${row.statusLabel} ↗",
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    color = if (row.withinRange) NightSpecPalette.LightBlue else NightSpecPalette.Amber,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        TypicalRangeBar(withinRange = row.withinRange)
                    }
                }
            }
        }

        // 6. DNA Lab Quick Portal
        item(key = "dna_lab_portal") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .nightSpecCard()
                    .clickable(onClick = onOpenDna),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "DNA Lab",
                        fontFamily = Obs.prose,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = NightSpecPalette.CoolOffWhite,
                    )
                    Text(
                        text = if (dnaMatchedCount != null && dnaMatchedCount > 0) {
                            "$dnaMatchedCount matched genetic traits, polygenic scores, and ring synergy."
                        } else {
                            "Explore local VCF traits, pharmacogenomics, and polygenic scores."
                        },
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = NightSpecPalette.GrayLightest,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Open ›",
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = NightSpecPalette.LightBlue,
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
