package md.thomas.openoura.cards.rhythm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.data.Summary
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.TreeMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ── Pure JVM visual analytics engines for Rhythm domain graphs ──────────────────────────────
// Zero Android or Compose imports so every model stays deterministic under JVM unit tests.

const val POLAR_ROSE_MIN_HOURS = 4
const val CONSISTENCY_CALENDAR_MIN_DAYS = 5

private const val RHYTHM_TAG_ACTIVITY_INFO = 80       // 0x50
private const val RHYTHM_TAG_IBI_EVENT = 96           // 0x60
private const val RHYTHM_TAG_GREEN_IBI_QUALITY = 128  // 0x80
private const val MAX_CALENDAR_SPAN_DAYS = 1825L      // cap at 5 years for pathological dates

// ── Widget 4: 24-Hour Nightingale / Coxcomb Polar Energy Rose (Day-1 Live) ──────────────────
// Refinetti 2007 · Windred 2024

enum class PolarRoseMode(val label: String) {
    TODAY("Today"),
    AVG_14D("14d Avg"),
}

enum class PolarIntensityTier {
    SLEEP_REST,
    CALM,
    ACTIVE,
    PEAK,
}

data class PolarRosePetal(
    val hour: Int,                  // 0..23
    val meanActiveMet: Double?,     // MET above rest (null when clock hour unobserved)
    val medianHrBpm: Double?,
    val normalizedRadius: Double,   // [0.0, 1.0], Nightingale sqrt(area) scale
    val energySharePct: Double,     // [0.0, 100.0]
    val tier: PolarIntensityTier,
)

data class PolarRoseSnapshot(
    val mode: PolarRoseMode,
    val daysCount: Int,
    val activeHoursCount: Int,
    val petals: List<PolarRosePetal>,     // length 24
    val peakActiveMet: Double?,
    val peakHour: Int?,
    val morningPct: Double,               // 05:00 to 10:59
    val afternoonPct: Double,             // 11:00 to 16:59
    val eveningPct: Double,               // 17:00 to 23:59
    val overnightPct: Double,             // 00:00 to 04:59
    val dominantWindow: String?,          // Morning | Afternoon | Evening | Overnight | Mixed
)

data class PolarEnergyRoseResult(
    val state: CardState,
    val today: PolarRoseSnapshot,
    val avg14d: PolarRoseSnapshot?,
    val defaultMode: PolarRoseMode,
    val nowHour: Double,                  // 0.0..<24.0
    val sleepStartHour: Double?,
    val sleepEndHour: Double?,
    val rhrRefBpm: Double?,
) {
    fun snapshotFor(mode: PolarRoseMode): PolarRoseSnapshot =
        if (mode == PolarRoseMode.AVG_14D && avg14d != null) avg14d else today
}

