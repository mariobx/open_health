package md.thomas.openoura.cards.heart

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import md.thomas.openoura.aggregations.HourlyHrPayload
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.MAX_VALID_EPOCH_SEC
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.linearQuantile
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM analytics engines for the Heart domain's extended visual graph cards:
 * - Widget 9 (`nocturnal_hrv_curve`): Overnight HRV gradient area horizon vs 14-night P25-P75 envelope.
 * - Widget 10 (`aerobic_efficiency`): Dual-band cardiac aerobic efficiency trend + baseline delta fill.
 *
 * ZERO Android or Compose imports so every calculation is deterministic under plain JVM JUnit tests.
 */

// ── Widget 9: Overnight HRV Recovery Horizon ──────────────────────────────────────────────────

internal const val HRV_CURVE_MIN_SAMPLES = 8
internal const val HRV_CURVE_GRID_COUNT = 21 // 0%, 5%, ..., 100%
internal const val HRV_CURVE_MAX_ENVELOPE_NIGHTS = 14
internal const val HRV_CURVE_MIN_ENVELOPE_NIGHTS = 3
private const val MIN_PHYSIO_HRV_MS = 5.0
private const val MAX_PHYSIO_HRV_MS = 300.0

enum class NocturnalHrvPattern(val label: String) {
    EARLY_SURGE("Early surge"),
    STEADY_CLIMB("Steady climb"),
    EVEN("Steady"),
    LATE_RECOVERY("Late recovery"),
    SUPPRESSED("Below typical"),
}

data class NocturnalHrvGridPoint(
    val progressPct: Double, // 0.0 .. 100.0
    val clockLabel: String,  // e.g. "01:30" or "25%" when clock bounds absent
    val latestMs: Double,
    val p25Ms: Double?,
    val medianMs: Double?,
    val p75Ms: Double?,
)

data class NocturnalHrvCurveSummary(
    val state: CardState,
    val qualifyingNightCount: Int,
    val envelopeNightCount: Int,
    val latestDate: String?,
    val startLabel: String?,
    val endLabel: String?,
    val points: List<NocturnalHrvGridPoint>,
    val meanHrvMs: Double?,
    val firstHalfMeanMs: Double?,
    val secondHalfMeanMs: Double?,
    val overnightSlopeMsPerHr: Double?,
    val peakHrvMs: Double?,
    val peakProgressPct: Double?,
    val peakClockLabel: String?,
    val peakGridIndex: Int,
    val vsEnvelopeMedianMs: Double?,
    val pattern: NocturnalHrvPattern?,
    val allNightMeans: List<Pair<String, Double>> = emptyList(),
)

/**
 * Computes the overnight HRV recovery curve for the latest qualifying night alongside a
 * personal 14-night P25-P75 ghost envelope (shown once at least 3 prior qualifying nights exist).
 */
