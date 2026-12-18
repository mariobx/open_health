package md.thomas.openoura.qa

import md.thomas.openoura.aggregations.fitCosinor24h
import md.thomas.openoura.aggregations.pearsonCorrelation
import md.thomas.openoura.aggregations.spearmanCorrelation
import md.thomas.openoura.aggregations.computeCardiologyHrv
import md.thomas.openoura.cards.links.benjaminiHochberg
import md.thomas.openoura.cards.links.computeBivariateLink
import md.thomas.openoura.cards.links.computeHedgesG
import md.thomas.openoura.cards.links.computeTwoGroupEffect
import md.thomas.openoura.cards.links.correlationTwoSidedPValue
import md.thomas.openoura.cards.links.fisherZConfidenceInterval
import md.thomas.openoura.cards.links.olsLinearFit
import md.thomas.openoura.cards.rhythm.computeCircularHourStats
import md.thomas.openoura.cards.rhythm.fitGeneralCosinor24h
import md.thomas.openoura.cards.rhythm.formatClockHm
import md.thomas.openoura.cards.rhythm.formatSignedDeltaF
import md.thomas.openoura.cards.rhythm.formatSignedMinutes
import md.thomas.openoura.cards.rhythm.signedCircularDiffHours
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Units
import md.thomas.openoura.qa.AdversarialEnginesStressTest.Companion.assertAllNumbersFinite
import md.thomas.openoura.trends.BaselineConfig
import md.thomas.openoura.trends.BezierConfig
import md.thomas.openoura.trends.DailyPoint
import md.thomas.openoura.trends.DataProvenance
import md.thomas.openoura.trends.DateWindow
import md.thomas.openoura.trends.Point2D
import md.thomas.openoura.trends.QualityStatus
import md.thomas.openoura.trends.SleepRegularityDisplayConverter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.buildCubicBezierSegments
import md.thomas.openoura.trends.computePersonalBaselines
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.linearQuantile
import md.thomas.openoura.trends.normalizeY
import md.thomas.openoura.trends.splitContiguousRuns
import md.thomas.openoura.ui.NightWindow
import md.thomas.openoura.ui.clockAt
import md.thomas.openoura.ui.computeMonotoneTangents
import md.thomas.openoura.ui.hm2min
import md.thomas.openoura.ui.hourTicks
import md.thomas.openoura.ui.nightWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs

/**
 * Exhaustive chart coordinate, Bézier interpolation, axis normalization, formatting, and
 * degenerate statistical boundary stress tests:
 * - Collapsed bounds (`min == max`), single-point series, constant all-equal series, empty series
 * - Extreme floating-point spans (`1e30f`, `1e300`, negative ranges, zero/negative viewport height)
 * - Inverted Bézier Y-clamping bounds & non-finite intensity/points
 * - Fritsch-Carlson monotone slope-limiter float overflow (`a*a + b*b` -> `hypot`)
 * - Polysomnograph time-axis & tick generation under malformed inputs
 * - Constant-series correlation / OLS / Fisher-Z / HRV stress index (`0/0` prevention)
 */
class ChartMathAndBoundaryStressTest {

    // ── 1. Y-Axis Normalization (normalizeY) ─────────────────────────────────────────────────

    @Test
    fun normalizeY_collapsedBoundsExtremeSpansAndNonFiniteInputs_alwaysFinite() {
        val heights = listOf(-100f, 0f, 1f, 200f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        val bounds = listOf(
            50.0 to 50.0,               // min == max
            0.0 to 0.0,                 // zero bounds
            -100.0 to -100.0,           // equal negative bounds
            10.0 to 10.0 + 1e-15,       // sub-epsilon span
            100.0 to 50.0,              // inverted bounds (lower > upper)
            -500.0 to -100.0,           // negative span
            -1e100 to 1e100,            // extreme span
            Double.NaN to 100.0,
            0.0 to Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY to Double.POSITIVE_INFINITY,
        )
        val probeValues = listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1e100, -100.0, 0.0, 50.0, 100.0, 1e100)

        for (h in heights) {
            for ((lo, hi) in bounds) {
                for (v in probeValues) {
                    val y = normalizeY(v, lo, hi, h)
                    assertTrue(
                        "normalizeY($v, $lo, $hi, $h) produced non-finite $y",
                        y.isFinite(),
                    )
                }
            }
        }
        // Verify exact collapsed-range midpoint invariant
        assertEquals(120f, normalizeY(50.0, 50.0, 50.0, 240f), 1e-4f)
    }