fun computePolarEnergyRose(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): PolarEnergyRoseResult {
    val nowZdt = safeInstantOfEpochSecond(ctx.nowUnix).atZone(zone)
    val todayDate = nowZdt.toLocalDate()
    val nowHour = nowZdt.hour + nowZdt.minute / 60.0

    // 1. Collect per-day hourly active MET from Tag 80 events (Day-1 live) and summary.activityProfile.
    val tag80ByDayHour = TreeMap<LocalDate, Array<MutableList<Double>>>()
    for (ev in ctx.events) {
        if (ev.tag != RHYTHM_TAG_ACTIVITY_INFO) continue
        val baseUnix = ctx.unixOf(ev) ?: continue
        if (!isValidEpochSec(baseUnix)) continue
        val metArr = ev.json?.get("met") as? JsonArray ?: continue
        metArr.forEachIndexed { idx, elem ->
            val v = (elem as? JsonPrimitive)?.doubleOrNull ?: return@forEachIndexed
            if (!v.isFinite() || v !in 0.5..25.0) return@forEachIndexed
            val sampleUnix = baseUnix + idx.toLong() * 60L
            if (!isValidEpochSec(sampleUnix)) return@forEachIndexed
            val zdt = safeInstantOfEpochSecond(sampleUnix).atZone(zone)
            val arr = tag80ByDayHour.getOrPut(zdt.toLocalDate()) { Array(HOURS_PER_DAY) { ArrayList() } }
            arr[zdt.hour].add(max(0.0, v - 1.0).coerceAtMost(20.0))
        }
    }

    val profileByDayHour = TreeMap<LocalDate, DoubleArray>()
    val profileObservedMask = HashMap<LocalDate, BooleanArray>()
    for ((rawDay, rawBuckets) in ctx.summary.activityProfile) {
        val d = parseIsoDate(rawDay) ?: continue
        if (rawBuckets.isEmpty()) continue
        val sums = DoubleArray(HOURS_PER_DAY)
        val counts = IntArray(HOURS_PER_DAY)
        for (i in rawBuckets.indices) {
            val v = rawBuckets[i]
            if (!v.isFinite() || v < 0.0) continue
            val h = ((i.toDouble() / rawBuckets.size.toDouble()) * HOURS_PER_DAY).toInt().coerceIn(0, 23)
            sums[h] += v.coerceAtMost(20.0)
            counts[h]++
        }
        val means = DoubleArray(HOURS_PER_DAY)
        val mask = BooleanArray(HOURS_PER_DAY)
        for (h in 0 until HOURS_PER_DAY) {
            if (counts[h] > 0) {
                means[h] = sums[h] / counts[h].toDouble()
                mask[h] = true
            }
        }
        if (mask.any { it }) {
            profileByDayHour[d] = means
            profileObservedMask[d] = mask
        }
    }

    // Merge all available days for hourly active MET (Tag 80 enriches / wins on live day).
    val allMetDays = (tag80ByDayHour.keys + profileByDayHour.keys).distinct().sorted()
    val mergedDayHourlyMet = TreeMap<LocalDate, Array<Double?>>()
    for (d in allMetDays) {
        val tagArr = tag80ByDayHour[d]
        val profArr = profileByDayHour[d]
        val profMask = profileObservedMask[d]
        val row = Array<Double?>(HOURS_PER_DAY) { h ->
            val fromTag = tagArr?.get(h)?.takeIf { it.isNotEmpty() }?.let { meanFinite(it) }
            val fromProf = if (profArr != null && profMask != null && profMask[h]) profArr[h] else null
            fromTag ?: fromProf
        }
        if (row.any { it != null }) {
            mergedDayHourlyMet[d] = row
        }
    }

    // 2. Collect hourly HR from raw events (Tag 128 / 96) and hourlyHrRaw.
    val hrByDayHour = TreeMap<LocalDate, Array<MutableList<Double>>>()
    val globalHrByHour = Array(HOURS_PER_DAY) { ArrayList<Double>() }

    for (ev in ctx.events) {
        if (ev.tag != RHYTHM_TAG_GREEN_IBI_QUALITY && ev.tag != RHYTHM_TAG_IBI_EVENT) continue
        val json = ev.json ?: continue
        val baseUnix = ctx.unixOf(ev) ?: continue
        if (!isValidEpochSec(baseUnix)) continue
        val zdt = safeInstantOfEpochSecond(baseUnix).atZone(zone)
        val hrs = extractRhythmJsonDoubles(json, "hr_bpm", "bpm", "hr").filter { it in 30.0..220.0 }
        val ibis = if (hrs.isEmpty()) {
            extractRhythmJsonDoubles(json, "ibi_ms", "ibi", "ibis")
                .filter { it in 300.0..2000.0 }
                .map { 60_000.0 / it }
                .filter { it in 30.0..220.0 }
        } else {
            emptyList()
        }
        val samples = if (hrs.isNotEmpty()) hrs else ibis
        if (samples.isEmpty()) continue
        val arr = hrByDayHour.getOrPut(zdt.toLocalDate()) { Array(HOURS_PER_DAY) { ArrayList() } }
        arr[zdt.hour].addAll(samples)
        globalHrByHour[zdt.hour].addAll(samples)
    }

    val hourlyHr = decodeHourlyHr(ctx.hourlyHrRaw)
    if (hourlyHr != null) {
        for (bin in hourlyHr.bins) {
            if (bin.hour !in 0..23) continue
            val bpm = bin.median?.takeIf { it.isFinite() && it in 30.0..220.0 }
                ?: listOfNotNull(bin.low, bin.high, bin.min, bin.max)
                    .filter { it.isFinite() && it in 30.0..220.0 }
                    .let { if (it.isEmpty()) null else it.average() }
                ?: continue
            globalHrByHour[bin.hour].add(bpm)
            val d = parseIsoDate(bin.ymd)
                ?: bin.unix.takeIf(::isValidEpochSec)?.let { safeInstantOfEpochSecond(it).atZone(zone).toLocalDate() }
            if (d != null) {
                val arr = hrByDayHour.getOrPut(d) { Array(HOURS_PER_DAY) { ArrayList() } }
                arr[bin.hour].add(bpm)
            }
        }
    }

    // 3. Sleep window arc & resting HR anchor from primary sleep episodes.
    val episodes = extractPrimarySleepEpisodes(ctx.summary)
    val recentEpisodes = episodes.takeLast(14)
    val sleepStartHour = if (recentEpisodes.isNotEmpty()) {
        medianFinite(recentEpisodes.map { it.onsetNoonShifted })?.let(::fromNoonShiftedHour)
    } else {
        null
    }
    val sleepEndHour = if (recentEpisodes.isNotEmpty()) {
        medianFinite(recentEpisodes.map { it.offsetNoonShifted })?.let(::fromNoonShiftedHour)
    } else {
        null
    }
    val rhrRef = medianFinite(
        recentEpisodes.mapNotNull { ep -> ep.night.rhr?.takeIf { it.isFinite() && it in 30.0..120.0 } }
    ) ?: globalHrByHour.mapNotNull { medianFinite(it) }.minOrNull()

    // 4. Build Today snapshot (today if present, else latest available day).
    val targetTodayDate = when {
        mergedDayHourlyMet.containsKey(todayDate) -> todayDate
        else -> mergedDayHourlyMet.keys.lastOrNull()
    }
    val todayMet = targetTodayDate?.let { mergedDayHourlyMet[it] } ?: Array<Double?>(HOURS_PER_DAY) { null }
    val todayHrRaw = targetTodayDate?.let { hrByDayHour[it] }
    val todayHr = Array<Double?>(HOURS_PER_DAY) { h ->
        todayHrRaw?.get(h)?.takeIf { it.isNotEmpty() }?.let { medianFinite(it) }
    }
    val todaySnap = buildPolarRoseSnapshot(
        mode = PolarRoseMode.TODAY,
        daysCount = if (targetTodayDate != null) 1 else 0,
        hourlyMet = todayMet,
        hourlyHr = todayHr,
        rhrRef = rhrRef,
        sleepStartHour = sleepStartHour,
        sleepEndHour = sleepEndHour,
    )

    // 5. Build 14-day average snapshot when >= 3 days exist.
    val recent14Days = mergedDayHourlyMet.keys.toList().takeLast(14)
    val avgSnap = if (recent14Days.size >= 3) {
        val avgMet = Array<Double?>(HOURS_PER_DAY) { h ->
            val vals = recent14Days.mapNotNull { d -> mergedDayHourlyMet[d]?.get(h) }
            meanFinite(vals)
        }
        val avgHr = Array<Double?>(HOURS_PER_DAY) { h ->
            val dayVals = recent14Days.mapNotNull { d -> hrByDayHour[d]?.get(h)?.let { medianFinite(it) } }
            medianFinite(dayVals) ?: medianFinite(globalHrByHour[h])
        }
        buildPolarRoseSnapshot(
            mode = PolarRoseMode.AVG_14D,
            daysCount = recent14Days.size,
            hourlyMet = avgMet,
            hourlyHr = avgHr,
            rhrRef = rhrRef,
            sleepStartHour = sleepStartHour,
            sleepEndHour = sleepEndHour,
        )
    } else {
        null
    }

    val bestHours = max(todaySnap.activeHoursCount, avgSnap?.activeHoursCount ?: 0)
    val defaultMode = when {
        todaySnap.activeHoursCount >= POLAR_ROSE_MIN_HOURS -> PolarRoseMode.TODAY
        avgSnap != null && avgSnap.activeHoursCount >= POLAR_ROSE_MIN_HOURS -> PolarRoseMode.AVG_14D
        else -> PolarRoseMode.TODAY
    }

    return PolarEnergyRoseResult(
        state = rhythmGate("clock hour with activity", "clock hours with activity", bestHours, POLAR_ROSE_MIN_HOURS),
        today = todaySnap,
        avg14d = avgSnap,
        defaultMode = defaultMode,
        nowHour = nowHour,
        sleepStartHour = sleepStartHour,
        sleepEndHour = sleepEndHour,
        rhrRefBpm = rhrRef,
    )
}

