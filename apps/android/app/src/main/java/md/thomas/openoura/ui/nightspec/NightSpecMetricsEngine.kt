package md.thomas.openoura.ui.nightspec

import md.thomas.openoura.aggregations.HourlyHrPayload
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.body.computeLiveSkinTemp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.cards.heart.TimedHrSample
import md.thomas.openoura.cards.heart.extractQualityHrSamples
import md.thomas.openoura.cards.recovery.OPEN_READINESS_MIN_NIGHTS
import md.thomas.openoura.cards.recovery.OpenReadinessSummary
import md.thomas.openoura.cards.recovery.computeOpenReadiness
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Sleep
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val SYMPTOM_CALIBRATION_DAYS = 14
private const val RESILIENCE_CALIBRATION_DAYS = 14
private const val STRESS_CALIBRATION_DAYS = 5
private const val SLEEP_DEBT_CALIBRATION_DAYS = 5
private const val SLEEP_REGULARITY_CALIBRATION_DAYS = 7
private const val CVA_CALIBRATION_DAYS = 14

/**
 * Pure JVM analytics engine for Night Spec screens.
 *
 * Contains zero Android or Compose imports so every contributor score, calibration state,
 * physiological chart model, and typical-range band runs deterministically under plain JVM unit tests.
 */
fun buildNightSpecSnapshot(
    ctx: CardContext,
    selectedDay: String? = null,
    nowHour: Int = 12,
    zone: ZoneId = ZoneId.systemDefault(),
): NightSpecSnapshot {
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

    val night = resolvedDay?.let { causalSummary.nightForDay(it) }
    val sleepDetail = buildSleepModel(resolvedDay, night)
    val activityDetail = buildActivityModel(causalSummary, resolvedDay)
    val daytimeHr = buildDaytimeHrModel(
        ctx = ctx,
        summary = causalSummary,
        hourly = hourly,
        hrSamples = hrSamples,
        day = resolvedDay,
        night = night,
        zone = zone,
    )
    val oxygenBreathing = buildOxygenBreathingModel(causalSummary, night)
    val temperature = buildTemperatureModel(causalSummary, night, liveTemp.latestF)

    val openReadiness = computeOpenReadiness(causalSummary)
    val readinessPillar = buildReadinessPillar(
        summary = causalSummary,
        openReadiness = openReadiness,
        night = night,
        sleepDetail = sleepDetail,
        oxygenBreathing = oxygenBreathing,
        temperature = temperature,
        liveBpm = daytimeHr.latestBpm,
    )
    val sleepPillar = buildSleepPillar(causalSummary, sleepDetail)
    val activityPillar = buildActivityPillar(causalSummary, activityDetail, readinessPillar.score)

    val symptomStress = buildSymptomStressModel(causalSummary, daytimeHr)
    val myHealth = buildMyHealthModel(causalSummary)
    val insightPages = buildInsightPages(
        summary = causalSummary,
        readiness = readinessPillar,
        sleepDetail = sleepDetail,
        activityDetail = activityDetail,
        myHealth = myHealth,
    )
    val timelineEvents = buildTimelineEvents(
        day = resolvedDay,
        summary = causalSummary,
        sleepDetail = sleepDetail,
        daytimeHr = daytimeHr,
        nowHour = nowHour.coerceIn(0, 23),
    )

    val hasAnyData = summary.nights.isNotEmpty() ||
        summary.activityProfile.isNotEmpty() ||
        summary.activityDaily.isNotEmpty() ||
        ctx.livePulse.totalEvents > 0L ||
        daytimeHr.latestBpm != null ||
        daytimeHr.sticks.isNotEmpty() ||
        liveTemp.latestF != null

    val batteryPct = summary.device?.batteryPct?.takeIf { it in 0..100 }
        ?: ctx.telemetry.batterySamples.lastOrNull()?.pct?.takeIf { it in 0..100 }
    val syncedHm = summary.device?.syncedHm?.takeIf { it.isNotBlank() }

    return NightSpecSnapshot(
        selectedDay = resolvedDay,
        availableDays = availableDays,
        readiness = readinessPillar,
        sleep = sleepPillar,
        activity = activityPillar,
        insightPages = insightPages,
        sleepDetail = sleepDetail,
        activityDetail = activityDetail,
        daytimeHr = daytimeHr,
        oxygenBreathing = oxygenBreathing,
        temperature = temperature,
        symptomStress = symptomStress,
        myHealth = myHealth,
        timelineEvents = timelineEvents,
        batteryPct = batteryPct,
        syncedHm = syncedHm,
        hasAnyData = hasAnyData,
    )
}

internal fun validScore1To100(raw: Double?): Int? {
    if (raw == null || !raw.isFinite()) return null
    val rounded = raw.roundToInt()
    if (rounded < 1) return null
    return rounded.coerceIn(1, 100)
}

internal fun calibrationStatus(haveDays: Int, needDays: Int): NightSpecCalibrationStatus {
    val safeNeed = max(1, needDays)
    val safeHave = haveDays.coerceAtLeast(0)
    val calibrated = safeHave >= safeNeed
    val shownDay = safeHave.coerceAtMost(safeNeed)
    val progress = (safeHave.toFloat() / safeNeed.toFloat()).coerceIn(0f, 1f)
    val label = if (calibrated) {
        "Calibrated ($safeHave d)"
    } else {
        "Calibrating (Day $shownDay of $safeNeed)"
    }
    return NightSpecCalibrationStatus(
        calibrated = calibrated,
        haveDays = safeHave,
        needDays = safeNeed,
        label = label,
        progress01 = progress,
    )
}

// ── 1. Readiness with exact 3 Contributor Groups (Recovery, Sleep, Body balance) ──────────────

