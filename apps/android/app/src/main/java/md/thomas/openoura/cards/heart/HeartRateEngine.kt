package md.thomas.openoura.cards.heart

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import md.thomas.openoura.aggregations.HourlyHrPayload
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Summary
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Pure JVM engines for the Heart domain's Rate section:
// 1. Live Heart Rate & Beats Today
// 2. Hourly Heart Rate (inherited via buildHourlyHrShowcase + HourlyHrRangeChart)
// 3. Daytime HR Distribution Histogram
// 4. Heart Rate Zones (Tanaka 2001 HRmax / Karvonen 1957 HRR)

internal const val HEART_TAG_GREEN_IBI_QUALITY = 0x80 // 128
internal const val HEART_MIN_BPM = 30.0
internal const val HEART_MAX_BPM = 240.0
internal const val HEART_DEFAULT_AGE_YEARS = 30.0

/** Timestamped or sequential valid heart rate reading in bpm. */
data class TimedHrSample(
    val unixSec: Long?,
    val bpm: Double,
)

/**
 * Extracts quality-gated heart rate samples in chronological order.
 *
 * Prefers tag 128 (`green_ibi_quality_event`) when present in [events], keeping only beats where
 * `quality == 1` (or all beats if the quality array is absent). Falls back to
 * [telemetry] `hrBpmSamples` and finally [hourly] bin medians when raw events are absent.
 */
fun extractQualityHrSamples(
    events: List<EventStore.Ev>,
    ringClock: EventStore.RingClock?,
    telemetry: RawRingTelemetry,
    hourly: HourlyHrPayload? = null,
): List<TimedHrSample> {
    val fromEvents = ArrayList<TimedHrSample>()
    val greenEvents = events.filter { it.tag == HEART_TAG_GREEN_IBI_QUALITY }
    if (greenEvents.isNotEmpty()) {
        data class IndexedSample(val unixSec: Long, val ds: Long, val seq: Int, val bpm: Double)

        val collected = ArrayList<IndexedSample>()
        greenEvents.forEachIndexed { idx, ev ->
            val json = ev.json ?: return@forEachIndexed
            val bpms = jsonArrayDoubles(json["hr_bpm"] as? JsonArray)
            if (bpms.isEmpty()) return@forEachIndexed
            val quals = jsonArrayInts(json["quality"] as? JsonArray)
            val resolved = ringClock?.let {
                runCatching { it.unixSeconds(ev.ds, ev.cu) }.getOrNull()
            }
            val unixSec = if (resolved != null && resolved.isFinite() && resolved > 0.0 &&
                resolved <= md.thomas.openoura.cards.core.MAX_VALID_EPOCH_SEC.toDouble()
            ) {
                resolved.toLong()
            } else if (isValidEpochSec(ev.cu)) {
                ev.cu
            } else {
                0L
            }
            val hasAlignedQuality = quals.size == bpms.size
            bpms.forEachIndexed { i, bpm ->
                val qualityOk = !hasAlignedQuality || quals[i] == 1
                if (qualityOk && bpm.isFinite() && bpm in HEART_MIN_BPM..HEART_MAX_BPM) {
                    collected.add(IndexedSample(unixSec, ev.ds, idx * 64 + i, bpm))
                }
            }
        }
        collected.sortWith(compareBy<IndexedSample> { it.unixSec }.thenBy { it.ds }.thenBy { it.seq })
        for (s in collected) {
            fromEvents.add(TimedHrSample(unixSec = s.unixSec.takeIf(::isValidEpochSec), bpm = s.bpm))
        }
    }
    if (fromEvents.isNotEmpty()) return fromEvents

    val fromTelemetry = telemetry.hrBpmSamples
        .filter { it.isFinite() && it in HEART_MIN_BPM..HEART_MAX_BPM }
        .map { TimedHrSample(unixSec = null, bpm = it) }
    if (fromTelemetry.isNotEmpty()) return fromTelemetry

    if (hourly != null) {
        return hourly.bins
            .sortedWith(compareBy({ it.unix }, { it.ymd }, { it.hour }, { it.minute }))
            .mapNotNull { b ->
                val bpm = b.median?.takeIf { it.isFinite() && it in HEART_MIN_BPM..HEART_MAX_BPM }
                    ?: return@mapNotNull null
                TimedHrSample(unixSec = b.unix.takeIf(::isValidEpochSec), bpm = bpm)
            }
    }
    return emptyList()
}