private fun buildPolarRoseSnapshot(
    mode: PolarRoseMode,
    daysCount: Int,
    hourlyMet: Array<Double?>,
    hourlyHr: Array<Double?>,
    rhrRef: Double?,
    sleepStartHour: Double?,
    sleepEndHour: Double?,
): PolarRoseSnapshot {
    val observed = hourlyMet.mapNotNull { it?.takeIf { v -> v.isFinite() && v >= 0.0 } }
    val activeHoursCount = observed.size
    val totalActiveMet = observed.sum()
    val peakActiveMet = observed.maxOrNull()

    var morningSum = 0.0
    var afternoonSum = 0.0
    var eveningSum = 0.0
    var overnightSum = 0.0

    var peakHour: Int? = null
    var peakVal = -1.0

    val petals = (0 until HOURS_PER_DAY).map { h ->
        val met = hourlyMet[h]?.takeIf { it.isFinite() && it >= 0.0 }
        val hr = hourlyHr[h]?.takeIf { it.isFinite() && it in 30.0..220.0 }
        if (met != null) {
            when (h) {
                in 5..10 -> morningSum += met
                in 11..16 -> afternoonSum += met
                in 17..23 -> eveningSum += met
                else -> overnightSum += met
            }
            if (met > peakVal) {
                peakVal = met
                peakHour = h
            }
        }
        val normR = if (met != null && peakActiveMet != null && peakActiveMet > 1e-6) {
            sqrt((met / peakActiveMet).coerceIn(0.0, 1.0))
        } else {
            0.0
        }
        val share = if (met != null && totalActiveMet > 1e-6) {
            (met / totalActiveMet * 100.0).coerceIn(0.0, 100.0)
        } else {
            0.0
        }
        val tier = classifyPetalTier(
            hour = h,
            activeMet = met,
            hrBpm = hr,
            rhrRef = rhrRef,
            sleepStart = sleepStartHour,
            sleepEnd = sleepEndHour,
        )
        PolarRosePetal(
            hour = h,
            meanActiveMet = met,
            medianHrBpm = hr,
            normalizedRadius = normR,
            energySharePct = share,
            tier = tier,
        )
    }

    val denom = max(totalActiveMet, 1e-9)
    val morningPct = if (totalActiveMet > 1e-6) morningSum / denom * 100.0 else 0.0
    val afternoonPct = if (totalActiveMet > 1e-6) afternoonSum / denom * 100.0 else 0.0
    val eveningPct = if (totalActiveMet > 1e-6) eveningSum / denom * 100.0 else 0.0
    val overnightPct = if (totalActiveMet > 1e-6) overnightSum / denom * 100.0 else 0.0

    val dominant = if (totalActiveMet <= 1e-6) {
        null
    } else {
        when {
            morningPct >= 45.0 -> "Morning"
            afternoonPct >= 45.0 -> "Afternoon"
            eveningPct >= 45.0 -> "Evening"
            overnightPct >= 45.0 -> "Overnight"
            else -> "Mixed"
        }
    }

    return PolarRoseSnapshot(
        mode = mode,
        daysCount = daysCount,
        activeHoursCount = activeHoursCount,
        petals = petals,
        peakActiveMet = peakActiveMet,
        peakHour = peakHour,
        morningPct = morningPct,
        afternoonPct = afternoonPct,
        eveningPct = eveningPct,
        overnightPct = overnightPct,
        dominantWindow = dominant,
    )
}

