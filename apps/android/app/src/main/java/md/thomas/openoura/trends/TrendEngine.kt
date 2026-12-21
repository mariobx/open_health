package md.thomas.openoura.trends

import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Sleep
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.data.VitalKind
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean-room, evidence-bounded independent data aggregation & analytical engine.
 *
 * Pure JVM/Kotlin with ZERO Android UI dependencies so JVM unit tests run fast and
 * deterministically. Every component distinguishes:
 * - **Confirmed presentation/adapter invariants**: stored local-day preservation, omission of
 *   missing/invalid records (never fabricating zeros), explicit 1..100 score filtering, exact
 *   coordinate normalization, exact IEEE-754 float32 sleep-regularity display conversion,
 *   Catmull–Rom cubic Bézier geometry, and polarity-aware discovery mapping.
 * - **Independent analytical choices**: prior-only causal rolling median + MAD + robust-z,
 *   prior P25–P75 quantile reference band, gap-preserving run splitting, and explicit selectable
 *   multi-session sleep reduction policies.
 */

// ── 1. Canonical Point & Provenance Model ────────────────────────────────────────────────────

/** Origin and epistemic class of a plotted datum or guide. */
enum class DataProvenance(val label: String) {
    MEASURED_STORED("Measured"),
    STORED_DERIVED("Stored derived"),
    LOCALLY_DERIVED("Locally derived"),
    MODEL_DERIVED("Model derived"),
    IMPUTED("Imputed"),
    GEOMETRIC_GUIDE("Geometric guide"),
}

/** Data-quality classification attached to each canonical daily point. */
enum class QualityStatus {
    VALID,
    PARTIAL,
    LOW_CONFIDENCE,
    EXCLUDED,
}

/**
 * Canonical daily observation keyed by its stored [localDay].
 *
 * Stored [localDay] is preserved directly without shifting through a plotting timezone.
 */
data class DailyPoint(
    val metricId: String,
    val localDay: LocalDate,
    val value: Double,
    val unit: String,
    val sourceRecordIds: List<String> = emptyList(),
    val qualityStatus: QualityStatus = QualityStatus.VALID,
    val eligibility: Boolean = true,
    val provenance: DataProvenance = DataProvenance.MEASURED_STORED,
    val partialDay: Boolean = false,
    val aggregationVersion: String = "independent-v1",
)

/** Conflict policy when multiple one-record entries map to the same stored [LocalDate]. */
enum class DuplicateDayPolicy {
    LAST_WINS,
    FIRST_WINS,
    MAX_VALUE,
}

/**
 * Strictly parses a stored ISO-8601 `YYYY-MM-DD` local day without timezone conversion.
 * Returns `null` on blank, malformed, or calendar-invalid dates (e.g. `2024-02-30`).
 */
fun parseStoredLocalDay(raw: String?): LocalDate? {
    val trimmed = raw?.trim()
    if (trimmed.isNullOrEmpty()) return null
    return try {
        LocalDate.parse(trimmed)
    } catch (_: DateTimeParseException) {
        null
    }
}

/**
 * Resolves the wake calendar date of a [NightRow] using its stored `ymd` and wall-clock
 * `start`/`end` strings (mirroring `Summary.wakeYmd` without shifting by plotting timezone).
 */
fun wakeDayForNight(night: NightRow): LocalDate? {
    val base = parseStoredLocalDay(night.ymd) ?: return null
    val s = night.start
    val e = night.end
    if (s == null || e == null || e >= s) return base
    return base.plusDays(1)
}

// ── 2. Simple One-Record & Specialized Adapters (Sections 6, 9 & 20.3) ───────────────────────

/**
 * Builds a deterministic, chronologically sorted map of [DailyPoint] from single-record daily
 * rows.
 *
 * Confirmed invariants:
 * - Null, non-finite, invalid-date, and validator-rejected entries are OMITTED (never mapped to 0).
 * - Stored `localDay` is preserved verbatim without timezone shifting.
 * - Duplicate days resolve deterministically according to [duplicatePolicy].
 */
fun <T> buildOneRecordSeries(
    records: List<T>,
    metricId: String,
    unit: String,
    daySelector: (T) -> String?,
    valueSelector: (T) -> Double?,
    idSelector: (T) -> String? = { null },
    validator: (Double) -> Boolean = { it.isFinite() },
    converter: (Double) -> Double = { it },
    provenance: DataProvenance = DataProvenance.MEASURED_STORED,
    duplicatePolicy: DuplicateDayPolicy = DuplicateDayPolicy.LAST_WINS,
): Map<LocalDate, DailyPoint> {
    val result = TreeMap<LocalDate, DailyPoint>()
    for (record in records) {
        val day = parseStoredLocalDay(daySelector(record)) ?: continue
        val raw = valueSelector(record) ?: continue
        if (!raw.isFinite() || !validator(raw)) continue
        val converted = converter(raw)
        if (!converted.isFinite()) continue
        val recId = idSelector(record)?.takeIf { it.isNotBlank() }
        val candidate = DailyPoint(
            metricId = metricId,
            localDay = day,
            value = converted,
            unit = unit,
            sourceRecordIds = listOfNotNull(recId),
            provenance = provenance,
        )
        val existing = result[day]
        if (existing == null) {
            result[day] = candidate
        } else {
            when (duplicatePolicy) {
                DuplicateDayPolicy.LAST_WINS -> result[day] = candidate
                DuplicateDayPolicy.FIRST_WINS -> Unit
                DuplicateDayPolicy.MAX_VALUE -> {
                    if (candidate.value > existing.value) {
                        result[day] = candidate
                    }
                }
            }
        }
    }
    return result
}

/**
 * Adapter for stored nightly average HRV (RMSSD, ms).
 *
 * Strictly rejects `null`, non-finite, and non-positive (`<= 0.0`) values; positive observations
 * are preserved unchanged.
 */
fun <T> buildStoredAverageHrvSeries(
    records: List<T>,
    daySelector: (T) -> String?,
    hrvSelector: (T) -> Double?,
    idSelector: (T) -> String? = { null },
    duplicatePolicy: DuplicateDayPolicy = DuplicateDayPolicy.LAST_WINS,
): Map<LocalDate, DailyPoint> = buildOneRecordSeries(
    records = records,
    metricId = TrendMetric.HRV.id,
    unit = "ms",
    daySelector = daySelector,
    valueSelector = hrvSelector,
    idSelector = idSelector,
    validator = { it.isFinite() && it > 0.0 },
    converter = { it },
    provenance = DataProvenance.STORED_DERIVED,
    duplicatePolicy = duplicatePolicy,
)

/**
 * Adapter for stored integer scores strictly bounded to the inclusive domain `1..100`.
 *
 * Rejects `null`, non-finite numbers, `0`, negatives, and values `> 100`. Preserves exact stored
 * integer values without rescaling or rounding away stored semantics.
 */
