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
import md.thomas.openoura.cards.core.CardState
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

/**
 * Rhythm domain screen: 14 chronobiology, 24-hour clock, stability, and calendar cards
 * organized into four sections (`Clocks`, `Circadian`, `Stability`, `Calendar`).
 */
@Composable
fun RhythmScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val zone = remember { ZoneId.systemDefault() }

    val hrClock = remember(ctx.hourlyHrRaw) { computeHrClockSummary(ctx.hourlyHrRaw) }
    val activityClock = remember(ctx.summary) { computeActivityClockSummary(ctx.summary) }
    val tempClock = remember(ctx.telemetry.tempsC, zone) { computeCircadianTempProfile(ctx.telemetry.tempsC, zone) }

    val activityCosinor = remember(ctx.summary) { computeActivityCosinorCard(ctx.summary) }
    val hrCosinor = remember(ctx.hourlyHrRaw, ctx.summary) { computeHrCosinor(ctx.hourlyHrRaw, ctx.summary) }
    val biphasic = remember(ctx.summary) { computeBiphasicHarmonic(ctx.summary) }
    val phaseMap = remember(ctx.summary, ctx.hourlyHrRaw) { computePhaseAlignment(ctx.summary, ctx.hourlyHrRaw) }

    val npcra = remember(ctx.summary) { computeNpcraAmplitude(ctx.summary) }
    val stability = remember(ctx.summary) { computeStabilityFragmentation(ctx.summary) }
    val peakDrift = remember(ctx.summary) { computeDailyPeakDrift(ctx.summary) }

    val chronotype = remember(ctx.summary) { computeChronotypeMctq(ctx.summary) }
    val socialJetlag = remember(ctx.summary) { computeSocialJetlagSummary(ctx.summary) }
    val weekly = remember(ctx.summary) { computeWeeklyRhythmSummary(ctx.summary) }
    val contrast = remember(ctx.summary) { computeWeekdayWeekendContrast(ctx.summary) }

    val cards = listOf(
        // ── Section 1: Clocks ────────────────────────────────────────────────────────────────
        DomainCardEntry(key = "hr_clock", section = SECTION_CLOCKS) {
            DomainCard(
                title = "24-Hour Heart Rate",
                question = "How does your heart rate rise and fall across the 24-hour clock?",
                state = hrClock.state,
                source = "Core.hourlyHr (hourlyHrRaw bins aggregated by clock hour 00 to 23).",
                method = "Groups observed hourly heart rate bins by clock hour, plotting median beats per minute alongside observed min and max range whiskers without filling missing hours.",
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
            DomainCard(
                title = "24-Hour Activity Clock",
                question = "At which hours of the day are you typically most active?",
                state = activityClock.state,
                source = "summary.activityProfile (96 fifteen-minute MET buckets per calendar day).",
                method = "Averages each day into 24 hourly MET values, then computes the cross-day median and 25th to 75th percentile band for every clock hour.",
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
            DomainCard(
                title = "24-Hour Skin Temp",
                question = "When does your finger temperature rise at night and dip by day?",
                state = tempClock.state,
                source = "ctx.telemetry.tempsC (ring tags 70 temp_event and 105 temp_period, converted from °C to °F).",
                method = "Groups valid finger skin temperature readings (68 to 109.4°F) by local clock hour using equal-weight daily-hour medians, then compares evening and night hours (20:00 to 05:59) against daytime hours (09:00 to 17:59) to capture peripheral vasodilation before sleep.",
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
            val fit = activityCosinor.fit
            DomainCard(
                title = "Activity Cosinor Fit",
                question = "When does your fitted 24-hour movement wave peak and how strong is it?",
                state = activityCosinor.state,
                source = "summary.activityProfile (complete 24-hour calendar days aggregated to 24 hourly MET means).",
                method = "Fits a single-component 24-hour least-squares cosine wave y(t) = MESOR + A * cos(2*pi*(t - acrophase)/24) to estimate midline level (MESOR), wave amplitude, peak timing (acrophase), and variance explained (R²).",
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
            val fit = hrCosinor.fit
            DomainCard(
                title = "Heart Rate Cosinor",
                question = "When do your circadian heart rate peak and overnight trough occur?",
                state = hrCosinor.state,
                source = "Core.hourlyHr (24h median hourly heart rate bins) compared with summary.activityProfile acrophase.",
                method = "Fits a 24-hour cosine wave by ordinary least squares across observed clock hours (using exact orthogonal cosinor when all 24 hours exist and 3x3 normal equations when 18 to 23 hours span all four 6-hour blocks) to find cardiac acrophase, overnight nadir, amplitude, and phase lag relative to activity peak.",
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
            DomainCard(
                title = "Biphasic 12h Rhythm",
                question = "Does your daytime movement follow one peak or split around a midday dip?",
                state = biphasic.state,
                source = "summary.activityProfile (complete 24-hour calendar days averaged to 24 hourly MET means).",
                method = "Fits a two-component orthogonal Fourier model combining a 24-hour circadian wave and a 12-hour ultradian harmonic. Compares the 12h-to-24h amplitude ratio, added variance explained (12h R²), and searches the fitted daytime curve for a local afternoon dip between 11:00 and 17:00.",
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
            DomainCard(
                title = "Circadian Phase Map",
                question = "How are your sleep midpoint, rest trough, and daytime activity peak aligned?",
                state = phaseMap.state,
                source = "summary.nights (primary sleep start and end times), summary.activityProfile (cosinor peak and L5 rest), and optional Core.hourlyHr nadir.",
                method = "Computes the forward phase angle on a 24-hour dial from median overnight sleep midpoint to daytime activity acrophase (typically 9.5 to 14.0 hours in entrained adults), plus the signed offset between nocturnal L5 stillness center and sleep midpoint.",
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
            DomainCard(
                title = "Active vs Rest Amplitude",
                question = "How sharply do your most active 10 hours stand out from your quietest 5 hours?",
                state = npcra.state,
                source = "summary.activityProfile (96 fifteen-minute MET bins per complete day).",
                method = "Averages days into a 96-bin 24-hour template, finds the highest contiguous 10-hour window (M10) and lowest contiguous 5-hour window (L5) wrapping across midnight, and computes Relative Amplitude RA = (M10 - L5) / (M10 + L5) on a 0 to 1 scale.",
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
            DomainCard(
                title = "Stability & Fragmentation",
                question = "How steady is your rhythm across days and how smooth is it within days?",
                state = stability.state,
                source = "summary.activityProfile (complete 24-hour days aggregated to 24 hourly MET means).",
                method = "Computes nonparametric Interdaily Stability (IS, 0 to 1: ratio of hourly-mean variance to total variance, measuring day-to-day lock to the 24-hour cycle) and Intradaily Variability (IV, 0 to 2+: ratio of mean squared hour-to-hour transitions to total variance, measuring rest-activity fragmentation).",
                citation = "Van Someren 1999",
                headline = stability.interdailyStability?.let { "IS ${fmt(it, 2)}" },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IsIvGaugeChart(summary = stability)
                    StatRow(
                        listOf(
                            "is (0-1)" to fmt(stability.interdailyStability, 2),
                            "iv (0-2)" to fmt(stability.intradailyVariability, 2),
                            "peak switch" to (stability.highestSwitchBlock ?: "--"),
                            "days" to "${stability.daysCount}",
                        )
                    )
                }
            }
        },

        DomainCardEntry(key = "peak_activity_drift", section = SECTION_STABILITY) {
            DomainCard(
                title = "Daily Peak Drift",
                question = "Does your daily movement peak stay locked to one hour or drift across days?",
                state = peakDrift.state,
                source = "summary.activityProfile (per-day 24-hour cosinor acrophase across complete days).",
                method = "Fits a 24-hour cosinor peak hour to each day separately, then applies circular statistics to compute circular mean peak time, resultant vector length R (0 to 1), Batschelet circular standard deviation sqrt(-2 * ln(R)) in hours, and median day-to-day shift.",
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
                method = "Computes the Munich ChronoType Questionnaire wearable estimate MSFsc: median free-day sleep midpoint minus half of weekend catch-up sleep (SDf - SDweek)/2 whenever weekend sleep exceeds workday sleep.",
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
            DomainCard(
                title = "Social Jetlag",
                question = "How much does your sleep midpoint shift between workdays and weekends?",
                state = socialJetlag.state,
                source = "summary.nights (primary sleeps waking Mon to Fri vs Sat to Sun via computeSleepChronobiology).",
                method = "Measures absolute weekend-to-workday midpoint shift |MSF - MSW| (Wittmann 2006) along with signed shift direction and sleep-debt-corrected social jetlag SJLsc based on sleep onset or offset shift (Jankowski 2017).",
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
                source = "summary.activityDaily (steps and distance in miles) and summary.nights (primary time in bed and HRV) grouped by calendar weekday.",
                method = "Averages each observed Monday through Sunday bucket independently without imputing missing days as zero, plotting a dashed cross-week reference mean.",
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
            val leadRow = contrast.rows.firstOrNull()
            DomainCard(
                title = "Weekday vs Weekend",
                question = "How do your workdays compare against your weekends across sleep, steps, and HRV?",
                state = contrast.state,
                source = "summary.nights (primary sleep midpoint, time in bed, HRV) and summary.activityDaily (steps) split into Mon to Fri vs Sat to Sun.",
                method = "Compares observed Monday through Friday averages (and noon-shifted median sleep midpoint) directly against Saturday and Sunday values for each metric with observations in both groups.",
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
    )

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