fun computeNocturnalHrvCurve(summary: Summary): NocturnalHrvCurveSummary {
    data class ValidHrvNight(
        val date: LocalDate,
        val night: NightRow,
        val grid: DoubleArray,
        val meanMs: Double,
    )

    val validNights = ArrayList<ValidHrvNight>()
    for ((date, night) in primaryNightsChronological(summary)) {
        val raw = night.series?.hrv
            ?.filter { it.isFinite() && it in MIN_PHYSIO_HRV_MS..MAX_PHYSIO_HRV_MS }
            .orEmpty()
        if (raw.size < HRV_CURVE_MIN_SAMPLES) continue
        val grid = resampleHrvGrid(raw, HRV_CURVE_GRID_COUNT)
        val meanMs = grid.average()
        if (!meanMs.isFinite()) continue
        validNights.add(ValidHrvNight(date = date, night = night, grid = grid, meanMs = meanMs))
    }

    val gate = CardState.gate("night with HRV curve", have = validNights.size, need = 1)
    if (validNights.isEmpty()) {
        return NocturnalHrvCurveSummary(
            state = gate,
            qualifyingNightCount = 0,
            envelopeNightCount = 0,
            latestDate = null,
            startLabel = null,
            endLabel = null,
            points = emptyList(),
            meanHrvMs = null,
            firstHalfMeanMs = null,
            secondHalfMeanMs = null,
            overnightSlopeMsPerHr = null,
            peakHrvMs = null,
            peakProgressPct = null,
            peakClockLabel = null,
            peakGridIndex = 0,
            vsEnvelopeMedianMs = null,
            pattern = null,
        )
    }

    val latest = validNights.last()
    val prior = validNights.dropLast(1).takeLast(HRV_CURVE_MAX_ENVELOPE_NIGHTS)
    val hasEnvelope = prior.size >= HRV_CURVE_MIN_ENVELOPE_NIGHTS

    val startHour = parseClockHour(latest.night.start)
    val endHour = parseClockHour(latest.night.end)
    val durationHours = resolveNightDurationHours(latest.night, startHour, endHour)

    val points = ArrayList<NocturnalHrvGridPoint>(HRV_CURVE_GRID_COUNT)
    var peakIdx = 0
    var peakVal = latest.grid[0]
    val p25Vals = ArrayList<Double>(HRV_CURVE_GRID_COUNT)
    val medVals = ArrayList<Double>(HRV_CURVE_GRID_COUNT)

    for (i in 0 until HRV_CURVE_GRID_COUNT) {
        val frac = i.toDouble() / (HRV_CURVE_GRID_COUNT - 1).toDouble()
        val progressPct = frac * 100.0
        val value = latest.grid[i]
        if (value > peakVal) {
            peakVal = value
            peakIdx = i
        }
        val clockLabel = if (startHour != null) {
            formatClockHour(wrapClockHour(startHour + frac * durationHours))
        } else {
            "${progressPct.toInt()}%"
        }
        val p25: Double?
        val med: Double?
        val p75: Double?
        if (hasEnvelope) {
            val slice = prior.map { it.grid[i] }.sorted()
            p25 = linearQuantile(slice, 0.25)
            med = linearQuantile(slice, 0.50)
            p75 = linearQuantile(slice, 0.75)
            if (p25 != null) p25Vals.add(p25)
            if (med != null) medVals.add(med)
        } else {
            p25 = null
            med = null
            p75 = null
        }
        points.add(
            NocturnalHrvGridPoint(
                progressPct = progressPct,
                clockLabel = clockLabel,
                latestMs = value,
                p25Ms = p25,
                medianMs = med,
                p75Ms = p75,
            )
        )
    }

    val midIdx = HRV_CURVE_GRID_COUNT / 2 // 10 (50%)
    val firstHalfMean = (0..midIdx).map { latest.grid[it] }.average()
    val secondHalfMean = (midIdx until HRV_CURVE_GRID_COUNT).map { latest.grid[it] }.average()

    val xsHours = List(HRV_CURVE_GRID_COUNT) { i ->
        (i.toDouble() / (HRV_CURVE_GRID_COUNT - 1).toDouble()) * durationHours
    }
    val slopePerHr = simpleOlsSlope(xsHours, latest.grid.toList())

    val envelopeP25Mean = if (p25Vals.isNotEmpty()) p25Vals.average() else null
    val envelopeMedMean = if (medVals.isNotEmpty()) medVals.average() else null
    val vsEnvelope = envelopeMedMean?.let { latest.meanMs - it }
    val peakProgress = points[peakIdx].progressPct

    val pattern = when {
        envelopeP25Mean != null && latest.meanMs < envelopeP25Mean -> NocturnalHrvPattern.SUPPRESSED
        peakProgress >= 80.0 && secondHalfMean >= firstHalfMean * 1.10 -> NocturnalHrvPattern.LATE_RECOVERY
        firstHalfMean >= secondHalfMean * 1.10 -> NocturnalHrvPattern.EARLY_SURGE
        secondHalfMean >= firstHalfMean * 1.15 -> NocturnalHrvPattern.STEADY_CLIMB
        else -> NocturnalHrvPattern.EVEN
    }

    return NocturnalHrvCurveSummary(
        state = CardState.Ready,
        qualifyingNightCount = validNights.size,
        envelopeNightCount = prior.size,
        latestDate = latest.date.toString(),
        startLabel = points.firstOrNull()?.clockLabel,
        endLabel = points.lastOrNull()?.clockLabel,
        points = points,
        meanHrvMs = latest.meanMs,
        firstHalfMeanMs = firstHalfMean,
        secondHalfMeanMs = secondHalfMean,
        overnightSlopeMsPerHr = slopePerHr,
        peakHrvMs = peakVal,
        peakProgressPct = peakProgress,
        peakClockLabel = points[peakIdx].clockLabel,
        peakGridIndex = peakIdx,
        vsEnvelopeMedianMs = vsEnvelope,
        pattern = pattern,
        allNightMeans = validNights.map { it.date.toString() to it.meanMs },
    )
}

