package md.thomas.openoura.ui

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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.store.AppUiMode
import md.thomas.openoura.ui.nightspec.NightSpecPalette

/**
 * Primary 3-tab Classic Quiet Ink bottom navigation destinations:
 * Data (LEFT) · Dashboard (MIDDLE) · Settings (RIGHT).
 */
enum class MainTab(val label: String) {
    DATA("Data"),
    DASHBOARD("Dashboard"),
    SETTINGS("Settings"),
}

/**
 * Primary 4-tab Night Spec bottom navigation destinations matching `UI-VISUAL-SPEC-neutral.md`:
 * Today · Vitals · My Health · Explore.
 */
enum class NightSpecTab(val label: String) {
    TODAY("Today"),
    VITALS("Vitals"),
    MY_HEALTH("My Health"),
    EXPLORE("Explore"),
}

/** Sub-sections hosted inside the Settings hub. */
enum class SettingsSection(val label: String) {
    SYNC("Sync & Hub"),
    PROFILE("Profile"),
}

/**
 * Persistent 3-tab Quiet Ink bottom navigation bar.
 */
@Composable
fun OpenOuraBottomBar(
    selected: MainTab,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val syncDotAlpha = if (syncBusy) {
        val transition = rememberInfiniteTransition(label = "bottomBarSyncPulse")
        val alpha by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bottomBarSyncDotAlpha",
        )
        alpha
    } else {
        1.0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 62.dp)
            .background(colors.paper),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(colors.rule),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(vertical = 8.dp),
        ) {
            for (tab in MainTab.entries) {
                val isSelected = tab == selected
                val tint = if (isSelected) colors.ink else colors.muted
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(tab) },
                            role = Role.Tab,
                        )
                        .padding(vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(y = (-8).dp)
                                .width(24.dp)
                                .height(2.dp)
                                .background(
                                    color = colors.ink,
                                    shape = RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp),
                                ),
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            BottomTabIcon(
                                tab = tab,
                                tint = tint,
                                strokeWidth = 1.5.dp,
                            )
                            if (tab == MainTab.SETTINGS && (syncBusy || recentlySynced)) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 5.dp, y = (-2).dp)
                                        .size(6.dp)
                                        .background(
                                            color = colors.good.copy(alpha = syncDotAlpha),
                                            shape = CircleShape,
                                        ),
                                )
                            }
                        }
                        Text(
                            text = tab.label,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                            letterSpacing = 0.6.sp,
                            color = tint,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Persistent 4-tab Night Spec `#000000` bottom navigation bar (`layout_bottom_navigation_view`).
 */
@Composable
fun NightSpecBottomBar(
    selected: NightSpecTab,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    onSelect: (NightSpecTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val syncDotAlpha = if (syncBusy) {
        val transition = rememberInfiniteTransition(label = "nightSpecBarSyncPulse")
        val alpha by transition.animateFloat(
            initialValue = 0.30f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 680),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "nightSpecBarSyncDotAlpha",
        )
        alpha
    } else {
        1.0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .background(NightSpecPalette.NavGlassSlate),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(NightSpecPalette.NightSpecHairline),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(vertical = 8.dp),
        ) {
            for (tab in NightSpecTab.entries) {
                val isSelected = tab == selected
                val iconTint = if (isSelected) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLightest.copy(alpha = 0.65f)
                val textTint = if (isSelected) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLightest.copy(alpha = 0.72f)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(tab) },
                            role = Role.Tab,
                        )
                        .padding(vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(y = (-8).dp)
                                .width(28.dp)
                                .height(2.5.dp)
                                .background(
                                    color = NightSpecPalette.LightBlue,
                                    shape = RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp),
                                ),
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            NightSpecTabIcon(
                                tab = tab,
                                tint = iconTint,
                                strokeWidth = 1.6.dp,
                                filled = isSelected,
                            )
                            if (tab == NightSpecTab.TODAY && (syncBusy || recentlySynced)) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 6.dp, y = (-2).dp)
                                        .size(6.dp)
                                        .background(
                                            color = NightSpecPalette.LightBlue.copy(alpha = syncDotAlpha),
                                            shape = CircleShape,
                                        ),
                                )
                            }
                        }
                        Text(
                            text = tab.label,
                            fontFamily = Obs.prose,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = textTint,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Settings container switching cleanly between Sync & Hub and Profile, plus the Interface Mode
 * selector (`Classic` vs `Night Spec`). Accepts optional [onBack] when opened as a full-screen
 * sheet from Night Spec's top-right Ring/Settings button.
 */
@Composable
fun SettingsHubScreen(
    syncContent: @Composable () -> Unit,
    profileContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: SettingsSection = SettingsSection.SYNC,
    onSectionChange: ((SettingsSection) -> Unit)? = null,
    uiMode: AppUiMode = AppUiMode.CLASSIC,
    onSelectUiMode: ((AppUiMode) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    var section by remember(initialSection) { mutableStateOf(initialSection) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.paper),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (onBack != null) {
                        val backShape = RoundedCornerShape(if (isNightSpec) 8.dp else 6.dp)
                        Text(
                            text = "‹ Back",
                            modifier = Modifier
                                .clip(backShape)
                                .background(if (isNightSpec) colors.surfaceElevated else colors.paper)
                                .border(BorderStroke(1.dp, colors.rule), backShape)
                                .clickable(role = Role.Button, onClick = onBack)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = colors.ink,
                        )
                    }
                    Text(
                        text = "Settings",
                        fontFamily = if (isNightSpec) Obs.prose else Obs.serif,
                        fontSize = 25.sp,
                        fontWeight = if (isNightSpec) FontWeight.Bold else FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 1,
                    )
                }
                Text(
                    text = "Ring sync, homelab hub & profile",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
            }

            if (onSelectUiMode != null) {
                InterfaceModePicker(
                    selected = uiMode,
                    onSelect = onSelectUiMode,
                )
            }

            val segShape = RoundedCornerShape(if (isNightSpec) 10.dp else 8.dp)
            Box(
                modifier = Modifier
                    .clip(segShape)
                    .background(if (isNightSpec) colors.surface else colors.paper)
                    .border(BorderStroke(1.dp, colors.rule), segShape)
                    .padding(3.dp),
            ) {
                Segmented(
                    options = SettingsSection.entries.map { it.label },
                    selectedIndex = SettingsSection.entries.indexOf(section),
                    onSelect = { index ->
                        val next = SettingsSection.entries[index]
                        section = next
                        onSectionChange?.invoke(next)
                    },
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(colors.rule),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when (section) {
                SettingsSection.SYNC -> syncContent()
                SettingsSection.PROFILE -> profileContent()
            }
        }
    }
}

@Composable
private fun InterfaceModePicker(
    selected: AppUiMode,
    onSelect: (AppUiMode) -> Unit,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ObsTag("Interface mode")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (mode in AppUiMode.entries) {
                val isSelected = mode == selected
                val cardShape = RoundedCornerShape(if (isNightSpec) 12.dp else 8.dp)
                val cardBg = when {
                    isNightSpec && isSelected -> colors.surfaceElevated
                    isNightSpec -> colors.surface
                    isSelected -> colors.ink.copy(alpha = 0.05f)
                    else -> colors.paper
                }
                val cardBorder = when {
                    isNightSpec && isSelected -> colors.accentAction
                    isSelected -> colors.ink
                    else -> colors.rule
                }
                val shortCopy = when (mode) {
                    AppUiMode.CLASSIC -> "Quiet Ink paper layout"
                    AppUiMode.NIGHT_SPEC -> "Midnight slate Oura 4 layout"
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(cardShape)
                        .background(cardBg)
                        .border(BorderStroke(if (isSelected) 1.5.dp else 1.dp, cardBorder), cardShape)
                        .clickable(role = Role.RadioButton) { onSelect(mode) }
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            ModePreviewSwatch(mode = mode)
                            Text(
                                text = mode.label,
                                fontFamily = Obs.mono,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(
                                        if (isNightSpec) colors.accentAction else colors.good,
                                        CircleShape,
                                    ),
                            )
                        }
                    }
                    Text(
                        text = shortCopy,
                        fontFamily = Obs.prose,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = colors.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePreviewSwatch(mode: AppUiMode) {
    val bg = if (mode == AppUiMode.NIGHT_SPEC) NightSpecPalette.CanvasBlack else Color(0xFFFBFAF6)
    val border = if (mode == AppUiMode.NIGHT_SPEC) NightSpecPalette.GrayMedium else Color(0xFFD2CCC0)
    val accent = if (mode == AppUiMode.NIGHT_SPEC) NightSpecPalette.LightBlue else Color(0xFF26231E)
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(bg)
            .border(BorderStroke(1.dp, border), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(10.dp)) {
            val strokePx = 1.4.dp.toPx()
            if (mode == AppUiMode.NIGHT_SPEC) {
                drawCircle(
                    color = accent,
                    radius = size.minDimension * 0.36f,
                    style = Stroke(width = strokePx),
                )
            } else {
                val y1 = size.height * 0.32f
                val y2 = size.height * 0.68f
                drawLine(accent, Offset(size.width * 0.16f, y1), Offset(size.width * 0.84f, y1), strokePx, StrokeCap.Round)
                drawLine(accent.copy(alpha = 0.65f), Offset(size.width * 0.16f, y2), Offset(size.width * 0.66f, y2), strokePx, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun NightSpecTabIcon(
    tab: NightSpecTab,
    tint: Color,
    strokeWidth: Dp,
    filled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val strokePx = strokeWidth.toPx()
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (tab) {
            NightSpecTab.TODAY -> {
                val center = Offset(w * 0.5f, h * 0.5f)
                if (filled) {
                    drawCircle(tint.copy(alpha = 0.22f), radius = w * 0.42f, center = center)
                }
                drawCircle(tint, radius = w * 0.38f, center = center, style = stroke)
                drawCircle(tint, radius = if (filled) w * 0.18f else w * 0.12f, center = center)
            }

            NightSpecTab.VITALS -> {
                val pulse = Path().apply {
                    moveTo(w * 0.06f, h * 0.54f)
                    lineTo(w * 0.27f, h * 0.54f)
                    lineTo(w * 0.40f, h * 0.20f)
                    lineTo(w * 0.56f, h * 0.82f)
                    lineTo(w * 0.68f, h * 0.44f)
                    lineTo(w * 0.77f, h * 0.54f)
                    lineTo(w * 0.94f, h * 0.54f)
                }
                drawPath(
                    pulse,
                    color = tint,
                    style = Stroke(width = if (filled) strokePx * 1.35f else strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            NightSpecTab.MY_HEALTH -> {
                val heart = Path().apply {
                    moveTo(w * 0.50f, h * 0.84f)
                    cubicTo(w * 0.12f, h * 0.60f, w * 0.10f, h * 0.26f, w * 0.31f, h * 0.22f)
                    cubicTo(w * 0.42f, h * 0.20f, w * 0.48f, h * 0.30f, w * 0.50f, h * 0.36f)
                    cubicTo(w * 0.52f, h * 0.30f, w * 0.58f, h * 0.20f, w * 0.69f, h * 0.22f)
                    cubicTo(w * 0.90f, h * 0.26f, w * 0.88f, h * 0.60f, w * 0.50f, h * 0.84f)
                    close()
                }
                if (filled) {
                    drawPath(heart, color = tint.copy(alpha = 0.26f))
                }
                drawPath(heart, color = tint, style = stroke)
            }

            NightSpecTab.EXPLORE -> {
                val pad = strokePx * 0.7f
                val gap = w * 0.14f
                val cell = (w - pad * 2f - gap) / 2f
                val corner = CornerRadius(2.2.dp.toPx(), 2.2.dp.toPx())
                val cellSize = Size(cell, cell)
                if (filled) {
                    drawRoundRect(tint.copy(alpha = 0.26f), Offset(pad, pad), cellSize, corner)
                    drawRoundRect(tint.copy(alpha = 0.26f), Offset(pad + cell + gap, pad), cellSize, corner)
                    drawRoundRect(tint.copy(alpha = 0.26f), Offset(pad, pad + cell + gap), cellSize, corner)
                    drawRoundRect(tint.copy(alpha = 0.26f), Offset(pad + cell + gap, pad + cell + gap), cellSize, corner)
                }
                drawRoundRect(tint, Offset(pad, pad), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad + cell + gap, pad), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad, pad + cell + gap), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad + cell + gap, pad + cell + gap), cellSize, corner, style = stroke)
            }
        }
    }
}

@Composable
private fun BottomTabIcon(
    tab: MainTab,
    tint: Color,
    strokeWidth: Dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(18.dp)) {
        val w = size.width
        val h = size.height
        val strokePx = strokeWidth.toPx()
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (tab) {
            MainTab.DATA -> {
                val pad = strokePx * 0.7f
                val gap = w * 0.14f
                val cell = (w - pad * 2f - gap) / 2f
                val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                val cellSize = Size(cell, cell)

                drawRoundRect(tint, Offset(pad, pad), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad + cell + gap, pad), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad, pad + cell + gap), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad + cell + gap, pad + cell + gap), cellSize, corner, style = stroke)
            }

            MainTab.DASHBOARD -> {
                val pulse = Path().apply {
                    moveTo(w * 0.06f, h * 0.54f)
                    lineTo(w * 0.27f, h * 0.54f)
                    lineTo(w * 0.40f, h * 0.20f)
                    lineTo(w * 0.56f, h * 0.82f)
                    lineTo(w * 0.68f, h * 0.44f)
                    lineTo(w * 0.77f, h * 0.54f)
                    lineTo(w * 0.94f, h * 0.54f)
                }
                drawPath(pulse, color = tint, style = stroke)
            }

            MainTab.SETTINGS -> {
                val knobR = 2.25.dp.toPx()
                val topY = h * 0.32f
                val topKnobX = w * 0.35f
                drawLine(tint, Offset(w * 0.08f, topY), Offset(topKnobX - knobR, topY), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(topKnobX + knobR, topY), Offset(w * 0.92f, topY), strokePx, StrokeCap.Round)
                drawCircle(tint, radius = knobR, center = Offset(topKnobX, topY), style = stroke)

                val botY = h * 0.68f
                val botKnobX = w * 0.65f
                drawLine(tint, Offset(w * 0.08f, botY), Offset(botKnobX - knobR, botY), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(botKnobX + knobR, botY), Offset(w * 0.92f, botY), strokePx, StrokeCap.Round)
                drawCircle(tint, radius = knobR, center = Offset(botKnobX, botY), style = stroke)
            }
        }
    }
}