private fun buildReadinessPillar(
    summary: Summary,
    openReadiness: OpenReadinessSummary,
    night: NightRow?,
    sleepDetail: NightSpecSleepModel,
    oxygenBreathing: NightSpecOxygenBreathingModel,
    temperature: NightSpecTemperatureModel,
    liveBpm: Double?,
): NightSpecPillarModel {
    val pairedNights = openReadiness.pairedNights
    val cal = calibrationStatus(pairedNights, OPEN_READINESS_MIN_NIGHTS)
    val compositeScore = if (cal.calibrated) validScore1To100(openReadiness.score) else null
    val tier = NightSpecScoreTier.fromScore(compositeScore)
    val factorById = openReadiness.factors.associateBy { it.id }

    // Group 1: Recovery (HRV balance, Resting heart rate, Time in recovery state)
    val hrvFactor = factorById["hrv"]
    val hrvMs = night?.hrvMs?.takeIf { it.isFinite() && it > 0.0 }
    val hrvScore = validScore1To100(hrvFactor?.subscore) ?: hrvMs?.let { scoreAgainstBaseline(summary.nightlySeries { n -> n.hrvMs }.map { it.value }, it, higherIsBetter = true) }
    val hrvContrib = makeContributor(
        id = "hrv_balance",
        label = "HRV balance",
        group = ReadinessContributorGroupKind.RECOVERY,
        valueText = hrvMs?.let { "${it.roundToInt()} ms" } ?: "Calibrating",
        rawScore = if (pairedNights >= 3) hrvScore else null,
        detail = "Recent nightly HRV compared against your personal rolling baseline.",
        available = hrvMs != null,
    )

    val rhrFactor = factorById["rhr"]
    val rhrBpm = night?.rhr?.takeIf { it.isFinite() && it in 25.0..180.0 }
    val rhrScore = validScore1To100(rhrFactor?.subscore) ?: rhrBpm?.let { scoreAgainstBaseline(summary.nightlySeries { n -> n.rhr }.map { it.value }, it, higherIsBetter = false) }
    val rhrValueText = when {
        rhrBpm != null -> "${rhrBpm.roundToInt()} bpm"
        liveBpm != null && liveBpm.isFinite() -> "${liveBpm.roundToInt()} bpm live"
        else -> "Calibrating"
    }
    val rhrContrib = makeContributor(
        id = "resting_heart_rate",
        label = "Resting heart rate",
        group = ReadinessContributorGroupKind.RECOVERY,
        valueText = rhrValueText,
        rawScore = if (pairedNights >= 3) rhrScore else null,
        detail = "Lowest overnight heart rate relative to your personal baseline.",
        available = rhrBpm != null,
    )

    val recoveryTimeScore = computeTimeInRecoveryStateScore(sleepDetail)
    val recoveryTimeText = computeTimeInRecoveryStateLabel(sleepDetail)
    val timeInRecoveryContrib = makeContributor(
        id = "time_in_recovery_state",
        label = "Time in recovery state",
        group = ReadinessContributorGroupKind.RECOVERY,
        valueText = recoveryTimeText,
        rawScore = recoveryTimeScore,
        detail = "Overnight sleep remaining after your heart rate reaches its settled plateau.",
        available = recoveryTimeScore != null,
    )

    // Group 2: Sleep (Total sleep, Restorative sleep, Time awake, Sleep fragmentation)
    val asleepHours = sleepDetail.asleepMin?.let { it / 60.0 } ?: sleepDetail.inBedHours
    val needHours = summary.sleepDebt?.needH?.takeIf { it.isFinite() && it in 5.0..11.0 } ?: 7.8
    val totalSleepScore = asleepHours?.takeIf { it.isFinite() && it > 0.0 }?.let { h ->
        validScore1To100(((h / needHours) * 88.0).coerceIn(25.0, 100.0))
    }
    val totalSleepContrib = makeContributor(
        id = "total_sleep",
        label = "Total sleep",
        group = ReadinessContributorGroupKind.SLEEP,
        valueText = asleepHours?.let(::formatHoursHm) ?: "No sleep",
        rawScore = totalSleepScore,
        detail = "Actual time spent asleep across light, REM, and deep stages.",
        available = asleepHours != null,
    )

    val restorativePct = if (sleepDetail.deepPct != null && sleepDetail.remPct != null) {
        (sleepDetail.deepPct + sleepDetail.remPct).takeIf { it.isFinite() && it >= 0.0 }
    } else {
        null
    }
    val restorativeScore = restorativePct?.let { pct ->
        validScore1To100(((pct / 42.0) * 88.0).coerceIn(28.0, 100.0))
    }
    val restorativeContrib = makeContributor(
        id = "restorative_sleep",
        label = "Restorative sleep",
        group = ReadinessContributorGroupKind.SLEEP,
        valueText = restorativePct?.let { "${it.roundToInt()}%" } ?: "Needs stages",
        rawScore = restorativeScore,
        detail = "Combined share of deep and REM sleep overnight.",
        available = restorativePct != null,
    )

    val wasoMin = sleepDetail.wasoMin
    val timeAwakeScore = wasoMin?.takeIf { it.isFinite() && it >= 0.0 }?.let { m ->
        validScore1To100((98.0 - m * 0.75).coerceIn(20.0, 99.0))
    }
    val timeAwakeContrib = makeContributor(
        id = "time_awake",
        label = "Time awake",
        group = ReadinessContributorGroupKind.SLEEP,
        valueText = wasoMin?.let { "${it.roundToInt()} min" } ?: "Needs stages",
        rawScore = timeAwakeScore,
        detail = "Time spent awake after initially falling asleep (WASO).",
        available = wasoMin != null,
    )

    val fragIndex = sleepDetail.fragIndex
    val fragScore = fragIndex?.takeIf { it.isFinite() && it >= 0.0 }?.let { f ->
        validScore1To100((96.0 - f * 2.8).coerceIn(20.0, 98.0))
    }
    val sleepFragContrib = makeContributor(
        id = "sleep_fragmentation",
        label = "Sleep fragmentation",
        group = ReadinessContributorGroupKind.SLEEP,
        valueText = fragIndex?.let { String.format(Locale.US, "%.1f /h", it) } ?: "Needs stages",
        rawScore = fragScore,
        detail = "Frequency of brief awakenings and transitions to lighter sleep.",
        available = fragIndex != null,
    )

    // Group 3: Body balance (Body temperature, Respiratory rate, Nighttime breathing)
    val tempDevF = temperature.deviationF
    val tempScore = tempDevF?.takeIf { it.isFinite() && temperature.calibrated }?.let { dev ->
        validScore1To100((95.0 - abs(dev) * 26.0).coerceIn(25.0, 98.0))
    }
    val tempValueText = when {
        tempDevF != null -> String.format(Locale.US, "%+.1f°F", tempDevF)
        temperature.latestSkinTempF != null -> String.format(Locale.US, "%.1f°F live", temperature.latestSkinTempF)
        else -> "Calibrating"
    }
    val tempContrib = makeContributor(
        id = "body_temperature",
        label = "Body temperature",
        group = ReadinessContributorGroupKind.BODY_BALANCE,
        valueText = tempValueText,
        rawScore = tempScore,
        detail = "Overnight skin temperature variation relative to your personal baseline.",
        available = tempDevF != null,
    )

    val respRate = oxygenBreathing.respiratoryRateBrMin
    val respSeries = oxygenBreathing.respSeries14d
    val respScore = if (respRate != null && respSeries.size >= 3) {
        val med = medianOf(respSeries) ?: respRate
        validScore1To100((95.0 - abs(respRate - med) * 18.0).coerceIn(30.0, 98.0))
    } else {
        null
    }
    val respContrib = makeContributor(
        id = "respiratory_rate",
        label = "Respiratory rate",
        group = ReadinessContributorGroupKind.BODY_BALANCE,
        valueText = respRate?.let { String.format(Locale.US, "%.1f /min", it) } ?: "Calibrating",
        rawScore = respScore,
        detail = "Average nocturnal breaths per minute compared against your baseline.",
        available = respRate != null,
    )

    val breathingScore = when (oxygenBreathing.breathingBand) {
        "Steady" -> 92
        "Mostly steady" -> 80
        "Varied" -> 64
        "Highly varied" -> 45
        else -> null
    }
    val breathingContrib = makeContributor(
        id = "nighttime_breathing",
        label = "Nighttime breathing",
        group = ReadinessContributorGroupKind.BODY_BALANCE,
        valueText = oxygenBreathing.breathingBand,
        rawScore = breathingScore,
        detail = "Overnight breathing steadiness; SpO2 uses an uncalibrated red/IR curve.",
        available = breathingScore != null,
    )

    val headline = if (compositeScore != null) {
        "$compositeScore · ${tier.label}"
    } else {
        cal.label
    }
    val subtitle = if (compositeScore != null) {
        openReadiness.dayType?.guidance ?: "Overnight recovery markers sit within your personal baseline."
    } else {
        "Wear your ring overnight to build your ${OPEN_READINESS_MIN_NIGHTS}-night personal recovery baseline ($pairedNights/${OPEN_READINESS_MIN_NIGHTS} nights)."
    }

    return NightSpecPillarModel(
        pillar = NightSpecPillar.READINESS,
        score = compositeScore,
        tier = tier,
        calibration = cal,
        headline = headline,
        subtitle = subtitle,
        contributors = listOf(
            hrvContrib,
            rhrContrib,
            timeInRecoveryContrib,
            totalSleepContrib,
            restorativeContrib,
            timeAwakeContrib,
            sleepFragContrib,
            tempContrib,
            respContrib,
            breathingContrib,
        ),
    )
}

// ── 2. Sleep Pillar & Detailed Hypnogram + Nightly Movements ─────────────────────────────────

private fun buildSleepModel(day: String?, night: NightRow?): NightSpecSleepModel {
    if (night == null) {
        return NightSpecSleepModel(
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
            fragIndex = null,
            deepMin = null,
            lightMin = null,
            remMin = null,
            wakeMin = null,
            deepPct = null,
            lightPct = null,
            remPct = null,
            wakePct = null,
            stages = emptyList(),
            hrSeries = emptyList(),
            lowestHrBpm = null,
            movementBars = emptyList(),
        )
    }

    val rawStages = night.stages?.filter { it in 1..4 }.orEmpty()
    val smoothedStages = if (rawStages.size > 1) Sleep.smooth(rawStages, 5) else emptyList()
    val inBedH = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
    val computedMetrics = if (smoothedStages.isNotEmpty() && inBedH != null) {
        Sleep.metrics(smoothedStages, inBedH * 3600.0)
    } else {
        null
    }

    val eff = night.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }
    val asleepMin = night.metrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 }
        ?: computedMetrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 }
        ?: if (inBedH != null && eff != null) inBedH * 60.0 * (eff / 100.0) else inBedH?.times(52.0)

    val deepPct = night.deepPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val lightPct = night.lightPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val remPct = night.remPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val wakePct = night.wakePct?.takeIf { it.isFinite() && it in 0.0..100.0 }

    val baseAsleep = asleepMin ?: (inBedH?.times(60.0))
    val deepMin = if (baseAsleep != null && deepPct != null) baseAsleep * (deepPct / 100.0) else null
    val lightMin = if (baseAsleep != null && lightPct != null) baseAsleep * (lightPct / 100.0) else null
    val remMin = if (baseAsleep != null && remPct != null) baseAsleep * (remPct / 100.0) else null
    val wakeMin = night.metrics?.wasoMin?.takeIf { it.isFinite() && it >= 0.0 }
        ?: computedMetrics?.wasoMin?.takeIf { it.isFinite() && it >= 0.0 }
        ?: if (inBedH != null && wakePct != null) inBedH * 60.0 * (wakePct / 100.0) else null

    val cleanHr = night.series?.hr?.filter { it.isFinite() && it in 25.0..200.0 }.orEmpty()
    val lowestHr = night.rhr?.takeIf { it.isFinite() && it in 25.0..180.0 } ?: cleanHr.minOrNull()

    val rawMotion = night.series?.motion?.filter { it.isFinite() && it >= 0.0 }.orEmpty()
    val movementBars = when {
        rawMotion.isNotEmpty() -> downsampleList(rawMotion, 48).map { m ->
            when {
                m >= 10.0 -> NightSpecMovementLevel.ACTIVE
                m >= 4.0 -> NightSpecMovementLevel.TOSSING
                m >= 1.2 -> NightSpecMovementLevel.RESTLESS
                else -> NightSpecMovementLevel.MOTIONLESS
            }
        }
        smoothedStages.isNotEmpty() -> downsampleStages(smoothedStages, 48).map { s ->
            when (s) {
                4 -> NightSpecMovementLevel.ACTIVE
                2 -> NightSpecMovementLevel.RESTLESS
                else -> NightSpecMovementLevel.MOTIONLESS
            }
        }
        else -> emptyList()
    }

    return NightSpecSleepModel(
        day = day,
        hasNight = true,
        startHm = night.start,
        endHm = night.end,
        inBedHours = inBedH,
        asleepMin = asleepMin,
        efficiencyPct = eff,
        solMin = night.metrics?.solMin?.takeIf { it.isFinite() && it >= 0.0 } ?: computedMetrics?.solMin,
        wasoMin = night.metrics?.wasoMin?.takeIf { it.isFinite() && it >= 0.0 } ?: computedMetrics?.wasoMin,
        awakenings = night.metrics?.awakenings ?: computedMetrics?.awakenings,
        fragIndex = night.metrics?.fragIndex?.takeIf { it.isFinite() && it >= 0.0 } ?: computedMetrics?.fragIndex,
        deepMin = deepMin,
        lightMin = lightMin,
        remMin = remMin,
        wakeMin = wakeMin,
        deepPct = deepPct,
        lightPct = lightPct,
        remPct = remPct,
        wakePct = wakePct,
        stages = downsampleStages(smoothedStages, 180),
        hrSeries = downsampleList(cleanHr, 64),
        lowestHrBpm = lowestHr,
        movementBars = movementBars,
    )
}

