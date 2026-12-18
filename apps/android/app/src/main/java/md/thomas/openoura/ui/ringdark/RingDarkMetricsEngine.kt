package md.thomas.openoura.ui.ringdark

import md.thomas.openoura.aggregations.HourlyHrBin
import md.thomas.openoura.aggregations.HourlyHrPayload
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.body.computeLiveSkinTemp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.cards.heart.TimedHrSample
import md.thomas.openoura.cards.heart.extractQualityHrSamples
import md.thomas.openoura.cards.recovery.DayTypeRecommendation
import md.thomas.openoura.cards.recovery.OPEN_READINESS_MIN_NIGHTS
import md.thomas.openoura.cards.recovery.OpenReadinessSummary
import md.thomas.openoura.cards.recovery.computeOpenReadiness
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.DatedVital
import md.thomas.openoura.data.IllnessResult
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Sleep
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.data.WakingActivityTimeline
import md.thomas.openoura.data.wakingActivityTimeline
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure JVM analytics engine for Ring Dark screens.
 *
 * Contains zero Android or Compose imports so every metric, contributor score, physiological
 * timeline, and baseline corridor runs deterministically under plain JVM unit tests.
 */
fun buildRingDarkSnapshot(
    ctx: CardContext,
    selectedDay: String? = null,
    nowHour: Int = 12,
    zone: ZoneId = ZoneId.systemDefault(),
): RingDarkSnapshot {
    val summary = ctx.summary
    val hourly = decodeHourlyHr(ctx.hourlyHrRaw)
    val hrSamples = extractQualityHrSamples(ctx.events, ctx.ringClock, ctx.telemetry, hourly)
    val liveTemp = computeLiveSkinTemp(ctx.telemetry.tempsC, ctx.nowUnix, zone)

    val availableDays = collectAvailableDays(summary, hourly, hrSamples, zone)
    val resolvedDay = when {
        selectedDay != null && selectedDay in availableDays -> selectedDay
        else -> availableDays.firstOrNull()
    }

    val isLatestDay = resolvedDay == null || resolvedDay == availableDays.firstOrNull()
    val causalSummary = if (resolvedDay != null && !isLatestDay) {
        sliceSummaryUpToDay(summary, resolvedDay)
    } else {
        summary
    }

    val nowZdt = safeInstantOfEpochSecond(ctx.nowUnix).atZone(zone)
    val todayYmd = nowZdt.toLocalDate().toString()
    val safeNowHour = nowHour.coerceIn(0, 23)
    val effectiveNowTime = LocalTime.of(safeNowHour, nowZdt.minute)

    val night = resolvedDay?.let { causalSummary.nightForDay(it) }
    val sleepArch = buildSleepArchitecture(resolvedDay, night)
    val daytimeTimeline = buildDaytimeTimeline(
        ctx = ctx,
        summary = causalSummary,
        hourly = hourly,
        hrSamples = hrSamples,
        day = resolvedDay,
        night = night,
        zone = zone,
    )
    val activitySummary = buildActivitySummary(
        summary = causalSummary,
        day = resolvedDay,
        todayYmd = todayYmd,
        nowTime = effectiveNowTime,
    )
    val vitals = buildVitalBaselines(
        summary = causalSummary,
        day = resolvedDay,
        liveBpm = daytimeTimeline.latestBpm,
        liveTempF = liveTemp.latestF,
    )
    val outlierCount = vitals.count { it.isOutlier }

    val openReadiness = computeOpenReadiness(causalSummary)
    val readiness = buildReadinessPillar(
        summary = causalSummary,
        openReadiness = openReadiness,
        night = night,
        day = resolvedDay,
        sleepArch = sleepArch,
        liveBpm = daytimeTimeline.latestBpm,
        liveTempF = liveTemp.latestF,
    )
    val sleepPillar = buildSleepPillar(
        summary = causalSummary,
        day = resolvedDay,
        sleepArch = sleepArch,
    )
    val activityPillar = buildActivityPillar(
        summary = causalSummary,
        day = resolvedDay,
        activitySummary = activitySummary,
    )

    val hasAnyData = summary.nights.isNotEmpty() ||
        summary.activityProfile.isNotEmpty() ||
        summary.activityDaily.isNotEmpty() ||
        ctx.livePulse.totalEvents > 0L ||
        daytimeTimeline.latestBpm != null ||
        daytimeTimeline.points.isNotEmpty() ||
        liveTemp.latestF != null

    val activeSymptoms = causalSummary.activeSymptoms?.takeIf { it.available }
    val symptomTrafficLight = activeSymptoms?.trafficLight
    val symptomSummary = formatSymptomSummary(activeSymptoms)

    val dailyFocus = buildDailyFocusHero(
        hasAnyData = hasAnyData,
        nowHour = safeNowHour,
        activeSymptoms = activeSymptoms,
        readiness = readiness,
        sleepArch = sleepArch,
        timeline = daytimeTimeline,
        activitySummary = activitySummary,
        vitals = vitals,
    )

    val batteryPct = summary.device?.batteryPct?.takeIf { it in 0..100 }
        ?: ctx.telemetry.batterySamples.lastOrNull()?.pct?.takeIf { it in 0..100 }
    val syncedHm = summary.device?.syncedHm?.takeIf { it.isNotBlank() }

    return RingDarkSnapshot(
        selectedDay = resolvedDay,
        availableDays = availableDays,
        readiness = readiness,
        sleep = sleepPillar,
        activity = activityPillar,
        dailyFocus = dailyFocus,
        daytimeTimeline = daytimeTimeline,
        sleepArchitecture = sleepArch,
        activitySummary = activitySummary,
        vitals = vitals,
        outlierCount = outlierCount,
        symptomTrafficLight = symptomTrafficLight,
        symptomSummary = symptomSummary,
        batteryPct = batteryPct,
        syncedHm = syncedHm,
        hasAnyData = hasAnyData,
    )
}

// Day collection and causal slicing

private fun collectAvailableDays(
    summary: Summary,
    hourly: HourlyHrPayload?,
    hrSamples: List<TimedHrSample>,
    zone: ZoneId,
): List<String> {
    val set = LinkedHashSet<String>()
    for (d in summary.days) {
        if (parseIsoDay(d) != null) set.add(d)
    }
    for (d in summary.activityDaily.keys) {
        if (parseIsoDay(d) != null) set.add(d)
    }
    if (hourly != null) {
        for (b in hourly.bins) {
            if (parseIsoDay(b.ymd) != null) set.add(b.ymd)
        }
    }
    if (set.isEmpty()) {
        for (sample in hrSamples) {
            val ts = sample.unixSec ?: continue
            if (!isValidEpochSec(ts)) continue
            val ymd = safeInstantOfEpochSecond(ts).atZone(zone).toLocalDate().toString()
            set.add(ymd)
        }
    }
    return set.sortedDescending()
}

private fun sliceSummaryUpToDay(summary: Summary, cutoffDay: String): Summary {
    val cutoff = parseIsoDay(cutoffDay) ?: return summary
    val filteredNights = summary.nights.filter { n ->
        val wakeStr = summary.wakeYmd(n) ?: n.ymd
        val wake = parseIsoDay(wakeStr) ?: return@filter false
        !wake.isAfter(cutoff)
    }
    val filteredActivityDaily = summary.activityDaily.filterKeys { k ->
        val d = parseIsoDay(k) ?: return@filterKeys false
        !d.isAfter(cutoff)
    }
    val filteredActivityProfile = summary.activityProfile.filterKeys { k ->
        val d = parseIsoDay(k) ?: return@filterKeys false
        !d.isAfter(cutoff)
    }
    val filteredWorkouts = summary.workouts.filter { w ->
        val d = parseIsoDay(w.dayLabel) ?: return@filter false
        !d.isAfter(cutoff)
    }
    val filteredSymptoms = summary.symptoms?.takeIf { s ->
        val d = parseIsoDay(s.date)
        d == null || !d.isAfter(cutoff)
    }
    val filteredIllness = summary.illness?.takeIf { s ->
        val d = parseIsoDay(s.date)
        d == null || !d.isAfter(cutoff)
    }
    return summary.copy(
        nights = filteredNights,
        activityDaily = filteredActivityDaily,
        activityProfile = filteredActivityProfile,
        workouts = filteredWorkouts,
        symptoms = filteredSymptoms,
        illness = filteredIllness,
    )
}

// 1. Readiness Pillar