fun <T> buildScoreSeries(
    records: List<T>,
    metricId: String,
    daySelector: (T) -> String?,
    scoreSelector: (T) -> Number?,
    idSelector: (T) -> String? = { null },
    provenance: DataProvenance = DataProvenance.STORED_DERIVED,
    duplicatePolicy: DuplicateDayPolicy = DuplicateDayPolicy.LAST_WINS,
): Map<LocalDate, Int> {
    // Keep metricId, idSelector, and provenance explicit in the adapter contract for traceability.
    @Suppress("UNUSED_EXPRESSION")
    metricId
    @Suppress("UNUSED_EXPRESSION")
    provenance

    val result = TreeMap<LocalDate, Int>()
    for (record in records) {
        val day = parseStoredLocalDay(daySelector(record)) ?: continue
        val num = scoreSelector(record) ?: continue
        val asDouble = num.toDouble()
        if (!asDouble.isFinite() || asDouble != kotlin.math.floor(asDouble) || asDouble < 1.0 || asDouble > 100.0) continue
        val intScore = asDouble.toInt()
        if (intScore !in 1..100) continue
        // Touch idSelector consistently so caller contracts behave identically across adapters.
        idSelector(record)
        val existing = result[day]
        if (existing == null) {
            result[day] = intScore
        } else {
            when (duplicatePolicy) {
                DuplicateDayPolicy.LAST_WINS -> result[day] = intScore
                DuplicateDayPolicy.FIRST_WINS -> Unit
                DuplicateDayPolicy.MAX_VALUE -> {
                    if (intScore > existing) result[day] = intScore
                }
            }
        }
    }
    return result
}

/**
 * Adapter for post-onset awake duration (WASO).
 *
 * Omits `null`, non-finite, and negative durations; converts minutes to seconds (`minutes * 60.0`)
 * with unit `"s"`, keyed strictly by the parent sleep record's stored local day.
 */
fun <T> buildPostOnsetAwakeSecondsSeries(
    records: List<T>,
    daySelector: (T) -> String?,
    awakeMinutesSelector: (T) -> Double?,
    idSelector: (T) -> String? = { null },
    duplicatePolicy: DuplicateDayPolicy = DuplicateDayPolicy.LAST_WINS,
): Map<LocalDate, DailyPoint> = buildOneRecordSeries(
    records = records,
    metricId = TrendMetric.POST_ONSET_AWAKE.id,
    unit = "s",
    daySelector = daySelector,
    valueSelector = awakeMinutesSelector,
    idSelector = idSelector,
    validator = { it.isFinite() && it >= 0.0 },
    converter = { it * 60.0 },
    provenance = DataProvenance.LOCALLY_DERIVED,
    duplicatePolicy = duplicatePolicy,
)

// ── 3. Multi-Record Daily Sleep Grouping & Selectable Reducers (Sections 7 & 20.6) ──────────

/** Normalized sleep session record for multi-session daily reduction. */
data class SleepSessionRecord(
    val id: String,
    val storedDay: String,
    val startEpochSec: Long?,
    val endEpochSec: Long?,
    val durationHours: Double?,
    val isMainCandidate: Boolean = true,
)

/**
 * Independent, user-selectable daily sleep reduction policy.
 *
 * Explicitly exposed to the user because multi-session sleep aggregation (merging naps vs
 * selecting main sleep alone) is an analytical policy choice rather than a hidden constant.
 */
enum class SleepDailyReducer(val label: String, val description: String) {
    OVERLAP_MERGED_SUM(
        label = "Combined (merged)",
        description = "Removes duplicate IDs, merges overlapping sleep intervals per day, and sums total hours",
    ),
    MAIN_SESSION_ONLY(
        label = "Main session only",
        description = "Uses the longest single sleep session assigned to each day",
    ),
}

/**
 * Groups multi-record inputs by stored [LocalDate] and invokes [reducer] **exactly once** per
 * stored day group.
 *
 * Omits days where [reducer] returns `null`, non-finite, or validator-rejected (`<= 0.0` by
 * default) results.
 */
fun <T> groupDailyRecords(
    records: List<T>,
    daySelector: (T) -> String?,
    reducer: (LocalDate, List<T>) -> Double?,
    metricId: String,
    unit: String,
    idSelector: (T) -> String? = { null },
    validator: (Double) -> Boolean = { it.isFinite() && it > 0.0 },
    provenance: DataProvenance = DataProvenance.LOCALLY_DERIVED,
): Map<LocalDate, DailyPoint> {
    val grouped = TreeMap<LocalDate, MutableList<T>>()
    for (record in records) {
        val day = parseStoredLocalDay(daySelector(record)) ?: continue
        grouped.getOrPut(day) { ArrayList() }.add(record)
    }

    val result = TreeMap<LocalDate, DailyPoint>()
    for ((day, dayRecords) in grouped) {
        val reduced = reducer(day, dayRecords) ?: continue
        if (!reduced.isFinite() || !validator(reduced)) continue
        val ids = dayRecords.mapNotNull { idSelector(it)?.takeIf { id -> id.isNotBlank() } }.distinct()
        result[day] = DailyPoint(
            metricId = metricId,
            localDay = day,
            value = reduced,
            unit = unit,
            sourceRecordIds = ids,
            provenance = provenance,
        )
    }
    return result
}

private fun sessionDurationHours(session: SleepSessionRecord): Double? {
    val s = session.startEpochSec
    val e = session.endEpochSec
    if (s != null && e != null && e > s) {
        return (e - s).toDouble() / 3600.0
    }
    return session.durationHours?.takeIf { it.isFinite() && it > 0.0 }
}

/**
 * Reduces all [SleepSessionRecord] entries assigned to a single local day under [policy].
 *
 * - Deduplicates identical non-blank `id`s (retaining the longest valid duration, or first on ties).
 * - [SleepDailyReducer.OVERLAP_MERGED_SUM]: sorts and merges overlapping `[startEpochSec, endEpochSec]`
 *   intervals (`end > start`) and sums `(mergedEnd - mergedStart) / 3600.0`, plus any positive
 *   `durationHours` on untimed sessions; returns `null` if total `<= 0.0`.
 * - [SleepDailyReducer.MAIN_SESSION_ONLY]: selects the maximum positive duration across main
 *   candidates (falling back to all unique sessions if none are flagged main); returns `null` if
 *   none positive.
 */
