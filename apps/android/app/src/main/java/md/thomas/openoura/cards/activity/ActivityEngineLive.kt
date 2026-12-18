package md.thomas.openoura.cards.activity

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM analytics engines for Day-1 live Activity cards backed by raw ring event streams:
 * - Tag 80 (`0x50` `activity_information`): per-minute absolute MET arrays.
 * - Tag 71 (`0x47` `motion_event`): 30-second accelerometer movement summaries.
 * - Tag 107 (`0x6B` `motion_period`): periodic motion intensity level arrays.
 *
 * ZERO Android UI imports. All wall-clock conversions accept an injectable [ZoneId].
 */

internal const val TAG_MOTION_EVENT = 71
internal const val TAG_ACTIVITY_INFO = 80
internal const val TAG_MOTION_PERIOD = 107

private const val MIN_VALID_MET = 0.5
private const val MAX_VALID_MET = 25.0
private const val LIVE_MET_MIN_MINUTES = 5
private const val LIVE_MOTION_MIN_PACKETS = 5
private const val VILPA_MIN_MINUTES = 30
private const val MAX_TRACE_POINTS = 180
private const val MAX_MOTION_BARS = 48

// ── Shared Raw Tag 80 Minute Extractor ───────────────────────────────────────────────────────

data class TimedMetMinute(
    val minuteEpoch: Long,
    val unixSec: Long,
    val localDay: LocalDate,
    val localHour: Double, // 0.0 ..< 24.0
    val met: Double,
)

/**
 * Extracts chronological, minute-deduplicated absolute MET readings from raw tag 80
 * (`activity_information`) events, placing element `i` at `unixOf(ev) + i * 60` seconds.
 */
internal fun extractTimedMetMinutes(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): List<TimedMetMinute> {
    val events = ctx.eventsWithTag(TAG_ACTIVITY_INFO)
    if (events.isEmpty()) return emptyList()

    val byMinute = TreeMap<Long, Pair<Long, Double>>()
    for (ev in events) {
        val baseUnix = ctx.unixOf(ev) ?: continue
        if (!isValidEpochSec(baseUnix)) continue
        val metArr = ev.json?.get("met") as? JsonArray ?: continue
        metArr.forEachIndexed { idx, elem ->
            val v = (elem as? JsonPrimitive)?.doubleOrNull ?: return@forEachIndexed
            if (!v.isFinite() || v !in MIN_VALID_MET..MAX_VALID_MET) return@forEachIndexed
            val sampleUnix = baseUnix + idx.toLong() * 60L
            if (!isValidEpochSec(sampleUnix)) return@forEachIndexed
            val minuteEpoch = Math.floorDiv(sampleUnix, 60L)
            byMinute[minuteEpoch] = sampleUnix to v
        }
    }

    if (byMinute.isEmpty()) return emptyList()
    val out = ArrayList<TimedMetMinute>(byMinute.size)
    for ((minuteEpoch, pair) in byMinute) {
        val (unixSec, met) = pair
        val zdt = safeInstantOfEpochSecond(unixSec).atZone(zone)
        val localHour = zdt.hour + zdt.minute / 60.0 + zdt.second / 3600.0
        out.add(
            TimedMetMinute(
                minuteEpoch = minuteEpoch,
                unixSec = unixSec,
                localDay = zdt.toLocalDate(),
                localHour = localHour,
                met = met,
            )
        )
    }
    return out
}

internal fun <T> downsamplePreserveEnds(items: List<T>, maxPoints: Int): List<T> {
    if (items.size <= maxPoints || maxPoints < 2) return items
    val result = ArrayList<T>(maxPoints)
    val lastIdx = items.size - 1
    for (k in 0 until maxPoints) {
        val idx = ((k.toLong() * lastIdx.toLong()) / (maxPoints - 1).toLong()).toInt()
        result.add(items[idx])
    }
    return result
}

// ── 1. Live MET Stream Today (Tag 80) ────────────────────────────────────────────────────────

data class LiveMetPoint(
    val localHour: Double,
    val met: Double,
)

data class LiveMetStreamResult(
    val state: CardState,
    val targetDay: LocalDate?,
    val isToday: Boolean,
    val observedMinutes: Int,
    val latestMet: Double?,
    val meanMet: Double?,
    val peakMet: Double?,
    val sedentaryMin: Int,
    val lightMin: Int,
    val moderateMin: Int,
    val vigorousMin: Int,
    val activeMin: Int,
    val netMetMinutes: Double,
    val startHour: Double?,
    val endHour: Double?,
    val trace: List<LiveMetPoint>,
)