private fun buildReadinessPillar(
    summary: Summary,
    openReadiness: OpenReadinessSummary,
    night: NightRow?,
    day: String?,
    sleepArch: SleepArchitectureModel,
    liveBpm: Double?,
    liveTempF: Double?,
): PillarScoreModel {
    val paired = openReadiness.pairedNights
    val hasScore = openReadiness.score != null && openReadiness.score.isFinite()
    val compositeScore = if (hasScore) openReadiness.score!!.roundToInt().coerceIn(0, 100) else null
    val tier = ScoreTier.fromScore(compositeScore)

    val factorById = openReadiness.factors.associateBy { it.id }

    // 1) Resting Heart Rate
    val rhrVal = night?.rhr?.takeIf { it.isFinite() && it in 25.0..150.0 }
    val rhrFactor = factorById["rhr"]
    val rhrContrib = when {
        rhrVal != null && rhrFactor?.subscore != null && rhrFactor.subscore.isFinite() -> {
            val s = rhrFactor.subscore.roundToInt().coerceIn(0, 100)
            ContributorMetric(
                id = "rhr",
                label = "Resting Heart Rate",
                valueText = "${rhrVal.roundToInt()} bpm",
                score = s,
                tier = ScoreTier.fromScore(s),
                detail = "Overnight minimum was ${rhrVal.roundToInt()} bpm (${rhrFactor.detail} compared to your 60 day baseline).",
                available = true,
            )
        }
        rhrVal != null -> ContributorMetric(
            id = "rhr",
            label = "Resting Heart Rate",
            valueText = "${rhrVal.roundToInt()} bpm",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Your lowest overnight heart rate was ${rhrVal.roundToInt()} bpm. Your personal baseline unlocks at $OPEN_READINESS_MIN_NIGHTS nights.",
            available = true,
        )
        liveBpm != null -> ContributorMetric(
            id = "rhr",
            label = "Resting Heart Rate",
            valueText = "${liveBpm.roundToInt()} bpm live",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Live daytime heart rate from your ring. Overnight resting heart rate starts after your first recorded sleep.",
            available = true,
        )
        else -> ContributorMetric(
            id = "rhr",
            label = "Resting Heart Rate",
            valueText = "No data",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Wear your ring overnight to record your resting heart rate.",
            available = false,
        )
    }

    // 2) HRV Balance
    val hrvVal = night?.hrvMs?.takeIf { it.isFinite() && it in 5.0..300.0 }
    val hrvFactor = factorById["hrv"]
    val hrvContrib = when {
        hrvVal != null && hrvFactor?.subscore != null && hrvFactor.subscore.isFinite() -> {
            val s = hrvFactor.subscore.roundToInt().coerceIn(0, 100)
            ContributorMetric(
                id = "hrv",
                label = "HRV Balance",
                valueText = "${hrvVal.roundToInt()} ms",
                score = s,
                tier = ScoreTier.fromScore(s),
                detail = "Nightly RMSSD averaged ${hrvVal.roundToInt()} ms (${hrvFactor.detail} relative to your 60 day baseline).",
                available = true,
            )
        }
        hrvVal != null -> ContributorMetric(
            id = "hrv",
            label = "HRV Balance",
            valueText = "${hrvVal.roundToInt()} ms",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Nightly HRV averaged ${hrvVal.roundToInt()} ms. Baseline comparisons begin after $OPEN_READINESS_MIN_NIGHTS nights.",
            available = true,
        )
        else -> ContributorMetric(
            id = "hrv",
            label = "HRV Balance",
            valueText = "No data",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Overnight HRV tracks recovery balance after your first sleep.",
            available = false,
        )
    }

    // 3) Body Temperature
    val tempContrib = buildTemperatureContributor(summary, night, day, liveTempF)

    // 4) Sleep Balance
    val sleepHours = sleepArch.asleepMin?.let { it / 60.0 } ?: sleepArch.inBedHours
    val sleepFactor = factorById["sleep"]
    val needH = summary.sleepDebt?.takeIf { it.valid && it.needH.isFinite() && it.needH in 4.0..12.0 }?.needH ?: 8.0
    val sleepContrib = when {
        sleepHours != null && sleepFactor?.subscore != null && sleepFactor.subscore.isFinite() -> {
            val s = sleepFactor.subscore.roundToInt().coerceIn(0, 100)
            ContributorMetric(
                id = "sleep_balance",
                label = "Sleep Balance",
                valueText = formatHoursShort(sleepHours),
                score = s,
                tier = ScoreTier.fromScore(s),
                detail = "You logged ${formatHoursShort(sleepHours)} against an estimated ${formatHoursShort(needH)} personal need.",
                available = true,
            )
        }
        sleepHours != null -> {
            val ratioScore = scoreSleepDurationRatio(sleepHours / max(4.0, needH))
            ContributorMetric(
                id = "sleep_balance",
                label = "Sleep Balance",
                valueText = formatHoursShort(sleepHours),
                score = ratioScore,
                tier = ScoreTier.fromScore(ratioScore),
                detail = "You logged ${formatHoursShort(sleepHours)} compared to a ${formatHoursShort(needH)} reference target.",
                available = true,
            )
        }
        else -> ContributorMetric(
            id = "sleep_balance",
            label = "Sleep Balance",
            valueText = "No data",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Sleep balance fills in after your ring records an overnight sleep.",
            available = false,
        )
    }

    // 5) Activity Balance
    val loadFactor = factorById["load"]
    val loadRatio = openReadiness.loadRatio?.takeIf { it.isFinite() && it > 0.0 }
    val loadContrib = when {
        loadRatio != null && loadFactor?.subscore != null && loadFactor.subscore.isFinite() -> {
            val s = loadFactor.subscore.roundToInt().coerceIn(0, 100)
            ContributorMetric(
                id = "activity_balance",
                label = "Activity Balance",
                valueText = String.format(Locale.US, "%.2fx", loadRatio),
                score = s,
                tier = ScoreTier.fromScore(s),
                detail = "Your 7 day movement load sits at ${String.format(Locale.US, "%.2f", loadRatio)} times your 28 day baseline.",
                available = true,
            )
        }
        else -> ContributorMetric(
            id = "activity_balance",
            label = "Activity Balance",
            valueText = "Building",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Requires 7 days of step or active calorie data to compare recent load against your chronic baseline.",
            available = false,
        )
    }

    // 6) Symptom Radar
    val symptoms = summary.activeSymptoms?.takeIf { it.available }
    val symptomContrib = when (symptoms?.trafficLight) {
        "NO_SIGNS" -> ContributorMetric(
            id = "symptom_radar",
            label = "Symptom Radar",
            valueText = "No signs",
            score = 95,
            tier = ScoreTier.OPTIMAL,
            detail = "Overnight temperature, breathing rate, resting HR, and HRV all sit inside your normal range.",
            available = true,
        )
        "MINOR_SIGNS" -> ContributorMetric(
            id = "symptom_radar",
            label = "Symptom Radar",
            valueText = "Minor signs",
            score = 64,
            tier = ScoreTier.FAIR,
            detail = formatSymptomSummary(symptoms),
            available = true,
        )
        "MAJOR_SIGNS" -> ContributorMetric(
            id = "symptom_radar",
            label = "Symptom Radar",
            valueText = "Major signs",
            score = 38,
            tier = ScoreTier.PAY_ATTENTION,
            detail = formatSymptomSummary(symptoms),
            available = true,
        )
        else -> ContributorMetric(
            id = "symptom_radar",
            label = "Symptom Radar",
            valueText = "Calibrating",
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Symptom Radar checks overnight temperature, breathing, and pulse once enough nights are stored.",
            available = false,
        )
    }

    val contributors = listOf(rhrContrib, hrvContrib, tempContrib, sleepContrib, loadContrib, symptomContrib)

    val calibratingProgress = if (compositeScore == null) {
        (paired.toFloat() / OPEN_READINESS_MIN_NIGHTS.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    }

    val subtitle = when {
        compositeScore != null -> "${tier.label} readiness"
        paired in 1 until OPEN_READINESS_MIN_NIGHTS -> "Building baseline ($paired/$OPEN_READINESS_MIN_NIGHTS nights)"
        else -> "Sync nights to build baseline"
    }

    val headline = when {
        openReadiness.dayType != null -> readinessHeadline(openReadiness.dayType, compositeScore ?: 70)
        paired in 1 until OPEN_READINESS_MIN_NIGHTS ->
            "Your ring is learning your personal baseline ($paired of $OPEN_READINESS_MIN_NIGHTS nights recorded)."
        else -> "Wear your ring overnight to unlock personal readiness scoring."
    }

    return PillarScoreModel(
        pillar = RingPillar.READINESS,
        score = compositeScore,
        tier = tier,
        calibratingProgress = calibratingProgress,
        headline = headline,
        subtitle = subtitle,
        contributors = contributors,
        dayTypeLabel = openReadiness.dayType?.label,
        dayTypeGuidance = openReadiness.dayType?.guidance,
    )
}

private fun readinessHeadline(dayType: DayTypeRecommendation, score: Int): String = when (dayType) {
    DayTypeRecommendation.PUSH -> "Your overnight recovery looks strong at $score. Your body is ready for harder effort today."
    DayTypeRecommendation.NORMAL -> "Your recovery sits in a steady zone at $score. Planned activity fits your current baseline."
    DayTypeRecommendation.EASY -> "Your recovery markers show mild strain at $score. Lighter movement and early rest can help."
    DayTypeRecommendation.REST -> "Multiple overnight markers sit outside your usual range at $score. Give yourself extra rest today."
}

private fun buildTemperatureContributor(
    summary: Summary,
    night: NightRow?,
    day: String?,
    liveTempF: Double?,
): ContributorMetric {
    val nightTempC = night?.skinTemp?.takeIf { it.isFinite() && it in 25.0..42.0 }
    if (nightTempC != null) {
        val tempSeries = summary.nightlySeries { n ->
            n.skinTemp?.takeIf { it.isFinite() && it in 25.0..42.0 }
        }
        val priorC = tempSeries
            .filter { dv -> day == null || dv.date < day }
            .takeLast(30)
            .map { it.value }
        val baseC = medianOf(priorC)
        if (priorC.size >= 2 && baseC != null) {
            val deltaC = nightTempC - baseC
            val deltaF = Units.deltaCToF(deltaC)
            val absF = abs(deltaF)
            val score = when {
                absF <= 0.4 -> 95
                absF <= 0.8 -> lerpInt(absF, 0.4, 0.8, 95, 76)
                absF <= 1.3 -> lerpInt(absF, 0.8, 1.3, 76, 54)
                else -> lerpInt(min(absF, 2.5), 1.3, 2.5, 54, 30)
            }
            val valueStr = formatSignedDeltaF(deltaC)
            return ContributorMetric(
                id = "temperature",
                label = "Body Temperature",
                valueText = valueStr,
                score = score,
                tier = ScoreTier.fromScore(score),
                detail = "Overnight skin temperature was $valueStr compared to your ${priorC.size} night baseline (${formatTempF(nightTempC)}).",
                available = true,
            )
        }
        val absText = formatTempF(nightTempC)
        return ContributorMetric(
            id = "temperature",
            label = "Body Temperature",
            valueText = absText,
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Overnight skin temperature measured $absText. Personal deviation starts after 3 nights.",
            available = true,
        )
    }

    if (liveTempF != null && liveTempF.isFinite()) {
        val liveStr = String.format(Locale.US, "%.1f°F live", liveTempF)
        return ContributorMetric(
            id = "temperature",
            label = "Body Temperature",
            valueText = liveStr,
            score = null,
            tier = ScoreTier.CALIBRATING,
            detail = "Live finger skin temperature from your ring. Nightly deviation starts after your first recorded nights.",
            available = true,
        )
    }

    return ContributorMetric(
        id = "temperature",
        label = "Body Temperature",
        valueText = "No data",
        score = null,
        tier = ScoreTier.CALIBRATING,
        detail = "Overnight skin temperature tracks subtle shifts after your first nights.",
        available = false,
    )
}

// 2. Sleep Architecture & Sleep Pillar

private fun buildSleepArchitecture(day: String?, night: NightRow?): SleepArchitectureModel {
    if (night == null) {
        return SleepArchitectureModel(
            day = day,
            hasNight = false,
            startHm = null,
            endHm = null,
            inBedHours = null,
            asleepMin = null,
            efficiencyPct = null,
            solMin = null,
            wasoMin = null,
            awakenings = null,
            cycles = null,
            fragIndex = null,
            deepPct = null,
            lightPct = null,
            remPct = null,
            wakePct = null,
            deepMin = null,
            lightMin = null,
            remMin = null,
            wakeMin = null,
            smoothedStages = emptyList(),
            hrSeries = emptyList(),
            hrvSeries = emptyList(),
            lowestHrBpm = null,
            lowestHrClockLabel = null,
            meanHrvMs = null,
            nightRow = null,
        )
    }

    val inBedH = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
    val inBedMin = inBedH?.let { it * 60.0 }
    val rawStages = night.stages?.filter { it in 1..4 }.orEmpty()
    val smoothed = if (rawStages.size > 1) Sleep.smooth(rawStages, 5) else emptyList()
    val derivedMetrics = if (smoothed.isNotEmpty() && inBedH != null) {
        Sleep.metrics(smoothed, inBedH * 3600.0)
    } else {
        null
    }

    val asleepMin = derivedMetrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 }
        ?: night.metrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 }
        ?: if (inBedMin != null && night.efficiency != null && night.efficiency.isFinite() && night.efficiency in 1.0..100.0) {
            inBedMin * (night.efficiency / 100.0)
        } else {
            inBedMin
        }

    val effPct = night.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }
        ?: if (asleepMin != null && inBedMin != null && inBedMin > 0.0 && smoothed.isNotEmpty()) {
            (asleepMin / inBedMin * 100.0).coerceIn(1.0, 100.0)
        } else {
            null
        }

    val solMin = derivedMetrics?.solMin?.takeIf { it.isFinite() && it >= 0.0 }
        ?: night.metrics?.solMin?.takeIf { it.isFinite() && it >= 0.0 }
    val wasoMin = derivedMetrics?.wasoMin?.takeIf { it.isFinite() && it >= 0.0 }
        ?: night.metrics?.wasoMin?.takeIf { it.isFinite() && it >= 0.0 }
    val awakenings = derivedMetrics?.awakenings ?: night.metrics?.awakenings
    val cycles = derivedMetrics?.cycles ?: night.metrics?.cycles
    val fragIndex = derivedMetrics?.fragIndex?.takeIf { it.isFinite() && it >= 0.0 }
        ?: night.metrics?.fragIndex?.takeIf { it.isFinite() && it >= 0.0 }

    val stageTotal = smoothed.size.toDouble()
    val deepPct = night.deepPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
        ?: if (stageTotal > 0.0) smoothed.count { it == 1 } * 100.0 / stageTotal else null
    val lightPct = night.lightPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
        ?: if (stageTotal > 0.0) smoothed.count { it == 2 } * 100.0 / stageTotal else null
    val remPct = night.remPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
        ?: if (stageTotal > 0.0) smoothed.count { it == 3 } * 100.0 / stageTotal else null
    val wakePct = night.wakePct?.takeIf { it.isFinite() && it in 0.0..100.0 }
        ?: if (stageTotal > 0.0) smoothed.count { it == 4 } * 100.0 / stageTotal else null

    val basisMin = inBedMin ?: asleepMin
    val deepMin = if (deepPct != null && basisMin != null) basisMin * deepPct / 100.0 else null
    val lightMin = if (lightPct != null && basisMin != null) basisMin * lightPct / 100.0 else null
    val remMin = if (remPct != null && basisMin != null) basisMin * remPct / 100.0 else null
    val wakeMin = if (wakePct != null && basisMin != null) basisMin * wakePct / 100.0 else null

    val hrSeries = night.series?.hr?.filter { it.isFinite() && it in 25.0..220.0 }.orEmpty()
    val hrvSeries = night.series?.hrv?.filter { it.isFinite() && it in 1.0..300.0 }.orEmpty()

    var lowestHr: Double? = night.rhr?.takeIf { it.isFinite() && it in 25.0..180.0 }
    var lowestHrClock: String? = null
    if (hrSeries.size >= 2) {
        var minIdx = 0
        var minVal = hrSeries[0]
        for (i in 1 until hrSeries.size) {
            if (hrSeries[i] < minVal) {
                minVal = hrSeries[i]
                minIdx = i
            }
        }
        lowestHr = minVal
        val frac = minIdx.toDouble() / (hrSeries.size - 1).toDouble()
        lowestHrClock = interpolateNightClock(night.start, night.end, frac)
    }

    val meanHrv = night.hrvMs?.takeIf { it.isFinite() && it > 0.0 }
        ?: if (hrvSeries.isNotEmpty()) hrvSeries.sum() / hrvSeries.size else null

    return SleepArchitectureModel(
        day = day,
        hasNight = true,
        startHm = night.start?.takeIf { it.isNotBlank() },
        endHm = night.end?.takeIf { it.isNotBlank() },
        inBedHours = inBedH,
        asleepMin = asleepMin,
        efficiencyPct = effPct,
        solMin = solMin,
        wasoMin = wasoMin,
        awakenings = awakenings,
        cycles = cycles,
        fragIndex = fragIndex,
        deepPct = deepPct,
        lightPct = lightPct,
        remPct = remPct,
        wakePct = wakePct,
        deepMin = deepMin,
        lightMin = lightMin,
        remMin = remMin,
        wakeMin = wakeMin,
        smoothedStages = smoothed,
        hrSeries = hrSeries,
        hrvSeries = hrvSeries,
        lowestHrBpm = lowestHr,
        lowestHrClockLabel = lowestHrClock,
        meanHrvMs = meanHrv,
        nightRow = night,
    )
}

