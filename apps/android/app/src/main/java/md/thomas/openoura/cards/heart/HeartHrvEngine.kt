package md.thomas.openoura.cards.heart

import kotlinx.serialization.json.JsonArray
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.EventStore
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Pure JVM engines for the Heart domain's HRV section:
// 5. Time-Domain HRV & Triangular Index (Task Force 1996)
// 6. Poincare & Stress Index (inherited via computeCardiologyHrv + PoincarePlotChart)
// 7. Autonomic Frequency Balance via Lomb-Scargle Periodogram (Lomb 1976 / Laguna 1998 / Task Force 1996)
// 8. Short-Term Fractal Scaling DFA alpha1 (Peng 1995 / Gronwald 2020)
// 9. Vagal Deceleration & Acceleration Capacity via PRSA (Bauer 2006, The Lancet)

internal const val MIN_NN_MS = 300.0
internal const val MAX_NN_MS = 2000.0
internal const val ECTOPIC_REL_THRESHOLD = 0.20
internal const val CONTIGUOUS_BEAT_GAP_MAX_SEC = 5.0
internal const val CONTIGUOUS_BEAT_OVERLAP_MIN_SEC = -2.0
internal const val HTI_BIN_WIDTH_MS = 1000.0 / 128.0 // Exact 7.8125 ms (Task Force 1996)

/** One physiologically valid beat interval with wall-clock or cumulative timestamp in seconds. */
data class BeatPoint(
    val timeSec: Double,
    val ibiMs: Double,
)

/**
 * Extracted beat stream preserving both all valid beats (with timestamps) and contiguous
 * beat runs that never bridge large inter-session gaps or out-of-range artifacts.
 */
data class ExtractedBeatSeries(
    val beats: List<BeatPoint>,
    val contiguousRuns: List<List<BeatPoint>>,
    val hasWallClockTimestamps: Boolean,
    val rejectedOutOfRange: Int,
    val rejectedLowQuality: Int,
)

/**
 * Extracts physiologically valid IBIs (`300..2000 ms`) from tag 128 (`green_ibi_quality_event`)
 * when present in [events], walking backward within each packet to assign per-beat timestamps
 * matching `research_export.rs::beat_times`. Falls back to [telemetryIbiMs] with cumulative
 * beat timestamps when raw tag 128 events are absent.
 */
fun extractBeatSeries(
    events: List<EventStore.Ev>,
    ringClock: EventStore.RingClock?,
    telemetryIbiMs: List<Double>,
): ExtractedBeatSeries {
    val greenEvents = events.filter { it.tag == HEART_TAG_GREEN_IBI_QUALITY }
    if (greenEvents.isNotEmpty()) {
        data class TimedPacket(
            val packetUnix: Double,
            val ds: Long,
            val seq: Int,
            val ibis: List<Double>,
            val qualities: List<Int>,
        )

        val packets = ArrayList<TimedPacket>(greenEvents.size)
        greenEvents.forEachIndexed { idx, ev ->
            val json = ev.json ?: return@forEachIndexed
            val ibis = jsonArrayDoubles(json["ibi_ms"] as? JsonArray)
            if (ibis.isEmpty()) return@forEachIndexed
            val quals = jsonArrayInts(json["quality"] as? JsonArray)
            val resolved = ringClock?.let {
                runCatching { it.unixSeconds(ev.ds, ev.cu) }.getOrNull()
            }
            val packetUnix = if (resolved != null && resolved.isFinite() && resolved > 0.0) {
                resolved
            } else {
                ev.cu.toDouble()
            }
            packets.add(TimedPacket(packetUnix, ev.ds, idx, ibis, quals))
        }
        packets.sortWith(compareBy<TimedPacket> { it.packetUnix }.thenBy { it.ds }.thenBy { it.seq })

        val allBeats = ArrayList<BeatPoint>()
        val runs = ArrayList<MutableList<BeatPoint>>()
        var currentRun = ArrayList<BeatPoint>()
        var lastTimeSec: Double? = null
        var rejectedOutOfRange = 0
        var rejectedLowQuality = 0

        for (pkt in packets) {
            val n = pkt.ibis.size
            val beatTimes = DoubleArray(n)
            var walkBackSec = 0.0
            for (i in n - 1 downTo 0) {
                beatTimes[i] = pkt.packetUnix - walkBackSec
                val stepMs = pkt.ibis[i]
                if (stepMs.isFinite() && stepMs > 0.0 && stepMs <= 5000.0) {
                    walkBackSec += stepMs / 1000.0
                }
            }

            val hasAlignedQuality = pkt.qualities.size == n
            for (i in 0 until n) {
                val rr = pkt.ibis[i]
                val t = beatTimes[i]
                val physioOk = rr.isFinite() && rr in MIN_NN_MS..MAX_NN_MS
                val qualityOk = !hasAlignedQuality || pkt.qualities[i] == 1
                if (!physioOk) {
                    rejectedOutOfRange++
                    if (currentRun.isNotEmpty()) {
                        runs.add(currentRun)
                        currentRun = ArrayList()
                    }
                    lastTimeSec = null
                    continue
                }
                if (!qualityOk) {
                    rejectedLowQuality++
                    if (currentRun.isNotEmpty()) {
                        runs.add(currentRun)
                        currentRun = ArrayList()
                    }
                    lastTimeSec = null
                    continue
                }
                val bp = BeatPoint(timeSec = t, ibiMs = rr)
                allBeats.add(bp)

                val prevT = lastTimeSec
                if (prevT == null) {
                    currentRun.add(bp)
                } else {
                    val dt = t - prevT
                    if (dt in CONTIGUOUS_BEAT_OVERLAP_MIN_SEC..CONTIGUOUS_BEAT_GAP_MAX_SEC) {
                        currentRun.add(bp)
                    } else {
                        if (currentRun.isNotEmpty()) runs.add(currentRun)
                        currentRun = ArrayList<BeatPoint>().apply { add(bp) }
                    }
                }
                lastTimeSec = t
            }
        }
        if (currentRun.isNotEmpty()) runs.add(currentRun)
        if (allBeats.isNotEmpty() || rejectedOutOfRange > 0 || rejectedLowQuality > 0) {
            return ExtractedBeatSeries(
                beats = allBeats,
                contiguousRuns = runs,
                hasWallClockTimestamps = true,
                rejectedOutOfRange = rejectedOutOfRange,
                rejectedLowQuality = rejectedLowQuality,
            )
        }
    }

    // Fallback: raw telemetry.ibiMs (cumulative beat times; split runs at invalid/out-of-range gaps)
    val allBeats = ArrayList<BeatPoint>(telemetryIbiMs.size)
    val runs = ArrayList<MutableList<BeatPoint>>()
    var currentRun = ArrayList<BeatPoint>()
    var cumSec = 0.0
    var rejectedOutOfRange = 0

    for (rr in telemetryIbiMs) {
        if (rr.isFinite() && rr in MIN_NN_MS..MAX_NN_MS) {
            val bp = BeatPoint(timeSec = cumSec, ibiMs = rr)
            allBeats.add(bp)
            currentRun.add(bp)
            cumSec += rr / 1000.0
        } else {
            rejectedOutOfRange++
            if (currentRun.isNotEmpty()) {
                runs.add(currentRun)
                currentRun = ArrayList()
            }
            if (rr.isFinite() && rr > 0.0 && rr <= 5000.0) {
                cumSec += rr / 1000.0
            }
        }
    }
    if (currentRun.isNotEmpty()) runs.add(currentRun)

    return ExtractedBeatSeries(
        beats = allBeats,
        contiguousRuns = runs,
        hasWallClockTimestamps = false,
        rejectedOutOfRange = rejectedOutOfRange,
        rejectedLowQuality = 0,
    )
}

