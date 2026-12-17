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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The home screen: one scrolling column, no bottom nav — the same shape as `RootView` in
 * apps/ios/OuraApp/OuraApp.swift. The hero is the most recent day; "show all N days"
 * opens the rest.
 */
@Composable
fun RootScreen(
    vm: SummaryViewModel,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    onOpenSync: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenDay: (String, Boolean) -> Unit,
    onOpenAllDays: () -> Unit,
    onOpenSleepDebt: () -> Unit,
    onOpenTrends: () -> Unit,
    onOpenVital: (VitalKind) -> Unit,
    modifier: Modifier = Modifier,
    syncStatus: String = "",
    lastHubSyncStatus: String = "",
    onOpenAggregations: () -> Unit = {},
) {
    val colors = Obs.colors
    val s = vm.summary

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Header(
                loading = vm.loading,
                progress = vm.modelProgress,
                syncBusy = syncBusy,
                recentlySynced = recentlySynced,
                onOpenSync = onOpenSync,
            )
        }

        item {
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

        if (s == null) {
            item { EmptyNote("Loading…") }
            return@LazyColumn
        }

        s.error?.let { error ->
            item {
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

        s.digest?.takeIf { it.isNotBlank() }?.let { digest ->
            item { Text(digest, fontFamily = Obs.prose, fontSize = 16.sp, color = colors.ink) }
        }

        val days = s.days
        days.firstOrNull()?.let { today ->
            item {
                TodayCard(
                    s = s,
                    day = today,
                    onSleep = { onOpenDay(today, true) },
                    onActivity = { onOpenDay(today, false) },
                )
            }
        }

        item { VitalsGrid(s, onOpenVital) }

        s.sleepDebt?.let { debt ->
            item { SleepDebtCard(debt, onOpenSleepDebt) }
        }

        s.illness?.let { illness ->
            item { IllnessCard(illness) }
        }

        if (s.cardio?.vascularAge != null || s.fitness?.vo2max != null) {
            item { CardioCard(s.cardio, s.fitness) }
        }

        if (days.size > 1) {
            item {
                Text(
                    "show all ${days.size} days ›",
                    modifier = Modifier.clickable(onClick = onOpenAllDays),
                    fontFamily = Obs.mono,
                    fontSize = 13.sp,
                    color = colors.link,
                )
            }
        }

        if (s.modelErrors.isNotEmpty()) {
            item {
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

        s.device?.let { device ->
            item {
                Column(
                    Modifier.fillMaxWidth().obsCard(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Rule("ring")
                    ObsStat("serial", device.serial ?: "—")
                    ObsStat("firmware", device.firmware ?: "—")
                    ObsStat(
                        "battery",
                        device.batteryPct?.let { "$it%" } ?: "—",
                        accent = if ((device.batteryPct ?: 100) < 20) colors.bad else colors.ink,
                    )
                    ObsStat(
                        "synced",
                        listOfNotNull(device.synced, device.syncedHm).joinToString(" ").ifBlank { "—" },
                    )
                    ObsStat("days", fmt(device.daysOfData))
                    ObsStat("nights", device.nights?.toString() ?: "—")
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
                fontFamily = Obs.serif,
                fontSize = 24.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            val syncShape = RoundedCornerShape(6.dp)
            Row(
                modifier = Modifier
                    .clip(syncShape)
                    .border(BorderStroke(1.dp, colors.rule), syncShape)
                    .clickable(onClick = onOpenSync)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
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
                Spacer(Modifier.width(6.dp))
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .obsCard(padding = 0.dp)
            .clip(RoundedCornerShape(Obs.cardRadius))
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
private fun VitalsGrid(s: Summary, onOpenVital: (VitalKind) -> Unit) {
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
