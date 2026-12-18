package md.thomas.openoura.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Hand-drawn charts, ported from apps/ios/OuraApp/Components.swift. Compose `Canvas`
// stands in for SwiftUI `Canvas`; no charting library, matching the iOS constraint that
// keeps the look bespoke and the app dependency-free offline.

/**
 * Pure-JVM Fritsch-Carlson monotone cubic tangent solver.
 * Returns `null` when points have degenerate X spacing (`|dx| <= 1e-6f`) or non-finite slopes,
 * signaling callers to fall back to a straight polyline.
 */
internal fun computeMonotoneTangents(xs: FloatArray, ys: FloatArray): FloatArray? {
    val n = min(xs.size, ys.size)
    if (n < 2) return null
    val deltas = FloatArray(n - 1)
    for (i in 0 until n - 1) {
        val dx = xs[i + 1] - xs[i]
        if (!dx.isFinite() || abs(dx) <= 1e-6f) return null
        val delta = (ys[i + 1] - ys[i]) / dx
        if (!delta.isFinite()) return null
        deltas[i] = delta
    }

    val tangents = FloatArray(n)
    tangents[0] = deltas[0]
    tangents[n - 1] = deltas[n - 2]
    if (n > 2) {
        for (i in 1 until n - 1) {
            val dPrev = deltas[i - 1]
            val dCurr = deltas[i]
            val prod = dPrev.toDouble() * dCurr.toDouble()
            tangents[i] = if (prod <= 0.0) {
                0f
            } else {
                ((dPrev.toDouble() + dCurr.toDouble()) / 2.0).toFloat()
                    .let { if (it.isFinite()) it else 0f }
            }
        }
    }
    for (i in deltas.indices) {
        val d = deltas[i]
        if (d == 0f) {
            tangents[i] = 0f
            tangents[i + 1] = 0f
            continue
        }
        val a = tangents[i].toDouble() / d.toDouble()
        val b = tangents[i + 1].toDouble() / d.toDouble()
        val norm = kotlin.math.hypot(a, b)
        if (!norm.isFinite()) {
            tangents[i] = 0f
            tangents[i + 1] = 0f
        } else if (norm > 3.0) {
            val scale = 3.0 / norm
            tangents[i] = (scale * a * d.toDouble()).toFloat().let { if (it.isFinite()) it else 0f }
            tangents[i + 1] = (scale * b * d.toDouble()).toFloat().let { if (it.isFinite()) it else 0f }
        }
    }
    return tangents
}

/**
 * Fritsch-Carlson-style monotone cubic interpolation. Sign changes flatten the tangent,
 * and the slope limiter keeps each Bézier segment inside its data interval — smoother
 * than a polyline, but it never invents a peak the data does not contain.
 */
fun monotonePath(points: List<Offset>): Path {
    val path = Path()
    val clean = points.filter { it.x.isFinite() && it.y.isFinite() }
    if (clean.size < 2) {
        if (clean.size == 1) path.moveTo(clean[0].x, clean[0].y)
        return path
    }

    val xs = FloatArray(clean.size) { clean[it].x }
    val ys = FloatArray(clean.size) { clean[it].y }
    val tangents = computeMonotoneTangents(xs, ys)
    if (tangents == null) {
        // Degenerate spacing or overflow slope: fall back to a polyline rather than emit NaN.
        path.moveTo(clean[0].x, clean[0].y)
        for (i in 1 until clean.size) path.lineTo(clean[i].x, clean[i].y)
        return path
    }

    path.moveTo(clean[0].x, clean[0].y)
    for (i in 0 until clean.size - 1) {
        val width = clean[i + 1].x - clean[i].x
        val c1y = (clean[i].y + tangents[i] * width / 3f).let { if (it.isFinite()) it else clean[i].y }
        val c2y = (clean[i + 1].y - tangents[i + 1] * width / 3f).let { if (it.isFinite()) it else clean[i + 1].y }
        path.cubicTo(
            clean[i].x + width / 3f, c1y,
            clean[i + 1].x - width / 3f, c2y,
            clean[i + 1].x, clean[i + 1].y,
        )
    }
    return path
}

@Composable
fun Sparkline(
    series: List<Double>,
    accent: Color = Obs.colors.chart,
    baseline: Double? = null,
    trace: Color = Obs.colors.rule,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.fillMaxWidth().height(30.dp)) {
        val values = series.filter { it.isFinite() }
        if (values.size < 2) return@Canvas
        val lo = values.min()
        val hi = values.max()
        val observedSpan = hi - lo
        val padding = max(observedSpan, 1e-6) * 0.12
        val domainLo = lo - padding
        val domainSpan = max(observedSpan + padding * 2, 1e-6)
        val inset = 2.5f
        val chartHeight = max(1f, size.height - inset * 2)
        val points = values.mapIndexed { index, value ->
            val normalized = if (observedSpan <= 1e-6) 0.5 else (value - domainLo) / domainSpan
            Offset(
                inset + (size.width - inset * 2) * index / (values.size - 1).toFloat(),
                inset + chartHeight * (1f - normalized.toFloat()),
            )
        }

        // A reference line is useful when the summary has a real baseline. Keep it inside
        // the observed domain rather than stretching the chart to manufacture visual
        // movement around an off-screen reference.
        if (baseline != null && baseline.isFinite() && baseline >= lo && baseline <= hi) {
            val y = inset + chartHeight * (1f - ((baseline - domainLo) / domainSpan).toFloat())
            drawLine(
                color = trace.copy(alpha = 0.55f),
                start = Offset(inset, y),
                end = Offset(size.width - inset, y),
                strokeWidth = 0.65f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5f, 3f)),
            )
        }

        val path = monotonePath(points)
        drawPath(path, accent.copy(alpha = 0.10f), style = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, accent.copy(alpha = 0.86f), style = Stroke(1.25f, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Real samples remain visible as quiet solid marks; the smooth path is only
        // interpolation between them. The latest point is slightly stronger so the
        // direction of time stays clear without a separate axis label.
        points.forEachIndexed { index, point ->
            val isLatest = index == points.size - 1
            drawCircle(
                color = accent.copy(alpha = if (isLatest) 0.90f else 0.52f),
                radius = if (isLatest) 2.2f else 1.7f,
                center = point,
            )
        }
    }
}