private fun buildSleepPillar(
    summary: Summary,
    day: String?,
    sleepArch: SleepArchitectureModel,
): PillarScoreModel {
    if (!sleepArch.hasNight) {
        val emptyContribs = listOf(
            unavailableContributor("total_sleep", "Total Sleep", "Wear your ring overnight to track sleep duration."),
            unavailableContributor("efficiency", "Efficiency", "Percentage of time in bed spent asleep."),
            unavailableContributor("restfulness", "Restfulness", "Tracks awakenings and wake time after falling asleep."),
            unavailableContributor("rem", "REM Sleep", "REM share unlocks when sleep staging is available."),
            unavailableContributor("deep", "Deep Sleep", "Deep sleep share unlocks when sleep staging is available."),
            unavailableContributor("timing", "Timing & Latency", "Compares your bedtime regularity and time to fall asleep."),
        )
        return PillarScoreModel(
            pillar = RingPillar.SLEEP,
            score = null,
            tier = ScoreTier.CALIBRATING,
            calibratingProgress = 0f,
            headline = "No overnight sleep is recorded for this day yet.",
            subtitle = "No sleep recorded",
            contributors = emptyContribs,
        )
    }

    val needH = summary.sleepDebt?.takeIf { it.valid && it.needH.isFinite() && it.needH in 4.0..12.0 }?.needH ?: 8.0
    val durationH = sleepArch.asleepMin?.let { it / 60.0 } ?: sleepArch.inBedHours

    // 1) Total Sleep
    val totalSleepScore = durationH?.let { scoreSleepDurationRatio(it / max(4.0, needH)) }
    val totalSleepContrib = if (durationH != null && totalSleepScore != null) {
        ContributorMetric(
            id = "total_sleep",
            label = "Total Sleep",
            valueText = formatHoursShort(durationH),
            score = totalSleepScore,
            tier = ScoreTier.fromScore(totalSleepScore),
            detail = "You slept ${formatHoursShort(durationH)} against a ${formatHoursShort(needH)} personal target.",
            available = true,
        )
    } else {
        unavailableContributor("total_sleep", "Total Sleep", "Sleep duration was not recorded for this night.")
    }

    // 2) Efficiency
    val eff = sleepArch.efficiencyPct
    val effScore = eff?.let {
        when {
            it >= 90.0 -> 96
            it >= 85.0 -> lerpInt(it, 85.0, 90.0, 86, 96)
            it >= 75.0 -> lerpInt(it, 75.0, 85.0, 68, 86)
            else -> lerpInt(max(50.0, it), 50.0, 75.0, 36, 68)
        }
    }
    val effContrib = if (eff != null && effScore != null) {
        ContributorMetric(
            id = "efficiency",
            label = "Efficiency",
            valueText = "${eff.roundToInt()}%",
            score = effScore,
            tier = ScoreTier.fromScore(effScore),
            detail = "You spent ${eff.roundToInt()}% of your time in bed asleep (85% or higher is optimal).",
            available = true,
        )
    } else {
        unavailableContributor("efficiency", "Efficiency", "Sleep efficiency requires time asleep and time in bed.")
    }

    // 3) Restfulness
    val waso = sleepArch.wasoMin
    val frag = sleepArch.fragIndex
    val restScore = if (waso != null || frag != null) {
        val parts = ArrayList<Double>(2)
        if (waso != null) parts.add((100.0 - waso * 1.15).coerceIn(30.0, 100.0))
        if (frag != null) parts.add((100.0 - max(0.0, frag - 5.0) * 3.0).coerceIn(30.0, 100.0))
        (parts.sum() / parts.size).roundToInt().coerceIn(0, 100)
    } else {
        null
    }
    val restContrib = if (restScore != null) {
        val valueStr = when {
            waso != null -> "${waso.roundToInt()}m awake"
            frag != null -> String.format(Locale.US, "%.1f/h", frag)
            else -> "Measured"
        }
        val awakeNote = sleepArch.awakenings?.let { " with $it awakenings" } ?: ""
        ContributorMetric(
            id = "restfulness",
            label = "Restfulness",
            valueText = valueStr,
            score = restScore,
            tier = ScoreTier.fromScore(restScore),
            detail = "Wake time after sleep onset was $valueStr$awakeNote.",
            available = true,
        )
    } else {
        unavailableContributor("restfulness", "Restfulness", "Detailed fragmentation needs sleep stage classification.")
    }

    // 4) REM Sleep
    val remPct = sleepArch.remPct
    val remScore = remPct?.let { scoreStageBand(it, optLow = 20.0, optHigh = 26.0, floorVal = 6.0, ceilVal = 36.0) }
    val remContrib = if (remPct != null && remScore != null) {
        val remText = sleepArch.remMin?.let { "${formatMinutesShort(it)} (${remPct.roundToInt()}%)" }
            ?: "${remPct.roundToInt()}%"
        ContributorMetric(
            id = "rem",
            label = "REM Sleep",
            valueText = remText,
            score = remScore,
            tier = ScoreTier.fromScore(remScore),
            detail = "REM made up ${remPct.roundToInt()}% of your night (20% to 25% is typical for healthy adult sleep).",
            available = true,
        )
    } else {
        unavailableContributor("rem", "REM Sleep", "Sleep stages are unavailable in this build or night record.")
    }

    // 5) Deep Sleep
    val deepPct = sleepArch.deepPct
    val deepScore = deepPct?.let { scoreStageBand(it, optLow = 15.0, optHigh = 25.0, floorVal = 4.0, ceilVal = 35.0) }
    val deepContrib = if (deepPct != null && deepScore != null) {
        val deepText = sleepArch.deepMin?.let { "${formatMinutesShort(it)} (${deepPct.roundToInt()}%)" }
            ?: "${deepPct.roundToInt()}%"
        ContributorMetric(
            id = "deep",
            label = "Deep Sleep",
            valueText = deepText,
            score = deepScore,
            tier = ScoreTier.fromScore(deepScore),
            detail = "Deep sleep made up ${deepPct.roundToInt()}% of your night (15% to 25% supports physical repair).",
            available = true,
        )
    } else {
        unavailableContributor("deep", "Deep Sleep", "Sleep stages are unavailable in this build or night record.")
    }

    // 6) Timing & Latency
    val sol = sleepArch.solMin
    val bedtimeDiffMin = computeBedtimeDiffFromMedianMin(summary, sleepArch.nightRow, day)
    val timingParts = ArrayList<Double>(2)
    if (sol != null) {
        val solScore = when {
            sol in 8.0..25.0 -> 92.0
            sol < 8.0 -> 84.0
            sol <= 45.0 -> lerpDouble(sol, 25.0, 45.0, 92.0, 62.0)
            else -> lerpDouble(min(sol, 90.0), 45.0, 90.0, 62.0, 35.0)
        }
        timingParts.add(solScore)
    }
    if (bedtimeDiffMin != null) {
        val absDiff = abs(bedtimeDiffMin)
        val regScore = when {
            absDiff <= 25.0 -> 94.0
            absDiff <= 60.0 -> lerpDouble(absDiff, 25.0, 60.0, 94.0, 74.0)
            else -> lerpDouble(min(absDiff, 150.0), 60.0, 150.0, 74.0, 42.0)
        }
        timingParts.add(regScore)
    }
    val timingScore = if (timingParts.isNotEmpty()) {
        (timingParts.sum() / timingParts.size).roundToInt().coerceIn(0, 100)
    } else {
        null
    }
    val timingContrib = if (timingScore != null) {
        val valText = when {
            sol != null -> "${sol.roundToInt()}m latency"
            sleepArch.startHm != null -> "Bed ${sleepArch.startHm}"
            else -> "Steady"
        }
        val detailText = when {
            sol != null && bedtimeDiffMin != null ->
                "You fell asleep in ${sol.roundToInt()} min and went to bed within ${abs(bedtimeDiffMin).roundToInt()} min of your 14 day median."
            sol != null ->
                "You fell asleep in ${sol.roundToInt()} min (10 to 25 min is ideal)."
            bedtimeDiffMin != null ->
                "Your bedtime was ${abs(bedtimeDiffMin).roundToInt()} min from your 14 day median bedtime."
            else -> "Bedtime recorded at ${sleepArch.startHm ?: "N/A"}."
        }
        ContributorMetric(
            id = "timing",
            label = "Timing & Latency",
            valueText = valText,
            score = timingScore,
            tier = ScoreTier.fromScore(timingScore),
            detail = detailText,
            available = true,
        )
    } else if (sleepArch.startHm != null) {
        ContributorMetric(
            id = "timing",
            label = "Timing & Latency",
            valueText = "Bed ${sleepArch.startHm}",
            score = 80,
            tier = ScoreTier.GOOD,
            detail = "Bedtime recorded at ${sleepArch.startHm}. Regularity comparison unlocks after 3 nights.",
            available = true,
        )
    } else {
        unavailableContributor("timing", "Timing & Latency", "Bedtime and sleep latency were not available for this night.")
    }

    val weightedList = listOf(
        totalSleepContrib to 0.34,
        effContrib to 0.22,
        restContrib to 0.14,
        remContrib to 0.10,
        deepContrib to 0.10,
        timingContrib to 0.10,
    )
    val compositeScore = weightedCompositeScore(weightedList)
    val tier = ScoreTier.fromScore(compositeScore)
    val durText = durationH?.let(::formatHoursShort) ?: "recorded"
    val headline = when (tier) {
        ScoreTier.OPTIMAL -> "Restful night with $durText of sleep and strong consistency."
        ScoreTier.GOOD -> "Solid night with $durText of sleep. Most sleep markers look steady."
        ScoreTier.FAIR -> "Moderate sleep quality with $durText logged. Check the contributors below to see what dipped."
        ScoreTier.PAY_ATTENTION -> "Short or disrupted sleep at $durText. Earlier wind down tonight can help catch up."
        ScoreTier.CALIBRATING -> "Sleep duration recorded at $durText."
    }

    return PillarScoreModel(
        pillar = RingPillar.SLEEP,
        score = compositeScore,
        tier = tier,
        calibratingProgress = null,
        headline = headline,
        subtitle = "$durText sleep",
        contributors = weightedList.map { it.first },
    )
}