fun computeLiveMetStream(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): LiveMetStreamResult {
    val allMinutes = extractTimedMetMinutes(ctx, zone)
    val today = safeInstantOfEpochSecond(ctx.nowUnix).atZone(zone).toLocalDate()
    val targetDay = allMinutes.maxOfOrNull { it.localDay }
    val dayMinutes = if (targetDay != null) {
        allMinutes.filter { it.localDay == targetDay }
    } else {
        emptyList()
    }

    val gate = CardState.gate("minutes of live MET data", dayMinutes.size, LIVE_MET_MIN_MINUTES)
    if (dayMinutes.isEmpty()) {
        return LiveMetStreamResult(
            state = gate,
            targetDay = null,
            isToday = false,
            observedMinutes = 0,
            latestMet = null,
            meanMet = null,
            peakMet = null,
            sedentaryMin = 0,
            lightMin = 0,
            moderateMin = 0,
            vigorousMin = 0,
            activeMin = 0,
            netMetMinutes = 0.0,
            startHour = null,
            endHour = null,
            trace = emptyList(),
        )
    }

    var sumMet = 0.0
    var peakMet = Double.NEGATIVE_INFINITY
    var sed = 0
    var light = 0
    var mod = 0
    var vig = 0
    var netMetMin = 0.0

    for (m in dayMinutes) {
        sumMet += m.met
        if (m.met > peakMet) peakMet = m.met
        netMetMin += max(0.0, m.met - 1.0)
        when {
            m.met >= 6.0 -> vig++
            m.met >= 3.0 -> mod++
            m.met >= 1.5 -> light++
            else -> sed++
        }
    }

    val trace = downsamplePreserveEnds(
        dayMinutes.map { LiveMetPoint(localHour = it.localHour, met = it.met) },
        MAX_TRACE_POINTS,
    )

    return LiveMetStreamResult(
        state = gate,
        targetDay = targetDay,
        isToday = targetDay == today,
        observedMinutes = dayMinutes.size,
        latestMet = dayMinutes.last().met,
        meanMet = sumMet / dayMinutes.size.toDouble(),
        peakMet = peakMet.takeIf { it.isFinite() },
        sedentaryMin = sed,
        lightMin = light,
        moderateMin = mod,
        vigorousMin = vig,
        activeMin = mod + vig,
        netMetMinutes = netMetMin,
        startHour = dayMinutes.first().localHour,
        endHour = dayMinutes.last().localHour,
        trace = trace,
    )
}

// ── 2. Live Movement & Motion Seconds (Tag 71 + Tag 107) ─────────────────────────────────────

data class MotionBarBin(
    val localHour: Double,
    val motionSeconds: Double, // 0..30s when from tag 71, else normalized level
    val lowIntensitySeconds: Double,
    val sampleCount: Int,
)

data class LiveMotionResult(
    val state: CardState,
    val targetDay: LocalDate?,
    val isToday: Boolean,
    val motionEventCount: Int,
    val motionPeriodCount: Int,
    val totalMotionSeconds: Double,
    val totalLowIntensitySeconds: Double,
    val observedWindowSeconds: Double,
    val movingSharePct: Double?,
    val peakWindowSeconds: Double?,
    val meanMotionLevel: Double?,
    val peakMotionLevel: Double?,
    val levelSampleCount: Int,
    val startHour: Double?,
    val endHour: Double?,
    val usesLevelBars: Boolean,
    val bars: List<MotionBarBin>,
)

private data class RawMotionPoint(
    val unixSec: Long,
    val localDay: LocalDate,
    val localHour: Double,
    val motionSeconds: Double,
    val lowIntensitySeconds: Double,
)

private data class RawMotionLevelPoint(
    val unixSec: Long,
    val localDay: LocalDate,
    val localHour: Double,
    val levels: List<Double>,
)