private fun buildSleepPillar(
    summary: Summary,
    sleepDetail: NightSpecSleepModel,
): NightSpecPillarModel {
    val nightsHave = summary.nights.size
    val cal = calibrationStatus(if (sleepDetail.hasNight) max(1, nightsHave) else 0, 1)
    if (!sleepDetail.hasNight) {
        return NightSpecPillarModel(
            pillar = NightSpecPillar.SLEEP,
            score = null,
            tier = NightSpecScoreTier.CALIBRATING,
            calibration = cal,
            headline = "No sleep data",
            subtitle = "Wear your ring to bed with sufficient battery charge to record overnight sleep.",
            contributors = emptyList(),
        )
    }

    val asleepH = sleepDetail.asleepMin?.div(60.0) ?: sleepDetail.inBedHours
    val totalScore = asleepH?.let { validScore1To100(((it / 7.8) * 88.0).coerceIn(25.0, 100.0)) }
    val effScore = sleepDetail.efficiencyPct?.let { validScore1To100(((it - 55.0) * 2.2).coerceIn(20.0, 100.0)) }
    val deepScore = sleepDetail.deepPct?.let { validScore1To100(((it / 18.0) * 86.0).coerceIn(25.0, 100.0)) }
    val remScore = sleepDetail.remPct?.let { validScore1To100(((it / 22.0) * 86.0).coerceIn(25.0, 100.0)) }
    val latencyScore = sleepDetail.solMin?.let { sol ->
        val dist = abs(sol - 14.0)
        validScore1To100((96.0 - dist * 1.4).coerceIn(30.0, 99.0))
    }
    val restfulnessScore = sleepDetail.fragIndex?.let { f ->
        validScore1To100((96.0 - f * 2.6).coerceIn(25.0, 98.0))
    }

    val contributors = listOf(
        makeContributor("total_sleep", "Total sleep", null, asleepH?.let(::formatHoursHm) ?: "n/a", totalScore, "Total duration spent asleep.", asleepH != null),
        makeContributor("efficiency", "Efficiency", null, sleepDetail.efficiencyPct?.let { "${it.roundToInt()}%" } ?: "n/a", effScore, "Percentage of time in bed spent asleep (85% benchmark).", sleepDetail.efficiencyPct != null),
        makeContributor("restfulness", "Restfulness", null, sleepDetail.awakenings?.let { "$it wake-ups" } ?: "Needs stages", restfulnessScore, "Nightly continuity and movement stillness.", restfulnessScore != null),
        makeContributor("rem_sleep", "REM sleep", null, sleepDetail.remPct?.let { "${it.roundToInt()}%" } ?: "Needs stages", remScore, "Rapid eye movement stage share.", remScore != null),
        makeContributor("deep_sleep", "Deep sleep", null, sleepDetail.deepPct?.let { "${it.roundToInt()}%" } ?: "Needs stages", deepScore, "Slow-wave restorative stage share.", deepScore != null),
        makeContributor("latency", "Latency", null, sleepDetail.solMin?.let { "${it.roundToInt()} min" } ?: "Needs stages", latencyScore, "Minutes from bedtime to sleep onset.", latencyScore != null),
    )

    val availableScores = contributors.mapNotNull { it.score }
    val composite = if (availableScores.isNotEmpty()) {
        validScore1To100(availableScores.average())
    } else {
        null
    }
    val tier = NightSpecScoreTier.fromScore(composite)
    val headline = composite?.let { "$it · ${tier.label}" } ?: "Calibrating"
    val durLabel = asleepH?.let(::formatHoursHm) ?: "Sleep recorded"
    val windowLabel = if (sleepDetail.startHm != null && sleepDetail.endHm != null) {
        " (${sleepDetail.startHm} to ${sleepDetail.endHm})"
    } else {
        ""
    }

    return NightSpecPillarModel(
        pillar = NightSpecPillar.SLEEP,
        score = composite,
        tier = tier,
        calibration = cal,
        headline = headline,
        subtitle = "Time asleep $durLabel$windowLabel.",
        contributors = contributors,
    )
}

// ── 3. Activity Pillar & 96-Bucket Intensity + Strict Step Honesty ───────────────────────────

private fun buildActivityModel(summary: Summary, day: String?): NightSpecActivityModel {
    val daily = day?.let { summary.activityDaily[it] }
    val rawProfile = day?.let { summary.activityProfile[it] }.orEmpty()
    val buckets96 = normalizeBuckets96(rawProfile)
    val hasRawProfile = rawProfile.any { it.isFinite() && it > 0.0 }

    val activeKcal = daily?.activeKcal?.takeIf { it.isFinite() && it >= 0.0 }
    val totalKcal = daily?.totalKcal?.takeIf { it.isFinite() && it >= 0.0 }
    val distanceM = daily?.distanceM?.takeIf { it.isFinite() && it >= 0.0 }
    val rawSteps = daily?.steps?.takeIf { it.isFinite() && it > 0.0 }

    val baseGoal = estimateDailyActivityGoalKcal(summary.profile)
    val goalCompletionPct = activeKcal?.let { ((it / baseGoal) * 100.0).roundToInt().coerceAtLeast(0) }

    // 96 x 15-min MET-above-rest buckets -> phase durations
    var inactiveBuckets = 0
    var lowBuckets = 0
    var mediumBuckets = 0
    var highBuckets = 0
    if (hasRawProfile) {
        for (v in buckets96) {
            when {
                v >= 5.0 -> highBuckets++
                v >= 2.0 -> mediumBuckets++
                v >= 0.5 -> lowBuckets++
                else -> inactiveBuckets++
            }
        }
    }

    val stepsUncalibrated = true
    val stepsHonestyBadge = if (rawSteps == null) {
        "Uncalibrated / Raw Step Features Recorded"
    } else {
        "Uncalibrated Step Proxy"
    }
    val stepsHonestyDetail = if (rawSteps == null) {
        if (hasRawProfile) {
            "96-slot accelerometer MET intensity features are recorded, without fabricating unverified step totals."
        } else {
            "No calibrated pedometer count is present for this day."
        }
    } else {
        "Estimated from ring motion features rather than a hardware-calibrated Gen 5 step counter."
    }

    val sessions = if (day != null) summary.workoutsOn(day) else emptyList()
    val sessionLabels = sessions.map { w ->
        val cleanName = w.label.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        "$cleanName · ${w.durationMin}m (${w.startHM})"
    }

    return NightSpecActivityModel(
        day = day,
        activeKcal = activeKcal,
        totalKcal = totalKcal,
        goalKcal = baseGoal,
        goalCompletionPct = goalCompletionPct,
        distanceM = distanceM,
        steps = rawSteps,
        stepsUncalibrated = stepsUncalibrated,
        stepsHonestyBadge = stepsHonestyBadge,
        stepsHonestyDetail = stepsHonestyDetail,
        inactiveMin = inactiveBuckets * 15,
        lowMin = lowBuckets * 15,
        mediumMin = mediumBuckets * 15,
        highMin = highBuckets * 15,
        buckets96 = if (hasRawProfile) buckets96 else emptyList(),
        workoutsCount = sessions.size,
        workoutSummaries = sessionLabels,
    )
}

