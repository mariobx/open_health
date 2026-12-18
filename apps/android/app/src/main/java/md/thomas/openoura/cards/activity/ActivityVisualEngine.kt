package md.thomas.openoura.cards.activity

import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.wakingActivityTimeline
import md.thomas.openoura.trends.linearQuantile
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM analytics engine for the Activity domain's Day-1 live visual graph:
 * - Widget 11 (`intraday_pace_cone`): Cumulative daily movement pace curve vs personal 14-day
 *   P25-P75 ghost corridor plus bedtime projection cone.
 *
 * ZERO Android or Compose imports. All clock conversions accept an injectable [ZoneId].
 */

internal const val PACE_CONE_MIN_OBSERVED_MINUTES = 60
internal const val PACE_CONE_MIN_HISTORY_DAYS = 3
internal const val PACE_CONE_MAX_HISTORY_DAYS = 14
internal const val PACE_CONE_WHO_DAILY_NET_MET_MIN = 150.0
private const val SLOTS_PER_DAY = 96 // 15-minute slots

enum class PaceStatus(val label: String) {
    AHEAD("Ahead of pace"),
    ON_PACE("On pace"),
    BEHIND("Behind pace"),
    DAY_ONE("Live Day 1"),
}

data class PaceSlotPoint(
    val slotIndex: Int,       // 0..95 (15-min slot of day)
    val hour: Double,         // 0.0..23.75
    val clockLabel: String,   // "07:00"
    val todayCumMetMin: Double?,
    val p25CumMetMin: Double?,
    val p50CumMetMin: Double?, // 14-day median or WHO linear reference on Day 1
    val p75CumMetMin: Double?,
    val projLowMetMin: Double?,
    val projMidMetMin: Double?,
    val projHighMetMin: Double?,
)

data class IntradayPaceConeSummary(
    val state: CardState,
    val targetDay: String?,
    val isToday: Boolean,
    val observedMinutes: Int,
    val historyDayCount: Int,
    val hasPersonalCorridor: Boolean,
    val wakeHour: Double,
    val nowHour: Double,
    val bedHour: Double,
    val wakeLabel: String,
    val nowLabel: String,
    val bedLabel: String,
    val currentCumMetMin: Double,
    val typicalAtNowMetMin: Double?,
    val paceDeltaPct: Double?,
    val projectedEndLow: Double,
    val projectedEndMid: Double,
    val projectedEndHigh: Double,
    val dailyTargetMetMin: Double,
    val status: PaceStatus,
    val points: List<PaceSlotPoint>,
    val nowPointIndex: Int,
)

/**
 * Computes the cumulative intraday movement pace curve (net active MET-minutes above 1.0 MET)
 * for today or the most recent synced day, overlaid on a 14-day P25-P75 historical corridor and
 * projected forward to estimated bedtime.
 */