private fun resampleHrvGrid(values: List<Double>, targetSize: Int): DoubleArray {
    if (values.isEmpty() || targetSize <= 0) return DoubleArray(0)
    if (values.size == 1 || targetSize == 1) return DoubleArray(targetSize) { values.first() }
    val out = DoubleArray(targetSize)
    val lastSrc = values.size - 1
    for (i in 0 until targetSize) {
        val pos = i.toDouble() * lastSrc.toDouble() / (targetSize - 1).toDouble()
        val lo = floor(pos).toInt().coerceIn(0, lastSrc)
        val hi = min(lo + 1, lastSrc)
        val frac = pos - lo.toDouble()
        out[i] = values[lo] * (1.0 - frac) + values[hi] * frac
    }
    return out
}

private fun resolveNightDurationHours(night: NightRow, startHour: Double?, endHour: Double?): Double {
    val inBed = night.inBedH?.takeIf { it.isFinite() && it in 0.5..18.0 }
    if (inBed != null) return inBed
    if (startHour != null && endHour != null) {
        var span = endHour - startHour
        if (span <= 0.0) span += 24.0
        if (span in 0.5..18.0) return span
    }
    return 8.0
}

// ── Widget 10: Cardiac Aerobic Efficiency Trend ───────────────────────────────────────────────

internal const val AEROBIC_MIN_PAIRED_DAYS = 5
private const val AEROBIC_MIN_WAKING_HOURS = 4
private const val AEROBIC_MIN_STEPS = 1000.0
private const val AEROBIC_MIN_ACTIVE_KCAL = 80.0
private const val AEROBIC_MIN_EXCESS_BPM = 4.0
private const val AEROBIC_EMA_ALPHA = 0.25 // 7-day EMA: 2 / (7 + 1)
private const val TAG_IBI_EVENT = 96

enum class AerobicEfficiencyRange(val label: String, val maxDays: Int?) {
    D30("30D", 30),
    D90("90D", 90),
    ALL("ALL", null),
}

data class AerobicEfficiencyPoint(
    val date: String,
    val cei: Double,          // steps/+bpm (primary) or cal/+bpm (fallback)
    val smoothedCei: Double,  // 7-day exponential moving average
    val wakingHrBpm: Double,
    val rhrBpm: Double,
    val excessHrBpm: Double,
    val steps: Double?,
    val activeKcal: Double?,
    val activeMetMean: Double?,
    val deltaVsBaselinePct: Double,
)

data class AerobicEfficiencySummary(
    val state: CardState,
    val pairedDayCount: Int,
    val usesKcalFallback: Boolean,
    val unitLabel: String,
    val points: List<AerobicEfficiencyPoint>,
    val baseline30dCei: Double?,
    val latestCei: Double?,
    val recent7dCei: Double?,
    val deltaVs30dPct: Double?,
    val slope28dPctPerMonth: Double?,
    val meanWakingHrBpm: Double?,
    val meanRhrBpm: Double?,
)

/**
 * Slices [points] for the requested UI time horizon (`30D`, `90D`, `ALL`) anchored on the latest date.
 */
fun sliceAerobicEfficiencyPoints(
    points: List<AerobicEfficiencyPoint>,
    range: AerobicEfficiencyRange,
): List<AerobicEfficiencyPoint> {
    val maxDays = range.maxDays ?: return points
    if (points.isEmpty()) return emptyList()
    val latestDate = parseStoredLocalDay(points.last().date) ?: return points.takeLast(maxDays)
    val cutoff = latestDate.minusDays((maxDays - 1).toLong())
    val filtered = points.filter { p ->
        val d = parseStoredLocalDay(p.date)
        d != null && !d.isBefore(cutoff)
    }
    return if (filtered.size >= 2) filtered else points.takeLast(min(points.size, maxDays))
}