/** Splits each contiguous beat run wherever consecutive beats jump by more than [maxRelJump]. */
internal fun splitRunsAtEctopicJumps(
    runs: List<List<BeatPoint>>,
    maxRelJump: Double = ECTOPIC_REL_THRESHOLD,
): List<List<BeatPoint>> {
    val cleanRuns = ArrayList<List<BeatPoint>>()
    for (run in runs) {
        if (run.isEmpty()) continue
        var seg = ArrayList<BeatPoint>()
        seg.add(run[0])
        for (i in 1 until run.size) {
            val prev = run[i - 1].ibiMs
            val curr = run[i].ibiMs
            val relJump = abs(curr - prev) / prev
            if (relJump <= maxRelJump) {
                seg.add(run[i])
            } else {
                if (seg.size >= 2) cleanRuns.add(seg)
                seg = ArrayList<BeatPoint>().apply { add(run[i]) }
            }
        }
        if (seg.isNotEmpty()) cleanRuns.add(seg)
    }
    return cleanRuns
}

// ── 5. Time-Domain HRV & HRV Triangular Index (Task Force 1996) ──────────────────────────────

data class IbiHistogramBin(
    val centerMs: Double,
    val count: Int,
)

data class TimeDomainHrvSummary(
    val state: CardState,
    val beatCount: Int,
    val validPairCount: Int,
    val ectopicRejected: Int,
    val meanNnMs: Double?,
    val sdnnMs: Double?,
    val rmssdMs: Double?,
    val sdsdMs: Double?,
    val pnn50Pct: Double?,
    val cvnnPct: Double?,
    val triangularIndex: Double?, // HTI = N / Y (Task Force 1996, bin width 7.8125 ms)
    val tinnMs: Double?,          // Triangular interpolation base width (ms)
    val modeMs: Double?,
    val modeCount: Int,
    val tinnLeftMs: Double?,
    val tinnRightMs: Double?,
    val histogramBins: List<IbiHistogramBin>,
)

internal const val TIME_DOMAIN_MIN_BEATS = 30

fun computeTimeDomainHrv(ctx: CardContext): TimeDomainHrvSummary {
    val series = extractBeatSeries(ctx.events, ctx.ringClock, ctx.telemetry.ibiMs)
    return computeTimeDomainHrvFromSeries(series)
}

fun computeTimeDomainHrv(ibiMs: List<Double>): TimeDomainHrvSummary {
    val series = extractBeatSeries(emptyList(), null, ibiMs)
    return computeTimeDomainHrvFromSeries(series)
}