private fun classifyPetalTier(
    hour: Int,
    activeMet: Double?,
    hrBpm: Double?,
    rhrRef: Double?,
    sleepStart: Double?,
    sleepEnd: Double?,
): PolarIntensityTier {
    val inSleepArc = if (sleepStart != null && sleepEnd != null) {
        val hCenter = hour + 0.5
        val span = forwardClockDiffHours(sleepStart, sleepEnd)
        val dist = forwardClockDiffHours(sleepStart, hCenter)
        dist <= span
    } else {
        false
    }
    if (inSleepArc && (activeMet == null || activeMet < 0.25)) {
        return PolarIntensityTier.SLEEP_REST
    }
    if (hrBpm != null && rhrRef != null) {
        val delta = hrBpm - rhrRef
        return when {
            delta <= 6.0 && (activeMet == null || activeMet < 0.30) -> PolarIntensityTier.SLEEP_REST
            delta <= 18.0 -> PolarIntensityTier.CALM
            delta <= 34.0 -> PolarIntensityTier.ACTIVE
            else -> PolarIntensityTier.PEAK
        }
    }
    val met = activeMet ?: 0.0
    return when {
        met < 0.15 -> PolarIntensityTier.SLEEP_REST
        met < 0.55 -> PolarIntensityTier.CALM
        met < 1.35 -> PolarIntensityTier.ACTIVE
        else -> PolarIntensityTier.PEAK
    }
}