// 3. Activity Summary & Activity Pillar

private fun buildActivitySummary(
    summary: Summary,
    day: String?,
    todayYmd: String,
    nowTime: LocalTime,
): ActivitySummaryModel {
    if (day == null) {
        return ActivitySummaryModel(
            day = null,
            steps = null,
            activeKcal = null,
            totalKcal = null,
            distanceM = null,
            moderatePlusMin = 0,
            activeBucketsPct = null,
            activeDaysLast7 = 0,
            workouts = emptyList(),
            wakingTimeline = null,
        )
    }
    val daily: DailyStat? = summary.activityDaily[day]
    val steps = daily?.steps?.takeIf { it.isFinite() && it >= 0.0 }
    val activeKcal = daily?.activeKcal?.takeIf { it.isFinite() && it >= 0.0 }
    val totalKcal = daily?.totalKcal?.takeIf { it.isFinite() && it >= 0.0 }
    val distanceM = daily?.distanceM?.takeIf { it.isFinite() && it >= 0.0 }

    val profile = summary.activityProfile[day].orEmpty()
    val validProfile = profile.filter { it.isFinite() && it >= 0.0 }
    val bucketMin = if (profile.isNotEmpty()) 1440.0 / profile.size.toDouble() else 15.0

    val wakingTimeline = if (parseIsoDay(day) != null && summary.activityProfile.containsKey(day)) {
        runCatching { summary.wakingActivityTimeline(day, nowDay = todayYmd, nowTime = nowTime) }.getOrNull()
    } else {
        null
    }

    val wakingPoints = wakingTimeline?.points?.filter { it.met.isFinite() && it.met >= 0.0 }.orEmpty()
    val modMin = if (wakingPoints.isNotEmpty()) {
        (wakingPoints.count { it.met >= 3.0 } * bucketMin).roundToInt()
    } else {
        (validProfile.count { it >= 3.0 } * bucketMin).roundToInt()
    }

    val activeBucketsPct = when {
        wakingPoints.isNotEmpty() -> wakingPoints.count { it.met >= 1.5 } * 100.0 / wakingPoints.size.toDouble()
        validProfile.isNotEmpty() -> validProfile.count { it >= 1.5 } * 100.0 / validProfile.size.toDouble()
        else -> null
    }

    val workouts = summary.workoutsOn(day)
    val activeDays7 = countActiveDaysTrailing7(summary, day)

    return ActivitySummaryModel(
        day = day,
        steps = steps,
        activeKcal = activeKcal,
        totalKcal = totalKcal,
        distanceM = distanceM,
        moderatePlusMin = modMin,
        activeBucketsPct = activeBucketsPct,
        activeDaysLast7 = activeDays7,
        workouts = workouts,
        wakingTimeline = wakingTimeline,
    )
}

private fun countActiveDaysTrailing7(summary: Summary, day: String): Int {
    val end = parseIsoDay(day) ?: return 0
    val start = end.minusDays(6)
    var count = 0
    var cursor = start
    while (!cursor.isAfter(end)) {
        val key = cursor.toString()
        val stat = summary.activityDaily[key]
        val prof = summary.activityProfile[key].orEmpty()
        val bucketMin = if (prof.isNotEmpty()) 1440.0 / prof.size.toDouble() else 15.0
        val modMin = prof.count { it.isFinite() && it >= 3.0 } * bucketMin
        val hitSteps = (stat?.steps?.takeIf { it.isFinite() } ?: 0.0) >= 5_000.0
        val hitCal = (stat?.activeKcal?.takeIf { it.isFinite() } ?: 0.0) >= 250.0
        val hitMod = modMin >= 20.0
        if (hitSteps || hitCal || hitMod) count++
        cursor = cursor.plusDays(1)
    }
    return count
}

