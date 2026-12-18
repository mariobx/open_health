package md.thomas.openoura.cards.links

import md.thomas.openoura.aggregations.pearsonCorrelation
import md.thomas.openoura.aggregations.spearmanCorrelation
import md.thomas.openoura.trends.linearQuantile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atanh
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Pure JVM statistical primitives for the Links domain.
 *
 * ZERO Android or Compose imports so every statistical formula is deterministic and directly
 * verifiable in JVM JUnit 4 tests. Reuses public [pearsonCorrelation] and [spearmanCorrelation]
 * from `md.thomas.openoura.aggregations`.
 */

data class ConfidenceInterval(
    val low: Double,
    val high: Double,
) {
    /** True when the entire interval lies strictly above or strictly below zero. */
    val excludesZero: Boolean get() = low > 0.0 || high < 0.0
}

data class OlsFit(
    val slope: Double,
    val intercept: Double,
    val rSquared: Double,
    val residualSd: Double?,
)

data class BivariateLinkStats(
    val n: Int,
    val pearsonR: Double?,
    val spearmanRho: Double?,
    val fisherCi95: ConfidenceInterval?,
    val pValue: Double?,
    val ols: OlsFit?,
    val strength: String, // "strong" | "moderate" | "weak" | "none"
)

data class TwoGroupEffect(
    val groupALabel: String,
    val groupBLabel: String,
    val nA: Int,
    val nB: Int,
    val meanA: Double,
    val meanB: Double,
    val meanDiff: Double, // meanA - meanB
    val meanDiffCi95: ConfidenceInterval,
    val hedgesG: Double?,
    val hedgesGCi95: ConfidenceInterval?,
    val bootstrapIterations: Int,
)

private const val Z_95 = 1.959963984540054
private const val DEFAULT_BOOTSTRAP_SEED = 0x4C494E4B5331L // "LINKS1"
const val DEFAULT_BOOTSTRAP_ITERS = 1000
const val MIN_LINK_PAIRS = 5

/**
 * Exact ordinary least squares linear regression `y = intercept + slope * x`.
 * Returns null if fewer than 2 finite pairs or zero X variance.
 */
fun olsLinearFit(xs: List<Double>, ys: List<Double>): OlsFit? {
    val n = xs.size
    if (n != ys.size || n < 2) return null
    if (xs.any { !it.isFinite() } || ys.any { !it.isFinite() }) return null

    val meanX = xs.sum() / n.toDouble()
    val meanY = ys.sum() / n.toDouble()
    var sxx = 0.0
    var syy = 0.0
    var sxy = 0.0
    for (i in 0 until n) {
        val dx = xs[i] - meanX
        val dy = ys[i] - meanY
        sxx += dx * dx
        syy += dy * dy
        sxy += dx * dy
    }
    if (sxx <= 1e-12) return null

    val slope = sxy / sxx
    val intercept = meanY - slope * meanX
    var sse = 0.0
    for (i in 0 until n) {
        val resid = ys[i] - (intercept + slope * xs[i])
        sse += resid * resid
    }
    val rSquared = if (syy <= 1e-12) 0.0 else (1.0 - sse / syy).coerceIn(0.0, 1.0)
    val residualSd = if (n > 2) sqrt(max(0.0, sse / (n - 2).toDouble())) else null
    if (!slope.isFinite() || !intercept.isFinite()) return null

    return OlsFit(
        slope = slope,
        intercept = intercept,
        rSquared = rSquared,
        residualSd = residualSd,
    )
}

/**
 * Fisher z-transformation 95% confidence interval for a correlation coefficient (Fisher 1921).
 * Requires `n >= 4` because standard error is `1 / sqrt(n - 3)`.
 */
fun fisherZConfidenceInterval(r: Double, n: Int, zCrit: Double = Z_95): ConfidenceInterval? {
    if (!r.isFinite() || n < 4) return null
    val clamped = r.coerceIn(-1.0, 1.0)
    if (abs(clamped) >= 1.0 - 1e-12) {
        return ConfidenceInterval(clamped, clamped)
    }
    val z = atanh(clamped)
    val se = 1.0 / sqrt((n - 3).toDouble())
    val lo = tanh(z - zCrit * se).coerceIn(-1.0, 1.0)
    val hi = tanh(z + zCrit * se).coerceIn(-1.0, 1.0)
    return ConfidenceInterval(min(lo, hi), max(lo, hi))
}