// ── Widget 5: Multi-Week Consistency Heatmap Grid (30D / 90D / ALL) ─────────────────────────
// Phillips 2017 · Windred 2024

enum class ConsistencyMetric(val label: String) {
    ALL_3("All 3"),
    SLEEP("Sleep"),
    HRV("HRV"),
    STEPS("Steps"),
}

enum class CalendarWindow(val label: String, val maxWeeks: Int?) {
    D30("30D", 5),
    D90("90D", 13),
    ALL("ALL", null),
}

data class CalendarDayCell(
    val date: LocalDate,
    val dateStr: String,
    val dayOfWeekIndex: Int,      // 0 = Mon .. 6 = Sun
    val isFuture: Boolean,
    val isLatestRecorded: Boolean,
    val sleepHours: Double?,
    val hrvMs: Double?,
    val steps: Double?,
    val sleepLevel: Int,          // 0 = none, 1 = miss, 2 = near, 3 = hit, 4 = strong
    val hrvLevel: Int,
    val stepsLevel: Int,
    val all3Level: Int,
    val goalsHit: Int,            // 0..3
    val metricsPresent: Int,      // 0..3
) {
    fun levelFor(metric: ConsistencyMetric): Int = when (metric) {
        ConsistencyMetric.ALL_3 -> all3Level
        ConsistencyMetric.SLEEP -> sleepLevel
        ConsistencyMetric.HRV -> hrvLevel
        ConsistencyMetric.STEPS -> stepsLevel
    }
}

data class CalendarWeekColumn(
    val mondayDate: LocalDate,
    val monthHeader: String?,     // e.g. "Dec" or "Jan '25" on month transition
    val days: List<CalendarDayCell>, // exact length 7 (Mon..Sun)
)

data class ConsistencyWindowSlice(
    val window: CalendarWindow,
    val metric: ConsistencyMetric,
    val weeks: List<CalendarWeekColumn>,
    val recordedDays: Int,
    val goalsMetDays: Int,
    val hitRatePct: Double?,
    val currentStreak: Int,
    val longestStreak: Int,
    val latestCell: CalendarDayCell?,
)