fun computeIntradayPaceCone(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): IntradayPaceConeSummary {
    val summary = ctx.summary
    val zdtNow = safeInstantOfEpochSecond(ctx.nowUnix).atZone(zone)
    val todayLocal = zdtNow.toLocalDate()
    val nowLocalTime = zdtNow.toLocalTime()

    val rawMinutes = extractTimedMetMinutes(ctx, zone)
    val rawByDay = rawMinutes.groupBy { it.localDay }

    val profileByDay = HashMap<LocalDate, List<Double>>()
    for ((rawDay, bins) in summary.activityProfile) {
        val d = parseStoredLocalDay(rawDay) ?: continue
        if (bins.size >= 24 && bins.any { it.isFinite() && it >= 0.0 }) {
            profileByDay[d] = bins
        }
    }

    val targetDay: LocalDate? = when {
        rawByDay.containsKey(todayLocal) || profileByDay.containsKey(todayLocal) -> todayLocal
        else -> (rawByDay.keys + profileByDay.keys).maxOrNull()
    }

    if (targetDay == null) {
        return emptyPaceConeSummary(observedMinutes = 0)
    }

    val isToday = targetDay == todayLocal
    val targetDayStr = targetDay.toString()
    val dayRawMinutes = rawByDay[targetDay].orEmpty()
    val dayProfile = profileByDay[targetDay]

    val timeline = summary.wakingActivityTimeline(
        day = targetDayStr,
        nowDay = todayLocal.toString(),
        nowTime = nowLocalTime,
    )
    var wakeHour = timeline.startHour.takeIf { it.isFinite() }?.coerceIn(0.0, 20.0) ?: 7.0
    val rawBedHour = timeline.endHour.takeIf { it.isFinite() } ?: 23.0
    val bedHour = rawBedHour.coerceIn(wakeHour + 2.0, 23.75)

    // Build per-slot net MET-minutes for the target day (96 x 15-min slots)
    val rawSlotNetMetMin = DoubleArray(SLOTS_PER_DAY)
    val rawSlotCount = IntArray(SLOTS_PER_DAY)
    var firstRawSlot: Int? = null
    var lastRawSlot: Int? = null

    for (m in dayRawMinutes) {
        val slot = floor(m.localHour * 4.0).toInt().coerceIn(0, SLOTS_PER_DAY - 1)
        rawSlotNetMetMin[slot] += max(0.0, m.met - 1.0)
        rawSlotCount[slot] += 1
        if (firstRawSlot == null || slot < firstRawSlot) firstRawSlot = slot
        if (lastRawSlot == null || slot > lastRawSlot) lastRawSlot = slot
    }

    // Expand wake hour slightly if morning movement was already captured earlier than default wake
    if (firstRawSlot != null) {
        val firstRawHour = firstRawSlot / 4.0
        if (firstRawHour < wakeHour && firstRawHour >= 4.0) {
            wakeHour = firstRawHour
        }
    }

    val wakeSlot = floor(wakeHour * 4.0).toInt().coerceIn(0, SLOTS_PER_DAY - 9)
    val bedSlot = ceil(bedHour * 4.0).toInt().coerceIn(wakeSlot + 8, SLOTS_PER_DAY - 1)

    val profileSlotNetMetMin = DoubleArray(SLOTS_PER_DAY)
    var profileObservedSlots = 0
    if (dayProfile != null && dayProfile.isNotEmpty()) {
        val bucketMin = 1440.0 / dayProfile.size.toDouble()
        for (i in dayProfile.indices) {
            val v = dayProfile[i]
            if (!v.isFinite() || v < 0.0) continue
            val slotHour = (i.toDouble() / dayProfile.size.toDouble()) * 24.0
            val slot = floor(slotHour * 4.0).toInt().coerceIn(0, SLOTS_PER_DAY - 1)
            profileSlotNetMetMin[slot] += v.coerceAtMost(50.0) * bucketMin
        }
        val limitSlot = if (isToday) {
            floor((nowLocalTime.hour + nowLocalTime.minute / 60.0) * 4.0).toInt().coerceIn(wakeSlot, bedSlot)
        } else {
            bedSlot
        }
        val nonZeroInWindow = (wakeSlot..limitSlot).count { profileSlotNetMetMin[it] > 1e-6 }
        if (nonZeroInWindow > 0) {
            profileObservedSlots = max(nonZeroInWindow, (limitSlot - wakeSlot + 1).coerceAtLeast(0))
        }
    }

    val observedMinutes = max(dayRawMinutes.size, profileObservedSlots * 15)
    val gate = CardState.gate("waking minutes with activity", have = observedMinutes, need = PACE_CONE_MIN_OBSERVED_MINUTES)
    if (observedMinutes < PACE_CONE_MIN_OBSERVED_MINUTES) {
        return emptyPaceConeSummary(observedMinutes = observedMinutes, targetDay = targetDayStr, isToday = isToday)
    }

    // Determine the active current slot on the target day
    val nowSlot = if (isToday) {
        val wallSlot = floor((nowLocalTime.hour + nowLocalTime.minute / 60.0) * 4.0).toInt()
        val effective = when {
            lastRawSlot != null && dayProfile == null -> max(wallSlot, lastRawSlot).coerceIn(wakeSlot, bedSlot)
            else -> wallSlot.coerceIn(wakeSlot, bedSlot)
        }
        effective
    } else {
        bedSlot
    }

    // Merge target day slot values: prefer raw Tag 80 in any slot where Tag 80 recorded minutes,
    // else use summary.activityProfile so Day-1 live streams and synced summaries stay seamless.
    val slotCount = bedSlot - wakeSlot + 1
    val todayCum = DoubleArray(slotCount)
    var running = 0.0
    for (k in 0 until slotCount) {
        val s = wakeSlot + k
        val add = if (rawSlotCount[s] > 0) rawSlotNetMetMin[s] else profileSlotNetMetMin[s]
        running += max(0.0, add)
        todayCum[k] = running
    }

    val nowIdx = (nowSlot - wakeSlot).coerceIn(0, slotCount - 1)
    val currentCum = todayCum[nowIdx]

    // Build historical 14-day cumulative curves from prior days' activityProfile
    val priorDays = profileByDay.entries
        .filter { (d, _) -> d.isBefore(targetDay) }
        .sortedBy { it.key }
        .takeLast(PACE_CONE_MAX_HISTORY_DAYS)

    val histCurves = ArrayList<DoubleArray>(priorDays.size)
    for ((_, bins) in priorDays) {
        val daySlots = DoubleArray(SLOTS_PER_DAY)
        val bucketMin = 1440.0 / bins.size.toDouble()
        for (i in bins.indices) {
            val v = bins[i]
            if (!v.isFinite() || v < 0.0) continue
            val slot = floor((i.toDouble() / bins.size.toDouble()) * SLOTS_PER_DAY.toDouble())
                .toInt()
                .coerceIn(0, SLOTS_PER_DAY - 1)
            daySlots[slot] += v.coerceAtMost(50.0) * bucketMin
        }
        val cum = DoubleArray(slotCount)
        var acc = 0.0
        for (k in 0 until slotCount) {
            acc += daySlots[wakeSlot + k]
            cum[k] = acc
        }
        if (cum.last() > 1.0) {
            histCurves.add(cum)
        }
    }

    val hasPersonalCorridor = histCurves.size >= PACE_CONE_MIN_HISTORY_DAYS
    val p25Arr = DoubleArray(slotCount)
    val p50Arr = DoubleArray(slotCount)
    val p75Arr = DoubleArray(slotCount)

    val dailyTarget = if (hasPersonalCorridor) {
        for (k in 0 until slotCount) {
            val col = histCurves.map { it[k] }.sorted()
            p25Arr[k] = linearQuantile(col, 0.25) ?: col.first()
            p50Arr[k] = linearQuantile(col, 0.50) ?: col[col.size / 2]
            p75Arr[k] = linearQuantile(col, 0.75) ?: col.last()
        }
        p50Arr.last().coerceAtLeast(30.0)
    } else {
        for (k in 0 until slotCount) {
            val frac = k.toDouble() / max(1, slotCount - 1).toDouble()
            p50Arr[k] = PACE_CONE_WHO_DAILY_NET_MET_MIN * frac
        }
        PACE_CONE_WHO_DAILY_NET_MET_MIN
    }

    // Build projection cone from nowIdx to end (bedSlot)
    val projLowArr = arrayOfNulls<Double>(slotCount)
    val projMidArr = arrayOfNulls<Double>(slotCount)
    val projHighArr = arrayOfNulls<Double>(slotCount)

    if (hasPersonalCorridor) {
        for (k in nowIdx until slotCount) {
            val remIncs = histCurves.map { max(0.0, it[k] - it[nowIdx]) }.sorted()
            val incLow = linearQuantile(remIncs, 0.25) ?: 0.0
            val incMid = linearQuantile(remIncs, 0.50) ?: 0.0
            val incHigh = linearQuantile(remIncs, 0.75) ?: 0.0
            projLowArr[k] = currentCum + incLow
            projMidArr[k] = currentCum + incMid
            projHighArr[k] = currentCum + incHigh
        }
    } else {
        val elapsedSlots = max(2, nowIdx).toDouble()
        val ratePerSlot = currentCum / elapsedSlots
        for (k in nowIdx until slotCount) {
            val dt = (k - nowIdx).toDouble()
            projLowArr[k] = currentCum + 0.75 * ratePerSlot * dt
            projMidArr[k] = currentCum + ratePerSlot * dt
            projHighArr[k] = currentCum + 1.25 * ratePerSlot * dt
        }
    }

    val points = ArrayList<PaceSlotPoint>(slotCount)
    for (k in 0 until slotCount) {
        val s = wakeSlot + k
        val hour = s / 4.0
        points.add(
            PaceSlotPoint(
                slotIndex = s,
                hour = hour,
                clockLabel = formatClockHour(hour),
                todayCumMetMin = if (k <= nowIdx) todayCum[k] else null,
                p25CumMetMin = if (hasPersonalCorridor) p25Arr[k] else null,
                p50CumMetMin = p50Arr[k],
                p75CumMetMin = if (hasPersonalCorridor) p75Arr[k] else null,
                projLowMetMin = projLowArr[k],
                projMidMetMin = projMidArr[k],
                projHighMetMin = projHighArr[k],
            )
        )
    }

    val typicalAtNow = if (hasPersonalCorridor) p50Arr[nowIdx] else null
    val paceDeltaPct = typicalAtNow?.let { typ ->
        ((currentCum - typ) / max(5.0, typ)) * 100.0
    }

    val status = when {
        !hasPersonalCorridor -> PaceStatus.DAY_ONE
        currentCum >= p50Arr[nowIdx] * 1.05 && currentCum > p50Arr[nowIdx] + 2.0 -> PaceStatus.AHEAD
        currentCum < p25Arr[nowIdx] -> PaceStatus.BEHIND
        else -> PaceStatus.ON_PACE
    }

    return IntradayPaceConeSummary(
        state = gate,
        targetDay = targetDayStr,
        isToday = isToday,
        observedMinutes = observedMinutes,
        historyDayCount = histCurves.size,
        hasPersonalCorridor = hasPersonalCorridor,
        wakeHour = wakeSlot / 4.0,
        nowHour = nowSlot / 4.0,
        bedHour = bedSlot / 4.0,
        wakeLabel = formatClockHour(wakeSlot / 4.0),
        nowLabel = formatClockHour(nowSlot / 4.0),
        bedLabel = formatClockHour(bedSlot / 4.0),
        currentCumMetMin = currentCum,
        typicalAtNowMetMin = typicalAtNow,
        paceDeltaPct = paceDeltaPct,
        projectedEndLow = projLowArr.last() ?: currentCum,
        projectedEndMid = projMidArr.last() ?: currentCum,
        projectedEndHigh = projHighArr.last() ?: currentCum,
        dailyTargetMetMin = dailyTarget,
        status = status,
        points = points,
        nowPointIndex = nowIdx,
    )
}

private fun emptyPaceConeSummary(
    observedMinutes: Int,
    targetDay: String? = null,
    isToday: Boolean = false,
): IntradayPaceConeSummary = IntradayPaceConeSummary(
    state = CardState.gate("waking minutes with activity", have = observedMinutes, need = PACE_CONE_MIN_OBSERVED_MINUTES),
    targetDay = targetDay,
    isToday = isToday,
    observedMinutes = observedMinutes,
    historyDayCount = 0,
    hasPersonalCorridor = false,
    wakeHour = 7.0,
    nowHour = 7.0,
    bedHour = 23.0,
    wakeLabel = "07:00",
    nowLabel = "07:00",
    bedLabel = "23:00",
    currentCumMetMin = 0.0,
    typicalAtNowMetMin = null,
    paceDeltaPct = null,
    projectedEndLow = 0.0,
    projectedEndMid = 0.0,
    projectedEndHigh = 0.0,
    dailyTargetMetMin = PACE_CONE_WHO_DAILY_NET_MET_MIN,
    status = PaceStatus.DAY_ONE,
    points = emptyList(),
    nowPointIndex = 0,
)