private fun buildActivityPillar(
    summary: Summary,
    day: String?,
    activitySummary: ActivitySummaryModel,
): PillarScoreModel {
    val hasProfile = day != null && !summary.activityProfile[day].isNullOrEmpty()
    val hasAnyActivity = activitySummary.steps != null ||
        activitySummary.activeKcal != null ||
        hasProfile ||
        activitySummary.workouts.isNotEmpty()

    if (!hasAnyActivity) {
        val emptyContribs = listOf(
            unavailableContributor("steps", "Daily Steps", "Your ring tracks steps automatically as you move."),
            unavailableContributor("active_cal", "Active Calories", "Active calories measure energy burned above rest."),
            unavailableContributor("stay_active", "Stay Active", "Share of your waking day spent moving above sedentary levels."),
            unavailableContributor("moderate_min", "Moderate+ Movement", "Minutes at or above 3.0 MET compared to the 30 min daily goal."),
            unavailableContributor("workouts", "Workout & Consistency", "Detected sessions today and active days over the last week."),
        )
        return PillarScoreModel(
            pillar = RingPillar.ACTIVITY,
            score = null,
            tier = ScoreTier.CALIBRATING,
            calibratingProgress = 0f,
            headline = "Move with your ring to track daily steps, active calories, and intensity.",
            subtitle = "No movement logged yet",
            contributors = emptyContribs,
        )
    }

    // 1) Daily Steps
    val steps = activitySummary.steps
    val stepsScore = steps?.let {
        when {
            it >= 10_000.0 -> 96
            it >= 8_000.0 -> lerpInt(it, 8_000.0, 10_000.0, 86, 96)
            it >= 5_000.0 -> lerpInt(it, 5_000.0, 8_000.0, 68, 86)
            it >= 2_000.0 -> lerpInt(it, 2_000.0, 5_000.0, 48, 68)
            else -> lerpInt(it, 0.0, 2_000.0, 30, 48)
        }
    }
    val stepsContrib = if (steps != null && stepsScore != null) {
        val distNote = activitySummary.distanceM?.takeIf { it > 0.0 }?.let { " (${Units.fmtMiles(it)})" } ?: ""
        ContributorMetric(
            id = "steps",
            label = "Daily Steps",
            valueText = formatStepsCount(steps),
            score = stepsScore,
            tier = ScoreTier.fromScore(stepsScore),
            detail = "You logged ${formatStepsCount(steps)} steps$distNote toward an 8,000 to 10,000 daily goal.",
            available = true,
        )
    } else {
        unavailableContributor("steps", "Daily Steps", "Step count is not recorded for this day.")
    }

    // 2) Active Calories
    val activeCal = activitySummary.activeKcal
    val calScore = activeCal?.let {
        when {
            it >= 500.0 -> 96
            it >= 400.0 -> lerpInt(it, 400.0, 500.0, 86, 96)
            it >= 250.0 -> lerpInt(it, 250.0, 400.0, 68, 86)
            it >= 100.0 -> lerpInt(it, 100.0, 250.0, 48, 68)
            else -> lerpInt(it, 0.0, 100.0, 32, 48)
        }
    }
    val calContrib = if (activeCal != null && calScore != null) {
        ContributorMetric(
            id = "active_cal",
            label = "Active Calories",
            valueText = Units.fmtCal(activeCal),
            score = calScore,
            tier = ScoreTier.fromScore(calScore),
            detail = "You burned ${Units.fmtCal(activeCal)} in active movement compared to a 450 cal reference.",
            available = true,
        )
    } else {
        unavailableContributor("active_cal", "Active Calories", "Active calories are not recorded for this day.")
    }

    // 3) Stay Active (Low Sedentary)
    val activePct = activitySummary.activeBucketsPct
    val stayActiveScore = activePct?.let {
        when {
            it >= 45.0 -> 95
            it >= 30.0 -> lerpInt(it, 30.0, 45.0, 80, 95)
            it >= 18.0 -> lerpInt(it, 18.0, 30.0, 64, 80)
            else -> lerpInt(it, 0.0, 18.0, 40, 64)
        }
    }
    val stayActiveContrib = if (activePct != null && stayActiveScore != null) {
        ContributorMetric(
            id = "stay_active",
            label = "Stay Active",
            valueText = "${activePct.roundToInt()}% active",
            score = stayActiveScore,
            tier = ScoreTier.fromScore(stayActiveScore),
            detail = "You were moving above 1.5 MET during ${activePct.roundToInt()}% of your waking intervals.",
            available = true,
        )
    } else {
        unavailableContributor("stay_active", "Stay Active", "Waking interval movement data is not available for this day.")
    }

    // 4) Moderate+ Movement
    val modMin = activitySummary.moderatePlusMin
    val modContrib = if (hasProfile) {
        val modScore = when {
            modMin >= 45 -> 96
            modMin >= 30 -> lerpInt(modMin.toDouble(), 30.0, 45.0, 86, 96)
            modMin >= 15 -> lerpInt(modMin.toDouble(), 15.0, 30.0, 68, 86)
            else -> lerpInt(modMin.toDouble(), 0.0, 15.0, 40, 68)
        }
        ContributorMetric(
            id = "moderate_min",
            label = "Moderate+ Movement",
            valueText = "${modMin}m",
            score = modScore,
            tier = ScoreTier.fromScore(modScore),
            detail = "You accumulated $modMin min at or above 3.0 MET against the 30 min daily WHO benchmark.",
            available = true,
        )
    } else {
        unavailableContributor("moderate_min", "Moderate+ Movement", "Intensity intervals are not available for this day.")
    }

    // 5) Workout & Consistency
    val workoutCount = activitySummary.workouts.size
    val activeDays7 = activitySummary.activeDaysLast7
    val workoutBonus = if (workoutCount > 0) 12 else 0
    val consistencyScore = (42 + activeDays7 * 8 + workoutBonus).coerceIn(35, 98)
    val workoutValText = when {
        workoutCount > 0 -> "$workoutCount workout${if (workoutCount == 1) "" else "s"} · ${activeDays7}/7d"
        else -> "$activeDays7/7 active days"
    }
    val workoutContrib = ContributorMetric(
        id = "workouts",
        label = "Workout & Consistency",
        valueText = workoutValText,
        score = consistencyScore,
        tier = ScoreTier.fromScore(consistencyScore),
        detail = if (workoutCount > 0) {
            "Detected $workoutCount workout session${if (workoutCount == 1) "" else "s"} today and $activeDays7 active days over the past week."
        } else {
            "You stayed active on $activeDays7 of the past 7 days."
        },
        available = true,
    )

    val weightedList = listOf(
        stepsContrib to 0.30,
        calContrib to 0.25,
        modContrib to 0.20,
        stayActiveContrib to 0.15,
        workoutContrib to 0.10,
    )
    val compositeScore = weightedCompositeScore(weightedList)
    val tier = ScoreTier.fromScore(compositeScore)
    val subtitle = when {
        steps != null -> "${formatStepsCount(steps)} steps"
        activeCal != null -> Units.fmtCal(activeCal)
        else -> "${modMin}m moderate+"
    }
    val headline = when (tier) {
        ScoreTier.OPTIMAL -> "Strong movement volume today with consistent active intervals."
        ScoreTier.GOOD -> "Steady activity day. A short brisk walk can push your moderate minutes even higher."
        ScoreTier.FAIR -> "Light movement logged so far. Breaking up sitting periods lifts your daily score."
        ScoreTier.PAY_ATTENTION -> "Low activity recorded on this day. Gentle walking helps restore circulation."
        ScoreTier.CALIBRATING -> "Activity tracking is ready."
    }

    return PillarScoreModel(
        pillar = RingPillar.ACTIVITY,
        score = compositeScore,
        tier = tier,
        calibratingProgress = null,
        headline = headline,
        subtitle = subtitle,
        contributors = weightedList.map { it.first },
    )
}

// 4. Unified 24-Hour Heart Rate & Physiological State Timeline

