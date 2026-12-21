package md.thomas.openoura.aggregations

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

// ── Research-Grade Biomedical, Cardiology, Sports Science & Circadian Analytics Lab ──
// Pure JVM/Kotlin statistical engines backed by raw ring events (oura.db) and the shared
// Summary model. Contains ZERO Android UI or android.database.sqlite imports so JVM unit
// tests run directly with zero Android stubs.

// ═══════════════════════════════════════════════════════════════════════════════════════
// Raw Ring Telemetry Models & Event Extractor
// ═══════════════════════════════════════════════════════════════════════════════════════

data class BatterySample(
    val unixSec: Long,
    val pct: Int,
    val voltageMv: Int? = null,
)

data class MotionSample(
    val unixSec: Long,
    val avgX: Double? = null,
    val avgY: Double? = null,
    val avgZ: Double? = null,
    val lowIntensity: Double? = null,
    val motionSeconds: Double? = null,
)

data class RawRingTelemetry(
    val ibiMs: List<Double> = emptyList(),
    val tempsC: List<Pair<Long, Double>> = emptyList(),
    val batterySamples: List<BatterySample> = emptyList(),
    val motionSamples: List<MotionSample> = emptyList(),
    val hrBpmSamples: List<Double> = emptyList(),
) {
    companion object {
        val EMPTY = RawRingTelemetry()
    }
}

private const val TAG_TEMP_EVENT = 0x46         // 70 — continuous thermistor telemetry
private const val TAG_MOTION_EVENT = 0x47       // 71 — motion telemetry
private const val TAG_IBI_EVENT = 0x60          // 96 — legacy/IR IBI packet
private const val TAG_DEBUG_DATA = 0x61         // 97 — battery % + voltage mV telemetry
private const val TAG_SLEEP_TEMP_EVENT = 0x75   // 117 — calibrated nocturnal skin temp
private const val TAG_SLEEP_TEMP_EVENT_LEGACY = 0x69 // 105 — legacy/sleep skin temp
private const val TAG_GREEN_IBI_QUALITY = 0x80  // 128 — Ring 4/5 green PPG IBI + HR + quality