fun reduceSleepSessions(
    sessions: List<SleepSessionRecord>,
    policy: SleepDailyReducer,
): Double? {
    if (sessions.isEmpty()) return null

    // Deduplicate by non-blank ID, retaining the longest positive session (or first on tie).
    val deduped = LinkedHashMap<String, SleepSessionRecord>(sessions.size)
    sessions.forEachIndexed { index, session ->
        val key = session.id.takeIf { it.isNotBlank() } ?: "__anon_$index"
        val existing = deduped[key]
        if (existing == null) {
            deduped[key] = session
        } else {
            val prevDur = sessionDurationHours(existing) ?: 0.0
            val nextDur = sessionDurationHours(session) ?: 0.0
            if (nextDur > prevDur) {
                deduped[key] = session
            }
        }
    }
    val uniqueSessions = deduped.values.toList()

    return when (policy) {
        SleepDailyReducer.OVERLAP_MERGED_SUM -> {
            val intervals = ArrayList<Pair<Long, Long>>()
            var untimedHours = 0.0
            for (s in uniqueSessions) {
                val start = s.startEpochSec
                val end = s.endEpochSec
                if (start != null && end != null && end > start) {
                    intervals.add(start to end)
                } else {
                    val dur = s.durationHours
                    if (dur != null && dur.isFinite() && dur > 0.0) {
                        untimedHours += dur
                    }
                }
            }
            var timedHours = 0.0
            if (intervals.isNotEmpty()) {
                intervals.sortWith(compareBy<Pair<Long, Long>> { it.first }.thenBy { it.second })
                var curStart = intervals[0].first
                var curEnd = intervals[0].second
                for (i in 1 until intervals.size) {
                    val (nextStart, nextEnd) = intervals[i]
                    if (nextStart <= curEnd) {
                        if (nextEnd > curEnd) curEnd = nextEnd
                    } else {
                        timedHours += (curEnd - curStart).toDouble() / 3600.0
                        curStart = nextStart
                        curEnd = nextEnd
                    }
                }
                timedHours += (curEnd - curStart).toDouble() / 3600.0
            }
            val total = timedHours + untimedHours
            total.takeIf { it.isFinite() && it > 0.0 }
        }

        SleepDailyReducer.MAIN_SESSION_ONLY -> {
            val mainCandidates = uniqueSessions.filter { it.isMainCandidate }
            val pool = if (mainCandidates.any { (sessionDurationHours(it) ?: 0.0) > 0.0 }) {
                mainCandidates
            } else {
                uniqueSessions
            }
            pool.mapNotNull(::sessionDurationHours)
                .filter { it.isFinite() && it > 0.0 }
                .maxOrNull()
        }
    }
}

// ── 4. Time Ranges, Resolved Date Boundaries & Coverage (Sections 8, 20.4 & 21.6) ───────────

/** Selectable calendar lookback windows. */
enum class TrendTimeRange(val label: String, val shortLabel: String) {
    DAYS_7("7 days", "7D"),
    DAYS_30("30 days", "30D"),
    MONTHS_6("6 months", "6M"),
    YEAR_1("1 year", "1Y"),
    ALL("All time", "ALL"),
}

/** Explicit inclusive calendar date window `[startDate, endDate]`. */
data class DateWindow(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val inclusiveDays: Int,
)

/**
 * Resolves an inclusive calendar [DateWindow] ending on [anchorEndDate].
 *
 * Uses exact `java.time.LocalDate` calendar arithmetic so leap years (`2024-02-29` / `2025-02-28`)
 * and variable-length months resolve accurately.
 */
fun resolveWindow(
    range: TrendTimeRange,
    anchorEndDate: LocalDate,
    earliestAvailableDate: LocalDate?,
): DateWindow {
    val startDate = when (range) {
        TrendTimeRange.DAYS_7 -> anchorEndDate.minusDays(6)
        TrendTimeRange.DAYS_30 -> anchorEndDate.minusDays(29)
        TrendTimeRange.MONTHS_6 -> anchorEndDate.minusMonths(6).plusDays(1)
        TrendTimeRange.YEAR_1 -> anchorEndDate.minusYears(1).plusDays(1)
        TrendTimeRange.ALL -> {
            when {
                earliestAvailableDate == null -> anchorEndDate
                earliestAvailableDate.isAfter(anchorEndDate) -> anchorEndDate
                else -> earliestAvailableDate
            }
        }
    }
    val inclusiveDays = (ChronoUnit.DAYS.between(startDate, anchorEndDate) + 1L)
        .toInt()
        .coerceAtLeast(1)
    return DateWindow(
        startDate = startDate,
        endDate = anchorEndDate,
        inclusiveDays = inclusiveDays,
    )
}

/**
 * Coverage and observed-day summary statistics over a resolved [DateWindow].
 *
 * [observedDayMean] divides strictly by [observedDays]; missing days NEVER contribute zero.
 */
data class CoverageSummary(
    val observedDays: Int,
    val eligibleDays: Int,
    val coverageRatio: Double,
    val observedDayMean: Double?,
    val minObserved: Double?,
    val maxObserved: Double?,
)

/** Computes [CoverageSummary] over [window] without imputing missing days as zero. */
fun computeCoverage(
    window: DateWindow,
    pointsByDay: Map<LocalDate, DailyPoint>,
): CoverageSummary {
    val inWindow = pointsByDay.values.filter { pt ->
        !pt.localDay.isBefore(window.startDate) &&
            !pt.localDay.isAfter(window.endDate) &&
            pt.eligibility &&
            pt.qualityStatus != QualityStatus.EXCLUDED &&
            pt.value.isFinite()
    }
    val eligibleDays = window.inclusiveDays.coerceAtLeast(1)
    val observedDays = inWindow.size
    val coverageRatio = observedDays.toDouble() / eligibleDays.toDouble()
    val mean = if (inWindow.isEmpty()) null else inWindow.sumOf { it.value } / inWindow.size
    return CoverageSummary(
        observedDays = observedDays,
        eligibleDays = eligibleDays,
        coverageRatio = coverageRatio,
        observedDayMean = mean,
        minObserved = inWindow.minOfOrNull { it.value },
        maxObserved = inWindow.maxOfOrNull { it.value },
    )
}

// ── 5. Personal Rolling Baseline, Robust Variation & Reference Band (Sections 10, 14, 20.7–9)

/** Scale factor linking MAD to standard deviation under a normal distribution (`1 / Φ⁻¹(0.75)`). */
const val MAD_CONSISTENCY_FACTOR = 1.4826

/** Configuration for the independent causal rolling personal baseline. */
data class BaselineConfig(
    val windowDays: Int = 14,
    val minSamples: Int = 5,
    val lowerQuantile: Double = 0.25,
    val upperQuantile: Double = 0.75,
)

/**
 * Per-day rolling baseline and robust variation summary.
 *
 * All baseline statistics for [date] are computed strictly from prior days
 * `[date - windowDays, date - 1]` — zero same-day leakage.
 */
data class BaselinePoint(
    val date: LocalDate,
    val observed: Double?,
    val baselineMedian: Double?,
    val mad: Double?,
    val robustZ: Double?,
    val zeroSpread: Boolean,
    val lowerBand: Double?,
    val upperBand: Double?,
    val sampleCount: Int,
    val referenceKind: String,
    val provenance: DataProvenance,
)

/** Exact median of finite values; returns `null` if empty. */
fun exactMedian(values: List<Double>): Double? {
    val finite = values.filter { it.isFinite() }.sorted()
    if (finite.isEmpty()) return null
    val mid = finite.size / 2
    return if (finite.size % 2 == 0) {
        (finite[mid - 1] + finite[mid]) / 2.0
    } else {
        finite[mid]
    }
}

/**
 * Linear-interpolation empirical quantile over an already-sorted list of finite values
 * (`p in [0.0, 1.0]`).
 */
fun linearQuantile(sortedValues: List<Double>, q: Double): Double? {
    if (sortedValues.isEmpty() || !q.isFinite()) return null
    val p = q.coerceIn(0.0, 1.0)
    if (sortedValues.size == 1) return sortedValues[0]
    val idx = p * (sortedValues.size - 1)
    val lo = floor(idx).toInt().coerceIn(0, sortedValues.lastIndex)
    val hi = ceil(idx).toInt().coerceIn(0, sortedValues.lastIndex)
    return sortedValues[lo] + (sortedValues[hi] - sortedValues[lo]) * (idx - lo)
}

