package md.thomas.openoura.cards.ring

import md.thomas.openoura.aggregations.decodeQuickSummary
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Summary
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM coverage, wear-state, and local storage engines for the Ring & Data domain.
 *
 * Implements:
 * 7. Wear Time & Ring State Timeline (tags 83 & 69, Troiano 2008 / Migueles 2017 10h valid day)
 * 8. Hourly Data Coverage Heatmap (events per hour across recent days, Choi 2011 / Migueles 2017)
 * 9. Local Database & Storage Inventory (total events, decoded %, days, nights, wall-clock span)
 */

// ── 7. Wear Time & Ring State Timeline ────────────────────────────────────────────────────────

private const val VALID_WEAR_DAY_MIN = 600.0 // 10 hours (Troiano 2008, Migueles 2017)
private const val MAX_RECENT_TRANSITIONS = 5

enum class WearPhase(val label: String) {
    WORN("Worn"),
    OFF_FINGER("Off finger"),
    CHARGER("Charger"),
    OTHER("State"),
}

data class WearTransition(
    val unixSec: Long,
    val timeLabel: String,
    val tag: Int,
    val stateCode: Int?,
    val rawText: String,
    val phase: WearPhase,
)

data class WearSegment(
    val startUnix: Long,
    val endUnix: Long,
    val phase: WearPhase,
    val rawLabel: String,
) {
    val durationMin: Double get() = max(0L, endUnix - startUnix) / 60.0
}

data class WearStateTimelineSummary(
    val targetDate: String?,
    val totalTransitions: Int,
    val wearEventCount: Int,
    val stateChangeCount: Int,
    val windowStartUnix: Long?,
    val windowEndUnix: Long?,
    val observedSpanMin: Double,
    val wornMin: Double,
    val offFingerMin: Double,
    val chargerMin: Double,
    val otherMin: Double,
    /** Percentage of the tracked window on the target day spent worn. */
    val wearPctOfObserved: Double?,
    /** Percentage of a full 24h day spent worn on the target day. */
    val wearPctOf24h: Double,
    /** True when worn time reaches >= 10h (Troiano 2008 / Migueles 2017 valid-day threshold). */
    val meetsValidDay10h: Boolean,
    val latestPhase: WearPhase?,
    val latestRawLabel: String?,
    val segments: List<WearSegment>,
    val recentTransitions: List<WearTransition>,
    val state: CardState,
)

private val HM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val SHORT_DT_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d HH:mm")

internal fun classifyWearTransition(
    tag: Int,
    stateCode: Int?,
    rawText: String,
    previousPhase: WearPhase?,
): WearPhase {
    val lower = rawText.trim().lowercase()
    if (lower.contains("chg") || lower.contains("charg")) {
        return if (
            lower.contains("stop") ||
            lower.contains("end") ||
            lower.contains("off") ||
            lower.contains("out") ||
            lower.contains("remov")
        ) {
            WearPhase.OFF_FINGER
        } else {
            WearPhase.CHARGER
        }
    }
    if (
        lower.contains("not_in_finger") ||
        lower.contains("not in finger") ||
        lower.contains("off_finger") ||
        lower.contains("off finger") ||
        lower.contains("not_worn") ||
        lower.contains("not worn") ||
        lower.contains("unworn") ||
        lower.contains("removed")
    ) {
        return WearPhase.OFF_FINGER
    }
    if (
        lower.contains("in_finger") ||
        lower.contains("in finger") ||
        lower.contains("on_finger") ||
        lower.contains("on finger") ||
        lower.contains("worn")
    ) {
        return WearPhase.WORN
    }

    if (tag == TAG_WEAR_EVENT) {
        return when {
            stateCode == null -> previousPhase ?: WearPhase.OTHER
            stateCode == 0 -> WearPhase.OFF_FINGER
            stateCode == 1 -> WearPhase.OFF_FINGER
            stateCode >= 2 -> WearPhase.WORN
            else -> WearPhase.OTHER
        }
    }

    // state_change (tag 69) with operational text like "fea off" / "fea on"
    if (lower.startsWith("fea") && previousPhase != null && (stateCode == null || stateCode >= 2)) {
        return previousPhase
    }
    return when {
        stateCode == null -> previousPhase ?: WearPhase.OTHER
        stateCode == 0 -> WearPhase.OFF_FINGER
        stateCode == 1 -> WearPhase.OFF_FINGER
        stateCode >= 2 -> WearPhase.WORN
        else -> WearPhase.OTHER
    }
}

