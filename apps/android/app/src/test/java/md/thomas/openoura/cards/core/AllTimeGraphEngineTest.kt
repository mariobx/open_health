package md.thomas.openoura.cards.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.sin

class AllTimeGraphEngineTest {

    private fun generateDailySeries(
        days: Int,
        startDate: LocalDate = LocalDate.of(2017, 1, 1),
        valueAt: (Int) -> Double = { i -> 50.0 + i.toDouble() },
    ): List<AllTimePoint> = (0 until days).map { i ->
        AllTimePoint(
            day = startDate.plusDays(i.toLong()).toString(),
            value = valueAt(i),
        )
    }

    @Test
    fun `empty and non-finite inputs return null stats and empty render list`() {
        assertNull(AllTimeGraphEngine.slice(emptyList(), AllTimeRange.ALL))
        assertTrue(AllTimeGraphEngine.downsampleForRender(emptyList()).isEmpty())

        val invalid = listOf(
            AllTimePoint("2026-12-14", Double.NaN),
            AllTimePoint("2026-12-15", Double.POSITIVE_INFINITY),
            AllTimePoint("2026-12-16", Double.NEGATIVE_INFINITY),
            AllTimePoint("   ", 60.0),
        )
        assertNull(AllTimeGraphEngine.slice(invalid, AllTimeRange.ALL))
        assertTrue(AllTimeGraphEngine.downsampleForRender(invalid).isEmpty())
    }

    @Test
    fun `filters NaN and infinite points while keeping valid entries`() {
        val mixed = listOf(
            AllTimePoint("2026-12-14", 50.0),
            AllTimePoint("2026-12-15", Double.NaN),
            AllTimePoint("2026-12-16", 60.0),
            AllTimePoint("2026-12-17", Double.POSITIVE_INFINITY),
            AllTimePoint("2026-12-18", 70.0),
        )
        val stats = AllTimeGraphEngine.slice(mixed, AllTimeRange.ALL)
        assertNotNull(stats)
        stats!!
        assertEquals(3, stats.visible.size)
        assertEquals(3, stats.totalRecordedDays)
        assertEquals(50.0, stats.min, 1e-9)
        assertEquals(70.0, stats.max, 1e-9)
        assertEquals(60.0, stats.mean, 1e-9)
        assertEquals(60.0, stats.median, 1e-9)
        assertEquals(55.0, stats.p25, 1e-9)
        assertEquals(65.0, stats.p75, 1e-9)
    }

    @Test
    fun `single-day series computes exact finite stats without error`() {
        val one = listOf(AllTimePoint("2026-12-17", 62.5, "resting"))
        val stats = AllTimeGraphEngine.slice(one, AllTimeRange.D7)
        assertNotNull(stats)
        stats!!
        assertEquals(1, stats.visible.size)
        assertEquals(1, stats.totalRecordedDays)
        assertEquals("2026-12-17", stats.startDay)
        assertEquals("2026-12-17", stats.endDay)
        assertEquals(62.5, stats.min, 1e-9)
        assertEquals(62.5, stats.max, 1e-9)
        assertEquals(62.5, stats.mean, 1e-9)
        assertEquals(62.5, stats.median, 1e-9)
        assertEquals(62.5, stats.p25, 1e-9)
        assertEquals(62.5, stats.p75, 1e-9)
        assertEquals(one, AllTimeGraphEngine.downsampleForRender(one))
    }

    @Test
    fun `constant series with min equal to max stays finite across slicing and downsampling`() {
        val constant = generateDailySeries(days = 400) { 98.6 }
        val stats = AllTimeGraphEngine.slice(constant, AllTimeRange.ALL)!!
        assertEquals(400, stats.visible.size)
        assertEquals(98.6, stats.min, 1e-9)
        assertEquals(98.6, stats.max, 1e-9)
        assertEquals(98.6, stats.mean, 1e-9)
        assertEquals(98.6, stats.median, 1e-9)
        assertEquals(98.6, stats.p25, 1e-9)
        assertEquals(98.6, stats.p75, 1e-9)

        val downsampled = AllTimeGraphEngine.downsampleForRender(stats.visible, maxBuckets = 100)
        assertTrue(downsampled.size <= 100)
        assertTrue(downsampled.all { it.value.isFinite() && it.value == 98.6 })
        assertEquals(constant.first().day, downsampled.first().day)
        assertEquals(constant.last().day, downsampled.last().day)
    }