private fun extractDoubles(json: JsonObject, vararg keys: String): List<Double> {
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

private fun extractInt(json: JsonObject, key: String): Int? =
    (json[key] as? JsonPrimitive)?.intOrNull
        ?: (json[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.toInt()

/**
 * Pure Kotlin extractor mapping decoded [EventStore.Ev] rows into chronologically ordered
 * [RawRingTelemetry]. Uses [EventStore.RingClock] so per-boot decisecond timestamps map
 * onto wall-clock unix seconds rather than sync batch time.
 */
fun extractRawTelemetry(events: List<EventStore.Ev>): RawRingTelemetry {
    if (events.isEmpty()) return RawRingTelemetry.EMPTY
    val clock = EventStore.RingClock(events)

    data class TimedIbiPacket(val unixSec: Long, val ds: Long, val seq: Int, val ibis: List<Double>)

    val ibiPackets = ArrayList<TimedIbiPacket>()
    val temps = ArrayList<Pair<Long, Double>>()
    val battery = ArrayList<BatterySample>()
    val motion = ArrayList<MotionSample>()
    val hrBpm = ArrayList<Double>()

    events.forEachIndexed { idx, ev ->
        val json = ev.json ?: return@forEachIndexed
        val resolved = clock.unixSeconds(ev.ds, ev.cu)
        val unixSec = if (resolved.isFinite()) resolved.roundToLong() else ev.cu

        when (ev.tag) {
            TAG_GREEN_IBI_QUALITY, TAG_IBI_EVENT -> {
                val ibis = extractDoubles(json, "ibi_ms", "ibi", "ibis")
                if (ibis.isNotEmpty()) {
                    ibiPackets.add(TimedIbiPacket(unixSec, ev.ds, idx, ibis))
                }
                val hrs = extractDoubles(json, "hr_bpm", "bpm", "hr")
                for (h in hrs) {
                    if (h in 25.0..240.0) hrBpm.add(h)
                }
            }

            TAG_SLEEP_TEMP_EVENT, TAG_SLEEP_TEMP_EVENT_LEGACY -> {
                val readings = extractDoubles(json, "temps_c", "temp_c", "temp", "temperature")
                readings.forEachIndexed { i, c ->
                    if (c in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C) {
                        temps.add((unixSec + i.toLong()) to c)
                    }
                }
            }

            TAG_TEMP_EVENT -> {
                // Tag 0x46 carries multiple thermistor channels (skin-side + outer-shell).
                // Picking the warmest valid thermistor per packet tracks the finger-facing NTC
                // without sawtoothing between inner and ambient sensors on the same timestamp.
                val readings = extractDoubles(json, "temps_c", "temp_c", "temp", "temperature")
                    .filter { it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }
                readings.maxOrNull()?.let { skinC ->
                    temps.add(unixSec to skinC)
                }
            }

            TAG_DEBUG_DATA -> {
                val pct = extractInt(json, "battery_pct")
                if (pct != null && pct in 0..100) {
                    val mv = extractInt(json, "voltage_mv")?.takeIf { it > 0 }
                    battery.add(BatterySample(unixSec = unixSec, pct = pct, voltageMv = mv))
                }
            }

            TAG_MOTION_EVENT -> {
                val ax = ev.num("avg_x")?.takeIf { it.isFinite() }
                val ay = ev.num("avg_y")?.takeIf { it.isFinite() }
                val az = ev.num("avg_z")?.takeIf { it.isFinite() }
                val lowInt = ev.num("low_intensity")?.takeIf { it.isFinite() }
                val motSec = ev.num("motion_seconds")?.takeIf { it.isFinite() }
                if (ax != null || ay != null || az != null || lowInt != null || motSec != null) {
                    motion.add(MotionSample(unixSec, ax, ay, az, lowInt, motSec))
                }
            }

            else -> {
                // Fallback for firmware revisions that emit battery_pct on alternate tags.
                val pct = extractInt(json, "battery_pct")
                if (pct != null && pct in 0..100) {
                    val mv = extractInt(json, "voltage_mv")?.takeIf { it > 0 }
                    battery.add(BatterySample(unixSec = unixSec, pct = pct, voltageMv = mv))
                }
            }
        }
    }

    ibiPackets.sortWith(compareBy<TimedIbiPacket> { it.unixSec }.thenBy { it.ds }.thenBy { it.seq })
    val flatIbis = ArrayList<Double>()
    for (p in ibiPackets) flatIbis.addAll(p.ibis)

    temps.sortBy { it.first }
    battery.sortBy { it.unixSec }
    motion.sortBy { it.unixSec }

    val dedupBattery = ArrayList<BatterySample>(battery.size)
    for (s in battery) {
        val prev = dedupBattery.lastOrNull()
        if (prev == null || prev.unixSec != s.unixSec || prev.pct != s.pct || prev.voltageMv != s.voltageMv) {
            dedupBattery.add(s)
        }
    }

    return RawRingTelemetry(
        ibiMs = flatIbis,
        tempsC = temps,
        batterySamples = dedupBattery,
        motionSamples = motion,
        hrBpmSamples = hrBpm,
    )
}

/**
 * Android runtime bridge reading raw Ring 3/4/5 events from `oura.db` via [EventStore].
 * Fails closed to [RawRingTelemetry.EMPTY] if the database is absent or unreadable.
 */
fun loadRawSamplesFromDb(dbPath: String): RawRingTelemetry = try {
    extractRawTelemetry(EventStore.decodedEvents(dbPath))
} catch (_: Throwable) {
    RawRingTelemetry.EMPTY
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 1. Cardiology Beat-to-Beat HRV & Poincaré Suite (Task Force 1996 + Baevsky)
// ═══════════════════════════════════════════════════════════════════════════════════════

private const val MIN_PHYSIO_IBI_MS = 300.0
private const val MAX_PHYSIO_IBI_MS = 2000.0
private const val MAX_ECTOPIC_REL_JUMP = 0.30
private const val BAEVSKY_BIN_MS = 50.0
private const val MAX_POINCARE_POINTS = 300
private val SQRT_2 = sqrt(2.0)

data class CardiologyHrvSummary(
    val beatCount: Int,
    val validPairCount: Int,
    val rejectedArtifacts: Int,
    val meanIbiMs: Double?,
    val meanBpm: Double?,
    val rmssdMs: Double?,
    val sdnnMs: Double?,
    val pnn50Pct: Double?,
    val sd1Ms: Double?,
    val sd2Ms: Double?,
    val sd2OverSd1: Double?,
    val baevskyStressIndex: Double?,
    val stressZone: String?, // "low strain" | "normal" | "elevated" | "high stress" | null
    val poincarePairs: List<Pair<Float, Float>>,
)

fun computeCardiologyHrv(ibiMs: List<Double>): CardiologyHrvSummary {
    val validBeats = ArrayList<Double>(ibiMs.size)
    var outOfBoundsCount = 0
    for (v in ibiMs) {
        if (v.isFinite() && v in MIN_PHYSIO_IBI_MS..MAX_PHYSIO_IBI_MS) {
            validBeats.add(v)
        } else {
            outOfBoundsCount++
        }
    }

    val diffs = ArrayList<Double>()
    val allPairs = ArrayList<Pair<Float, Float>>()
    var ectopicRejected = 0

    // Evaluate successive pairs strictly on adjacent raw samples so dropped out-of-range
    // artifacts never bridge non-adjacent beats, and reject > 30% relative ectopic jumps.
    for (i in 1 until ibiMs.size) {
        val prev = ibiMs[i - 1]
        val curr = ibiMs[i]
        if (!prev.isFinite() || !curr.isFinite()) continue
        if (prev !in MIN_PHYSIO_IBI_MS..MAX_PHYSIO_IBI_MS || curr !in MIN_PHYSIO_IBI_MS..MAX_PHYSIO_IBI_MS) {
            continue
        }
        val relJump = abs(curr - prev) / prev
        if (relJump > MAX_ECTOPIC_REL_JUMP) {
            ectopicRejected++
            continue
        }
        diffs.add(curr - prev)
        allPairs.add(prev.toFloat() to curr.toFloat())
    }

    val beatCount = validBeats.size
    val validPairCount = diffs.size
    val meanIbi = if (beatCount > 0) validBeats.sum() / beatCount else null
    val meanBpm = meanIbi?.takeIf { it > 0.0 }?.let { 60_000.0 / it }

    val rmssd = if (validPairCount >= 1) {
        var sumSq = 0.0
        for (d in diffs) sumSq += d * d
        sqrt(sumSq / validPairCount)
    } else {
        null
    }

    val sdnn = if (beatCount >= 2 && meanIbi != null) {
        var sumSq = 0.0
        for (b in validBeats) {
            val delta = b - meanIbi
            sumSq += delta * delta
        }
        sqrt(sumSq / (beatCount - 1))
    } else {
        null
    }

    val pnn50 = if (validPairCount >= 1) {
        val countGt50 = diffs.count { abs(it) > 50.0 }
        100.0 * countGt50 / validPairCount
    } else {
        null
    }

    val sd1 = rmssd?.let { it / SQRT_2 }
    val sd2 = if (sdnn != null && rmssd != null) {
        sqrt(max(0.0, 2.0 * sdnn * sdnn - 0.5 * rmssd * rmssd))
    } else {
        null
    }
    val sd2OverSd1 = if (sd1 != null && sd1 > 1e-9 && sd2 != null) sd2 / sd1 else null

    val si = computeBaevskyStressIndex(validBeats, meanIbi)
    val stressZone = si?.let {
        when {
            it < 50.0 -> "low strain"
            it <= 150.0 -> "normal"
            it <= 300.0 -> "elevated"
            else -> "high stress"
        }
    }

    val poincareDownsampled = downsampleUniform(allPairs, MAX_POINCARE_POINTS)

    return CardiologyHrvSummary(
        beatCount = beatCount,
        validPairCount = validPairCount,
        rejectedArtifacts = outOfBoundsCount + ectopicRejected,
        meanIbiMs = meanIbi,
        meanBpm = meanBpm,
        rmssdMs = rmssd,
        sdnnMs = sdnn,
        pnn50Pct = pnn50,
        sd1Ms = sd1,
        sd2Ms = sd2,
        sd2OverSd1 = sd2OverSd1,
        baevskyStressIndex = si,
        stressZone = stressZone,
        poincarePairs = poincareDownsampled,
    )
}

/**
 * Baevsky Stress Index: `SI = AMo% / (2 * Mo_sec * MxDMn_sec)` over 50 ms fixed-width bins.
 * Guarded against zero variation (`MxDMn <= 0`) -> returns `null`.
 */
private fun computeBaevskyStressIndex(validBeats: List<Double>, meanIbi: Double?): Double? {
    if (validBeats.size < 2) return null
    val minMs = validBeats.min()
    val maxMs = validBeats.max()
    val mxDMnMs = maxMs - minMs
    if (!mxDMnMs.isFinite() || mxDMnMs <= 1e-9) return null

    val binCounts = HashMap<Int, Int>()
    for (b in validBeats) {
        val bin = floor(b / BAEVSKY_BIN_MS).toInt()
        binCounts[bin] = (binCounts[bin] ?: 0) + 1
    }

    var modeBin = 0
    var modeCount = -1
    var modeDistToMean = Double.POSITIVE_INFINITY
    val refMean = meanIbi ?: ((minMs + maxMs) / 2.0)

    for ((bin, count) in binCounts) {
        val center = bin * BAEVSKY_BIN_MS + BAEVSKY_BIN_MS * 0.5
        val dist = abs(center - refMean)
        if (count > modeCount || (count == modeCount && dist < modeDistToMean)) {
            modeCount = count
            modeBin = bin
            modeDistToMean = dist
        }
    }
    if (modeCount <= 0) return null

    val aMoPct = 100.0 * modeCount / validBeats.size
    val moSec = (modeBin * BAEVSKY_BIN_MS + BAEVSKY_BIN_MS * 0.5) / 1000.0
    val mxDMnSec = mxDMnMs / 1000.0
    val denom = 2.0 * moSec * mxDMnSec
    if (denom <= 1e-12) return null

    val si = aMoPct / denom
    return si.takeIf { it.isFinite() }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 2. Continuous Raw Skin Temperature Trace (°C storage -> °F display via Units.cToF)
// ═══════════════════════════════════════════════════════════════════════════════════════

private const val MIN_PHYSIO_TEMP_C = 20.0
private const val MAX_PHYSIO_TEMP_C = 43.0
private const val MAX_THERMAL_TRACE_POINTS = 120

data class RawThermalSummary(
    val sampleCount: Int,
    val latestF: Double?,
    val medianF: Double?,
    val minF: Double?,
    val maxF: Double?,
    val iqrF: Double?,
    val spanHours: Double?,
    val traceF: List<Pair<Long, Double>>,
)

fun computeRawThermalStats(tempsC: List<Pair<Long, Double>>): RawThermalSummary {
    val validF = tempsC
        .asSequence()
        .filter { (_, c) -> c.isFinite() && c in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }
        .sortedBy { it.first }
        .map { (unixSec, c) -> unixSec to Units.cToF(c) }
        .toList()

    if (validF.isEmpty()) {
        return RawThermalSummary(
            sampleCount = 0,
            latestF = null,
            medianF = null,
            minF = null,
            maxF = null,
            iqrF = null,
            spanHours = null,
            traceF = emptyList(),
        )
    }

    val sortedValues = validF.map { it.second }.sorted()
    val med = quantileR7(sortedValues, 0.50)
    val iqr = if (sortedValues.size >= 2) {
        val p75 = quantileR7(sortedValues, 0.75)
        val p25 = quantileR7(sortedValues, 0.25)
        if (p75 != null && p25 != null) max(0.0, p75 - p25) else null
    } else {
        null
    }
    val spanHours = if (validF.size >= 2) {
        max(0.0, (validF.last().first - validF.first().first) / 3600.0)
    } else {
        null
    }

    return RawThermalSummary(
        sampleCount = validF.size,
        latestF = validF.last().second,
        medianF = med,
        minF = sortedValues.first(),
        maxF = sortedValues.last(),
        iqrF = iqr,
        spanHours = spanHours,
        traceF = downsampleUniform(validF, MAX_THERMAL_TRACE_POINTS),
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 3. Ring Battery Health & Drain Forecast
// ═══════════════════════════════════════════════════════════════════════════════════════

private const val CHARGE_STEP_THRESHOLD_PCT = 2
private const val MIN_DRAIN_SPAN_HOURS = 1.0
private const val MIN_DRAIN_DROP_PCT = 1.0
private const val MAX_BATTERY_TRACE_POINTS = 120

data class BatteryForecastSummary(
    val samplesCount: Int,
    val latestPct: Int?,
    val latestVoltageMv: Int?,
    val pctPerDay: Double?,
    val estimatedDaysLeft: Double?,
    val dischargeSpanHours: Double?,
    val trace: List<BatterySample>,
)

fun computeBatteryForecast(samples: List<BatterySample>): BatteryForecastSummary {
    val valid = samples
        .filter { it.pct in 0..100 }
        .sortedBy { it.unixSec }

    if (valid.isEmpty()) {
        return BatteryForecastSummary(
            samplesCount = 0,
            latestPct = null,
            latestVoltageMv = null,
            pctPerDay = null,
            estimatedDaysLeft = null,
            dischargeSpanHours = null,
            trace = emptyList(),
        )
    }

    // Isolate the latest continuous discharge segment since the last charge increase (> +2%).
    var segStart = 0
    for (i in 1 until valid.size) {
        if (valid[i].pct > valid[i - 1].pct + CHARGE_STEP_THRESHOLD_PCT) {
            segStart = i
        }
    }
    val segment = valid.subList(segStart, valid.size)

    val spanHours = if (segment.size >= 2) {
        max(0.0, (segment.last().unixSec - segment.first().unixSec) / 3600.0)
    } else {
        0.0
    }
    val dropPct = (segment.first().pct - segment.last().pct).toDouble()

    val latestPct = valid.last().pct
    val latestMv = valid.lastOrNull { it.voltageMv != null && it.voltageMv > 0 }?.voltageMv

    val pctPerDay: Double?
    val estimatedDaysLeft: Double?
    if (spanHours >= MIN_DRAIN_SPAN_HOURS && dropPct >= MIN_DRAIN_DROP_PCT) {
        val rate = dropPct / (spanHours / 24.0)
        pctPerDay = rate.takeIf { it.isFinite() && it > 0.0 }
        estimatedDaysLeft = pctPerDay?.let { (latestPct / it).takeIf { d -> d.isFinite() } }
    } else {
        pctPerDay = null
        estimatedDaysLeft = null
    }

    return BatteryForecastSummary(
        samplesCount = valid.size,
        latestPct = latestPct,
        latestVoltageMv = latestMv,
        pctPerDay = pctPerDay,
        estimatedDaysLeft = estimatedDaysLeft,
        dischargeSpanHours = spanHours.takeIf { segment.size >= 2 },
        trace = downsampleUniform(valid, MAX_BATTERY_TRACE_POINTS),
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 4. Sports Science ln(RMSSD) & HRV CV% Readiness Corridor (Plews et al. 2013)
// ═══════════════════════════════════════════════════════════════════════════════════════

private const val LN_RMSSD_MIN_7D_NIGHTS = 4
private const val LN_RMSSD_MIN_PRIOR_28D_NIGHTS = 7
private const val SWC_SD_MULTIPLIER = 0.5

data class LnRmssdDayPoint(
    val date: String,
    val hrvMs: Double,
    val lnRmssd: Double,
    val lnRmssd7d: Double?,
    val hrvCv7d: Double?,
    val swcLow: Double?,
    val swcHigh: Double?,
)

data class LnRmssdCorridorSummary(
    val points: List<LnRmssdDayPoint>,
    val validNights: Int,
    val latestLnRmssd: Double?,
    val latestLnRmssd7d: Double?,
    val latestHrvCv7d: Double?,
    val latestSwcLow: Double?,
    val latestSwcHigh: Double?,
    val state: String?, // "above SWC" | "within SWC" | "below SWC" | null
)

/** Alias preserved for call-site convenience alongside [computeLnRmssdCorridor]. */
fun computeLnRmsddCorridor(summary: Summary): LnRmssdCorridorSummary = computeLnRmssdCorridor(summary)

fun computeLnRmssdCorridor(summary: Summary): LnRmssdCorridorSummary {
    data class RawNightHrv(val dateStr: String, val date: LocalDate, val hrvMs: Double, val lnVal: Double)

    val series = summary.nightlySeries { it.hrvMs }
        .mapNotNull { dv ->
            val d = parseLocalDate(dv.date) ?: return@mapNotNull null
            if (!dv.value.isFinite() || dv.value <= 0.0) return@mapNotNull null
            RawNightHrv(dv.date, d, dv.value, ln(dv.value))
        }
        .sortedBy { it.date }

    if (series.isEmpty()) {
        return LnRmssdCorridorSummary(
            points = emptyList(),
            validNights = 0,
            latestLnRmssd = null,
            latestLnRmssd7d = null,
            latestHrvCv7d = null,
            latestSwcLow = null,
            latestSwcHigh = null,
            state = null,
        )
    }

    val points = ArrayList<LnRmssdDayPoint>(series.size)

    for (i in series.indices) {
        val cur = series[i]
        val win7Start = cur.date.minusDays(6)
        val prior28Start = cur.date.minusDays(28)
        val prior28End = cur.date.minusDays(1) // strictly excludes current day (causal!)

        val vals7 = ArrayList<Double>()
        val valsPrior28 = ArrayList<Double>()

        for (j in i downTo 0) {
            val cand = series[j]
            if (cand.date.isBefore(prior28Start)) break
            if (!cand.date.isBefore(win7Start) && !cand.date.isAfter(cur.date)) {
                vals7.add(cand.lnVal)
            }
            if (j < i && !cand.date.isAfter(prior28End)) {
                valsPrior28.add(cand.lnVal)
            }
        }

        val mean7: Double?
        val cv7: Double?
        if (vals7.size >= LN_RMSSD_MIN_7D_NIGHTS) {
            val m = meanOf(vals7)
            val sd = sampleStdDev(vals7)
            mean7 = m
            cv7 = if (m != null && sd != null && m > 1e-9) (sd / m) * 100.0 else null
        } else {
            mean7 = null
            cv7 = null
        }

        val swcLow: Double?
        val swcHigh: Double?
        if (valsPrior28.size >= LN_RMSSD_MIN_PRIOR_28D_NIGHTS) {
            val m28 = meanOf(valsPrior28)
            val sd28 = sampleStdDev(valsPrior28)
            if (m28 != null && sd28 != null) {
                swcLow = m28 - SWC_SD_MULTIPLIER * sd28
                swcHigh = m28 + SWC_SD_MULTIPLIER * sd28
            } else {
                swcLow = null
                swcHigh = null
            }
        } else {
            swcLow = null
            swcHigh = null
        }

        points.add(
            LnRmssdDayPoint(
                date = cur.dateStr,
                hrvMs = cur.hrvMs,
                lnRmssd = cur.lnVal,
                lnRmssd7d = mean7,
                hrvCv7d = cv7,
                swcLow = swcLow,
                swcHigh = swcHigh,
            )
        )
    }

    val latest = points.last()
    val refVal = latest.lnRmssd7d ?: latest.lnRmssd
    val state = if (latest.swcLow != null && latest.swcHigh != null) {
        when {
            refVal > latest.swcHigh + 1e-9 -> "above SWC"
            refVal < latest.swcLow - 1e-9 -> "below SWC"
            else -> "within SWC"
        }
    } else {
        null
    }

    return LnRmssdCorridorSummary(
        points = points,
        validNights = points.size,
        latestLnRmssd = latest.lnRmssd,
        latestLnRmssd7d = latest.lnRmssd7d,
        latestHrvCv7d = latest.hrvCv7d,
        latestSwcLow = latest.swcLow,
        latestSwcHigh = latest.swcHigh,
        state = state,
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 5. EWMA Acute:Chronic Workload Ratio (Gabbett 2016 / Williams et al. 2017)
// ═══════════════════════════════════════════════════════════════════════════════════════

private const val EWMA_LAMBDA_ACUTE = 2.0 / (7.0 + 1.0)    // 0.25
private const val EWMA_LAMBDA_CHRONIC = 2.0 / (28.0 + 1.0) // ~0.068966
private const val ACWR_MIN_DAYS = 7

data class AcwrDayPoint(
    val date: String,
    val steps: Double,
    val ewmaAcute: Double,
    val ewmaChronic: Double,
    val acwr: Double?,
)

data class AcwrSummary(
    val observedDays: Int,
    val latestAcwr: Double?,
    val latestAcuteSteps: Double?,
    val latestChronicSteps: Double?,
    val activeCalAcwr: Double?,
    val zone: String?, // "underload" | "sweet spot" | "caution" | "spike" | null
    val points: List<AcwrDayPoint>,
)

fun computeAcwr(summary: Summary): AcwrSummary {
    val sortedDays = summary.activityDaily.entries
        .sortedBy { it.key }

    val stepDays = sortedDays.mapNotNull { (day, stat) ->
        val steps = stat.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
        day to steps
    }

    val calDays = sortedDays.mapNotNull { (day, stat) ->
        val cal = stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
        day to cal
    }

    val points = ArrayList<AcwrDayPoint>(stepDays.size)
    var acute = 0.0
    var chronic = 0.0

    stepDays.forEachIndexed { idx, (day, steps) ->
        if (idx == 0) {
            acute = steps
            chronic = steps
        } else {
            acute = steps * EWMA_LAMBDA_ACUTE + (1.0 - EWMA_LAMBDA_ACUTE) * acute
            chronic = steps * EWMA_LAMBDA_CHRONIC + (1.0 - EWMA_LAMBDA_CHRONIC) * chronic
        }
        val ratio = if (idx + 1 >= ACWR_MIN_DAYS && chronic > 1e-6) {
            (acute / chronic).takeIf { it.isFinite() }
        } else {
            null
        }
        points.add(
            AcwrDayPoint(
                date = day,
                steps = steps,
                ewmaAcute = acute,
                ewmaChronic = chronic,
                acwr = ratio,
            )
        )
    }

    val activeCalAcwr = computeScalarEwmaAcwr(calDays.map { it.second })
    val latest = points.lastOrNull()
    val latestAcwr = latest?.acwr
    val zone = latestAcwr?.let {
        when {
            it < 0.8 -> "underload"
            it <= 1.3 -> "sweet spot"
            it <= 1.5 -> "caution"
            else -> "spike"
        }
    }

    return AcwrSummary(
        observedDays = stepDays.size,
        latestAcwr = latestAcwr,
        latestAcuteSteps = latest?.ewmaAcute,
        latestChronicSteps = latest?.ewmaChronic,
        activeCalAcwr = activeCalAcwr,
        zone = zone,
        points = points,
    )
}

private fun computeScalarEwmaAcwr(loads: List<Double>): Double? {
    if (loads.size < ACWR_MIN_DAYS) return null
    var acute = loads[0]
    var chronic = loads[0]
    for (i in 1 until loads.size) {
        val x = loads[i]
        acute = x * EWMA_LAMBDA_ACUTE + (1.0 - EWMA_LAMBDA_ACUTE) * acute
        chronic = x * EWMA_LAMBDA_CHRONIC + (1.0 - EWMA_LAMBDA_CHRONIC) * chronic
    }
    if (chronic <= 1e-6) return null
    return (acute / chronic).takeIf { it.isFinite() }
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 6. Circadian Cosinor Fit + Non-Parametric IS / IV (Refinetti 2007 + Van Someren 1999)
// ═══════════════════════════════════════════════════════════════════════════════════════

private const val CIRCADIAN_HOURS = 24
private const val CIRCADIAN_OMEGA = 2.0 * PI / 24.0
private const val IS_MIN_DAYS = 3
private const val IV_MIN_DAYS = 2

data class CosinorFit(
    val mesor: Double,
    val amplitude: Double,
    val acrophaseHour: Double, // 0.0 .. < 24.0
    val rSquared: Double?,
    val fittedHourly: List<Double>, // 24 hourly fitted points
)

data class CircadianBiomarkersSummary(
    val daysCount: Int,
    val observedHourly: List<Double>, // 24 hourly observed means
    val cosinor: CosinorFit?,
    val interdailyStability: Double?, // IS (0..1), requires >= 3 days
    val intradailyVariability: Double?, // IV (0..2+), requires >= 2 days
)

/**
 * Exact 24-hour single-component cosinor least-squares fit:
 * `y(t) = M + β·cos(ωt) + γ·sin(ωt) = M + A·cos(ωt - φ)`, with `ω = 2π/24` over `t = 0..23`.
 */
fun fitCosinor24h(hourlyValues: List<Double>): CosinorFit? {
    if (hourlyValues.size != CIRCADIAN_HOURS) return null
    if (hourlyValues.any { !it.isFinite() }) return null

    // Exact OLS projection onto orthogonal basis {1, cos(ωt), sin(ωt)} on t = 0..23.
    var sumY = 0.0
    var sumYCos = 0.0
    var sumYSin = 0.0
    for (h in 0 until CIRCADIAN_HOURS) {
        val y = hourlyValues[h]
        val angle = CIRCADIAN_OMEGA * h
        sumY += y
        sumYCos += y * cos(angle)
        sumYSin += y * sin(angle)
    }

    val mesor = sumY / CIRCADIAN_HOURS
    val beta = (2.0 / CIRCADIAN_HOURS) * sumYCos
    val gamma = (2.0 / CIRCADIAN_HOURS) * sumYSin
    val amplitude = sqrt(beta * beta + gamma * gamma)

    var phiRad = atan2(gamma, beta)
    if (phiRad < 0.0) phiRad += 2.0 * PI
    val acrophaseHour = ((phiRad / (2.0 * PI)) * 24.0) % 24.0

    val fitted = ArrayList<Double>(CIRCADIAN_HOURS)
    var ssTot = 0.0
    var ssRes = 0.0
    for (h in 0 until CIRCADIAN_HOURS) {
        val angle = CIRCADIAN_OMEGA * h
        val yHat = mesor + beta * cos(angle) + gamma * sin(angle)
        fitted.add(yHat)
        val dy = hourlyValues[h] - mesor
        val err = hourlyValues[h] - yHat
        ssTot += dy * dy
        ssRes += err * err
    }

    val rSquared = if (ssTot > 1e-12) {
        (1.0 - ssRes / ssTot).coerceIn(0.0, 1.0)
    } else {
        null
    }

    return CosinorFit(
        mesor = mesor,
        amplitude = amplitude,
        acrophaseHour = acrophaseHour,
        rSquared = rSquared,
        fittedHourly = fitted,
    )
}

fun computeCircadianBiomarkers(summary: Summary): CircadianBiomarkersSummary {
    data class HourlyDay(val date: LocalDate?, val dateStr: String, val hours: DoubleArray)

    val dayRows = ArrayList<HourlyDay>()
    for (dayStr in summary.activityProfile.keys.sorted()) {
        val raw = summary.activityProfile[dayStr] ?: continue
        if (raw.size < CIRCADIAN_HOURS) continue
        val sums = DoubleArray(CIRCADIAN_HOURS)
        val counts = IntArray(CIRCADIAN_HOURS)
        for (i in raw.indices) {
            val v = raw[i]
            if (!v.isFinite()) continue
            val h = ((i.toDouble() / raw.size) * CIRCADIAN_HOURS).toInt().coerceIn(0, CIRCADIAN_HOURS - 1)
            sums[h] += v
            counts[h]++
        }
        if (counts.any { it == 0 }) continue
        val hourly = DoubleArray(CIRCADIAN_HOURS) { h -> sums[h] / counts[h] }
        dayRows.add(HourlyDay(parseLocalDate(dayStr), dayStr, hourly))
    }

    val d = dayRows.size
    if (d == 0) {
        return CircadianBiomarkersSummary(
            daysCount = 0,
            observedHourly = emptyList(),
            cosinor = null,
            interdailyStability = null,
            intradailyVariability = null,
        )
    }

    val hourlyMeans = List(CIRCADIAN_HOURS) { h ->
        var s = 0.0
        for (row in dayRows) s += row.hours[h]
        s / d
    }

    val cosinor = fitCosinor24h(hourlyMeans)

    // Total N = d * 24 hourly observations for non-parametric IS & IV (Van Someren 1999).
    val nTotal = d * CIRCADIAN_HOURS
    var grandSum = 0.0
    for (row in dayRows) {
        for (h in 0 until CIRCADIAN_HOURS) grandSum += row.hours[h]
    }
    val grandMean = grandSum / nTotal

    var totalSqDev = 0.0
    for (row in dayRows) {
        for (h in 0 until CIRCADIAN_HOURS) {
            val diff = row.hours[h] - grandMean
            totalSqDev += diff * diff
        }
    }

    val interdailyStability: Double? = if (d >= IS_MIN_DAYS && totalSqDev > 1e-12) {
        var hourlySqDev = 0.0
        for (h in 0 until CIRCADIAN_HOURS) {
            val diff = hourlyMeans[h] - grandMean
            hourlySqDev += diff * diff
        }
        ((nTotal * hourlySqDev) / (CIRCADIAN_HOURS * totalSqDev)).coerceIn(0.0, 1.0)
    } else {
        null
    }

    val intradailyVariability: Double? = if (d >= IV_MIN_DAYS && totalSqDev > 1e-12) {
        val popVariance = totalSqDev / nTotal
        var diffSqSum = 0.0
        var diffCount = 0
        for (r in dayRows.indices) {
            val cur = dayRows[r].hours
            // Within-day transitions (h = 1..23)
            for (h in 1 until CIRCADIAN_HOURS) {
                val delta = cur[h] - cur[h - 1]
                diffSqSum += delta * delta
                diffCount++
            }
            // Midnight transition to next day only when calendar dates are contiguous (or undated)
            if (r + 1 < dayRows.size) {
                val curDate = dayRows[r].date
                val nextDate = dayRows[r + 1].date
                val contiguous = curDate == null || nextDate == null || nextDate == curDate.plusDays(1)
                if (contiguous) {
                    val delta = dayRows[r + 1].hours[0] - cur[CIRCADIAN_HOURS - 1]
                    diffSqSum += delta * delta
                    diffCount++
                }
            }
        }
        if (diffCount > 0) (diffSqSum / diffCount) / popVariance else null
    } else {
        null
    }

    return CircadianBiomarkersSummary(
        daysCount = d,
        observedHourly = hourlyMeans,
        cosinor = cosinor,
        interdailyStability = interdailyStability,
        intradailyVariability = intradailyVariability,
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 7. Sleep Regularity Index (Phillips 2017) & Social Jetlag (Wittmann 2006)
// ═══════════════════════════════════════════════════════════════════════════════════════

private const val SRI_EPOCH_MIN = 30
private const val SRI_SLOTS_PER_DAY = 48
private const val SRI_MIN_NIGHTS = 3
private const val PRIMARY_SLEEP_MIN_DURATION = 180L // 3h
private const val MIN_SLEEP_EPISODE_MIN = 30L
private const val SJL_MIN_WEEKDAY_NIGHTS = 2
private const val SJL_MIN_WEEKEND_NIGHTS = 1

data class SleepChronobiologySummary(
    val nightsCount: Int,
    val sriScore: Double?, // Phillips SRI (-100..100, typical human range 0..100)
    val sriConsecutivePairs: Int,
    val sriState: String?, // "highly regular" | "regular" | "moderate" | "irregular" | null
    val socialJetlagMin: Double?,
    val weekdayCount: Int,
    val weekendCount: Int,
    val weekdayMidpointHour: Double?,
    val weekendMidpointHour: Double?,
)

private data class SleepEpisode(
    val startEpochMin: Long,
    val endEpochMin: Long,
    val wakeDate: LocalDate,
) {
    val durationMin: Long get() = endEpochMin - startEpochMin
    val midpointEpochMin: Double get() = (startEpochMin + endEpochMin) / 2.0
}

private fun parseSleepEpisode(night: NightRow): SleepEpisode? {
    val onsetDate = night.ymd?.let(::parseLocalDate) ?: return null
    val startMin = night.start?.let(::parseClockMinutes) ?: return null
    val endMin = night.end?.let(::parseClockMinutes) ?: return null

    val onsetDayEpoch = onsetDate.toEpochDay()
    val startEpochMin = onsetDayEpoch * 1440L + startMin
    val finiteInBedH = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
    val endEpochMin = when {
        endMin < startMin -> (onsetDayEpoch + 1L) * 1440L + endMin
        endMin == startMin && finiteInBedH != null ->
            startEpochMin + (finiteInBedH * 60.0).roundToLong()
        else -> onsetDayEpoch * 1440L + endMin
    }
    val duration = endEpochMin - startEpochMin
    if (duration < MIN_SLEEP_EPISODE_MIN || duration > 1440L) return null

    val wakeDate = LocalDate.ofEpochDay(Math.floorDiv(endEpochMin, 1440L))
    return SleepEpisode(startEpochMin, endEpochMin, wakeDate)
}

fun computeSleepChronobiology(summary: Summary): SleepChronobiologySummary {
    val episodes = summary.nights.mapNotNull(::parseSleepEpisode)
    if (episodes.isEmpty()) {
        return SleepChronobiologySummary(
            nightsCount = 0,
            sriScore = null,
            sriConsecutivePairs = 0,
            sriState = null,
            socialJetlagMin = null,
            weekdayCount = 0,
            weekendCount = 0,
            weekdayMidpointHour = null,
            weekendMidpointHour = null,
        )
    }

    // ── A. Sleep Regularity Index (Phillips et al. 2017) ────────────────────────────
    // Project sleep onto 30-min binary grids anchored to noon-to-noon biological days
    // (12:00 day d -> 12:00 day d+1) so overnight sleeps crossing midnight sit wholly
    // inside one biological day without boundary truncation artifacts.
    val gridByNoonDay = HashMap<Long, BooleanArray>()
    for (ep in episodes) {
        val firstNoonDay = Math.floorDiv(ep.startEpochMin - 720L, 1440L)
        val lastNoonDay = Math.floorDiv(ep.endEpochMin - 1L - 720L, 1440L)
        for (noonDay in firstNoonDay..lastNoonDay) {
            val row = gridByNoonDay.getOrPut(noonDay) { BooleanArray(SRI_SLOTS_PER_DAY) }
            val dayStartMin = noonDay * 1440L + 720L
            for (slot in 0 until SRI_SLOTS_PER_DAY) {
                val slotStart = dayStartMin + slot * SRI_EPOCH_MIN
                val slotEnd = slotStart + SRI_EPOCH_MIN
                val overlap = min(ep.endEpochMin, slotEnd) - max(ep.startEpochMin, slotStart)
                if (overlap >= SRI_EPOCH_MIN / 2) {
                    row[slot] = true
                }
            }
        }
    }

    val sortedNoonDays = gridByNoonDay.keys.sorted()
    val uniqueNightsCount = sortedNoonDays.size

    var sameSlots = 0
    var totalSlots = 0
    var consecutivePairs = 0
    if (uniqueNightsCount >= SRI_MIN_NIGHTS) {
        for (i in 0 until sortedNoonDays.size - 1) {
            val d1 = sortedNoonDays[i]
            val d2 = sortedNoonDays[i + 1]
            if (d2 != d1 + 1L) continue
            val g1 = gridByNoonDay.getValue(d1)
            val g2 = gridByNoonDay.getValue(d2)
            consecutivePairs++
            for (slot in 0 until SRI_SLOTS_PER_DAY) {
                if (g1[slot] == g2[slot]) sameSlots++
                totalSlots++
            }
        }
    }

    val sriScore = if (uniqueNightsCount >= SRI_MIN_NIGHTS && totalSlots > 0) {
        val pSame = sameSlots.toDouble() / totalSlots.toDouble()
        (200.0 * pSame - 100.0).coerceIn(-100.0, 100.0)
    } else {
        null
    }

    val sriState = sriScore?.let {
        when {
            it >= 85.0 -> "highly regular"
            it >= 75.0 -> "regular"
            it >= 60.0 -> "moderate"
            else -> "irregular"
        }
    }

    // ── B. Social Jetlag (Wittmann et al. 2006) ─────────────────────────────────────
    // Select one primary sleep per wake date (longest >= 3h). Free-day (weekend) sleeps
    // wake on Saturday or Sunday morning; workday (weekday) sleeps wake Monday..Friday.
    val primaryByWakeDate = HashMap<LocalDate, SleepEpisode>()
    for (ep in episodes) {
        if (ep.durationMin < PRIMARY_SLEEP_MIN_DURATION) continue
        val prev = primaryByWakeDate[ep.wakeDate]
        if (prev == null || ep.durationMin > prev.durationMin) {
            primaryByWakeDate[ep.wakeDate] = ep
        }
    }

    val weekdayMidpointsShifted = ArrayList<Double>()
    val weekendMidpointsShifted = ArrayList<Double>()

    for ((wakeDate, ep) in primaryByWakeDate) {
        val todMin = ((ep.midpointEpochMin % 1440.0) + 1440.0) % 1440.0
        val noonShifted = (todMin - 720.0 + 1440.0) % 1440.0
        val isWeekend = wakeDate.dayOfWeek == DayOfWeek.SATURDAY || wakeDate.dayOfWeek == DayOfWeek.SUNDAY
        if (isWeekend) {
            weekendMidpointsShifted.add(noonShifted)
        } else {
            weekdayMidpointsShifted.add(noonShifted)
        }
    }

    val wkdayMed = medianOf(weekdayMidpointsShifted)
    val wkendMed = medianOf(weekendMidpointsShifted)

    val socialJetlagMin = if (
        weekdayMidpointsShifted.size >= SJL_MIN_WEEKDAY_NIGHTS &&
        weekendMidpointsShifted.size >= SJL_MIN_WEEKEND_NIGHTS &&
        wkdayMed != null && wkendMed != null
    ) {
        val rawDiff = abs(wkendMed - wkdayMed)
        min(rawDiff, 1440.0 - rawDiff)
    } else {
        null
    }

    val wkdayHour = wkdayMed?.let { ((it + 720.0) % 1440.0) / 60.0 }
    val wkendHour = wkendMed?.let { ((it + 720.0) % 1440.0) / 60.0 }

    return SleepChronobiologySummary(
        nightsCount = max(uniqueNightsCount, primaryByWakeDate.size),
        sriScore = sriScore,
        sriConsecutivePairs = consecutivePairs,
        sriState = sriState,
        socialJetlagMin = socialJetlagMin,
        weekdayCount = weekdayMidpointsShifted.size,
        weekendCount = weekendMidpointsShifted.size,
        weekdayMidpointHour = wkdayHour,
        weekendMidpointHour = wkendHour,
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 8. Top-Level Research Lab Bundle & Builder
// ═══════════════════════════════════════════════════════════════════════════════════════

data class ResearchLabBundle(
    val cardiology: CardiologyHrvSummary,
    val rawThermal: RawThermalSummary,
    val battery: BatteryForecastSummary,
    val lnRmssd: LnRmssdCorridorSummary,
    val acwr: AcwrSummary,
    val circadian: CircadianBiomarkersSummary,
    val chronobiology: SleepChronobiologySummary,
)

fun buildResearchLab(summary: Summary, telemetry: RawRingTelemetry): ResearchLabBundle =
    ResearchLabBundle(
        cardiology = computeCardiologyHrv(telemetry.ibiMs),
        rawThermal = computeRawThermalStats(telemetry.tempsC),
        battery = computeBatteryForecast(telemetry.batterySamples),
        lnRmssd = computeLnRmssdCorridor(summary),
        acwr = computeAcwr(summary),
        circadian = computeCircadianBiomarkers(summary),
        chronobiology = computeSleepChronobiology(summary),
    )

// ═══════════════════════════════════════════════════════════════════════════════════════
// Shared Pure Math & Time Helpers
// ═══════════════════════════════════════════════════════════════════════════════════════

private fun <T> downsampleUniform(items: List<T>, maxPoints: Int): List<T> {
    if (maxPoints <= 0) return emptyList()
    if (items.size <= maxPoints) return items
    if (maxPoints == 1) return listOf(items.last())
    val lastIdx = items.size - 1
    val denom = maxPoints - 1
    return List(maxPoints) { i ->
        val srcIdx = ((i.toLong() * lastIdx) / denom).toInt().coerceIn(0, lastIdx)
        items[srcIdx]
    }
}

private fun meanOf(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    var sum = 0.0
    for (v in values) sum += v
    return (sum / values.size).takeIf { it.isFinite() }
}

private fun sampleStdDev(values: List<Double>): Double? {
    if (values.size < 2) return null
    val m = meanOf(values) ?: return null
    var sumSq = 0.0
    for (v in values) {
        val d = v - m
        sumSq += d * d
    }
    return sqrt(sumSq / (values.size - 1)).takeIf { it.isFinite() }
}

private fun medianOf(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
}

/** Standard Hyndman-Fan R-7 linear-interpolated quantile over a pre-sorted list. */
private fun quantileR7(sorted: List<Double>, p: Double): Double? {
    if (sorted.isEmpty()) return null
    val clampedP = p.coerceIn(0.0, 1.0)
    if (sorted.size == 1) return sorted[0]
    val h = clampedP * (sorted.size - 1)
    val lo = floor(h).toInt().coerceIn(0, sorted.size - 1)
    val hi = min(lo + 1, sorted.size - 1)
    val frac = h - lo
    return sorted[lo] + frac * (sorted[hi] - sorted[lo])
}

private fun parseLocalDate(ymd: String): LocalDate? {
    val parts = ymd.trim().split("-")
    if (parts.size != 3) return null
    val y = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    val d = parts[2].toIntOrNull() ?: return null
    return try {
        LocalDate.of(y, m, d)
    } catch (_: Exception) {
        null
    }
}

private fun parseClockMinutes(hhmm: String): Int? {
    val parts = hhmm.trim().split(":")
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h * 60 + m
}
