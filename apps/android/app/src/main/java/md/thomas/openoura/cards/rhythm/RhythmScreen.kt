package md.thomas.openoura.cards.rhythm

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.CircadianHrRangeChart
import md.thomas.openoura.aggregations.CircadianMetChart
import md.thomas.openoura.aggregations.CosinorClockChart
import md.thomas.openoura.aggregations.DayOfWeekBarsChart
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchB
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import java.time.ZoneId
import kotlin.math.roundToInt

private const val SECTION_CLOCKS = "Clocks"
private const val SECTION_CIRCADIAN = "Circadian"
private const val SECTION_STABILITY = "Stability"
private const val SECTION_CALENDAR = "Calendar"

private val RHYTHM_SECTIONS = listOf(
    SECTION_CLOCKS,
    SECTION_CIRCADIAN,
    SECTION_STABILITY,
    SECTION_CALENDAR,
)

private fun fmtClean(value: Double?, decimals: Int = 2): String =
    fmt(value, decimals).replace('\u2014'.toString(), "n/a")

/** Builds all 16 Rhythm domain card entries lazily (each card computes only when composed). */
fun buildRhythmCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // ── Section 1: Clocks ────────────────────────────────────────────────────────────────
    DomainCardEntry(key = "hr_clock", section = SECTION_CLOCKS) {
        val hrClock = remember(ctx.hourlyHrRaw) { computeHrClockSummary(ctx.hourlyHrRaw) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:hr_clock", ctx) }
        DomainCard(
            title = "24 Hour Heart Rate",
            question = "When does your heart rate climb by day and settle down overnight?",
            state = hrClock.state,
            source = "Core.hourlyHr (optical pulse bins grouped by local clock hour 00 to 23).",
            method = "Groups recorded hourly heart rate readings by clock hour, plotting median bpm alongside your observed low to high range without filling missing charging hours.",
            citation = "Bowman 2021 · Ostchega 2011",
            headline = hrClock.peakHour?.let { "Peak ${formatWholeHour(it)}" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianHrRangeChart(buckets = hrClock.showcase.circadianHours)
                StatRow(
                    listOf(
                        "peak hour" to formatWholeHour(hrClock.peakHour),
                        "lowest hour" to formatWholeHour(hrClock.lowestHour),
                        "daily swing" to (hrClock.diurnalSwingBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
                        "coverage" to "${hrClock.populatedHours}/24h",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "activity_clock", section = SECTION_CLOCKS) {
        val activityClock = remember(ctx.summary) { computeActivityClockSummary(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:activity_clock", ctx) }
        DomainCard(
            title = "24 Hour Activity Clock",
            question = "Which hours of the clock carry your highest and quietest movement?",
            state = activityClock.state,
            source = "summary.activity_profile (96 fifteen minute movement buckets per calendar day).",
            method = "Averages each recorded day into 24 hourly movement values, then plots the multi day median and middle 50% band (25th to 75th percentile) for every clock hour.",
            citation = "Feng 2023 · Ainsworth 2011",
            headline = activityClock.peakHour?.let { "Peak ${formatWholeHour(it)}" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianMetChart(buckets = activityClock.showcase.circadianHours)
                StatRow(
                    listOf(
                        "peak hour" to formatWholeHour(activityClock.peakHour),
                        "quietest" to formatWholeHour(activityClock.quietestHour),
                        "peak met" to fmtClean(activityClock.peakMedianMet, 1),
                        "days" to "${activityClock.profileDays}",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "temp_clock", section = SECTION_CLOCKS) {
        val zone = remember { ZoneId.systemDefault() }
        val tempClock = remember(ctx.telemetry.tempsC, zone) { computeCircadianTempProfile(ctx.telemetry.tempsC, zone) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:temp_clock", ctx) }
        DomainCard(
            title = "24 Hour Skin Temp",
            question = "When does your finger warm up before sleep and cool down during the day?",
            state = tempClock.state,
            source = "Raw ring finger thermistor readings (tags 70 temp_event and 105 temp_period, in °F).",
            method = "Groups valid finger skin readings (68.0 to 109.4°F) by local clock hour using equal weight daily medians, then compares evening and night hours (20:00 to 05:59) against daytime hours (09:00 to 17:59).",
            citation = "Kräuchi 2007 · Harding 2019",
            headline = tempClock.peakHour?.let { "Peak ${formatWholeHour(it)}" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianTempClockChart(profile = tempClock)
                StatRow(
                    listOf(
                        "warmest" to formatWholeHour(tempClock.peakHour),
                        "coolest" to formatWholeHour(tempClock.troughHour),
                        "night vs day" to formatSignedDeltaF(tempClock.eveningRiseF, 1),
                        "span" to (tempClock.diurnalRangeF?.let { "${fmtClean(it, 1)}°F" } ?: "n/a"),
                    )
                )
            }
        }
    },

    // ── Section 2: Circadian ─────────────────────────────────────────────────────────────
    DomainCardEntry(key = "activity_cosinor", section = SECTION_CIRCADIAN) {
        val activityCosinor = remember(ctx.summary) { computeActivityCosinorCard(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:activity_cosinor", ctx) }
        val fit = activityCosinor.fit
        DomainCard(
            title = "Activity Cosinor Fit",
            question = "What clock hour sits at the center of your daily activity wave, and how tall is the swing?",
            state = activityCosinor.state,
            source = "summary.activity_profile (complete 24 hour days averaged into 24 hourly values).",
            method = "Fits a smooth 24 hour cosine wave y(t) = MESOR + A * cos(2*pi*(t - peak)/24) to find your all day average (MESOR), wave swing height (amplitude), center peak time, and fit quality (R²).",
            citation = "Refinetti 2007 · Cornelissen 2014",
            headline = fit?.let { formatClockHm(it.acrophaseHour) },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CosinorClockChart(circadian = activityCosinor.circadian)
                StatRow(
                    listOf(
                        "peak time" to formatClockHm(fit?.acrophaseHour),
                        "low time" to formatClockHm(activityCosinor.bathyphaseHour),
                        "all day avg" to (fit?.let { "${fmtClean(it.mesor, 2)} MET" } ?: "n/a"),
                        "days" to "${activityCosinor.daysCount}",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "hr_cosinor", section = SECTION_CIRCADIAN) {
        val hrCosinor = remember(ctx.hourlyHrRaw, ctx.summary) { computeHrCosinor(ctx.hourlyHrRaw, ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:hr_cosinor", ctx) }
        val fit = hrCosinor.fit
        DomainCard(
            title = "Heart Rate Cosinor",
            question = "When does your 24 hour heart rate wave peak by day and hit bottom overnight?",
            state = hrCosinor.state,
            source = "Core.hourlyHr (24h median hourly pulse bins) paired with summary.activity_profile peak hour.",
            method = "Fits a smooth 24 hour wave across your observed hourly heart rate medians (needs at least 18 hours spanning all four 6 hour blocks) to find your daytime peak, overnight low, all day average, and lag behind your movement peak.",
            citation = "Refinetti 2007 · Bowman 2021",
            headline = hrCosinor.nadirHour?.let { "Low ${formatClockHm(it)}" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HrCosinorChart(summary = hrCosinor)
                StatRow(
                    listOf(
                        "peak" to formatClockHm(hrCosinor.acrophaseHour),
                        "low" to formatClockHm(hrCosinor.nadirHour),
                        "avg bpm" to (fit?.let { "${it.mesor.roundToInt()} bpm" } ?: "n/a"),
                        "vs activity" to formatSignedMinutes(hrCosinor.cardiacVsActivityLagMin),
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "biphasic_rhythm", section = SECTION_CIRCADIAN) {
        val biphasic = remember(ctx.summary) { computeBiphasicHarmonic(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:biphasic_rhythm", ctx) }
        DomainCard(
            title = "Biphasic 12h Rhythm",
            question = "Does your daily movement rise in one smooth arch or split around an afternoon dip?",
            state = biphasic.state,
            source = "summary.activity_profile (complete 24 hour days averaged into 24 hourly values).",
            method = "Adds a 12 hour wave onto the 24 hour wave to check whether your active day splits into morning and late afternoon bursts separated by a midday dip between 11:00 and 17:00, reporting the 12h to 24h wave ratio and combined fit R².",
            citation = "Cornelissen 2014 · Monk 2005",
            headline = biphasic.middayDipHour?.let { "Dip ${formatClockHm(it)}" }
                ?: biphasic.patternLabel?.replaceFirstChar { it.uppercaseChar() },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BiphasicHarmonicChart(summary = biphasic)
                StatRow(
                    listOf(
                        "pattern" to (biphasic.patternLabel ?: "n/a"),
                        "midday dip" to formatClockHm(biphasic.middayDipHour),
                        "12h / 24h" to fmtClean(biphasic.harmonicRatio, 2),
                        "fit r²" to fmtClean(biphasic.r2Combined, 2),
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "phase_alignment", section = SECTION_CIRCADIAN) {
        val phaseMap = remember(ctx.summary, ctx.hourlyHrRaw) { computePhaseAlignment(ctx.summary, ctx.hourlyHrRaw) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:phase_alignment", ctx) }
        DomainCard(
            title = "Circadian Phase Map",
            question = "Do your sleep midpoint, quietest rest hours, heart rate low, and daytime peak line up?",
            state = phaseMap.state,
            source = "summary.nights (primary sleep timing), summary.activity_profile (wave peak and L5 rest), and Core.hourlyHr low.",
            method = "Measures the clock spacing around a 24 hour dial from your median sleep midpoint to your daytime movement peak (9.5 to 14.0 hours on an aligned schedule), plus how closely your quietest 5 hours (L5) and pulse low match your sleep center.",
            citation = "Roenneberg 2012 · Refinetti 2007",
            headline = phaseMap.sleepToActivityAngleH?.let { "${fmtClean(it, 1)}h gap" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianPhaseDialChart(phase = phaseMap)
                StatRow(
                    listOf(
                        "sleep mid" to formatClockHm(phaseMap.sleepMidpointHour),
                        "activity peak" to formatClockHm(phaseMap.activityAcrophaseHour),
                        "l5 vs sleep" to formatSignedMinutes(phaseMap.l5VsSleepOffsetMin),
                        "hr low" to formatClockHm(phaseMap.hrNadirHour),
                    )
                )
            }
        }
    },

    // ── Section 3: Stability ─────────────────────────────────────────────────────────────
    DomainCardEntry(key = "npcra_m10_l5", section = SECTION_STABILITY) {
        val npcra = remember(ctx.summary) { computeNpcraAmplitude(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:npcra_m10_l5", ctx) }
        DomainCard(
            title = "Active vs Rest Amplitude",
            question = "How clearly do your busiest 10 daytime hours stand apart from your quietest 5 night hours?",
            state = npcra.state,
            source = "summary.activity_profile (96 fifteen minute buckets per complete day).",
            method = "Averages complete days into 96 fifteen minute buckets, slides windows around the 24 hour clock to find your busiest 10 hour stretch (M10) and quietest 5 hour stretch (L5) even across midnight, and scores the contrast as Relative Amplitude RA = (M10 - L5) / (M10 + L5) from 0 to 1.",
            citation = "Van Someren 1999 · Witting 1990",
            headline = npcra.relativeAmplitude?.let { "RA ${fmtClean(it, 2)}" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NpcraM10L5Chart(npcra = npcra)
                StatRow(
                    listOf(
                        "m10 start" to formatClockHm(npcra.m10OnsetHour),
                        "l5 start" to formatClockHm(npcra.l5OnsetHour),
                        "m10 / l5" to "${fmtClean(npcra.m10MeanMet, 2)} / ${fmtClean(npcra.l5MeanMet, 2)}",
                        "contrast" to (npcra.amplitudeLabel ?: "n/a"),
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "is_iv_stability", section = SECTION_STABILITY) {
        val stability = remember(ctx.summary) { computeStabilityFragmentation(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:is_iv_stability", ctx) }
        DomainCard(
            title = "Stability & Fragmentation",
            question = "Does your hourly routine repeat steadily across days, or bounce around within each day?",
            state = stability.state,
            source = "summary.activity_profile (complete 24 hour days averaged into 24 hourly values).",
            method = "Computes Interdaily Stability (IS, 0 to 1: how closely today's hourly routine matches other days) and Intradaily Variability (IV, 0 to 2+: how choppy hour to hour switches are between stillness and movement). Higher IS and lower IV indicate a steadier daily rhythm.",
            citation = "Van Someren 1999",
            headline = stability.interdailyStability?.let { "IS ${fmtClean(it, 2)}" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                IsIvGaugeChart(summary = stability)
                StatRow(
                    listOf(
                        "is (0 to 1)" to fmtClean(stability.interdailyStability, 2),
                        "iv (0 to 2)" to fmtClean(stability.intradailyVariability, 2),
                        "peak switch" to (stability.highestSwitchBlock ?: "n/a"),
                        "days" to "${stability.daysCount}",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "peak_activity_drift", section = SECTION_STABILITY) {
        val peakDrift = remember(ctx.summary) { computeDailyPeakDrift(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:peak_activity_drift", ctx) }
        DomainCard(
            title = "Daily Peak Drift",
            question = "Does your daily movement peak stay locked near one clock hour or wander across days?",
            state = peakDrift.state,
            source = "summary.activity_profile (daily 24 hour wave peak hour across complete days).",
            method = "Finds each day's peak movement hour, then uses Batschelet circular clock math across midnight to measure your average peak hour, lock strength R (0 to 1), circular spread in hours, and median day to day jump.",
            citation = "Batschelet 1981 · Refinetti 2007",
            headline = peakDrift.circularSdHours?.let { "±${fmtClean(it, 1)}h SD" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DailyPeakDriftChart(drift = peakDrift)
                StatRow(
                    listOf(
                        "avg peak" to formatClockHm(peakDrift.circularMeanHour),
                        "lock r" to fmtClean(peakDrift.resultantR, 2),
                        "day jump" to formatUnsignedMinutes(peakDrift.medianDailyShiftMin),
                        "recent drift" to formatSignedMinutes(peakDrift.recentDriftMin),
                    )
                )
            }
        }
    },

    // ── Section 4: Calendar ──────────────────────────────────────────────────────────────
    DomainCardEntry(key = "chronotype_msfsc", section = SECTION_CALENDAR) {
        val chronotype = remember(ctx.summary) { computeChronotypeMctq(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:chronotype_msfsc", ctx) }
        val naturalWindow = if (chronotype.naturalSleepStartHour != null && chronotype.naturalSleepEndHour != null) {
            "${formatClockHm(chronotype.naturalSleepStartHour)} to ${formatClockHm(chronotype.naturalSleepEndHour)}"
        } else {
            "n/a"
        }
        DomainCard(
            title = "Chronotype Estimate",
            question = "Where does your weekend sleep midpoint place your body clock from early lark to night owl?",
            state = chronotype.state,
            source = "summary.nights (primary sleeps of 3+ hours split into Mon to Fri workdays and Sat to Sun free days).",
            method = "Estimates your sleep debt adjusted chronotype (MSFsc from the Munich ChronoType method): your median weekend sleep midpoint minus half of any extra weekend catch up sleep whenever weekend sleep runs longer than workday sleep.",
            citation = "Roenneberg 2012",
            headline = chronotype.category?.label,
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChronotypeSpectrumChart(chrono = chronotype)
                StatRow(
                    listOf(
                        "msfsc" to formatClockHm(chronotype.msfscHour),
                        "raw msf" to formatClockHm(chronotype.msfRawHour),
                        "debt adj" to formatUnsignedMinutes(chronotype.debtCorrectionMin),
                        "est. window" to naturalWindow,
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "social_jetlag", section = SECTION_CALENDAR) {
        val socialJetlag = remember(ctx.summary) { computeSocialJetlagSummary(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:social_jetlag", ctx) }
        DomainCard(
            title = "Social Jetlag",
            question = "How far does your sleep midpoint jump between workdays and weekends?",
            state = socialJetlag.state,
            source = "summary.nights (primary sleeps waking Mon to Fri vs Sat to Sun).",
            method = "Measures how far your sleep midpoint shifts between workdays and weekends |MSF - MSW| (Wittmann 2006), plus the signed direction and sleep debt adjusted social jetlag SJLsc (Jankowski 2017).",
            citation = "Wittmann 2006 · Jankowski 2017",
            headline = socialJetlag.socialJetlagMin?.let { formatUnsignedMinutes(it) },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SocialJetlagShiftChart(sjl = socialJetlag)
                StatRow(
                    listOf(
                        "workday mid" to formatClockHm(socialJetlag.weekdayMidpointHour),
                        "weekend mid" to formatClockHm(socialJetlag.weekendMidpointHour),
                        "signed" to formatSignedMinutes(socialJetlag.signedShiftMin),
                        "sjlsc" to formatUnsignedMinutes(socialJetlag.sleepCorrectedJetlagMin),
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "weekly_rhythm", section = SECTION_CALENDAR) {
        val weekly = remember(ctx.summary) { computeWeeklyRhythmSummary(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:weekly_rhythm", ctx) }
        var metric by remember(weekly.defaultMetric) { mutableStateOf(weekly.defaultMetric) }
        val peakBucket = weekly.showcase.buckets
            .filter { metric.valueOf(it)?.let { v -> v.isFinite() && v >= 0.0 } == true }
            .maxByOrNull { metric.valueOf(it)!! }
        val lowBucket = weekly.showcase.buckets
            .filter { metric.valueOf(it)?.let { v -> v.isFinite() && v >= 0.0 } == true }
            .minByOrNull { metric.valueOf(it)!! }

        DomainCard(
            title = "Weekly Rhythm",
            question = "Which days of the week average your highest and lowest steps, miles, sleep, and HRV?",
            state = weekly.state,
            source = "summary.activity_daily (verified steps and miles) and summary.nights (primary time in bed and HRV) grouped by weekday.",
            method = "Averages observed Monday through Sunday buckets without filling missing days with zero, and overlays a dashed weekly average line.",
            citation = "Windred 2024 · Tudor-Locke 2011",
            headline = peakBucket?.let { "${it.shortLabel} peak" },
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (kind in WeeklyMetricKind.entries) {
                        MetricMiniChip(
                            label = kind.label,
                            active = kind == metric,
                            onClick = { metric = kind },
                        )
                    }
                }
                DayOfWeekBarsChart(
                    buckets = weekly.showcase.buckets,
                    unit = metric.unit,
                    decimals = metric.decimals,
                    valueOf = { metric.valueOf(it) },
                )
                StatRow(
                    listOf(
                        "highest" to (peakBucket?.shortLabel ?: "n/a"),
                        "lowest" to (lowBucket?.shortLabel ?: "n/a"),
                        "days covered" to "${weekly.populatedDaysByMetric[metric] ?: 0}/7",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "weekday_vs_weekend", section = SECTION_CALENDAR) {
        val contrast = remember(ctx.summary) { computeWeekdayWeekendContrast(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:weekday_vs_weekend", ctx) }
        val leadRow = contrast.rows.firstOrNull()
        DomainCard(
            title = "Weekday vs Weekend",
            question = "How do your Monday to Friday workdays compare with weekends across sleep, steps, and HRV?",
            state = contrast.state,
            source = "summary.nights (sleep midpoint, time in bed, HRV) and summary.activity_daily (verified steps) split into Mon to Fri vs Sat to Sun.",
            method = "Compares recorded Monday through Friday averages (and circular sleep midpoints across midnight) against Saturday and Sunday averages for every metric observed in both groups.",
            citation = "Wittmann 2006 · Phillips 2017",
            headline = leadRow?.deltaDisplay,
            allTimeSeries = allTime,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                WeekdayWeekendContrastChart(contrast = contrast)
                StatRow(
                    listOf(
                        "weekdays" to "${contrast.weekdayDaysCount}d",
                        "weekends" to "${contrast.weekendDaysCount}d",
                        "metrics" to "${contrast.rows.size}/4",
                    )
                )
            }
        }
    },
) + buildExtraRhythmCards(ctx)

/**
 * Rhythm domain screen: 16 chronobiology, 24 hour clock, stability, and calendar cards
 * organized into four sections (`Clocks`, `Circadian`, `Stability`, `Calendar`).
 */
@Composable
fun RhythmScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx) { buildRhythmCardEntries(ctx) }
    DomainScreen(
        domain = DataDomain.RHYTHM,
        sections = RHYTHM_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
private fun MetricMiniChip(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(if (active) colors.ink else colors.paper)
            .border(BorderStroke(1.dp, if (active) colors.ink else colors.rule), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        color = if (active) colors.paper else colors.ink2,
    )
}