fun computeTimeDomainHrvFromSeries(series: ExtractedBeatSeries): TimeDomainHrvSummary {
    val allNn = series.beats.map { it.ibiMs }
    val n = allNn.size
    val state = CardState.gate("valid beat intervals", have = n, need = TIME_DOMAIN_MIN_BEATS)

    // Adjacent normal-to-normal differences inside contiguous runs with <= 20% ectopic filter.
    val diffs = ArrayList<Double>()
    var ectopicRejected = 0
    for (run in series.contiguousRuns) {
        for (i in 1 until run.size) {
            val prev = run[i - 1].ibiMs
            val curr = run[i].ibiMs
            if (abs(curr - prev) / prev > ECTOPIC_REL_THRESHOLD) {
                ectopicRejected++
                continue
            }
            diffs.add(curr - prev)
        }
    }

    if (n < TIME_DOMAIN_MIN_BEATS) {
        return TimeDomainHrvSummary(
            state = state,
            beatCount = n,
            validPairCount = diffs.size,
            ectopicRejected = ectopicRejected,
            meanNnMs = heartMean(allNn),
            sdnnMs = null,
            rmssdMs = null,
            sdsdMs = null,
            pnn50Pct = null,
            cvnnPct = null,
            triangularIndex = null,
            tinnMs = null,
            modeMs = null,
            modeCount = 0,
            tinnLeftMs = null,
            tinnRightMs = null,
            histogramBins = emptyList(),
        )
    }

    val meanNn = allNn.sum() / n.toDouble()
    var sumSqNn = 0.0
    for (v in allNn) {
        val d = v - meanNn
        sumSqNn += d * d
    }
    val sdnn = sqrt(sumSqNn / (n - 1).toDouble())
    val cvnn = if (meanNn > 1e-9) (sdnn / meanNn) * 100.0 else null

    val validPairs = diffs.size
    val rmssd = if (validPairs >= 1) {
        var sumSq = 0.0
        for (d in diffs) sumSq += d * d
        sqrt(sumSq / validPairs.toDouble())
    } else {
        null
    }

    val sdsd = if (validPairs >= 2) {
        val meanDiff = diffs.sum() / validPairs.toDouble()
        var sumSq = 0.0
        for (d in diffs) {
            val delta = d - meanDiff
            sumSq += delta * delta
        }
        sqrt(sumSq / (validPairs - 1).toDouble())
    } else {
        null
    }

    val pnn50 = if (validPairs >= 1) {
        100.0 * diffs.count { abs(it) > 50.0 } / validPairs.toDouble()
    } else {
        null
    }

    // Exact Task Force 1996 7.8125 ms (1/128 s) histogram for HRV Triangular Index and TINN.
    val binCounts = HashMap<Int, Int>()
    var minBin = Int.MAX_VALUE
    var maxBin = Int.MIN_VALUE
    for (nn in allNn) {
        val k = floor(nn / HTI_BIN_WIDTH_MS).toInt()
        binCounts[k] = (binCounts[k] ?: 0) + 1
        if (k < minBin) minBin = k
        if (k > maxBin) maxBin = k
    }

    var modeBin = minBin
    var modeCount = -1
    var modeDistToMean = Double.POSITIVE_INFINITY
    for ((k, count) in binCounts) {
        val center = (k + 0.5) * HTI_BIN_WIDTH_MS
        val dist = abs(center - meanNn)
        if (count > modeCount || (count == modeCount && dist < modeDistToMean)) {
            modeCount = count
            modeBin = k
            modeDistToMean = dist
        }
    }

    val hti = if (modeCount > 0) n.toDouble() / modeCount.toDouble() else null
    val modeMs = (modeBin + 0.5) * HTI_BIN_WIDTH_MS

    val histogramBins = (minBin..maxBin).map { k ->
        IbiHistogramBin(
            centerMs = (k + 0.5) * HTI_BIN_WIDTH_MS,
            count = binCounts[k] ?: 0,
        )
    }

    // Exact least-squares TINN fit (left foot L < modeBin, right foot R > modeBin)
    val tinnResult = computeExactTinn(binCounts, minBin, maxBin, modeBin, modeCount)

    return TimeDomainHrvSummary(
        state = state,
        beatCount = n,
        validPairCount = validPairs,
        ectopicRejected = ectopicRejected,
        meanNnMs = meanNn,
        sdnnMs = sdnn,
        rmssdMs = rmssd,
        sdsdMs = sdsd,
        pnn50Pct = pnn50,
        cvnnPct = cvnn,
        triangularIndex = hti,
        tinnMs = tinnResult?.first,
        modeMs = modeMs,
        modeCount = modeCount,
        tinnLeftMs = tinnResult?.second,
        tinnRightMs = tinnResult?.third,
        histogramBins = histogramBins,
    )
}

/**
 * Fits the Task Force 1996 triangular envelope anchored at `(modeCenter, modeCount)` minimizing
 * discrete squared error over the 7.8125 ms histogram bins. Returns `(tinnMs, leftMs, rightMs)`.
 */