private fun buildDaytimeTimeline(
    ctx: CardContext,
    summary: Summary,
    hourly: HourlyHrPayload?,
    hrSamples: List<TimedHrSample>,
    day: String?,
    night: NightRow?,
    zone: ZoneId,
): DaytimeTimelineModel {
    val targetDay = day ?: hourly?.bins?.mapNotNull { b -> b.ymd.takeIf { parseIsoDay(it) != null } }?.maxOrNull()

    val dayHourlyBins: Map<Int, HourlyHrBin> = if (targetDay != null && hourly != null) {
        hourly.bins
            .filter { it.ymd == targetDay && it.hour in 0..23 }
            .associateBy { it.hour }
    } else {
        emptyMap()
    }

    val dayTimedSamples = ArrayList<Pair<Double, Double>>() // (hourFraction 0..24, bpm)
    if (targetDay != null) {
        for (sample in hrSamples) {
            val ts = sample.unixSec ?: continue
            if (!isValidEpochSec(ts) || !sample.bpm.isFinite() || sample.bpm !in 25.0..240.0) continue
            val zdt = safeInstantOfEpochSecond(ts).atZone(zone)
            if (zdt.toLocalDate().toString() == targetDay) {
                val hf = zdt.hour + zdt.minute / 60.0 + zdt.second / 3600.0
                dayTimedSamples.add(hf to sample.bpm)
            }
        }
    }

    val profile = targetDay?.let { summary.activityProfile[it] }.orEmpty()
    val hasValidProfile = profile.size >= 24 && profile.any { it.isFinite() && it >= 0.0 }

    // Sleep windows on targetDay (morning sleep ending on targetDay, plus evening sleep starting on targetDay)
    val sleepWindows = ArrayList<Pair<Double, Double>>()
    if (night != null) {
        val sH = parseHmHour(night.start)
        val eH = parseHmHour(night.end)
        if (sH != null && eH != null) {
            if (eH < sH) {
                sleepWindows.add(0.0 to eH)
            } else {
                sleepWindows.add(sH to eH)
            }
        }
    }
    if (targetDay != null) {
        val eveningSleep = summary.nights
            .filter { n ->
                val dur = n.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
                n.ymd == targetDay && dur >= 3.0
            }
            .maxByOrNull { it.inBedH?.takeIf { h -> h.isFinite() && h >= 0.0 } ?: -1.0 }
        val evStart = parseHmHour(eveningSleep?.start)
        if (evStart != null && evStart >= 12.0) {
            sleepWindows.add(evStart to 24.0)
        }
    }
    fun isInSleepWindow(hourFrac: Double): Boolean =
        sleepWindows.any { (a, b) -> hourFrac in a..b }

    // Resting HR baseline for classifying Restorative vs Elevated waking HR
    val allObservedDayBpms = ArrayList<Double>()
    for ((_, bpm) in dayTimedSamples) allObservedDayBpms.add(bpm)
    for (bin in dayHourlyBins.values) {
        binCenterBpm(bin)?.let { allObservedDayBpms.add(it) }
    }
    val restingBaseline = summary.vitals.rhr.baseline?.takeIf { it.isFinite() && it in 35.0..110.0 }
        ?: night?.rhr?.takeIf { it.isFinite() && it in 35.0..110.0 }
        ?: if (allObservedDayBpms.size >= 4) quantileR7(allObservedDayBpms.sorted(), 0.15) else 60.0

    val useQuarterHour = hasValidProfile || dayTimedSamples.map { floor(it.first * 4.0).toInt() }.distinct().size >= 4
    val bucketCount = if (useQuarterHour) 96 else 24
    val bucketMinutes = 1440 / bucketCount
    val bucketHours = 24.0 / bucketCount.toDouble()

    // Group timestamped samples by bucket
    val samplesByBucket = HashMap<Int, ArrayList<Double>>()
    for ((hf, bpm) in dayTimedSamples) {
        val idx = floor(hf / bucketHours).toInt().coerceIn(0, bucketCount - 1)
        samplesByBucket.getOrPut(idx) { ArrayList() }.add(bpm)
    }

    val points = ArrayList<DaytimeTimelinePoint>()
    var sleepMin = 0
    var restorativeMin = 0
    var engagedMin = 0
    var elevatedMin = 0
    var activeMin = 0

    for (idx in 0 until bucketCount) {
        val centerHour = (idx + 0.5) * bucketHours
        val hourInt = floor(centerHour).toInt().coerceIn(0, 23)
        val bucketSamples = samplesByBucket[idx]
        val hourBin = dayHourlyBins[hourInt]

        val bpm: Double?
        val minBpm: Double?
        val maxBpm: Double?
        if (!bucketSamples.isNullOrEmpty()) {
            val sorted = bucketSamples.sorted()
            bpm = medianOf(sorted)
            minBpm = sorted.first()
            maxBpm = sorted.last()
        } else if (hourBin != null) {
            bpm = binCenterBpm(hourBin)
            minBpm = hourBin.min?.takeIf { it.isFinite() && it in 25.0..240.0 } ?: hourBin.low?.takeIf { it.isFinite() && it in 25.0..240.0 } ?: bpm
            maxBpm = hourBin.max?.takeIf { it.isFinite() && it in 25.0..240.0 } ?: hourBin.high?.takeIf { it.isFinite() && it in 25.0..240.0 } ?: bpm
        } else {
            bpm = null
            minBpm = null
            maxBpm = null
        }

        val met: Double? = if (hasValidProfile) {
            val pIdx = ((idx.toDouble() / bucketCount.toDouble()) * profile.size).toInt().coerceIn(0, profile.lastIndex)
            profile[pIdx].takeIf { it.isFinite() && it >= 0.0 }
        } else {
            null
        }

        if (bpm == null && met == null) continue

        val zoneClass = classifyPhysioZone(
            inSleep = isInSleepWindow(centerHour),
            bpm = bpm,
            met = met,
            restingBaseline = restingBaseline ?: 60.0,
        )

        when (zoneClass) {
            PhysioZone.SLEEP -> sleepMin += bucketMinutes
            PhysioZone.RESTORATIVE -> restorativeMin += bucketMinutes
            PhysioZone.ENGAGED -> engagedMin += bucketMinutes
            PhysioZone.ELEVATED -> elevatedMin += bucketMinutes
            PhysioZone.ACTIVITY -> activeMin += bucketMinutes
        }

        points.add(
            DaytimeTimelinePoint(
                hourFraction = centerHour,
                clockLabel = formatClockFromHours(centerHour),
                bpm = bpm,
                minBpm = minBpm,
                maxBpm = maxBpm,
                met = met,
                zone = zoneClass,
            )
        )
    }

    val pointBpms = points.mapNotNull { it.bpm?.takeIf { v -> v.isFinite() } }
    val pointMins = points.mapNotNull { (it.minBpm ?: it.bpm)?.takeIf { v -> v.isFinite() } }
    val pointMaxs = points.mapNotNull { (it.maxBpm ?: it.bpm)?.takeIf { v -> v.isFinite() } }

    val fallbackTelemetryBpms = if (pointBpms.isEmpty()) {
        ctx.telemetry.hrBpmSamples.filter { it.isFinite() && it in 25.0..240.0 }
    } else {
        emptyList()
    }

    val latestBpmCandidates = listOf(
        ctx.livePulse.latestBpm to ctx.livePulse.latestHrUnix,
        hourly?.latest?.bpm to hourly?.latest?.unix,
        summary.vitals.hr?.latest to summary.vitals.hr?.atUnix,
    )
    val chosenLive = latestBpmCandidates.firstOrNull { (v, _) ->
        v != null && v.isFinite() && v in 25.0..240.0
    }
    val latestBpm = chosenLive?.first ?: pointBpms.lastOrNull() ?: fallbackTelemetryBpms.lastOrNull()
    val latestClockLabel = chosenLive?.second?.takeIf(::isValidEpochSec)?.let { unix ->
        val zdt = safeInstantOfEpochSecond(unix).atZone(zone)
        String.format(Locale.US, "%02d:%02d", zdt.hour, zdt.minute)
    } ?: points.lastOrNull { it.bpm != null }?.clockLabel

    val statsPool = if (pointBpms.isNotEmpty()) pointBpms else fallbackTelemetryBpms
    val minBpm = pointMins.minOrNull() ?: statsPool.minOrNull()
    val maxBpm = pointMaxs.maxOrNull() ?: statsPool.maxOrNull()
    val medianBpm = medianOf(statsPool)

    return DaytimeTimelineModel(
        day = targetDay,
        points = points,
        latestBpm = latestBpm,
        latestClockLabel = latestClockLabel,
        minBpm = minBpm,
        medianBpm = medianBpm,
        maxBpm = maxBpm,
        restingBaselineBpm = restingBaseline,
        sleepMin = sleepMin,
        restorativeMin = restorativeMin,
        engagedMin = engagedMin,
        elevatedMin = elevatedMin,
        activeMin = activeMin,
        bucketMinutes = bucketMinutes,
        methodNote = "Estimated from HR and motion",
    )
}

internal fun classifyPhysioZone(
    inSleep: Boolean,
    bpm: Double?,
    met: Double?,
    restingBaseline: Double,
): PhysioZone = when {
    inSleep -> PhysioZone.SLEEP
    met != null && met >= 2.2 -> PhysioZone.ACTIVITY
    bpm != null && bpm <= restingBaseline + 8.0 && (met == null || met < 1.3) -> PhysioZone.RESTORATIVE
    bpm != null && bpm > restingBaseline + 22.0 && (met == null || met < 1.5) -> PhysioZone.ELEVATED
    else -> PhysioZone.ENGAGED
}

// 5. Apple Vitals Style Baseline Corridors (5 Vitals)

private fun buildVitalBaselines(
    summary: Summary,
    day: String?,
    liveBpm: Double?,
    liveTempF: Double?,
): List<VitalBaselineItem> {
    val hrvSeries = filterSeriesUpTo(summary.nightlySeries { n -> n.hrvMs?.takeIf { it > 0.0 && it <= 300.0 } }, day)
    val rhrSeries = filterSeriesUpTo(summary.nightlySeries { n -> n.rhr?.takeIf { it in 25.0..160.0 } }, day)
    val tempSeries = filterSeriesUpTo(
        summary.nightlySeries { n -> n.skinTemp?.takeIf { it in 25.0..42.0 }?.let(Units::cToF) },
        day,
    )
    val spo2Series = filterSeriesUpTo(summary.nightlySeries { n -> n.spo2Mean?.takeIf { it in 70.0..100.0 } }, day)
    val respSeries = filterSeriesUpTo(summary.nightlySeries { n -> n.breathRate?.takeIf { it in 5.0..40.0 } }, day)

    return listOf(
        buildSingleVitalBaseline(
            id = "hrv",
            vitalKind = VitalKind.HRV,
            title = "Nightly HRV",
            unit = "ms",
            decimals = 0,
            series = hrvSeries,
            higherIsBetter = true,
            tolerance = 2.0,
            liveFallback = null,
        ),
        buildSingleVitalBaseline(
            id = "rhr",
            vitalKind = VitalKind.HEART_RATE,
            title = "Resting HR",
            unit = "bpm",
            decimals = 0,
            series = rhrSeries,
            higherIsBetter = false,
            tolerance = 1.0,
            liveFallback = liveBpm,
        ),
        buildSingleVitalBaseline(
            id = "temp",
            vitalKind = VitalKind.TEMP,
            title = "Skin Temp",
            unit = "°F",
            decimals = 1,
            series = tempSeries,
            higherIsBetter = false,
            tolerance = 0.3,
            liveFallback = liveTempF,
        ),
        buildSingleVitalBaseline(
            id = "spo2",
            vitalKind = VitalKind.OXYGEN,
            title = "Blood O2",
            unit = "%",
            decimals = 1,
            series = spo2Series,
            higherIsBetter = true,
            tolerance = 0.5,
            liveFallback = null,
        ),
        buildSingleVitalBaseline(
            id = "resp",
            vitalKind = null,
            title = "Resp Rate",
            unit = "br/m",
            decimals = 1,
            series = respSeries,
            higherIsBetter = false,
            tolerance = 0.4,
            liveFallback = null,
        ),
    )
}