/**
 * Computes daily Cardiac Efficiency Index (CEI = daily steps or active calories per excess waking
 * heartbeat above resting HR) across paired days, along with a 7-day smoothed curve, 30-day
 * personal baseline median, and 28-day linear efficiency trend.
 */
fun computeAerobicEfficiency(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): AerobicEfficiencySummary = computeAerobicEfficiency(
    summary = ctx.summary,
    hourly = decodeHourlyHr(ctx.hourlyHrRaw),
    events = ctx.events,
    ringClock = ctx.ringClock,
    zone = zone,
)

fun computeAerobicEfficiency(
    summary: Summary,
    hourly: HourlyHrPayload?,
    events: List<EventStore.Ev> = emptyList(),
    ringClock: EventStore.RingClock? = null,
    zone: ZoneId = ZoneId.systemDefault(),
): AerobicEfficiencySummary {
    val wakingHrByDay = extractDailyWakingHr(hourly, events, ringClock, zone)
    val rhrByDay = TreeMap<LocalDate, Double>()
    for ((date, night) in primaryNightsChronological(summary)) {
        val rhr = night.rhr?.takeIf { it.isFinite() && it in 30.0..120.0 } ?: continue
        rhrByDay[date] = rhr
    }
    val globalRhrFallback = exactMedian(rhrByDay.values.toList())
        ?: summary.vitals.rhr.baseline?.takeIf { it.isFinite() && it in 30.0..120.0 }

    val wakingMetByDay = extractWakingActiveMetByDay(summary)

    data class RawDayPair(
        val date: LocalDate,
        val wakingHr: Double,
        val rhr: Double,
        val excessHr: Double,
        val steps: Double?,
        val activeKcal: Double?,
        val activeMetMean: Double?,
    )

    val allDays = TreeMap<LocalDate, RawDayPair>()
    val sortedActivityDays = summary.activityDaily.entries
        .mapNotNull { (rawDate, stat) -> parseStoredLocalDay(rawDate)?.let { it to stat } }
        .sortedBy { it.first }

    for ((day, stat) in sortedActivityDays) {
        val wakingHr = wakingHrByDay[day] ?: continue
        val rhr = resolveCausalRhr(day, rhrByDay, globalRhrFallback) ?: continue
        val excessHr = max(AEROBIC_MIN_EXCESS_BPM, wakingHr - rhr)
        val steps = stat.steps?.takeIf { it.isFinite() && it in AEROBIC_MIN_STEPS..1_000_000.0 }
        val kcal = stat.activeKcal?.takeIf { it.isFinite() && it in AEROBIC_MIN_ACTIVE_KCAL..50_000.0 }
        if (steps == null && kcal == null) continue
        allDays[day] = RawDayPair(
            date = day,
            wakingHr = wakingHr,
            rhr = rhr,
            excessHr = excessHr,
            steps = steps,
            activeKcal = kcal,
            activeMetMean = wakingMetByDay[day],
        )
    }

    val stepCandidates = allDays.values.filter { it.steps != null }
    val kcalCandidates = allDays.values.filter { it.activeKcal != null }

    val useKcalFallback = stepCandidates.size < AEROBIC_MIN_PAIRED_DAYS && kcalCandidates.size >= AEROBIC_MIN_PAIRED_DAYS
    val selected = if (useKcalFallback) kcalCandidates else stepCandidates
    val unitLabel = if (useKcalFallback) "cal/+bpm" else "stp/+bpm"

    val gate = CardState.gate("days with HR and movement", have = selected.size, need = AEROBIC_MIN_PAIRED_DAYS)
    if (selected.size < AEROBIC_MIN_PAIRED_DAYS) {
        return AerobicEfficiencySummary(
            state = gate,
            pairedDayCount = selected.size,
            usesKcalFallback = useKcalFallback,
            unitLabel = unitLabel,
            points = emptyList(),
            baseline30dCei = null,
            latestCei = null,
            recent7dCei = null,
            deltaVs30dPct = null,
            slope28dPctPerMonth = null,
            meanWakingHrBpm = null,
            meanRhrBpm = null,
        )
    }

    val rawCeiList = selected.map { pair ->
        val num = if (useKcalFallback) pair.activeKcal!! else pair.steps!!
        num / pair.excessHr
    }

    val latestDate = selected.last().date
    val cutoff30 = latestDate.minusDays(29)
    val recent30Ceis = selected.zip(rawCeiList)
        .filter { (pair, _) -> !pair.date.isBefore(cutoff30) }
        .map { it.second }
    val baseline30d = exactMedian(if (recent30Ceis.size >= 3) recent30Ceis else rawCeiList)
        ?.takeIf { it.isFinite() && it > 1e-6 }
        ?: rawCeiList.average().takeIf { it.isFinite() }?.coerceAtLeast(1e-6)
        ?: 1.0

    val points = ArrayList<AerobicEfficiencyPoint>(selected.size)
    var ema = rawCeiList.first()
    for (i in selected.indices) {
        val pair = selected[i]
        val cei = rawCeiList[i]
        ema = if (i == 0) cei else (AEROBIC_EMA_ALPHA * cei + (1.0 - AEROBIC_EMA_ALPHA) * ema)
        val deltaPct = (((cei - baseline30d) / baseline30d) * 100.0).let { if (it.isFinite()) it else 0.0 }
        points.add(
            AerobicEfficiencyPoint(
                date = pair.date.toString(),
                cei = cei,
                smoothedCei = ema,
                wakingHrBpm = pair.wakingHr,
                rhrBpm = pair.rhr,
                excessHrBpm = pair.excessHr,
                steps = pair.steps,
                activeKcal = pair.activeKcal,
                activeMetMean = pair.activeMetMean,
                deltaVsBaselinePct = deltaPct,
            )
        )
    }

    val recent7 = points.takeLast(min(7, points.size))
    val recent7dMedian = exactMedian(recent7.map { it.cei })
    val deltaVs30dPct = recent7dMedian?.let { (((it - baseline30d) / baseline30d) * 100.0).takeIf { d -> d.isFinite() } }

    val cutoff28 = latestDate.minusDays(27)
    val recent28Pairs = selected.zip(rawCeiList).filter { (pair, _) -> !pair.date.isBefore(cutoff28) }
    val slope28dPctPerMonth = if (recent28Pairs.size >= 5) {
        val anchor = recent28Pairs.first().first.date
        val xs = recent28Pairs.map { ChronoUnit.DAYS.between(anchor, it.first.date).toDouble() }
        val ys = recent28Pairs.map { it.second }
        simpleOlsSlope(xs, ys)?.let { slopePerDay ->
            ((slopePerDay * 30.0 / baseline30d) * 100.0).takeIf { it.isFinite() }
        }
    } else {
        null
    }

    return AerobicEfficiencySummary(
        state = CardState.Ready,
        pairedDayCount = points.size,
        usesKcalFallback = useKcalFallback,
        unitLabel = unitLabel,
        points = points,
        baseline30dCei = baseline30d,
        latestCei = points.last().cei,
        recent7dCei = recent7dMedian,
        deltaVs30dPct = deltaVs30dPct,
        slope28dPctPerMonth = slope28dPctPerMonth,
        meanWakingHrBpm = recent7.map { it.wakingHrBpm }.average(),
        meanRhrBpm = recent7.map { it.rhrBpm }.average(),
    )
}