internal fun jsonArrayDoubles(arr: JsonArray?): List<Double> {
    if (arr == null || arr.isEmpty()) return emptyList()
    val out = ArrayList<Double>(arr.size)
    for (el in arr) {
        val v = (el as? JsonPrimitive)?.doubleOrNull
        if (v != null && v.isFinite()) out.add(v)
    }
    return out
}

internal fun jsonArrayInts(arr: JsonArray?): List<Int> {
    if (arr == null || arr.isEmpty()) return emptyList()
    val out = ArrayList<Int>(arr.size)
    for (el in arr) {
        val p = el as? JsonPrimitive ?: continue
        val v = p.intOrNull ?: p.doubleOrNull?.takeIf { it.isFinite() }?.toInt()
        if (v != null) out.add(v)
    }
    return out
}

// ── 1. Live Heart Rate & Beats Today ─────────────────────────────────────────────────────────

data class LiveHeartRateSummary(
    val state: CardState,
    val latestBpm: Double?,
    val latestUnixSec: Long?,
    val ageMinutes: Long?,
    val beatsToday: Int,
    val recentTrace: List<Double>,
    val recentMinBpm: Double?,
    val recentMedianBpm: Double?,
    val recentMaxBpm: Double?,
    val readingCount: Int,
    val rangeBand: String?, // "low resting" | "typical resting" | "elevated pulse" | null
)

private const val LIVE_TRACE_MAX_POINTS = 32

/**
 * Computes the current pulse snapshot, beat count for today, reading freshness, and a recent
 * beat-rate strip from live pulse metadata and raw HR telemetry.
 */
fun computeLiveHeartRate(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): LiveHeartRateSummary = computeLiveHeartRate(
    livePulse = ctx.livePulse,
    summary = ctx.summary,
    hourly = decodeHourlyHr(ctx.hourlyHrRaw),
    telemetry = ctx.telemetry,
    events = ctx.events,
    ringClock = ctx.ringClock,
    nowUnix = ctx.nowUnix,
    zone = zone,
)

fun computeLiveHeartRate(
    livePulse: Core.LivePulse,
    summary: Summary,
    hourly: HourlyHrPayload?,
    telemetry: RawRingTelemetry,
    events: List<EventStore.Ev>,
    ringClock: EventStore.RingClock?,
    nowUnix: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): LiveHeartRateSummary {
    val samples = extractQualityHrSamples(events, ringClock, telemetry, hourly)
    val todayYmd = safeInstantOfEpochSecond(nowUnix).atZone(zone).toLocalDate().toString()

    // Prefer livePulse.latestBpm, then hourly.latest, then summary.vitals.hr, then newest raw sample.
    val latestBpmCandidates = listOf(
        livePulse.latestBpm to livePulse.latestHrUnix,
        hourly?.latest?.bpm to hourly?.latest?.unix,
        summary.vitals.hr?.latest to summary.vitals.hr?.atUnix,
        samples.lastOrNull()?.bpm to samples.lastOrNull()?.unixSec,
    )
    val chosen = latestBpmCandidates.firstOrNull { (bpm, _) ->
        bpm != null && bpm.isFinite() && bpm in HEART_MIN_BPM..HEART_MAX_BPM
    }
    val latestBpm = chosen?.first
    val latestUnix = chosen?.second?.takeIf { it > 0L }
        ?: samples.lastOrNull()?.unixSec?.takeIf { it > 0L }

    val ageMinutes = if (latestUnix != null && nowUnix >= latestUnix) {
        (nowUnix - latestUnix) / 60L
    } else {
        null
    }

    val hourlyBeatsToday = hourly?.bins
        ?.filter { it.ymd == todayYmd }
        ?.sumOf { max(0, if (it.beats > 0) it.beats else it.count) }
        ?: 0

    val eventBeatsToday = samples.count { s ->
        val ts = s.unixSec?.takeIf(::isValidEpochSec) ?: return@count false
        safeInstantOfEpochSecond(ts).atZone(zone).toLocalDate().toString() == todayYmd
    }

    val beatsToday = when {
        livePulse.beatsToday > 0 -> livePulse.beatsToday
        hourlyBeatsToday > 0 -> hourlyBeatsToday
        eventBeatsToday > 0 -> eventBeatsToday
        samples.isNotEmpty() && samples.all { it.unixSec == null } -> samples.size
        else -> 0
    }

    val trace = if (samples.isNotEmpty()) {
        samples.takeLast(LIVE_TRACE_MAX_POINTS).map { it.bpm }
    } else if (latestBpm != null) {
        listOf(latestBpm)
    } else {
        emptyList()
    }

    val readingCount = max(samples.size, if (latestBpm != null) 1 else 0)
    val state = CardState.gate("heart rate readings", have = readingCount, need = 1)

    val sortedTrace = trace.sorted()
    val rangeBand = latestBpm?.let {
        when {
            it < 60.0 -> "low resting"
            it <= 100.0 -> "typical resting"
            else -> "elevated pulse"
        }
    }

    return LiveHeartRateSummary(
        state = state,
        latestBpm = latestBpm,
        latestUnixSec = latestUnix,
        ageMinutes = ageMinutes,
        beatsToday = beatsToday,
        recentTrace = trace,
        recentMinBpm = sortedTrace.firstOrNull(),
        recentMedianBpm = heartQuantile(sortedTrace, 0.50),
        recentMaxBpm = sortedTrace.lastOrNull(),
        readingCount = readingCount,
        rangeBand = rangeBand,
    )
}