private fun buildActivityPillar(
    summary: Summary,
    activityDetail: NightSpecActivityModel,
    readinessScore: Int?,
): NightSpecPillarModel {
    val activeDaysCount = max(summary.activityDaily.size, summary.activityProfile.size)
    val hasTodayActivity = activityDetail.activeKcal != null || activityDetail.buckets96.isNotEmpty()
    val cal = calibrationStatus(if (hasTodayActivity) max(1, activeDaysCount) else 0, 1)

    if (!hasTodayActivity) {
        return NightSpecPillarModel(
            pillar = NightSpecPillar.ACTIVITY,
            score = null,
            tier = NightSpecScoreTier.CALIBRATING,
            calibration = cal,
            headline = "Calibrating",
            subtitle = "Wear your ring during waking hours to capture movement intensity and calorie burn.",
            contributors = emptyList(),
        )
    }

    val adjustedGoal = when {
        readinessScore != null && readinessScore >= 85 -> activityDetail.goalKcal * 1.12
        readinessScore != null && readinessScore < 65 -> activityDetail.goalKcal * 0.82
        else -> activityDetail.goalKcal
    }
    val burnScore = activityDetail.activeKcal?.let { kcal ->
        validScore1To100(((kcal / max(100.0, adjustedGoal)) * 86.0).coerceIn(25.0, 100.0))
    }
    val activeMin = activityDetail.mediumMin + activityDetail.highMin
    val moveScore = if (activityDetail.buckets96.isNotEmpty()) {
        validScore1To100((48.0 + activeMin * 0.85 + activityDetail.lowMin * 0.12).coerceIn(30.0, 100.0))
    } else {
        null
    }
    val stayActiveScore = if (activityDetail.buckets96.isNotEmpty()) {
        val wakingInactiveH = (activityDetail.inactiveMin / 60.0 - 8.0).coerceAtLeast(0.0)
        validScore1To100((96.0 - wakingInactiveH * 4.5).coerceIn(30.0, 98.0))
    } else {
        null
    }

    val recent7ActiveDays = summary.activityProfile.keys.take(7).size.coerceAtLeast(
        summary.activityDaily.keys.take(7).size
    )
    val freqScore = validScore1To100((45.0 + recent7ActiveDays * 7.5).coerceIn(35.0, 98.0))

    val contributors = listOf(
        makeContributor(
            id = "meet_daily_goals",
            label = "Meet daily goals",
            group = null,
            valueText = activityDetail.activeKcal?.let { "${it.roundToInt()} / ${adjustedGoal.roundToInt()} kcal" } ?: "Raw MET only",
            rawScore = burnScore,
            detail = "Active calorie progress toward your readiness-scaled daily target.",
            available = burnScore != null,
        ),
        makeContributor(
            id = "move_every_hour",
            label = "Move every hour",
            group = null,
            valueText = if (activityDetail.buckets96.isNotEmpty()) "${activeMin}m med+high" else "n/a",
            rawScore = moveScore,
            detail = "Moderate and vigorous movement phases across the 96 daily slots.",
            available = moveScore != null,
        ),
        makeContributor(
            id = "stay_active",
            label = "Stay active",
            group = null,
            valueText = if (activityDetail.buckets96.isNotEmpty()) "${activityDetail.lowMin}m low" else "n/a",
            rawScore = stayActiveScore,
            detail = "Balances light movement against prolonged waking sitting time.",
            available = stayActiveScore != null,
        ),
        makeContributor(
            id = "training_frequency",
            label = "Training frequency",
            group = null,
            valueText = "$recent7ActiveDays active d",
            rawScore = freqScore,
            detail = "Recorded movement consistency across the past 7 days.",
            available = true,
        ),
    )

    val scores = contributors.mapNotNull { it.score }
    val composite = if (scores.isNotEmpty()) validScore1To100(scores.average()) else null
    val tier = NightSpecScoreTier.fromScore(composite)
    val goalNote = when {
        readinessScore != null && readinessScore >= 85 -> "Today's activity goal is above baseline as your readiness is optimal."
        readinessScore != null && readinessScore < 65 -> "Today's activity goal is below baseline as your readiness is low."
        else -> "Your activity goal today is your baseline."
    }

    return NightSpecPillarModel(
        pillar = NightSpecPillar.ACTIVITY,
        score = composite,
        tier = tier,
        calibration = cal,
        headline = composite?.let { "$it · ${tier.label}" } ?: "Calibrating",
        subtitle = goalNote,
        contributors = contributors,
    )
}

// ── 4. Daytime Heart Rate & Restorative Time ─────────────────────────────────────────────────

private fun buildDaytimeHrModel(
    ctx: CardContext,
    summary: Summary,
    hourly: HourlyHrPayload?,
    hrSamples: List<TimedHrSample>,
    day: String?,
    night: NightRow?,
    zone: ZoneId,
): NightSpecDaytimeHrModel {
    val restingBaseline = night?.rhr?.takeIf { it.isFinite() && it in 25.0..120.0 }
        ?: summary.vitals.rhr.baseline?.takeIf { it.isFinite() && it in 25.0..120.0 }
        ?: 56.0
    val profile96 = day?.let { summary.activityProfile[it] }?.let(::normalizeBuckets96)

    val sleepEndHour = night?.end?.let(::parseClockHour)
    val sticks = ArrayList<NightSpecDaytimeHrStick>(48)

    val dayBins = if (day != null && hourly != null) {
        hourly.bins.filter { b ->
            val med = b.median
            b.ymd == day && med != null && med.isFinite() && med in 25.0..220.0
        }
    } else {
        emptyList()
    }

    if (dayBins.isNotEmpty()) {
        for ((idx, b) in dayBins.sortedBy { it.hour * 60 + it.minute }.withIndex()) {
            val med = b.median ?: continue
            val hFrac = (b.hour + b.minute / 60.0).coerceIn(0.0, 23.99)
            val minB = b.min?.takeIf { it.isFinite() && it in 25.0..220.0 } ?: med
            val maxB = b.max?.takeIf { it.isFinite() && it in 25.0..230.0 } ?: med
            val slot96 = ((hFrac / 24.0) * 96.0).toInt().coerceIn(0, 95)
            val metAbove = profile96?.getOrNull(slot96) ?: 0.0
            val isSleep = sleepEndHour != null && hFrac < sleepEndHour
            val isAct = !isSleep && (metAbove >= 2.0 || med >= restingBaseline + 32.0)
            val isRestorative = !isSleep && !isAct && metAbove < 0.45 && med <= restingBaseline + 10.0
            sticks.add(
                NightSpecDaytimeHrStick(
                    slotIndex = idx,
                    hourFraction = hFrac,
                    clockLabel = "%02d:%02d".format(b.hour.coerceIn(0, 23), b.minute.coerceIn(0, 59)),
                    minBpm = min(minB, med),
                    medianBpm = med,
                    maxBpm = max(maxB, med),
                    isRestorative = isRestorative,
                    isSleeping = isSleep,
                    isActive = isAct,
                )
            )
        }
    } else if (day != null) {
        // Group raw HR samples on the selected day into 30-min sticks.
        val byHalfHour = hrSamples
            .filter { it.bpm.isFinite() && it.bpm in 25.0..220.0 && it.unixSec != null && isValidEpochSec(it.unixSec) }
            .mapNotNull { s ->
                val zdt = safeInstantOfEpochSecond(s.unixSec!!).atZone(zone)
                if (zdt.toLocalDate().toString() != day) null else zdt to s.bpm
            }
            .groupBy { (zdt, _) -> zdt.hour * 2 + (if (zdt.minute >= 30) 1 else 0) }
        for (slot in byHalfHour.keys.sorted()) {
            val bpms = byHalfHour.getValue(slot).map { it.second }.sorted()
            val med = medianOf(bpms) ?: continue
            val hFrac = slot * 0.5
            val isSleep = sleepEndHour != null && hFrac < sleepEndHour
            val isRestorative = !isSleep && med <= restingBaseline + 10.0
            sticks.add(
                NightSpecDaytimeHrStick(
                    slotIndex = slot,
                    hourFraction = hFrac,
                    clockLabel = "%02d:%02d".format(slot / 2, (slot % 2) * 30),
                    minBpm = bpms.first(),
                    medianBpm = med,
                    maxBpm = bpms.last(),
                    isRestorative = isRestorative,
                    isSleeping = isSleep,
                    isActive = !isSleep && med >= restingBaseline + 32.0,
                )
            )
        }
    }

    val latestBpm = listOfNotNull(
        ctx.livePulse.latestBpm,
        hourly?.latest?.bpm,
        summary.vitals.hr?.latest,
        sticks.lastOrNull()?.medianBpm,
    ).firstOrNull { it.isFinite() && it in 25.0..220.0 }

    val latestUnix = ctx.livePulse.latestHrUnix ?: hourly?.latest?.unix ?: summary.vitals.hr?.atUnix
    val latestClock = when {
        latestUnix != null && isValidEpochSec(latestUnix) -> {
            val zdt = safeInstantOfEpochSecond(latestUnix).atZone(zone)
            "%02d:%02d".format(zdt.hour, zdt.minute)
        }
        sticks.isNotEmpty() -> sticks.last().clockLabel
        else -> null
    }

    val wakingSticks = sticks.filter { !it.isSleeping }
    val sleepingSticks = sticks.filter { it.isSleeping }
    val activeSticks = sticks.filter { it.isActive }
    val slotMinutes = if (sticks.size > 24) 15 else 60

    val sleepHrSeries = night?.series?.hr?.filter { it.isFinite() && it in 25.0..200.0 }.orEmpty()
    val sleepMin = sleepingSticks.minOfOrNull { it.minBpm } ?: sleepHrSeries.minOrNull() ?: night?.rhr?.takeIf { it.isFinite() }
    val sleepMax = sleepingSticks.maxOfOrNull { it.maxBpm } ?: sleepHrSeries.maxOrNull()

    val restorativeMin = wakingSticks.count { it.isRestorative } * slotMinutes
    val stressedMin = wakingSticks.count { !it.isActive && it.medianBpm >= restingBaseline + 20.0 } * slotMinutes

    return NightSpecDaytimeHrModel(
        latestBpm = latestBpm,
        latestClockLabel = latestClock,
        daytimeLowestAvgBpm = wakingSticks.minOfOrNull { it.medianBpm },
        sleepingMinBpm = sleepMin,
        sleepingMaxBpm = sleepMax,
        activityMinBpm = activeSticks.minOfOrNull { it.minBpm },
        activityMaxBpm = activeSticks.maxOfOrNull { it.maxBpm },
        restorativeMin = restorativeMin,
        stressedMin = stressedMin,
        sticks = sticks,
    )
}