data class ConsistencyCalendarResult(
    val state: CardState,
    val totalRecordedDays: Int,
    val totalWeeks: Int,
    val sleepTargetH: Double,
    val hrvBaselineMs: Double?,
    val stepsTarget: Double,
    val allWeeks: List<CalendarWeekColumn>,
    val default30dAll3: ConsistencyWindowSlice,
)

fun computeConsistencyCalendar(summary: Summary): ConsistencyCalendarResult {
    // 1. Primary sleep per wake date (longest night wins).
    val sleepByDay = TreeMap<LocalDate, Double>()
    val hrvByDay = TreeMap<LocalDate, Double>()
    val bestDurByDay = HashMap<LocalDate, Double>()

    for (night in summary.nights) {
        val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
        val day = parseIsoDate(wakeStr) ?: continue
        val dur = night.inBedH?.takeIf { it.isFinite() && it in 0.5..24.0 }
        val hrv = night.hrvMs?.takeIf { it.isFinite() && it in 1.0..500.0 }
        val rank = dur ?: 0.0
        val prevRank = bestDurByDay[day] ?: -1.0
        if (rank >= prevRank) {
            bestDurByDay[day] = rank
            if (dur != null) sleepByDay[day] = dur
            if (hrv != null) hrvByDay[day] = hrv
        }
    }

    val stepsByDay = TreeMap<LocalDate, Double>()
    for ((rawDay, stat) in summary.activityDaily) {
        val day = parseIsoDate(rawDay) ?: continue
        stat.steps?.takeIf { it.isFinite() && it >= 0.0 }?.let { stepsByDay[day] = it }
    }

    val allDates = (sleepByDay.keys + hrvByDay.keys + stepsByDay.keys).distinct().sorted()
    val validDaysCount = allDates.size

    val sleepTargetH = summary.sleepDebt
        ?.takeIf { it.valid && it.needH.isFinite() && it.needH in 5.5..10.5 }
        ?.needH ?: 7.5
    val recentHrvs = hrvByDay.values.toList().takeLast(30)
    val hrvBaseline = summary.vitals.hrv.baseline?.takeIf { it.isFinite() && it in 5.0..300.0 }
        ?: medianFinite(recentHrvs)
        ?: medianFinite(hrvByDay.values.toList())
    val stepsTarget = 7500.0

    if (allDates.isEmpty() || validDaysCount < CONSISTENCY_CALENDAR_MIN_DAYS) {
        val emptySlice = ConsistencyWindowSlice(
            window = CalendarWindow.D30,
            metric = ConsistencyMetric.ALL_3,
            weeks = emptyList(),
            recordedDays = validDaysCount,
            goalsMetDays = 0,
            hitRatePct = null,
            currentStreak = 0,
            longestStreak = 0,
            latestCell = null,
        )
        return ConsistencyCalendarResult(
            state = rhythmGate("day of ring history", "days of ring history", validDaysCount, CONSISTENCY_CALENDAR_MIN_DAYS),
            totalRecordedDays = validDaysCount,
            totalWeeks = 0,
            sleepTargetH = sleepTargetH,
            hrvBaselineMs = hrvBaseline,
            stepsTarget = stepsTarget,
            allWeeks = emptyList(),
            default30dAll3 = emptySlice,
        )
    }

    val latestDate = allDates.last()
    val rawEarliest = allDates.first()
    val boundedEarliest = if (latestDate.toEpochDay() - rawEarliest.toEpochDay() > MAX_CALENDAR_SPAN_DAYS) {
        latestDate.minusDays(MAX_CALENDAR_SPAN_DAYS)
    } else {
        rawEarliest
    }

    val gridStart = boundedEarliest.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val gridEnd = latestDate.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    val multiYear = gridStart.year != gridEnd.year

    val allWeeks = ArrayList<CalendarWeekColumn>()
    var cursorMonday = gridStart
    var prevMonth = -1

    while (!cursorMonday.isAfter(gridEnd)) {
        val days = ArrayList<CalendarDayCell>(7)
        for (offset in 0..6) {
            val d = cursorMonday.plusDays(offset.toLong())
            val isFuture = d.isAfter(latestDate)
            val sleepH = if (isFuture) null else sleepByDay[d]
            val hrvMs = if (isFuture) null else hrvByDay[d]
            val steps = if (isFuture) null else stepsByDay[d]

            val sleepLvl = scoreSleepLevel(sleepH, sleepTargetH)
            val hrvLvl = scoreHrvLevel(hrvMs, hrvBaseline)
            val stepsLvl = scoreStepsLevel(steps, stepsTarget)

            val presentCount = (if (sleepLvl > 0) 1 else 0) +
                (if (hrvLvl > 0) 1 else 0) +
                (if (stepsLvl > 0) 1 else 0)
            val goalsHit = (if (sleepLvl >= 3) 1 else 0) +
                (if (hrvLvl >= 3) 1 else 0) +
                (if (stepsLvl >= 3) 1 else 0)
            val all3Lvl = if (presentCount == 0) 0 else (goalsHit + 1).coerceIn(1, 4)

            days.add(
                CalendarDayCell(
                    date = d,
                    dateStr = d.toString(),
                    dayOfWeekIndex = offset,
                    isFuture = isFuture,
                    isLatestRecorded = d == latestDate,
                    sleepHours = sleepH,
                    hrvMs = hrvMs,
                    steps = steps,
                    sleepLevel = sleepLvl,
                    hrvLevel = hrvLvl,
                    stepsLevel = stepsLvl,
                    all3Level = all3Lvl,
                    goalsHit = goalsHit,
                    metricsPresent = presentCount,
                )
            )
        }

        // Month header when a new month starts in this week column (check Monday or first day of month inside week)
        val labelDay = days.firstOrNull { it.date.dayOfMonth == 1 } ?: days.first()
        val mVal = labelDay.date.year * 12 + labelDay.date.monthValue
        val header = if (mVal != prevMonth) {
            prevMonth = mVal
            val mShort = labelDay.date.month.getDisplayName(TextStyle.SHORT, Locale.US)
            if (multiYear && (labelDay.date.monthValue == 1 || allWeeks.isEmpty())) {
                "$mShort '${"%02d".format(labelDay.date.year % 100)}"
            } else {
                mShort
            }
        } else {
            null
        }

        allWeeks.add(CalendarWeekColumn(mondayDate = cursorMonday, monthHeader = header, days = days))
        cursorMonday = cursorMonday.plusWeeks(1)
    }

    val result = ConsistencyCalendarResult(
        state = CardState.Ready,
        totalRecordedDays = validDaysCount,
        totalWeeks = allWeeks.size,
        sleepTargetH = sleepTargetH,
        hrvBaselineMs = hrvBaseline,
        stepsTarget = stepsTarget,
        allWeeks = allWeeks,
        default30dAll3 = sliceWeeks(allWeeks, CalendarWindow.D30, ConsistencyMetric.ALL_3),
    )
    return result
}

