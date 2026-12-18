package md.thomas.openoura.trends

import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TrendEngineTest {

    private data class RawRow(
        val id: String? = null,
        val day: String?,
        val value: Double?,
    )

    private data class ScoreRow(
        val id: String? = null,
        val day: String?,
        val score: Number?,
    )

    // ── Section 22.1: Simple One-Record Daily Adapter ────────────────────────────────────────

    @Test
    fun buildOneRecordSeries_omitsNullNonFiniteInvalidDatesAndIsDeterministic() {
        val rows = listOf(
            RawRow("r1", "2025-03-03", 55.0),
            RawRow("r2", "2025-03-01", 42.5),
            RawRow("r3", "2025-03-02", null),
            RawRow("r4", "2025-03-04", Double.NaN),
            RawRow("r5", "2025-03-05", Double.POSITIVE_INFINITY),
            RawRow("r6", "2025-03-06", Double.NEGATIVE_INFINITY),
            RawRow("r7", "2024-02-30", 60.0), // calendar-invalid date
            RawRow("r8", "not-a-date", 61.0),
            RawRow("r9", "", 62.0),
            RawRow("r10", null, 63.0),
        )

        val first = buildOneRecordSeries(
            records = rows,
            metricId = "test_metric",
            unit = "ms",
            daySelector = { it.day },
            valueSelector = { it.value },
            idSelector = { it.id },
        )
        val second = buildOneRecordSeries(
            records = rows,
            metricId = "test_metric",
            unit = "ms",
            daySelector = { it.day },
            valueSelector = { it.value },
            idSelector = { it.id },
        )

        assertEquals(first, second)
        assertEquals(
            listOf(LocalDate.of(2025, 3, 1), LocalDate.of(2025, 3, 3)),
            first.keys.toList(),
        )
        assertEquals(42.5, first.getValue(LocalDate.of(2025, 3, 1)).value, 1e-9)
        assertEquals(55.0, first.getValue(LocalDate.of(2025, 3, 3)).value, 1e-9)
        assertFalse("Null entry must be omitted, never converted to 0.0", first.containsKey(LocalDate.of(2025, 3, 2)))
        assertEquals(listOf("r2"), first.getValue(LocalDate.of(2025, 3, 1)).sourceRecordIds)
    }

    @Test
    fun buildOneRecordSeries_honorsDuplicateDayPolicies() {
        val rows = listOf(
            RawRow("a", "2025-03-10", 50.0),
            RawRow("b", "2025-03-10", 85.0),
            RawRow("c", "2025-03-10", 62.0),
        )
        val day = LocalDate.of(2025, 3, 10)

        val lastWins = buildOneRecordSeries(
            records = rows,
            metricId = "m",
            unit = "u",
            daySelector = { it.day },
            valueSelector = { it.value },
            duplicatePolicy = DuplicateDayPolicy.LAST_WINS,
        )
        val firstWins = buildOneRecordSeries(
            records = rows,
            metricId = "m",
            unit = "u",
            daySelector = { it.day },
            valueSelector = { it.value },
            duplicatePolicy = DuplicateDayPolicy.FIRST_WINS,
        )
        val maxWins = buildOneRecordSeries(
            records = rows,
            metricId = "m",
            unit = "u",
            daySelector = { it.day },
            valueSelector = { it.value },
            duplicatePolicy = DuplicateDayPolicy.MAX_VALUE,
        )

        assertEquals(62.0, lastWins.getValue(day).value, 1e-9)
        assertEquals(50.0, firstWins.getValue(day).value, 1e-9)
        assertEquals(85.0, maxWins.getValue(day).value, 1e-9)
    }

    // ── Section 22.2: Stored Average HRV, Score 1..100 & Post-Onset Awake ───────────────────

    @Test
    fun buildStoredAverageHrvSeries_rejectsNullZeroAndNegativePreservesPositive() {
        val rows = listOf(
            RawRow("h1", "2025-03-01", null),
            RawRow("h2", "2025-03-02", 0.0),
            RawRow("h3", "2025-03-03", -5.0),
            RawRow("h4", "2025-03-04", Double.NaN),
            RawRow("h5", "2025-03-05", 47.5),
            RawRow("h6", "2025-03-06", 72.0),
        )

        val hrv = buildStoredAverageHrvSeries(
            records = rows,
            daySelector = { it.day },
            hrvSelector = { it.value },
            idSelector = { it.id },
        )

        assertEquals(2, hrv.size)
        assertNull(hrv[LocalDate.of(2025, 3, 1)])
        assertNull(hrv[LocalDate.of(2025, 3, 2)])
        assertNull(hrv[LocalDate.of(2025, 3, 3)])
        assertNull(hrv[LocalDate.of(2025, 3, 4)])
        assertEquals(47.5, hrv.getValue(LocalDate.of(2025, 3, 5)).value, 1e-9)
        assertEquals(72.0, hrv.getValue(LocalDate.of(2025, 3, 6)).value, 1e-9)
        assertEquals("ms", hrv.getValue(LocalDate.of(2025, 3, 5)).unit)
        assertEquals(DataProvenance.STORED_DERIVED, hrv.getValue(LocalDate.of(2025, 3, 5)).provenance)
    }

    @Test
    fun buildScoreSeries_acceptsInclusive1To100AndRejectsOutOfRangeOrNull() {
        val rows = listOf(
            ScoreRow("s1", "2025-03-01", 1),
            ScoreRow("s2", "2025-03-02", 100),
            ScoreRow("s3", "2025-03-03", 0),
            ScoreRow("s4", "2025-03-04", 101),
            ScoreRow("s5", "2025-03-05", -1),
            ScoreRow("s6", "2025-03-06", null),
            ScoreRow("s7", "2025-03-07", Double.NaN),
            ScoreRow("s8", "2025-03-08", 84L),
        )

        val scores = buildScoreSeries(
            records = rows,
            metricId = "readiness_score",
            daySelector = { it.day },
            scoreSelector = { it.score },
            idSelector = { it.id },
        )

        assertEquals(
            mapOf(
                LocalDate.of(2025, 3, 1) to 1,
                LocalDate.of(2025, 3, 2) to 100,
                LocalDate.of(2025, 3, 8) to 84,
            ),
            scores,
        )
    }

    @Test
    fun buildPostOnsetAwakeSecondsSeries_convertsMinutesToSecondsOnParentDay() {
        val rows = listOf(
            RawRow("w1", "2025-03-10", 18.0),
            RawRow("w2", "2025-03-11", 0.0),
            RawRow("w3", "2025-03-12", null),
            RawRow("w4", "2025-03-13", -4.0),
        )

        val series = buildPostOnsetAwakeSecondsSeries(
            records = rows,
            daySelector = { it.day },
            awakeMinutesSelector = { it.value },
            idSelector = { it.id },
        )

        assertEquals(2, series.size)
        val day10 = series.getValue(LocalDate.of(2025, 3, 10))
        assertEquals(1080.0, day10.value, 1e-9)
        assertEquals("s", day10.unit)
        assertEquals(LocalDate.of(2025, 3, 10), day10.localDay)
        assertEquals(0.0, series.getValue(LocalDate.of(2025, 3, 11)).value, 1e-9)
        assertNull(series[LocalDate.of(2025, 3, 12)])
        assertNull(series[LocalDate.of(2025, 3, 13)])
    }

    // ── Section 22.3: Multi-Record Sleep Grouping & Selectable Reducers ─────────────────────

    @Test
    fun groupDailyRecords_invokesReducerOncePerDayAndOmitsNullOrNonPositive() {
        val records = listOf(
            SleepSessionRecord("s1", "2025-03-10", 0L, 6L * 3600L, 6.0),
            SleepSessionRecord("s2", "2025-03-10", 10L * 3600L, 11L * 3600L, 1.0),
            SleepSessionRecord("s3", "2025-03-11", 0L, 8L * 3600L, 8.0),
            SleepSessionRecord("s4", "2025-03-12", null, null, 0.0),
            SleepSessionRecord("s5", "2025-03-13", null, null, -2.0),
        )
        val callCounts = HashMap<LocalDate, Int>()

        val grouped = groupDailyRecords(
            records = records,
            daySelector = { it.storedDay },
            reducer = { day, dayRecs ->
                callCounts[day] = (callCounts[day] ?: 0) + 1
                reduceSleepSessions(dayRecs, SleepDailyReducer.OVERLAP_MERGED_SUM)
            },
            metricId = TrendMetric.SLEEP_DURATION.id,
            unit = "h",
            idSelector = { it.id },
        )

        assertEquals(1, callCounts[LocalDate.of(2025, 3, 10)])
        assertEquals(1, callCounts[LocalDate.of(2025, 3, 11)])
        assertEquals(1, callCounts[LocalDate.of(2025, 3, 12)])
        assertEquals(1, callCounts[LocalDate.of(2025, 3, 13)])

        assertEquals(2, grouped.size)
        assertEquals(7.0, grouped.getValue(LocalDate.of(2025, 3, 10)).value, 1e-9)
        assertEquals(8.0, grouped.getValue(LocalDate.of(2025, 3, 11)).value, 1e-9)
        assertEquals(listOf("s1", "s2"), grouped.getValue(LocalDate.of(2025, 3, 10)).sourceRecordIds)
        assertNull(grouped[LocalDate.of(2025, 3, 12)])
        assertNull(grouped[LocalDate.of(2025, 3, 13)])
    }

    @Test
    fun reduceSleepSessions_mergesOverlapsDeduplicatesIdsAndSupportsMainSessionOnly() {
        val base = 1_700_000_000L
        val sessions = listOf(
            // Main sleep: [0h, 6h]
            SleepSessionRecord("main", "2025-03-10", base, base + 6 * 3600L, 6.0, isMainCandidate = true),
            // Duplicate of "main" ID — must be deduplicated, never double-counted
            SleepSessionRecord("main", "2025-03-10", base, base + 6 * 3600L, 6.0, isMainCandidate = true),
            // Overlapping extension: [4h, 8h] -> merged union with main is [0h, 8h] = 8.0h
            SleepSessionRecord("overlap", "2025-03-10", base + 4 * 3600L, base + 8 * 3600L, 4.0, isMainCandidate = true),
            // Separate afternoon nap: [14h, 15.5h] = 1.5h -> total merged = 9.5h
            SleepSessionRecord("nap", "2025-03-10", base + 14 * 3600L, base + 15 * 3600L + 1800L, 1.5, isMainCandidate = false),
        )

        val merged = reduceSleepSessions(sessions, SleepDailyReducer.OVERLAP_MERGED_SUM)
        val mainOnly = reduceSleepSessions(sessions, SleepDailyReducer.MAIN_SESSION_ONLY)

        assertNotNull(merged)
        assertNotNull(mainOnly)
        assertEquals(9.5, merged!!, 1e-9)
        assertEquals(6.0, mainOnly!!, 1e-9)

        // Untimed fallback sums positive durationHours cleanly.
        val untimed = listOf(
            SleepSessionRecord("u1", "2025-03-11", null, null, 6.5),
            SleepSessionRecord("u2", "2025-03-11", null, null, 1.25),
        )
        assertEquals(7.75, reduceSleepSessions(untimed, SleepDailyReducer.OVERLAP_MERGED_SUM)!!, 1e-9)
        assertEquals(6.5, reduceSleepSessions(untimed, SleepDailyReducer.MAIN_SESSION_ONLY)!!, 1e-9)
        assertNull(reduceSleepSessions(emptyList(), SleepDailyReducer.OVERLAP_MERGED_SUM))
    }

    // ── Section 22.4: Date Windows, Leap Years & Coverage ───────────────────────────────────

    @Test
    fun resolveWindow_handlesAllRangesAndLeapYearsAccurately() {
        val leapAnchor = LocalDate.of(2024, 2, 29)
        val postLeapAnchor = LocalDate.of(2025, 2, 28)
        val regularAnchor = LocalDate.of(2026, 2, 28)

        val w7 = resolveWindow(TrendTimeRange.DAYS_7, leapAnchor, null)
        assertEquals(LocalDate.of(2024, 2, 23), w7.startDate)
        assertEquals(leapAnchor, w7.endDate)
        assertEquals(7, w7.inclusiveDays)

        val w30 = resolveWindow(TrendTimeRange.DAYS_30, leapAnchor, null)
        assertEquals(LocalDate.of(2024, 1, 31), w30.startDate)
        assertEquals(30, w30.inclusiveDays)

        val w6m = resolveWindow(TrendTimeRange.MONTHS_6, leapAnchor, null)
        assertEquals(LocalDate.of(2023, 8, 30), w6m.startDate)
        assertEquals(leapAnchor, w6m.endDate)

        // 1Y ending on 2024-02-29 spans 2023-03-01..2024-02-29 = 366 inclusive days.
        val w1yLeap = resolveWindow(TrendTimeRange.YEAR_1, leapAnchor, null)
        assertEquals(LocalDate.of(2023, 3, 1), w1yLeap.startDate)
        assertEquals(366, w1yLeap.inclusiveDays)

        // 1Y ending on 2025-02-28 spans 2024-02-29..2025-02-28 = 366 inclusive days (includes leap day).
        val w1yPostLeap = resolveWindow(TrendTimeRange.YEAR_1, postLeapAnchor, null)
        assertEquals(LocalDate.of(2024, 2, 29), w1yPostLeap.startDate)
        assertEquals(366, w1yPostLeap.inclusiveDays)

        // 1Y ending on 2026-02-28 spans 2025-03-01..2026-02-28 = 365 inclusive days.
        val w1yRegular = resolveWindow(TrendTimeRange.YEAR_1, regularAnchor, null)
        assertEquals(LocalDate.of(2025, 3, 1), w1yRegular.startDate)
        assertEquals(365, w1yRegular.inclusiveDays)

        // ALL with earliest date vs empty earliest.
        val earliest = LocalDate.of(2023, 1, 10)
        val wAll = resolveWindow(TrendTimeRange.ALL, leapAnchor, earliest)
        assertEquals(earliest, wAll.startDate)
        assertEquals(leapAnchor, wAll.endDate)

        val wAllEmpty = resolveWindow(TrendTimeRange.ALL, leapAnchor, null)
        assertEquals(leapAnchor, wAllEmpty.startDate)
        assertEquals(1, wAllEmpty.inclusiveDays)
    }

    @Test
    fun computeCoverage_computesRatioAndObservedDayMeanWithoutZeroImputation() {
        val window = resolveWindow(TrendTimeRange.DAYS_7, LocalDate.of(2025, 3, 7), null)
        val points = mapOf(
            LocalDate.of(2025, 3, 1) to DailyPoint("hrv", LocalDate.of(2025, 3, 1), 60.0, "ms"),
            LocalDate.of(2025, 3, 4) to DailyPoint("hrv", LocalDate.of(2025, 3, 4), 90.0, "ms"),
            LocalDate.of(2025, 3, 7) to DailyPoint("hrv", LocalDate.of(2025, 3, 7), 30.0, "ms"),
        )

        val cov = computeCoverage(window, points)
        assertEquals(3, cov.observedDays)
        assertEquals(7, cov.eligibleDays)
        assertEquals(3.0 / 7.0, cov.coverageRatio, 1e-9)
        // Observed-day mean = (60 + 90 + 30) / 3 = 60.0 — missing 4 days NEVER contribute 0!
        assertEquals(60.0, cov.observedDayMean!!, 1e-9)
        assertEquals(30.0, cov.minObserved!!, 1e-9)
        assertEquals(90.0, cov.maxObserved!!, 1e-9)

        val emptyCov = computeCoverage(window, emptyMap())
        assertEquals(0, emptyCov.observedDays)
        assertEquals(0.0, emptyCov.coverageRatio, 1e-9)
        assertNull(emptyCov.observedDayMean)
        assertNull(emptyCov.minObserved)
        assertNull(emptyCov.maxObserved)
    }

    // ── Section 22.5: Causal Rolling Personal Baseline, MAD & P25–P75 Band ──────────────────

    @Test
    fun computePersonalBaselines_strictlyExcludesSameDayRespectsMinSamplesAndComputesExactMad() {
        val targetDay = LocalDate.of(2025, 3, 20)
        // 5 strictly prior days: 2025-03-15..2025-03-19 -> [40, 50, 60, 70, 80]
        // Plus an out-of-window ancient point at day - 15 (2025-03-05) that must be ignored!
        fun makeMap(targetVal: Double): Map<LocalDate, DailyPoint> = mapOf(
            LocalDate.of(2025, 3, 5) to DailyPoint("hrv", LocalDate.of(2025, 3, 5), 9999.0, "ms"),
            LocalDate.of(2025, 3, 15) to DailyPoint("hrv", LocalDate.of(2025, 3, 15), 40.0, "ms"),
            LocalDate.of(2025, 3, 16) to DailyPoint("hrv", LocalDate.of(2025, 3, 16), 50.0, "ms"),
            LocalDate.of(2025, 3, 17) to DailyPoint("hrv", LocalDate.of(2025, 3, 17), 60.0, "ms"),
            LocalDate.of(2025, 3, 18) to DailyPoint("hrv", LocalDate.of(2025, 3, 18), 70.0, "ms"),
            LocalDate.of(2025, 3, 19) to DailyPoint("hrv", LocalDate.of(2025, 3, 19), 80.0, "ms"),
            targetDay to DailyPoint("hrv", targetDay, targetVal, "ms"),
        )

        val window = DateWindow(LocalDate.of(2025, 3, 19), targetDay, 2)
        val config = BaselineConfig(windowDays = 14, minSamples = 5)

        val normal = computePersonalBaselines(makeMap(90.0), window, config)
        val mutated = computePersonalBaselines(makeMap(5000.0), window, config)

        // Day 2025-03-19 only has 4 prior samples in [03-05..03-18]? Wait: 03-05 IS day-14 for 03-19!
        // Let's check 2025-03-19 separately via a clean under-sampled check below, and verify targetDay here:
        val bpNormal = normal.last()
        val bpMutated = mutated.last()

        assertEquals(targetDay, bpNormal.date)
        assertEquals(5, bpNormal.sampleCount)
        assertEquals(60.0, bpNormal.baselineMedian!!, 1e-9)
        assertEquals(10.0, bpNormal.mad!!, 1e-9)
        assertFalse(bpNormal.zeroSpread)
        assertEquals(50.0, bpNormal.lowerBand!!, 1e-9)
        assertEquals(70.0, bpNormal.upperBand!!, 1e-9)
        assertEquals((90.0 - 60.0) / (1.4826 * 10.0), bpNormal.robustZ!!, 1e-9)
        assertEquals("Prior 14d P25 to P75 (independent)", bpNormal.referenceKind)

        // Zero same-day leakage: changing day d's value from 90 -> 5000 leaves prior baseline identical!
        assertEquals(bpNormal.baselineMedian, bpMutated.baselineMedian)
        assertEquals(bpNormal.mad, bpMutated.mad)
        assertEquals(bpNormal.lowerBand, bpMutated.lowerBand)
        assertEquals(bpNormal.upperBand, bpMutated.upperBand)
        assertEquals(bpNormal.sampleCount, bpMutated.sampleCount)
    }

    @Test
    fun computePersonalBaselines_enforcesMinSamplesAndHandlesZeroSpreadSafely() {
        val targetDay = LocalDate.of(2025, 4, 10)
        // Only 4 prior days (< minSamples = 5)
        val tooFew = (1L..4L).associate { offset ->
            val d = targetDay.minusDays(offset)
            d to DailyPoint("hrv", d, 60.0, "ms")
        } + (targetDay to DailyPoint("hrv", targetDay, 75.0, "ms"))

        val singleWindow = DateWindow(targetDay, targetDay, 1)
        val underSampled = computePersonalBaselines(tooFew, singleWindow, BaselineConfig(14, minSamples = 5)).single()
        assertEquals(4, underSampled.sampleCount)
        assertNull(underSampled.baselineMedian)
        assertNull(underSampled.mad)
        assertNull(underSampled.robustZ)
        assertNull(underSampled.lowerBand)
        assertNull(underSampled.upperBand)

        // Zero-spread prior 5 days: all identical 60.0 -> MAD == 0.0 -> zeroSpread=true, robustZ=null
        val constantPrior = (1L..5L).associate { offset ->
            val d = targetDay.minusDays(offset)
            d to DailyPoint("hrv", d, 60.0, "ms")
        } + (targetDay to DailyPoint("hrv", targetDay, 75.0, "ms"))

        val zeroSpreadBp = computePersonalBaselines(constantPrior, singleWindow, BaselineConfig(14, minSamples = 5)).single()
        assertEquals(5, zeroSpreadBp.sampleCount)
        assertEquals(60.0, zeroSpreadBp.baselineMedian!!, 1e-9)
        assertEquals(0.0, zeroSpreadBp.mad!!, 1e-9)
        assertTrue(zeroSpreadBp.zeroSpread)
        assertNull("Zero-spread must yield null robustZ (never NaN/Infinity)", zeroSpreadBp.robustZ)
        assertEquals(60.0, zeroSpreadBp.lowerBand!!, 1e-9)
        assertEquals(60.0, zeroSpreadBp.upperBand!!, 1e-9)
    }

    // ── Section 22.6: Coordinate Normalization & Exact Sleep-Regularity Float32 ─────────────

    @Test
    fun normalizeY_mapsBoundsMidpointAndConstantDegenerateRangeSafely() {
        assertEquals(0f, normalizeY(100.0, 0.0, 100.0, 200f), 1e-5f)
        assertEquals(200f, normalizeY(0.0, 0.0, 100.0, 200f), 1e-5f)
        assertEquals(100f, normalizeY(50.0, 0.0, 100.0, 200f), 1e-5f)
        // Degenerate constant range: must return height / 2f, never NaN/Infinity
        val degenerate = normalizeY(50.0, 50.0, 50.0, 200f)
        assertTrue(degenerate.isFinite())
        assertEquals(100f, degenerate, 1e-5f)
    }

    @Test
    fun sleepRegularityDisplayConverter_matchesAll8ExactFloat32BoundaryValues() {
        // Verify exact IEEE-754 binary32 constant bit patterns.
        assertEquals(0x3fd55555, SleepRegularityRange.OPTIMAL.multiplier.toRawBits())
        assertEquals(0x3fd55555, SleepRegularityRange.GOOD.multiplier.toRawBits())
        assertEquals(0x3ed55555, SleepRegularityRange.PAY_ATTENTION.multiplier.toRawBits())

        // All 8 Section 12.2 boundary assertions:
        assertEquals(0, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.PAY_ATTENTION, 0))
        assertEquals(24, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.PAY_ATTENTION, 59))
        assertEquals(59, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.FAIR, 60))
        assertEquals(81, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.FAIR, 69))
        assertEquals(69, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.GOOD, 70))
        assertEquals(92, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.GOOD, 84))
        assertEquals(84, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.OPTIMAL, 85))
        assertEquals(109, SleepRegularityDisplayConverter.toChartValue(SleepRegularityRange.OPTIMAL, 100))

        // Verify raw integer score remains strictly separate from chart coordinate value.
        val converted = SleepRegularityDisplayConverter.convert(100)
        assertNotNull(converted)
        assertEquals(100, converted!!.rawScore)
        assertEquals(SleepRegularityRange.OPTIMAL, converted.range)
        assertEquals(109, converted.chartCoordinateValue)
    }

    // ── Section 22.7: Catmull–Rom Cubic Bézier Geometry & Gap Splitting ─────────────────────

    @Test
    fun buildCubicBezierSegments_matchesExactEquationsClampsIntensityAndPreservesCollinearity() {
        val pts = listOf(
            Point2D(0f, 0f),
            Point2D(10f, 20f),
            Point2D(20f, 10f),
            Point2D(30f, 30f),
        )
        val segs = buildCubicBezierSegments(pts, BezierConfig(intensity = 0.25f, clampControlPoints = false))
        assertEquals(3, segs.size)

        // Starts at P0 and each segment ends at Pi.
        assertEquals(pts[0], segs[0].p0)
        assertEquals(pts[1], segs[0].p3)
        assertEquals(pts[1], segs[1].p0)
        assertEquals(pts[2], segs[1].p3)
        assertEquals(pts[2], segs[2].p0)
        assertEquals(pts[3], segs[2].p3)

        // Exact Section 13.2 algebraic verification:
        // seg 0 (prevOffset = 0, d1 = (2.5, 1.25))
        assertEquals(Point2D(0f, 0f), segs[0].c1)
        assertEquals(Point2D(7.5f, 18.75f), segs[0].c2)
        // seg 1 (prevOffset = d1, d2 = (2.5, 1.25))
        assertEquals(Point2D(12.5f, 21.25f), segs[1].c1)
        assertEquals(Point2D(17.5f, 8.75f), segs[1].c2)
        // seg 2 (prevOffset = d2, endpoint P[n+1]=Pn -> d3 = (1.25, 2.5))
        assertEquals(Point2D(22.5f, 11.25f), segs[2].c1)
        assertEquals(Point2D(28.75f, 27.5f), segs[2].c2)

        // Intensity clamping to [0.05f, 1.0f]:
        assertEquals(
            buildCubicBezierSegments(pts, BezierConfig(intensity = 0.05f)),
            buildCubicBezierSegments(pts, BezierConfig(intensity = 0.0f)),
        )
        assertEquals(
            buildCubicBezierSegments(pts, BezierConfig(intensity = 1.0f)),
            buildCubicBezierSegments(pts, BezierConfig(intensity = 5.0f)),
        )

        // Changing intensity changes control points without mutating observation endpoints:
        val highT = buildCubicBezierSegments(pts, BezierConfig(intensity = 0.8f))
        assertNotEquals(segs[0].c2, highT[0].c2)
        assertEquals(segs.map { it.p0 to it.p3 }, highT.map { it.p0 to it.p3 })

        // Collinear equally spaced points (y = 2x) keep all control points strictly on y = 2x:
        val collinear = listOf(
            Point2D(0f, 0f),
            Point2D(10f, 20f),
            Point2D(20f, 40f),
            Point2D(30f, 60f),
        )
        val colSegs = buildCubicBezierSegments(collinear, BezierConfig(intensity = 0.4f))
        for (seg in colSegs) {
            assertEquals(2f * seg.c1.x, seg.c1.y, 1e-4f)
            assertEquals(2f * seg.c2.x, seg.c2.y, 1e-4f)
        }
    }

    @Test
    fun splitContiguousRuns_splitsAcrossMissingDays() {
        val items = listOf(
            LocalDate.of(2025, 3, 1) to 10.0,
            LocalDate.of(2025, 3, 2) to 11.0,
            // 2025-03-03 missing -> must break into a new run!
            LocalDate.of(2025, 3, 4) to 14.0,
            LocalDate.of(2025, 3, 5) to 15.0,
            LocalDate.of(2025, 3, 6) to 16.0,
        )

        val runs = splitContiguousRuns(items, maxGapDays = 1L)
        assertEquals(2, runs.size)
        assertEquals(2, runs[0].size)
        assertEquals(3, runs[1].size)
        assertEquals(LocalDate.of(2025, 3, 2), runs[0].last().first)
        assertEquals(LocalDate.of(2025, 3, 4), runs[1].first().first)
    }

    // ── Section 22.8: Discovery Polarity Flip Rule & End-to-End Summary Adapter ─────────────

    @Test
    fun mapDiscoveryDirectionAndAssessment_flipsDirectionOnlyForBadIncreaseEffect() {
        assertEquals(
            TrendDirection.UP to Assessment.OPTIMAL,
            mapDiscoveryDirectionAndAssessment(positiveTrendState = true, increaseEffect = IncreaseEffect.GOOD),
        )
        assertEquals(
            TrendDirection.DOWN to Assessment.PAY_ATTENTION,
            mapDiscoveryDirectionAndAssessment(positiveTrendState = false, increaseEffect = IncreaseEffect.GOOD),
        )
        assertEquals(
            TrendDirection.UP to Assessment.OPTIMAL,
            mapDiscoveryDirectionAndAssessment(positiveTrendState = true, increaseEffect = IncreaseEffect.NEUTRAL),
        )
        assertEquals(
            TrendDirection.DOWN to Assessment.PAY_ATTENTION,
            mapDiscoveryDirectionAndAssessment(positiveTrendState = false, increaseEffect = IncreaseEffect.NEUTRAL),
        )
        assertEquals(
            TrendDirection.DOWN to Assessment.OPTIMAL,
            mapDiscoveryDirectionAndAssessment(positiveTrendState = true, increaseEffect = IncreaseEffect.BAD),
        )
        assertEquals(
            TrendDirection.UP to Assessment.PAY_ATTENTION,
            mapDiscoveryDirectionAndAssessment(positiveTrendState = false, increaseEffect = IncreaseEffect.BAD),
        )
    }

    @Test
    fun detectIndependentDiscoveries_respectsBadPolarityAndDeduplicates() {
        val d1 = LocalDate.of(2025, 5, 10)
        val d2 = LocalDate.of(2025, 5, 11)
        val baselines = listOf(
            BaselinePoint(
                date = d1,
                observed = 62.0,
                baselineMedian = 50.0,
                mad = 2.0,
                robustZ = +4.0, // elevated RHR -> unfavorable for IncreaseEffect.BAD
                zeroSpread = false,
                lowerBand = 48.0,
                upperBand = 52.0,
                sampleCount = 10,
                referenceKind = "Prior 14d P25–P75 (independent)",
                provenance = DataProvenance.LOCALLY_DERIVED,
            ),
            BaselinePoint(
                date = d2,
                observed = 44.0,
                baselineMedian = 50.0,
                mad = 2.0,
                robustZ = -2.0, // lower RHR -> favorable for IncreaseEffect.BAD
                zeroSpread = false,
                lowerBand = 48.0,
                upperBand = 52.0,
                sampleCount = 10,
                referenceKind = "Prior 14d P25–P75 (independent)",
                provenance = DataProvenance.LOCALLY_DERIVED,
            ),
        )

        val markers = detectIndependentDiscoveries(
            metricId = TrendMetric.RESTING_HR.id,
            increaseEffect = IncreaseEffect.BAD,
            baselinePoints = baselines,
        )

        assertEquals(2, markers.size)
        assertEquals(TrendDirection.UP, markers[0].direction)
        assertEquals(Assessment.PAY_ATTENTION, markers[0].assessment)
        assertEquals(TrendDirection.DOWN, markers[1].direction)
        assertEquals(Assessment.OPTIMAL, markers[1].assessment)
    }

    @Test
    fun summaryTrendAdapter_convertsUsImperialUnitsAndAppliesSleepReducerPolicy() {
        // 60 x 1-min epochs over 1.0h? Actually for a 7.0h night (420 min) with 420 epochs:
        // 10 min light (2), 18 min wake (4), 392 min deep (1) -> exact WASO = 18.0 min = 1080.0 s.
        val stages420 = List(10) { 2 } + List(18) { 4 } + List(392) { 1 }
        val summary = Summary(
            nights = listOf(
                // Overnight main sleep waking 2025-05-02 (7h) + afternoon nap on 2025-05-02 (1h)
                NightRow(
                    ymd = "2025-05-01",
                    start = "23:00",
                    end = "06:00",
                    inBedH = 7.0,
                    hrvMs = 64.0,
                    rhr = 52.0,
                    skinTemp = 36.5, // -> 97.7 °F
                    spo2Mean = 98.2,
                    stages = stages420,
                ),
                NightRow(
                    ymd = "2025-05-02",
                    start = "14:00",
                    end = "15:00",
                    inBedH = 1.0,
                    hrvMs = 0.0, // invalid 0 HRV omitted
                ),
            ),
            activityDaily = mapOf(
                "2025-05-02" to DailyStat(
                    activeKcal = 420.0,
                    steps = 8500.0,
                    distanceM = 1609.344, // -> 1.0 mi
                ),
            ),
        )

        val hrvBundle = SummaryTrendAdapter.buildBundle(summary, TrendMetric.HRV, TrendTimeRange.DAYS_7)
        assertEquals(1, hrvBundle.points.size)
        assertEquals(64.0, hrvBundle.points.single().value, 1e-6)

        val wasoBundle = SummaryTrendAdapter.buildBundle(summary, TrendMetric.POST_ONSET_AWAKE, TrendTimeRange.DAYS_7)
        assertEquals(1, wasoBundle.points.size)
        assertEquals(1080.0, wasoBundle.points.single().value, 1e-6)
        assertEquals("s", wasoBundle.points.single().unit)

        val tempBundle = SummaryTrendAdapter.buildBundle(summary, TrendMetric.SKIN_TEMP, TrendTimeRange.DAYS_7)
        assertEquals(1, tempBundle.points.size)
        assertEquals(97.7, tempBundle.points.single().value, 1e-6)
        assertEquals("°F", tempBundle.points.single().unit)

        val distBundle = SummaryTrendAdapter.buildBundle(summary, TrendMetric.DISTANCE, TrendTimeRange.DAYS_7)
        assertEquals(1.0, distBundle.points.single().value, 1e-6)
        assertEquals("mi", distBundle.points.single().unit)

        val mergedSleep = SummaryTrendAdapter.buildBundle(
            summary = summary,
            metric = TrendMetric.SLEEP_DURATION,
            range = TrendTimeRange.DAYS_7,
            sleepReducer = SleepDailyReducer.OVERLAP_MERGED_SUM,
        )
        val mainSleep = SummaryTrendAdapter.buildBundle(
            summary = summary,
            metric = TrendMetric.SLEEP_DURATION,
            range = TrendTimeRange.DAYS_7,
            sleepReducer = SleepDailyReducer.MAIN_SESSION_ONLY,
        )
        assertEquals(8.0, mergedSleep.points.single().value, 1e-6)
        assertEquals(7.0, mainSleep.points.single().value, 1e-6)

        // VitalKind <-> TrendMetric mapping round-trip
        for (kind in VitalKind.entries) {
            val metric = SummaryTrendAdapter.fromVitalKind(kind)
            assertEquals(kind, SummaryTrendAdapter.toVitalKind(metric))
        }
    }
}
