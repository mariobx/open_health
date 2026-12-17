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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Primary 3-tab bottom navigation destinations in exact left-to-right order:
 * Data (LEFT) · Dashboard (MIDDLE) · Settings (RIGHT).
 */
enum class MainTab(val label: String) {
    DATA("Data"),
    DASHBOARD("Dashboard"),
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
 * Primary right-tab Settings container switching cleanly between Sync & Hub and Profile
 * via a Quiet Ink Segmented control with zero back-arrow clutter.
 */
@Composable
fun SettingsHubScreen(
    syncContent: @Composable () -> Unit,
    profileContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: SettingsSection = SettingsSection.SYNC,
    onSectionChange: ((SettingsSection) -> Unit)? = null,
) {
    val colors = Obs.colors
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
            Box(
                modifier = Modifier
                    .border(BorderStroke(1.dp, colors.rule), RoundedCornerShape(8.dp))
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
