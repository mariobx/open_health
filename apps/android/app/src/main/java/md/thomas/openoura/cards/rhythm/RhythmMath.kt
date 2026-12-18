package md.thomas.openoura.cards.rhythm

import md.thomas.openoura.aggregations.CosinorFit
import md.thomas.openoura.aggregations.fitCosinor24h
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM circular statistics, clock formatting, sleep episode parsing, and general
 * cosinor math shared across Rhythm domain engines. Zero Android or Compose imports.
 */

internal const val HOURS_PER_DAY = 24
internal const val MINUTES_PER_DAY = 1440
internal const val BINS_15MIN_PER_DAY = 96
internal const val OMEGA_24H = 2.0 * PI / 24.0
internal const val PRIMARY_SLEEP_MIN_MINUTES = 180L
internal const val MIN_SLEEP_EPISODE_MINUTES = 30L

/** Circular summary of clock-hour angles (Batschelet 1981). */
data class CircularHourStats(
    val count: Int,
    val meanHour: Double?,
    val resultantLengthR: Double,
    val circularSdHours: Double?,
)

/**
 * Computes circular mean clock hour, mean resultant vector length R in [0, 1], and
 * Batschelet circular standard deviation `s = (24 / 2pi) * sqrt(-2 * ln(R))` in hours.
 */
fun computeCircularHourStats(hours: List<Double>): CircularHourStats {
    val valid = hours.filter { it.isFinite() }.map(::wrapClockHour)
    if (valid.isEmpty()) {
        return CircularHourStats(count = 0, meanHour = null, resultantLengthR = 0.0, circularSdHours = null)
    }

    var sumCos = 0.0
    var sumSin = 0.0
    for (h in valid) {
        val theta = OMEGA_24H * h
        sumCos += cos(theta)
        sumSin += sin(theta)
    }
    val c = sumCos / valid.size
    val s = sumSin / valid.size
    val r = sqrt(c * c + s * s).coerceIn(0.0, 1.0)

    val meanHour = if (r > 1e-9) {
        var phi = atan2(s, c)
        if (phi < 0.0) phi += 2.0 * PI
        wrapClockHour((phi / (2.0 * PI)) * 24.0)
    } else {
        null
    }

    val sdHours = when {
        valid.size < 2 -> 0.0
        r >= 1.0 - 1e-12 -> 0.0
        r <= 1e-9 -> null
        else -> ((24.0 / (2.0 * PI)) * sqrt(-2.0 * ln(r))).takeIf { it.isFinite() }
    }

    return CircularHourStats(
        count = valid.size,
        meanHour = meanHour,
        resultantLengthR = r,
        circularSdHours = sdHours,
    )
}

/**
 * Signed shortest circular difference `(toHour - fromHour)` in `(-12.0, +12.0]` hours.
 * Positive means [toHour] occurs later on the 24-hour clock than [fromHour].
 */
fun signedCircularDiffHours(fromHour: Double, toHour: Double): Double {
    var d = wrapClockHour(toHour) - wrapClockHour(fromHour)
    while (d <= -12.0) d += 24.0
    while (d > 12.0) d -= 24.0
    return if (abs(d) < 1e-12) 0.0 else d
}

/** Forward elapsed clock hours from [fromHour] to [toHour] in `[0.0, 24.0)`. */
fun forwardClockDiffHours(fromHour: Double, toHour: Double): Double =
    wrapClockHour(toHour - fromHour)

/**
 * Shifts a wall-clock hour relative to 12:00 noon (`[0.0, 24.0)` where `0.0` is 12:00,
 * `12.0` is 00:00, `15.0` is 03:00, `18.0` is 06:00) so overnight sleep clocks stay contiguous.
 */
fun toNoonShiftedHour(clockHour: Double): Double = wrapClockHour(clockHour - 12.0)

/** Converts a noon-shifted hour back into standard wall-clock `[0.0, 24.0)`. */
fun fromNoonShiftedHour(noonShiftedHour: Double): Double = wrapClockHour(noonShiftedHour + 12.0)

/** Formats a decimal clock hour in `[0, 24)` as `"HH:MM"`. */
fun formatClockHm(hour: Double?): String {
    if (hour == null || !hour.isFinite()) return "--:--"
    val totalMin = (wrapClockHour(hour) * 60.0).roundToInt() % MINUTES_PER_DAY
    return "%02d:%02d".format(totalMin / 60, totalMin % 60)
}