/**
 * Computes independent causal rolling personal baselines (`median`, `MAD`, `robustZ`, and
 * `P25–P75` reference band) for every calendar day inside [window].
 *
 * Critical invariants (Section 20.7–20.9):
 * - Day `d` uses ONLY eligible observations in `[d - windowDays, d - 1]` (strictly excluding `d`).
 * - Pulls prior history from [allPoints] even before `window.startDate` so early days in a
 *   narrow window retain full causal history when available.
 * - Requires `sampleCount >= config.minSamples`; otherwise baseline outputs are `null`.
 * - When `MAD == 0.0`, sets `zeroSpread = true` and `robustZ = null` (never divides by zero or
 *   emits `NaN`/`Infinity`).
 */
fun computePersonalBaselines(
    allPoints: Map<LocalDate, DailyPoint>,
    window: DateWindow,
    config: BaselineConfig = BaselineConfig(),
): List<BaselinePoint> {
    val lowerQ = if (config.lowerQuantile.isFinite()) config.lowerQuantile.coerceIn(0.0, 1.0) else 0.25
    val upperQ = if (config.upperQuantile.isFinite()) config.upperQuantile.coerceIn(0.0, 1.0) else 0.75
    val loPct = (lowerQ * 100.0).roundToInt()
    val hiPct = (upperQ * 100.0).roundToInt()
    val refKind = "Prior ${config.windowDays}d P$loPct to P$hiPct (independent)"

    val out = ArrayList<BaselinePoint>(window.inclusiveDays)
    var day = window.startDate
    while (!day.isAfter(window.endDate)) {
        val observed = allPoints[day]
            ?.takeIf { it.eligibility && it.qualityStatus != QualityStatus.EXCLUDED && it.value.isFinite() }
            ?.value

        // Strictly prior window: [day - windowDays, day - 1] — zero same-day leakage.
        val priorValues = ArrayList<Double>(config.windowDays)
        var cursor = day.minusDays(config.windowDays.toLong())
        val priorEnd = day.minusDays(1)
        while (!cursor.isAfter(priorEnd)) {
            val pt = allPoints[cursor]
            if (pt != null && pt.eligibility && pt.qualityStatus != QualityStatus.EXCLUDED && pt.value.isFinite()) {
                priorValues.add(pt.value)
            }
            cursor = cursor.plusDays(1)
        }

        val sampleCount = priorValues.size
        if (sampleCount < config.minSamples) {
            out.add(
                BaselinePoint(
                    date = day,
                    observed = observed,
                    baselineMedian = null,
                    mad = null,
                    robustZ = null,
                    zeroSpread = false,
                    lowerBand = null,
                    upperBand = null,
                    sampleCount = sampleCount,
                    referenceKind = refKind,
                    provenance = DataProvenance.LOCALLY_DERIVED,
                )
            )
        } else {
            val sorted = priorValues.sorted()
            val median = exactMedian(sorted)!!
            val absDeviations = sorted.map { abs(it - median) }.sorted()
            val mad = exactMedian(absDeviations)!!
            val zeroSpread = mad <= 0.0
            val robustZ = if (observed != null && !zeroSpread) {
                ((observed - median) / (MAD_CONSISTENCY_FACTOR * mad)).takeIf { it.isFinite() }
            } else {
                null
            }
            val lowerBand = linearQuantile(sorted, lowerQ)
            val upperBand = linearQuantile(sorted, upperQ)

            out.add(
                BaselinePoint(
                    date = day,
                    observed = observed,
                    baselineMedian = median,
                    mad = mad,
                    robustZ = robustZ,
                    zeroSpread = zeroSpread,
                    lowerBand = lowerBand,
                    upperBand = upperBand,
                    sampleCount = sampleCount,
                    referenceKind = refKind,
                    provenance = DataProvenance.LOCALLY_DERIVED,
                )
            )
        }
        day = day.plusDays(1)
    }
    return out
}

// ── 6. Coordinate Normalization (Section 12.1) ───────────────────────────────────────────────

/**
 * Maps a domain [value] to vertical screen pixels within `[0f, availableHeight]` (top = `upperBound`,
 * bottom = `lowerBound`).
 *
 * Exact formula: `((upperBound - value) * availableHeight) / (upperBound - lowerBound)`.
 * Deliberate degenerate-range guard returns `availableHeight / 2f` whenever bounds are non-finite
 * or collapsed (`|upperBound - lowerBound| <= 1e-12`) to prevent `NaN`/`Infinity`.
 */
fun normalizeY(
    value: Double,
    lowerBound: Double,
    upperBound: Double,
    availableHeight: Float,
): Float {
    if (!availableHeight.isFinite()) return 0f
    val span = upperBound - lowerBound
    if (!value.isFinite() || !lowerBound.isFinite() || !upperBound.isFinite() ||
        !span.isFinite() || abs(span) <= 1e-12
    ) {
        return availableHeight / 2f
    }
    val frac = (upperBound - value) / span
    val scaled = frac * availableHeight.toDouble()
    if (!scaled.isFinite()) return availableHeight / 2f
    return scaled.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()
}

// ── 7. Sleep-Regularity Display Converter (Section 12.2 — Exact IEEE-754 Float32) ───────────

/**
 * Confirmed piecewise display tiers for Sleep Regularity charting.
 *
 * Multipliers are exact IEEE-754 binary32 constants (`0x3fd55555` for `1.6666666f`,
 * `0x3ed55555` for `0.41666666f`). This conversion affects chart Y-coordinates ONLY — raw integer
 * scores remain unmodified for all displayed labels and analytics.
 */
enum class SleepRegularityRange(
    val minValue: Int,
    val maxValue: Int,
    val chartMax: Int,
    val multiplier: Float,
) {
    OPTIMAL(minValue = 85, maxValue = 100, chartMax = 100, multiplier = 1.6666666f),
    GOOD(minValue = 70, maxValue = 84, chartMax = 84, multiplier = 1.6666666f),
    FAIR(minValue = 60, maxValue = 69, chartMax = 69, multiplier = 2.5f),
    PAY_ATTENTION(minValue = 0, maxValue = 59, chartMax = 59, multiplier = 0.41666666f),
}

/**
 * Separates the immutable raw stored integer score from its piecewise-converted chart coordinate.
 */
data class DisplayConvertedScore(
    val rawScore: Int,
    val range: SleepRegularityRange,
    val chartCoordinateValue: Int,
)

/**
 * Exact IEEE-754 float32 + truncation display converter for Sleep Regularity chart coordinates.
 */
object SleepRegularityDisplayConverter {

    /** Returns the lower range's `chartMax` offset, or `0` for the bottom tier (`PAY_ATTENTION`). */
    fun nextRangeOffset(range: SleepRegularityRange): Int =
        SleepRegularityRange.entries.getOrNull(range.ordinal + 1)?.chartMax ?: 0

    /**
     * Converts [input] within [range] to its chart coordinate using exact IEEE-754 float32
     * multiplication followed by truncation toward zero (`toInt()`).
     */
    fun toChartValue(range: SleepRegularityRange, input: Int): Int {
        val scaled = ((input - range.minValue).toFloat() * range.multiplier).toInt()
        return scaled + nextRangeOffset(range)
    }

    /** Resolves the [SleepRegularityRange] containing [rawScore], or `null` if outside `0..100`. */
    fun rangeFor(rawScore: Int): SleepRegularityRange? =
        SleepRegularityRange.entries.firstOrNull { rawScore in it.minValue..it.maxValue }