    // ── 2. Catmull-Rom Cubic Bézier & Gap Splitting ──────────────────────────────────────────

    @Test
    fun buildCubicBezierSegments_emptySingleConstantExtremeAndInvertedClampBounds_neverCrashOrNan() {
        // Empty and single-point series -> empty segments
        assertTrue(buildCubicBezierSegments(emptyList()).isEmpty())
        assertTrue(buildCubicBezierSegments(listOf(Point2D(10f, 20f))).isEmpty())

        val seriesCases = listOf(
            // Constant all-equal Y
            List(12) { i -> Point2D(i * 10f, 42f) },
            // 2 points only
            listOf(Point2D(0f, 100f), Point2D(50f, 100f)),
            // Duplicate X coordinates
            listOf(Point2D(10f, 10f), Point2D(10f, 50f), Point2D(10f, 20f)),
            // Alternating extreme spikes
            listOf(Point2D(0f, -1e20f), Point2D(1f, 1e20f), Point2D(2f, -1e20f), Point2D(3f, 1e20f)),
            // Mixed NaN/Infinity points that must be stripped cleanly
            listOf(Point2D(Float.NaN, 1f), Point2D(0f, 10f), Point2D(10f, Float.POSITIVE_INFINITY), Point2D(20f, 30f), Point2D(30f, 25f)),
        )

        val configs = listOf(
            BezierConfig(intensity = 0.25f, clampControlPoints = false),
            BezierConfig(intensity = 0.25f, clampControlPoints = true),
            // Regression test: inverted clampMinY > clampMaxY previously threw IllegalArgumentException!
            BezierConfig(intensity = 0.4f, clampControlPoints = true, clampMinY = 200f, clampMaxY = 10f),
            // Regression test: one-sided clampMinY above max(pPrev.y, pCurr.y) previously crashed!
            BezierConfig(intensity = 0.4f, clampControlPoints = true, clampMinY = 500f, clampMaxY = null),
            // Regression test: one-sided clampMaxY below min(pPrev.y, pCurr.y) previously crashed!
            BezierConfig(intensity = 0.4f, clampControlPoints = true, clampMinY = null, clampMaxY = -500f),
            // Non-finite intensity and clamp bounds
            BezierConfig(intensity = Float.NaN, clampControlPoints = true, clampMinY = Float.NaN, clampMaxY = Float.POSITIVE_INFINITY),
            BezierConfig(intensity = Float.POSITIVE_INFINITY, clampControlPoints = true),
        )

        for (pts in seriesCases) {
            for (cfg in configs) {
                val segs = buildCubicBezierSegments(pts, cfg)
                assertAllNumbersFinite(segs, "bezier($cfg)")
            }
        }
    }

    @Test
    fun splitContiguousRuns_handlesEmptySingleUnsortedDuplicatesAndMultiYearGaps() {
        assertTrue(splitContiguousRuns<Double>(emptyList()).isEmpty())

        val d0 = LocalDate.of(2028, 2, 27)
        val single = splitContiguousRuns(listOf(d0 to 1.0))
        assertEquals(1, single.size)
        assertEquals(1, single[0].size)

        // Unsorted with leap-day bridge (Feb 27, 28, 29, Mar 1) + duplicate date + 5-year jump
        val items = listOf(
            LocalDate.of(2028, 3, 1) to 4.0,
            LocalDate.of(2028, 2, 28) to 2.0,
            LocalDate.of(2028, 2, 29) to 3.0,
            LocalDate.of(2028, 2, 28) to 2.5,
            LocalDate.of(2028, 2, 27) to 1.0,
            LocalDate.of(2033, 5, 1) to 9.0,
        )
        val runs = splitContiguousRuns(items, maxGapDays = 1L)
        assertEquals(2, runs.size)
        assertEquals(5, runs[0].size)
        assertEquals(1, runs[1].size)
    }