fun computeLiveMotion(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): LiveMotionResult {
    val today = safeInstantOfEpochSecond(ctx.nowUnix).atZone(zone).toLocalDate()

    val rawMotion = ArrayList<RawMotionPoint>()
    val tag71Events = ctx.eventsWithTag(TAG_MOTION_EVENT)
    if (tag71Events.isNotEmpty()) {
        for (ev in tag71Events) {
            val unix = ctx.unixOf(ev) ?: continue
            if (!isValidEpochSec(unix)) continue
            val ms = ev.num("motion_seconds")?.takeIf { it.isFinite() && it >= 0.0 }
            val low = ev.num("low_intensity")?.takeIf { it.isFinite() && it >= 0.0 }
            if (ms == null && low == null) continue
            val clampedMs = (ms ?: 0.0).coerceIn(0.0, 30.0)
            val clampedLow = (low ?: 0.0).coerceIn(0.0, 30.0)
            val zdt = safeInstantOfEpochSecond(unix).atZone(zone)
            rawMotion.add(
                RawMotionPoint(
                    unixSec = unix,
                    localDay = zdt.toLocalDate(),
                    localHour = zdt.hour + zdt.minute / 60.0 + zdt.second / 3600.0,
                    motionSeconds = clampedMs,
                    lowIntensitySeconds = clampedLow,
                )
            )
        }
    } else {
        for (sample in ctx.telemetry.motionSamples) {
            if (!isValidEpochSec(sample.unixSec)) continue
            val ms = sample.motionSeconds?.takeIf { it.isFinite() && it >= 0.0 }
            val low = sample.lowIntensity?.takeIf { it.isFinite() && it >= 0.0 }
            if (ms == null && low == null) continue
            val zdt = safeInstantOfEpochSecond(sample.unixSec).atZone(zone)
            rawMotion.add(
                RawMotionPoint(
                    unixSec = sample.unixSec,
                    localDay = zdt.toLocalDate(),
                    localHour = zdt.hour + zdt.minute / 60.0 + zdt.second / 3600.0,
                    motionSeconds = (ms ?: 0.0).coerceIn(0.0, 30.0),
                    lowIntensitySeconds = (low ?: 0.0).coerceIn(0.0, 30.0),
                )
            )
        }
    }
    rawMotion.sortBy { it.unixSec }

    val rawPeriods = ArrayList<RawMotionLevelPoint>()
    for (ev in ctx.eventsWithTag(TAG_MOTION_PERIOD)) {
        val unix = ctx.unixOf(ev) ?: continue
        if (!isValidEpochSec(unix)) continue
        val arr = ev.json?.get("motion_levels") as? JsonArray ?: continue
        val vals = arr.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.takeIf { v -> v.isFinite() && v >= 0.0 } }
        if (vals.isEmpty()) continue
        val zdt = safeInstantOfEpochSecond(unix).atZone(zone)
        rawPeriods.add(
            RawMotionLevelPoint(
                unixSec = unix,
                localDay = zdt.toLocalDate(),
                localHour = zdt.hour + zdt.minute / 60.0 + zdt.second / 3600.0,
                levels = vals,
            )
        )
    }
    rawPeriods.sortBy { it.unixSec }

    val latestDay = listOfNotNull(
        rawMotion.maxOfOrNull { it.localDay },
        rawPeriods.maxOfOrNull { it.localDay },
    ).maxOrNull()

    val dayMotion = if (latestDay != null) rawMotion.filter { it.localDay == latestDay } else emptyList()
    val dayPeriods = if (latestDay != null) rawPeriods.filter { it.localDay == latestDay } else emptyList()
    val totalPackets = dayMotion.size + dayPeriods.size
    val gate = CardState.gate("motion packets", totalPackets, LIVE_MOTION_MIN_PACKETS)

    if (totalPackets == 0) {
        return LiveMotionResult(
            state = gate,
            targetDay = null,
            isToday = false,
            motionEventCount = 0,
            motionPeriodCount = 0,
            totalMotionSeconds = 0.0,
            totalLowIntensitySeconds = 0.0,
            observedWindowSeconds = 0.0,
            movingSharePct = null,
            peakWindowSeconds = null,
            meanMotionLevel = null,
            peakMotionLevel = null,
            levelSampleCount = 0,
            startHour = null,
            endHour = null,
            usesLevelBars = false,
            bars = emptyList(),
        )
    }

    val totalMotSec = dayMotion.sumOf { it.motionSeconds }
    val totalLowSec = dayMotion.sumOf { it.lowIntensitySeconds }
    val observedWinSec = dayMotion.size * 30.0
    val movingSharePct = if (observedWinSec > 0.0) {
        (totalMotSec / observedWinSec * 100.0).coerceIn(0.0, 100.0)
    } else {
        null
    }
    val peakWinSec = dayMotion.maxOfOrNull { it.motionSeconds }

    val allLevels = dayPeriods.flatMap { it.levels }
    val meanLevel = if (allLevels.isNotEmpty()) allLevels.sum() / allLevels.size.toDouble() else null
    val peakLevel = allLevels.maxOrNull()

    val usesLevelBars = dayMotion.isEmpty() && dayPeriods.isNotEmpty()
    val bars = if (!usesLevelBars) {
        bucketMotionEvents(dayMotion, MAX_MOTION_BARS)
    } else {
        bucketMotionPeriods(dayPeriods, MAX_MOTION_BARS)
    }

    val startHour = listOfNotNull(dayMotion.firstOrNull()?.localHour, dayPeriods.firstOrNull()?.localHour).minOrNull()
    val endHour = listOfNotNull(dayMotion.lastOrNull()?.localHour, dayPeriods.lastOrNull()?.localHour).maxOrNull()

    return LiveMotionResult(
        state = gate,
        targetDay = latestDay,
        isToday = latestDay == today,
        motionEventCount = dayMotion.size,
        motionPeriodCount = dayPeriods.size,
        totalMotionSeconds = totalMotSec,
        totalLowIntensitySeconds = totalLowSec,
        observedWindowSeconds = observedWinSec,
        movingSharePct = movingSharePct,
        peakWindowSeconds = peakWinSec,
        meanMotionLevel = meanLevel,
        peakMotionLevel = peakLevel,
        levelSampleCount = allLevels.size,
        startHour = startHour,
        endHour = endHour,
        usesLevelBars = usesLevelBars,
        bars = bars,
    )
}