// ── 3. Daytime HR Distribution Histogram ─────────────────────────────────────────────────────

data class HrHistogramBin(
    val startBpm: Int,
    val endBpm: Int,
    val count: Int,
    val sharePct: Double,
)

data class HrDistributionSummary(
    val state: CardState,
    val sampleCount: Int,
    val bins: List<HrHistogramBin>,
    val minBpm: Double?,
    val p10Bpm: Double?,
    val p25Bpm: Double?,
    val medianBpm: Double?,
    val p75Bpm: Double?,
    val p90Bpm: Double?,
    val maxBpm: Double?,
    val meanBpm: Double?,
    val iqrBpm: Double?,
    val modeBin: HrHistogramBin?,
)

internal const val HR_DIST_MIN_SAMPLES = 20
internal const val HR_DIST_BIN_WIDTH_BPM = 5

/**
 * Computes an empirical 5 bpm heart rate distribution histogram and percentile summary.
 * Works immediately on Day 1 from tag 128 HR samples or `telemetry.hrBpmSamples`.
 */
fun computeHrDistribution(ctx: CardContext): HrDistributionSummary {
    val hourly = decodeHourlyHr(ctx.hourlyHrRaw)
    val samples = extractQualityHrSamples(ctx.events, ctx.ringClock, ctx.telemetry, hourly)
    return computeHrDistributionFromValues(samples.map { it.bpm })
}

fun computeHrDistributionFromValues(rawBpm: List<Double>): HrDistributionSummary {
    val valid = rawBpm.filter { it.isFinite() && it in HEART_MIN_BPM..HEART_MAX_BPM }.sorted()
    val n = valid.size
    val state = CardState.gate("heart rate samples", have = n, need = HR_DIST_MIN_SAMPLES)
    if (n < HR_DIST_MIN_SAMPLES) {
        return HrDistributionSummary(
            state = state,
            sampleCount = n,
            bins = emptyList(),
            minBpm = valid.firstOrNull(),
            p10Bpm = null,
            p25Bpm = null,
            medianBpm = heartQuantile(valid, 0.50),
            p75Bpm = null,
            p90Bpm = null,
            maxBpm = valid.lastOrNull(),
            meanBpm = if (n > 0) valid.sum() / n else null,
            iqrBpm = null,
            modeBin = null,
        )
    }

    val minVal = valid.first()
    val maxVal = valid.last()
    val startEdge = (floor(minVal / HR_DIST_BIN_WIDTH_BPM).toInt() * HR_DIST_BIN_WIDTH_BPM)
        .coerceAtLeast(HEART_MIN_BPM.toInt())
    val endEdge = max(
        startEdge + HR_DIST_BIN_WIDTH_BPM,
        ceil((maxVal + 1e-6) / HR_DIST_BIN_WIDTH_BPM).toInt() * HR_DIST_BIN_WIDTH_BPM,
    )
    val binCount = max(1, (endEdge - startEdge) / HR_DIST_BIN_WIDTH_BPM)
    val counts = IntArray(binCount)
    for (v in valid) {
        val idx = (((v - startEdge) / HR_DIST_BIN_WIDTH_BPM).toInt()).coerceIn(0, binCount - 1)
        counts[idx]++
    }

    val bins = (0 until binCount).map { i ->
        val lo = startEdge + i * HR_DIST_BIN_WIDTH_BPM
        val c = counts[i]
        HrHistogramBin(
            startBpm = lo,
            endBpm = lo + HR_DIST_BIN_WIDTH_BPM,
            count = c,
            sharePct = 100.0 * c / n.toDouble(),
        )
    }
    val modeBin = bins.maxByOrNull { it.count }
    val p25 = heartQuantile(valid, 0.25)
    val p75 = heartQuantile(valid, 0.75)

    return HrDistributionSummary(
        state = state,
        sampleCount = n,
        bins = bins,
        minBpm = minVal,
        p10Bpm = heartQuantile(valid, 0.10),
        p25Bpm = p25,
        medianBpm = heartQuantile(valid, 0.50),
        p75Bpm = p75,
        p90Bpm = heartQuantile(valid, 0.90),
        maxBpm = maxVal,
        meanBpm = valid.sum() / n.toDouble(),
        iqrBpm = if (p25 != null && p75 != null) max(0.0, p75 - p25) else null,
        modeBin = modeBin,
    )
}