    @Test
    fun `30-day series slices D7, D30, D90, Y1, and ALL accurately`() {
        val series = generateDailySeries(days = 30, startDate = LocalDate.of(2026, 11, 18)) { i -> (i + 1).toDouble() }

        val d7 = AllTimeGraphEngine.slice(series, AllTimeRange.D7)!!
        assertEquals(7, d7.visible.size)
        assertEquals(30, d7.totalRecordedDays)
        assertEquals(24.0, d7.min, 1e-9)
        assertEquals(30.0, d7.max, 1e-9)
        assertEquals(27.0, d7.median, 1e-9)

        val d30 = AllTimeGraphEngine.slice(series, AllTimeRange.D30)!!
        assertEquals(30, d30.visible.size)
        assertEquals(1.0, d30.min, 1e-9)
        assertEquals(30.0, d30.max, 1e-9)
        assertEquals(15.5, d30.mean, 1e-9)
        assertEquals(15.5, d30.median, 1e-9)

        assertEquals(30, AllTimeGraphEngine.slice(series, AllTimeRange.D90)!!.visible.size)
        assertEquals(30, AllTimeGraphEngine.slice(series, AllTimeRange.Y1)!!.visible.size)
        assertEquals(30, AllTimeGraphEngine.slice(series, AllTimeRange.ALL)!!.visible.size)
    }

    @Test
    fun `1-year shuffled series sorts chronologically and slices exact windows`() {
        val ordered = generateDailySeries(days = 365, startDate = LocalDate.of(2025, 12, 18)) { i -> 40.0 + (i % 50) }
        val shuffled = ordered.reversed()

        assertEquals(7, AllTimeGraphEngine.slice(shuffled, AllTimeRange.D7)!!.visible.size)
        assertEquals(30, AllTimeGraphEngine.slice(shuffled, AllTimeRange.D30)!!.visible.size)
        assertEquals(90, AllTimeGraphEngine.slice(shuffled, AllTimeRange.D90)!!.visible.size)

        val y1 = AllTimeGraphEngine.slice(shuffled, AllTimeRange.Y1)!!
        assertEquals(365, y1.visible.size)
        assertEquals("2025-12-18", y1.startDay)
        assertEquals("2026-12-17", y1.endDay)
        assertEquals(365, y1.totalRecordedDays)
    }

    @Test
    fun `10-year 3650-day series slices cleanly and downsampling preserves global extrema and order`() {
        val peakIndex = 1423
        val valleyIndex = 2891
        val tenYears = generateDailySeries(days = 3650, startDate = LocalDate.of(2016, 12, 20)) { i ->
            when (i) {
                peakIndex -> 148.5
                valleyIndex -> 19.2
                else -> 60.0 + 12.0 * sin(i / 17.0)
            }
        }

        val allStats = AllTimeGraphEngine.slice(tenYears, AllTimeRange.ALL)!!
        assertEquals(3650, allStats.visible.size)
        assertEquals(3650, allStats.totalRecordedDays)
        assertEquals(19.2, allStats.min, 1e-9)
        assertEquals(148.5, allStats.max, 1e-9)

        val y1Stats = AllTimeGraphEngine.slice(tenYears, AllTimeRange.Y1)!!
        assertEquals(365, y1Stats.visible.size)
        assertEquals(3650, y1Stats.totalRecordedDays)

        val downsampled = AllTimeGraphEngine.downsampleForRender(allStats.visible, maxBuckets = 240)
        assertTrue("Expected <= 240 points, got ${downsampled.size}", downsampled.size <= 240)
        assertTrue("Expected > 200 points for 10y series, got ${downsampled.size}", downsampled.size >= 200)
        assertTrue(downsampled.all { it.value.isFinite() })

        for (i in 1 until downsampled.size) {
            assertTrue(
                "Out of order at $i: ${downsampled[i - 1].day} vs ${downsampled[i].day}",
                downsampled[i - 1].day <= downsampled[i].day,
            )
        }

        assertEquals(tenYears.first(), downsampled.first())
        assertEquals(tenYears.last(), downsampled.last())
        assertTrue("Global peak missing from downsampled output", downsampled.any { it == tenYears[peakIndex] })
        assertTrue("Global valley missing from downsampled output", downsampled.any { it == tenYears[valleyIndex] })
    }