private fun computeExactTinn(
    binCounts: Map<Int, Int>,
    minBin: Int,
    maxBin: Int,
    modeBin: Int,
    modeCount: Int,
): Triple<Double, Double, Double>? {
    if (modeCount <= 0 || maxBin <= minBin) return null
    val yPeak = modeCount.toDouble()
    val xMode = (modeBin + 0.5) * HTI_BIN_WIDTH_MS

    // Search left foot L in [minBin - 2 .. modeBin - 1]
    val leftLo = minBin - 2
    val leftHi = modeBin - 1
    var bestLBin = leftLo
    var bestLErr = Double.POSITIVE_INFINITY
    for (lBin in leftLo..leftHi) {
        val xL = (lBin + 0.5) * HTI_BIN_WIDTH_MS
        val span = xMode - xL
        if (span <= 1e-9) continue
        var err = 0.0
        for (k in min(minBin, lBin)..modeBin) {
            val x = (k + 0.5) * HTI_BIN_WIDTH_MS
            val h = (binCounts[k] ?: 0).toDouble()
            val q = if (x <= xL) 0.0 else yPeak * (x - xL) / span
            val d = h - q
            err += d * d
        }
        if (err < bestLErr) {
            bestLErr = err
            bestLBin = lBin
        }
    }

    // Search right foot R in [modeBin + 1 .. maxBin + 2]
    val rightLo = modeBin + 1
    val rightHi = maxBin + 2
    var bestRBin = rightHi
    var bestRErr = Double.POSITIVE_INFINITY
    for (rBin in rightLo..rightHi) {
        val xR = (rBin + 0.5) * HTI_BIN_WIDTH_MS
        val span = xR - xMode
        if (span <= 1e-9) continue
        var err = 0.0
        for (k in modeBin..max(maxBin, rBin)) {
            val x = (k + 0.5) * HTI_BIN_WIDTH_MS
            val h = (binCounts[k] ?: 0).toDouble()
            val q = if (x >= xR) 0.0 else yPeak * (xR - x) / span
            val d = h - q
            err += d * d
        }
        if (err < bestRErr) {
            bestRErr = err
            bestRBin = rBin
        }
    }

    val leftMs = (bestLBin + 0.5) * HTI_BIN_WIDTH_MS
    val rightMs = (bestRBin + 0.5) * HTI_BIN_WIDTH_MS
    val tinn = rightMs - leftMs
    return if (tinn.isFinite() && tinn > 0.0) Triple(tinn, leftMs, rightMs) else null
}

// ── 7. Frequency-Domain LF/HF via Lomb-Scargle Periodogram (Lomb 1976 / Laguna 1998) ────────

data class SpectralBin(
    val freqHz: Double,
    val psdMs2PerHz: Double,
)

data class LombScargleHrvSummary(
    val state: CardState,
    val beatCount: Int,
    val spanSeconds: Double,
    val lfPowerMs2: Double?,
    val hfPowerMs2: Double?,
    val lfNuPct: Double?,
    val hfNuPct: Double?,
    val lfHfRatio: Double?,
    val peakLfHz: Double?,
    val peakHfHz: Double?,
    val balanceLabel: String?, // "vagal dominant" | "balanced" | "sympathetic tilt" | null
    val spectrum: List<SpectralBin>,
)

internal const val LOMB_MIN_BEATS = 60
internal const val LOMB_MIN_SPAN_SEC = 45.0
internal const val LOMB_MAX_WINDOW_BEATS = 600
internal const val LOMB_CLUSTER_MAX_GAP_SEC = 900.0 // 15 min
internal const val LF_MIN_HZ = 0.04
internal const val LF_MAX_HZ = 0.15
internal const val HF_MAX_HZ = 0.40
private const val LOMB_DF_HZ = 0.0025

/**
 * Evaluates the unevenly-sampled Lomb-Scargle periodogram over Task Force 1996 frequency bands
 * (`LF`: 0.04-0.15 Hz, `HF`: 0.15-0.40 Hz) directly on irregular beat timestamps without resampling.
 */
fun computeLombScargleHrv(ctx: CardContext): LombScargleHrvSummary {
    val series = extractBeatSeries(ctx.events, ctx.ringClock, ctx.telemetry.ibiMs)
    return computeLombScargleFromBeats(series.beats)
}

fun computeLombScargleFromIbis(ibiMs: List<Double>): LombScargleHrvSummary {
    val series = extractBeatSeries(emptyList(), null, ibiMs)
    return computeLombScargleFromBeats(series.beats)
}