// ── 4. Heart Rate Zones (Tanaka 2001 HRmax / Karvonen 1957 HRR) ──────────────────────────────

enum class HrZoneMethod(val label: String) {
    KARVONEN_HRR("Karvonen HRR"),
    PERCENT_HR_MAX("% HRmax"),
}

data class HrZoneSlice(
    val zoneIndex: Int, // 0 = Rest (<50%), 1..5 = Z1..Z5
    val code: String,   // "Rest", "Z1", "Z2", "Z3", "Z4", "Z5"
    val label: String,
    val minBpm: Double?,
    val maxBpm: Double?,
    val count: Int,
    val sharePct: Double,
)

data class HrZonesSummary(
    val state: CardState,
    val sampleCount: Int,
    val ageYears: Double,
    val usedDefaultAge: Boolean,
    val estimatedHrMax: Double,
    val restingHrUsed: Double?,
    val method: HrZoneMethod,
    val zones: List<HrZoneSlice>,
    val activeZoneSharePct: Double, // Z1..Z5 combined (>= 50% HRmax or HRR)
    val aerobicPlusSharePct: Double, // Z2..Z5 combined (>= 60%)
    val peakBpm: Double?,
)

internal const val HR_ZONES_MIN_SAMPLES = 20

/**
 * Estimates maximum heart rate via Tanaka et al. (2001): `HRmax = 208 - 0.7 * age`.
 */
fun tanakaHrMax(ageYears: Double): Double = 208.0 - 0.7 * ageYears

/**
 * Classifies heart rate readings into Rest (<50%) plus 5 physiological heart rate training zones
 * (50-60%, 60-70%, 70-80%, 80-90%, >=90%) using Karvonen Heart Rate Reserve (1957) when a valid
 * resting heart rate is known, or % of Tanaka (2001) HRmax on Day 1 before nocturnal RHR arrives.
 */
fun computeHrZones(ctx: CardContext): HrZonesSummary {
    val hourly = decodeHourlyHr(ctx.hourlyHrRaw)
    val samples = extractQualityHrSamples(ctx.events, ctx.ringClock, ctx.telemetry, hourly)
    return computeHrZones(
        hrBpmSamples = samples.map { it.bpm },
        summary = ctx.summary,
    )
}

