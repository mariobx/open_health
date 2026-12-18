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
import androidx.compose.ui.graphics.Brush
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

/**
 * Primary 3-tab bottom navigation destinations in exact left-to-right order:
 * Data (LEFT) · Dashboard (MIDDLE) · Settings (RIGHT).
 */
enum class MainTab(val label: String) {
    DATA("Data"),
    DASHBOARD("Dashboard"),
    SETTINGS("Settings"),
}

/**
 * Primary 4-tab Ring Dark OLED bottom navigation destinations:
 * Today · Vitals · My Health · Settings.
 */
enum class RingDarkTab(val label: String) {
    TODAY("Today"),
    VITALS("Vitals"),
    MY_HEALTH("My Health"),
    SETTINGS("Settings"),
}

/** Sub-sections hosted inside the right-hand Settings tab. */
enum class SettingsSection(val label: String) {
    SYNC("Sync & Hub"),
    PROFILE("Profile"),
}

/**
 * Persistent 3-tab Quiet Ink bottom navigation bar.
 * Hand-drawn minimal Canvas icons with a top accent indicator on the selected tab
 * and a live sync status dot on Settings.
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
            .height(62.dp)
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
                .weight(1f)
                .selectableGroup(),
        ) {
            for (tab in MainTab.entries) {
                val isSelected = tab == selected
                val tint = if (isSelected) colors.ink else colors.muted
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(tab) },
                            role = Role.Tab,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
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
                        )
                    }
                }
            }
        }
    }
}

/**
 * Persistent 4-tab Ring Dark OLED bottom navigation bar with obsidian glass surface,
 * top hairline, luminous active pill indicator, and live sync dot on Settings.
 */
@Composable
fun RingDarkBottomBar(
    selected: RingDarkTab,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    onSelect: (RingDarkTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val syncDotAlpha = if (syncBusy) {
        val transition = rememberInfiniteTransition(label = "ringDarkBarSyncPulse")
        val alpha by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "ringDarkBarSyncDotAlpha",
        )
        alpha
    } else {
        1.0f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(colors.navGlass),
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
                .weight(1f)
                .selectableGroup(),
        ) {
            for (tab in RingDarkTab.entries) {
                val isSelected = tab == selected
                val iconTint = if (isSelected) colors.accentAction else colors.muted
                val textTint = if (isSelected) colors.ink else colors.muted
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(tab) },
                            role = Role.Tab,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        // Subtle radial glow behind the top indicator pill.
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .width(40.dp)
                                .height(10.dp)
                                .background(
                                    brush = Brush.verticalGradient(
                                        listOf(
                                            colors.accentAction.copy(alpha = 0.28f),
                                            Color.Transparent,
                                        )
                                    )
                                ),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .width(28.dp)
                                .height(2.5.dp)
                                .background(
                                    color = colors.accentAction,
                                    shape = RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp),
                                ),
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            RingDarkTabIcon(
                                tab = tab,
                                tint = iconTint,
                                strokeWidth = 1.6.dp,
                            )
                            if (tab == RingDarkTab.SETTINGS && (syncBusy || recentlySynced)) {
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
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            letterSpacing = 0.4.sp,
                            color = textTint,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Primary right-tab Settings container switching cleanly between Sync & Hub and Profile,
 * plus a compact Interface Mode selector accessible in both Classic and Ring Dark modes.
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
) {
    val colors = Obs.colors
    val isRingDark = Obs.isRingDark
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
                Text(
                    text = "Settings",
                    fontFamily = Obs.serif,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                )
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

            val segShape = RoundedCornerShape(if (isRingDark) 10.dp else 8.dp)
            Box(
                modifier = Modifier
                    .clip(segShape)
                    .background(if (isRingDark) colors.surface else colors.paper)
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
    val isRingDark = Obs.isRingDark
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ObsTag("Interface mode")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (mode in AppUiMode.entries) {
                val isSelected = mode == selected
                val cardShape = RoundedCornerShape(if (isRingDark) 12.dp else 8.dp)
                val cardBg = when {
                    isRingDark && isSelected -> colors.surfaceElevated
                    isRingDark -> colors.surface
                    isSelected -> colors.ink.copy(alpha = 0.05f)
                    else -> colors.paper
                }
                val cardBorder = when {
                    isRingDark && isSelected -> colors.accentAction
                    isSelected -> colors.ink
                    else -> colors.rule
                }
                val shortCopy = when (mode) {
                    AppUiMode.CLASSIC -> "Quiet Ink paper layout"
                    AppUiMode.RING_DARK -> "OLED cockpit & score rings"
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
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
                            )
                        }
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(
                                        if (isRingDark) colors.accentAction else colors.good,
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModePreviewSwatch(mode: AppUiMode) {
    val bg = if (mode == AppUiMode.RING_DARK) Color(0xFF080B12) else Color(0xFFFBFAF6)
    val border = if (mode == AppUiMode.RING_DARK) Color(0xFF2E3D5C) else Color(0xFFD2CCC0)
    val accent = if (mode == AppUiMode.RING_DARK) Color(0xFF34D399) else Color(0xFF26231E)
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
            if (mode == AppUiMode.RING_DARK) {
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
private fun RingDarkTabIcon(
    tab: RingDarkTab,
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
            RingDarkTab.TODAY -> {
                // Clean concentric ring emblem for the daily cockpit.
                val center = Offset(w * 0.5f, h * 0.5f)
                drawCircle(tint, radius = w * 0.38f, center = center, style = stroke)
                drawCircle(tint.copy(alpha = 0.45f), radius = w * 0.16f, center = center, style = Stroke(strokePx * 0.85f))
            }

            RingDarkTab.VITALS -> {
                // Crisp physiological pulse waveform.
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

            RingDarkTab.MY_HEALTH -> {
                // 2x2 rounded bento grid for domains, trends, and DNA.
                val pad = strokePx * 0.7f
                val gap = w * 0.14f
                val cell = (w - pad * 2f - gap) / 2f
                val corner = CornerRadius(2.2.dp.toPx(), 2.2.dp.toPx())
                val cellSize = Size(cell, cell)

                drawRoundRect(tint, Offset(pad, pad), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad + cell + gap, pad), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad, pad + cell + gap), cellSize, corner, style = stroke)
                drawRoundRect(tint, Offset(pad + cell + gap, pad + cell + gap), cellSize, corner, style = stroke)
            }

            RingDarkTab.SETTINGS -> {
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
                // Clean 2×2 grid of 4 rounded squares echoing the DataHubScreen tile grid.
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
                // Crisp heartbeat / pulse waveform.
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
                // Two horizontal minimalist slider tracks with open circular knobs.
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
