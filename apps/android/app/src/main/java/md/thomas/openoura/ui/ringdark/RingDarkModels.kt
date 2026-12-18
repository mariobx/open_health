package md.thomas.openoura.ui.ringdark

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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.data.WakingActivityTimeline
import md.thomas.openoura.data.WorkoutSession
import md.thomas.openoura.ui.Obs

// Pure Kotlin models for Ring Dark analytics (no Android or Compose types inside data classes).

enum class RingPillar(val title: String, val shortLabel: String) {
    READINESS("Readiness", "Readiness"),
    SLEEP("Sleep", "Sleep"),
    ACTIVITY("Activity", "Activity"),
}

enum class ScoreTier(val label: String) {
    OPTIMAL("Optimal"),
    GOOD("Good"),
    FAIR("Fair"),
    PAY_ATTENTION("Pay Attention"),
    CALIBRATING("Calibrating");

    companion object {
        fun fromScore(score: Int?): ScoreTier = when {
            score == null -> CALIBRATING
            score >= 85 -> OPTIMAL
            score >= 70 -> GOOD
            score >= 60 -> FAIR
            else -> PAY_ATTENTION
        }
    }
}

enum class PhysioZone(val label: String, val shortLabel: String) {
    SLEEP("Sleep", "Sleep"),
    RESTORATIVE("Restorative", "Restorative"),
    ENGAGED("Engaged", "Engaged"),
    ELEVATED("Elevated", "Elevated"),
    ACTIVITY("Active", "Active"),
}

enum class FocusTone {
    CALM,
    POSITIVE,
    CAUTION,
    ALERT,
    SETUP,
}

enum class FocusActionKind {
    OPEN_VITALS,
    OPEN_READINESS,
    OPEN_SLEEP,
    OPEN_ACTIVITY,
    OPEN_SYNC,
}

data class ContributorMetric(
    val id: String,
    val label: String,
    val valueText: String,
    val score: Int?,
    val tier: ScoreTier,
    val detail: String,
    val available: Boolean,
)

data class PillarScoreModel(
    val pillar: RingPillar,
    val score: Int?,
    val tier: ScoreTier,
    val calibratingProgress: Float?,
    val headline: String,
    val subtitle: String,
    val contributors: List<ContributorMetric>,
    val dayTypeLabel: String? = null,
    val dayTypeGuidance: String? = null,
)

data class DailyFocusHero(
    val tag: String,
    val title: String,
    val body: String,
    val ctaLabel: String,
    val tone: FocusTone,
    val actionKind: FocusActionKind,
    val highlights: List<Pair<String, String>> = emptyList(),
)

data class DaytimeTimelinePoint(
    val hourFraction: Double,
    val clockLabel: String,
    val bpm: Double?,
    val minBpm: Double?,
    val maxBpm: Double?,
    val met: Double?,
    val zone: PhysioZone,
)

data class DaytimeTimelineModel(
    val day: String?,
    val points: List<DaytimeTimelinePoint>,
    val latestBpm: Double?,
    val latestClockLabel: String?,
    val minBpm: Double?,
    val medianBpm: Double?,
    val maxBpm: Double?,
    val restingBaselineBpm: Double?,
    val sleepMin: Int,
    val restorativeMin: Int,
    val engagedMin: Int,
    val elevatedMin: Int,
    val activeMin: Int,
    val bucketMinutes: Int,
    val methodNote: String = "Estimated from HR and motion",
)

data class VitalBaselineItem(
    val id: String,
    val vitalKind: VitalKind?,
    val title: String,
    val unit: String,
    val decimals: Int,
    val latestValue: Double?,
    val latestText: String,
    val typicalLow: Double?,
    val typicalHigh: Double?,
    val outerLow: Double?,
    val outerHigh: Double?,
    val rangeText: String,
    val isOutlier: Boolean,
    val outlierDirection: String?,
    val calibrated: Boolean,
    val sampleNights: Int,
    val series14d: List<Double>,
    val baselineMedian: Double?,
    val higherIsBetter: Boolean,
)

data class SleepArchitectureModel(
    val day: String?,
    val hasNight: Boolean,
    val startHm: String?,
    val endHm: String?,
    val inBedHours: Double?,
    val asleepMin: Double?,
    val efficiencyPct: Double?,
    val solMin: Double?,
    val wasoMin: Double?,
    val awakenings: Int?,
    val cycles: Int?,
    val fragIndex: Double?,
    val deepPct: Double?,
    val lightPct: Double?,
    val remPct: Double?,
    val wakePct: Double?,
    val deepMin: Double?,
    val lightMin: Double?,
    val remMin: Double?,
    val wakeMin: Double?,
    val smoothedStages: List<Int>,
    val hrSeries: List<Double>,
    val hrvSeries: List<Double>,
    val lowestHrBpm: Double?,
    val lowestHrClockLabel: String?,
    val meanHrvMs: Double?,
    val nightRow: NightRow?,
)