fun computeHrZones(
    hrBpmSamples: List<Double>,
    summary: Summary,
): HrZonesSummary {
    val rawAge = summary.profile?.age?.takeIf { it.isFinite() && it in 13.0..110.0 }
    val age = rawAge ?: HEART_DEFAULT_AGE_YEARS
    val usedDefaultAge = rawAge == null
    val hrMax = tanakaHrMax(age)

    val rhr = resolveRestingHrForZones(summary)
        ?.takeIf { it in 30.0..110.0 && (hrMax - it) >= 30.0 }
    val method = if (rhr != null) HrZoneMethod.KARVONEN_HRR else HrZoneMethod.PERCENT_HR_MAX

    fun thresholdBpm(pct: Double): Double = if (rhr != null) {
        rhr + (hrMax - rhr) * pct
    } else {
        hrMax * pct
    }

    val t50 = thresholdBpm(0.50)
    val t60 = thresholdBpm(0.60)
    val t70 = thresholdBpm(0.70)
    val t80 = thresholdBpm(0.80)
    val t90 = thresholdBpm(0.90)

    val valid = hrBpmSamples.filter { it.isFinite() && it in HEART_MIN_BPM..HEART_MAX_BPM }
    val n = valid.size
    val state = CardState.gate("heart rate samples", have = n, need = HR_ZONES_MIN_SAMPLES)

    val counts = IntArray(6)
    for (bpm in valid) {
        val idx = when {
            bpm < t50 -> 0
            bpm < t60 -> 1
            bpm < t70 -> 2
            bpm < t80 -> 3
            bpm < t90 -> 4
            else -> 5
        }
        counts[idx]++
    }

    val denom = max(n, 1).toDouble()
    val meta = listOf(
        Triple(0, "Rest", "Below Z1"),
        Triple(1, "Z1", "Recovery"),
        Triple(2, "Z2", "Aerobic"),
        Triple(3, "Z3", "Tempo"),
        Triple(4, "Z4", "Threshold"),
        Triple(5, "Z5", "Maximum"),
    )
    val bounds = listOf<Pair<Double?, Double?>>(
        null to t50,
        t50 to t60,
        t60 to t70,
        t70 to t80,
        t80 to t90,
        t90 to hrMax,
    )

    val slices = meta.mapIndexed { idx, (zIdx, code, label) ->
        val (lo, hi) = bounds[idx]
        val c = counts[idx]
        HrZoneSlice(
            zoneIndex = zIdx,
            code = code,
            label = label,
            minBpm = lo,
            maxBpm = hi,
            count = c,
            sharePct = if (n > 0) 100.0 * c / denom else 0.0,
        )
    }

    val activePct = if (n > 0) 100.0 * (n - counts[0]) / denom else 0.0
    val aerobicPlusPct = if (n > 0) 100.0 * (counts[2] + counts[3] + counts[4] + counts[5]) / denom else 0.0

    return HrZonesSummary(
        state = state,
        sampleCount = n,
        ageYears = age,
        usedDefaultAge = usedDefaultAge,
        estimatedHrMax = hrMax,
        restingHrUsed = rhr,
        method = method,
        zones = slices,
        activeZoneSharePct = activePct,
        aerobicPlusSharePct = aerobicPlusPct,
        peakBpm = valid.maxOrNull(),
    )
}

private fun resolveRestingHrForZones(summary: Summary): Double? {
    summary.vitals.rhr.baseline?.takeIf { it.isFinite() && it in 30.0..110.0 }?.let { return it }
    summary.vitals.rhr.latest?.takeIf { it.isFinite() && it in 30.0..110.0 }?.let { return it }
    val nightlyRhrs = summary.nightlySeries { it.rhr }
        .map { it.value }
        .filter { it.isFinite() && it in 30.0..110.0 }
        .sorted()
    return heartQuantile(nightlyRhrs, 0.50)
}

// ── Shared Statistical Helpers (internal to cards.heart) ─────────────────────────────────────

/** Type-7 linear-interpolated quantile over a pre-sorted list (`q` in `0.0..1.0`). */
internal fun heartQuantile(sorted: List<Double>, q: Double): Double? {
    if (sorted.isEmpty()) return null
    if (sorted.size == 1) return sorted[0]
    val p = q.coerceIn(0.0, 1.0)
    val pos = p * (sorted.size - 1)
    val lo = floor(pos).toInt().coerceIn(0, sorted.lastIndex)
    val hi = ceil(pos).toInt().coerceIn(0, sorted.lastIndex)
    if (lo == hi) return sorted[lo]
    val w = pos - lo
    return sorted[lo] * (1.0 - w) + sorted[hi] * w
}

internal fun heartMean(values: List<Double>): Double? =
    if (values.isEmpty()) null else values.sum() / values.size.toDouble()

internal fun formatBpmRange(lo: Double?, hi: Double?): String {
    val cleanLo = lo?.takeIf { it.isFinite() }
    val cleanHi = hi?.takeIf { it.isFinite() }
    return when {
        cleanLo == null && cleanHi != null -> "<${cleanHi.roundToInt()} bpm"
        cleanLo != null && cleanHi != null -> "${cleanLo.roundToInt()}-${cleanHi.roundToInt()} bpm"
        cleanLo != null -> "${cleanLo.roundToInt()}+ bpm"
        else -> "-"
    }
}
