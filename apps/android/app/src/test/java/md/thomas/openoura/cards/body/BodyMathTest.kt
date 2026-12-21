package md.thomas.openoura.cards.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import kotlin.math.sqrt

class BodyMathTest {

    @Test
    fun bodyMedianHandlesEmptySingleOddEvenAndNonFinite() {
        assertNull(bodyMedian(emptyList()))
        assertNull(bodyMedian(listOf(Double.NaN, Double.POSITIVE_INFINITY)))
        assertEquals(7.0, bodyMedian(listOf(7.0))!!, 1e-9)
        assertEquals(3.0, bodyMedian(listOf(9.0, 1.0, 3.0))!!, 1e-9)
        assertEquals(4.5, bodyMedian(listOf(2.0, 7.0, 4.0, 5.0, Double.NaN))!!, 1e-9)
    }

    @Test
    fun bodyIqrAndSampleSdMatchHandCheckedValues() {
        assertNull(bodyIqr(listOf(10.0)))
        assertNull(bodySampleSd(listOf(10.0)))

        // [10, 20, 30, 40]: R-7 Q25 = 17.5, Q75 = 32.5 -> IQR = 15.0
        val vals = listOf(10.0, 20.0, 30.0, 40.0)
        assertEquals(15.0, bodyIqr(vals)!!, 1e-9)
        // Sample SD of [10, 20, 30, 40]: mean=25, sumSq=500, sd = sqrt(500/3)
        assertEquals(sqrt(500.0 / 3.0), bodySampleSd(vals)!!, 1e-9)
    }

    @Test
    fun bodyRobustSdMatchesScaledMadAndGuardsZeroDispersion() {
        assertNull(bodyRobustSd(listOf(1.0, 2.0))) // < 3 values
        assertNull(bodyRobustSd(listOf(5.0, 5.0, 5.0, 5.0))) // MAD == 0

        // [10, 12, 12, 14, 100]: median=12, |x-12| = [2, 0, 0, 2, 88], sorted = [0, 0, 2, 2, 88], MAD = 2.0
        val robust = bodyRobustSd(listOf(10.0, 12.0, 12.0, 14.0, 100.0))
        assertEquals(2.0 * MAD_TO_SD_SCALE, robust!!, 1e-9)
    }

    @Test
    fun linearRegressionRecoversExactLineAndGuardsDegenerateX() {
        val fit = fitLinearRegression(listOf(0.0, 1.0, 3.0, 4.0), listOf(2.0, 4.5, 9.5, 12.0))
        assertEquals(2.5, fit!!.slope, 1e-9)
        assertEquals(2.0, fit.intercept, 1e-9)

        assertNull(fitLinearRegression(listOf(5.0, 5.0, 5.0), listOf(1.0, 2.0, 3.0)))
        assertNull(fitLinearRegression(listOf(1.0), listOf(2.0)))
        assertNull(fitLinearRegression(listOf(1.0, Double.NaN), listOf(2.0, 3.0)))
    }

    @Test
    fun signedFormattersNormalizeNegativeZeroAndHandleNulls() {
        assertEquals("+0.0°F", fmtSignedF(-1e-12, 1))
        assertEquals("+1.2°F", fmtSignedF(1.24, 1))
        assertEquals("-0.8°F", fmtSignedF(-0.8, 1))
        assertEquals("n/a", fmtSignedF(null))
        assertEquals("n/a", fmtSignedF(Double.NaN))
        assertEquals("+1.5 br/m", fmtSignedValue(1.5, "br/m", 1))
        assertEquals("-0.4 br/m", fmtSignedValue(-0.4, "br/m", 1))
    }

    @Test
    fun nightlyTempDeviationEnforcesThirtyDayCausalLookbackWindow() {
        val d0 = LocalDate.of(2026, 4, 1)
        // 3 ancient nights 45 days earlier (outside 30-day lookback), then 1 night today -> only 1 night in 30d window
        val sparseOld = listOf(
            BodyTestFixtures.night(d0, skinTempC = 34.0),
            BodyTestFixtures.night(d0.plusDays(1), skinTempC = 34.0),
            BodyTestFixtures.night(d0.plusDays(2), skinTempC = 34.0),
            BodyTestFixtures.night(d0.plusDays(45), skinTempC = 35.5),
        )
        val res = computeNightlyTempDeviation(BodyTestFixtures.summary(sparseOld))
        // Latest night has 0 prior nights within 30 days -> must NOT fabricate a stale baseline!
        assertEquals(0, res.latestPriorCount)
        assertNull(res.latestBaselineF)
        assertNull(res.latestDeltaF)
    }

    @Test
    fun thermalStabilityReturnsNullSlopeWhenFewerThanFourNightsInTrailingSevenDays() {
        val d0 = LocalDate.of(2026, 6, 1)
        // 5 total nights (passes card gate), but spaced every 4 days so only 2 fall in the trailing 7-day window
        val spaced = (0 until 5).map { i ->
            BodyTestFixtures.night(d0.plusDays(i * 4L), skinTempC = 35.0 + i * 0.1)
        }
        val res = computeThermalStability(BodyTestFixtures.summary(spaced))
        assertEquals(5, res.validNights)
        assertEquals(2, res.slope7dCount)
        assertNull(res.slopeFPerWeek) // honest null instead of noisy 2-point extrapolation
    }

    @Test
    fun detectOxygenDipsHandlesSingleDipAtBoundaryAndEmptyInput() {
        assertEquals(0, detectOxygenDips(emptyList()).size)
        assertEquals(0, detectOxygenDips(listOf(97.0)).size)

        // Exact 3.0% drop triggers, 2.9% drop does not
        val justBelow = listOf(98.0, 98.0, 98.0, 95.1, 98.0)
        assertEquals(0, detectOxygenDips(justBelow).size)

        val exactThree = listOf(98.0, 98.0, 98.0, 95.0, 98.0)
        val dips = detectOxygenDips(exactThree)
        assertEquals(1, dips.size)
        assertEquals(3.0, dips[0].dropPct, 1e-9)
        assertEquals(95.0, dips[0].nadirPct, 1e-9)
    }
}