    /** Produces a [DisplayConvertedScore] preserving [rawScore] separate from chart coordinates. */
    fun convert(rawScore: Int): DisplayConvertedScore? {
        val range = rangeFor(rawScore) ?: return null
        return DisplayConvertedScore(
            rawScore = rawScore,
            range = range,
            chartCoordinateValue = toChartValue(range, rawScore),
        )
    }
}

// ── 8. Catmull–Rom Cubic Bézier Curve Builder & Gap Splitting (Section 13) ───────────────────

/** Immutable 2D coordinate in plot space. */
data class Point2D(val x: Float, val y: Float)

/** Single cubic Bézier segment connecting [p0] → [p3] via control points [c1], [c2]. */
data class CubicSegment(
    val p0: Point2D,
    val c1: Point2D,
    val c2: Point2D,
    val p3: Point2D,
)

/**
 * Parameters for Catmull–Rom cubic Bézier interpolation.
 *
 * [clampControlPoints] defaults to `false` so exact algebraic equations (`C1 = P[i-1] + D[i-1]`,
 * `C2 = P[i] - D[i]`) are preserved for geometry testing; chart renderers may set it to `true`
 * (optionally with [clampMinY]/[clampMaxY]) to prevent curve overshoot outside plot bounds.
 */
data class BezierConfig(
    val intensity: Float = 0.25f,
    val clampControlPoints: Boolean = false,
    val clampMinY: Float? = null,
    val clampMaxY: Float? = null,
)

/**
 * Builds Catmull–Rom cubic Bézier segments connecting [points] in sequence.
 *
 * Pure geometric guide — never mutates [points]. Clamps `t = intensity.coerceIn(0.05f, 1.0f)`,
 * starts with `prevOffset = (0, 0)`, uses `P[n+1] = P[n]` at the final endpoint, and carries
 * `prevOffset = Di` across segments.
 */
fun buildCubicBezierSegments(
    points: List<Point2D>,
    config: BezierConfig = BezierConfig(),
): List<CubicSegment> {
    val clean = points.filter { it.x.isFinite() && it.y.isFinite() }
    if (clean.size < 2) return emptyList()
    val t = if (config.intensity.isFinite()) config.intensity.coerceIn(0.05f, 1.0f) else 0.25f
    var prevOffset = Point2D(0f, 0f)
    val segments = ArrayList<CubicSegment>(clean.size - 1)

    for (i in 1 until clean.size) {
        val pPrev = clean[i - 1]
        val pCurr = clean[i]
        val pNext = if (i + 1 < clean.size) clean[i + 1] else pCurr

        val di = Point2D(
            x = (t * (pNext.x - pPrev.x) / 2f).let { if (it.isFinite()) it else 0f },
            y = (t * (pNext.y - pPrev.y) / 2f).let { if (it.isFinite()) it else 0f },
        )
        var c1 = Point2D(
            x = (pPrev.x + prevOffset.x).let { if (it.isFinite()) it else pPrev.x },
            y = (pPrev.y + prevOffset.y).let { if (it.isFinite()) it else pPrev.y },
        )
        var c2 = Point2D(
            x = (pCurr.x - di.x).let { if (it.isFinite()) it else pCurr.x },
            y = (pCurr.y - di.y).let { if (it.isFinite()) it else pCurr.y },
        )

        if (config.clampControlPoints) {
            val rawLoY = config.clampMinY?.takeIf { it.isFinite() } ?: min(pPrev.y, pCurr.y)
            val rawHiY = config.clampMaxY?.takeIf { it.isFinite() } ?: max(pPrev.y, pCurr.y)
            val loY = min(rawLoY, rawHiY)
            val hiY = max(rawLoY, rawHiY)
            c1 = c1.copy(y = c1.y.coerceIn(loY, hiY))
            c2 = c2.copy(y = c2.y.coerceIn(loY, hiY))
        }

        segments.add(CubicSegment(p0 = pPrev, c1 = c1, c2 = c2, p3 = pCurr))
        prevOffset = di
    }
    return segments
}

/**
 * Splits date-keyed items into contiguous runs separated wherever the calendar gap between
 * adjacent items exceeds [maxGapDays] (default `1L`).
 *
 * Ensures missing days ALWAYS produce genuine visual gaps instead of silently bridging across
 * missing spans.
 */
fun <T> splitContiguousRuns(
    datedItems: List<Pair<LocalDate, T>>,
    maxGapDays: Long = 1L,
): List<List<Pair<LocalDate, T>>> {
    if (datedItems.isEmpty()) return emptyList()
    val sorted = datedItems.sortedBy { it.first }
    val runs = ArrayList<MutableList<Pair<LocalDate, T>>>()
    var current = mutableListOf(sorted[0])
    runs.add(current)

    for (i in 1 until sorted.size) {
        val item = sorted[i]
        val gap = ChronoUnit.DAYS.between(current.last().first, item.first)
        if (gap > maxGapDays) {
            current = mutableListOf(item)
            runs.add(current)
        } else {
            current.add(item)
        }
    }
    return runs
}

// ── 9. Recovery Contributor Groups, 4-State Assessment & Discoveries (Sections 11.3–4, 15) ───

/**
 * Conceptual grouping of trend metrics for navigation and reading clarity.
 *
 * **Presentation grouping ONLY** — NOT equal 1/3 readiness score weights and NOT a synthetic
 * composite score model.
 */
enum class RecoveryContributorGroup(val title: String, val subtitle: String) {
    NERVOUS_SYSTEM_RECOVERY(
        title = "Nervous System Recovery",
        subtitle = "Overnight heart recovery signals (HRV and resting heart rate)",
    ),
    SLEEP_RECOVERY(
        title = "Sleep Recovery",
        subtitle = "Total sleep hours and middle of the night wake time",
    ),
    BODY_STRAIN_SIGNALS(
        title = "Body Strain Signals",
        subtitle = "Nightly skin temperature, blood oxygen, and daily movement volume",
    ),
}

/** 4-state semantic assessment scale decoupled from arrow direction. */
enum class Assessment(val label: String) {
    PAY_ATTENTION("Pay attention"),
    FAIR("Fair"),
    GOOD("Good"),
    OPTIMAL("Optimal"),
}

/** Directional arrow glyph for trend discovery markers. */
enum class TrendDirection(val symbol: String) {
    UP("↑"),
    DOWN("↓"),
}

/** Whether higher metric values are generally favorable, neutral, or unfavorable. */
enum class IncreaseEffect {
    GOOD,
    NEUTRAL,
    BAD,
}

/** Independent notable-change marker anchored to a specific day and metric. */
data class TrendDiscoveryMarker(
    val day: LocalDate,
    val metricId: String,
    val direction: TrendDirection,
    val assessment: Assessment,
    val label: String,
    val sampleCount: Int,
    val referenceInterval: String,
)

/**
 * Confirmed Section 15.3 polarity mapping from `(positiveTrendState, increaseEffect)` to
 * `(TrendDirection, Assessment)`.
 *
 * - When `increaseEffect != BAD`: positive state -> `UP / OPTIMAL`, negative -> `DOWN / PAY_ATTENTION`.
 * - When `increaseEffect == BAD`: positive state -> `DOWN / OPTIMAL`, negative -> `UP / PAY_ATTENTION`.
 */