    // ── 3. Fritsch-Carlson Monotone Cubic Tangent Solver (Charts.kt) ─────────────────────────

    @Test
    fun computeMonotoneTangents_constantDuplicateXExtremeSlopesAndSawtooth_neverOverflowToNan() {
        // Empty & single point -> null
        assertNull(computeMonotoneTangents(floatArrayOf(), floatArrayOf()))
        assertNull(computeMonotoneTangents(floatArrayOf(0f), floatArrayOf(10f)))

        // Duplicate X -> graceful null (triggers polyline fallback in monotonePath)
        assertNull(computeMonotoneTangents(floatArrayOf(0f, 5f, 5f, 10f), floatArrayOf(1f, 2f, 3f, 4f)))

        // Constant all-equal Y -> all tangents must be 0f
        val flatT = computeMonotoneTangents(floatArrayOf(0f, 10f, 20f, 30f), floatArrayOf(50f, 50f, 50f, 50f))
        assertNotNull(flatT)
        assertTrue(flatT!!.all { it == 0f })

        // Alternating sawtooth -> interior tangents must flatten to 0f (no synthetic overshoot peaks)
        val sawT = computeMonotoneTangents(floatArrayOf(0f, 1f, 2f, 3f, 4f), floatArrayOf(0f, 100f, 0f, 100f, 0f))
        assertNotNull(sawT)
        assertEquals(0f, sawT!![1], 1e-6f)
        assertEquals(0f, sawT[2], 1e-6f)
        assertEquals(0f, sawT[3], 1e-6f)

        // Extreme steep slope where float32 `a*a + b*b` previously overflowed to Infinity -> NaN!
        val steepT = computeMonotoneTangents(
            floatArrayOf(0f, 1e-5f, 2e-5f, 100f),
            floatArrayOf(0f, 1e25f, 2e25f, 2e25f + 1f),
        )
        if (steepT != null) {
            assertTrue("All monotone tangents must be finite", steepT.all { it.isFinite() })
        }

        // Non-finite coordinates -> safe null
        assertNull(computeMonotoneTangents(floatArrayOf(0f, Float.NaN, 2f), floatArrayOf(1f, 2f, 3f)))
        assertNull(computeMonotoneTangents(floatArrayOf(0f, 1f, 2f), floatArrayOf(1f, Float.POSITIVE_INFINITY, 3f)))
    }

    // ── 4. Sleep Regularity Converter, Quantiles & Zero-MAD Baselines ────────────────────────