/**
 * Sleep-stage hypnogram: one ink hue per stage, height encoding depth (deep full → wake
 * short) so the night reads without a rainbow.
 */
@Composable
fun Hypnogram(stages: List<Int>, height: Dp = 40.dp, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (stages.isEmpty()) return@Canvas
        val w = size.width / stages.size
        stages.forEachIndexed { i, s ->
            val frac = when (s) {
                1 -> 1.0f
                2 -> 0.72f
                3 -> 0.48f
                else -> 0.28f
            }
            val h = size.height * frac
            drawRect(
                color = colors.stage(s),
                topLeft = Offset(i * w, size.height - h),
                size = Size(w + 0.4f, h),
            )
        }
    }
}

/**
 * Continuous movement ridge from the 96 × 15-min MET-above-rest buckets — the web
 * actogram's ridge, model-free (computed from raw MET). One day's profile.
 */
@Composable
fun MovementRidge(profile: List<Double>, height: Dp = 44.dp, modifier: Modifier = Modifier) {
    val chart = Obs.colors.chart
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (profile.size < 2 || size.width <= 0f || size.height <= 0f) return@Canvas
        val peak = max(profile.asSequence().filter { it.isFinite() && it >= 0.0 }.maxOrNull() ?: 0.0, 0.5)
        val n = profile.size
        fun pt(i: Int): Offset {
            val v = profile[i].takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val frac = (v / peak).coerceIn(0.0, 1.0).toFloat()
            return Offset(
                size.width * i / (n - 1).toFloat(),
                size.height * (1f - frac),
            )
        }

        val area = Path().apply {
            moveTo(0f, size.height)
            for (i in 0 until n) lineTo(pt(i).x, pt(i).y)
            lineTo(size.width, size.height)
            close()
        }
        drawPath(area, chart.copy(alpha = 0.14f))

        val line = Path().apply {
            moveTo(pt(0).x, pt(0).y)
            for (i in 1 until n) lineTo(pt(i).x, pt(i).y)
        }
        drawPath(line, chart.copy(alpha = 0.85f), style = Stroke(1.2f, join = StrokeJoin.Round))
    }
}

/** Proportional deep/light/REM/wake band. */
@Composable
fun StageBar(
    deep: Double?,
    light: Double?,
    rem: Double?,
    wake: Double?,
    height: Dp = 10.dp,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val parts = listOf(1 to deep, 2 to light, 3 to rem, 4 to wake)
        .mapNotNull { (code, pct) -> pct?.takeIf { it.isFinite() && it > 0 }?.let { code to it } }
    val total = parts.sumOf { it.second }
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (total <= 0) {
            drawRect(colors.rule, size = size)
            return@Canvas
        }
        var x = 0f
        for ((code, pct) in parts) {
            val w = (size.width * (pct / total)).toFloat()
            drawRect(colors.stage(code), topLeft = Offset(x, 0f), size = Size(w, size.height))
            x += w
        }
    }
}

/**
 * A value against its normal range — the Symptom Radar biomarker track. The band is the
 * reference interval; the mark is where you actually are.
 */
@Composable
fun RangeTrack(
    value: Double,
    lower: Double,
    upper: Double,
    outOfRange: Boolean,
    height: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (size.width <= 0f || size.height <= 0f ||
            !value.isFinite() || !lower.isFinite() || !upper.isFinite()
        ) {
            return@Canvas
        }
        val lo = min(lower, upper)
        val hi = max(lower, upper)
        val span = max(hi - lo, 1e-6)
        // Show a full range-width of headroom either side, so an out-of-range value has
        // somewhere to sit instead of being clamped onto the band's edge.
        val domainLo = lo - span
        val domainSpan = span * 3
        fun x(v: Double): Float {
            val raw = (size.width * ((v - domainLo) / domainSpan)).toFloat()
            return if (raw.isFinite()) raw.coerceIn(0f, size.width) else 0f
        }

        val midY = size.height / 2
        drawLine(colors.rule, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1f)
        val xLo = x(lo)
        val xHi = x(hi)
        drawRect(
            color = colors.chart.copy(alpha = 0.18f),
            topLeft = Offset(xLo, midY - size.height * 0.3f),
            size = Size(max(0f, xHi - xLo), size.height * 0.6f),
        )
        drawCircle(
            color = if (outOfRange) colors.bad else colors.chart,
            radius = size.height * 0.22f,
            center = Offset(x(value), midY),
        )
    }
}

/** Shared axis/grid helper for the full-page report lanes. */
internal fun DrawScope.drawHGrid(color: Color, fractions: List<Float> = listOf(0f, 0.5f, 1f)) {
    for (f in fractions) {
        val y = size.height * f
        drawLine(color.copy(alpha = 0.4f), Offset(0f, y), Offset(size.width, y), strokeWidth = 0.5f)
    }
}