private fun extractDailyWakingHr(
    hourly: HourlyHrPayload?,
    events: List<EventStore.Ev>,
    ringClock: EventStore.RingClock?,
    zone: ZoneId,
): Map<LocalDate, Double> {
    // Map (day -> (hour -> list of bpm readings))
    val byDayHour = HashMap<LocalDate, HashMap<Int, MutableList<Double>>>()

    if (hourly != null) {
        for (bin in hourly.bins) {
            if (bin.hour !in 7..22) continue
            val med = bin.median?.takeIf { it.isFinite() && it in 35.0..220.0 } ?: continue
            val day = parseStoredLocalDay(bin.ymd) ?: continue
            byDayHour.getOrPut(day) { HashMap() }
                .getOrPut(bin.hour) { ArrayList() }
                .add(med)
        }
    }

    // Supplement any missing day-hours from raw tag 128 (green_ibi_quality_event) and tag 96 (ibi_event).
    if (events.isNotEmpty()) {
        for (ev in events) {
            if (ev.tag != HEART_TAG_GREEN_IBI_QUALITY && ev.tag != TAG_IBI_EVENT) continue
            val json = ev.json ?: continue
            val unixSec = ringClock?.let {
                runCatching { it.unixSeconds(ev.ds, ev.cu) }.getOrNull()
            }?.takeIf { it.isFinite() && it >= 1.0 && it <= MAX_VALID_EPOCH_SEC.toDouble() }?.toLong()
                ?: ev.cu.takeIf(::isValidEpochSec)
                ?: continue
            val zdt = safeInstantOfEpochSecond(unixSec).atZone(zone)
            if (zdt.hour !in 7..22) continue
            val day = zdt.toLocalDate()
            val hourMap = byDayHour.getOrPut(day) { HashMap() }
            if (hourMap.containsKey(zdt.hour) && hourly != null) continue // keep hourlyHrRaw when already populated

            val bpms = ArrayList<Double>()
            val hrArr = json["hr_bpm"] as? JsonArray
            val qualArr = json["quality"] as? JsonArray
            if (hrArr != null && hrArr.isNotEmpty()) {
                val alignedQual = qualArr != null && qualArr.size == hrArr.size
                hrArr.forEachIndexed { i, el ->
                    val qOk = !alignedQual || ((qualArr!![i] as? JsonPrimitive)?.intOrNull == 1)
                    val v = (el as? JsonPrimitive)?.doubleOrNull
                    if (qOk && v != null && v.isFinite() && v in 35.0..220.0) bpms.add(v)
                }
            } else {
                val ibiArr = json["ibi_ms"] as? JsonArray
                if (ibiArr != null) {
                    for (el in ibiArr) {
                        val ibi = (el as? JsonPrimitive)?.doubleOrNull ?: continue
                        if (ibi.isFinite() && ibi in 275.0..1700.0) {
                            bpms.add(60_000.0 / ibi)
                        }
                    }
                }
            }
            if (bpms.isNotEmpty()) {
                val med = exactMedian(bpms) ?: continue
                hourMap.getOrPut(zdt.hour) { ArrayList() }.add(med)
            }
        }
    }

    val result = HashMap<LocalDate, Double>()
    for ((day, hourMap) in byDayHour) {
        val hourMedians = hourMap.values.mapNotNull { exactMedian(it) }
        if (hourMedians.size >= AEROBIC_MIN_WAKING_HOURS) {
            result[day] = hourMedians.average()
        }
    }
    return result
}