    @Test
    fun sleepRegularityConverterAndBaselineMath_zeroSpreadAndInvalidQuantiles_stayFinite() {
        for (raw in -20..120) {
            val converted = SleepRegularityDisplayConverter.convert(raw)
            if (raw in 0..100) {
                assertNotNull("Score $raw must convert cleanly", converted)
                assertEquals(raw, converted!!.rawScore)
            } else {
                assertNull("Out-of-range score $raw must return null", converted)
            }
        }

        // linearQuantile with NaN/Inf/empty/single
        assertNull(linearQuantile(emptyList(), 0.5))
        assertNull(linearQuantile(listOf(10.0, 20.0), Double.NaN))
        assertNull(linearQuantile(listOf(10.0, 20.0), Double.POSITIVE_INFINITY))
        assertEquals(42.0, linearQuantile(listOf(42.0), 0.75)!!, 1e-9)
        assertEquals(10.0, exactMedian(listOf(Double.NaN, 10.0, Double.POSITIVE_INFINITY))!!, 1e-9)

        // Constant all-equal series -> MAD == 0 -> zeroSpread = true, robustZ = null (never NaN!)
        val start = LocalDate.of(2026, 1, 1)
        val constantMap = (0 until 30).associate { i ->
            val d = start.plusDays(i.toLong())
            d to DailyPoint(
                localDay = d,
                metricId = "hrv",
                value = 60.0,
                unit = "ms",
                qualityStatus = QualityStatus.VALID,
                eligibility = true,
                sourceRecordIds = listOf("r$i"),
                provenance = DataProvenance.STORED_DERIVED,
            )
        }
        val window = DateWindow(start, start.plusDays(29), inclusiveDays = 30)
        val baselines = computePersonalBaselines(
            allPoints = constantMap,
            window = window,
            config = BaselineConfig(lowerQuantile = Double.NaN, upperQuantile = Double.POSITIVE_INFINITY),
        )
        assertAllNumbersFinite(baselines, "baselines.constantZeroMad")
        val mature = baselines.last()
        assertTrue(mature.zeroSpread)
        assertNull("Zero-MAD robustZ must be null, never NaN", mature.robustZ)
        assertEquals(60.0, mature.baselineMedian!!, 1e-9)
    }

    // ── 5. Polysomnograph Helpers & Formatting Boundaries ────────────────────────────────────

    @Test
    fun polysomnographAndUnitFormatters_handleMalformedTimesExtremeValuesAndNonFinite() {
        val badTimes = listOf(null, "", "bad", ":", "99:99", "-999999:00", "25:70", "00:00", "23:59")
        for (t in badTimes) {
            val mins = hm2min(t)
            assertTrue("hm2min($t) must be within [0, 1439], got $mins", mins in 0..1439)
        }

        val win = nightWindow(NightRow(start = "23:59", end = "00:01"))
        assertEquals(2, win.span)
        assertTrue(hourTicks(win).size <= 48)

        // Degenerate huge or inverted NightWindow must stay bounded
        val hugeWin = NightWindow(-100_000, 100_000, 200_000)
        assertTrue(hourTicks(hugeWin).size <= 48)
        assertTrue(hourTicks(NightWindow(500, 100, 1)).isEmpty())

        for (f in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -10.0, -0.5, 0.0, 0.5, 1.0, 10.0)) {
            val label = clockAt(win, f)
            if (!f.isFinite()) {
                assertEquals("--:--", label)
            } else {
                assertFalse("clockAt($f) must never contain negative sign: $label", label.startsWith("-"))
            }
            assertTrue(label.contains(":"))
        }