fun computeWearAndStateTimeline(
    events: List<EventStore.Ev>,
    unixOf: (EventStore.Ev) -> Long?,
    nowUnix: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): WearStateTimelineSummary {
    var wearCount = 0
    var stateCount = 0

    data class RawTransition(
        val unixSec: Long,
        val ds: Long,
        val tag: Int,
        val stateCode: Int?,
        val text: String,
    )

    val rawTransitions = ArrayList<RawTransition>()
    var latestAnyDatedUnix: Long? = null

    for (ev in events) {
        val u = unixOf(ev)?.takeIf(::isValidEpochSec)
        if (u != null) {
            if (latestAnyDatedUnix == null || u > latestAnyDatedUnix) {
                latestAnyDatedUnix = u
            }
        }
        if (ev.tag == TAG_WEAR_EVENT || ev.tag == TAG_STATE_CHANGE) {
            if (ev.tag == TAG_WEAR_EVENT) wearCount += 1 else stateCount += 1
            if (u != null) {
                rawTransitions.add(
                    RawTransition(
                        unixSec = u,
                        ds = ev.ds,
                        tag = ev.tag,
                        stateCode = ev.long("state")?.toInt(),
                        text = ev.string("text")?.trim().orEmpty(),
                    )
                )
            }
        }
    }

    rawTransitions.sortWith(compareBy<RawTransition> { it.unixSec }.thenBy { it.ds })

    if (rawTransitions.isEmpty()) {
        return WearStateTimelineSummary(
            targetDate = null,
            totalTransitions = 0,
            wearEventCount = wearCount,
            stateChangeCount = stateCount,
            windowStartUnix = null,
            windowEndUnix = null,
            observedSpanMin = 0.0,
            wornMin = 0.0,
            offFingerMin = 0.0,
            chargerMin = 0.0,
            otherMin = 0.0,
            wearPctOfObserved = null,
            wearPctOf24h = 0.0,
            meetsValidDay10h = false,
            latestPhase = null,
            latestRawLabel = null,
            segments = emptyList(),
            recentTransitions = emptyList(),
            state = CardState.gate("wear or state event", 0, 1),
        )
    }

    var currentPhase: WearPhase? = null
    val transitions = rawTransitions.map { rt ->
        val phase = classifyWearTransition(rt.tag, rt.stateCode, rt.text, currentPhase)
        currentPhase = phase
        val hm = safeInstantOfEpochSecond(rt.unixSec).atZone(zoneId).format(HM_FMT)
        WearTransition(
            unixSec = rt.unixSec,
            timeLabel = hm,
            tag = rt.tag,
            stateCode = rt.stateCode,
            rawText = rt.text,
            phase = phase,
        )
    }

    val lastTransition = transitions.last()
    val validNow = nowUnix.takeIf(::isValidEpochSec)
    val todayDate = if (validNow != null) {
        safeInstantOfEpochSecond(validNow).atZone(zoneId).toLocalDate()
    } else {
        safeInstantOfEpochSecond(lastTransition.unixSec).atZone(zoneId).toLocalDate()
    }
    val latestTransitionDate = safeInstantOfEpochSecond(lastTransition.unixSec).atZone(zoneId).toLocalDate()
    val latestEventDate = latestAnyDatedUnix?.let { safeInstantOfEpochSecond(it).atZone(zoneId).toLocalDate() }

    // Prefer today if either a transition or any ring event landed today; else use the latest transition day.
    val targetDate = when {
        latestTransitionDate == todayDate -> todayDate
        latestEventDate == todayDate -> todayDate
        else -> latestTransitionDate
    }

    val dayStartUnix = targetDate.atStartOfDay(zoneId).toEpochSecond()
    val dayEndUnix = targetDate.plusDays(1).atStartOfDay(zoneId).toEpochSecond()

    val carryOver = transitions.lastOrNull { it.unixSec < dayStartUnix }
    val dayTransitions = transitions.filter { it.unixSec in dayStartUnix until dayEndUnix }

    // Bound the open final segment honestly: never extrapolate beyond `nowUnix` or beyond
    // the latest synced event timestamp when other events are present.
    val evidenceEndUnix = run {
        val lastTransUnix = dayTransitions.lastOrNull()?.unixSec ?: carryOver?.unixSec ?: dayStartUnix
        val hasOtherEvents = events.size > rawTransitions.size
        val rawEnd = when {
            hasOtherEvents && latestAnyDatedUnix != null -> max(lastTransUnix, latestAnyDatedUnix)
            validNow != null -> min(validNow, lastTransUnix + 24L * 3600L)
            else -> lastTransUnix
        }
        val cappedByNow = if (validNow != null) min(rawEnd, max(validNow, lastTransUnix)) else rawEnd
        cappedByNow.coerceIn(dayStartUnix, dayEndUnix)
    }

    val segments = ArrayList<WearSegment>()
    var cursorUnix: Long? = null
    var activePhase: WearPhase? = null
    var activeLabel = ""

    if (carryOver != null) {
        cursorUnix = dayStartUnix
        activePhase = carryOver.phase
        activeLabel = formatRawTransitionLabel(carryOver)
    }

    for (t in dayTransitions) {
        if (cursorUnix != null && activePhase != null && t.unixSec > cursorUnix) {
            segments.add(WearSegment(cursorUnix, t.unixSec, activePhase, activeLabel))
        }
        cursorUnix = t.unixSec
        activePhase = t.phase
        activeLabel = formatRawTransitionLabel(t)
    }

    if (cursorUnix != null && activePhase != null && evidenceEndUnix > cursorUnix) {
        segments.add(WearSegment(cursorUnix, evidenceEndUnix, activePhase, activeLabel))
    }

    // Merge consecutive segments sharing the same WearPhase so the bar stays clean.
    val merged = ArrayList<WearSegment>(segments.size)
    for (seg in segments) {
        val prev = merged.lastOrNull()
        if (prev != null && prev.phase == seg.phase && prev.endUnix == seg.startUnix) {
            merged[merged.lastIndex] = prev.copy(endUnix = seg.endUnix)
        } else {
            merged.add(seg)
        }
    }

    var wornMin = 0.0
    var offMin = 0.0
    var chargerMin = 0.0
    var otherMin = 0.0
    for (seg in merged) {
        val m = seg.durationMin
        when (seg.phase) {
            WearPhase.WORN -> wornMin += m
            WearPhase.OFF_FINGER -> offMin += m
            WearPhase.CHARGER -> chargerMin += m
            WearPhase.OTHER -> otherMin += m
        }
    }

    val spanMin = wornMin + offMin + chargerMin + otherMin
    val wearPctObs = if (spanMin > 0.0) (wornMin * 100.0 / spanMin).coerceIn(0.0, 100.0) else null
    val wearPct24h = (wornMin * 100.0 / 1440.0).coerceIn(0.0, 100.0)

    return WearStateTimelineSummary(
        targetDate = targetDate.toString(),
        totalTransitions = transitions.size,
        wearEventCount = wearCount,
        stateChangeCount = stateCount,
        windowStartUnix = merged.firstOrNull()?.startUnix ?: dayTransitions.firstOrNull()?.unixSec,
        windowEndUnix = merged.lastOrNull()?.endUnix ?: dayTransitions.lastOrNull()?.unixSec,
        observedSpanMin = spanMin,
        wornMin = wornMin,
        offFingerMin = offMin,
        chargerMin = chargerMin,
        otherMin = otherMin,
        wearPctOfObserved = wearPctObs,
        wearPctOf24h = wearPct24h,
        meetsValidDay10h = wornMin >= VALID_WEAR_DAY_MIN,
        latestPhase = lastTransition.phase,
        latestRawLabel = formatRawTransitionLabel(lastTransition),
        segments = merged,
        recentTransitions = transitions.takeLast(MAX_RECENT_TRANSITIONS).reversed(),
        state = CardState.gate("wear or state event", transitions.size, 1),
    )
}

