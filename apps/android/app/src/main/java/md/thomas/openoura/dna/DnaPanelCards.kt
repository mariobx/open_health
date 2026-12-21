package md.thomas.openoura.dna

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchC
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsTag
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// ── Shared Quiet Ink Badges & Canvas Charts ──────────────────────────────────

@Composable
internal fun DnaMonoBadge(text: String, accent: Color, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = text,
        modifier = modifier
            .border(BorderStroke(1.dp, colors.rule), shape)
            .background(colors.rule.copy(alpha = 0.25f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = accent,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun DnaMagnitudePill(
    magnitude: String,
    customLabel: String? = null,
    modifier: Modifier = Modifier,
) {
    val norm = DnaRepository.normalizeMagnitude(magnitude)
    val accent = dnaMagnitudeColor(norm)
    val label = customLabel ?: norm
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = label.lowercase(Locale.US),
        modifier = modifier
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.45f)), shape)
            .background(accent.copy(alpha = 0.12f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        color = accent,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun dnaMagnitudeColor(magnitude: String): Color {
    val colors = Obs.colors
    return when (DnaRepository.normalizeMagnitude(magnitude)) {
        "good" -> colors.good
        "watch" -> colors.bad
        else -> colors.muted
    }
}

@Composable
private fun StackedTriBar(
    firstCount: Int,
    secondCount: Int,
    thirdCount: Int,
    firstColor: Color,
    secondColor: Color,
    thirdColor: Color,
    height: Dp = 8.dp,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val total = (firstCount + secondCount + thirdCount).coerceAtLeast(0)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2)),
    ) {
        if (total <= 0) {
            drawRect(colors.rule, size = size)
            return@Canvas
        }
        val segments = listOf(
            firstColor to firstCount,
            secondColor to secondCount,
            thirdColor to thirdCount,
        ).filter { it.second > 0 }
        var x = 0f
        for ((color, count) in segments) {
            val w = size.width * (count.toFloat() / total.toFloat())
            drawRect(color = color, topLeft = Offset(x, 0f), size = Size(w + 0.5f, size.height))
            x += w
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val colors = Obs.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, fontFamily = Obs.mono, fontSize = 11.sp, color = colors.ink2)
    }
}