    @Test
    fun `calendar gap slicing honors actual date window instead of raw point count`() {
        val gapped = listOf(
            AllTimePoint("2025-01-01", 45.0),
            AllTimePoint("2026-12-15", 58.0),
            AllTimePoint("2026-12-17", 61.0),
        )
        val d7 = AllTimeGraphEngine.slice(gapped, AllTimeRange.D7)!!
        assertEquals(2, d7.visible.size)
        assertEquals("2026-12-15", d7.startDay)
        assertEquals("2026-12-17", d7.endDay)
        assertEquals(3, d7.totalRecordedDays)

        val all = AllTimeGraphEngine.slice(gapped, AllTimeRange.ALL)!!
        assertEquals(3, all.visible.size)
        assertEquals("2025-01-01", all.startDay)
    }

    @Test
    fun `deltaVsAverage computes positive, negative, zero, and non-finite cases safely`() {
        val above = AllTimeGraphEngine.deltaVsAverage(value = 66.0, mean = 60.0)
        assertEquals(6.0, above.deltaAbs, 1e-6)
        assertEquals(10.0, above.deltaPct!!, 1e-6)
        assertEquals("+10.0% above avg", above.summaryText)
        assertEquals("+10.0%", above.shortPctText)
        assertEquals(1, above.direction)

        val below = AllTimeGraphEngine.deltaVsAverage(value = 45.0, mean = 60.0)
        assertEquals(-15.0, below.deltaAbs, 1e-6)
        assertEquals(-25.0, below.deltaPct!!, 1e-6)
        assertEquals("-25.0% below avg", below.summaryText)
        assertEquals("-25.0%", below.shortPctText)
        assertEquals(-1, below.direction)

        val exact = AllTimeGraphEngine.deltaVsAverage(value = 60.0, mean = 60.0)
        assertEquals(0.0, exact.deltaAbs, 1e-6)
        assertEquals("At avg", exact.summaryText)
        assertEquals("0.0%", exact.shortPctText)
        assertEquals(0, exact.direction)

        val zeroMean = AllTimeGraphEngine.deltaVsAverage(value = 2.5, mean = 0.0, decimals = 1)
        assertNull(zeroMean.deltaPct)
        assertEquals("+2.5 above avg", zeroMean.summaryText)
        assertEquals(1, zeroMean.direction)

        val nanCase = AllTimeGraphEngine.deltaVsAverage(value = Double.NaN, mean = 50.0)
        assertEquals("At avg", nanCase.summaryText)
        assertTrue(nanCase.deltaAbs.isFinite())
    }

    @Test
    fun `inferBiometricMetricKey maps absolute skin temp to temp but keeps delta and derived cards null`() {
        assertEquals("temp", inferBiometricMetricKey("Current Skin Temperature", "°F"))
        assertEquals("temp", inferBiometricMetricKey("Skin temp", "°C"))
        assertNull(inferBiometricMetricKey("Skin temp delta", "°F"))
        assertNull(inferBiometricMetricKey("Temp Volatility & Drift", "°F"))
        assertNull(inferBiometricMetricKey("Temperature Deviation", "±°F"))
        assertNull(inferBiometricMetricKey("Heart Rate vs Temp (Q10)", "bpm/°F"))
    }