// ── 5. Blood Oxygen & Breathing + Body Temperature (7-Stop Ramp) ─────────────────────────────

private fun buildOxygenBreathingModel(
    summary: Summary,
    night: NightRow?,
): NightSpecOxygenBreathingModel {
    val spo2Series = summary.nightlySeries { n -> n.spo2Mean?.takeIf { it in 70.0..100.0 } }
        .map { it.value }
        .takeLast(14)
    val respSeries = summary.nightlySeries { n -> n.breathRate?.takeIf { it in 5.0..40.0 } }
        .map { it.value }
        .takeLast(14)

    val latestSpo2 = night?.spo2Mean?.takeIf { it.isFinite() && it in 70.0..100.0 } ?: spo2Series.lastOrNull()
    val latestResp = night?.breathRate?.takeIf { it.isFinite() && it in 5.0..40.0 } ?: respSeries.lastOrNull()

    val nightSpo2Track = night?.series?.spo2?.filter { it.isFinite() && it in 70.0..100.0 }.orEmpty()
    val dipsCount = countDesaturationDips(nightSpo2Track)
    val breathingBand = when {
        nightSpo2Track.size < 4 && latestSpo2 == null -> "Calibrating"
        dipsCount == 0 -> "Steady"
        dipsCount <= 2 -> "Mostly steady"
        dipsCount <= 5 -> "Varied"
        else -> "Highly varied"
    }
    val breathingSummary = when (breathingBand) {
        "Steady" -> "Overnight optical signal remained steady across sleep."
        "Mostly steady" -> "Mostly steady overnight breathing with minor optical variation."
        "Varied" -> "Several overnight saturation shifts detected across sleep segments."
        "Highly varied" -> "Frequent overnight optical saturation swings; review sleep posture and nasal airflow."
        else -> "Wear your ring overnight to evaluate nocturnal breathing steadiness."
    }

    return NightSpecOxygenBreathingModel(
        spo2Pct = latestSpo2,
        spo2Uncalibrated = true,
        spo2TrustBadge = "Uncalibrated",
        spo2TrustNote = "SpO2 uses a generic 92 to 93% red/IR quadratic curve not yet calibrated for Oura Ring 5 hardware.",
        respiratoryRateBrMin = latestResp,
        breathingBand = breathingBand,
        breathingSummary = breathingSummary,
        spo2Series14d = spo2Series,
        respSeries14d = respSeries,
    )
}

private fun countDesaturationDips(spo2Track: List<Double>): Int {
    if (spo2Track.size < 3) return 0
    var dips = 0
    for (i in 1 until spo2Track.size) {
        if (spo2Track[i - 1] - spo2Track[i] >= 3.0) dips++
    }
    return dips
}

private fun buildTemperatureModel(
    summary: Summary,
    night: NightRow?,
    liveTempF: Double?,
): NightSpecTemperatureModel {
    val tempSeriesF = summary.nightlySeries { n ->
        n.skinTemp?.takeIf { it.isFinite() && it in 25.0..43.0 }?.let(Units::cToF)
    }.map { it.value }

    val sampleNights = tempSeriesF.size
    val calibrated = sampleNights >= 3
    val nightF = night?.skinTemp?.takeIf { it.isFinite() && it in 25.0..43.0 }?.let(Units::cToF)
    val baselineF = if (calibrated) {
        val prior = if (tempSeriesF.size > 1) tempSeriesF.dropLast(1).takeLast(14) else tempSeriesF
        medianOf(prior)
    } else {
        null
    }
    val devF = if (nightF != null && baselineF != null) {
        (nightF - baselineF).takeIf { it.isFinite() }
    } else {
        null
    }

    // Map -1.8°F .. +1.8°F onto 0..1 across the 7-stop temperature ramp
    val rampPos = devF?.let { ((it + 1.8) / 3.6).toFloat().coerceIn(0f, 1f) } ?: 0.5f
    val bandLabel = when {
        devF == null -> if (sampleNights == 0) "Available after first night" else "Calibrating baseline"
        devF <= -1.1 -> "Noticeably below baseline"
        devF <= -0.4 -> "Slightly below baseline"
        devF < 0.4 -> "Within normal baseline"
        devF < 1.0 -> "Slightly above baseline"
        else -> "Elevated above baseline"
    }

    return NightSpecTemperatureModel(
        deviationF = devF,
        latestSkinTempF = nightF ?: liveTempF?.takeIf { it.isFinite() && it in 70.0..110.0 },
        rampPosition01 = rampPos,
        bandLabel = bandLabel,
        calibrated = calibrated,
        sampleNights = sampleNights,
        series14dF = tempSeriesF.takeLast(14),
    )
}

// ── 6. Symptom Radar & Daytime Stress / Resilience (Honest Calibration Arcs) ─────────────────

private fun buildSymptomStressModel(
    summary: Summary,
    daytimeHr: NightSpecDaytimeHrModel,
): NightSpecSymptomStressModel {
    val nightsCount = summary.nights.size
    val activeSymptoms = summary.activeSymptoms
    val symptomDays = max(nightsCount, activeSymptoms?.daysWithData ?: 0)
    val symptomCal = calibrationStatus(symptomDays, SYMPTOM_CALIBRATION_DAYS)

    val symptomStatusLabel: String
    val trafficLight: String?
    val flaggedCount: Int
    val biomarkerRows = ArrayList<Pair<String, String>>()

    if (symptomCal.calibrated && activeSymptoms != null && activeSymptoms.available) {
        trafficLight = activeSymptoms.trafficLight
        flaggedCount = activeSymptoms.biomarkers.count { it.indicatesSymptoms }
        symptomStatusLabel = when (activeSymptoms.trafficLight) {
            "MAJOR_SIGNS" -> "Major signs detected"
            "MINOR_SIGNS" -> "Minor signs detected"
            else -> "No signs detected"
        }
        for (b in activeSymptoms.biomarkers) {
            val name = when (b.type) {
                "AverageBreath" -> "Respiratory rate"
                "LowestHeartRate" -> "Resting heart rate"
                "AverageHrv" -> "Nightly HRV"
                "TemperatureDeviation" -> "Body temperature"
                else -> b.type
            }
            val valStr = if (b.type == "TemperatureDeviation") {
                Units.fmtDeltaTempF(b.value)
            } else if (b.value.isFinite()) {
                String.format(Locale.US, "%.1f", b.value)
            } else {
                "n/a"
            }
            val tag = if (b.indicatesSymptoms) "${valStr} · outside range" else "${valStr} · within range"
            biomarkerRows.add(name to tag)
        }
    } else {
        trafficLight = null
        flaggedCount = 0
        symptomStatusLabel = symptomCal.label
    }

    val wakingDays = max(summary.days.size, if (daytimeHr.sticks.isNotEmpty()) 1 else 0)
    val stressCal = calibrationStatus(wakingDays, STRESS_CALIBRATION_DAYS)
    val stressDayCategory = if (!stressCal.calibrated) {
        stressCal.label
    } else {
        when {
            daytimeHr.restorativeMin >= daytimeHr.stressedMin + 30 -> "Restorative day"
            daytimeHr.stressedMin > daytimeHr.restorativeMin + 45 -> "Stressful day"
            else -> "Balanced day"
        }
    }
    val stressSummary = if (!stressCal.calibrated) {
        "About 5 days of daytime ring wear are needed to calibrate your personal stress zones."
    } else {
        "Restored ${daytimeHr.restorativeMin}m · High-arousal stressed ${daytimeHr.stressedMin}m."
    }

    val pairedRecoveryDays = min(nightsCount, max(summary.activityProfile.size, summary.activityDaily.size))
    val resilienceCal = calibrationStatus(pairedRecoveryDays, RESILIENCE_CALIBRATION_DAYS)
    val resilienceLabel = if (!resilienceCal.calibrated) {
        resilienceCal.label
    } else {
        val hrvDelta = summary.vitals.hrv.deltaPct ?: 0.0
        when {
            hrvDelta >= 8.0 -> "Exceptional"
            hrvDelta >= 2.0 -> "Strong"
            hrvDelta >= -5.0 -> "Solid"
            else -> "Adequate"
        }
    }

    return NightSpecSymptomStressModel(
        symptomCalibration = symptomCal,
        symptomStatusLabel = symptomStatusLabel,
        symptomTrafficLight = trafficLight,
        flaggedBiomarkersCount = flaggedCount,
        biomarkerRows = biomarkerRows,
        stressCalibration = stressCal,
        stressDayCategory = stressDayCategory,
        stressZonesSummary = stressSummary,
        resilienceCalibration = resilienceCal,
        resilienceLevelLabel = resilienceLabel,
    )
}