@Composable
private fun SpectrumGauge(
    position: Float,
    leftLabel: String,
    rightLabel: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val clamped = position.coerceIn(0f, 1f)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp),
        ) {
            val cy = size.height / 2f
            val trackH = 6.dp.toPx()
            val radius = trackH / 2f
            drawRoundRect(
                color = colors.rule,
                topLeft = Offset(0f, cy - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = CornerRadius(radius, radius),
            )
            // Center reference tick
            val midX = size.width / 2f
            drawLine(
                color = colors.muted.copy(alpha = 0.5f),
                start = Offset(midX, cy - 6.dp.toPx()),
                end = Offset(midX, cy + 6.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
            )
            // Marker pin
            val pinR = 6.dp.toPx()
            val px = pinR + (size.width - pinR * 2f) * clamped
            drawCircle(color = colors.paper, radius = pinR + 1.5.dp.toPx(), center = Offset(px, cy))
            drawCircle(color = accent, radius = pinR, center = Offset(px, cy))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(leftLabel, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
            Text(rightLabel, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        }
    }
}

@Composable
private fun CompactScoreGaugeRow(
    score: DnaPanelsEngine.ScoreGaugeItem,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val accent = dnaMagnitudeColor(score.magnitude)
    val covPct = (score.coverageFraction * 100.0).roundToInt()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.rule.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = score.name,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            score.bandLabel?.let { lbl ->
                DnaMagnitudePill(magnitude = score.magnitude, customLabel = lbl)
            }
        }
        val barFrac = (score.gaugeFraction ?: score.coverageFraction).toFloat().coerceIn(0f, 1f)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
        ) {
            drawRect(colors.rule, size = size)
            val fillW = size.width * barFrac
            if (fillW > 0f) {
                drawRect(accent.copy(alpha = 0.8f), size = Size(fillW, size.height))
            }
            // Subtle band guide ticks at 1/3 and 2/3 for illustrative range
            if (score.isIllustrative) {
                for (t in listOf(0.333f, 0.666f)) {
                    val tx = size.width * t
                    drawLine(
                        color = colors.paper.copy(alpha = 0.7f),
                        start = Offset(tx, 0f),
                        end = Offset(tx, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "score ${DnaPanelsEngine.formatScoreValue(score.value)}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.ink2,
            )
            Text(
                text = "${score.matched}/${score.total} SNPs ($covPct%)",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun PanelSubgroupSection(
    subgroups: List<DnaPanelsEngine.PanelSubgroup>,
    defaultExpanded: Boolean = false,
) {
    if (subgroups.isEmpty()) return
    val colors = Obs.colors
    var expanded by remember { mutableStateOf(defaultExpanded) }
    val totalShown = subgroups.sumOf { it.traits.size }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (group in subgroups) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ObsTag(group.title, modifier = Modifier.weight(1f))
                    Text(
                        text = "${group.matchedCount}/${group.totalCount}",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                    )
                    if (group.watchCount > 0) {
                        DnaMagnitudePill("watch", "${group.watchCount} watch")
                    }
                    if (group.goodCount > 0) {
                        DnaMagnitudePill("good", "${group.goodCount} good")
                    }
                }
                val visible = if (expanded) {
                    group.traits
                } else {
                    val notable = group.traits.filter {
                        DnaPanelsEngine.isMatched(it) &&
                            DnaRepository.normalizeMagnitude(it.interp?.magnitude) != "neutral"
                    }
                    if (notable.isNotEmpty()) notable.take(3) else group.traits.filter { DnaPanelsEngine.isMatched(it) }.take(2)
                }
                for (trait in visible) {
                    CompactTraitLine(trait)
                }
                if (!expanded && group.traits.size > visible.size) {
                    Text(
                        text = "+${group.traits.size - visible.size} more in ${group.title.lowercase(Locale.US)}",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                    )
                }
            }
        }
        if (totalShown > 3) {
            Text(
                text = if (expanded) "collapse marker list" else "show all $totalShown panel markers",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.link,
                modifier = Modifier
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun DnaFullInspectorLink(
    data: AllTimeSeriesData,
    label: String,
) {
    val colors = Obs.colors
    var open by remember { mutableStateOf(false) }
    Text(
        text = label,
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = colors.link,
        modifier = Modifier
            .clickable { open = true }
            .padding(vertical = 2.dp),
    )
    if (open) {
        AllTimeGraphDialog(
            data = data,
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun CompactTraitLine(trait: DnaTraitResult) {
    val colors = Obs.colors
    val matched = DnaPanelsEngine.isMatched(trait)
    val mag = DnaRepository.normalizeMagnitude(trait.interp?.magnitude)
    val rawGeno = trait.genotype?.trim().orEmpty()
    val geno = when {
        !trait.found -> "miss"
        trait.noCall || rawGeno.isEmpty() || rawGeno.all { it == '-' } -> "nc"
        else -> WidgetMetadataBatchC.sanitizeCopy(rawGeno)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .background(if (matched) dnaMagnitudeColor(mag) else colors.rule, CircleShape)
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = trait.name.ifBlank { trait.rsid },
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = if (matched) colors.ink else colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildString {
                if (trait.rsid.isNotBlank()) append(trait.rsid)
                val lbl = trait.interp?.label?.takeIf { it.isNotBlank() }
                if (matched && lbl != null) {
                    if (isNotEmpty()) append(" · ")
                    append(lbl)
                } else if (!matched) {
                    if (isNotEmpty()) append(" · ")
                    append(if (trait.noCall) "no call" else "not on chip")
                }
            }
            if (sub.isNotEmpty()) {
                Text(
                    text = sub,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DnaMonoBadge(
            text = geno,
            accent = if (matched) colors.ink else colors.muted,
        )
    }
}

// ── Card 1: Genome Coverage & Call Quality ────────────────────────────────────

@Composable
fun GenomeCoverageCard(model: DnaPanelsEngine.CoverageSummary) {
    val colors = Obs.colors
    val callPctInt = model.callRatePct.roundToInt()
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaCoverageInspector(model) }

    DomainCard(
        title = "Genome Call Quality",
        question = "How many catalog DNA markers and multi gene score sites did your genome file read cleanly?",
        state = model.state,
        source = "DnaReport.file, build, traits[*].(found, noCall, category), scores[*].(matched, total)",
        method = "Counts cleanly read two letter DNA sites, unreadable chip spots (no calls), and untested markers overall and by category, plus average site coverage across all evaluated scores.",
        citation = "Sherry et al. 2001",
        headline = "$callPctInt%",
        allTimeSeries = inspectorSeries,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = model.fileName,
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            model.genomeBuild?.let { build ->
                DnaMonoBadge(text = build, accent = colors.ink2)
            }
        }

        StackedTriBar(
            firstCount = model.matchedTraits,
            secondCount = model.noCallTraits,
            thirdCount = model.missingTraits,
            firstColor = colors.good,
            secondColor = colors.wake,
            thirdColor = colors.rule,
            height = 10.dp,
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LegendDot(colors.good, "Called ${model.matchedTraits}")
            LegendDot(colors.wake, "No call ${model.noCallTraits}")
            LegendDot(colors.muted.copy(alpha = 0.5f), "Missing ${model.missingTraits}")
        }

        val scoreCovStr = model.avgScoreCoveragePct?.let { "${it.roundToInt()}%" } ?: "n/a"
        StatRow(
            items = listOf(
                "Traits" to "${model.matchedTraits}/${model.totalTraits}",
                "Scores" to "${model.scoreCount}",
                "PGS" to "${model.pgsScoreCount}",
                "Score Cov" to scoreCovStr,
            )
        )

        if (model.categoryRows.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            ObsTag("CALL COVERAGE BY CATEGORY")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (row in model.categoryRows) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = row.displayName,
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = colors.ink2,
                            modifier = Modifier.width(72.dp),
                            maxLines = 1,
                        )
                        StackedTriBar(
                            firstCount = row.matched,
                            secondCount = row.noCall,
                            thirdCount = row.missing,
                            firstColor = colors.good.copy(alpha = 0.85f),
                            secondColor = colors.wake,
                            thirdColor = colors.rule,
                            height = 6.dp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${row.matched}/${row.total}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            modifier = Modifier.width(38.dp),
                        )
                    }
                }
            }
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open full call inspector (${inspectorSeries.detailRows.size} rows) ›",
        )

        Text(
            text = "Educational summary only, not a clinical genetic test or medical advice.",
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            color = colors.muted,
        )
    }
}

// ── Card 2: Category Overview Matrix ──────────────────────────────────────────

@Composable
fun CategoryMatrixCard(
    model: DnaPanelsEngine.CategoryMatrixModel,
    onJumpToCategory: (String) -> Unit,
    onJumpToWatch: () -> Unit,
    onJumpToGood: () -> Unit,
) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaCategoryMatrixInspector(model) }

    DomainCard(
        title = "Category Balance",
        question = "How do favorable, typical, and watch DNA variants split across all 8 health areas?",
        state = model.state,
        source = "DnaInsights.categoryCounts across sleep, athletic, nutrition, cardio, neuro, pharma, traits, immune",
        method = "Groups matched catalog markers into 8 everyday health areas and counts favorable (good), typical (neutral), and watch results.",
        citation = "SNPedia / ClinVar",
        headline = "${model.watchCount} watch",
        allTimeSeries = inspectorSeries,
    ) {
        StackedTriBar(
            firstCount = model.goodCount,
            secondCount = model.neutralCount,
            thirdCount = model.watchCount,
            firstColor = colors.good,
            secondColor = colors.chart.copy(alpha = 0.45f),
            thirdColor = colors.bad,
            height = 10.dp,
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickJumpBadge(
                label = "Watch (${model.watchCount})",
                accent = if (model.watchCount > 0) colors.bad else colors.muted,
                onClick = onJumpToWatch,
            )
            QuickJumpBadge(
                label = "Good (${model.goodCount})",
                accent = if (model.goodCount > 0) colors.good else colors.muted,
                onClick = onJumpToGood,
            )
            QuickJumpBadge(
                label = "Neutral (${model.neutralCount})",
                accent = colors.ink2,
                onClick = { onJumpToCategory(DnaPanelsEngine.FILTER_ALL) },
            )
        }

        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in model.rows) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onJumpToCategory(row.category) }
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = row.displayName,
                        fontFamily = Obs.prose,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier.width(74.dp),
                        maxLines = 1,
                    )
                    Text(
                        text = "${row.matched}/${row.total}",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                        modifier = Modifier.width(38.dp),
                    )
                    StackedTriBar(
                        firstCount = row.good,
                        secondCount = row.neutral,
                        thirdCount = row.watch,
                        firstColor = colors.good,
                        secondColor = colors.chart.copy(alpha = 0.42f),
                        thirdColor = colors.bad,
                        height = 7.dp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${row.good}G ${row.watch}W",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = if (row.watch > 0) colors.bad else colors.ink2,
                        modifier = Modifier.width(48.dp),
                    )
                    Text(
                        text = ">",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                }
            }
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open full variant inspector (${inspectorSeries.detailRows.size} rows) ›",
        )

        Text(
            text = "Tap any category row to filter Traits, or open the full inspector above.",
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            color = colors.muted,
        )
    }
}