fun mapDiscoveryDirectionAndAssessment(
    positiveTrendState: Boolean,
    increaseEffect: IncreaseEffect,
): Pair<TrendDirection, Assessment> {
    val direction = if (increaseEffect != IncreaseEffect.BAD) {
        if (positiveTrendState) TrendDirection.UP else TrendDirection.DOWN
    } else {
        if (positiveTrendState) TrendDirection.DOWN else TrendDirection.UP
    }
    val assessment = if (positiveTrendState) Assessment.OPTIMAL else Assessment.PAY_ATTENTION
    return direction to assessment
}

/**
 * Independent discovery detector flagging days where `|robustZ| >= zThreshold` (default `1.5`)
 * against the prior rolling median with at least `config.minSamples` prior observations.
 *
 * Deduplicated per `(metricId, day)` and returned in ascending chronological order.
 */
fun detectIndependentDiscoveries(
    metricId: String,
    increaseEffect: IncreaseEffect,
    baselinePoints: List<BaselinePoint>,
    config: BaselineConfig = BaselineConfig(),
    zThreshold: Double = 1.5,
): List<TrendDiscoveryMarker> {
    val byDay = TreeMap<LocalDate, TrendDiscoveryMarker>()
    for (bp in baselinePoints) {
        val z = bp.robustZ ?: continue
        if (bp.observed == null || bp.baselineMedian == null || bp.zeroSpread) continue
        if (bp.sampleCount < config.minSamples || !z.isFinite()) continue
        if (abs(z) < zThreshold) continue

        val positiveTrendState = if (increaseEffect == IncreaseEffect.BAD) z < 0.0 else z > 0.0
        val (direction, assessment) = mapDiscoveryDirectionAndAssessment(positiveTrendState, increaseEffect)
        val sign = if (z >= 0.0) "+" else ""
        val label = "Shift of $sign${"%.1f".format(z)} MAD z vs prior ${config.windowDays}d median (threshold ${"%.1f".format(zThreshold)})"

        byDay.putIfAbsent(
            bp.date,
            TrendDiscoveryMarker(
                day = bp.date,
                metricId = metricId,
                direction = direction,
                assessment = assessment,
                label = label,
                sampleCount = bp.sampleCount,
                referenceInterval = bp.referenceKind,
            ),
        )
    }
    return byDay.values.toList()
}

// ── 10. Graph Definition Catalog & Summary Adapter ──────────────────────────────────────────

/**
 * Catalog of supported trend metrics in US Imperial display units.
 *
 * Note: Stored `DailyPoint.value` for `SKIN_TEMP` is already converted to `°F` via [Units.cToF]
 * and `DISTANCE` is already converted to `mi` via [Units.mToMiles] at adapter ingestion so chart
 * axes, baselines, deviations, and labels share one consistent display domain without double
 * conversion.
 */
enum class TrendMetric(
    val id: String,
    val title: String,
    val unit: String,
    val decimals: Int,
    val group: RecoveryContributorGroup,
    val increaseEffect: IncreaseEffect,
    val provenance: DataProvenance,
    val caption: String,
) {
    HRV(
        id = "stored_average_hrv",
        title = "Nightly HRV",
        unit = "ms",
        decimals = 0,
        group = RecoveryContributorGroup.NERVOUS_SYSTEM_RECOVERY,
        increaseEffect = IncreaseEffect.GOOD,
        provenance = DataProvenance.STORED_DERIVED,
        caption = "Nightly heartbeat bounce (HRV in ms). Higher than your usual 14 day band points to better recovery.",
    ),
    RESTING_HR(
        id = "resting_hr",
        title = "Resting HR",
        unit = "bpm",
        decimals = 0,
        group = RecoveryContributorGroup.NERVOUS_SYSTEM_RECOVERY,
        increaseEffect = IncreaseEffect.BAD,
        provenance = DataProvenance.STORED_DERIVED,
        caption = "Nightly resting heart rate in bpm. Lower readings than your usual band point to easier recovery.",
    ),
    SLEEP_DURATION(
        id = "sleep_duration",
        title = "Sleep Duration",
        unit = "h",
        decimals = 1,
        group = RecoveryContributorGroup.SLEEP_RECOVERY,
        increaseEffect = IncreaseEffect.GOOD,
        provenance = DataProvenance.LOCALLY_DERIVED,
        caption = "Total sleep hours credited to each morning wake date, leaving missing nights blank.",
    ),
    POST_ONSET_AWAKE(
        id = "post_onset_awake_seconds",
        title = "Awake After Sleep",
        unit = "s",
        decimals = 0,
        group = RecoveryContributorGroup.SLEEP_RECOVERY,
        increaseEffect = IncreaseEffect.BAD,
        provenance = DataProvenance.LOCALLY_DERIVED,
        caption = "Time spent awake during the night after first falling asleep. Lower means steadier sleep.",
    ),
    SKIN_TEMP(
        id = "skin_temp_f",
        title = "Skin Temp",
        unit = "°F",
        decimals = 1,
        group = RecoveryContributorGroup.BODY_STRAIN_SIGNALS,
        increaseEffect = IncreaseEffect.BAD,
        provenance = DataProvenance.STORED_DERIVED,
        caption = "Nightly average finger skin temperature in °F compared against your prior 14 day band.",
    ),
    BLOOD_OXYGEN(
        id = "blood_oxygen",
        title = "Blood Oxygen",
        unit = "%",
        decimals = 1,
        group = RecoveryContributorGroup.BODY_STRAIN_SIGNALS,
        increaseEffect = IncreaseEffect.GOOD,
        provenance = DataProvenance.STORED_DERIVED,
        caption = "Nightly average blood oxygen level (SpO2 %) measured at your finger.",
    ),
    STEPS(
        id = "steps",
        title = "Steps",
        unit = "steps",
        decimals = 0,
        group = RecoveryContributorGroup.BODY_STRAIN_SIGNALS,
        increaseEffect = IncreaseEffect.GOOD,
        provenance = DataProvenance.MEASURED_STORED,
        caption = "Total steps counted each calendar day against your rolling 14 day normal range.",
    ),
    DISTANCE(
        id = "distance_mi",
        title = "Distance",
        unit = "mi",
        decimals = 1,
        group = RecoveryContributorGroup.BODY_STRAIN_SIGNALS,
        increaseEffect = IncreaseEffect.GOOD,
        provenance = DataProvenance.LOCALLY_DERIVED,
        caption = "Estimated daily walking and running distance in miles.",
    ),
    ACTIVE_CALORIES(
        id = "active_calories",
        title = "Active Calories",
        unit = "cal",
        decimals = 0,
        group = RecoveryContributorGroup.BODY_STRAIN_SIGNALS,
        increaseEffect = IncreaseEffect.GOOD,
        provenance = DataProvenance.LOCALLY_DERIVED,
        caption = "Estimated daily calories burned through movement above resting metabolism.",
    );

    /** Formats a value already in this metric's display [unit] for readouts. */
    fun formatValue(value: Double?): String {
        if (value == null || !value.isFinite()) return "-"
        return when (this) {
            HRV -> "${Math.round(value)} ms"
            RESTING_HR -> "${Math.round(value)} bpm"
            SLEEP_DURATION -> {
                if (value <= 0.0) "-"
                else {
                    val totalMin = Math.round(value * 60.0)
                    "${totalMin / 60L}h ${"%02d".format(totalMin % 60L)}m"
                }
            }
            POST_ONSET_AWAKE -> Units.fmtDurationSeconds(value).replace('\u2014', '-')
            SKIN_TEMP -> "%.1f°F".format(value)
            BLOOD_OXYGEN -> "%.1f%%".format(value)
            STEPS -> if (value >= 10_000.0) "%.1fk".format(value / 1000.0) else "${Math.round(value)}"
            DISTANCE -> "%.1f mi".format(value)
            ACTIVE_CALORIES -> Units.fmtCal(value).replace('\u2014', '-')
        }
    }

    /** Formats a compact numeric tick label for the chart Y-axis. */
    fun formatAxisTick(value: Double): String {
        if (!value.isFinite()) return "-"
        return when (this) {
            HRV, RESTING_HR, ACTIVE_CALORIES -> "${Math.round(value)}"
            SLEEP_DURATION -> "%.1fh".format(value)
            POST_ONSET_AWAKE -> Units.fmtDurationSeconds(value).replace('\u2014', '-')
            SKIN_TEMP -> "%.1f°F".format(value)
            BLOOD_OXYGEN -> "%.1f%%".format(value)
            STEPS -> if (abs(value) >= 1000.0) "%.1fk".format(value / 1000.0) else "${Math.round(value)}"
            DISTANCE -> "%.1f".format(value)
        }
    }

    /** Formats a signed deviation (`observed - baselineMedian`) in this metric's display [unit]. */
    fun formatSignedDelta(delta: Double?): String {
        if (delta == null || !delta.isFinite()) return "-"
        val sign = if (delta >= 0.0) "+" else "-"
        val mag = abs(delta)
        return when (this) {
            HRV -> "$sign${Math.round(mag)} ms"
            RESTING_HR -> "$sign${Math.round(mag)} bpm"
            SLEEP_DURATION -> "$sign${"%.1f".format(mag)} h"
            POST_ONSET_AWAKE -> "$sign${Units.fmtDurationSeconds(mag).replace('\u2014', '-')}"
            SKIN_TEMP -> "$sign${"%.1f".format(mag)}°F"
            BLOOD_OXYGEN -> "$sign${"%.1f".format(mag)}%"
            STEPS -> "$sign${Math.round(mag)}"
            DISTANCE -> "$sign${"%.1f".format(mag)} mi"
            ACTIVE_CALORIES -> "$sign${Math.round(mag)} cal"
        }
    }
}