fun sliceConsistencyCalendar(
    result: ConsistencyCalendarResult,
    window: CalendarWindow,
    metric: ConsistencyMetric,
): ConsistencyWindowSlice = sliceWeeks(result.allWeeks, window, metric)

private fun sliceWeeks(
    allWeeks: List<CalendarWeekColumn>,
    window: CalendarWindow,
    metric: ConsistencyMetric,
): ConsistencyWindowSlice {
    val sliced = if (window.maxWeeks != null && allWeeks.size > window.maxWeeks) {
        allWeeks.takeLast(window.maxWeeks)
    } else {
        allWeeks
    }

    // Recompute first column header cleanly if sliced mid-month
    val normalizedWeeks = if (sliced.isNotEmpty() && sliced.first().monthHeader == null) {
        val firstDay = sliced.first().mondayDate
        val multiYear = sliced.first().mondayDate.year != sliced.last().mondayDate.year
        val mShort = firstDay.month.getDisplayName(TextStyle.SHORT, Locale.US)
        val hdr = if (multiYear) "$mShort '${"%02d".format(firstDay.year % 100)}" else mShort
        listOf(sliced.first().copy(monthHeader = hdr)) + sliced.drop(1)
    } else {
        sliced
    }

    var recorded = 0
    var met = 0
    var runningStreak = 0
    var longestStreak = 0
    var latestCell: CalendarDayCell? = null

    val recordedLevels = ArrayList<Int>()
    for (col in normalizedWeeks) {
        for (cell in col.days) {
            if (cell.isFuture) continue
            val lvl = cell.levelFor(metric)
            if (lvl > 0) {
                recorded++
                recordedLevels.add(lvl)
                latestCell = cell
                if (lvl >= 3) {
                    met++
                    runningStreak++
                    if (runningStreak > longestStreak) longestStreak = runningStreak
                } else {
                    runningStreak = 0
                }
            }
        }
    }

    // Current streak counts consecutive recorded days with level >= 3 working backward from latest recorded day.
    var currentStreak = 0
    for (i in recordedLevels.lastIndex downTo 0) {
        if (recordedLevels[i] >= 3) currentStreak++ else break
    }

    val hitRate = if (recorded > 0) (met.toDouble() / recorded.toDouble() * 100.0) else null

    return ConsistencyWindowSlice(
        window = window,
        metric = metric,
        weeks = normalizedWeeks,
        recordedDays = recorded,
        goalsMetDays = met,
        hitRatePct = hitRate,
        currentStreak = currentStreak,
        longestStreak = longestStreak,
        latestCell = latestCell,
    )
}