private fun bucketMotionEvents(points: List<RawMotionPoint>, maxBars: Int): List<MotionBarBin> {
    if (points.isEmpty()) return emptyList()
    if (points.size <= maxBars) {
        return points.map {
            MotionBarBin(
                localHour = it.localHour,
                motionSeconds = it.motionSeconds,
                lowIntensitySeconds = it.lowIntensitySeconds,
                sampleCount = 1,
            )
        }
    }
    val groupSize = (points.size + maxBars - 1) / maxBars
    val out = ArrayList<MotionBarBin>(maxBars)
    var i = 0
    while (i < points.size) {
        val end = min(points.size, i + groupSize)
        val slice = points.subList(i, end)
        val n = slice.size.toDouble()
        out.add(
            MotionBarBin(
                localHour = slice[slice.size / 2].localHour,
                motionSeconds = slice.sumOf { it.motionSeconds } / n,
                lowIntensitySeconds = slice.sumOf { it.lowIntensitySeconds } / n,
                sampleCount = slice.size,
            )
        )
        i = end
    }
    return out
}

private fun bucketMotionPeriods(points: List<RawMotionLevelPoint>, maxBars: Int): List<MotionBarBin> {
    if (points.isEmpty()) return emptyList()
    val mapped = points.map { p ->
        val avg = p.levels.sum() / p.levels.size.toDouble()
        MotionBarBin(
            localHour = p.localHour,
            motionSeconds = avg,
            lowIntensitySeconds = 0.0,
            sampleCount = p.levels.size,
        )
    }
    if (mapped.size <= maxBars) return mapped
    val groupSize = (mapped.size + maxBars - 1) / maxBars
    val out = ArrayList<MotionBarBin>(maxBars)
    var i = 0
    while (i < mapped.size) {
        val end = min(mapped.size, i + groupSize)
        val slice = mapped.subList(i, end)
        val n = slice.size.toDouble()
        out.add(
            MotionBarBin(
                localHour = slice[slice.size / 2].localHour,
                motionSeconds = slice.sumOf { it.motionSeconds } / n,
                lowIntensitySeconds = 0.0,
                sampleCount = slice.sumOf { it.sampleCount },
            )
        )
        i = end
    }
    return out
}

// ── 3. Vigorous Intermittent Lifestyle Physical Activity (VILPA — Stamatakis 2022) ───────────

data class ActivityBurst(
    val startHour: Double,
    val durationMin: Int,
    val peakMet: Double,
    val isVigorous: Boolean, // >= 6.0 MET
    val isVilpa: Boolean,    // >= 6.0 MET and 1..2 min duration
)

data class DailyBurstSummary(
    val day: LocalDate,
    val observedMinutes: Int,
    val vilpaBouts: Int,
    val totalVigorousBouts: Int,
    val vigorousMinutes: Int,
    val briskBursts: Int, // 1..5 min bouts >= 3.0 MET
)

data class VigorousBurstsResult(
    val state: CardState,
    val targetDay: LocalDate?,
    val isToday: Boolean,
    val observedMinutes: Int,
    val vilpaBoutCount: Int,
    val totalVigorousBouts: Int,
    val vigorousMinutes: Int,
    val briskBurstCount: Int,
    val longestVigorousBoutMin: Int,
    val peakBurstMet: Double?,
    val targetVilpaBouts: Int,
    val bouts: List<ActivityBurst>,
    val recentDays: List<DailyBurstSummary>,
)

