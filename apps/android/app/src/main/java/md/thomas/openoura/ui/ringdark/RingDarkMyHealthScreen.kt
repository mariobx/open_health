package md.thomas.openoura.ui.ringdark

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.SummaryTrendAdapter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun RingDarkMyHealthScreen(
    s: Summary?,
    livePulse: Core.LivePulse,
    dnaMatchedCount: Int?,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    onToggleUiMode: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenDomain: (DataDomain) -> Unit,
    onOpenTrends: (TrendMetric) -> Unit,
    onOpenDna: () -> Unit,
    onOpenAllDays: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val batteryPct = s?.device?.batteryPct?.takeIf { it in 0..100 }
    val daysCount = s?.days?.size ?: 0

    val trendQuickItems = remember(s) {
        buildTrendQuickStrip(s)
    }

    val domainTiles = remember(s, livePulse) {
        buildDomainTileSpecs(s, livePulse, onOpenDomain)
    }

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
            item(key = "my_health_header") {
                RingDarkTopHeader(
                    title = "My Health",
                    subtitle = "Long term health, trends, domains, and genetics",
                    batteryPct = batteryPct,
                    syncBusy = syncBusy,
                    recentlySynced = recentlySynced,
                    onOpenSync = onOpenSync,
                    onToggleUiMode = onToggleUiMode,
                )
            }

            // 1. Long-Term Health Horizon Bento (2x2)
            item(key = "horizon_header") {
                RingDarkSectionHeader(title = "Health Horizon")
            }

            item(key = "horizon_row_1") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CardioAgeHorizonCard(
                        s = s,
                        onClick = { onOpenDomain(DataDomain.HEART) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    Vo2MaxHorizonCard(
                        s = s,
                        onClick = { onOpenDomain(DataDomain.HEART) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }

            item(key = "horizon_row_2") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SleepDebtHorizonCard(
                        s = s,
                        onClick = { onOpenDomain(DataDomain.SLEEP) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    DnaLabHorizonCard(
                        matchedCount = dnaMatchedCount,
                        onClick = onOpenDna,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }

            // 2. Interactive Trends Quick-Strip
            item(key = "trends_strip_header") {
                RingDarkSectionHeader(
                    title = "Trends Quick Strip",
                    actionLabel = "Explore trends ›",
                    onAction = { onOpenTrends(TrendMetric.HRV) },
                )
            }

            item(key = "trends_quick_strip") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (item in trendQuickItems) {
                        TrendQuickCard(
                            item = item,
                            onClick = { onOpenTrends(item.metric) },
                        )
                    }
                }
            }

            // 3. Eight Luminous Color-Coded Domain Bento Tiles
            item(key = "domains_header") {
                RingDarkSectionHeader(title = "Data Domains")
            }

            for (pair in domainTiles.chunked(2)) {
                item(key = "domain_row_${pair.joinToString("_") { it.domain.name }}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        for (spec in pair) {
                            LuminousDomainBentoTile(
                                spec = spec,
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

            // 4. All Days History Browser Card
            item(key = "all_days_browser") {
                AllDaysHistoryCard(
                    daysCount = daysCount,
                    onClick = onOpenAllDays,
                )
            }
        }
    }
}

// Long-Term Health Horizon Bento Cards

@Composable
private fun CardioAgeHorizonCard(
    s: Summary?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardio = s?.cardio
    val vAge = cardio?.vascularAge?.takeIf { it.isFinite() && it > 0.0 }
    val cAge = cardio?.chronologicalAge?.takeIf { it.isFinite() && it > 0.0 }
    val pwv = cardio?.pwvMs?.takeIf { it.isFinite() && it > 0.0 }
    val deltaYears = if (vAge != null && cAge != null) vAge - cAge else null

    val accent = when {
        deltaYears == null -> RingDarkTokens.alert
        deltaYears <= -1.0 -> RingDarkTokens.good
        deltaYears <= 2.0 -> RingDarkTokens.accentSleep
        else -> RingDarkTokens.bad
    }

    val shape = RoundedCornerShape(RingDarkTokens.cardRadius)
    Column(
        modifier = modifier
            .heightIn(min = 136.dp)
            .clip(shape)
            .ringDarkCard(padding = 14.dp, radius = RingDarkTokens.cardRadius)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "CARDIO AGE",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
                color = RingDarkTokens.muted,
            )
            Box(Modifier.size(8.dp).background(accent, CircleShape))
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val mainVal = when {
                deltaYears != null -> {
                    val sign = if (deltaYears >= 0) "+" else "-"
                    "$sign${abs(deltaYears).roundToInt()} yrs"
                }
                vAge != null -> "${vAge.roundToInt()} yrs"
                else -> "Calibrating"
            }
            Text(
                text = mainVal,
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.prose,
                fontSize = if (vAge != null) 22.sp else 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
                maxLines = 1,
            )
            val detail = when {
                pwv != null -> String.format(Locale.US, "PWV %.1f m/s", pwv)
                vAge != null -> "Vascular estimate"
                else -> "Needs overnight PPG"
            }
            Text(
                text = detail,
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = RingDarkTokens.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Vo2MaxHorizonCard(
    s: Summary?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vo2 = s?.fitness?.vo2max?.takeIf { it.isFinite() && it > 0.0 }
    val tierText = when {
        vo2 == null -> "Pending"
        vo2 >= 50.0 -> "Peak"
        vo2 >= 42.0 -> "High"
        vo2 >= 35.0 -> "Fair"
        else -> "Low"
    }
    val accent = when {
        vo2 == null -> RingDarkTokens.muted
        vo2 >= 42.0 -> RingDarkTokens.good
        vo2 >= 35.0 -> RingDarkTokens.accentSleep
        else -> RingDarkTokens.bad
    }
    val shape = RoundedCornerShape(RingDarkTokens.cardRadius)
    Column(
        modifier = modifier
            .heightIn(min = 136.dp)
            .clip(shape)
            .ringDarkCard(padding = 14.dp, radius = RingDarkTokens.cardRadius)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "VO2MAX",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
                color = RingDarkTokens.muted,
            )
            RingDarkStatusPill(text = tierText, accent = accent)
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = vo2?.let { String.format(Locale.US, "%.1f", it) } ?: "N/A",
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.prose,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
                maxLines = 1,
            )
            Text(
                text = if (vo2 != null) "mL/kg/min aerobic fit" else "Log walks or runs",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = RingDarkTokens.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SleepDebtHorizonCard(
    s: Summary?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val debt = s?.sleepDebt?.takeIf { it.valid && it.debtMin.isFinite() }
    val state = debt?.state ?: "none"
    val accent = when {
        debt == null -> RingDarkTokens.muted
        state == "high" -> RingDarkTokens.alert
        state == "moderate" -> RingDarkTokens.bad
        state == "low" -> RingDarkTokens.accentSleep
        else -> RingDarkTokens.good
    }
    val stateLabel = when {
        debt == null -> "Building"
        state == "high" -> "High"
        state == "moderate" -> "Moderate"
        state == "low" -> "Low"
        else -> "None"
    }
    val fillFrac = if (debt != null) (debt.debtMin / 540.0).toFloat().coerceIn(0f, 1f) else 0f

    val shape = RoundedCornerShape(RingDarkTokens.cardRadius)
    Column(
        modifier = modifier
            .heightIn(min = 136.dp)
            .clip(shape)
            .ringDarkCard(padding = 14.dp, radius = RingDarkTokens.cardRadius)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "14D DEBT",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
                color = RingDarkTokens.muted,
            )
            RingDarkStatusPill(text = stateLabel, accent = accent)
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = debt?.let { formatMinutesShort(it.debtMin) } ?: "N/A",
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.prose,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
                maxLines = 1,
            )
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            ) {
                val r = size.height / 2f
                val corner = CornerRadius(r, r)
                drawRoundRect(color = RingDarkTokens.trackDark, size = size, cornerRadius = corner)
                val w = (size.width * fillFrac).coerceIn(0f, size.width)
                if (w > 1f) {
                    drawRoundRect(
                        color = accent,
                        size = Size(w, size.height),
                        cornerRadius = corner,
                    )
                }
            }
            Text(
                text = debt?.let { "Need ${formatHoursShort(it.needH)}/night" } ?: "Needs 5 staged nights",
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = RingDarkTokens.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DnaLabHorizonCard(
    matchedCount: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = RingDarkTokens.accentRestorative
    val shape = RoundedCornerShape(RingDarkTokens.cardRadius)
    Column(
        modifier = modifier
            .heightIn(min = 136.dp)
            .clip(shape)
            .ringDarkCard(
                padding = 14.dp,
                radius = RingDarkTokens.cardRadius,
                glowTop = accent.copy(alpha = 0.42f),
                glowBottom = RingDarkTokens.borderGlowBottom,
            )
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "DNA LAB",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
                color = RingDarkTokens.muted,
            )
            RingDarkStatusPill(
                text = if (matchedCount != null && matchedCount > 0) "Loaded" else "595K SNPs",
                accent = accent,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = if (matchedCount != null && matchedCount > 0) "$matchedCount traits" else "Genome",
                style = RingDarkTokens.tabularStyle,
                fontFamily = Obs.prose,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
                maxLines = 1,
            )
            Text(
                text = "APOE, MTHFR, PGS & lookup",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = RingDarkTokens.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// Interactive Trends Quick-Strip

private data class TrendQuickItem(
    val metric: TrendMetric,
    val label: String,
    val latestText: String,
    val series14d: List<Double>,
    val accent: Color,
)

private fun buildTrendQuickStrip(s: Summary?): List<TrendQuickItem> {
    val metrics = listOf(
        Triple(TrendMetric.HRV, "HRV", RingDarkTokens.good),
        Triple(TrendMetric.RESTING_HR, "Resting HR", RingDarkTokens.accentSleep),
        Triple(TrendMetric.SLEEP_DURATION, "Sleep", RingDarkTokens.deep),
        Triple(TrendMetric.STEPS, "Steps", RingDarkTokens.accentActivity),
        Triple(TrendMetric.SKIN_TEMP, "Skin Temp", RingDarkTokens.accentStress),
        Triple(TrendMetric.BLOOD_OXYGEN, "Blood O2", RingDarkTokens.rem),
    )
    return metrics.map { (metric, label, accent) ->
        val values = if (s != null) {
            SummaryTrendAdapter.buildAllDailyPoints(s, metric)
                .values
                .map { it.value }
                .filter { it.isFinite() }
                .takeLast(14)
        } else {
            emptyList()
        }
        val latest = values.lastOrNull()
        val latestText = if (latest != null && latest.isFinite()) {
            metric.formatValue(latest)
        } else {
            "No data"
        }
        TrendQuickItem(
            metric = metric,
            label = label,
            latestText = latestText,
            series14d = values,
            accent = accent,
        )
    }
}

@Composable
private fun TrendQuickCard(
    item: TrendQuickItem,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .width(146.dp)
            .clip(shape)
            .ringDarkCard(padding = 12.dp, radius = 14.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = item.label.uppercase(),
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            letterSpacing = 0.8.sp,
            color = RingDarkTokens.muted,
            maxLines = 1,
        )
        Text(
            text = item.latestText,
            style = RingDarkTokens.tabularStyle,
            fontFamily = Obs.prose,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.series14d.size >= 2) {
            GlowingAreaSparkline(
                series = item.series14d,
                accent = item.accent,
                height = 34.dp,
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "Needs 2+ days",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = RingDarkTokens.muted,
                )
            }
        }
    }
}

// 8 Luminous Color-Coded Data Domain Bento Tiles

private data class DomainBentoSpec(
    val domain: DataDomain,
    val badge: String,
    val accent: Color,
    val isLive: Boolean,
    val onClick: () -> Unit,
)

private fun buildDomainTileSpecs(
    s: Summary?,
    livePulse: Core.LivePulse,
    onOpenDomain: (DataDomain) -> Unit,
): List<DomainBentoSpec> {
    val validBpm = (livePulse.latestBpm ?: s?.vitals?.hr?.latest)?.takeIf { it.isFinite() }
    val heartBadge = when {
        validBpm != null -> "${validBpm.roundToInt()} BPM"
        livePulse.beatsToday > 0 -> "${livePulse.beatsToday} BEATS"
        else -> "HR · HRV"
    }
    val nightsCount = s?.nights?.size ?: 0
    val sleepDebt = s?.sleepDebt?.takeIf { it.valid && it.debtMin.isFinite() }
    val sleepBadge = when {
        sleepDebt != null -> "${formatMinutesShort(sleepDebt.debtMin)} DEBT"
        nightsCount > 0 -> "$nightsCount NIGHTS"
        else -> "NO NIGHTS"
    }
    val latestSteps = s?.activityDaily?.entries?.maxByOrNull { it.key }?.value?.steps?.takeIf { it.isFinite() }
    val activityBadge = latestSteps?.let { "${formatStepsCount(it)} STEPS" } ?: "STEPS · MI"
    val hrvLatest = s?.vitals?.hrv?.latest?.takeIf { it.isFinite() && it > 0.0 }
    val recoveryBadge = hrvLatest?.let { "HRV ${it.roundToInt()} MS" } ?: "READINESS"
    val latestTemp = s?.nights?.lastOrNull { it.skinTemp != null }?.skinTemp
    val bodyBadge = latestTemp?.takeIf { it.isFinite() }?.let {
        String.format(Locale.US, "%.1f°F", it * 9.0 / 5.0 + 32.0)
    } ?: "TEMP · SPO2"
    val battery = s?.device?.batteryPct?.takeIf { it in 0..100 }
    val ringBadge = battery?.let { "$it% BATTERY" } ?: "DEVICE"

    fun spec(domain: DataDomain, badge: String, isLive: Boolean = false) = DomainBentoSpec(
        domain = domain,
        badge = badge,
        accent = RingDarkTokens.domainColor(domain),
        isLive = isLive,
        onClick = { onOpenDomain(domain) },
    )

    return listOf(
        spec(DataDomain.HEART, heartBadge, isLive = validBpm != null),
        spec(DataDomain.SLEEP, sleepBadge),
        spec(DataDomain.ACTIVITY, activityBadge),
        spec(DataDomain.RECOVERY, recoveryBadge),
        spec(DataDomain.BODY, bodyBadge),
        spec(DataDomain.RHYTHM, "24H · WEEK"),
        spec(DataDomain.LINKS, "PATTERNS"),
        spec(DataDomain.RING, ringBadge),
    )
}

@Composable
private fun LuminousDomainBentoTile(
    spec: DomainBentoSpec,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(RingDarkTokens.cardRadius)
    Column(
        modifier = modifier
            .heightIn(min = 148.dp)
            .clip(shape)
            .ringDarkCard(
                padding = 14.dp,
                radius = RingDarkTokens.cardRadius,
                glowTop = spec.accent.copy(alpha = 0.34f),
                glowBottom = RingDarkTokens.borderGlowBottom,
            )
            .clickable(onClick = spec.onClick),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(spec.accent.copy(alpha = 0.16f), CircleShape)
                    .border(BorderStroke(1.dp, spec.accent.copy(alpha = 0.38f)), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                LuminousDomainIcon(domain = spec.domain, color = spec.accent)
            }
            Spacer(Modifier.width(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (spec.isLive) {
                    Box(Modifier.size(6.dp).background(RingDarkTokens.good, CircleShape))
                }
                Text(
                    text = spec.badge,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (spec.isLive) RingDarkTokens.good else RingDarkTokens.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(
            modifier = Modifier.padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = spec.domain.title,
                fontFamily = Obs.serif,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = RingDarkTokens.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = spec.domain.description,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = RingDarkTokens.ink2,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LuminousDomainIcon(
    domain: DataDomain,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(17.dp)) {
        val w = size.width
        val h = size.height
        val strokePx = 1.5.dp.toPx()
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (domain) {
            DataDomain.HEART -> {
                val p = Path().apply {
                    moveTo(w * 0.08f, h * 0.56f)
                    lineTo(w * 0.30f, h * 0.56f)
                    lineTo(w * 0.42f, h * 0.22f)
                    lineTo(w * 0.56f, h * 0.82f)
                    lineTo(w * 0.68f, h * 0.44f)
                    lineTo(w * 0.92f, h * 0.56f)
                }
                drawPath(p, color = color, style = stroke)
            }
            DataDomain.SLEEP -> {
                val r = w * 0.36f
                val cx = w * 0.50f
                val cy = h * 0.50f
                val moon = Path().apply {
                    arcTo(Rect(cx - r, cy - r, cx + r, cy + r), 285f, -230f, true)
                    cubicTo(w * 0.46f, h * 0.60f, w * 0.42f, h * 0.40f, w * 0.59f, h * 0.15f)
                    close()
                }
                drawPath(moon, color = color, style = stroke)
            }
            DataDomain.ACTIVITY -> {
                val barW = w * 0.16f
                val cr = CornerRadius(1.2.dp.toPx(), 1.2.dp.toPx())
                val hs = listOf(0.32f, 0.56f, 0.44f, 0.78f)
                hs.forEachIndexed { idx, frac ->
                    val x = w * 0.10f + idx * (barW + w * 0.07f)
                    drawRoundRect(
                        color = if (idx == hs.lastIndex) color else color.copy(alpha = 0.6f),
                        topLeft = Offset(x, h * (0.88f - frac)),
                        size = Size(barW, h * frac),
                        cornerRadius = cr,
                    )
                }
            }
            DataDomain.RECOVERY -> {
                val r = w * 0.38f
                val c = Offset(w * 0.5f, h * 0.5f)
                drawArc(
                    color = color,
                    startAngle = 150f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(c.x - r, c.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = stroke,
                )
                drawLine(color, Offset(w * 0.32f, h * 0.54f), Offset(w * 0.46f, h * 0.68f), strokePx, StrokeCap.Round)
                drawLine(color, Offset(w * 0.46f, h * 0.68f), Offset(w * 0.70f, h * 0.38f), strokePx, StrokeCap.Round)
            }
            DataDomain.BODY -> {
                val cx = w * 0.5f
                drawLine(color, Offset(cx, h * 0.12f), Offset(cx, h * 0.62f), strokePx * 2.1f, StrokeCap.Round)
                drawCircle(color, radius = w * 0.17f, center = Offset(cx, h * 0.76f))
            }
            DataDomain.RHYTHM -> {
                val c = Offset(w * 0.5f, h * 0.5f)
                val r = w * 0.40f
                drawCircle(color, radius = r, center = c, style = stroke)
                drawLine(color, c, Offset(c.x, c.y - r * 0.52f), strokePx, StrokeCap.Round)
                drawLine(color, c, Offset(c.x + r * 0.45f, c.y + r * 0.18f), strokePx, StrokeCap.Round)
            }
            DataDomain.LINKS -> {
                val a = Offset(w * 0.24f, h * 0.70f)
                val b = Offset(w * 0.76f, h * 0.30f)
                val m = Offset(w * 0.50f, h * 0.56f)
                drawLine(color.copy(alpha = 0.7f), a, m, strokePx, StrokeCap.Round)
                drawLine(color.copy(alpha = 0.7f), m, b, strokePx, StrokeCap.Round)
                drawCircle(color, radius = w * 0.11f, center = a, style = stroke)
                drawCircle(color, radius = w * 0.11f, center = b, style = stroke)
                drawCircle(color, radius = 1.6.dp.toPx(), center = m)
            }
            DataDomain.RING -> {
                val c = Offset(w * 0.5f, h * 0.5f)
                drawCircle(color, radius = w * 0.38f, center = c, style = stroke)
                drawCircle(color.copy(alpha = 0.5f), radius = w * 0.24f, center = c, style = Stroke(width = 1.dp.toPx()))
                drawCircle(color, radius = 1.9.dp.toPx(), center = Offset(c.x, c.y - w * 0.38f))
            }
        }
    }
}

@Composable
private fun AllDaysHistoryCard(
    daysCount: Int,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(RingDarkTokens.cardRadius)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .ringDarkCard(padding = 16.dp, radius = RingDarkTokens.cardRadius)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = if (daysCount > 0) "Browse all $daysCount recorded days" else "Browse recorded days",
                fontFamily = Obs.prose,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = RingDarkTokens.ink,
            )
            Text(
                text = "Open the full sleep and activity report for any day in your archive.",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = RingDarkTokens.ink2,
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