data class ActivitySummaryModel(
    val day: String?,
    val steps: Double?,
    val activeKcal: Double?,
    val totalKcal: Double?,
    val distanceM: Double?,
    val moderatePlusMin: Int,
    val activeBucketsPct: Double?,
    val activeDaysLast7: Int,
    val workouts: List<WorkoutSession>,
    val wakingTimeline: WakingActivityTimeline?,
)

data class RingDarkSnapshot(
    val selectedDay: String?,
    val availableDays: List<String>,
    val readiness: PillarScoreModel,
    val sleep: PillarScoreModel,
    val activity: PillarScoreModel,
    val dailyFocus: DailyFocusHero,
    val daytimeTimeline: DaytimeTimelineModel,
    val sleepArchitecture: SleepArchitectureModel,
    val activitySummary: ActivitySummaryModel,
    val vitals: List<VitalBaselineItem>,
    val outlierCount: Int,
    val symptomTrafficLight: String?,
    val symptomSummary: String,
    val batteryPct: Int?,
    val syncedHm: String?,
    val hasAnyData: Boolean,
)

// Ring Dark visual design system tokens matching Section 4 verbatim.

object RingDarkTokens {
    // Surface and border hierarchy
    val paper: Color = Color(0xFF080B12)
    val surface: Color = Color(0xFF111622)
    val surfaceElevated: Color = Color(0xFF161D2C)
    val navGlass: Color = Color(0xFF0B101B)
    val heroTop: Color = Color(0xFF0F182D)
    val heroBottom: Color = Color(0xFF080B12)
    val rule: Color = Color(0xFF222C40)
    val borderGlowTop: Color = Color(0xFF2E3D5C)
    val borderGlowBottom: Color = Color(0xFF192235)
    val trackDark: Color = Color(0xFF1A2336)
    val arcTrack: Color = Color(0xFF1C2538)

    // Typography and legibility hierarchy
    val ink: Color = Color(0xFFF3F6FC)
    val ink2: Color = Color(0xFFBAC4D8)
    val muted: Color = Color(0xFF7E8BA3)
    val link: Color = Color(0xFF7DB2FF)

    // Semantic and physiological accents
    val chart: Color = Color(0xFF60A5FA)
    val good: Color = Color(0xFF34D399)
    val accentReadiness: Color = Color(0xFF34D399)
    val accentSleep: Color = Color(0xFF6FA8FF)
    val bad: Color = Color(0xFFF59E0B)
    val accentActivity: Color = Color(0xFFFB923C)
    val alert: Color = Color(0xFFF43F5E)
    val accentStress: Color = Color(0xFFF472B6)
    val accentRestorative: Color = Color(0xFFA78BFA)
    val accentAction: Color = Color(0xFF4B8BFF)

    // Sleep stage hues
    val deep: Color = Color(0xFF4F7DF3)
    val light: Color = Color(0xFF82B8FF)
    val rem: Color = Color(0xFF2DD4BF)
    val wake: Color = Color(0xFFFBBF24)

    // Geometry tokens
    val cardRadius: Dp = 16.dp
    val heroRadius: Dp = 20.dp
    val pillRadius: Dp = 12.dp
    val cardPadding: Dp = 16.dp

    val tabularStyle: TextStyle = TextStyle(fontFeatureSettings = "tnum")

    fun tierColor(tier: ScoreTier): Color = when (tier) {
        ScoreTier.OPTIMAL -> good
        ScoreTier.GOOD -> accentSleep
        ScoreTier.FAIR -> bad
        ScoreTier.PAY_ATTENTION -> alert
        ScoreTier.CALIBRATING -> muted
    }

    fun pillarColor(pillar: RingPillar): Color = when (pillar) {
        RingPillar.READINESS -> accentReadiness
        RingPillar.SLEEP -> accentSleep
        RingPillar.ACTIVITY -> accentActivity
    }

    fun zoneColor(zone: PhysioZone): Color = when (zone) {
        PhysioZone.SLEEP -> accentSleep
        PhysioZone.RESTORATIVE -> accentRestorative
        PhysioZone.ENGAGED -> chart
        PhysioZone.ELEVATED -> accentStress
        PhysioZone.ACTIVITY -> accentActivity
    }

    fun stageColor(code: Int): Color = when (code) {
        1 -> deep
        2 -> light
        3 -> rem
        else -> wake
    }

    fun focusToneColor(tone: FocusTone): Color = when (tone) {
        FocusTone.CALM -> accentSleep
        FocusTone.POSITIVE -> good
        FocusTone.CAUTION -> bad
        FocusTone.ALERT -> alert
        FocusTone.SETUP -> accentAction
    }

    fun domainColor(domain: DataDomain): Color = when (domain) {
        DataDomain.HEART -> alert
        DataDomain.SLEEP -> accentSleep
        DataDomain.ACTIVITY -> accentActivity
        DataDomain.RECOVERY -> accentReadiness
        DataDomain.BODY -> rem
        DataDomain.RHYTHM -> accentRestorative
        DataDomain.LINKS -> chart
        DataDomain.RING -> wake
    }
}