/**
 * Exact two-sided Student-t p-value for a correlation coefficient `r` with `df = n - 2`.
 * Uses `t = r * sqrt((n - 2) / (1 - r^2))` and the exact regularized incomplete beta function.
 */
fun correlationTwoSidedPValue(r: Double, n: Int): Double? {
    if (!r.isFinite() || n < 3) return null
    val absR = abs(r).coerceIn(0.0, 1.0)
    if (absR >= 1.0 - 1e-12) return 0.0
    if (absR <= 1e-15) return 1.0
    val df = (n - 2).toDouble()
    val t = absR * sqrt(df / (1.0 - absR * absR))
    return studentTTwoSidedPValue(t, df)
}

/**
 * Exact two-sided p-value `P(|T_df| >= |t|)` via regularized incomplete beta `I_{df/(df+t^2)}(df/2, 1/2)`.
 */
fun studentTTwoSidedPValue(t: Double, df: Double): Double {
    if (!t.isFinite() || !df.isFinite() || df <= 0.0) return 1.0
    val absT = abs(t)
    if (absT == 0.0) return 1.0
    val x = df / (df + absT * absT)
    return regularizedIncompleteBeta(x, df / 2.0, 0.5).coerceIn(0.0, 1.0)
}

private fun logGamma(z: Double): Double {
    // Lanczos approximation (g = 7, 9 coefficients), accurate to ~1e-13 for Re(z) > 0.
    val p = doubleArrayOf(
        0.99999999999980993,
        676.5203681218851,
        -1259.1392167224028,
        771.32342877765313,
        -176.61502916214059,
        12.507343278686905,
        -0.13857109526572012,
        9.9843695780195716e-6,
        1.5056327351493116e-7,
    )
    if (z < 0.5) {
        return ln(PI / kotlin.math.sin(PI * z)) - logGamma(1.0 - z)
    }
    val zm1 = z - 1.0
    var x = p[0]
    for (i in 1 until p.size) {
        x += p[i] / (zm1 + i.toDouble())
    }
    val t = zm1 + 7.5
    return 0.5 * ln(2.0 * PI) + (zm1 + 0.5) * ln(t) - t + ln(x)
}

private fun regularizedIncompleteBeta(x: Double, a: Double, b: Double): Double {
    if (x <= 0.0) return 0.0
    if (x >= 1.0) return 1.0
    val lnBeta = logGamma(a) + logGamma(b) - logGamma(a + b)
    val front = exp(a * ln(x) + b * ln(1.0 - x) - lnBeta)
    return if (x < (a + 1.0) / (a + b + 2.0)) {
        (front * betaContinuedFraction(x, a, b) / a).coerceIn(0.0, 1.0)
    } else {
        (1.0 - front * betaContinuedFraction(1.0 - x, b, a) / b).coerceIn(0.0, 1.0)
    }
}

private fun betaContinuedFraction(x: Double, a: Double, b: Double): Double {
    val maxIter = 200
    val eps = 3e-12
    val fpMin = 1e-300
    val qab = a + b
    val qap = a + 1.0
    val qam = a - 1.0
    var c = 1.0
    var d = 1.0 - qab * x / qap
    if (abs(d) < fpMin) d = fpMin
    d = 1.0 / d
    var h = d
    for (m in 1..maxIter) {
        val mD = m.toDouble()
        val m2 = 2.0 * mD
        // Even step
        var aa = mD * (b - mD) * x / ((qam + m2) * (a + m2))
        d = 1.0 + aa * d
        if (abs(d) < fpMin) d = fpMin
        c = 1.0 + aa / c
        if (abs(c) < fpMin) c = fpMin
        d = 1.0 / d
        h *= d * c
        // Odd step
        aa = -(a + mD) * (qab + mD) * x / ((a + m2) * (qap + m2))
        d = 1.0 + aa * d
        if (abs(d) < fpMin) d = fpMin
        c = 1.0 + aa / c
        if (abs(c) < fpMin) c = fpMin
        d = 1.0 / d
        val delta = d * c
        h *= delta
        if (abs(delta - 1.0) < eps) break
    }
    return h
}