/** Formats a whole clock hour `0..23` as `"HH:00"`. */
fun formatWholeHour(hour: Int?): String {
    if (hour == null || hour !in 0..23) return "--:--"
    return "%02d:00".format(hour)
}

/** Formats a signed duration in minutes as `"+45m"`, `"-1h 15m"`, or `"0m"`. */
fun formatSignedMinutes(minutes: Double?): String {
    if (minutes == null || !minutes.isFinite()) return "--"
    val rounded = minutes.roundToInt()
    if (rounded == 0) return "0m"
    val sign = if (rounded > 0) "+" else "-"
    val mag = abs(rounded)
    return if (mag >= 60) "$sign${mag / 60}h ${"%02d".format(mag % 60)}m" else "$sign${mag}m"
}

/** Formats an unsigned duration in minutes as `"45m"` or `"1h 15m"`. */
fun formatUnsignedMinutes(minutes: Double?): String {
    if (minutes == null || !minutes.isFinite()) return "--"
    val mag = abs(minutes).roundToInt()
    return if (mag >= 60) "${mag / 60}h ${"%02d".format(mag % 60)}m" else "${mag}m"
}

/** Formats a signed temperature delta in °F (input already in °F delta). */
fun formatSignedDeltaF(deltaF: Double?, decimals: Int = 1): String {
    if (deltaF == null || !deltaF.isFinite()) return "--"
    val normalized = if (abs(deltaF) < 1e-9) 0.0 else deltaF
    val sign = if (normalized >= 0.0) "+" else "-"
    return "$sign%.${decimals}f°F".format(abs(normalized))
}

/** Grammar-safe `CardState.gate` choosing singular vs plural unit text cleanly. */
fun rhythmGate(singular: String, plural: String, have: Int, need: Int): CardState {
    val safeHave = have.coerceAtLeast(0)
    val remaining = (need - safeHave).coerceAtLeast(0)
    val label = if (remaining == 1) singular else plural
    return CardState.gate(label, safeHave, need)
}

/** Exact arithmetic mean over finite values, or null if empty. */
internal fun meanFinite(values: List<Double>): Double? {
    var sum = 0.0
    var count = 0
    for (v in values) {
        if (v.isFinite()) {
            sum += v
            count++
        }
    }
    return if (count > 0) sum / count else null
}

/** Exact median over finite values, or null if empty. */
internal fun medianFinite(values: List<Double>): Double? {
    val clean = values.filter { it.isFinite() }.sorted()
    if (clean.isEmpty()) return null
    val mid = clean.size / 2
    return if (clean.size % 2 == 0) (clean[mid - 1] + clean[mid]) / 2.0 else clean[mid]
}

/** Hyndman-Fan R-7 linear-interpolated quantile over finite values. */
internal fun quantileR7Finite(values: List<Double>, p: Double): Double? {
    val sorted = values.filter { it.isFinite() }.sorted()
    if (sorted.isEmpty()) return null
    if (sorted.size == 1) return sorted[0]
    val clamped = p.coerceIn(0.0, 1.0)
    val h = clamped * (sorted.size - 1)
    val lo = floor(h).toInt().coerceIn(0, sorted.size - 1)
    val hi = min(lo + 1, sorted.size - 1)
    val frac = h - lo
    return sorted[lo] + frac * (sorted[hi] - sorted[lo])
}

/** Strictly parses ISO `YYYY-MM-DD` date without timezone conversion. */
internal fun parseIsoDate(raw: String?): LocalDate? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split("-")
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

/** Parses `"HH:MM"` into minutes since midnight (`0..1439`). */
internal fun parseClockMinutesStrict(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split(":")
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h * 60 + m
}

/**
 * Exact 24-hour general least-squares cosinor fit supporting incomplete clocks (Refinetti 2007).
 *
 * When all 24 clock hours `0..23` are present, delegates directly to [fitCosinor24h].
 * Otherwise solves the exact 3x3 normal equations for `y(t) = M + beta*cos(wt) + gamma*sin(wt)`.
 * Returns null if fewer than 3 points, non-finite inputs, or singular design matrix.
 */