private fun resolveCausalRhr(
    day: LocalDate,
    rhrByDay: TreeMap<LocalDate, Double>,
    globalFallback: Double?,
): Double? {
    rhrByDay[day]?.let { return it }
    val prior14 = rhrByDay.subMap(day.minusDays(14), true, day, false).values.toList()
    if (prior14.isNotEmpty()) return exactMedian(prior14)
    return globalFallback
}

private fun extractWakingActiveMetByDay(summary: Summary): Map<LocalDate, Double> {
    val out = HashMap<LocalDate, Double>()
    for ((rawDay, profile) in summary.activityProfile) {
        val day = parseStoredLocalDay(rawDay) ?: continue
        if (profile.size < 24) continue
        val startIdx = ((7.0 / 24.0) * profile.size).toInt().coerceIn(0, profile.lastIndex)
        val endIdx = ((22.0 / 24.0) * profile.size).toInt().coerceIn(startIdx, profile.lastIndex)
        val vals = (startIdx..endIdx).map { profile[it] }.filter { it.isFinite() && it in 0.0..50.0 }
        if (vals.isNotEmpty()) {
            out[day] = vals.average()
        }
    }
    return out
}

internal fun simpleOlsSlope(xs: List<Double>, ys: List<Double>): Double? {
    if (xs.size != ys.size || xs.size < 2) return null
    val mx = xs.average()
    val my = ys.average()
    var sxx = 0.0
    var sxy = 0.0
    for (i in xs.indices) {
        val dx = xs[i] - mx
        val dy = ys[i] - my
        sxx += dx * dx
        sxy += dx * dy
    }
    if (abs(sxx) <= 1e-12) return null
    val slope = sxy / sxx
    return if (slope.isFinite()) slope else null
}