fun computeLombScargleFromBeats(allBeats: List<BeatPoint>): LombScargleHrvSummary {
    val sorted = allBeats
        .filter { it.timeSec.isFinite() && it.ibiMs.isFinite() && it.ibiMs in MIN_NN_MS..MAX_NN_MS }
        .sortedBy { it.timeSec }

    // Isolate the most recent cluster separated by gaps <= 15 min and filter gross ectopic spikes.
    val cluster = selectRecentSpectralCluster(sorted)
    val cleaned = removeIsolatedEctopicBeats(cluster)

    val n = cleaned.size
    val spanSec = if (n >= 2) max(0.0, cleaned.last().timeSec - cleaned.first().timeSec) else 0.0

    val state = when {
        n < LOMB_MIN_BEATS -> CardState.gate("valid beats for spectrum", have = n, need = LOMB_MIN_BEATS)
        spanSec < LOMB_MIN_SPAN_SEC -> CardState.gate(
            "seconds of beat span",
            have = floor(spanSec).toInt(),
            need = LOMB_MIN_SPAN_SEC.toInt(),
        )
        else -> CardState.Ready
    }
    if (state !is CardState.Ready) {
        return LombScargleHrvSummary(
            state = state,
            beatCount = n,
            spanSeconds = spanSec,
            lfPowerMs2 = null,
            hfPowerMs2 = null,
            lfNuPct = null,
            hfNuPct = null,
            lfHfRatio = null,
            peakLfHz = null,
            peakHfHz = null,
            balanceLabel = null,
            spectrum = emptyList(),
        )
    }

    val t0 = cleaned.first().timeSec
    val times = DoubleArray(n) { i -> cleaned[i].timeSec - t0 }
    val rawY = DoubleArray(n) { i -> cleaned[i].ibiMs }

    // Linearly detrend RR(t) so slow DC/VLF drift does not leak into the LF band.
    val y = detrendLinear(times, rawY)
    var sumSqY = 0.0
    for (v in y) sumSqY += v * v
    if (!sumSqY.isFinite() || sumSqY <= 1e-9) {
        return LombScargleHrvSummary(
            state = state,
            beatCount = n,
            spanSeconds = spanSec,
            lfPowerMs2 = 0.0,
            hfPowerMs2 = 0.0,
            lfNuPct = null,
            hfNuPct = null,
            lfHfRatio = null,
            peakLfHz = null,
            peakHfHz = null,
            balanceLabel = null,
            spectrum = emptyList(),
        )
    }

    val dtAvg = spanSec / (n - 1).toDouble()
    val steps = ((HF_MAX_HZ - LF_MIN_HZ) / LOMB_DF_HZ).toInt() // 144 steps -> 145 exact grid points
    val spectrum = ArrayList<SpectralBin>(steps + 1)

    for (k in 0..steps) {
        val freq = LF_MIN_HZ + k * LOMB_DF_HZ
        val omega = 2.0 * PI * freq
        var sumSin2 = 0.0
        var sumCos2 = 0.0
        for (j in 0 until n) {
            val twoWt = 2.0 * omega * times[j]
            sumSin2 += sin(twoWt)
            sumCos2 += cos(twoWt)
        }
        val tau = atan2(sumSin2, sumCos2) / (2.0 * omega)

        var yc = 0.0
        var ys = 0.0
        var cc = 0.0
        var ss = 0.0
        for (j in 0 until n) {
            val arg = omega * (times[j] - tau)
            val c = cos(arg)
            val s = sin(arg)
            yc += y[j] * c
            ys += y[j] * s
            cc += c * c
            ss += s * s
        }

        val cosTerm = if (cc > 1e-12) (yc * yc) / cc else 0.0
        val sinTerm = if (ss > 1e-12) (ys * ys) / ss else 0.0
        val pRaw = 0.5 * (cosTerm + sinTerm)
        // One-sided PSD in ms^2/Hz obeying Parseval's identity for both sinusoids and white noise.
        val psd = (2.0 * dtAvg * pRaw).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        spectrum.add(SpectralBin(freqHz = freq, psdMs2PerHz = psd))
    }

    val lfBins = spectrum.filter { it.freqHz <= LF_MAX_HZ + 1e-9 }
    val hfBins = spectrum.filter { it.freqHz >= LF_MAX_HZ - 1e-9 }
    val lfPower = trapezoidalIntegral(lfBins)
    val hfPower = trapezoidalIntegral(hfBins)
    val totalLfHf = lfPower + hfPower

    val lfNu = if (totalLfHf > 1e-9) 100.0 * lfPower / totalLfHf else null
    val hfNu = if (totalLfHf > 1e-9) 100.0 * hfPower / totalLfHf else null
    val ratio = if (hfPower > 1e-9) lfPower / hfPower else null
    val peakLf = lfBins.maxByOrNull { it.psdMs2PerHz }?.freqHz
    val peakHf = hfBins.maxByOrNull { it.psdMs2PerHz }?.freqHz

    val balanceLabel = ratio?.let {
        when {
            it < 1.0 -> "vagal dominant"
            it <= 2.5 -> "balanced"
            else -> "sympathetic tilt"
        }
    }

    return LombScargleHrvSummary(
        state = state,
        beatCount = n,
        spanSeconds = spanSec,
        lfPowerMs2 = lfPower,
        hfPowerMs2 = hfPower,
        lfNuPct = lfNu,
        hfNuPct = hfNu,
        lfHfRatio = ratio,
        peakLfHz = peakLf,
        peakHfHz = peakHf,
        balanceLabel = balanceLabel,
        spectrum = spectrum,
    )
}

private fun selectRecentSpectralCluster(sorted: List<BeatPoint>): List<BeatPoint> {
    if (sorted.isEmpty()) return emptyList()
    var startIdx = sorted.lastIndex
    while (startIdx > 0) {
        val gap = sorted[startIdx].timeSec - sorted[startIdx - 1].timeSec
        if (gap > LOMB_CLUSTER_MAX_GAP_SEC) break
        if (sorted.size - startIdx >= LOMB_MAX_WINDOW_BEATS) break
        startIdx--
    }
    val tail = sorted.subList(startIdx, sorted.size)
    return if (tail.size > LOMB_MAX_WINDOW_BEATS) tail.takeLast(LOMB_MAX_WINDOW_BEATS) else tail
}