fun fitGeneralCosinor24h(hourlyObservations: Map<Int, Double>): CosinorFit? {
    val clean = hourlyObservations
        .filter { (h, v) -> h in 0 until HOURS_PER_DAY && v.isFinite() }
    if (clean.size < 3) return null

    if (clean.size == HOURS_PER_DAY) {
        val full = List(HOURS_PER_DAY) { h -> clean.getValue(h) }
        return fitCosinor24h(full)
    }

    val n = clean.size.toDouble()
    var sumC = 0.0
    var sumS = 0.0
    var sumCC = 0.0
    var sumSS = 0.0
    var sumCS = 0.0
    var sumY = 0.0
    var sumYC = 0.0
    var sumYS = 0.0

    for ((h, y) in clean) {
        val angle = OMEGA_24H * h
        val c = cos(angle)
        val s = sin(angle)
        sumC += c
        sumS += s
        sumCC += c * c
        sumSS += s * s
        sumCS += c * s
        sumY += y
        sumYC += y * c
        sumYS += y * s
    }

    val coeffs = solve3x3(
        a00 = n, a01 = sumC, a02 = sumS, b0 = sumY,
        a10 = sumC, a11 = sumCC, a12 = sumCS, b1 = sumYC,
        a20 = sumS, a21 = sumCS, a22 = sumSS, b2 = sumYS,
    ) ?: return null

    val mesor = coeffs[0]
    val beta = coeffs[1]
    val gamma = coeffs[2]
    if (!mesor.isFinite() || !beta.isFinite() || !gamma.isFinite()) return null

    val amplitude = sqrt(beta * beta + gamma * gamma)
    var phiRad = atan2(gamma, beta)
    if (phiRad < 0.0) phiRad += 2.0 * PI
    val acrophaseHour = wrapClockHour((phiRad / (2.0 * PI)) * 24.0)

    val fitted = List(HOURS_PER_DAY) { h ->
        val angle = OMEGA_24H * h
        mesor + beta * cos(angle) + gamma * sin(angle)
    }

    val meanY = sumY / n
    var ssTot = 0.0
    var ssRes = 0.0
    for ((h, y) in clean) {
        val dy = y - meanY
        val err = y - fitted[h]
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

/** Solves a 3x3 linear system using Gaussian elimination with partial pivoting. */
private fun solve3x3(
    a00: Double, a01: Double, a02: Double, b0: Double,
    a10: Double, a11: Double, a12: Double, b1: Double,
    a20: Double, a21: Double, a22: Double, b2: Double,
): DoubleArray? {
    val m = arrayOf(
        doubleArrayOf(a00, a01, a02, b0),
        doubleArrayOf(a10, a11, a12, b1),
        doubleArrayOf(a20, a21, a22, b2),
    )

    for (col in 0..2) {
        var pivotRow = col
        var pivotVal = abs(m[col][col])
        for (row in (col + 1)..2) {
            val cand = abs(m[row][col])
            if (cand > pivotVal) {
                pivotVal = cand
                pivotRow = row
            }
        }
        if (pivotVal < 1e-9) return null
        if (pivotRow != col) {
            val tmp = m[col]
            m[col] = m[pivotRow]
            m[pivotRow] = tmp
        }
        val diag = m[col][col]
        for (row in (col + 1)..2) {
            val factor = m[row][col] / diag
            for (k in col..3) {
                m[row][k] -= factor * m[col][k]
            }
        }
    }

    val x = DoubleArray(3)
    for (row in 2 downTo 0) {
        var rhs = m[row][3]
        for (k in (row + 1)..2) rhs -= m[row][k] * x[k]
        val diag = m[row][row]
        if (abs(diag) < 1e-9) return null
        x[row] = rhs / diag
    }
    return x
}

/** Parsed primary overnight sleep episode keyed to its wake calendar date. */
internal data class RhythmSleepEpisode(
    val wakeDate: LocalDate,
    val startEpochMin: Long,
    val endEpochMin: Long,
    val durationHours: Double,
    val onsetClockHour: Double,
    val offsetClockHour: Double,
    val midpointClockHour: Double,
    val onsetNoonShifted: Double,
    val offsetNoonShifted: Double,
    val midpointNoonShifted: Double,
    val night: NightRow,
)

/**
 * Extracts one primary sleep episode (`>= 3h`, longest wins per wake calendar date) from
 * [Summary.nights], preserving exact cross-midnight onset/midpoint/wake arithmetic.
 */
internal fun extractPrimarySleepEpisodes(summary: Summary): List<RhythmSleepEpisode> {
    val bestByWakeDate = LinkedHashMap<LocalDate, RhythmSleepEpisode>()

    for (night in summary.nights) {
        val onsetDate = parseIsoDate(night.ymd) ?: continue
        val startMin = parseClockMinutesStrict(night.start) ?: continue
        val endMin = parseClockMinutesStrict(night.end) ?: continue

        val onsetDayEpoch = onsetDate.toEpochDay()
        val startEpochMin = onsetDayEpoch * MINUTES_PER_DAY.toLong() + startMin
        val finiteInBedH = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
        val endEpochMin = when {
            endMin < startMin -> (onsetDayEpoch + 1L) * MINUTES_PER_DAY.toLong() + endMin
            endMin == startMin && finiteInBedH != null ->
                startEpochMin + (finiteInBedH * 60.0).roundToLong()
            else -> onsetDayEpoch * MINUTES_PER_DAY.toLong() + endMin
        }
        val durationMin = endEpochMin - startEpochMin
        if (durationMin < PRIMARY_SLEEP_MIN_MINUTES || durationMin > MINUTES_PER_DAY.toLong()) continue

        val wakeDate = LocalDate.ofEpochDay(Math.floorDiv(endEpochMin, MINUTES_PER_DAY.toLong()))
        val midpointEpochMin = (startEpochMin + endEpochMin) / 2.0
        val onsetClock = startMin / 60.0
        val offsetClock = endMin / 60.0
        val midpointClock = wrapClockHour(((midpointEpochMin % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY / 60.0)

        val onsetNoon = toNoonShiftedHour(onsetClock)
        val durationHours = durationMin / 60.0
        val midpointNoon = onsetNoon + durationHours / 2.0
        val offsetNoon = onsetNoon + durationHours

        val ep = RhythmSleepEpisode(
            wakeDate = wakeDate,
            startEpochMin = startEpochMin,
            endEpochMin = endEpochMin,
            durationHours = durationHours,
            onsetClockHour = onsetClock,
            offsetClockHour = offsetClock,
            midpointClockHour = midpointClock,
            onsetNoonShifted = onsetNoon,
            offsetNoonShifted = offsetNoon,
            midpointNoonShifted = midpointNoon,
            night = night,
        )

        val prev = bestByWakeDate[wakeDate]
        if (prev == null || ep.durationHours > prev.durationHours) {
            bestByWakeDate[wakeDate] = ep
        }
    }

    return bestByWakeDate.values.sortedBy { it.wakeDate }
}

/**
 * Extracts validated complete 24-hour hourly MET vectors (one per calendar day, sorted oldest first)
 * from [Summary.activityProfile], matching [md.thomas.openoura.aggregations.computeCircadianBiomarkers].
 */
internal data class HourlyMetDay(
    val date: LocalDate?,
    val dateStr: String,
    val hours: List<Double>, // length 24
)

internal fun extractCompleteHourlyMetDays(summary: Summary): List<HourlyMetDay> {
    val rows = ArrayList<HourlyMetDay>()
    for (dayStr in summary.activityProfile.keys.sorted()) {
        val raw = summary.activityProfile[dayStr] ?: continue
        if (raw.size < HOURS_PER_DAY) continue
        val sums = DoubleArray(HOURS_PER_DAY)
        val counts = IntArray(HOURS_PER_DAY)
        for (i in raw.indices) {
            val v = raw[i]
            if (!v.isFinite() || v < 0.0) continue
            val h = ((i.toDouble() / raw.size) * HOURS_PER_DAY).toInt().coerceIn(0, HOURS_PER_DAY - 1)
            sums[h] += v
            counts[h]++
        }
        if (counts.any { it == 0 }) continue
        val hourly = List(HOURS_PER_DAY) { h -> sums[h] / counts[h] }
        rows.add(HourlyMetDay(parseIsoDate(dayStr), dayStr, hourly))
    }
    return rows
}