/**
 * Benjamini-Hochberg (1995) step-up False Discovery Rate adjustment.
 * Null or non-finite entries remain null and are excluded from the family size `m`.
 * Output indices match the input list order; every non-null `q` is clamped to `[0.0, 1.0]`.
 */
fun benjaminiHochberg(pValues: List<Double?>): List<Double?> {
    val validIndices = ArrayList<Int>(pValues.size)
    for (i in pValues.indices) {
        val p = pValues[i]
        if (p != null && p.isFinite()) {
            validIndices.add(i)
        }
    }
    val out = MutableList<Double?>(pValues.size) { null }
    val m = validIndices.size
    if (m == 0) return out

    validIndices.sortBy { pValues[it]!!.coerceIn(0.0, 1.0) }
    val adjusted = DoubleArray(m)
    var runningMin = 1.0
    for (rankDesc in m downTo 1) {
        val idx = validIndices[rankDesc - 1]
        val p = pValues[idx]!!.coerceIn(0.0, 1.0)
        val rawQ = (p * m.toDouble()) / rankDesc.toDouble()
        runningMin = min(runningMin, min(1.0, rawQ))
        adjusted[rankDesc - 1] = runningMin
    }
    for (k in 0 until m) {
        out[validIndices[k]] = adjusted[k]
    }
    return out
}

/** Classifies correlation magnitude consistently with existing Links/Aggregations thresholds. */
fun classifyLinkStrength(pearsonR: Double?, spearmanRho: Double?): String {
    val primary = spearmanRho ?: pearsonR ?: return "none"
    val mag = max(abs(primary), abs(pearsonR ?: 0.0))
    return when {
        mag >= 0.60 -> "strong"
        mag >= 0.35 -> "moderate"
        mag >= 0.15 -> "weak"
        else -> "none"
    }
}

/**
 * Computes paired Pearson r, Spearman rho, Fisher-z 95% CI, exact Student-t p-value (on Spearman
 * rho to remain robust to skew, falling back to Pearson r), and OLS fit over finite pairs.
 */
fun computeBivariateLink(
    pairs: List<Pair<Double, Double>>,
    minPairs: Int = MIN_LINK_PAIRS,
): BivariateLinkStats {
    val clean = pairs.filter { it.first.isFinite() && it.second.isFinite() }
    val n = clean.size
    if (n < minPairs) {
        return BivariateLinkStats(
            n = n,
            pearsonR = null,
            spearmanRho = null,
            fisherCi95 = null,
            pValue = null,
            ols = null,
            strength = "none",
        )
    }
    val xs = clean.map { it.first }
    val ys = clean.map { it.second }
    val r = pearsonCorrelation(xs, ys)
    val rho = spearmanCorrelation(xs, ys)
    val ci = r?.let { fisherZConfidenceInterval(it, n) }
    val primaryForP = rho ?: r
    val pVal = primaryForP?.let { correlationTwoSidedPValue(it, n) }
    val ols = olsLinearFit(xs, ys)
    return BivariateLinkStats(
        n = n,
        pearsonR = r,
        spearmanRho = rho,
        fisherCi95 = ci,
        pValue = pVal,
        ols = ols,
        strength = classifyLinkStrength(r, rho),
    )
}

/**
 * Bias-corrected Hedges' g standardized mean difference `(meanA - meanB) / s_pooled * J(df)`
 * (Hedges 1981). Returns null when either group has `< 2` finite values or zero pooled variance.
 */