    @Test
    fun `parseNativeBiometricSeries converts temp raw and bucketed Celsius points to Fahrenheit`() {
        val rawTempJson = """
            {
              "resolution": "raw",
              "series": {
                "temp": {
                  "mode": "raw",
                  "unit": "°C",
                  "label": "Skin Temperature",
                  "total_samples": 1,
                  "decimated": false,
                  "points": [{"t": 1700000000, "local": "2026-12-22 06:00", "v": 37.0}]
                }
              }
            }
        """.trimIndent()
        val rawTemp = parseNativeBiometricSeries(rawTempJson, "temp")!!
        assertEquals("°F", rawTemp.unit)
        assertEquals(98.6, rawTemp.samples.single().median, 1e-6)

        val bucketTempJson = """
            {
              "resolution": "15m",
              "series": {
                "temp": {
                  "mode": "bucketed",
                  "unit": "°C",
                  "label": "Skin Temperature",
                  "total_samples": 5,
                  "decimated": false,
                  "points": [{
                    "t": 1700000000,
                    "local": "2026-12-22 06:00",
                    "min": 36.0,
                    "p25": 36.5,
                    "median": 37.0,
                    "p75": 37.5,
                    "max": 38.0,
                    "mean": 37.0,
                    "count": 5
                  }]
                }
              }
            }
        """.trimIndent()
        val bucketTemp = parseNativeBiometricSeries(bucketTempJson, "temp")!!
        assertEquals("°F", bucketTemp.unit)
        val s = bucketTemp.samples.single()
        assertEquals(96.8, s.min, 1e-6)
        assertEquals(97.7, s.p25, 1e-6)
        assertEquals(98.6, s.median, 1e-6)
        assertEquals(99.5, s.p75, 1e-6)
        assertEquals(100.4, s.max, 1e-6)
        assertEquals(98.6, s.mean, 1e-6)

        val rawHrJson = """
            {
              "resolution": "raw",
              "series": {
                "hr": {
                  "mode": "raw",
                  "unit": "bpm",
                  "label": "Heart Rate",
                  "total_samples": 1,
                  "decimated": false,
                  "points": [{"t": 1700000000, "local": "2026-12-22 06:00", "v": 60.0}]
                }
              }
            }
        """.trimIndent()
        val rawHr = parseNativeBiometricSeries(rawHrJson, "hr")!!
        assertEquals("bpm", rawHr.unit)
        assertEquals(60.0, rawHr.samples.single().median, 1e-6)
    }

    @Test
    fun `TrendOverlayEngine computes SMA EMA median IQR OLS and MinMax overlays accurately`() {
        val ts = (0 until 10).map { it.toLong() * 86_400L }
        val ramp = (0 until 10).map { 50.0 + it.toDouble() } // exact +1.0/day = +7.0/week

        val sma = TrendOverlayEngine.compute(ts, ramp, TrendAggregationMode.SMA, windowCount = 3)
        assertEquals(51.0, sma.line[2]!!, 1e-6)
        assertEquals(58.0, sma.line[9]!!, 1e-6)

        val ema = TrendOverlayEngine.compute(ts, ramp, TrendAggregationMode.EMA, windowCount = 3)
        assertEquals(50.0, ema.line[0]!!, 1e-6)
        assertTrue(ema.line[9]!! > ema.line[0]!! && ema.line[9]!! < 59.0)

        val med = TrendOverlayEngine.compute(ts, ramp, TrendAggregationMode.ROLLING_MEDIAN, windowCount = 3)
        assertEquals(51.0, med.line[2]!!, 1e-6)
        assertEquals(58.0, med.line[9]!!, 1e-6)

        val iqr = TrendOverlayEngine.compute(ts, ramp, TrendAggregationMode.ROLLING_IQR, windowCount = 5)
        for (i in 4 until 10) {
            assertTrue(iqr.lowerBand[i]!! <= iqr.line[i]!!)
            assertTrue(iqr.line[i]!! <= iqr.upperBand[i]!!)
        }

        val mm = TrendOverlayEngine.compute(ts, ramp, TrendAggregationMode.MIN_MAX_ENVELOPE, windowCount = 3)
        assertEquals(57.0, mm.lowerBand[9]!!, 1e-6)
        assertEquals(59.0, mm.upperBand[9]!!, 1e-6)

        val ols = TrendOverlayEngine.compute(ts, ramp, TrendAggregationMode.LINEAR_OLS, windowCount = 5)
        assertEquals(7.0, ols.slopePerWeek!!, 1e-6)
        assertEquals(50.0, ols.line[0]!!, 1e-6)
        assertEquals(59.0, ols.line[9]!!, 1e-6)
    }

    @Test
    fun `parseNativeBiometricSeries reads native_count and per-series resolution`() {
        val json = """
            {
              "resolution": "auto",
              "series": {
                "hr": {
                  "mode": "bucketed",
                  "resolution": "5m",
                  "unit": "bpm",
                  "label": "Heart Rate",
                  "native_count": 4321,
                  "decimated": false,
                  "points": [{"t": 1700000000, "local": "2026-12-22 06:00", "min": 55, "p25": 58, "median": 60, "p75": 64, "max": 72, "mean": 61, "count": 12}]
                }
              }
            }
        """.trimIndent()
        val parsed = parseNativeBiometricSeries(json, "hr")!!
        assertEquals(4321L, parsed.totalSamples)
        assertEquals("5m", parsed.resolution)
    }
}
