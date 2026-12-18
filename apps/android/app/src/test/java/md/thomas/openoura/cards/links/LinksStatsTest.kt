package md.thomas.openoura.cards.links

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atanh
import kotlin.math.sqrt
import kotlin.math.tanh

class LinksStatsTest {

    @Test
    fun olsLinearFit_exactLineAndNoisyHandCheckedRegression() {
        val exact = olsLinearFit(listOf(1.0, 2.0, 3.0, 4.0), listOf(3.0, 5.0, 7.0, 9.0))
        assertNotNull(exact)
        assertEquals(2.0, exact!!.slope, 1e-9)
        assertEquals(1.0, exact.intercept, 1e-9)
        assertEquals(1.0, exact.rSquared, 1e-9)
        assertEquals(0.0, exact.residualSd!!, 1e-9)

        // Hand-checked: x=[1,2,3,4], y=[2,3,5,4], meanX=2.5, meanY=3.5
        // sxx=5.0, sxy=(-1.5)(-1.5)+(-0.5)(-0.5)+(0.5)(1.5)+(1.5)(0.5)=2.25+0.25+0.75+0.75=4.0
        // slope=0.8, intercept=1.5, fitted=[2.3,3.1,3.9,4.7], resids=[-0.3,-0.1,+1.1,-0.7]
        // sse=0.09+0.01+1.21+0.49=1.80, syy=2.25+0.25+2.25+0.25=5.0 -> R2=1-1.8/5=0.64, resSd=sqrt(0.9)
        val noisy = olsLinearFit(listOf(1.0, 2.0, 3.0, 4.0), listOf(2.0, 3.0, 5.0, 4.0))
        assertNotNull(noisy)
        assertEquals(0.8, noisy!!.slope, 1e-9)
        assertEquals(1.5, noisy.intercept, 1e-9)
        assertEquals(0.64, noisy.rSquared, 1e-9)
        assertEquals(sqrt(0.9), noisy.residualSd!!, 1e-9)
    }

    @Test
    fun olsLinearFit_rejectsConstantXAndInvalidInputs() {
        assertNull(olsLinearFit(emptyList(), emptyList()))
        assertNull(olsLinearFit(listOf(1.0), listOf(2.0)))
        assertNull(olsLinearFit(listOf(1.0, 2.0), listOf(1.0)))
        assertNull(olsLinearFit(listOf(5.0, 5.0, 5.0), listOf(1.0, 2.0, 3.0)))
        assertNull(olsLinearFit(listOf(1.0, Double.NaN, 3.0), listOf(1.0, 2.0, 3.0)))
        assertNull(olsLinearFit(listOf(1.0, 2.0, 3.0), listOf(1.0, Double.POSITIVE_INFINITY, 3.0)))
    }

    @Test
    fun fisherZConfidenceInterval_exactFormulaAndGuards() {
        val r = 0.60
        val n = 12
        val ci = fisherZConfidenceInterval(r, n)
        assertNotNull(ci)
        val z = atanh(r)
        val se = 1.0 / sqrt(9.0) // 1/3
        val zCrit = 1.959963984540054
        assertEquals(tanh(z - zCrit * se), ci!!.low, 1e-9)
        assertEquals(tanh(z + zCrit * se), ci.high, 1e-9)
        assertTrue(ci.excludesZero)

        // Perfect correlation stays cleanly at [1, 1]
        val perfect = fisherZConfidenceInterval(1.0, 10)!!
        assertEquals(1.0, perfect.low, 1e-9)
        assertEquals(1.0, perfect.high, 1e-9)

        // Needs n >= 4
        assertNull(fisherZConfidenceInterval(0.5, 3))
        assertNull(fisherZConfidenceInterval(Double.NaN, 10))
    }

    @Test
    fun studentTTwoSidedPValue_matchesExactTextbookCriticalValues() {
        // Two-sided alpha = 0.05 critical t values:
        // df=1: 12.706204736, df=3: 3.182446305, df=10: 2.228138852, df=30: 2.042272456
        assertEquals(0.05, studentTTwoSidedPValue(12.706204736, 1.0), 1e-5)
        assertEquals(0.05, studentTTwoSidedPValue(3.182446305, 3.0), 1e-6)
        assertEquals(0.05, studentTTwoSidedPValue(2.228138852, 10.0), 1e-6)
        assertEquals(0.05, studentTTwoSidedPValue(2.042272456, 30.0), 1e-6)
        // Symmetry and zero
        assertEquals(0.05, studentTTwoSidedPValue(-2.228138852, 10.0), 1e-6)
        assertEquals(1.0, studentTTwoSidedPValue(0.0, 10.0), 1e-9)
    }

    @Test
    fun correlationTwoSidedPValue_boundaryAndExactValues() {
        assertNull(correlationTwoSidedPValue(0.5, 2))
        assertEquals(1.0, correlationTwoSidedPValue(0.0, 10)!!, 1e-9)
        assertEquals(0.0, correlationTwoSidedPValue(1.0, 10)!!, 1e-9)
        assertEquals(0.0, correlationTwoSidedPValue(-1.0, 10)!!, 1e-9)

        // For n=5 (df=3), r such that t = 3.1824463 -> r = t / sqrt(3 + t^2) = 0.8783394
        val pAtCrit = correlationTwoSidedPValue(0.878339448, 5)!!
        assertEquals(0.05, pAtCrit, 1e-5)
    }

