package md.thomas.openoura.cards.dna

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchC
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.ui.Obs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Widget 14 (`dna_ring_synergy`): Nature vs Nurture Mirrored Dumbbell Alignment Spectrum.
 *
 * Works immediately on Day 1 whenever a DNA report is loaded; individual tracks render the
 * genetic marker right away and light up the ring marker as nights and vitals arrive.
 */
@Composable
fun DnaSynergyCardView(
    ctx: CardContext,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    modifier: Modifier = Modifier,
) {
    val model = remember(dnaSuite, ctx.summary) { computeDnaRingSynergy(dnaSuite, ctx.summary) }
    val allTimeSeries = remember(ctx.summary, dnaSuite) {
        WidgetMetadataBatchC.buildDnaRingSynergyInspector(ctx, dnaSuite)
    }
    var expandedTrackId by remember { mutableStateOf<String?>(null) }

    DomainCard(
        title = "DNA vs Ring Synergy",
        question = "How closely do your live ring habits and recovery match your genetic tendencies?",
        state = model.state,
        source = "DnaSuiteSnapshot (sleep, athletic, neuro, cardio) paired with summary (nights, fitness.vo2max, cardio.vascularAge, vitals, activityDaily).",
        method = "Places your genetic tendencies on five 0% to 100% tracks (Chronotype, Sleep Need, Aerobic Potential, Stress & HRV, and Vascular Age) right next to your observed ring medians. Tracks within 22 percentage points count as aligned; tracks without ring history wait cleanly without blocking Day 1 DNA insight.",
        citation = "Jones et al. 2019 · Dashti 2019 · Gonzales 2023 · Feng 2023",
        headline = model.headline,
        allTimeSeries = allTimeSeries,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SynergyLegendRow()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (track in model.tracks) {
                    val isExpanded = expandedTrackId == track.id
                    SynergyTrackRow(
                        track = track,
                        expanded = isExpanded,
                        onToggle = {
                            expandedTrackId = if (isExpanded) null else track.id
                        },
                    )
                }
            }

            StatRow(
                listOf(
                    "dna tracks" to "${model.dnaReadyTrackCount}/5",
                    "matched" to "${model.matchedTrackCount}/5",
                    "aligned" to if (model.matchedTrackCount > 0) "${model.alignedTrackCount}/${model.matchedTrackCount}" else "-",
                    "match score" to (model.concordancePct?.let { "${it.roundToInt()}%" } ?: "-"),
                )
            )

            Text(
                text = "Tap any track for context. Genetics explains a modest share of daily traits; light timing, sleep, and training drive most of what the ring measures.",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }
    }
}

@Composable
private fun SynergyLegendRow() {
    val colors = Obs.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Hollow diamond legend
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Canvas(modifier = Modifier.size(10.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = size.minDimension * 0.42f
                val diamond = Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + r, cy)
                    lineTo(cx, cy + r)
                    lineTo(cx - r, cy)
                    close()
                }
                drawPath(diamond, color = colors.paper)
                drawPath(diamond, color = colors.ink, style = Stroke(width = 1.5.dp.toPx()))
            }
            Text("DNA tendency", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
        }

        // Filled circle legend (aligned vs divergent)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(8.dp).background(colors.good, CircleShape))
            Text("Ring aligned", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(8.dp).background(colors.bad, CircleShape))
            Text("Ring shifted", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
        }
    }
}