// ── 7. My Health: CVA, Cardio Capacity (Jackson Honesty), Sleep Debt, Regularity, Bedtime ────

private fun buildMyHealthModel(summary: Summary): NightSpecMyHealthModel {
    val nightsCount = summary.nights.size

    // Cardiovascular Age (requires >= 14 nights within past 30 nights)
    val cvaCal = calibrationStatus(nightsCount, CVA_CALIBRATION_DAYS)
    val vAge = summary.cardio?.vascularAge?.takeIf { it.isFinite() && it in 12.0..110.0 }
    val cAge = (summary.cardio?.chronologicalAge ?: summary.profile?.age)?.takeIf { it.isFinite() && it in 12.0..110.0 }
    val pwv = summary.cardio?.pwvMs?.takeIf { it.isFinite() && it in 2.0..25.0 }
    val cvaComparison = when {
        !cvaCal.calibrated || vAge == null -> cvaCal.label
        cAge == null -> String.format(Locale.US, "%.1f yr estimated", vAge)
        vAge <= cAge - 1.5 -> "Below (${String.format(Locale.US, "%.1f", cAge - vAge)} yr younger)"
        vAge >= cAge + 1.5 -> "Above (+${String.format(Locale.US, "%.1f", vAge - cAge)} yr)"
        else -> "Aligned with chronological age"
    }

    // Cardio Capacity (VO2max) — strictly honest provenance when walking test sensor VO2max is absent
    val storedVo2 = summary.fitness?.vo2max?.takeIf { it.isFinite() && it in 10.0..95.0 }
    val jacksonVo2 = estimateJacksonProfileVo2Max(summary.profile)
    val effectiveVo2 = storedVo2 ?: jacksonVo2
    val isJacksonEstimate = true
    val vo2Badge = "Estimate · Jackson Age/Weight Model"
    val vo2Summary = if (effectiveVo2 != null) {
        "Estimated from age, sex, and body mass profile (Jackson non-exercise equation); submaximal GPS walking test sensor VO2max is not present."
    } else {
        "Add age, sex, height, and weight in Profile to compute a non-exercise Jackson VO2max estimate."
    }

    // Sleep Debt (14-day window, >= 5 valid nights required)
    val debt = summary.sleepDebt
    val validDebtDays = debt?.validDays ?: nightsCount.coerceAtMost(14)
    val debtCal = calibrationStatus(validDebtDays, SLEEP_DEBT_CALIBRATION_DAYS)
    val debtMin = if (debt != null && debt.valid && debtCal.calibrated && debt.debtMin.isFinite()) {
        debt.debtMin.coerceAtLeast(0.0)
    } else {
        null
    }
    val needH = debt?.needH?.takeIf { it.isFinite() && it in 5.0..11.0 } ?: 8.0
    val debtStateLabel = if (debtMin == null) {
        debtCal.label
    } else {
        when (debt?.state) {
            "none" -> "No sleep debt"
            "low" -> "Low sleep debt"
            "moderate" -> "Moderate sleep debt"
            "high" -> "High sleep debt"
            else -> "Tracked over 14 days"
        }
    }

    // Sleep Regularity & Bedtime Adherence (14-day window)
    val mainSleeps = summary.nights
        .filter { (it.inBedH ?: 0.0).isFinite() && (it.inBedH ?: 0.0) >= 3.0 }
        .mapNotNull { n ->
            val day = summary.wakeYmd(n) ?: n.ymd ?: return@mapNotNull null
            val onset = n.start?.let(::parseClockHour) ?: return@mapNotNull null
            val wake = n.end?.let(::parseClockHour) ?: return@mapNotNull null
            Triple(day, onset, wake)
        }
        .distinctBy { it.first }
        .sortedBy { it.first }
        .takeLast(14)

    val regCal = calibrationStatus(mainSleeps.size, SLEEP_REGULARITY_CALIBRATION_DAYS)
    val unwrappedOnsets = mainSleeps.map { (_, onset, _) -> if (onset < 12.0) onset + 24.0 else onset }
    val wakes = mainSleeps.map { it.third }

    val medianOnsetUnwrapped = medianOf(unwrappedOnsets) ?: 23.25
    val medianWake = medianOf(wakes) ?: 7.0
    val idealStart = wrapHour24(medianOnsetUnwrapped - 0.5)
    val idealEnd = wrapHour24(medianOnsetUnwrapped + 0.5)

    val regScore = if (regCal.calibrated) {
        val onsetSdMin = stdDev(unwrappedOnsets) * 60.0
        val wakeSdMin = stdDev(wakes) * 60.0
        val avgSd = (onsetSdMin + wakeSdMin) * 0.5
        validScore1To100((98.0 - avgSd * 0.55).coerceIn(25.0, 99.0))
    } else {
        null
    }
    val regTier = NightSpecScoreTier.fromScore(regScore)

    val bedtimeNights = mainSleeps.map { (day, onset, wake) ->
        val unwrapped = if (onset < 12.0) onset + 24.0 else onset
        val hit = abs(unwrapped - medianOnsetUnwrapped) <= 0.60
        NightSpecBedtimeNight(
            day = day,
            onsetHour24 = onset,
            wakeHour24 = wake,
            hitIdealWindow = hit,
        )
    }
    val hitRatePct = if (bedtimeNights.isNotEmpty()) {
        ((bedtimeNights.count { it.hitIdealWindow }.toDouble() / bedtimeNights.size.toDouble()) * 100.0).roundToInt()
    } else {
        null
    }

    val typicalRanges = buildTypicalRanges(summary)

    return NightSpecMyHealthModel(
        cvaCalibration = cvaCal,
        vascularAgeYears = if (cvaCal.calibrated) vAge else null,
        chronologicalAgeYears = cAge,
        cvaComparisonLabel = cvaComparison,
        pwvMs = if (cvaCal.calibrated) pwv else null,
        pwvSegments = summary.cardio?.segments,
        vo2MaxValue = effectiveVo2,
        vo2MaxIsJacksonEstimate = isJacksonEstimate,
        vo2MaxProvenanceBadge = vo2Badge,
        vo2MaxSummary = vo2Summary,
        sleepDebtCalibration = debtCal,
        sleepDebtMin = debtMin,
        sleepNeedHours = needH,
        sleepDebtStateLabel = debtStateLabel,
        sleepRegularityCalibration = regCal,
        sleepRegularityScore = regScore,
        sleepRegularityTier = regTier,
        idealBedStartHour24 = idealStart,
        idealBedEndHour24 = idealEnd,
        medianWakeHour24 = wrapHour24(medianWake),
        bedtimeAdherenceHitRatePct = hitRatePct,
        bedtimeNights = bedtimeNights,
        typicalRanges = typicalRanges,
    )
}

