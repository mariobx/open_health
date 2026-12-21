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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
    radius: Dp = 12.dp,
    surface: Color = NightSpecPalette.SurfacePrimary,
    border: Color = NightSpecPalette.GrayMedium,
): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .clip(shape)
        .background(surface, shape)
        .border(BorderStroke(1.dp, border), shape)
        .padding(padding)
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

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                fontFamily = Obs.prose,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = NightSpecPalette.CoolOffWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (batteryPct != null && batteryPct in 0..100) {
                val batColor = when {
                    batteryPct <= 15 -> NightSpecPalette.Coral
                    batteryPct <= 25 -> NightSpecPalette.Amber
                    else -> NightSpecPalette.GrayLightest
                }
                val pillShape = RoundedCornerShape(10.dp)
                Row(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(NightSpecPalette.GrayDarkest)
                        .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), pillShape)
                        .clickable(role = Role.Button, onClick = onOpenSettings)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(batColor, CircleShape),
                    )
                    Text(
                        text = "$batteryPct%",
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = NightSpecPalette.WarmOffWhite,
                        style = tabular,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }

            UiModeToggleChip(
                mode = AppUiMode.NIGHT_SPEC,
                onToggle = onToggleClassic,
            )

            Spacer(Modifier.width(6.dp))

            // Top-right Ring / Settings button with live pulsing #6FCBFF dot.
            val ringBtnShape = RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(ringBtnShape)
                    .background(NightSpecPalette.GrayDark)
                    .border(
                        BorderStroke(
                            1.dp,
                            if (syncBusy) NightSpecPalette.LightBlue.copy(alpha = 0.7f) else NightSpecPalette.GrayMedium,
                        ),
                        ringBtnShape,
                    )
                    .clickable(role = Role.Button, onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(17.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val strokePx = 1.6.dp.toPx()
                    drawCircle(
                        color = NightSpecPalette.WarmOffWhite,
                        radius = size.minDimension * 0.38f,
                        center = c,
                        style = Stroke(width = strokePx),
                    )
                    drawCircle(
                        color = NightSpecPalette.LightBlue,
                        radius = 1.8.dp.toPx(),
                        center = Offset(c.x, c.y - size.minDimension * 0.38f),
                    )
                }
                if (syncBusy || recentlySynced) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(3.dp)
                            .size(6.dp)
                            .background(
                                color = NightSpecPalette.LightBlue.copy(alpha = pulseAlpha),
                                shape = CircleShape,
                            ),
                    )
                }
            }
        }

        // Live sync banner whenever sync is active
        if (syncBusy) {
            val bannerShape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(bannerShape)
                    .background(NightSpecPalette.GrayDarkest)
                    .border(BorderStroke(1.dp, NightSpecPalette.LightBlue.copy(alpha = 0.45f)), bannerShape)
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
                )
            }
        }

        // Date scrubber row when days are available
        if (onSelectDay != null && availableDays.isNotEmpty() && selectedDay != null) {
            val idx = availableDays.indexOf(selectedDay).coerceAtLeast(0)
            val hasOlder = idx < availableDays.lastIndex
            val hasNewer = idx > 0
            val isLatest = idx == 0
            val scrubShape = RoundedCornerShape(10.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(scrubShape)
                    .background(NightSpecPalette.GrayDarkest)
                    .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), scrubShape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "‹ Prev",
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .then(
                            if (hasOlder) Modifier.clickable { onSelectDay(availableDays[idx + 1]) }
                            else Modifier
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = if (hasOlder) NightSpecPalette.LightBlue else NightSpecPalette.GrayLight.copy(alpha = 0.45f),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (isLatest) "Latest · $selectedDay" else selectedDay,
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = NightSpecPalette.WarmOffWhite,
                        style = tabular,
                    )
                    if (!isLatest) {
                        Text(
                            text = "Jump latest",
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(NightSpecPalette.BlueDarkDelta)
                                .clickable { onSelectDay(availableDays.first()) }
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = NightSpecPalette.CoolOffWhite,
                        )
                    }
                }

                Text(
                    text = "Next ›",
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .then(
                            if (hasNewer) Modifier.clickable { onSelectDay(availableDays[idx - 1]) }
                            else Modifier
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = if (hasNewer) NightSpecPalette.LightBlue else NightSpecPalette.GrayLight.copy(alpha = 0.45f),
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