private fun removeIsolatedEctopicBeats(beats: List<BeatPoint>): List<BeatPoint> {
    if (beats.size < 3) return beats
    val sortedIbis = beats.map { it.ibiMs }.sorted()
    val globalMed = heartQuantile(sortedIbis, 0.50) ?: return beats
    val out = ArrayList<BeatPoint>(beats.size)
    for (i in beats.indices) {
        val rr = beats[i].ibiMs
        // Compare against immediate neighbor median when available, else global median.
        val lo = max(0, i - 3)
        val hi = min(beats.lastIndex, i + 3)
        val localVals = ArrayList<Double>(hi - lo + 1)
        for (j in lo..hi) if (j != i) localVals.add(beats[j].ibiMs)
        localVals.sort()
        val ref = heartQuantile(localVals, 0.50) ?: globalMed
        if (abs(rr - ref) / ref <= 0.25) {
            out.add(beats[i])
        }
    }
    return out
}

private fun detrendLinear(t: DoubleArray, y: DoubleArray): DoubleArray {
    val n = t.size
    val meanT = t.sum() / n.toDouble()
    val meanY = y.sum() / n.toDouble()
    var sTT = 0.0
    var sTY = 0.0
    for (i in 0 until n) {
        val dt = t[i] - meanT
        sTT += dt * dt
        sTY += dt * (y[i] - meanY)
    }
    val slope = if (sTT > 1e-12) sTY / sTT else 0.0
    val intercept = meanY - slope * meanT
    return DoubleArray(n) { i -> y[i] - (intercept + slope * t[i]) }
}

private fun trapezoidalIntegral(bins: List<SpectralBin>): Double {
    if (bins.size < 2) return 0.0
    var area = 0.0
    for (i in 1 until bins.size) {
        val df = bins[i].freqHz - bins[i - 1].freqHz
        if (df > 0.0) {
            area += 0.5 * (bins[i - 1].psdMs2PerHz + bins[i].psdMs2PerHz) * df
        }
    }
    return area
}

// ── 8. Short-Term Fractal Scaling DFA alpha1 (Peng 1995 / Gronwald 2020) ────────────────────

data class DfaScalePoint(
    val boxSize: Int,
    val fluctuation: Double,
)

data class DfaAlpha1Summary(
    val state: CardState,
    val pooledBeats: Int,
    val runCount: Int,
    val alpha1: Double?,
    val rSquared: Double?,
    val regime: String?, // "anti-correlated" | "above aerobic threshold" | "fractal correlated" | "over-correlated" | null
    val scales: List<DfaScalePoint>,
)

internal const val DFA_MIN_BOX = 4
internal const val DFA_MAX_BOX = 16
internal const val DFA_MIN_POOLED_BEATS = 64
internal const val DFA_MAX_BEATS_CAP = 600

/**
 * Computes short-term Detrended Fluctuation Analysis (`DFA alpha1`, box sizes `n = 4..16` beats)
 * using linear local detrending across forward and backward windows inside each ectopic-clean
 * contiguous run of at least 16 beats (never bridging inter-session gaps).
 */
fun computeDfaAlpha1(ctx: CardContext): DfaAlpha1Summary {
    val series = extractBeatSeries(ctx.events, ctx.ringClock, ctx.telemetry.ibiMs)
    return computeDfaAlpha1FromRuns(series.contiguousRuns)
}

fun computeDfaAlpha1(ibiMs: List<Double>): DfaAlpha1Summary {
    val series = extractBeatSeries(emptyList(), null, ibiMs)
    return computeDfaAlpha1FromRuns(series.contiguousRuns)
}

