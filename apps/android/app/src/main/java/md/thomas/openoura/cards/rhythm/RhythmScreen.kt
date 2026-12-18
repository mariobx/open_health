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

/** Builds all 14 Rhythm domain card entries lazily (each card computes only when composed). */
fun buildRhythmCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // ── Section 1: Clocks ────────────────────────────────────────────────────────────────
    DomainCardEntry(key = "hr_clock", section = SECTION_CLOCKS) {
        val hrClock = remember(ctx.hourlyHrRaw) { computeHrClockSummary(ctx.hourlyHrRaw) }
        DomainCard(
            title = "24 Hour Heart Rate",
            question = "How does your heart rate rise and fall across the 24 hour clock?",
            state = hrClock.state,
            source = "Core.hourlyHr (hourly heart rate bins grouped by clock hour 00 to 23).",
            method = "Groups your recorded hourly heart rate readings by clock hour, showing median bpm with observed min and max range without filling in missing hours.",
            headline = hrClock.peakHour?.let { "Peak ${formatWholeHour(it)}" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianHrRangeChart(buckets = hrClock.showcase.circadianHours)
                StatRow(
                    listOf(
                        "peak hour" to formatWholeHour(hrClock.peakHour),
                        "lowest hour" to formatWholeHour(hrClock.lowestHour),
                        "daily swing" to (hrClock.diurnalSwingBpm?.let { "${it.roundToInt()} bpm" } ?: "--"),
                        "coverage" to "${hrClock.populatedHours}/24h",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "activity_clock", section = SECTION_CLOCKS) {
        val activityClock = remember(ctx.summary) { computeActivityClockSummary(ctx.summary) }
        DomainCard(
            title = "24 Hour Activity Clock",
            question = "Which hours of the day are you usually most active?",
            state = activityClock.state,
            source = "summary.activityProfile (96 fifteen minute MET buckets per calendar day).",
            method = "Averages each day into 24 hourly MET values, then plots the median and middle 50% band (25th to 75th percentile) for each clock hour.",
            headline = activityClock.peakHour?.let { "Peak ${formatWholeHour(it)}" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianMetChart(buckets = activityClock.showcase.circadianHours)
                StatRow(
                    listOf(
                        "peak hour" to formatWholeHour(activityClock.peakHour),
                        "quietest" to formatWholeHour(activityClock.quietestHour),
                        "peak met" to fmt(activityClock.peakMedianMet, 1),
                        "days" to "${activityClock.profileDays}",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "temp_clock", section = SECTION_CLOCKS) {
        val zone = remember { ZoneId.systemDefault() }
        val tempClock = remember(ctx.telemetry.tempsC, zone) { computeCircadianTempProfile(ctx.telemetry.tempsC, zone) }
        DomainCard(
            title = "24 Hour Skin Temp",
            question = "When does your finger temperature warm up at night and dip by day?",
            state = tempClock.state,
            source = "Raw ring skin temperature (tags 70 temp_event and 105 temp_period, in °F).",
            method = "Groups valid finger temperature readings (68 to 109.4°F) by local clock hour using equal weight daily medians, then compares evening and night hours (20:00 to 05:59) with daytime hours (09:00 to 17:59) to capture warming before sleep.",
            citation = "Kräuchi 2007",
            headline = tempClock.peakHour?.let { "Peak ${formatWholeHour(it)}" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianTempClockChart(profile = tempClock)
                StatRow(
                    listOf(
                        "warmest" to formatWholeHour(tempClock.peakHour),
                        "coolest" to formatWholeHour(tempClock.troughHour),
                        "night vs day" to formatSignedDeltaF(tempClock.eveningRiseF, 1),
                        "span" to (tempClock.diurnalRangeF?.let { "${fmt(it, 1)}°F" } ?: "--"),
                    )
                )
            }
        }
    },

    // ── Section 2: Circadian ─────────────────────────────────────────────────────────────
    DomainCardEntry(key = "activity_cosinor", section = SECTION_CIRCADIAN) {
        val activityCosinor = remember(ctx.summary) { computeActivityCosinorCard(ctx.summary) }
        val fit = activityCosinor.fit
        DomainCard(
            title = "Activity Cosinor Fit",
            question = "When does your daily activity peak, and how strong is the daily swing?",
            state = activityCosinor.state,
            source = "summary.activityProfile (complete 24 hour days averaged into 24 hourly MET values).",
            method = "Fits a 24 hour cosine wave y(t) = MESOR + A * cos(2*pi*(t - acrophase)/24) to estimate your average daily level (MESOR), swing size (amplitude), peak hour (acrophase), and fit quality (R²).",
            citation = "Refinetti 2007",
            headline = fit?.let { formatClockHm(it.acrophaseHour) },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CosinorClockChart(circadian = activityCosinor.circadian)
                StatRow(
                    listOf(
                        "acrophase" to formatClockHm(fit?.acrophaseHour),
                        "trough" to formatClockHm(activityCosinor.bathyphaseHour),
                        "mesor" to (fit?.let { "${fmt(it.mesor, 2)} MET" } ?: "--"),
                        "days" to "${activityCosinor.daysCount}",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "hr_cosinor", section = SECTION_CIRCADIAN) {
        val hrCosinor = remember(ctx.hourlyHrRaw, ctx.summary) { computeHrCosinor(ctx.hourlyHrRaw, ctx.summary) }
        val fit = hrCosinor.fit
        DomainCard(
            title = "Heart Rate Cosinor",
            question = "When does your heart rate peak by day and hit its low overnight?",
            state = hrCosinor.state,
            source = "Core.hourlyHr (24h median hourly heart rate bins) paired with summary.activityProfile peak hour.",
            method = "Fits a 24 hour cosine wave across your observed hourly heart rate averages (needs at least 18 hours spanning all four 6 hour blocks) to find your daytime peak (acrophase), overnight low (nadir), swing size, and lag behind your activity peak.",
            citation = "Refinetti 2007 · Bowman 2021",
            headline = hrCosinor.nadirHour?.let { "Low ${formatClockHm(it)}" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HrCosinorChart(summary = hrCosinor)
                StatRow(
                    listOf(
                        "peak" to formatClockHm(hrCosinor.acrophaseHour),
                        "nadir" to formatClockHm(hrCosinor.nadirHour),
                        "mesor" to (fit?.let { "${it.mesor.roundToInt()} bpm" } ?: "--"),
                        "vs activity" to formatSignedMinutes(hrCosinor.cardiacVsActivityLagMin),
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "biphasic_rhythm", section = SECTION_CIRCADIAN) {
        val biphasic = remember(ctx.summary) { computeBiphasicHarmonic(ctx.summary) }
        DomainCard(
            title = "Biphasic 12h Rhythm",
            question = "Does your daytime movement have one broad peak or dip in the afternoon?",
            state = biphasic.state,
            source = "summary.activityProfile (complete 24 hour days averaged into 24 hourly MET values).",
            method = "Fits a 24 hour circadian wave plus a 12 hour harmonic (Fourier model) to test whether your day has one peak or splits around an afternoon dip between 11:00 and 17:00. Reports the 12h to 24h amplitude ratio and added variance explained (12h R²).",
            citation = "Cornelissen 2014 · Monk 2005",
            headline = biphasic.middayDipHour?.let { "Dip ${formatClockHm(it)}" }
                ?: biphasic.patternLabel?.replaceFirstChar { it.uppercaseChar() },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BiphasicHarmonicChart(summary = biphasic)
                StatRow(
                    listOf(
                        "pattern" to (biphasic.patternLabel ?: "--"),
                        "midday dip" to formatClockHm(biphasic.middayDipHour),
                        "12h / 24h" to fmt(biphasic.harmonicRatio, 2),
                        "fit r²" to fmt(biphasic.r2Combined, 2),
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "phase_alignment", section = SECTION_CIRCADIAN) {
        val phaseMap = remember(ctx.summary, ctx.hourlyHrRaw) { computePhaseAlignment(ctx.summary, ctx.hourlyHrRaw) }
        DomainCard(
            title = "Circadian Phase Map",
            question = "How well do your sleep midpoint, quietest rest, and daily peak line up?",
            state = phaseMap.state,
            source = "summary.nights (primary sleep start and end), summary.activityProfile (cosinor peak and L5 rest), and optional Core.hourlyHr low.",
            method = "Plots the gap around a 24 hour dial from your median sleep midpoint to your daytime activity peak (typically 9.5 to 14.0 hours on a steady schedule), plus the offset between your quietest 5 hours (L5) and sleep midpoint.",
            citation = "Roenneberg 2012 · Refinetti 2007",
            headline = phaseMap.sleepToActivityAngleH?.let { "${fmt(it, 1)}h angle" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CircadianPhaseDialChart(phase = phaseMap)
                StatRow(
                    listOf(
                        "sleep mid" to formatClockHm(phaseMap.sleepMidpointHour),
                        "activity peak" to formatClockHm(phaseMap.activityAcrophaseHour),
                        "l5 vs sleep" to formatSignedMinutes(phaseMap.l5VsSleepOffsetMin),
                        "hr nadir" to formatClockHm(phaseMap.hrNadirHour),
                    )
                )
            }
        }
    },

    // ── Section 3: Stability ─────────────────────────────────────────────────────────────
    DomainCardEntry(key = "npcra_m10_l5", section = SECTION_STABILITY) {
        val npcra = remember(ctx.summary) { computeNpcraAmplitude(ctx.summary) }
        DomainCard(
            title = "Active vs Rest Amplitude",
            question = "How sharply do your most active 10 hours stand out from your quietest 5 hours?",
            state = npcra.state,
            source = "summary.activityProfile (96 fifteen minute MET bins per complete day).",
            method = "Averages your days into a 24 hour profile (96 bins), finds your busiest 10 hour stretch (M10) and quietest 5 hour stretch (L5) even across midnight, and scores the contrast as Relative Amplitude RA = (M10 - L5) / (M10 + L5) on a 0 to 1 scale.",
            citation = "Van Someren 1999 · Witting 1990",
            headline = npcra.relativeAmplitude?.let { "RA ${fmt(it, 2)}" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NpcraM10L5Chart(npcra = npcra)
                StatRow(
                    listOf(
                        "m10 onset" to formatClockHm(npcra.m10OnsetHour),
                        "l5 onset" to formatClockHm(npcra.l5OnsetHour),
                        "m10 / l5" to "${fmt(npcra.m10MeanMet, 2)} / ${fmt(npcra.l5MeanMet, 2)}",
                        "contrast" to (npcra.amplitudeLabel ?: "--"),
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "is_iv_stability", section = SECTION_STABILITY) {
        val stability = remember(ctx.summary) { computeStabilityFragmentation(ctx.summary) }
        DomainCard(
            title = "Stability & Fragmentation",
            question = "How steady is your schedule across days, and how smooth is each day?",
            state = stability.state,
            source = "summary.activityProfile (complete 24 hour days averaged into 24 hourly MET values).",
            method = "Computes Interdaily Stability (IS, 0 to 1: how closely your daily pattern repeats from day to day) and Intradaily Variability (IV, 0 to 2+: how choppy hour to hour switches are between rest and activity). Higher IS and lower IV point to a steadier rhythm.",
            citation = "Van Someren 1999",
            headline = stability.interdailyStability?.let { "IS ${fmt(it, 2)}" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                IsIvGaugeChart(summary = stability)
                StatRow(
                    listOf(
                        "is (0 to 1)" to fmt(stability.interdailyStability, 2),
                        "iv (0 to 2)" to fmt(stability.intradailyVariability, 2),
                        "peak switch" to (stability.highestSwitchBlock ?: "--"),
                        "days" to "${stability.daysCount}",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "peak_activity_drift", section = SECTION_STABILITY) {
        val peakDrift = remember(ctx.summary) { computeDailyPeakDrift(ctx.summary) }
        DomainCard(
            title = "Daily Peak Drift",
            question = "Does your daily movement peak stay near one hour or drift across days?",
            state = peakDrift.state,
            source = "summary.activityProfile (daily 24 hour cosinor peak hour across complete days).",
            method = "Finds the peak activity hour for each day, then uses Batschelet circular statistics to compute your average peak time, lock strength R (0 to 1), circular spread sqrt(-2 * ln(R)) in hours, and median day to day shift.",
            citation = "Batschelet 1981 · Refinetti 2007",
            headline = peakDrift.circularSdHours?.let { "±${fmt(it, 1)}h SD" },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DailyPeakDriftChart(drift = peakDrift)
                StatRow(
                    listOf(
                        "mean peak" to formatClockHm(peakDrift.circularMeanHour),
                        "vector r" to fmt(peakDrift.resultantR, 2),
                        "day shift" to formatUnsignedMinutes(peakDrift.medianDailyShiftMin),
                        "recent drift" to formatSignedMinutes(peakDrift.recentDriftMin),
                    )
                )
            }
        }
    },

    // ── Section 4: Calendar ──────────────────────────────────────────────────────────────
    DomainCardEntry(key = "chronotype_msfsc", section = SECTION_CALENDAR) {
        val chronotype = remember(ctx.summary) { computeChronotypeMctq(ctx.summary) }
        val naturalWindow = if (chronotype.naturalSleepStartHour != null && chronotype.naturalSleepEndHour != null) {
            "${formatClockHm(chronotype.naturalSleepStartHour)}-${formatClockHm(chronotype.naturalSleepEndHour)}"
        } else {
            "--"
        }
        DomainCard(
            title = "Chronotype Estimate",
            question = "Where does your natural sleep clock sit from early lark to late owl?",
            state = chronotype.state,
            source = "summary.nights (primary overnight sleeps of 3+ hours split into Mon to Fri workdays and Sat to Sun free days).",
            method = "Estimates your sleep debt corrected chronotype (MSFsc from the Munich ChronoType Questionnaire): your median weekend sleep midpoint minus half of your weekend catch up sleep (SDf - SDweek)/2 whenever weekend sleep runs longer than workday sleep.",
            citation = "Roenneberg 2012",
            headline = chronotype.category?.label,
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
        DomainCard(
            title = "Social Jetlag",
            question = "How much does your sleep midpoint shift between workdays and weekends?",
            state = socialJetlag.state,
            source = "summary.nights (primary sleeps waking Mon to Fri vs Sat to Sun).",
            method = "Measures how much your sleep midpoint shifts between workdays and weekends |MSF - MSW| (Wittmann 2006), plus the direction and sleep debt corrected social jetlag SJLsc (Jankowski 2017).",
            citation = "Wittmann 2006 · Jankowski 2017",
            headline = socialJetlag.socialJetlagMin?.let { formatUnsignedMinutes(it) },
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
        var metric by remember(weekly.defaultMetric) { mutableStateOf(weekly.defaultMetric) }
        val peakBucket = weekly.showcase.buckets
            .filter { metric.valueOf(it)?.let { v -> v.isFinite() && v >= 0.0 } == true }
            .maxByOrNull { metric.valueOf(it)!! }
        val lowBucket = weekly.showcase.buckets
            .filter { metric.valueOf(it)?.let { v -> v.isFinite() && v >= 0.0 } == true }
            .minByOrNull { metric.valueOf(it)!! }

        DomainCard(
            title = "Weekly Rhythm",
            question = "How do your steps, miles, sleep, and HRV vary from Monday to Sunday?",
            state = weekly.state,
            source = "summary.activityDaily (steps and miles) and summary.nights (primary time in bed and HRV) grouped by weekday.",
            method = "Averages each recorded Monday through Sunday bucket without filling missing days with zero, and plots a dashed weekly average line.",
            headline = peakBucket?.let { "${it.shortLabel} peak" },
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
                        "highest" to (peakBucket?.shortLabel ?: "--"),
                        "lowest" to (lowBucket?.shortLabel ?: "--"),
                        "days covered" to "${weekly.populatedDaysByMetric[metric] ?: 0}/7",
                    )
                )
            }
        }
    },

    DomainCardEntry(key = "weekday_vs_weekend", section = SECTION_CALENDAR) {
        val contrast = remember(ctx.summary) { computeWeekdayWeekendContrast(ctx.summary) }
        val leadRow = contrast.rows.firstOrNull()
        DomainCard(
            title = "Weekday vs Weekend",
            question = "How do your workdays compare with your weekends across sleep, steps, and HRV?",
            state = contrast.state,
            source = "summary.nights (sleep midpoint, time in bed, HRV) and summary.activityDaily (steps) split into Mon to Fri vs Sat to Sun.",
            method = "Compares recorded Monday through Friday averages (and median sleep midpoint wrapped across midnight) against Saturday and Sunday values for each metric present in both groups.",
            headline = leadRow?.deltaDisplay,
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