/** Complete analytical payload consumed by [LayeredTrendChart] and [TrendsScreen]. */
data class TrendBundle(
    val metric: TrendMetric,
    val range: TrendTimeRange,
    val window: DateWindow,
    val points: List<DailyPoint>,
    val baselinePoints: List<BaselinePoint>,
    val coverage: CoverageSummary,
    val discoveries: List<TrendDiscoveryMarker>,
    val activePolicyNote: String,
)

/**
 * Bridges OpenHealth's [Summary] JSON model into [TrendBundle] instances using the evidence-bounded
 * independent adapters, causal rolling baselines, and US Imperial display conversions.
 */
object SummaryTrendAdapter {

    fun fromVitalKind(kind: VitalKind): TrendMetric = when (kind) {
        VitalKind.HRV -> TrendMetric.HRV
        VitalKind.HEART_RATE -> TrendMetric.RESTING_HR
        VitalKind.TEMP -> TrendMetric.SKIN_TEMP
        VitalKind.OXYGEN -> TrendMetric.BLOOD_OXYGEN
    }

    fun toVitalKind(metric: TrendMetric): VitalKind? = when (metric) {
        TrendMetric.HRV -> VitalKind.HRV
        TrendMetric.RESTING_HR -> VitalKind.HEART_RATE
        TrendMetric.SKIN_TEMP -> VitalKind.TEMP
        TrendMetric.BLOOD_OXYGEN -> VitalKind.OXYGEN
        else -> null
    }

    /** Converts a [NightRow] to a [SleepSessionRecord] using timezone-neutral local epoch bounds. */
    fun toSleepSessionRecord(summary: Summary, night: NightRow): SleepSessionRecord? {
        val wakeDay = summary.wakeYmd(night) ?: night.ymd ?: return null
        val onsetDay = parseStoredLocalDay(night.ymd)
        val (startSec, endSec) = resolveNeutralSessionBounds(onsetDay, night.start, night.end)
        val stableId = night.startDs?.let { "night-ds-$it" }
            ?: night.id.takeIf { it.isNotBlank() }
            ?: "$wakeDay-${night.start ?: "unknown"}"
        return SleepSessionRecord(
            id = stableId,
            storedDay = wakeDay,
            startEpochSec = startSec,
            endEpochSec = endSec,
            durationHours = night.inBedH?.takeIf { it.isFinite() && it > 0.0 },
            isMainCandidate = (night.inBedH?.takeIf { it.isFinite() } ?: 0.0) >= 3.0,
        )
    }

    /** Returns all [NightRow] sessions assigned to wake date [day]. */
    fun sleepNightsForDay(summary: Summary, day: LocalDate): List<NightRow> {
        val key = day.toString()
        return summary.nights.filter { (summary.wakeYmd(it) ?: it.ymd) == key }
    }

    /** Returns normalized [SleepSessionRecord] sessions assigned to wake date [day]. */
    fun sleepSessionsForDay(summary: Summary, day: LocalDate): List<SleepSessionRecord> =
        sleepNightsForDay(summary, day).mapNotNull { toSleepSessionRecord(summary, it) }