fun computeDfaAlpha1FromRuns(rawRuns: List<List<BeatPoint>>): DfaAlpha1Summary {
    val cleanRuns = splitRunsAtEctopicJumps(rawRuns, ECTOPIC_REL_THRESHOLD)
        .filter { it.size >= DFA_MAX_BOX }

    // Keep the most recent runs up to DFA_MAX_BEATS_CAP total beats.
    val selectedRuns = ArrayList<List<Double>>()
    var totalBeats = 0
    for (run in cleanRuns.asReversed()) {
        val remaining = DFA_MAX_BEATS_CAP - totalBeats
        if (remaining < DFA_MAX_BOX) break
        val slice = if (run.size <= remaining) run else run.takeLast(remaining)
        selectedRuns.add(slice.map { it.ibiMs })
        totalBeats += slice.size
    }
    selectedRuns.reverse()

    val state = CardState.gate("contiguous beats in 16+ beat bursts", have = totalBeats, need = DFA_MIN_POOLED_BEATS)
    if (totalBeats < DFA_MIN_POOLED_BEATS) {
        return DfaAlpha1Summary(
            state = state,
            pooledBeats = totalBeats,
            runCount = selectedRuns.size,
            alpha1 = null,
            rSquared = null,
            regime = null,
            scales = emptyList(),
        )
    }

    // Integrate each clean run independently around its own mean.
    val integratedRuns = selectedRuns.map { run ->
        val mean = run.sum() / run.size.toDouble()
        val y = DoubleArray(run.size)
        var acc = 0.0
        for (i in run.indices) {
            acc += (run[i] - mean)
            y[i] = acc
        }
        y
    }

    val scalePoints = ArrayList<DfaScalePoint>(DFA_MAX_BOX - DFA_MIN_BOX + 1)
    for (n in DFA_MIN_BOX..DFA_MAX_BOX) {
        val meanJ = (n - 1) / 2.0
        val sJJ = n.toDouble() * (n.toDouble() * n.toDouble() - 1.0) / 12.0
        var sumSqResid = 0.0
        var sampleCount = 0L

        for (y in integratedRuns) {
            val len = y.size
            val numBoxes = len / n
            if (numBoxes <= 0) continue

            // Forward non-overlapping boxes
            for (b in 0 until numBoxes) {
                sumSqResid += linearDetrendBoxSsr(y, b * n, n, meanJ, sJJ)
                sampleCount += n.toLong()
            }
            // Backward non-overlapping boxes (avoids discarding tail beats)
            val tailOffset = len - numBoxes * n
            for (b in 0 until numBoxes) {
                sumSqResid += linearDetrendBoxSsr(y, tailOffset + b * n, n, meanJ, sJJ)
                sampleCount += n.toLong()
            }
        }

        if (sampleCount > 0L) {
            val fN = sqrt(sumSqResid / sampleCount.toDouble())
            if (fN.isFinite() && fN > 1e-12) {
                scalePoints.add(DfaScalePoint(boxSize = n, fluctuation = fN))
            }
        }
    }

    if (scalePoints.size < 4) {
        return DfaAlpha1Summary(
            state = state,
            pooledBeats = totalBeats,
            runCount = selectedRuns.size,
            alpha1 = null,
            rSquared = null,
            regime = null,
            scales = scalePoints,
        )
    }

    // OLS regression of ln(F(n)) on ln(n).
    val xs = DoubleArray(scalePoints.size) { ln(scalePoints[it].boxSize.toDouble()) }
    val ys = DoubleArray(scalePoints.size) { ln(scalePoints[it].fluctuation) }
    val meanX = xs.sum() / xs.size.toDouble()
    val meanY = ys.sum() / ys.size.toDouble()
    var sXX = 0.0
    var sXY = 0.0
    var sYY = 0.0
    for (i in xs.indices) {
        val dx = xs[i] - meanX
        val dy = ys[i] - meanY
        sXX += dx * dx
        sXY += dx * dy
        sYY += dy * dy
    }

    val alpha1 = if (sXX > 1e-12) (sXY / sXX).takeIf { it.isFinite() } else null
    val rSquared = if (sXX > 1e-12 && sYY > 1e-12) {
        val r = sXY / sqrt(sXX * sYY)
        (r * r).coerceIn(0.0, 1.0).takeIf { it.isFinite() }
    } else {
        null
    }

    val regime = alpha1?.let {
        when {
            it < 0.50 -> "anti-correlated"
            it < 0.75 -> "above aerobic threshold"
            it <= 1.15 -> "fractal correlated"
            else -> "over-correlated"
        }
    }

    return DfaAlpha1Summary(
        state = state,
        pooledBeats = totalBeats,
        runCount = selectedRuns.size,
        alpha1 = alpha1,
        rSquared = rSquared,
        regime = regime,
        scales = scalePoints,
    )
}

private fun linearDetrendBoxSsr(
    y: DoubleArray,
    start: Int,
    n: Int,
    meanJ: Double,
    sJJ: Double,
): Double {
    var sumY = 0.0
    for (j in 0 until n) sumY += y[start + j]
    val meanY = sumY / n.toDouble()

    var sJY = 0.0
    for (j in 0 until n) {
        sJY += (j - meanJ) * (y[start + j] - meanY)
    }
    val slope = sJY / sJJ
    val intercept = meanY - slope * meanJ

    var ssr = 0.0
    for (j in 0 until n) {
        val resid = y[start + j] - (intercept + slope * j)
        ssr += resid * resid
    }
    return ssr
}

// ── 9. Vagal Deceleration & Acceleration Capacity via PRSA (Bauer et al. 2006, The Lancet) ──

data class PrsaWaveformPoint(
    val beatOffset: Int,       // -4 .. +4 relative to anchor beat 0
    val decelDeltaMs: Double?, // Mean RR[i+j] - RR[i-1] around deceleration anchors
    val accelDeltaMs: Double?, // Mean RR[i+j] - RR[i-1] around acceleration anchors
)

data class PrsaCapacitySummary(
    val state: CardState,
    val beatCount: Int,
    val decelerationAnchorCount: Int,
    val accelerationAnchorCount: Int,
    val decelerationCapacityMs: Double?, // Bauer DC > 0 (vagal braking strength, ms)
    val accelerationCapacityMs: Double?, // Bauer AC < 0 (sympathetic acceleration, ms)
    val dcAcRatio: Double?,              // DC / |AC| symmetry ratio
    val vagalBand: String?,              // "strong vagal braking" | "moderate vagal braking" | "blunted braking" | null
    val waveform: List<PrsaWaveformPoint>,
)

internal const val PRSA_MIN_BEATS = 40
internal const val PRSA_MIN_ANCHORS = 5
private const val PRSA_WAVEFORM_RADIUS = 4

/**
 * Computes Phase-Rectified Signal Averaging Deceleration Capacity (`DC`) and Acceleration
 * Capacity (`AC`) per Bauer et al. (2006, *The Lancet*):
 * `DC = (X(0) + X(1) - X(-1) - X(-2)) / 4` over deceleration anchors (`RR[i] > RR[i-1]`),
 * guarding against ectopic jumps (> 20%) around each 4-beat anchor window.
 */