private fun formatRawTransitionLabel(t: WearTransition): String {
    val codePart = t.stateCode?.let { "s$it" } ?: "s?"
    return if (t.rawText.isNotBlank()) "${t.phase.label} ($codePart: ${t.rawText})" else "${t.phase.label} ($codePart)"
}

// ── 8. Hourly Data Coverage Heatmap ───────────────────────────────────────────────────────────

private const val DEFAULT_HEATMAP_DAYS = 14
private const val VALID_DAY_ACTIVE_HOURS = 10

data class CoverageDayRow(
    val date: String,
    val shortDate: String,
    val hourlyCounts: List<Int>, // always size 24 (hours 0..23)
    val activeHours: Int,
    val totalEvents: Int,
)

data class HourlyCoverageSummary(
    val totalDatedEvents: Int,
    val days: List<CoverageDayRow>,
    val activeHoursTotal: Int,
    val spannedHoursTotal: Int,
    val gapHoursTotal: Int,
    val coveragePctOfSpan: Double?,
    val longestContinuousHours: Int,
    val longestInternalGapHours: Int,
    val validDays10h: Int,
    val maxHourlyEvents: Int,
    val state: CardState,
)

fun computeHourlyCoverageHeatmap(
    events: List<EventStore.Ev>,
    unixOf: (EventStore.Ev) -> Long?,
    zoneId: ZoneId = ZoneId.systemDefault(),
    maxDays: Int = DEFAULT_HEATMAP_DAYS,
): HourlyCoverageSummary {
    val grid = HashMap<LocalDate, IntArray>()
    var datedTotal = 0

    for (ev in events) {
        val u = unixOf(ev) ?: continue
        if (!isValidEpochSec(u)) continue
        val zdt = safeInstantOfEpochSecond(u).atZone(zoneId)
        val day = zdt.toLocalDate()
        val hour = zdt.hour.coerceIn(0, 23)
        val arr = grid.getOrPut(day) { IntArray(24) }
        arr[hour] += 1
        datedTotal += 1
    }

    if (datedTotal == 0 || grid.isEmpty()) {
        return HourlyCoverageSummary(
            totalDatedEvents = 0,
            days = emptyList(),
            activeHoursTotal = 0,
            spannedHoursTotal = 0,
            gapHoursTotal = 0,
            coveragePctOfSpan = null,
            longestContinuousHours = 0,
            longestInternalGapHours = 0,
            validDays10h = 0,
            maxHourlyEvents = 0,
            state = CardState.gate("dated event", 0, 1),
        )
    }

    val minDate = grid.keys.min()
    val maxDate = grid.keys.max()
    val clampedMaxDays = maxDays.coerceAtLeast(1)
    val startDate = maxOf(minDate, maxDate.minusDays((clampedMaxDays - 1).toLong()))

    val dayRows = ArrayList<CoverageDayRow>()
    val flatActive = ArrayList<Boolean>()
    var maxCell = 0
    var validDays10h = 0

    var cursor = startDate
    while (!cursor.isAfter(maxDate)) {
        val counts = grid[cursor] ?: IntArray(24)
        var dayActive = 0
        var dayTotal = 0
        for (h in 0..23) {
            val c = counts[h]
            dayTotal += c
            if (c > 0) dayActive += 1
            if (c > maxCell) maxCell = c
            flatActive.add(c > 0)
        }
        if (dayActive >= VALID_DAY_ACTIVE_HOURS) validDays10h += 1
        dayRows.add(
            CoverageDayRow(
                date = cursor.toString(),
                shortDate = "%02d/%02d".format(cursor.monthValue, cursor.dayOfMonth),
                hourlyCounts = counts.toList(),
                activeHours = dayActive,
                totalEvents = dayTotal,
            )
        )
        cursor = cursor.plusDays(1)
    }

    val firstActiveIdx = flatActive.indexOfFirst { it }
    val lastActiveIdx = flatActive.indexOfLast { it }
    val spannedHours = if (firstActiveIdx >= 0 && lastActiveIdx >= firstActiveIdx) {
        lastActiveIdx - firstActiveIdx + 1
    } else {
        0
    }
    val activeHours = flatActive.count { it }
    val gapHours = (spannedHours - activeHours).coerceAtLeast(0)
    val coveragePct = if (spannedHours > 0) (activeHours * 100.0 / spannedHours).coerceIn(0.0, 100.0) else null

    var longestStreak = 0
    var curStreak = 0
    var longestGap = 0
    var curGap = 0
    if (firstActiveIdx >= 0 && lastActiveIdx >= firstActiveIdx) {
        for (idx in firstActiveIdx..lastActiveIdx) {
            if (flatActive[idx]) {
                curStreak += 1
                if (curStreak > longestStreak) longestStreak = curStreak
                curGap = 0
            } else {
                curGap += 1
                if (curGap > longestGap) longestGap = curGap
                curStreak = 0
            }
        }
    }

    return HourlyCoverageSummary(
        totalDatedEvents = datedTotal,
        days = dayRows,
        activeHoursTotal = activeHours,
        spannedHoursTotal = spannedHours,
        gapHoursTotal = gapHours,
        coveragePctOfSpan = coveragePct,
        longestContinuousHours = longestStreak,
        longestInternalGapHours = longestGap,
        validDays10h = validDays10h,
        maxHourlyEvents = maxCell,
        state = CardState.gate("dated event", datedTotal, 1),
    )
}