private fun filterSeriesUpTo(series: List<DatedVital>, day: String?): List<DatedVital> =
    if (day == null) series.filter { it.value.isFinite() }
    else series.filter { it.value.isFinite() && it.date <= day }

private fun buildSingleVitalBaseline(
    id: String,
    vitalKind: VitalKind?,
    title: String,
    unit: String,
    decimals: Int,
    series: List<DatedVital>,
    higherIsBetter: Boolean,
    tolerance: Double,
    liveFallback: Double?,
): VitalBaselineItem {
    val latestNight = series.lastOrNull()?.value
    val usingLiveFallback = latestNight == null && liveFallback != null && liveFallback.isFinite()
    val latest = latestNight ?: if (usingLiveFallback) liveFallback else null
    val latestText = latest?.let { formatFixed(it, decimals) } ?: "N/A"
    val series14 = series.takeLast(14).map { it.value }

    val calibrated = series.size >= 3
    if (!calibrated) {
        val rangeText = when {
            usingLiveFallback -> "Live reading (calibrating)"
            series.isNotEmpty() -> "Calibrating (${series.size}/3 nights)"
            else -> "After your first night"
        }
        return VitalBaselineItem(
            id = id,
            vitalKind = vitalKind,
            title = title,
            unit = unit,
            decimals = decimals,
            latestValue = latest,
            latestText = latestText,
            typicalLow = null,
            typicalHigh = null,
            outerLow = null,
            outerHigh = null,
            rangeText = rangeText,
            isOutlier = false,
            outlierDirection = null,
            calibrated = false,
            sampleNights = series.size,
            series14d = series14,
            baselineMedian = null,
            higherIsBetter = higherIsBetter,
        )
    }

    // Causal prior baseline pool when >= 4 nights exist so an outlier night does not drag its own corridor.
    val priorVals = if (series.size >= 4) {
        series.dropLast(1).takeLast(60).map { it.value }.sorted()
    } else {
        series.map { it.value }.sorted()
    }
    val p10 = quantileR7(priorVals, 0.10)!!
    val p25 = quantileR7(priorVals, 0.25)!!
    val p50 = quantileR7(priorVals, 0.50)!!
    val p75 = quantileR7(priorVals, 0.75)!!
    val p90 = quantileR7(priorVals, 0.90)!!

    val isOutlier: Boolean
    val direction: String?
    if (latest != null) {
        if (higherIsBetter) {
            if (latest < p25 - tolerance) {
                isOutlier = true
                direction = "Low"
            } else {
                isOutlier = false
                direction = null
            }
        } else {
            if (latest > p75 + tolerance) {
                isOutlier = true
                direction = "High"
            } else {
                isOutlier = false
                direction = null
            }
        }
    } else {
        isOutlier = false
        direction = null
    }

    val lowStr = formatFixed(p25, decimals)
    val highStr = formatFixed(p75, decimals)
    val rangeText = when {
        isOutlier && direction != null -> "$direction vs $lowStr to $highStr $unit"
        else -> "Inside $lowStr to $highStr $unit"
    }

    return VitalBaselineItem(
        id = id,
        vitalKind = vitalKind,
        title = title,
        unit = unit,
        decimals = decimals,
        latestValue = latest,
        latestText = latestText,
        typicalLow = p25,
        typicalHigh = p75,
        outerLow = p10,
        outerHigh = p90,
        rangeText = rangeText,
        isOutlier = isOutlier,
        outlierDirection = direction,
        calibrated = true,
        sampleNights = series.size,
        series14d = series14,
        baselineMedian = p50,
        higherIsBetter = higherIsBetter,
    )
}

// 6. Contextual Daily Focus Hero (Priority 1 -> 2 -> 3 -> 4)

private fun buildDailyFocusHero(
    hasAnyData: Boolean,
    nowHour: Int,
    activeSymptoms: IllnessResult?,
    readiness: PillarScoreModel,
    sleepArch: SleepArchitectureModel,
    timeline: DaytimeTimelineModel,
    activitySummary: ActivitySummaryModel,
    vitals: List<VitalBaselineItem>,
): DailyFocusHero {
    // Priority 1: Active symptom signs
    if (activeSymptoms != null && (activeSymptoms.trafficLight == "MAJOR_SIGNS" || activeSymptoms.trafficLight == "MINOR_SIGNS")) {
        val major = activeSymptoms.trafficLight == "MAJOR_SIGNS"
        val flagged = activeSymptoms.biomarkers.filter { it.indicatesSymptoms }
        val highlights = flagged.take(3).map { b ->
            humanBiomarkerName(b.type) to (b.reason?.lowercase(Locale.US)?.replaceFirstChar { it.uppercaseChar() } ?: "Shifted")
        }
        return DailyFocusHero(
            tag = if (major) "BODY STRAIN ALERT" else "EARLY STRAIN WATCH",
            title = if (major) "Your vitals show major signs of strain" else "Your vitals show minor signs of strain",
            body = formatSymptomSummary(activeSymptoms),
            ctaLabel = "Inspect vitals",
            tone = if (major) FocusTone.ALERT else FocusTone.CAUTION,
            actionKind = FocusActionKind.OPEN_VITALS,
            highlights = highlights,
        )
    }

    // Priority 2: Morning brief when overnight sleep exists
    if (nowHour < 11 && sleepArch.hasNight) {
        val sleepDur = (sleepArch.asleepMin?.let { it / 60.0 } ?: sleepArch.inBedHours)?.let(::formatHoursShort)
        val effStr = sleepArch.efficiencyPct?.let { "${it.roundToInt()}%" }
        val hrvStr = sleepArch.meanHrvMs?.let { "${it.roundToInt()} ms" }
        val highlights = buildList {
            if (sleepDur != null) add("Sleep" to sleepDur)
            if (effStr != null) add("Efficiency" to effStr)
            if (hrvStr != null) add("HRV" to hrvStr)
        }
        val title = when (readiness.dayTypeLabel) {
            "Push" -> "Ready to push today"
            "Normal" -> "Steady baseline for your day"
            "Easy" -> "Favor lighter movement today"
            "Rest" -> "Give your body extra rest today"
            else -> "Your overnight summary is ready"
        }
        val body = buildString {
            if (sleepDur != null) append("You logged $sleepDur of sleep")
            if (effStr != null) append(" at $effStr efficiency")
            if (sleepDur != null) append(". ")
            if (readiness.dayTypeGuidance != null) {
                append(readiness.dayTypeGuidance)
            } else if (hrvStr != null) {
                append("Overnight HRV averaged $hrvStr.")
            } else {
                append("Open your readiness view to review every contributor.")
            }
        }.trim()
        val tone = when (readiness.tier) {
            ScoreTier.OPTIMAL -> FocusTone.POSITIVE
            ScoreTier.PAY_ATTENTION -> FocusTone.CAUTION
            else -> FocusTone.CALM
        }
        return DailyFocusHero(
            tag = "MORNING BRIEF",
            title = title,
            body = body,
            ctaLabel = if (readiness.score != null) "Open readiness" else "Inspect sleep",
            tone = tone,
            actionKind = if (readiness.score != null) FocusActionKind.OPEN_READINESS else FocusActionKind.OPEN_SLEEP,
            highlights = highlights,
        )
    }

    // Priority 3: Daytime / Evening live heart and autonomic balance brief
    if (hasAnyData) {
        val bpm = timeline.latestBpm
        val minBpm = timeline.minBpm
        val maxBpm = timeline.maxBpm
        val steps = activitySummary.steps
        val activeCal = activitySummary.activeKcal

        val highlights = buildList {
            if (bpm != null) add("Live HR" to "${bpm.roundToInt()} bpm")
            if (steps != null) add("Steps" to formatStepsCount(steps))
            if (timeline.restorativeMin > 0) add("Restorative" to formatMinutesShort(timeline.restorativeMin.toDouble()))
            else if (activeCal != null) add("Active" to Units.fmtCal(activeCal))
        }.take(3)

        val outlierVitals = vitals.filter { it.isOutlier }
        val title = when {
            outlierVitals.isNotEmpty() -> "${outlierVitals.first().title} sits outside your typical band"
            bpm != null -> "Heart rate at ${bpm.roundToInt()} bpm"
            steps != null -> "${formatStepsCount(steps)} steps logged today"
            else -> "Your daily telemetry is updating"
        }
        val body = buildString {
            if (minBpm != null && maxBpm != null) {
                append("Today's pulse spans ${minBpm.roundToInt()} to ${maxBpm.roundToInt()} bpm. ")
            }
            if (timeline.restorativeMin > 0 || timeline.elevatedMin > 0) {
                append("Estimated ${formatMinutesShort(timeline.restorativeMin.toDouble())} restorative and ${formatMinutesShort(timeline.elevatedMin.toDouble())} elevated time.")
            } else if (steps != null) {
                append("You have logged ${formatStepsCount(steps)} steps so far today.")
            } else {
                append("Sync your ring anytime to refresh your 24 hour heart rate and activity timeline.")
            }
        }.trim()

        val tone = if (outlierVitals.isNotEmpty()) FocusTone.CAUTION else FocusTone.CALM
        val actionKind = when {
            outlierVitals.isNotEmpty() -> FocusActionKind.OPEN_VITALS
            steps != null || activitySummary.moderatePlusMin > 0 -> FocusActionKind.OPEN_ACTIVITY
            else -> FocusActionKind.OPEN_READINESS
        }
        val ctaLabel = when (actionKind) {
            FocusActionKind.OPEN_VITALS -> "Review vitals"
            FocusActionKind.OPEN_ACTIVITY -> "Open activity"
            else -> "Open readiness"
        }
        return DailyFocusHero(
            tag = "AUTONOMIC BALANCE",
            title = title,
            body = body,
            ctaLabel = ctaLabel,
            tone = tone,
            actionKind = actionKind,
            highlights = highlights,
        )
    }

    // Priority 4: Fresh install / pre-sync onboarding
    return DailyFocusHero(
        tag = "GET STARTED",
        title = "Connect your ring to begin",
        body = "Sync your ring to view your score rings, 24 hour heart rate timeline, sleep architecture, and personal baselines on your device.",
        ctaLabel = "Open ring sync",
        tone = FocusTone.SETUP,
        actionKind = FocusActionKind.OPEN_SYNC,
        highlights = emptyList(),
    )
}

