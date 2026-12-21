package md.thomas.openoura.ui.nightspec

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.store.AppUiMode
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.UiModeToggleChip

/**
 * Clean-room Night Spec color system recovered statically in `neutral-analysis/`.
 * Uses system sans and monospace typography and original Compose Canvas vector icons.
 */
object NightSpecPalette {
    // Core monochrome surfaces
    val CanvasBlack = Color(0xFF000000)
    val GrayDarkest = Color(0xFF151619)
    val SurfacePrimary = Color(0xFF19191C)
    val GrayDark = Color(0xFF222428)
    val GrayMedium = Color(0xFF32353B)
    val GrayLight = Color(0xFF72757C)
    val GrayLightest = Color(0xFF9FA7B8)
    val GrayLightest10 = Color(0x1A9FA7B8)

    // Light-on-dark typography & icon fills
    val WarmOffWhite = Color(0xFFF6ECE7)
    val CoolOffWhite = Color(0xFFF2F3F5)

    // Physiological & status accents
    val LightBlue = Color(0xFF6FCBFF)
    val BlueDarkDelta = Color(0xFF24477B)
    val BlueMediumBedtime = Color(0xFF448DC2)
    val DaytimeHrGrid = Color(0xFF2E5C90)
    val DaytimeHrStickBase = Color(0x556FCBFF)
    val Cyan = Color(0xFF0EE8EB)
    val Coral = Color(0xFFFC6558)
    val Amber = Color(0xFFEEA62F)
    val ChartAverageLine = Color(0xFF727778)

    // Nightly movement monochrome bar ramp
    val MovementMotionless = Color(0xFF30302E)
    val MovementRestless = Color(0xFF4A4A4A)
    val MovementTossing = Color(0xFFAEAEAE)
    val MovementActive = Color(0xFFF1F1F1)

    // 7-stop temperature ramp (freezing -> hot)
    val TempFreezing = Color(0xFF175EC9)
    val TempQuiteCold = Color(0xFF38B9E2)
    val TempChilling = Color(0xFF1BEF9E)
    val TempRegular = Color(0xFF8FE81A)
    val TempWarm = Color(0xFFE8EF37)
    val TempQuiteHot = Color(0xFFF49527)
    val TempHot = Color(0xFFEA4B4B)

    val TemperatureRampColors: List<Color> = listOf(
        TempFreezing,
        TempQuiteCold,
        TempChilling,
        TempRegular,
        TempWarm,
        TempQuiteHot,
        TempHot,
    )

    // Exact 5-stop linear badge / tier gradient
    val TierGradientStops: Array<Pair<Float, Color>> = arrayOf(
        0.00f to Color(0xFF6FCBFF),
        0.36f to Color(0xFF4683AD),
        0.66f to Color(0xFF274D6F),
        0.88f to Color(0xFF142C49),
        1.00f to Color(0xFF0D1F3B),
    )

    val NightSpecBackdropTop = Color(0xFF0A101B)
    val NightSpecBackdropMid = Color(0xFF0F1827)
    val NightSpecBackdropBottom = Color(0xFF090E17)
    val NightSpecSurfaceSlate = Color(0xFF17202E)
    val NightSpecSurfaceElevated = Color(0xFF1B2636)
    val NightSpecHairline = Color(0x14FFFFFF) // white @ 8%
    val NavGlassSlate = Color(0xF00D1420) // #0D1420 @ 94%
    val CrownGold = Color(0xFFE6C27A)

    fun backdropBrush(): Brush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to NightSpecBackdropTop,
            0.48f to NightSpecBackdropMid,
            1.0f to NightSpecBackdropBottom,
        ),
    )

    fun tierHorizontalBrush(): Brush = Brush.horizontalGradient(colorStops = TierGradientStops)

    fun tierVerticalBrush(): Brush = Brush.verticalGradient(colorStops = TierGradientStops)

    /** `bg_insights_hero_gradient`: vertical gradient transparent to pure black. */
    fun insightsHeroScrimBrush(): Brush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.00f to Color.Transparent,
            0.55f to Color(0xCC000000),
            1.00f to CanvasBlack,
        )
    )

    /** `bg_shadow_gradient`: vertical gradient black to transparent under pager indicator. */
    fun pagerShadowBrush(): Brush = Brush.verticalGradient(
        colors = listOf(CanvasBlack, Color.Transparent)
    )

    fun tierAccent(tier: NightSpecScoreTier): Color = when (tier) {
        NightSpecScoreTier.OPTIMAL -> LightBlue
        NightSpecScoreTier.GOOD -> LightBlue
        NightSpecScoreTier.FAIR -> Amber
        NightSpecScoreTier.PAY_ATTENTION -> Coral
        NightSpecScoreTier.CALIBRATING -> GrayLightest
    }
}