private fun buildTypicalRanges(summary: Summary): List<NightSpecTypicalRangeRow> {
    val out = ArrayList<NightSpecTypicalRangeRow>(5)

    fun addRow(
        id: String,
        title: String,
        unit: String,
        decimals: Int,
        values: List<Double>,
    ) {
        val clean = values.filter { it.isFinite() }.takeLast(30)
        if (clean.size < 3) {
            out.add(
                NightSpecTypicalRangeRow(
                    id = id,
                    title = title,
                    unit = unit,
                    latestText = clean.lastOrNull()?.let { formatNum(it, decimals, unit) } ?: "Calibrating",
                    typicalRangeText = "Needs 3+ nights",
                    statusLabel = "Calibrating",
                    withinRange = true,
                )
            )
            return
        }
        val sorted = clean.sorted()
        val p25 = quantile(sorted, 0.25)
        val p75 = quantile(sorted, 0.75)
        val latest = clean.last()
        val margin = max((p75 - p25) * 0.25, 0.2)
        val within = latest in (p25 - margin)..(p75 + margin)
        val status = when {
            within -> "Within range"
            latest > p75 + margin -> "Above range"
            else -> "Below range"
        }
        out.add(
            NightSpecTypicalRangeRow(
                id = id,
                title = title,
                unit = unit,
                latestText = formatNum(latest, decimals, unit),
                typicalRangeText = "${formatRaw(p25, decimals)} to ${formatRaw(p75, decimals)} $unit".trim(),
                statusLabel = status,
                withinRange = within,
            )
        )
    }

    addRow("hrv", "Heart rate variability", "ms", 0, summary.nightlySeries { it.hrvMs?.takeIf { v -> v > 0.0 } }.map { it.value })
    addRow("rhr", "Resting heart rate", "bpm", 0, summary.nightlySeries { it.rhr?.takeIf { v -> v in 25.0..180.0 } }.map { it.value })
    addRow("sleep", "Total sleep", "h", 1, summary.nightlySeries { n -> (n.metrics?.asleepMin?.div(60.0) ?: n.inBedH)?.takeIf { v -> v in 0.5..18.0 } }.map { it.value })
    addRow("breath", "Respiratory rate", "/min", 1, summary.nightlySeries { it.breathRate?.takeIf { v -> v in 5.0..40.0 } }.map { it.value })
    addRow("temp", "Skin temperature", "°F", 1, summary.nightlySeries { it.skinTemp?.takeIf { v -> v in 25.0..43.0 }?.let(Units::cToF) }.map { it.value })
    return out
}

// ── 8. Swipeable Insights Paged Deck (5 Pages Matching LEGACY-INSIGHTS-LAYOUTS) ──────────────

private fun buildInsightPages(
    summary: Summary,
    readiness: NightSpecPillarModel,
    sleepDetail: NightSpecSleepModel,
    activityDetail: NightSpecActivityModel,
    myHealth: NightSpecMyHealthModel,
): List<NightSpecInsightPage> {
    val pages = ArrayList<NightSpecInsightPage>(5)

    // Page 1: Combined Bar + Line Recovery Trend
    val hrv14 = summary.nightlySeries { it.hrvMs?.takeIf { v -> v > 0.0 } }.map { it.value }.takeLast(14)
    val sleepH14 = summary.nightlySeries { (it.metrics?.asleepMin?.div(60.0) ?: it.inBedH)?.takeIf { v -> v > 0.0 } }.map { it.value }.takeLast(14)
    val hrvAvg = if (hrv14.isNotEmpty()) hrv14.average().takeIf { it.isFinite() } else null
    val hrvLatest = hrv14.lastOrNull()
    val hrvDeltaText = if (hrvLatest != null && hrvAvg != null && hrvAvg > 0.0) {
        val diff = hrvLatest - hrvAvg
        String.format(Locale.US, "%+.0f ms vs 14d average (%d ms)", diff, hrvAvg.roundToInt())
    } else {
        readiness.calibration.label
    }
    pages.add(
        NightSpecInsightPage(
            id = "combined_recovery",
            kind = NightSpecInsightPageKind.COMBINED_TREND,
            title = "Recovery & HRV",
            chartTitle = "14-day sleep hours (bars) and nightly HRV (line)",
            deltaHeadline = readiness.headline,
            deltaDetail = hrvDeltaText,
            hintText = "Steady or rising HRV across several nights points to stronger autonomic recovery.",
            barValues = sleepH14,
            lineValues = hrv14,
            averageValue = hrvAvg,
        )
    )

    // Page 2: Sleep Stages
    val asleepStr = sleepDetail.asleepMin?.div(60.0)?.let(::formatHoursHm) ?: "No sleep recorded"
    val effStr = sleepDetail.efficiencyPct?.let { "${it.roundToInt()}% efficiency" } ?: "Stages pending"
    pages.add(
        NightSpecInsightPage(
            id = "sleep_stages",
            kind = NightSpecInsightPageKind.SLEEP_STAGES,
            title = "Sleep Stages",
            chartTitle = "Overnight sleep stage progression and durations",
            deltaHeadline = asleepStr,
            deltaDetail = effStr,
            hintText = "Deep sleep clusters early in the night while REM sleep expands in the second half.",
        )
    )

    // Page 3: Nighttime Heart Rate
    val hrTrack = sleepDetail.hrSeries
    val hrAvg = if (hrTrack.isNotEmpty()) hrTrack.average().takeIf { it.isFinite() } else null
    val lowHrStr = sleepDetail.lowestHrBpm?.let { "${it.roundToInt()} bpm lowest RHR" } ?: "Awaiting overnight HR"
    pages.add(
        NightSpecInsightPage(
            id = "nighttime_hr",
            kind = NightSpecInsightPageKind.NIGHTTIME_HR,
            title = "Nighttime Heart Rate",
            chartTitle = "Sleeping heart rate curve and overnight minimum",
            deltaHeadline = lowHrStr,
            deltaDetail = hrAvg?.let { "Night average ${it.roundToInt()} bpm" } ?: "Wear ring to bed to record curve",
            hintText = "Finishing heavy meals and intense workouts earlier helps your heart rate settle sooner.",
            lineValues = hrTrack,
            averageValue = hrAvg,
        )
    )

    // Page 4: Activity Intensity
    val activeBurnStr = activityDetail.activeKcal?.let { "${it.roundToInt()} kcal active burn" } ?: activityDetail.stepsHonestyBadge
    val medHighMin = activityDetail.mediumMin + activityDetail.highMin
    pages.add(
        NightSpecInsightPage(
            id = "activity_intensity",
            kind = NightSpecInsightPageKind.ACTIVITY_INTENSITY,
            title = "Activity Intensity",
            chartTitle = "24-hour movement intensity phases across 96 slots",
            deltaHeadline = activeBurnStr,
            deltaDetail = "${medHighMin}m medium+high · ${activityDetail.lowMin}m low intensity",
            hintText = activityDetail.stepsHonestyDetail,
            barValues = activityDetail.buckets96,
        )
    )

    // Page 5: Bedtime Adherence
    val idealWindowText = "${formatHourHm(myHealth.idealBedStartHour24)} to ${formatHourHm(myHealth.idealBedEndHour24)}"
    val hitStr = myHealth.bedtimeAdherenceHitRatePct?.let { "$it% ideal window hit rate" } ?: "Building 14-day sleep rhythm"
    pages.add(
        NightSpecInsightPage(
            id = "bedtime_adherence",
            kind = NightSpecInsightPageKind.BEDTIME_ADHERENCE,
            title = "Bedtime Adherence",
            chartTitle = "Recent sleep timing against your ideal bedtime window",
            deltaHeadline = idealWindowText,
            deltaDetail = hitStr,
            hintText = "Consistent sleep onset and wake times stabilize circadian energy and REM sleep.",
        )
    )

    return pages
}

// ── 9. Daily Timeline Events ─────────────────────────────────────────────────────────────────

private fun buildTimelineEvents(
    day: String?,
    summary: Summary,
    sleepDetail: NightSpecSleepModel,
    daytimeHr: NightSpecDaytimeHrModel,
    nowHour: Int,
): List<NightSpecTimelineEvent> {
    val out = ArrayList<NightSpecTimelineEvent>()
    if (sleepDetail.hasNight && sleepDetail.endHm != null) {
        val dur = sleepDetail.asleepMin?.div(60.0)?.let(::formatHoursHm) ?: "Overnight sleep"
        out.add(
            NightSpecTimelineEvent(
                clockHm = sleepDetail.endHm,
                title = "Woke up",
                subtitle = "Time asleep $dur",
                category = "Sleep",
            )
        )
    }
    if (day != null) {
        for (w in summary.workoutsOn(day)) {
            val cleanName = w.label.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            out.add(
                NightSpecTimelineEvent(
                    clockHm = w.startHM,
                    title = cleanName,
                    subtitle = "${w.durationMin} min detected session",
                    category = "Activity",
                )
            )
        }
    }
    if (daytimeHr.restorativeMin > 0) {
        val firstRest = daytimeHr.sticks.firstOrNull { it.isRestorative }
        out.add(
            NightSpecTimelineEvent(
                clockHm = firstRest?.clockLabel ?: "%02d:00".format(nowHour),
                title = "Restorative Time",
                subtitle = "${daytimeHr.restorativeMin} min calm recovery detected today",
                category = "Recovery",
            )
        )
    }
    return out.sortedBy { it.clockHm }
}