fun computePrsaCapacity(ctx: CardContext): PrsaCapacitySummary {
    val series = extractBeatSeries(ctx.events, ctx.ringClock, ctx.telemetry.ibiMs)
    return computePrsaCapacityFromRuns(series.contiguousRuns)
}

fun computePrsaCapacity(ibiMs: List<Double>): PrsaCapacitySummary {
    val series = extractBeatSeries(emptyList(), null, ibiMs)
    return computePrsaCapacityFromRuns(series.contiguousRuns)
}

fun computePrsaCapacityFromRuns(contiguousRuns: List<List<BeatPoint>>): PrsaCapacitySummary {
    val eligibleRuns = contiguousRuns.filter { it.size >= 4 }
    val totalContiguousBeats = eligibleRuns.sumOf { it.size }

    var dcSum = 0.0
    var dcCount = 0
    var acSum = 0.0
    var acCount = 0

    val span = PRSA_WAVEFORM_RADIUS * 2 + 1
    val dcWaveSum = DoubleArray(span)
    val dcWaveCnt = IntArray(span)
    val acWaveSum = DoubleArray(span)
    val acWaveCnt = IntArray(span)

    for (run in eligibleRuns) {
        val m = run.size
        for (i in 2..(m - 2)) {
            val rM2 = run[i - 2].ibiMs
            val rM1 = run[i - 1].ibiMs
            val r0 = run[i].ibiMs
            val rP1 = run[i + 1].ibiMs

            // Reject anchors whose 4-beat stencil crosses an ectopic jump (> 20%).
            if (abs(rM1 - rM2) / rM2 > ECTOPIC_REL_THRESHOLD) continue
            if (abs(r0 - rM1) / rM1 > ECTOPIC_REL_THRESHOLD) continue
            if (abs(rP1 - r0) / r0 > ECTOPIC_REL_THRESHOLD) continue

            val contrib = (r0 + rP1 - rM1 - rM2) / 4.0
            when {
                r0 > rM1 -> {
                    dcSum += contrib
                    dcCount++
                    accumulatePrsaWaveform(run, i, rM1, dcWaveSum, dcWaveCnt)
                }
                r0 < rM1 -> {
                    acSum += contrib
                    acCount++
                    accumulatePrsaWaveform(run, i, rM1, acWaveSum, acWaveCnt)
                }
            }
        }
    }

    val minAnchors = min(dcCount, acCount)
    val state = when {
        totalContiguousBeats < PRSA_MIN_BEATS -> CardState.gate(
            "contiguous beats for PRSA",
            have = totalContiguousBeats,
            need = PRSA_MIN_BEATS,
        )
        minAnchors < PRSA_MIN_ANCHORS -> CardState.gate(
            "deceleration and acceleration anchors",
            have = minAnchors,
            need = PRSA_MIN_ANCHORS,
        )
        else -> CardState.Ready
    }

    if (state !is CardState.Ready) {
        return PrsaCapacitySummary(
            state = state,
            beatCount = totalContiguousBeats,
            decelerationAnchorCount = dcCount,
            accelerationAnchorCount = acCount,
            decelerationCapacityMs = null,
            accelerationCapacityMs = null,
            dcAcRatio = null,
            vagalBand = null,
            waveform = emptyList(),
        )
    }

    val dc = dcSum / dcCount.toDouble()
    val ac = acSum / acCount.toDouble()
    val ratio = if (abs(ac) > 1e-9) dc / abs(ac) else null
    val vagalBand = when {
        dc > 4.5 -> "strong vagal braking"
        dc > 2.5 -> "moderate vagal braking"
        else -> "blunted braking"
    }

    val waveform = (-PRSA_WAVEFORM_RADIUS..PRSA_WAVEFORM_RADIUS).map { offset ->
        val idx = offset + PRSA_WAVEFORM_RADIUS
        PrsaWaveformPoint(
            beatOffset = offset,
            decelDeltaMs = if (dcWaveCnt[idx] > 0) dcWaveSum[idx] / dcWaveCnt[idx] else null,
            accelDeltaMs = if (acWaveCnt[idx] > 0) acWaveSum[idx] / acWaveCnt[idx] else null,
        )
    }

    return PrsaCapacitySummary(
        state = state,
        beatCount = totalContiguousBeats,
        decelerationAnchorCount = dcCount,
        accelerationAnchorCount = acCount,
        decelerationCapacityMs = dc,
        accelerationCapacityMs = ac,
        dcAcRatio = ratio,
        vagalBand = vagalBand,
        waveform = waveform,
    )
}

private fun accumulatePrsaWaveform(
    run: List<BeatPoint>,
    anchorIdx: Int,
    refMs: Double,
    sumArr: DoubleArray,
    cntArr: IntArray,
) {
    for (offset in -PRSA_WAVEFORM_RADIUS..PRSA_WAVEFORM_RADIUS) {
        val pos = anchorIdx + offset
        if (pos in run.indices) {
            val v = run[pos].ibiMs
            if (abs(v - refMs) / refMs <= 0.30) {
                val idx = offset + PRSA_WAVEFORM_RADIUS
                sumArr[idx] += (v - refMs)
                cntArr[idx]++
            }
        }
    }
}