@Composable
private fun SynergyTrackRow(
    track: DnaSynergyTrack,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = Obs.colors
    val statusColor = when (track.alignment) {
        SynergyAlignment.ALIGNED -> colors.good
        SynergyAlignment.SHIFTED -> colors.bad
        SynergyAlignment.DIVERGENT -> colors.alert
        SynergyAlignment.WAITING_RING, SynergyAlignment.WAITING_DNA -> colors.muted
    }

    val shape = RoundedCornerShape(7.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.ink.copy(alpha = if (expanded) 0.04f else 0.02f))
            .border(BorderStroke(0.75.dp, colors.rule), shape)
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // Track header: title + alignment status pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = track.title,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
            )
            Text(
                text = track.alignment.label,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(statusColor.copy(alpha = 0.12f))
                    .border(BorderStroke(0.6.dp, statusColor.copy(alpha = 0.35f)), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                color = statusColor,
                maxLines = 1,
            )
        }

        // Mirrored dumbbell spectrum canvas
        DumbbellSpectrumTrackCanvas(
            dnaPos = track.dnaPosition,
            ringPos = track.ringPosition,
            bridgeColor = statusColor,
        )

        // Pole labels
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = track.leftPole,
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.rightPole,
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Compact DNA vs Ring values line
        Text(
            text = "DNA: ${track.dnaValueLabel} · Ring: ${track.ringValueLabel}",
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            color = colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = track.insight,
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = colors.ink2,
                )
                track.ringRequirementHint?.let { hint ->
                    Text(
                        text = hint,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun DumbbellSpectrumTrackCanvas(
    dnaPos: Double?,
    ringPos: Double?,
    bridgeColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp),
    ) {
        val padX = 8.dp.toPx()
        val trackW = max(1f, size.width - 2f * padX)
        val cy = size.height / 2f
        val railH = 5.dp.toPx()
        val railRadius = CornerRadius(railH / 2f, railH / 2f)

        fun xAt(pos: Double): Float {
            val clamped = if (pos.isFinite()) pos.coerceIn(0.0, 1.0).toFloat() else 0.5f
            return padX + clamped * trackW
        }

        // Base spectrum rail
        drawRoundRect(
            color = colors.rule,
            topLeft = Offset(padX, cy - railH / 2f),
            size = Size(trackW, railH),
            cornerRadius = railRadius,
        )

        // Center 50% midpoint hairline tick
        val midX = padX + trackW * 0.5f
        drawLine(
            color = colors.muted.copy(alpha = 0.50f),
            start = Offset(midX, cy - 6.dp.toPx()),
            end = Offset(midX, cy + 6.dp.toPx()),
            strokeWidth = 1.dp.toPx(),
        )

        val dnaX = dnaPos?.takeIf { it.isFinite() }?.let(::xAt)
        val ringX = ringPos?.takeIf { it.isFinite() }?.let(::xAt)

        // Connecting alignment bridge bar when both DNA and Ring exist
        if (dnaX != null && ringX != null) {
            val leftX = min(dnaX, ringX)
            val rightX = max(dnaX, ringX)
            val bridgeW = max(2.dp.toPx(), rightX - leftX)
            drawRoundRect(
                color = bridgeColor.copy(alpha = 0.38f),
                topLeft = Offset(leftX, cy - railH / 2f),
                size = Size(bridgeW, railH),
                cornerRadius = railRadius,
            )
            drawLine(
                color = bridgeColor,
                start = Offset(leftX, cy),
                end = Offset(rightX, cy),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        // Observed Ring marker: filled semantic circle with crisp paper halo
        if (ringX != null) {
            val center = Offset(ringX, cy)
            drawCircle(color = colors.paper, radius = 6.5.dp.toPx(), center = center)
            drawCircle(color = bridgeColor, radius = 4.8.dp.toPx(), center = center)
        }

        // DNA tendency marker: hollow diamond in colors.ink with colors.paper center
        if (dnaX != null) {
            val r = 5.8.dp.toPx()
            val diamond = Path().apply {
                moveTo(dnaX, cy - r)
                lineTo(dnaX + r, cy)
                lineTo(dnaX, cy + r)
                lineTo(dnaX - r, cy)
                close()
            }
            drawPath(diamond, color = colors.paper)
            drawPath(diamond, color = colors.ink, style = Stroke(width = 2.dp.toPx()))
        }
    }
}
