package md.thomas.openoura.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.store.AppUiMode
import md.thomas.openoura.trends.TrendMetric
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Customizable Dashboard: live data-stream bar, one-tap preset switcher, and the user's
 * ordered widgets pulled from Overview, all 8 Data domains, Trends, and DNA Lab.
 */
@Composable
fun RootScreen(
    vm: SummaryViewModel,
    dashboardConfig: DashboardConfig,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    syncBusy: Boolean,
    recentlySynced: Boolean,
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
    syncStatus: String = "",
    lastHubSyncStatus: String = "",
    uiMode: AppUiMode = AppUiMode.CLASSIC,
    onToggleUiMode: () -> Unit = {},
) {
    val colors = Obs.colors
    val s = vm.summary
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

    val cardCtx = remember(s, vm.hourlyHrRaw, vm.quickRaw, vm.livePulse, vm.rawTelemetry, vm.rawEvents) {
        s?.let {
            CardContext(
                summary = it,
                hourlyHrRaw = vm.hourlyHrRaw,
                quickRaw = vm.quickRaw,
                livePulse = vm.livePulse,
                telemetry = vm.rawTelemetry,
                events = vm.rawEvents,
            )
        }
    }
    val domainCache = remember(cardCtx) { cardCtx?.let(::DashboardDomainCache) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "header") {
            Header(
                loading = vm.loading,
                progress = vm.modelProgress,
                syncBusy = syncBusy,
                recentlySynced = recentlySynced,
                uiMode = uiMode,
                onToggleUiMode = onToggleUiMode,
                onOpenEditor = onOpenEditor,
                onOpenSync = onOpenSync,
            )
        }

        item(key = "stream_bar") {
            DataStreamBar(
                pulse = vm.livePulse,
                summary = s,
                syncBusy = syncBusy,
                recentlySynced = recentlySynced,
                syncStatus = syncStatus,
                lastHubSyncStatus = lastHubSyncStatus,
                onClick = onOpenSync,
            )
        }

        item(key = "preset_strip") {
            DashboardPresetStrip(
                config = dashboardConfig,
                onSelectPreset = onSelectPreset,
                onOpenEditor = onOpenEditor,
            )
        }

        if (s == null || cardCtx == null || domainCache == null) {
            item(key = "loading") { EmptyNote("Loading…") }
            return@LazyColumn
        }

        s.error?.let { error ->
            item(key = "summary_error") {
                Column(
                    Modifier.fillMaxWidth().obsCard(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ObsTag("no data yet")
                    Text(error, fontFamily = Obs.prose, fontSize = 14.sp, color = colors.ink2)
                    Text(
                        "Open Sync to connect your ring.",
                        fontFamily = Obs.prose,
                        fontSize = 13.sp,
                        color = colors.muted,
                    )
                }
            }
        }

        if (activePreset.widgetIds.isEmpty()) {
            item(key = "empty_preset") {
                Column(
                    Modifier.fillMaxWidth().obsCard(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ObsTag(activePreset.name)
                    Text(
                        "No widgets on this preset yet.",
                        fontFamily = Obs.prose,
                        fontSize = 14.sp,
                        color = colors.ink2,
                    )
                    Text(
                        "+ add widgets ›",
                        modifier = Modifier.clickable(onClick = onOpenEditor),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.link,
                    )
                }
            }
        } else {
            items(
                items = activePreset.widgetIds,
                key = { widgetId -> "${activePreset.id}:$widgetId" },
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

        if (s.modelErrors.isNotEmpty()) {
            item(key = "model_errors") {
                Column(
                    Modifier.fillMaxWidth().obsCard(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Rule("on-device models")
                    for (e in s.modelErrors) {
                        Text(e, fontFamily = Obs.mono, fontSize = 11.sp, color = colors.bad)
                    }
                }
            }
        }

        if (s.days.size > 1) {
            item(key = "footer_links") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "show all ${s.days.size} days ›",
                        modifier = Modifier.clickable(onClick = onOpenAllDays),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = colors.link,
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(
    loading: Boolean,
    progress: String?,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    uiMode: AppUiMode,
    onToggleUiMode: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenSync: () -> Unit,
) {
    val colors = Obs.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Open Oura",
                modifier = Modifier.weight(1f),
                fontFamily = Obs.serif,
                fontSize = 23.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            UiModeToggleChip(
                mode = uiMode,
                onToggle = onToggleUiMode,
            )
            Spacer(Modifier.width(6.dp))
            val pillShape = RoundedCornerShape(6.dp)
            Text(
                text = "edit",
                modifier = Modifier
                    .clip(pillShape)
                    .border(BorderStroke(1.dp, colors.rule), pillShape)
                    .clickable(onClick = onOpenEditor)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                color = colors.ink2,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .border(BorderStroke(1.dp, colors.rule), pillShape)
                    .clickable(onClick = onOpenSync)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(7.dp).background(
                        when {
                            syncBusy -> colors.good
                            recentlySynced -> colors.good
                            else -> colors.rule
                        },
                        CircleShape,
                    )
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "sync",
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = colors.ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        val note = progress ?: if (loading) "reading ring data…" else null
        if (note != null) {
            Text(note, fontFamily = Obs.mono, fontSize = 11.sp, color = colors.muted)
        }
    }
}

/** Compact live telemetry bar right under the header: streaming status, HR, events, hub mirror. */
@Composable
private fun DataStreamBar(
    pulse: Core.LivePulse,
    summary: Summary?,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    syncStatus: String,
    lastHubSyncStatus: String,
    onClick: () -> Unit,
) {
    val colors = Obs.colors
    val dotAlpha = if (syncBusy) {
        val transition = rememberInfiniteTransition(label = "liveStreamPulse")
        val alpha by transition.animateFloat(
            initialValue = 0.3f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "liveDotAlpha",
        )
        alpha
    } else {
        1.0f
    }

    val dotColor = when {
        syncBusy -> colors.good.copy(alpha = dotAlpha)
        recentlySynced || pulse.totalEvents > 0L -> colors.good
        else -> colors.muted.copy(alpha = 0.5f)
    }

    val cardRadius = if (Obs.isRingDark) Obs.ringDarkCardRadius else Obs.cardRadius
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .obsCard(padding = 0.dp)
            .clip(RoundedCornerShape(cardRadius))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).background(dotColor, CircleShape))
            Spacer(Modifier.width(8.dp))

            if (syncBusy) {
                Text(
                    text = "LIVE · ${syncStatus.ifBlank { "streaming from ring…" }}",
                    modifier = Modifier.weight(1f),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                val bpm = pulse.latestBpm ?: summary?.vitals?.hr?.latest
                val eventsStr = formatEventCount(pulse.totalEvents)
                val leftSummary = when {
                    bpm != null && pulse.totalEvents > 0L -> "${bpm.roundToInt()} bpm · $eventsStr events"
                    bpm != null -> "${bpm.roundToInt()} bpm"
                    pulse.totalEvents > 0L -> "$eventsStr events"
                    else -> "tap to sync"
                }
                val latestHrUnix = pulse.latestHrUnix ?: summary?.vitals?.hr?.atUnix
                val syncedHm = summary?.device?.syncedHm?.takeIf { it.isNotBlank() }
                val rightTime = when {
                    latestHrUnix != null -> formatClockHm(latestHrUnix)
                    pulse.lastSyncUnix != null ->
                        formatClockHm(pulse.lastSyncUnix).takeIf { it.isNotEmpty() }?.let { "synced $it" } ?: ""
                    syncedHm != null -> "synced $syncedHm"
                    else -> ""
                }

                Text(
                    text = leftSummary,
                    modifier = Modifier.weight(1f),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = if (pulse.totalEvents > 0L || bpm != null) colors.ink else colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (rightTime.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rightTime,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                        maxLines = 1,
                    )
                }
            }
        }

        if (lastHubSyncStatus.isNotBlank()) {
            val trimmed = lastHubSyncStatus.trim()
                .removeSuffix(" to hub")
                .removeSuffix(" from hub")
            val hubText = if (trimmed.startsWith("hub", ignoreCase = true)) trimmed else "hub · $trimmed"
            Text(
                text = hubText,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val HM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun formatClockHm(unixSeconds: Long): String = try {
    Instant.ofEpochSecond(unixSeconds).atZone(ZoneId.systemDefault()).format(HM_FMT)
} catch (_: Exception) {
    ""
}

private fun formatEventCount(count: Long): String =
    NumberFormat.getIntegerInstance(Locale.US).format(count)

/** The 2×2 vitals grid: nightly HRV, heart rate (with live daytime fallback), skin temp, blood O₂. */
@Composable
fun VitalsGrid(s: Summary, onOpenVital: (VitalKind) -> Unit) {
    val kinds = listOf(VitalKind.HRV, VitalKind.HEART_RATE, VitalKind.TEMP, VitalKind.OXYGEN)
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        for (row in kinds.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (kind in row) {
                    val points = kind.series(s)
                    val liveHrFallback = if (kind == VitalKind.HEART_RATE && points.isEmpty()) s.vitals.hr else null
                    val displayVal = points.lastOrNull()?.value ?: liveHrFallback?.latest
                    val detailText = when {
                        liveHrFallback?.latest != null ->
                            liveHrFallback.hm?.takeIf { it.isNotBlank() }?.let { "live $it" } ?: "live"
                        points.isEmpty() -> "after 1st night"
                        else -> null
                    }
                    VitalCell(
                        tag = kind.title,
                        value = fmt(displayVal, kind.decimals),
                        unit = kind.unit,
                        modifier = Modifier.weight(1f),
                        delta = when (kind) {
                            VitalKind.HRV -> s.vitals.hrv.deltaPct
                            VitalKind.HEART_RATE -> s.vitals.rhr.deltaPct
                            else -> null
                        },
                        series = points.map { it.value },
                        baseline = kind.baseline(s),
                        deltaGoodWhenPositive = kind.goodWhenPositive,
                        detail = detailText,
                        onClick = { onOpenVital(kind) },
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