fun computeHedgesG(groupA: List<Double>, groupB: List<Double>): Double? {
    val a = groupA.filter { it.isFinite() }
    val b = groupB.filter { it.isFinite() }
    val nA = a.size
    val nB = b.size
    if (nA < 2 || nB < 2) return null

    val meanA = a.sum() / nA.toDouble()
    val meanB = b.sum() / nB.toDouble()
    var ssA = 0.0
    for (v in a) {
        val d = v - meanA
        ssA += d * d
    }
    var ssB = 0.0
    for (v in b) {
        val d = v - meanB
        ssB += d * d
    }
    val df = (nA + nB - 2).toDouble()
    val sp2 = (ssA + ssB) / df
    if (sp2 <= 1e-12) return null
    val sp = sqrt(sp2)
    val j = 1.0 - 3.0 / (4.0 * df - 1.0)
    val g = ((meanA - meanB) / sp) * j
    return g.takeIf { it.isFinite() }
}

/**
 * Deterministic seeded two-sample percentile bootstrap (Efron & Tibshirani 1993) for mean
 * difference (`meanA - meanB`) and bias-corrected Hedges' g across [iterations] resamples.
 */
fun computeTwoGroupEffect(
    groupALabel: String,
    groupA: List<Double>,
    groupBLabel: String,
    groupB: List<Double>,
    minPerGroup: Int = 3,
    iterations: Int = DEFAULT_BOOTSTRAP_ITERS,
    seed: Long = DEFAULT_BOOTSTRAP_SEED,
): TwoGroupEffect? {
    val a = groupA.filter { it.isFinite() }
    val b = groupB.filter { it.isFinite() }
    if (a.size < minPerGroup || b.size < minPerGroup) return null

    val nA = a.size
    val nB = b.size
    val meanA = a.sum() / nA.toDouble()
    val meanB = b.sum() / nB.toDouble()
    val diff = meanA - meanB
    val g = computeHedgesG(a, b)

    val rng = Random(seed)
    val iters = max(100, iterations)
    val bootDiffs = ArrayList<Double>(iters)
    val bootGs = ArrayList<Double>(iters)
    val sampleA = DoubleArray(nA)
    val sampleB = DoubleArray(nB)

    for (iter in 0 until iters) {
        var sumA = 0.0
        for (i in 0 until nA) {
            val v = a[rng.nextInt(nA)]
            sampleA[i] = v
            sumA += v
        }
        var sumB = 0.0
        for (i in 0 until nB) {
            val v = b[rng.nextInt(nB)]
            sampleB[i] = v
            sumB += v
        }
        val mA = sumA / nA.toDouble()
        val mB = sumB / nB.toDouble()
        bootDiffs.add(mA - mB)

        if (g != null) {
            var ssA = 0.0
            for (i in 0 until nA) {
                val d = sampleA[i] - mA
                ssA += d * d
            }
            var ssB = 0.0
            for (i in 0 until nB) {
                val d = sampleB[i] - mB
                ssB += d * d
            }
            val df = (nA + nB - 2).toDouble()
            val sp2 = (ssA + ssB) / df
            if (sp2 > 1e-12) {
                val j = 1.0 - 3.0 / (4.0 * df - 1.0)
                val bg = ((mA - mB) / sqrt(sp2)) * j
                if (bg.isFinite()) bootGs.add(bg)
            }
        }
    }

    bootDiffs.sort()
    val diffLo = linearQuantile(bootDiffs, 0.025) ?: diff
    val diffHi = linearQuantile(bootDiffs, 0.975) ?: diff

    val gCi = if (g != null && bootGs.size >= 20) {
        bootGs.sort()
        val gLo = linearQuantile(bootGs, 0.025) ?: g
        val gHi = linearQuantile(bootGs, 0.975) ?: g
        ConfidenceInterval(min(gLo, gHi), max(gLo, gHi))
    } else {
        null
    }

    return TwoGroupEffect(
        groupALabel = groupALabel,
        groupBLabel = groupBLabel,
        nA = nA,
        nB = nB,
        meanA = meanA,
        meanB = meanB,
        meanDiff = diff,
        meanDiffCi95 = ConfidenceInterval(min(diffLo, diffHi), max(diffLo, diffHi)),
        hedgesG = g,
        hedgesGCi95 = gCi,
        bootstrapIterations = iters,
    )
}