fun computeVigorousBursts(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): VigorousBurstsResult {
    val allMinutes = extractTimedMetMinutes(ctx, zone)
    val today = safeInstantOfEpochSecond(ctx.nowUnix).atZone(zone).toLocalDate()
    val byDay = allMinutes.groupBy { it.localDay }.toSortedMap()
    val targetDay = byDay.keys.lastOrNull()
    val dayMinutes = targetDay?.let { byDay[it] }.orEmpty()

    val gate = CardState.gate("minutes of live MET data", dayMinutes.size, VILPA_MIN_MINUTES)
    if (dayMinutes.isEmpty() || targetDay == null) {
        return VigorousBurstsResult(
            state = gate,
            targetDay = null,
            isToday = false,
            observedMinutes = 0,
            vilpaBoutCount = 0,
            totalVigorousBouts = 0,
            vigorousMinutes = 0,
            briskBurstCount = 0,
            longestVigorousBoutMin = 0,
            peakBurstMet = null,
            targetVilpaBouts = 3,
            bouts = emptyList(),
            recentDays = emptyList(),
        )
    }

    val targetVigBouts = detectContiguousBursts(dayMinutes, thresholdMet = 6.0)
    val targetBriskBouts = detectContiguousBursts(dayMinutes, thresholdMet = 3.0)
        .filter { it.durationMin in 1..5 }

    val vilpaCount = targetVigBouts.count { it.isVilpa }
    val vigMin = dayMinutes.count { it.met >= 6.0 }
    val longestVig = targetVigBouts.maxOfOrNull { it.durationMin } ?: 0
    val peakBurstMet = (targetVigBouts + targetBriskBouts).maxOfOrNull { it.peakMet }

    val recentSummaries = byDay.entries.toList().takeLast(7).map { (d, mins) ->
        val vBouts = detectContiguousBursts(mins, thresholdMet = 6.0)
        val bBouts = detectContiguousBursts(mins, thresholdMet = 3.0).filter { it.durationMin in 1..5 }
        DailyBurstSummary(
            day = d,
            observedMinutes = mins.size,
            vilpaBouts = vBouts.count { it.isVilpa },
            totalVigorousBouts = vBouts.size,
            vigorousMinutes = mins.count { it.met >= 6.0 },
            briskBursts = bBouts.size,
        )
    }

    val combinedBouts = (targetVigBouts + targetBriskBouts.filter { !it.isVigorous })
        .sortedBy { it.startHour }

    return VigorousBurstsResult(
        state = gate,
        targetDay = targetDay,
        isToday = targetDay == today,
        observedMinutes = dayMinutes.size,
        vilpaBoutCount = vilpaCount,
        totalVigorousBouts = targetVigBouts.size,
        vigorousMinutes = vigMin,
        briskBurstCount = targetBriskBouts.size,
        longestVigorousBoutMin = longestVig,
        peakBurstMet = peakBurstMet,
        targetVilpaBouts = 3,
        bouts = combinedBouts,
        recentDays = recentSummaries,
    )
}

private fun detectContiguousBursts(
    sortedMinutes: List<TimedMetMinute>,
    thresholdMet: Double,
): List<ActivityBurst> {
    val bouts = ArrayList<ActivityBurst>()
    var runStartHour = 0.0
    var runLen = 0
    var runPeak = 0.0
    var lastEpoch = Long.MIN_VALUE

    fun flush() {
        if (runLen > 0) {
            val isVig = thresholdMet >= 6.0 || runPeak >= 6.0
            bouts.add(
                ActivityBurst(
                    startHour = runStartHour,
                    durationMin = runLen,
                    peakMet = runPeak,
                    isVigorous = isVig,
                    isVilpa = thresholdMet >= 6.0 && runLen in 1..2,
                )
            )
            runLen = 0
            runPeak = 0.0
        }
    }

    for (m in sortedMinutes) {
        if (m.met >= thresholdMet) {
            if (runLen > 0 && m.minuteEpoch == lastEpoch + 1L) {
                runLen++
                if (m.met > runPeak) runPeak = m.met
            } else {
                flush()
                runStartHour = m.localHour
                runLen = 1
                runPeak = m.met
            }
            lastEpoch = m.minuteEpoch
        } else {
            flush()
        }
    }
    flush()
    return bouts
}
