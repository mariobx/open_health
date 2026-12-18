package md.thomas.openoura.cards.links

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs

class LinksVisualEngineTest {

    // ── Widget 12: Dual-Axis Overnight Temp-HR Divergence Curve ───────────────────────────────

    @Test
    fun nocturnalTempHrCurveGatesWhenSeriesTooShort() {
        val sparse = NightRow(
            ymd = "2026-12-10",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            series = NightSeries(
                hr = List(10) { 55.0 }, // < 12 samples
                temp = List(10) { 35.5 },
            ),
        )
        val res = computeNocturnalTempHrCurve(Summary(nights = listOf(sparse)))
        assertTrue(res.state is CardState.NeedsData)
        assertTrue(res.points.isEmpty())
    }

    @Test
    fun nocturnalTempHrCurveHonorsTempSpanAndDetectsNegativeCouplingInFahrenheit() {
        // Classic healthy sleep onset cascade: finger skin temp warms from 34.5°C to 36.2°C while HR drops 68 -> 50 bpm.
        // tempSpan stops at 0.70 so last 30% of night MUST have tempF == null!
        val hrTrace = List(24) { i -> 68.0 - i * 0.75 }
        val tempCTrace = List(18) { i -> 34.5 + i * 0.10 }
        val night = NightRow(
            ymd = "2026-12-12",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            series = NightSeries(
                hr = hrTrace,
                temp = tempCTrace,
                tempSpan = listOf(0.0, 0.70),
            ),
        )
        val res = computeNocturnalTempHrCurve(Summary(nights = listOf(night)))
        assertEquals(CardState.Ready, res.state)
        assertEquals(TEMP_HR_GRID_POINTS, res.points.size)
        assertEquals(0.0, res.tempSpanStart, 1e-6)
        assertEquals(0.70, res.tempSpanEnd, 1e-6)

        // Verify points beyond 0.70 strictly have tempF == null (never stretched across missing tail!)
        val uncovered = res.points.filter { it.progressFrac > 0.70 + 1e-6 }
        assertTrue("Expected uncovered points after 0.70", uncovered.isNotEmpty())
        for (p in uncovered) {
            assertNull("Temp must be null outside tempSpan at frac=${p.progressFrac}", p.tempF)
            assertFalse(p.isThermoregulatoryDivergence)
        }

        // Verify covered points are in °F (approx 94.1°F to 97.2°F) and negative coupling r < -0.9
        val covered = res.points.filter { it.tempF != null }
        assertTrue(covered.size >= 25)
        assertEquals(Units.cToF(34.5), res.onsetTempF!!, 0.2)
        assertTrue("Expected warming in °F > 2.5°F", res.skinWarmingF!! > 2.5)
        assertTrue("Expected HR drop > 12 bpm", res.hrDropBpm!! > 12.0)
        assertTrue("Expected strong negative coupling r", res.pearsonR!! < -0.9)
        assertTrue("Expected strong negative spearman rho", res.spearmanRho!! < -0.9)
        assertTrue("Expected high thermoregulatory divergence share", res.divergenceSharePct > 80.0)
    }

    // ── Widget 13: Bedtime Sweet-Spot Arch ────────────────────────────────────────────────────

    @Test
    fun bedtimeSweetSpotGatesBelowTenNights() {
        val base = LocalDate.of(2026, 12, 1)
        val nights = (0 until 9).map { i ->
            NightRow(
                ymd = base.plusDays(i.toLong()).toString(),
                start = "22:30",
                end = "06:30",
                inBedH = 8.0,
                hrvMs = 65.0,
            )
        }
        val res = computeBedtimeSweetSpot(Summary(nights = nights))
        assertTrue(res.state is CardState.NeedsData)
        assertFalse(res.hrv.available)
        assertEquals(9, res.hrv.nightCount)
    }

    @Test
    fun bedtimeSweetSpotFindsInvertedUPeakAround2230To2330() {
        val base = LocalDate.of(2026, 11, 1)
        // Construct 24 nights spanning 20:30 to 01:30 where HRV peaks sharply around 22:45 (22.75h)
        val bedHours = listOf(
            20.5, 20.75, 21.0, 21.25, 21.5, 21.75,
            22.0, 22.25, 22.5, 22.5, 22.75, 22.75,
            23.0, 23.0, 23.25, 23.5, 23.75, 24.0,
            24.25, 24.5, 24.75, 25.0, 25.25, 22.75, // latest night hits 22:45 sweet spot
        )
        val nights = bedHours.mapIndexed { idx, h ->
            val wrapped = if (h >= 24.0) h - 24.0 else h
            val hh = wrapped.toInt()
            val mm = ((wrapped - hh) * 60.0).toInt()
            val startStr = "%02d:%02d".format(hh, mm)
            val dist = abs(h - 22.75)
            val hrv = (82.0 - 11.0 * dist * dist).coerceAtLeast(35.0)
            val deep = (24.0 - 3.0 * dist * dist).coerceAtLeast(10.0)
            val eff = (92.0 - 2.0 * dist * dist).coerceAtLeast(75.0)
            NightRow(
                ymd = base.plusDays(idx.toLong()).toString(),
                start = startStr,
                end = "07:00",
                inBedH = 7.5,
                hrvMs = hrv,
                deepPct = deep,
                efficiency = eff,
            )
        }

        val res = computeBedtimeSweetSpot(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.hrv.available)
        assertTrue(res.deep.available)
        assertTrue(res.efficiency.available)

        val hrv = res.hrv
        assertNotNull(hrv.optimalStartHour)
        assertNotNull(hrv.optimalEndHour)
        val optMid = (hrv.optimalStartHour!! + hrv.optimalEndHour!!) / 2.0
        assertTrue("Expected optimal window centered near 22:45, got $optMid", optMid in 22.0..23.5)
        assertTrue("Expected positive gain vs outside nights", hrv.gainVsOutside!! > 8.0)
        assertTrue("Latest night at 22:45 should land inside sweet spot", hrv.latestInSweetSpot)
        assertTrue(hrv.archPoints.size >= 5)
        for (a in hrv.archPoints) {
            assertTrue(a.q25Y <= a.q75Y + 1e-6)
            assertTrue(a.smoothedY.isFinite())
        }
    }
}