fun Modifier.nightSpecCard(
    padding: Dp = 16.dp,
    radius: Dp = 18.dp,
    surface: Color = NightSpecPalette.NightSpecSurfaceSlate,
    border: Color = NightSpecPalette.NightSpecHairline,
    onClick: (() -> Unit)? = null,
): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .clip(shape)
        .background(surface, shape)
        .border(BorderStroke(0.5.dp, border), shape)
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .padding(padding)
}

/**
 * Reusable Oura 4 circular score dial with editorial serif display score and
 * champagne-gold `#E6C27A` crown badge for scores >= 85.
 */
@Composable
fun OuraScoreDial(
    score: Int?,
    label: String,
    accent: Color = NightSpecPalette.LightBlue,
    sizeDp: Dp = 54.dp,
    showCrown: Boolean = (score != null && score >= 85),
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val valid = NightSpecScoreTier.sanitizeScore1To100(score)
    val frac = if (valid != null) (valid / 100f).coerceIn(0.04f, 1f) else 0f
    val ringColor = if (showCrown) NightSpecPalette.CrownGold else accent

    Column(
        modifier = modifier
            .then(
                if (onClick != null) Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                else Modifier
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier.size(sizeDp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val strokePx = 3.2.dp.toPx()
                val inset = strokePx * 0.7f
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                drawArc(
                    color = Color(0x28FFFFFF),
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                if (frac > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = 135f,
                        sweepAngle = 270f * frac,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            }
            Text(
                text = valid?.toString() ?: "—",
                fontFamily = Obs.serif,
                fontSize = if (sizeDp >= 64.dp) 22.sp else 17.sp,
                fontWeight = FontWeight.Medium,
                color = if (valid != null) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLightest,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
            )
            if (showCrown) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .background(NightSpecPalette.NightSpecBackdropTop, CircleShape)
                        .padding(horizontal = 2.dp),
                ) {
                    Text(
                        text = "♛",
                        fontSize = 10.sp,
                        color = NightSpecPalette.CrownGold,
                    )
                }
            }
        }
        Text(
            text = label,
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = NightSpecPalette.GrayLightest,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Shared top navigation and live-sync bar across Today, Vitals, My Health, and Explore in Night Spec.
 * Includes animated pulsing `#6FCBFF` sync dot, battery pill, optional date scrubber, 1-tap `Classic`
 * switch, and the Top-Right Ring/Settings icon button.
 */
@Composable
fun NightSpecTopBar(
    title: String,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    syncPhaseText: String,
    batteryPct: Int?,
    onToggleClassic: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    selectedDay: String? = null,
    availableDays: List<String> = emptyList(),
    onSelectDay: ((String) -> Unit)? = null,
) {
    val tabular = TextStyle(fontFeatureSettings = "tnum")
    var menuOpen by remember { mutableStateOf(false) }
    val pulseAlpha = if (syncBusy) {
        val transition = rememberInfiniteTransition(label = "nightSpecSyncPulse")
        val a by transition.animateFloat(
            initialValue = 0.28f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 680),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "nightSpecDotAlpha",
        )
        a
    } else {
        1.0f
    }

    val idx = if (selectedDay != null && availableDays.isNotEmpty()) availableDays.indexOf(selectedDay).coerceAtLeast(0) else 0
    val isLatest = idx == 0
    val hasOlder = onSelectDay != null && availableDays.isNotEmpty() && idx < availableDays.lastIndex
    val hasNewer = onSelectDay != null && availableDays.isNotEmpty() && idx > 0

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Clean 3-slot Oura 4 header: ≡ menu | centered Title / Date scrubber | circular Ring+Battery arc
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(NightSpecPalette.NightSpecSurfaceSlate)
                        .border(BorderStroke(0.5.dp, NightSpecPalette.NightSpecHairline), CircleShape)
                        .clickable(role = Role.Button) { menuOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val strokePx = 1.6.dp.toPx()
                        for (yf in listOf(0.24f, 0.50f, 0.76f)) {
                            drawLine(
                                color = NightSpecPalette.CoolOffWhite,
                                start = Offset(1f, size.height * yf),
                                end = Offset(size.width - 1f, size.height * yf),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    modifier = Modifier.background(NightSpecPalette.NightSpecSurfaceElevated),
                ) {
                    DropdownMenuItem(
                        text = { Text("Switch to Classic (Paper)", color = NightSpecPalette.CoolOffWhite, fontFamily = Obs.prose, fontSize = 13.sp) },
                        onClick = {
                            menuOpen = false
                            onToggleClassic()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Sync, Hub & Settings", color = NightSpecPalette.CoolOffWhite, fontFamily = Obs.prose, fontSize = 13.sp) },
                        onClick = {
                            menuOpen = false
                            onOpenSettings()
                        },
                    )
                    if (onSelectDay != null && availableDays.isNotEmpty() && !isLatest) {
                        DropdownMenuItem(
                            text = { Text("Jump to Latest Day", color = NightSpecPalette.LightBlue, fontFamily = Obs.prose, fontSize = 13.sp) },
                            onClick = {
                                menuOpen = false
                                onSelectDay(availableDays.first())
                            },
                        )
                    }
                }
            }

            // Center slot: title + compact date chevron selector
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (onSelectDay != null && selectedDay != null && availableDays.isNotEmpty()) {
                    Text(
                        text = "‹",
                        modifier = Modifier
                            .clip(CircleShape)
                            .then(if (hasOlder) Modifier.clickable { onSelectDay(availableDays[idx + 1]) } else Modifier)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        fontFamily = Obs.prose,
                        fontSize = 18.sp,
                        color = if (hasOlder) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLight.copy(alpha = 0.35f),
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable(enabled = onSelectDay != null && !isLatest && availableDays.isNotEmpty()) {
                        onSelectDay?.invoke(availableDays.first())
                    },
                ) {
                    Text(
                        text = title,
                        fontFamily = Obs.serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = NightSpecPalette.CoolOffWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (selectedDay != null) {
                        Text(
                            text = if (isLatest) "Today · $selectedDay" else selectedDay,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = if (isLatest) NightSpecPalette.GrayLightest else NightSpecPalette.LightBlue,
                            style = tabular,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (onSelectDay != null && selectedDay != null && availableDays.isNotEmpty()) {
                    Text(
                        text = "›",
                        modifier = Modifier
                            .clip(CircleShape)
                            .then(if (hasNewer) Modifier.clickable { onSelectDay(availableDays[idx - 1]) } else Modifier)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        fontFamily = Obs.prose,
                        fontSize = 18.sp,
                        color = if (hasNewer) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLight.copy(alpha = 0.35f),
                    )
                }
            }

            // Right slot: circular Ring icon with integrated battery arc
            val batFrac = (batteryPct?.coerceIn(0, 100) ?: 0) / 100f
            val batArcColor = when {
                batteryPct == null -> NightSpecPalette.GrayLight.copy(alpha = 0.4f)
                batteryPct <= 15 -> NightSpecPalette.Coral
                batteryPct <= 25 -> NightSpecPalette.Amber
                else -> NightSpecPalette.LightBlue
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(NightSpecPalette.NightSpecSurfaceSlate)
                    .clickable(role = Role.Button, onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(38.dp)) {
                    val strokePx = 2.dp.toPx()
                    val inset = strokePx
                    val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                    drawCircle(
                        color = Color(0x22FFFFFF),
                        radius = arcSize.minDimension * 0.5f,
                        style = Stroke(width = strokePx),
                    )
                    if (batteryPct != null) {
                        drawArc(
                            color = batArcColor.copy(alpha = if (syncBusy) pulseAlpha else 1f),
                            startAngle = -90f,
                            sweepAngle = 360f * batFrac,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                        )
                    }
                    // Inner ring icon
                    val c = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(
                        color = NightSpecPalette.WarmOffWhite,
                        radius = 7.dp.toPx(),
                        center = c,
                        style = Stroke(width = 1.6.dp.toPx()),
                    )
                }
                if (syncBusy || recentlySynced) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(7.dp)
                            .background(NightSpecPalette.LightBlue.copy(alpha = pulseAlpha), CircleShape),
                    )
                }
            }
        }

        // Live sync banner whenever sync is active
        if (syncBusy) {
            val bannerShape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(bannerShape)
                    .background(NightSpecPalette.NightSpecSurfaceSlate)
                    .border(BorderStroke(0.5.dp, NightSpecPalette.LightBlue.copy(alpha = 0.45f)), bannerShape)
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(NightSpecPalette.LightBlue.copy(alpha = pulseAlpha), CircleShape),
                )
                Text(
                    text = syncPhaseText.ifBlank { "Syncing ring..." },
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = NightSpecPalette.CoolOffWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Live",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NightSpecPalette.LightBlue,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
fun NightSpecProvenancePill(
    label: String,
    accent: Color = NightSpecPalette.GrayLightest,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.16f))
            .border(BorderStroke(0.8.dp, accent.copy(alpha = 0.45f)), shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        fontWeight = FontWeight.SemiBold,
        color = accent,
        maxLines = 1,
        softWrap = false,
    )
}