// ── Pure-JVM Utility Helpers ─────────────────────────────────────────────────────────────────

private fun makeContributor(
    id: String,
    label: String,
    group: ReadinessContributorGroupKind?,
    valueText: String,
    rawScore: Int?,
    detail: String,
    available: Boolean,
): NightSpecContributor {
    val cleanScore = NightSpecScoreTier.sanitizeScore1To100(rawScore)
    val tier = NightSpecScoreTier.fromScore(cleanScore)
    return NightSpecContributor(
        id = id,
        label = label,
        group = group,
        valueText = valueText,
        score = cleanScore,
        tier = tier,
        detail = detail,
        available = available && cleanScore != null,
    )
}

private fun computeTimeInRecoveryStateScore(sleep: NightSpecSleepModel): Int? {
    if (!sleep.hasNight) return null
    val hr = sleep.hrSeries
    val asleepMin = sleep.asleepMin ?: sleep.inBedHours?.times(52.0) ?: return null
    if (hr.size < 4) {
        return validScore1To100(((asleepMin / 360.0) * 84.0).coerceIn(30.0, 96.0))
    }
    val minHr = hr.min()
    val settleThreshold = minHr + 5.0
    val firstSettledIdx = hr.indexOfFirst { it <= settleThreshold }.let { if (it < 0) hr.lastIndex else it }
    val settledFraction = (1.0 - (firstSettledIdx.toDouble() / max(1, hr.size - 1).toDouble())).coerceIn(0.0, 1.0)
    val recoveryMin = asleepMin * settledFraction
    return validScore1To100(((recoveryMin / 300.0) * 88.0).coerceIn(25.0, 99.0))
}

private fun computeTimeInRecoveryStateLabel(sleep: NightSpecSleepModel): String {
    if (!sleep.hasNight) return "No sleep"
    val hr = sleep.hrSeries
    val asleepMin = sleep.asleepMin ?: sleep.inBedHours?.times(52.0) ?: return "Calibrating"
    if (hr.size < 4) return formatHoursHm(asleepMin * 0.7 / 60.0)
    val minHr = hr.min()
    val firstSettledIdx = hr.indexOfFirst { it <= minHr + 5.0 }.let { if (it < 0) hr.lastIndex else it }
    val settledFraction = (1.0 - (firstSettledIdx.toDouble() / max(1, hr.size - 1).toDouble())).coerceIn(0.1, 1.0)
    return formatHoursHm((asleepMin * settledFraction) / 60.0)
}

private fun scoreAgainstBaseline(
    history: List<Double>,
    latest: Double,
    higherIsBetter: Boolean,
): Int? {
    val clean = history.filter { it.isFinite() }
    if (clean.size < 3 || !latest.isFinite()) return null
    val prior = clean.dropLast(1).takeLast(14).ifEmpty { clean }
    val med = medianOf(prior) ?: return null
    val mad = medianOf(prior.map { abs(it - med) })?.coerceAtLeast(1.0) ?: 1.0
    val signedZ = ((latest - med) / (1.4826 * mad)) * (if (higherIsBetter) 1.0 else -1.0)
    return validScore1To100((82.0 + signedZ * 9.0).coerceIn(28.0, 99.0))
}

private fun estimateDailyActivityGoalKcal(profile: Profile?): Double {
    val age = profile?.age?.takeIf { it.isFinite() && it in 14.0..100.0 } ?: 34.0
    val sexFactor = when (profile?.sex?.trim()?.uppercase(Locale.US)) {
        "M", "MALE" -> 1.12
        "F", "FEMALE" -> 0.94
        else -> 1.0
    }
    val ageFactor = (1.0 - ((age - 30.0).coerceAtLeast(0.0) * 0.004)).coerceIn(0.72, 1.05)
    return (420.0 * sexFactor * ageFactor).coerceIn(250.0, 650.0)
}

/**
 * Transparent non-exercise Jackson et al. (1990) BMI/age/sex aerobic capacity estimate.
 * Only evaluated when profile age, height, and weight are valid.
 */
private fun estimateJacksonProfileVo2Max(profile: Profile?): Double? {
    val age = profile?.age?.takeIf { it.isFinite() && it in 16.0..95.0 } ?: return null
    val h = profile.heightM?.takeIf { it.isFinite() && it in 1.20..2.30 } ?: return null
    val w = profile.weightKg?.takeIf { it.isFinite() && it in 30.0..250.0 } ?: return null
    val bmi = w / (h * h)
    if (!bmi.isFinite()) return null
    val sexMale = when (profile.sex?.trim()?.uppercase(Locale.US)) {
        "M", "MALE" -> 1.0
        "F", "FEMALE" -> 0.0
        else -> 0.5
    }
    // Non-exercise Jackson et al. (1990) BMI model assuming moderate baseline activity (PAR = 4)
    val est = 56.363 + (1.921 * 4.0) - (0.381 * age) - (0.754 * bmi) + (10.987 * sexMale)
    return est.takeIf { it.isFinite() }?.coerceIn(18.0, 75.0)
}

private fun normalizeBuckets96(raw: List<Double>): List<Double> {
    if (raw.isEmpty()) return List(96) { 0.0 }
    if (raw.size == 96) {
        return raw.map { v -> if (v.isFinite() && v >= 0.0) v else 0.0 }
    }
    return List(96) { slot ->
        val srcIdx = ((slot.toDouble() / 96.0) * raw.size).toInt().coerceIn(0, raw.lastIndex)
        val v = raw[srcIdx]
        if (v.isFinite() && v >= 0.0) v else 0.0
    }
}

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

private fun parseIsoDay(raw: String?): LocalDate? {
    val clean = raw?.trim() ?: return null
    if (clean.isEmpty()) return null
    return try {
        LocalDate.parse(clean)
    } catch (_: DateTimeParseException) {
        null
    }
}

internal fun parseClockHour(hm: String?): Double? {
    val clean = hm?.trim() ?: return null
    val parts = clean.split(':')
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].take(2).toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h + m / 60.0
}

internal fun wrapHour24(hour: Double): Double {
    if (!hour.isFinite()) return 0.0
    var h = hour % 24.0
    if (h < 0.0) h += 24.0
    return h
}

internal fun formatHourHm(hour24: Double): String {
    if (!hour24.isFinite()) return "n/a"
    val totalMin = Math.floorMod(Math.round(hour24 * 60.0), 1440L).toInt()
    return "%02d:%02d".format(totalMin / 60, totalMin % 60)
}

internal fun formatHoursHm(hours: Double): String {
    if (!hours.isFinite() || hours <= 0.0) return "0m"
    val totalMin = (hours * 60.0).roundToInt()
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${"%02d".format(m)}m" else "${m}m"
}

private fun formatRaw(value: Double, decimals: Int): String =
    if (decimals > 0) String.format(Locale.US, "%.${decimals}f", value) else "${value.roundToInt()}"

private fun formatNum(value: Double, decimals: Int, unit: String): String {
    val num = formatRaw(value, decimals)
    return if (unit.startsWith("°") || unit == "%") "$num$unit" else "$num $unit".trim()
}

private fun medianOf(values: List<Double>): Double? {
    val sorted = values.filter { it.isFinite() }.sorted()
    if (sorted.isEmpty()) return null
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) * 0.5 else sorted[mid]
}

private fun quantile(sorted: List<Double>, q: Double): Double {
    if (sorted.isEmpty()) return 0.0
    if (sorted.size == 1) return sorted[0]
    val pos = q.coerceIn(0.0, 1.0) * (sorted.size - 1)
    val lo = floor(pos).toInt().coerceIn(0, sorted.lastIndex)
    val hi = ceil(pos).toInt().coerceIn(0, sorted.lastIndex)
    if (lo == hi) return sorted[lo]
    val frac = pos - lo
    return sorted[lo] * (1.0 - frac) + sorted[hi] * frac
}

private fun stdDev(values: List<Double>): Double {
    val clean = values.filter { it.isFinite() }
    if (clean.size < 2) return 0.0
    val mean = clean.average()
    val variance = clean.sumOf { (it - mean) * (it - mean) } / clean.size.toDouble()
    return if (variance.isFinite() && variance > 0.0) sqrt(variance) else 0.0
}

private fun downsampleList(values: List<Double>, maxPoints: Int): List<Double> {
    if (values.size <= maxPoints || maxPoints <= 1) return values
    return List(maxPoints) { i ->
        val idx = ((i.toDouble() / (maxPoints - 1).toDouble()) * (values.size - 1)).roundToInt()
            .coerceIn(0, values.lastIndex)
        values[idx]
    }
}

private fun downsampleStages(stages: List<Int>, maxPoints: Int): List<Int> {
    if (stages.size <= maxPoints || maxPoints <= 1) return stages
    return List(maxPoints) { i ->
        val idx = ((i.toDouble() / (maxPoints - 1).toDouble()) * (stages.size - 1)).roundToInt()
            .coerceIn(0, stages.lastIndex)
        stages[idx]
    }
}