        // Units & TrendMetric formatters must never throw or emit "NaN" / "Infinity"
        val nastyDoubles = listOf(null, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.0, 0.0, -1e12, 1e12)
        for (v in nastyDoubles) {
            for (s in listOf(
                Units.fmtTempF(v, decimals = -2),
                Units.fmtTempFNumber(v, decimals = -1),
                Units.fmtDeltaTempF(v, decimals = -1),
                Units.fmtMiles(v),
                Units.fmtCal(v),
                Units.fmtDurationSeconds(v),
                formatClockHm(v),
                formatSignedMinutes(v),
                formatSignedDeltaF(v),
            )) {
                assertFalse("Formatter emitted NaN: $s", s.contains("NaN", ignoreCase = true))
                assertFalse("Formatter emitted Infinity: $s", s.contains("Infinity", ignoreCase = true))
            }
            for (metric in TrendMetric.entries) {
                val fv = metric.formatValue(v)
                val fd = metric.formatSignedDelta(v)
                assertFalse(fv.contains("NaN", ignoreCase = true) || fv.contains("Infinity", ignoreCase = true))
                assertFalse(fd.contains("NaN", ignoreCase = true) || fd.contains("Infinity", ignoreCase = true))
                if (v != null) {
                    val ft = metric.formatAxisTick(v)
                    assertFalse(ft.contains("NaN", ignoreCase = true) || ft.contains("Infinity", ignoreCase = true))
                }
            }
        }
        // ftInToMeters overflow safety
        assertTrue(Units.ftInToMeters(Int.MAX_VALUE, Int.MAX_VALUE) > 0.0)
        assertEquals(0 to 0, Units.mToFeetInches(Double.NaN))
    }

    // ── 6. Statistical / Correlation / Cosinor / HRV Degenerate Boundaries ───────────────────

    @Test
    fun statisticalAndSignalEngines_constantSinglePointAndCollinearSeries_neverProduceNan() {
        val constant10 = List(10) { 50.0 }
        val linear10 = List(10) { it.toDouble() }
        val negLinear10 = List(10) { -it.toDouble() }

        // Zero-variance constant series -> null correlation & null OLS (never 0/0 = NaN!)
        assertNull(pearsonCorrelation(constant10, linear10))
        assertNull(spearmanCorrelation(constant10, linear10))
        assertNull(olsLinearFit(constant10, linear10))
        assertNull(computeHedgesG(constant10, constant10))

        // Perfect collinear r = +1.0 & r = -1.0 -> Fisher Z & p-value must remain finite!
        for (r in listOf(-1.0, -0.9999999999, 0.0, 0.9999999999, 1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            val ci = fisherZConfidenceInterval(r, 25)
            val p = correlationTwoSidedPValue(r, 25)
            assertAllNumbersFinite(ci, "fisherZ($r)")
            assertAllNumbersFinite(p, "corrP($r)")
        }
        assertAllNumbersFinite(computeBivariateLink(linear10.zip(linear10)), "bivariate.perfectPos")
        assertAllNumbersFinite(computeBivariateLink(linear10.zip(negLinear10)), "bivariate.perfectNeg")
        assertAllNumbersFinite(computeBivariateLink(constant10.zip(constant10)), "bivariate.constant")

        // Benjamini-Hochberg on edge p-values
        val bh = benjaminiHochberg(listOf(null, 0.0, 1.0, 0.001, Double.NaN, Double.POSITIVE_INFINITY, 0.5))
        assertAllNumbersFinite(bh, "benjaminiHochberg")

        // Two-group bootstrap effect with identical constant arms (sd == 0)
        val effConst = computeTwoGroupEffect("A", constant10, "B", constant10, minPerGroup = 5, iterations = 100, seed = 7L)
        assertAllNumbersFinite(effConst, "twoGroup.constant")

        // HRV cardiology math on constant identical IBI series (zero variance, zero successive diffs)
        val hrvConst = computeCardiologyHrv(List(60) { 800.0 })
        assertAllNumbersFinite(hrvConst, "cardiologyHrv.constant")
        assertEquals(0.0, hrvConst.sdnnMs!!, 1e-9)
        assertEquals(0.0, hrvConst.rmssdMs!!, 1e-9)
        assertAllNumbersFinite(computeCardiologyHrv(listOf(800.0)), "cardiologyHrv.single")
        assertAllNumbersFinite(computeCardiologyHrv(emptyList()), "cardiologyHrv.empty")

        // Cosinor & circular clock math on constant / empty / 1-point / NaN series
        assertAllNumbersFinite(fitCosinor24h(List(24) { 1.5 }), "cosinor24h.constant")
        assertAllNumbersFinite(fitCosinor24h(List(24) { Double.NaN }), "cosinor24h.nan")
        assertAllNumbersFinite(fitGeneralCosinor24h(mapOf(0 to 60.0, 12 to 60.0)), "generalCosinor.sparse")
        assertAllNumbersFinite(fitGeneralCosinor24h((0..23).associateWith { 60.0 }), "generalCosinor.constant")
        assertAllNumbersFinite(computeCircularHourStats(emptyList()), "circular.empty")
        assertAllNumbersFinite(computeCircularHourStats(listOf(23.5, 0.5, Double.NaN)), "circular.midnightAndNan")
        assertTrue(abs(signedCircularDiffHours(23.5, 0.5) - 1.0) < 1e-6)
    }
}