// ── 9. Local Database & Storage Inventory ─────────────────────────────────────────────────────

data class StorageInventorySummary(
    val totalEvents: Long,
    val decodedEvents: Long,
    val decodedPct: Double?,
    val daysOfData: Double,
    val observedCalendarDays: Int,
    val recordedNights: Int,
    val activityProfileDays: Int,
    val earliestUnix: Long?,
    val latestUnix: Long?,
    val spanHours: Double?,
    val eventsPerHour: Double?,
    val nextCursor: Long?,
    val earliestLabel: String?,
    val latestLabel: String?,
    val state: CardState,
)

fun computeStorageInventory(
    summary: Summary,
    livePulse: Core.LivePulse,
    quickRaw: String?,
    events: List<EventStore.Ev>,
    unixOf: (EventStore.Ev) -> Long?,
    zoneId: ZoneId = ZoneId.systemDefault(),
): StorageInventorySummary {
    val quick = decodeQuickSummary(quickRaw)
    val quickCountSum = quick?.eventCounts?.sumOf { it.count.coerceAtLeast(0L) } ?: 0L
    val totalEvents = maxOf(
        livePulse.totalEvents.coerceAtLeast(0L),
        quickCountSum,
        events.size.toLong(),
    )
    val decodedEvents = quick?.decodedEvents?.takeIf { it >= 0L }
        ?: events.count { it.json != null }.toLong()
    val decodedPct = if (totalEvents > 0L) {
        min(100.0, decodedEvents.toDouble() * 100.0 / totalEvents.toDouble())
    } else {
        null
    }

    var earliest: Long? = null
    var latest: Long? = null
    val calendarDays = HashSet<LocalDate>()

    for (ev in events) {
        val u = unixOf(ev) ?: continue
        if (!isValidEpochSec(u)) continue
        if (earliest == null || u < earliest) earliest = u
        if (latest == null || u > latest) latest = u
        calendarDays.add(safeInstantOfEpochSecond(u).atZone(zoneId).toLocalDate())
    }

    for (dayStr in summary.days) {
        runCatching { LocalDate.parse(dayStr) }.getOrNull()?.let { calendarDays.add(it) }
    }

    val spanHours = if (earliest != null && latest != null && latest >= earliest) {
        (latest - earliest).toDouble() / 3600.0
    } else {
        null
    }
    val spanDays = spanHours?.div(24.0) ?: 0.0
    val summaryDaysOfData = summary.device?.daysOfData?.takeIf { it.isFinite() && it > 0.0 }
    val daysOfData = when {
        summaryDaysOfData != null -> summaryDaysOfData
        spanDays > 0.0 -> spanDays
        calendarDays.isNotEmpty() -> ChronoUnit.DAYS.between(calendarDays.min(), calendarDays.max()).toDouble() + 1.0
        else -> 0.0
    }

    val distinctWakeNights = summary.nights.mapNotNull { summary.wakeYmd(it) ?: it.ymd }.distinct().size
    val recordedNights = maxOf(summary.device?.nights ?: 0, distinctWakeNights)
    val eventsPerHour = if (spanHours != null && spanHours >= 0.25 && totalEvents > 0L) {
        totalEvents.toDouble() / spanHours
    } else {
        null
    }

    val earliestLabel = earliest?.let { safeInstantOfEpochSecond(it).atZone(zoneId).format(SHORT_DT_FMT) }
    val latestLabel = latest?.let { safeInstantOfEpochSecond(it).atZone(zoneId).format(SHORT_DT_FMT) }

    val have = totalEvents.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return StorageInventorySummary(
        totalEvents = totalEvents,
        decodedEvents = decodedEvents,
        decodedPct = decodedPct,
        daysOfData = daysOfData,
        observedCalendarDays = calendarDays.size,
        recordedNights = recordedNights,
        activityProfileDays = summary.activityProfile.size,
        earliestUnix = earliest,
        latestUnix = latest,
        spanHours = spanHours,
        eventsPerHour = eventsPerHour,
        nextCursor = quick?.device?.nextCursor,
        earliestLabel = earliestLabel,
        latestLabel = latestLabel,
        state = CardState.gate("stored event", have, 1),
    )
}