// Helper utilities (strictly pure JVM, zero em/en/double dashes)

private fun unavailableContributor(id: String, label: String, detail: String): ContributorMetric =
    ContributorMetric(
        id = id,
        label = label,
        valueText = "N/A",
        score = null,
        tier = ScoreTier.CALIBRATING,
        detail = detail,
        available = false,
    )

private fun weightedCompositeScore(items: List<Pair<ContributorMetric, Double>>): Int? {
    var weightSum = 0.0
    var weightedTotal = 0.0
    for ((metric, weight) in items) {
        val s = metric.score ?: continue
        if (!metric.available || weight <= 0.0) continue
        weightSum += weight
        weightedTotal += s.toDouble() * weight
    }
    if (weightSum <= 0.0) return null
    val result = weightedTotal / weightSum
    return if (result.isFinite()) result.roundToInt().coerceIn(0, 100) else null
}

private fun scoreSleepDurationRatio(ratio: Double): Int {
    if (!ratio.isFinite() || ratio <= 0.0) return 35
    return when {
        ratio >= 1.0 -> 96
        ratio >= 0.90 -> lerpInt(ratio, 0.90, 1.0, 86, 96)
        ratio >= 0.80 -> lerpInt(ratio, 0.80, 0.90, 72, 86)
        ratio >= 0.65 -> lerpInt(ratio, 0.65, 0.80, 52, 72)
        else -> lerpInt(max(0.35, ratio), 0.35, 0.65, 32, 52)
    }
}

private fun scoreStageBand(value: Double, optLow: Double, optHigh: Double, floorVal: Double, ceilVal: Double): Int {
    if (!value.isFinite()) return 60
    return when {
        value in optLow..optHigh -> 94
        value < optLow -> lerpInt(max(floorVal, value), floorVal, optLow, 48, 92)
        else -> lerpInt(min(ceilVal, value), optHigh, ceilVal, 92, 72)
    }
}

private fun computeBedtimeDiffFromMedianMin(summary: Summary, night: NightRow?, day: String?): Double? {
    val curStart = parseHmHour(night?.start) ?: return null
    val curUnwrapped = if (curStart < 12.0) curStart + 24.0 else curStart
    val priorStarts = summary.nights
        .asSequence()
        .filter { n ->
            val dur = n.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
            if (dur < 3.0) return@filter false
            val wake = summary.wakeYmd(n) ?: n.ymd ?: return@filter false
            day == null || wake < day
        }
        .sortedBy { summary.wakeYmd(it) ?: it.ymd ?: "" }
        .toList()
        .takeLast(14)
        .mapNotNull { n ->
            parseHmHour(n.start)?.let { h -> if (h < 12.0) h + 24.0 else h }
        }
    if (priorStarts.size < 3) return null
    val med = medianOf(priorStarts) ?: return null
    return (curUnwrapped - med) * 60.0
}

private fun formatSymptomSummary(symptoms: IllnessResult?): String {
    if (symptoms == null || !symptoms.available) {
        return "Symptom Radar checks overnight temperature, breathing, resting HR, and HRV once enough nights are recorded."
    }
    val flagged = symptoms.biomarkers.filter { it.indicatesSymptoms }
    return when (symptoms.trafficLight) {
        "MAJOR_SIGNS" -> {
            val names = flagged.map { humanBiomarkerName(it.type) }.distinct()
            if (names.isNotEmpty()) {
                "${names.joinToString(", ")} shifted well outside your usual range. Plan lighter activity and extra recovery."
            } else {
                "Multiple overnight signals shifted outside your typical range. Consider prioritizing rest today."
            }
        }
        "MINOR_SIGNS" -> {
            val names = flagged.map { humanBiomarkerName(it.type) }.distinct()
            if (names.isNotEmpty()) {
                "${names.joinToString(", ")} showed a mild shift from your personal baseline. Monitor how you feel today."
            } else {
                "Your overnight signals showed a mild shift from baseline. Keep an eye on recovery today."
            }
        }
        else -> "All tracked overnight signals sit within your personal typical range."
    }
}

private fun humanBiomarkerName(type: String): String = when (type) {
    "AverageBreath" -> "Breathing rate"
    "LowestHeartRate" -> "Resting heart rate"
    "AverageHrv" -> "Nightly HRV"
    "TemperatureDeviation" -> "Skin temperature"
    else -> type
}

private fun binCenterBpm(bin: HourlyHrBin): Double? {
    bin.median?.takeIf { it.isFinite() && it in 25.0..240.0 }?.let { return it }
    val lo = bin.min?.takeIf { it.isFinite() && it in 25.0..240.0 }
        ?: bin.low?.takeIf { it.isFinite() && it in 25.0..240.0 }
    val hi = bin.max?.takeIf { it.isFinite() && it in 25.0..240.0 }
        ?: bin.high?.takeIf { it.isFinite() && it in 25.0..240.0 }
    return when {
        lo != null && hi != null -> (lo + hi) / 2.0
        lo != null -> lo
        hi != null -> hi
        else -> null
    }
}

internal fun parseIsoDay(raw: String?): LocalDate? {
    val trimmed = raw?.trim()
    if (trimmed.isNullOrEmpty()) return null
    return try {
        LocalDate.parse(trimmed)
    } catch (_: DateTimeParseException) {
        null
    }
}

internal fun parseHmHour(hm: String?): Double? {
    val raw = hm?.trim() ?: return null
    val parts = raw.split(":")
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h + m / 60.0
}

private fun interpolateNightClock(startHm: String?, endHm: String?, fraction: Double): String? {
    val s = parseHmHour(startHm) ?: return null
    val e = parseHmHour(endHm) ?: return null
    val endUnwrapped = if (e <= s) e + 24.0 else e
    val span = max(0.1, endUnwrapped - s)
    val hour = (s + span * fraction.coerceIn(0.0, 1.0)) % 24.0
    return formatClockFromHours(hour)
}

internal fun formatClockFromHours(hourFrac: Double): String {
    if (!hourFrac.isFinite()) return "00:00"
    val totalMin = Math.floorMod(Math.round(hourFrac * 60.0), 1440L).toInt()
    return String.format(Locale.US, "%02d:%02d", totalMin / 60, totalMin % 60)
}

internal fun formatHoursShort(hours: Double): String {
    if (!hours.isFinite() || hours <= 0.0) return "N/A"
    val totalMin = Math.round(hours * 60.0)
    return "${totalMin / 60L}h ${String.format(Locale.US, "%02d", totalMin % 60L)}m"
}

internal fun formatMinutesShort(minutes: Double): String {
    if (!minutes.isFinite() || minutes < 0.0) return "N/A"
    val total = Math.round(minutes)
    return if (total >= 60L) {
        "${total / 60L}h ${String.format(Locale.US, "%02d", total % 60L)}m"
    } else {
        "${total}m"
    }
}

internal fun formatStepsCount(steps: Double): String {
    if (!steps.isFinite() || steps < 0.0) return "N/A"
    return String.format(Locale.US, "%,d", Math.round(steps))
}

private fun formatFixed(value: Double, decimals: Int): String {
    if (!value.isFinite()) return "N/A"
    return if (decimals > 0) String.format(Locale.US, "%.${decimals}f", value)
    else "${Math.round(value)}"
}

private fun formatTempF(celsius: Double): String =
    String.format(Locale.US, "%.1f°F", Units.cToF(celsius))

private fun formatSignedDeltaF(deltaCelsius: Double): String {
    val df = Units.deltaCToF(deltaCelsius)
    val normalized = if (abs(df) < 0.05) 0.0 else df
    val sign = if (normalized >= 0.0) "+" else "-"
    return "$sign${String.format(Locale.US, "%.1f", abs(normalized))}°F"
}

private fun medianOf(values: List<Double>): Double? {
    val finite = values.filter { it.isFinite() }.sorted()
    if (finite.isEmpty()) return null
    val mid = finite.size / 2
    return if (finite.size % 2 == 0) finite[mid - 1] * 0.5 + finite[mid] * 0.5 else finite[mid]
}

private fun quantileR7(sorted: List<Double>, p: Double): Double? {
    if (sorted.isEmpty()) return null
    if (sorted.size == 1) return sorted[0]
    val idx = p.coerceIn(0.0, 1.0) * (sorted.size - 1)
    val lo = floor(idx).toInt().coerceIn(0, sorted.lastIndex)
    val hi = ceil(idx).toInt().coerceIn(0, sorted.lastIndex)
    if (lo == hi) return sorted[lo]
    val frac = idx - lo
    val interp = sorted[lo] * (1.0 - frac) + sorted[hi] * frac
    return if (interp.isFinite()) interp else sorted[lo]
}

private fun lerpDouble(x: Double, x0: Double, x1: Double, y0: Double, y1: Double): Double {
    if (abs(x1 - x0) <= 1e-9) return y0
    val t = ((x - x0) / (x1 - x0)).coerceIn(0.0, 1.0)
    return y0 + (y1 - y0) * t
}

private fun lerpInt(x: Double, x0: Double, x1: Double, y0: Int, y1: Int): Int =
    lerpDouble(x, x0, x1, y0.toDouble(), y1.toDouble()).roundToInt().coerceIn(0, 100)