    @Test
    fun benjaminiHochberg_exactStepUpMonotonicityAndNullPreservation() {
        // Input: [0.04, null, 0.002, 0.03, 0.80] -> m = 4 valid p-values
        // Sorted: rank1=0.002 (idx2), rank2=0.03 (idx3), rank3=0.04 (idx0), rank4=0.80 (idx4)
        // Raw p*m/k: [0.008, 0.06, 0.053333..., 0.80]
        // Backward cumulative min: rank4=0.80, rank3=0.053333..., rank2=min(0.06, 0.053333...)=0.053333..., rank1=0.008
        val qs = benjaminiHochberg(listOf(0.04, null, 0.002, 0.03, 0.80))
        assertEquals(5, qs.size)
        assertNull(qs[1])
        assertEquals(0.008, qs[2]!!, 1e-9)
        assertEquals(0.04 * 4.0 / 3.0, qs[3]!!, 1e-9)
        assertEquals(0.04 * 4.0 / 3.0, qs[0]!!, 1e-9)
        assertEquals(0.80, qs[4]!!, 1e-9)

        // All nulls returns all nulls
        assertEquals(listOf<Double?>(null, null), benjaminiHochberg(listOf(null, null)))
    }

    @Test
    fun computeHedgesG_exactSmallSampleCorrectionFormula() {
        // Group A: [10, 12, 14] -> mean=12, ssA=8
        // Group B: [4, 6, 8] -> mean=6, ssB=8
        // df = 4, sp2 = 16/4 = 4, sp = 2.0, d = (12-6)/2 = 3.0
        // J(4) = 1 - 3/(4*4 - 1) = 1 - 3/15 = 0.8 -> g = 2.4
        val g = computeHedgesG(listOf(10.0, 12.0, 14.0), listOf(4.0, 6.0, 8.0))
        assertNotNull(g)
        assertEquals(2.4, g!!, 1e-9)

        // Symmetric sign flip
        val gNeg = computeHedgesG(listOf(4.0, 6.0, 8.0), listOf(10.0, 12.0, 14.0))
        assertEquals(-2.4, gNeg!!, 1e-9)

        // Constant groups -> zero pooled variance -> null
        assertNull(computeHedgesG(listOf(5.0, 5.0, 5.0), listOf(5.0, 5.0, 5.0)))
        assertNull(computeHedgesG(listOf(5.0), listOf(1.0, 2.0)))
    }

    @Test
    fun computeTwoGroupEffect_deterministicBootstrapAndCiBehavior() {
        val high = listOf(62.0, 65.0, 64.0, 68.0, 66.0, 63.0)
        val low = listOf(45.0, 48.0, 46.0, 49.0, 47.0, 44.0)

        val run1 = computeTwoGroupEffect("High", high, "Low", low, iterations = 500, seed = 12345L)
        val run2 = computeTwoGroupEffect("High", high, "Low", low, iterations = 500, seed = 12345L)
        assertNotNull(run1)
        assertEquals(run1, run2) // strictly deterministic

        assertEquals(high.average() - low.average(), run1!!.meanDiff, 1e-9)
        assertTrue(run1.meanDiffCi95.excludesZero)
        assertTrue(run1.meanDiffCi95.low > 10.0)
        assertNotNull(run1.hedgesGCi95)
        assertTrue(run1.hedgesGCi95!!.excludesZero)

        // Identical overlapping groups -> CI spans zero
        val overlap = computeTwoGroupEffect(
            "A", listOf(50.0, 55.0, 60.0, 52.0),
            "B", listOf(51.0, 54.0, 59.0, 53.0),
            iterations = 500,
            seed = 99L,
        )!!
        assertFalse(overlap.meanDiffCi95.excludesZero)

        // Below minimum per group returns null
        assertNull(computeTwoGroupEffect("A", listOf(1.0, 2.0), "B", listOf(3.0, 4.0, 5.0), minPerGroup = 3))
    }

    @Test
    fun computeBivariateLink_gatesAndFiltersNonFinitePairs() {
        val below = computeBivariateLink(listOf(1.0 to 2.0, 2.0 to 4.0, 3.0 to 6.0, 4.0 to 8.0), minPairs = 5)
        assertEquals(4, below.n)
        assertNull(below.pearsonR)
        assertNull(below.spearmanRho)
        assertNull(below.ols)

        val atGate = computeBivariateLink(
            listOf(
                1.0 to 2.0,
                2.0 to 4.0,
                Double.NaN to 5.0,
                3.0 to 6.0,
                4.0 to 8.0,
                5.0 to 10.0,
                6.0 to Double.POSITIVE_INFINITY,
            ),
            minPairs = 5,
        )
        assertEquals(5, atGate.n)
        assertEquals(1.0, atGate.pearsonR!!, 1e-9)
        assertEquals(1.0, atGate.spearmanRho!!, 1e-9)
        assertEquals(2.0, atGate.ols!!.slope, 1e-9)
        assertEquals("strong", atGate.strength)
    }
}