/**
 * Elevated obsidian card modifier with 1dp top-lit vertical gradient sheen border.
 */
fun Modifier.ringDarkCard(
    padding: Dp = RingDarkTokens.cardPadding,
    radius: Dp = RingDarkTokens.cardRadius,
    fill: Color = RingDarkTokens.surface,
    glowTop: Color = RingDarkTokens.borderGlowTop,
    glowBottom: Color = RingDarkTokens.borderGlowBottom,
): Modifier {
    val shape = RoundedCornerShape(radius)
    val borderBrush = Brush.verticalGradient(colors = listOf(glowTop, glowBottom))
    return this
        .background(fill, shape)
        .border(BorderStroke(1.dp, borderBrush), shape)
        .padding(padding)
}

/**
 * Reusable top bar for Ring Dark screens: editorial serif display title, live Ring Sync/Battery
 * pill, and instant 1-tap toggle pill back to Classic Quiet Ink.
 */
@Composable
fun RingDarkTopHeader(
    title: String,
    subtitle: String? = null,
    batteryPct: Int? = null,
    syncBusy: Boolean = false,
    recentlySynced: Boolean = false,
    onOpenSync: () -> Unit,
    onToggleUiMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pulseAlpha = if (syncBusy) {
        val transition = rememberInfiniteTransition(label = "ringDarkSyncPulse")
        val alpha by transition.animateFloat(
            initialValue = 0.30f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 700),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "ringDarkSyncDotAlpha",
        )
        alpha
    } else {
        1.0f
    }

    val pillShape = RoundedCornerShape(RingDarkTokens.pillRadius)
    val pillBorder = Brush.verticalGradient(
        colors = listOf(RingDarkTokens.borderGlowTop, RingDarkTokens.borderGlowBottom),
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontFamily = Obs.serif,
                fontSize = 28.sp,
                fontWeight = FontWeight.Medium,
                color = RingDarkTokens.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))

            // Ring sync and battery badge
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(RingDarkTokens.surfaceElevated, pillShape)
                    .border(BorderStroke(1.dp, pillBorder), pillShape)
                    .clickable(onClick = onOpenSync)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val dotColor = when {
                    syncBusy -> RingDarkTokens.good.copy(alpha = pulseAlpha)
                    recentlySynced -> RingDarkTokens.good
                    batteryPct != null && batteryPct <= 20 -> RingDarkTokens.bad
                    batteryPct != null -> RingDarkTokens.good
                    else -> RingDarkTokens.muted
                }
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(dotColor, CircleShape)
                )
                val syncLabel = when {
                    syncBusy -> "Syncing"
                    batteryPct != null -> "$batteryPct%"
                    else -> "Ring"
                }
                Text(
                    text = syncLabel,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = RingDarkTokens.ink,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Spacer(Modifier.width(8.dp))

            // Instant 1-tap Classic mode toggle pill
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(RingDarkTokens.surfaceElevated, pillShape)
                    .border(BorderStroke(1.dp, pillBorder), pillShape)
                    .clickable(onClick = onToggleUiMode)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ClassicPaperGlyph(color = RingDarkTokens.ink2)
                Text(
                    text = "Classic",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = RingDarkTokens.ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = RingDarkTokens.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Minimalist hand-drawn paper sheet glyph for the Classic mode switch pill. */
@Composable
private fun ClassicPaperGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(13.dp)) {
        val w = size.width
        val h = size.height
        val strokePx = 1.2.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.16f, h * 0.10f),
            size = Size(w * 0.68f, h * 0.80f),
            cornerRadius = CornerRadius(1.8.dp.toPx(), 1.8.dp.toPx()),
            style = Stroke(width = strokePx),
        )
        drawLine(
            color = color.copy(alpha = 0.8f),
            start = Offset(w * 0.32f, h * 0.36f),
            end = Offset(w * 0.68f, h * 0.36f),
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color.copy(alpha = 0.65f),
            start = Offset(w * 0.32f, h * 0.60f),
            end = Offset(w * 0.60f, h * 0.60f),
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )
    }
}

/** Small tinted semantic status pill used across Ring Dark cards. */
@Composable
fun RingDarkStatusPill(
    text: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    Text(
        text = text.uppercase(),
        modifier = modifier
            .background(accent.copy(alpha = 0.16f), shape)
            .border(BorderStroke(0.8.dp, accent.copy(alpha = 0.36f)), shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = accent,
        maxLines = 1,
        softWrap = false,
    )
}

/** Section header bar with optional right-aligned interactive link. */
@Composable
fun RingDarkSectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title.uppercase(),
            fontFamily = Obs.mono,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.3.sp,
            color = RingDarkTokens.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = RingDarkTokens.link,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