private fun scoreSleepLevel(hours: Double?, targetH: Double): Int {
    if (hours == null || !hours.isFinite() || hours <= 0.0) return 0
    return when {
        hours < targetH - 1.5 -> 1
        hours < targetH - 0.5 -> 2
        hours < targetH -> 3
        hours <= 10.5 -> 4
        else -> 3
    }
}

private fun scoreHrvLevel(hrvMs: Double?, baseMs: Double?): Int {
    if (hrvMs == null || !hrvMs.isFinite() || baseMs == null || !baseMs.isFinite() || baseMs <= 0.0) return 0
    val ratio = hrvMs / baseMs
    return when {
        ratio < 0.85 -> 1
        ratio < 0.95 -> 2
        ratio <= 1.08 -> 3
        else -> 4
    }
}

private fun scoreStepsLevel(steps: Double?, targetSteps: Double): Int {
    if (steps == null || !steps.isFinite() || steps < 0.0) return 0
    val lowFloor = min(4000.0, targetSteps * 0.55)
    val strongFloor = max(10_000.0, targetSteps * 1.30)
    return when {
        steps < lowFloor -> 1
        steps < targetSteps -> 2
        steps < strongFloor -> 3
        else -> 4
    }
}

// ── Shared pure-JVM helpers ─────────────────────────────────────────────────────────────────

private fun extractRhythmJsonDoubles(json: JsonObject, vararg keys: String): List<Double> {
    for (key in keys) {
        val elem: JsonElement = json[key] ?: continue
        when (elem) {
            is JsonArray -> {
                val out = ArrayList<Double>(elem.size)
                for (item in elem) {
                    val v = (item as? JsonPrimitive)?.doubleOrNull
                    if (v != null && v.isFinite()) out.add(v)
                }
                if (out.isNotEmpty()) return out
            }
            is JsonPrimitive -> {
                val v = elem.doubleOrNull
                if (v != null && v.isFinite()) return listOf(v)
            }
            else -> Unit
        }
    }
    return emptyList()
}

internal fun formatStepsCompact(steps: Double?): String {
    if (steps == null || !steps.isFinite()) return "n/a"
    return "%,d".format(Locale.US, Math.round(steps))
}