@Composable
private fun QuickJumpBadge(label: String, accent: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.4f)), shape)
            .background(accent.copy(alpha = 0.08f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = accent,
    )
}

// ── Card 3: Pharmacogenomics (PGx) Gene Panel ─────────────────────────────────

@Composable
fun PgxPanelCard(model: DnaPanelsEngine.PgxPanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaPgxInspector(model) }
    val headline = if (model.watchGeneCount > 0) {
        "${model.watchGeneCount} watch"
    } else {
        "typical"
    }

    DomainCard(
        title = "Pharmacogenomics Panel",
        question = "How do your inherited liver enzyme genes affect processing of common medications?",
        state = model.state,
        source = "DnaReport.traits where category == pharma (CYP2C19, CYP2C9, VKORC1, SLCO1B1, DPYD, TPMT, UGT1A1, CYP3A5, NAT2, OPRM1, ABCB1)",
        method = "Groups medication markers by liver enzyme pathway and translates tested CYP2C19 (*2/*17), CYP2C9 (*2/*3), and NAT2 (*5/*6) letter pairs into standard CPIC metabolizer speeds.",
        citation = "CPIC (Lee 2022, Johnson 2017)",
        headline = headline,
        allTimeSeries = inspectorSeries,
    ) {
        // Mandatory clinical safety banner
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bad.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                .border(BorderStroke(1.dp, colors.bad.copy(alpha = 0.35f)), RoundedCornerShape(6.dp))
                .padding(10.dp),
        ) {
            Text(
                text = "Educational pharmacogenetics only. Never change medication or dosing based on consumer DNA data; confirm any clinical PGx findings with a doctor or pharmacist.",
                fontFamily = Obs.prose,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = colors.ink2,
            )
        }

        StackedTriBar(
            firstCount = model.goodGeneCount,
            secondCount = model.neutralGeneCount,
            thirdCount = model.watchGeneCount,
            firstColor = colors.good,
            secondColor = colors.chart.copy(alpha = 0.45f),
            thirdColor = colors.bad,
            height = 7.dp,
        )

        model.warfarinCombinedNote?.let { note ->
            Text(
                text = note,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                color = colors.ink2,
            )
        }

        var showAllGenes by remember { mutableStateOf(false) }
        val visibleGenes = if (showAllGenes) model.genes else model.genes.take(6)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (gene in visibleGenes) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.rule.copy(alpha = 0.2f), RoundedCornerShape(6.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = gene.gene,
                            fontFamily = Obs.mono,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                        gene.diplotype?.let { dip ->
                            DnaMonoBadge(text = dip, accent = colors.ink2)
                        }
                        Spacer(Modifier.weight(1f))
                        if (gene.matchedCount > 0) {
                            DnaMagnitudePill(magnitude = gene.magnitude)
                        } else {
                            DnaMonoBadge(text = "uncalled", accent = colors.muted)
                        }
                    }
                    Text(
                        text = "${gene.phenotype} · ${gene.drugClass}",
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink2,
                    )
                    Text(
                        text = gene.detail,
                        fontFamily = Obs.prose,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = colors.muted,
                    )
                }
            }
        }

        if (model.genes.size > 6) {
            Text(
                text = if (showAllGenes) "show top 6 pathways" else "show all ${model.genes.size} gene pathways",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.link,
                modifier = Modifier.clickable { showAllGenes = !showAllGenes },
            )
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open full PGx SNP table (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 4: Nutrigenomics & Methylation Panel ─────────────────────────────────

@Composable
fun NutrigenomicsPanelCard(model: DnaPanelsEngine.NutrigenomicsPanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaNutrigenomicsInspector(model) }
    val headline = when (model.mthfr?.status) {
        MthfrStatus.HOMOZYGOUS_C677T -> "C677T hom"
        MthfrStatus.COMPOUND_HETEROZYGOUS -> "MTHFR comp"
        MthfrStatus.SINGLE_HETEROZYGOUS -> "MTHFR het"
        MthfrStatus.HOMOZYGOUS_A1298C -> "A1298C hom"
        MthfrStatus.NORMAL -> "MTHFR norm"
        null -> "${model.matchedTraits}/${model.totalTraits}"
    }

    DomainCard(
        title = "Nutrigenomics & Methylation",
        question = "How do your genes handle folate B vitamins, iron absorption, vitamin D, lactose, and caffeine?",
        state = model.state,
        source = "DnaReport.traits (nutrition), MTHFR rs1801133+rs1801131, HFE rs1800562+rs1799945, scores (methylation-folate, vitamin-d-pathway, caffeine-sensitivity)",
        method = "Combines two marker MTHFR folate enzyme and HFE iron absorption checks with nutrient summary bars and grouped food metabolism markers.",
        citation = "Liew 2015 · Jiang 2018 · Feder 1996",
        headline = headline,
        allTimeSeries = inspectorSeries,
    ) {
        model.mthfr?.let { m ->
            SynthesisCallout(
                title = "MTHFR Methylation",
                subtitle = "${m.label} · rs1801133 ${m.c677tGenotype} · rs1801131 ${m.a1298cGenotype}",
                magnitude = m.magnitude,
                body = m.summary,
            )
        }

        model.hfe?.let { h ->
            val genoParts = listOfNotNull(
                h.c282yGenotype?.let { "rs1800562 $it" },
                h.h63dGenotype?.let { "rs1799945 $it" },
            ).joinToString(" · ")
            SynthesisCallout(
                title = "HFE Iron Regulation",
                subtitle = "${h.label} · $genoParts",
                magnitude = h.magnitude,
                body = h.summary,
            )
        }

        val pairedScores = listOfNotNull(model.methylationScore, model.vitaminDScore, model.caffeineScore)
        if (pairedScores.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ObsTag("PAIRED COMPOSITE GAUGES")
                for (sc in pairedScores) {
                    CompactScoreGaugeRow(sc)
                }
            }
        }

        if (model.subgroups.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            PanelSubgroupSection(model.subgroups)
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all nutrition SNPs (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 5: Athletic & Recovery Genetics Panel ────────────────────────────────

@Composable
fun AthleticPanelCard(model: DnaPanelsEngine.AthleticPanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaAthleticInspector(model) }
    val shortHeadline = when {
        model.spectrumLabel.contains("Endurance", ignoreCase = true) -> "Endurance"
        model.spectrumLabel.contains("Power", ignoreCase = true) -> "Power"
        model.spectrumLabel.contains("Balanced", ignoreCase = true) -> "Hybrid"
        else -> "${model.matchedTraits}/${model.totalTraits}"
    }

    DomainCard(
        title = "Athletic & Recovery",
        question = "Do your muscle fiber and collagen genes lean toward sprint power, aerobic endurance, or tendon caution?",
        state = model.state,
        source = "DnaReport.traits (athletic: ACTN3, ACE, PPARGC1A, PPARA, COL5A1, COL1A1, IL6, MCT1, VEGFA, NOS3, ADRB2, AMPD1, GABPB1) + endurance-vs-power score",
        method = "Places your power vs endurance balance across ACTN3, ACE, PPARGC1A, and PPARA on a 0 to 1 slider and groups muscle fiber, oxygen delivery, and tendon recovery markers.",
        citation = "Ma et al. 2013",
        headline = shortHeadline,
        allTimeSeries = inspectorSeries,
    ) {
        model.spectrumPosition?.let { pos ->
            SpectrumGauge(
                position = pos.toFloat(),
                leftLabel = "Power / Sprint",
                rightLabel = "Aerobic Endurance",
                accent = colors.good,
            )
        }

        StatRow(
            items = listOf(
                "Profile" to model.spectrumLabel.substringBefore(" ("),
                "Tendon Watch" to "${model.tendonWatchCount}",
                "Called" to "${model.matchedTraits}/${model.totalTraits}",
            )
        )

        model.enduranceScore?.let { sc ->
            CompactScoreGaugeRow(sc)
        }

        if (model.subgroups.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            PanelSubgroupSection(model.subgroups)
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all athletic SNPs (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 6: Sleep & Circadian Genetics Panel ──────────────────────────────────

@Composable
fun SleepPanelCard(model: DnaPanelsEngine.SleepPanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaSleepInspector(model) }
    val shortHeadline = when {
        model.chronotypeLabel.contains("Morning", ignoreCase = true) -> "Morning"
        model.chronotypeLabel.contains("Evening", ignoreCase = true) -> "Evening"
        model.chronotypeLabel.contains("Intermediate", ignoreCase = true) -> "Balanced"
        else -> "${model.matchedTraits}/${model.totalTraits}"
    }

    DomainCard(
        title = "Sleep & Circadian",
        question = "Do your body clock, deep sleep, and caffeine genes lean morning lark or night owl?",
        state = model.state,
        source = "DnaReport.traits (sleep: RGS16, CLOCK, PER2, PER3, ADA, ADORA2A, MTNR1B, ABCC9, PAX8, HCRTR2) + sleep-chronotype-morning score",
        method = "Maps your morningness score (or body clock letters across RGS16, CLOCK, PER2, and PER3) alongside deep slow wave sleep, melatonin, and caffeine sleep sensitivity markers.",
        citation = "Jones et al. 2019 · Lane et al. 2016",
        headline = shortHeadline,
        allTimeSeries = inspectorSeries,
    ) {
        model.chronotypePosition?.let { pos ->
            SpectrumGauge(
                position = pos.toFloat(),
                leftLabel = "Evening Leaning",
                rightLabel = "Morning Leaning",
                accent = colors.deep,
            )
        }

        model.chronotypeScore?.let { sc ->
            CompactScoreGaugeRow(sc)
        }

        if (model.subgroups.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            PanelSubgroupSection(model.subgroups)
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all sleep SNPs (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 7: Cardiometabolic & ApoE Panel ──────────────────────────────────────

@Composable
fun CardioPanelCard(model: DnaPanelsEngine.CardioPanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaCardioInspector(model) }
    val headline = model.apoe?.haplotype ?: "${model.watchCount} watch"

    DomainCard(
        title = "Cardiometabolic & ApoE",
        question = "What do your APOE cholesterol pair and heart, Lp(a), clotting, and blood sugar genes show?",
        state = model.state,
        source = "DnaReport.traits (cardio + TCF7L2 + FTO), APOE rs429358+rs7412, scores (cardiometabolic-lipids, t2d-illustrative)",
        method = "Determines your APOE pair from rs429358 and rs7412, pairs cholesterol and blood sugar summary gauges, and groups Lp(a), chromosome 9p21, blood pressure, and blood clotting markers.",
        citation = "Bennet 2007 · Clarke 2009 · Helgadottir 2007",
        headline = headline,
        allTimeSeries = inspectorSeries,
    ) {
        model.apoe?.let { a ->
            SynthesisCallout(
                title = "APOE Pair (${a.haplotype})",
                subtitle = "rs429358 ${a.rs429358} · rs7412 ${a.rs7412}",
                magnitude = a.magnitude,
                body = a.summary,
            )
        }

        if (model.clottingWatchCount > 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.bad.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                    .border(BorderStroke(1.dp, colors.bad.copy(alpha = 0.35f)), RoundedCornerShape(6.dp))
                    .padding(10.dp),
            ) {
                Text(
                    text = "A clotting factor watch variant (Factor V Leiden or Prothrombin G20210A) was detected. Share lab confirmation with your doctor before surgery or long flights.",
                    fontFamily = Obs.prose,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = colors.ink2,
                )
            }
        }

        val pairedScores = listOfNotNull(model.lipidsScore, model.t2dScore)
        if (pairedScores.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ObsTag("PAIRED COMPOSITE GAUGES")
                for (sc in pairedScores) {
                    CompactScoreGaugeRow(sc)
                }
            }
        }

        if (model.subgroups.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            PanelSubgroupSection(model.subgroups)
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all cardio SNPs (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 8: Neurotransmitter & Stress Response Panel ──────────────────────────

@Composable
fun NeuroPanelCard(model: DnaPanelsEngine.NeuroPanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaNeuroInspector(model) }
    val headline = when (model.comt?.style) {
        DnaPanelsEngine.ComtStyle.WARRIOR -> "Warrior"
        DnaPanelsEngine.ComtStyle.BALANCED -> "Balanced"
        DnaPanelsEngine.ComtStyle.WORRIER -> "Worrier"
        null -> "${model.matchedTraits}/${model.totalTraits}"
    }

    DomainCard(
        title = "Neuro & Stress Response",
        question = "How fast does your COMT gene clear stress chemicals alongside learning and aging markers?",
        state = model.state,
        source = "DnaReport.traits (neuro: COMT, BDNF, OXTR, DRD2/ANKK1, HTR2A, FAAH, KIBRA, SNAP25, FOXO3, TERT, CHRNA5)",
        method = "Places COMT Val158Met (rs4680) on the brain dopamine clearance slider and groups stress signaling, memory plasticity, and cellular aging markers.",
        citation = "Meyer-Lindenberg 2006 · Egan 2003 · Hariri 2009",
        headline = headline,
        allTimeSeries = inspectorSeries,
    ) {
        model.comt?.let { c ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "COMT Val158Met · ${c.label}",
                        fontFamily = Obs.prose,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                    DnaMonoBadge(text = "rs4680 ${c.genotype}", accent = colors.ink2)
                }
                SpectrumGauge(
                    position = c.position,
                    leftLabel = "Warrior (Val/Val)",
                    rightLabel = "Worrier (Met/Met)",
                    accent = colors.ink,
                )
                Text(
                    text = c.summary,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = colors.ink2,
                )
            }
        }

        if (model.subgroups.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            PanelSubgroupSection(model.subgroups)
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all neuro SNPs (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 9: Immune & Oxidative Defense Panel ──────────────────────────────────

@Composable
fun ImmunePanelCard(model: DnaPanelsEngine.ImmunePanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaImmuneInspector(model) }
    val headline = when {
        model.watchCount > 0 -> "${model.watchCount} watch"
        model.goodCount > 0 -> "${model.goodCount} good"
        else -> "${model.matchedTraits}/${model.totalTraits}"
    }

    DomainCard(
        title = "Immune & Oxidative",
        question = "What do your cellular antioxidant cleanup, inflammation, and HLA gut immunity genes show?",
        state = model.state,
        source = "DnaReport.traits (immune: SOD2, GSTP1, NQO1, TNF, CRP, IL10, FUT2, HLA-DQ2.5, ABO) + oxidative-recovery score",
        method = "Pairs your oxidative recovery gauge with cellular antioxidant enzymes, inflammation messengers, blood group tags, and HLA gut immunity markers.",
        citation = "Carlsson 2009 · Silva 2020 · WTCCC 2007",
        headline = headline,
        allTimeSeries = inspectorSeries,
    ) {
        model.oxidativeScore?.let { sc ->
            CompactScoreGaugeRow(sc)
        }

        if (model.subgroups.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            PanelSubgroupSection(model.subgroups)
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all immune SNPs (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 10: Sensory & Physical Traits Showcase ───────────────────────────────

@Composable
fun SensoryTraitsCard(model: DnaPanelsEngine.SensoryTraitsPanelModel) {
    val colors = Obs.colors
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaSensoryInspector(model) }

    DomainCard(
        title = "Sensory & Physical Traits",
        question = "Which bitter taste, cilantro smell, sun sensitivity, eye pigment, and earwax traits show up in your DNA?",
        state = model.state,
        source = "DnaReport.traits (traits + TAS2R38 rs713598/rs1726866 + OR6A2 rs72921001)",
        method = "Combines two TAS2R38 bitter taste sites and MC1R sun sensitivity sites alongside classic single marker taste, smell, pigment, and physical traits.",
        citation = "Kim 2003 · Yoshiura 2006 · Eiberg 2008",
        headline = "${model.matchedTraits}/${model.totalTraits}",
        allTimeSeries = inspectorSeries,
    ) {
        model.bitterTaste?.let { b ->
            SynthesisCallout(
                title = "TAS2R38 Bitter Taste",
                subtitle = "${b.label} · ${b.genotypeDetail}",
                magnitude = "neutral",
                body = b.summary,
            )
        }

        model.mc1r?.let { m ->
            SynthesisCallout(
                title = "MC1R Pigmentation & UV",
                subtitle = "${m.label} · ${m.genotypeDetail}",
                magnitude = m.magnitude,
                body = m.summary,
            )
        }

        if (model.subgroups.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            PanelSubgroupSection(model.subgroups)
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all trait SNPs (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

// ── Card 11: Polygenic & Composite Score Gauges ───────────────────────────────

@Composable
fun CompositeScoresCard(
    model: DnaPanelsEngine.ScoresPanelModel,
    expandedScoreKeys: Set<String>,
    onToggleScore: (String) -> Unit,
) {
    val colors = Obs.colors
    val totalCount = model.allScores.size
    val inspectorSeries = remember(model) { WidgetMetadataBatchC.buildDnaScoresInspector(model) }

    DomainCard(
        title = "Composite & PGS Gauges",
        question = "Where do your 8 multi marker summary gauges and any EBI Polygenic Score models land?",
        state = model.state,
        source = "DnaReport.scores[*].(id, source, value, metric, fraction, matched, total, ambiguous, mismatched, band, contributors)",
        method = "Plots your 8 built in summary scores along their possible weight range and displays raw weighted sums plus matched site coverage for any fetched EBI PGS Catalog models.",
        citation = "Lambert et al. 2021",
        headline = "$totalCount scores",
        allTimeSeries = inspectorSeries,
    ) {
        val avgCovStr = model.avgCoveragePct?.let { "${it.roundToInt()}%" } ?: "n/a"
        StatRow(
            items = listOf(
                "Illustrative" to "${model.illustrativeScores.size}",
                "PGS Catalog" to "${model.pgsCatalogScores.size}",
                "Avg Coverage" to avgCovStr,
            )
        )

        if (model.illustrativeScores.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            ObsTag("ILLUSTRATIVE MULTI SNP COMPOSITES")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (sc in model.illustrativeScores) {
                    val key = "${sc.source}:${sc.id}"
                    FullScoreGaugeBlock(
                        score = sc,
                        expanded = key in expandedScoreKeys,
                        onToggle = { onToggleScore(key) },
                    )
                }
            }
        }

        if (model.pgsCatalogScores.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            ObsTag("EBI PGS CATALOG MODELS")
            Text(
                text = "Raw PGS sums have no population percentile without an ancestry matched reference group; bars below show matched SNP coverage.",
                fontFamily = Obs.prose,
                fontSize = 11.sp,
                color = colors.muted,
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (sc in model.pgsCatalogScores) {
                    val key = "${sc.source}:${sc.id}"
                    FullScoreGaugeBlock(
                        score = sc,
                        expanded = key in expandedScoreKeys,
                        onToggle = { onToggleScore(key) },
                    )
                }
            }
        }

        DnaFullInspectorLink(
            data = inspectorSeries,
            label = "open all score weights (${inspectorSeries.detailRows.size} rows) ›",
        )
    }
}

@Composable
private fun FullScoreGaugeBlock(
    score: DnaPanelsEngine.ScoreGaugeItem,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = Obs.colors
    val accent = if (score.isIllustrative) dnaMagnitudeColor(score.magnitude) else colors.chart
    val covPct = (score.coverageFraction * 100.0).roundToInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.rule.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = score.name,
                    fontFamily = Obs.serif,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
                val meta = listOfNotNull(
                    score.id.takeIf { it.isNotBlank() },
                    score.category.takeIf { it.isNotBlank() }?.let(DnaPanelsEngine::displayCategoryName),
                    score.genomeBuild,
                    if (score.logScaled) "ln scaled" else score.weightType,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
                }
            }
            if (score.bandLabel != null) {
                DnaMagnitudePill(magnitude = score.magnitude, customLabel = score.bandLabel)
            } else {
                DnaMonoBadge(text = "PGS", accent = colors.ink2)
            }
        }

        // Horizontal gauge bar (band position for illustrative, coverage bar for PGS)
        val gaugeFill = (score.gaugeFraction ?: score.coverageFraction).toFloat().coerceIn(0f, 1f)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp)),
        ) {
            drawRect(colors.rule, size = size)
            val w = size.width * gaugeFill
            if (w > 0f) {
                drawRect(accent.copy(alpha = 0.82f), size = Size(w, size.height))
            }
            if (score.isIllustrative) {
                for (tick in listOf(0.333f, 0.666f)) {
                    val tx = size.width * tick
                    drawLine(
                        color = colors.paper.copy(alpha = 0.75f),
                        start = Offset(tx, 0f),
                        end = Offset(tx, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val valueLabel = if (score.isIllustrative) {
                "sum ${DnaPanelsEngine.formatScoreValue(score.value)}"
            } else {
                "raw sum ${DnaPanelsEngine.formatScoreValue(score.value)}"
            }
            Text(valueLabel, fontFamily = Obs.mono, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.ink)
            Text(
                text = "${score.matched}/${score.total} SNPs ($covPct%)",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.ink2,
            )
        }

        if (score.ambiguous > 0 || score.mismatched > 0) {
            Text(
                text = "${score.ambiguous} ambiguous · ${score.mismatched} mismatched excluded",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }

        score.note?.let { n ->
            Text(n, fontFamily = Obs.prose, fontSize = 11.sp, lineHeight = 15.sp, color = colors.muted)
        }

        if (score.contributors.isNotEmpty()) {
            val shown = if (expanded) score.contributors else score.contributors.take(3)
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (c in shown) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = c.rsid.ifBlank { "-" },
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.ink,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${c.effectAllele} x${c.dosage}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                        )
                        val sign = if (c.contribution >= 0.0) "+" else ""
                        Text(
                            text = "$sign${"%.3f".format(Locale.US, c.contribution)}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (abs(c.contribution) < 1e-6) colors.muted else colors.ink2,
                        )
                    }
                }
            }
            if (score.contributors.size > 3) {
                Text(
                    text = if (expanded) {
                        "show top 3 contributors"
                    } else {
                        "show all ${score.contributors.size} contributors"
                    },
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.link,
                    modifier = Modifier.clickable(onClick = onToggle),
                )
            }
        }
    }
}

// ── Reusable Synthesis Callout Block ──────────────────────────────────────────

@Composable
private fun SynthesisCallout(
    title: String,
    subtitle: String,
    magnitude: String,
    body: String,
) {
    val colors = Obs.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.rule.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                fontFamily = Obs.serif,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            DnaMagnitudePill(magnitude = magnitude)
        }
        Text(
            text = subtitle,
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            color = colors.muted,
        )
        Text(
            text = body,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = colors.ink2,
        )
    }
}