    /** Builds the full-history daily series map for [metric] from [summary]. */
    fun buildAllDailyPoints(
        summary: Summary,
        metric: TrendMetric,
        sleepReducer: SleepDailyReducer = SleepDailyReducer.OVERLAP_MERGED_SUM,
    ): Map<LocalDate, DailyPoint> {
        // Order shortest-to-longest so LAST_WINS naturally favors the main sleep on single-record
        // nightly vitals (matching Summary.nightlySeries longest-night precedence).
        val nightsByDurAsc = summary.nights.sortedBy {
            it.inBedH?.takeIf { h -> h.isFinite() && h >= 0.0 } ?: -1.0
        }

        return when (metric) {
            TrendMetric.HRV -> buildStoredAverageHrvSeries(
                records = nightsByDurAsc,
                daySelector = { summary.wakeYmd(it) ?: it.ymd },
                hrvSelector = { it.hrvMs },
                idSelector = { it.startDs?.toString() ?: it.id },
            )

            TrendMetric.RESTING_HR -> buildOneRecordSeries(
                records = nightsByDurAsc,
                metricId = metric.id,
                unit = metric.unit,
                daySelector = { summary.wakeYmd(it) ?: it.ymd },
                valueSelector = { it.rhr },
                idSelector = { it.startDs?.toString() ?: it.id },
                validator = { it.isFinite() && it > 0.0 },
                provenance = DataProvenance.STORED_DERIVED,
            )

            TrendMetric.SLEEP_DURATION -> {
                val sessionRecords = summary.nights.mapNotNull { toSleepSessionRecord(summary, it) }
                groupDailyRecords(
                    records = sessionRecords,
                    daySelector = { it.storedDay },
                    reducer = { _, daySessions -> reduceSleepSessions(daySessions, sleepReducer) },
                    metricId = metric.id,
                    unit = metric.unit,
                    idSelector = { it.id },
                    validator = { it.isFinite() && it > 0.0 },
                    provenance = DataProvenance.LOCALLY_DERIVED,
                )
            }

            TrendMetric.POST_ONSET_AWAKE -> buildPostOnsetAwakeSecondsSeries(
                records = nightsByDurAsc,
                daySelector = { summary.wakeYmd(it) ?: it.ymd },
                awakeMinutesSelector = { night ->
                    val stages = night.stages?.takeIf { it.size > 1 } ?: return@buildPostOnsetAwakeSecondsSeries null
                    val inBedSec = (night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
                        ?: return@buildPostOnsetAwakeSecondsSeries null) * 3600.0
                    val smoothed = Sleep.smooth(stages, 5)
                    Sleep.metrics(smoothed, inBedSec)?.wasoMin
                },
                idSelector = { it.startDs?.toString() ?: it.id },
            )

            TrendMetric.SKIN_TEMP -> buildOneRecordSeries(
                records = nightsByDurAsc,
                metricId = metric.id,
                unit = metric.unit,
                daySelector = { summary.wakeYmd(it) ?: it.ymd },
                valueSelector = { it.skinTemp },
                idSelector = { it.startDs?.toString() ?: it.id },
                validator = { it.isFinite() && it > 0.0 },
                converter = { Units.cToF(it) },
                provenance = DataProvenance.STORED_DERIVED,
            )

            TrendMetric.BLOOD_OXYGEN -> buildOneRecordSeries(
                records = nightsByDurAsc,
                metricId = metric.id,
                unit = metric.unit,
                daySelector = { summary.wakeYmd(it) ?: it.ymd },
                valueSelector = { it.spo2Mean },
                idSelector = { it.startDs?.toString() ?: it.id },
                validator = { it.isFinite() && it > 0.0 },
                provenance = DataProvenance.STORED_DERIVED,
            )

            TrendMetric.STEPS -> buildOneRecordSeries(
                records = summary.activityDaily.entries.toList(),
                metricId = metric.id,
                unit = metric.unit,
                daySelector = { it.key },
                valueSelector = { it.value.steps },
                idSelector = { "activity-steps-${it.key}" },
                validator = { it.isFinite() && it >= 0.0 },
                provenance = DataProvenance.MEASURED_STORED,
            )

            TrendMetric.DISTANCE -> buildOneRecordSeries(
                records = summary.activityDaily.entries.toList(),
                metricId = metric.id,
                unit = metric.unit,
                daySelector = { it.key },
                valueSelector = { it.value.distanceM },
                idSelector = { "activity-dist-${it.key}" },
                validator = { it.isFinite() && it >= 0.0 },
                converter = { Units.mToMiles(it) },
                provenance = DataProvenance.LOCALLY_DERIVED,
            )

            TrendMetric.ACTIVE_CALORIES -> buildOneRecordSeries(
                records = summary.activityDaily.entries.toList(),
                metricId = metric.id,
                unit = metric.unit,
                daySelector = { it.key },
                valueSelector = { it.value.activeKcal },
                idSelector = { "activity-kcal-${it.key}" },
                validator = { it.isFinite() && it >= 0.0 },
                provenance = DataProvenance.LOCALLY_DERIVED,
            )
        }
    }

    /**
     * Builds a complete [TrendBundle] for [metric] over [range].
     *
     * Anchors to [anchorEndDate] when supplied; otherwise anchors to the latest observed day for
     * [metric] (falling back to the latest day in [summary], or `LocalDate.now()`).
     */
    fun buildBundle(
        summary: Summary,
        metric: TrendMetric,
        range: TrendTimeRange = TrendTimeRange.DAYS_30,
        sleepReducer: SleepDailyReducer = SleepDailyReducer.OVERLAP_MERGED_SUM,
        baselineConfig: BaselineConfig = BaselineConfig(),
        anchorEndDate: LocalDate? = null,
    ): TrendBundle {
        val allPoints = buildAllDailyPoints(summary, metric, sleepReducer)
        val resolvedAnchor = anchorEndDate
            ?: allPoints.keys.maxOrNull()
            ?: summary.days.firstOrNull()?.let(::parseStoredLocalDay)
            ?: LocalDate.now()
        val earliest = allPoints.keys.minOrNull()
        val window = resolveWindow(range, resolvedAnchor, earliest)

        val windowPoints = allPoints.values
            .filter { !it.localDay.isBefore(window.startDate) && !it.localDay.isAfter(window.endDate) }
            .sortedBy { it.localDay }
        val baselinePoints = computePersonalBaselines(allPoints, window, baselineConfig)
        val coverage = computeCoverage(window, allPoints)
        val discoveries = detectIndependentDiscoveries(
            metricId = metric.id,
            increaseEffect = metric.increaseEffect,
            baselinePoints = baselinePoints,
            config = baselineConfig,
        )

        val policyNote = if (metric == TrendMetric.SLEEP_DURATION) {
            "${sleepReducer.label}: ${sleepReducer.description}. " +
                "Baseline: prior ${baselineConfig.windowDays}d median and P25 to P75 " +
                "(min ${baselineConfig.minSamples} prior days; current day excluded)."
        } else {
            "Baseline: prior ${baselineConfig.windowDays}d median and P25 to P75 " +
                "(min ${baselineConfig.minSamples} prior days; current day excluded). " +
                "Missing days stay as visual gaps and never count as zero."
        }

        return TrendBundle(
            metric = metric,
            range = range,
            window = window,
            points = windowPoints,
            baselinePoints = baselinePoints,
            coverage = coverage,
            discoveries = discoveries,
            activePolicyNote = policyNote,
        )
    }

    /**
     * Converts wall-clock `(onsetDay, HH:MM, HH:MM)` into UTC-neutral epoch seconds strictly for
     * same-day interval overlap detection without introducing local DST or timezone shifts.
     */
    private fun resolveNeutralSessionBounds(
        onsetDay: LocalDate?,
        startHm: String?,
        endHm: String?,
    ): Pair<Long?, Long?> {
        if (onsetDay == null || startHm == null || endHm == null) return null to null
        val sParts = startHm.split(":").mapNotNull { it.toIntOrNull() }
        val eParts = endHm.split(":").mapNotNull { it.toIntOrNull() }
        if (sParts.size < 2 || eParts.size < 2) return null to null
        if (sParts[0] !in 0..23 || sParts[1] !in 0..59 || eParts[0] !in 0..23 || eParts[1] !in 0..59) {
            return null to null
        }
        if (startHm == endHm) return null to null
        val startSec = onsetDay.atTime(sParts[0], sParts[1]).toEpochSecond(ZoneOffset.UTC)
        val rawEndSec = onsetDay.atTime(eParts[0], eParts[1]).toEpochSecond(ZoneOffset.UTC)
        val endSec = if (rawEndSec < startSec) rawEndSec + 86_400L else rawEndSec
        return if (endSec > startSec) startSec to endSec else null to null
    }
}
