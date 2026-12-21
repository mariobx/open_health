package md.thomas.openoura.cards.recovery

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ── Pure JVM visual analytics engines for Recovery domain graphs ────────────────────────────
// Zero Android or Compose imports so every model stays deterministic under JVM unit tests.

const val BIOMETRIC_RADAR_MIN_NIGHTS = 3
const val RESTORATIVE_RIBBON_MIN_BUCKETS = 6
const val TRAINING_QUADRANT_MIN_PAIRED = 5

private const val TAG_TEMP_EVENT = 70           // 0x46
private const val TAG_MOTION_EVENT = 71         // 0x47
private const val TAG_ACTIVITY_INFO = 80        // 0x50
private const val TAG_IBI_EVENT = 96            // 0x60
private const val TAG_SLEEP_TEMP_EVENT = 105    // 0x69
private const val TAG_GREEN_IBI_QUALITY = 128   // 0x80

private const val MIN_PHYSIO_TEMP_C = 20.0
private const val MAX_PHYSIO_TEMP_C = 43.0
private const val MIN_VALID_IBI_MS = 300.0
private const val MAX_VALID_IBI_MS = 2000.0
private const val MAX_IBI_STEP_DIFF_MS = 250.0
private const val MIN_RMSSD_PAIRS = 6
private const val MIN_VALID_MET = 0.5
private const val MAX_VALID_MET = 25.0

// ── Widget 1: 6-Axis Biometric Balance Radar (Plews 2013 · Kellmann 2018) ───────────────────

enum class RadarAxisKind(val shortLabel: String, val fullLabel: String) {
    SLEEP("Sleep", "Sleep Duration"),
    HRV("HRV", "Overnight HRV"),
    RHR("RHR", "Resting HR"),
    TEMP("Temp", "Skin Temp"),
    EFFICIENCY("Eff", "Sleep Efficiency"),
    ACTIVITY("Load", "Prior Day Load"),
}

enum class RadarAxisTier {
    STRONG,
    STEADY,
    WATCH,
    LOW,
}

data class BiometricRadarAxis(
    val kind: RadarAxisKind,
    val radial: Double,          // [0.08, 0.98], 0.50 = personal baseline
    val zScore: Double,
    val tier: RadarAxisTier,
    val todayLabel: String,
    val baselineLabel: String,
    val detailText: String,
)

data class BiometricRadarResult(
    val state: CardState,
    val latestDate: String?,
    val validNights: Int,
    val axes: List<BiometricRadarAxis>,
    val balanceScorePct: Double?,
    val strainAlert: Boolean,
    val strongestAxis: BiometricRadarAxis?,
    val limitingAxis: BiometricRadarAxis?,
    val historyScores: List<Pair<String, Double>> = emptyList(),
)

fun computeBiometricRadar(summary: Summary): BiometricRadarResult {
    val nights = RecoveryMath.primaryNightsByWakeDay(summary)
    val qualifyingDates = ArrayList<LocalDate>()

    val sleepSeries = ArrayList<Pair<LocalDate, Double>>()
    val hrvLnSeries = ArrayList<Pair<LocalDate, Double>>()
    val rhrSeries = ArrayList<Pair<LocalDate, Double>>()
    val tempSeries = ArrayList<Pair<LocalDate, Double>>()
    val effSeries = ArrayList<Pair<LocalDate, Double>>()

    for ((day, night) in nights) {
        var vitalsOnNight = 0
        val inBed = RecoveryMath.validInBedH(night.inBedH)
        if (inBed != null) {
            sleepSeries.add(day to inBed)
            vitalsOnNight++
        }
        val lnHrv = RecoveryMath.lnHrv(night.hrvMs)
        if (lnHrv != null) {
            hrvLnSeries.add(day to lnHrv)
            vitalsOnNight++
        }
        val rhr = RecoveryMath.validRhr(night.rhr)
        if (rhr != null) {
            rhrSeries.add(day to rhr)
            vitalsOnNight++
        }
        val tempC = night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }
        if (tempC != null) {
            tempSeries.add(day to tempC)
            vitalsOnNight++
        }
        val eff = night.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }
        if (eff != null) {
            effSeries.add(day to eff)
            vitalsOnNight++
        }
        if (vitalsOnNight >= 2) {
            qualifyingDates.add(day)
        }
    }

    val validNights = qualifyingDates.size
    val latestDate = qualifyingDates.lastOrNull()
    if (latestDate == null || validNights < BIOMETRIC_RADAR_MIN_NIGHTS) {
        return BiometricRadarResult(
            state = CardState.gate("nights with baseline vitals", validNights, BIOMETRIC_RADAR_MIN_NIGHTS),
            latestDate = latestDate?.toString(),
            validNights = validNights,
            axes = emptyList(),
            balanceScorePct = null,
            strainAlert = false,
            strongestAxis = null,
            limitingAxis = null,
        )
    }

    val axes = ArrayList<BiometricRadarAxis>(6)
    val latestNight = nights[latestDate]

    // 1. Sleep duration (higher relative to personal base is stronger)
    val todaySleep = RecoveryMath.validInBedH(latestNight?.inBedH)
    val priorSleep = RecoveryMath.priorWindow(sleepSeries, latestDate, 28L)
    if (todaySleep != null && priorSleep.size >= 2) {
        val baseSleep = RecoveryMath.medianOf(priorSleep) ?: todaySleep
        val scale = RecoveryMath.robustScale(priorSleep, floor = 0.50)
        val z = ((todaySleep - baseSleep) / scale).coerceIn(-3.0, 3.0)
        val r = mapZToRadial(z)
        axes.add(
            BiometricRadarAxis(
                kind = RadarAxisKind.SLEEP,
                radial = r,
                zScore = z,
                tier = classifyRadialTier(r),
                todayLabel = formatHoursCompact(todaySleep),
                baselineLabel = formatHoursCompact(baseSleep),
                detailText = "Sleep: ${formatHoursCompact(todaySleep)} (${formatSignedSd(z)} vs ${formatHoursCompact(baseSleep)} base)",
            )
        )
    }

    // 2. Overnight HRV on ln(RMSSD) scale (higher is stronger)
    val todayHrv = RecoveryMath.validHrv(latestNight?.hrvMs)
    val todayLnHrv = todayHrv?.let { ln(it) }
    val priorLnHrv = RecoveryMath.priorWindow(hrvLnSeries, latestDate, 28L)
    if (todayHrv != null && todayLnHrv != null && priorLnHrv.size >= 2) {
        val baseLn = RecoveryMath.medianOf(priorLnHrv) ?: todayLnHrv
        val baseMs = exp(baseLn)
        val scale = RecoveryMath.robustScale(priorLnHrv, floor = 0.08)
        val z = ((todayLnHrv - baseLn) / scale).coerceIn(-3.0, 3.0)
        val r = mapZToRadial(z)
        axes.add(
            BiometricRadarAxis(
                kind = RadarAxisKind.HRV,
                radial = r,
                zScore = z,
                tier = classifyRadialTier(r),
                todayLabel = "${todayHrv.roundToInt()} ms",
                baselineLabel = "${baseMs.roundToInt()} ms",
                detailText = "HRV: ${todayHrv.roundToInt()} ms (${formatSignedSd(z)} vs ${baseMs.roundToInt()} ms base)",
            )
        )
    }

    // 3. Resting HR (lower is stronger -> polarity -1)
    val todayRhr = RecoveryMath.validRhr(latestNight?.rhr)
    val priorRhr = RecoveryMath.priorWindow(rhrSeries, latestDate, 28L)
    if (todayRhr != null && priorRhr.size >= 2) {
        val baseRhr = RecoveryMath.medianOf(priorRhr) ?: todayRhr
        val scale = RecoveryMath.robustScale(priorRhr, floor = 1.5)
        val z = ((baseRhr - todayRhr) / scale).coerceIn(-3.0, 3.0)
        val r = mapZToRadial(z)
        axes.add(
            BiometricRadarAxis(
                kind = RadarAxisKind.RHR,
                radial = r,
                zScore = z,
                tier = classifyRadialTier(r),
                todayLabel = "${todayRhr.roundToInt()} bpm",
                baselineLabel = "${baseRhr.roundToInt()} bpm",
                detailText = "RHR: ${todayRhr.roundToInt()} bpm (${formatSignedSd(z)} vs ${baseRhr.roundToInt()} bpm base)",
            )
        )
    }

    // 4. Finger skin temperature stability (closer to personal median is stronger)
    val todayTempC = latestNight?.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }
    val priorTemp = RecoveryMath.priorWindow(tempSeries, latestDate, 28L)
    if (todayTempC != null && priorTemp.size >= 2) {
        val baseC = RecoveryMath.medianOf(priorTemp) ?: todayTempC
        val deltaC = todayTempC - baseC
        val absDeltaC = abs(deltaC)
        val scale = max(RecoveryMath.robustScale(priorTemp, floor = 0.20), 0.25)
        val z = ((0.30 - absDeltaC) / scale).coerceIn(-3.0, 2.2)
        val r = mapZToRadial(z)
        val deltaFLabel = Units.fmtDeltaTempF(deltaC, 1)
        axes.add(
            BiometricRadarAxis(
                kind = RadarAxisKind.TEMP,
                radial = r,
                zScore = z,
                tier = classifyRadialTier(r),
                todayLabel = deltaFLabel,
                baselineLabel = Units.fmtTempF(baseC, 1),
                detailText = "Temp: $deltaFLabel vs ${Units.fmtTempF(baseC, 1)} base",
            )
        )
    }

    // 5. Sleep efficiency (higher is stronger)
    val todayEff = latestNight?.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }
    val priorEff = RecoveryMath.priorWindow(effSeries, latestDate, 28L)
    if (todayEff != null && priorEff.size >= 2) {
        val baseEff = RecoveryMath.medianOf(priorEff) ?: todayEff
        val scale = RecoveryMath.robustScale(priorEff, floor = 2.5)
        val z = ((todayEff - baseEff) / scale).coerceIn(-3.0, 3.0)
        val r = mapZToRadial(z)
        axes.add(
            BiometricRadarAxis(
                kind = RadarAxisKind.EFFICIENCY,
                radial = r,
                zScore = z,
                tier = classifyRadialTier(r),
                todayLabel = "${todayEff.roundToInt()}%",
                baselineLabel = "${baseEff.roundToInt()}%",
                detailText = "Efficiency: ${todayEff.roundToInt()}% (${formatSignedSd(z)} vs ${baseEff.roundToInt()}% base)",
            )
        )
    }

    // 6. Prior-day activity balance (steps preferred, activeKcal fallback)
    val stepMap = TreeMap<LocalDate, Double>()
    val kcalMap = TreeMap<LocalDate, Double>()
    for ((rawDay, stat) in summary.activityDaily) {
        val d = parseStoredLocalDay(rawDay) ?: continue
        stat.steps?.takeIf { it.isFinite() && it >= 0.0 }?.let { stepMap[d] = it }
        stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 }?.let { kcalMap[d] = it }
    }
    val useSteps = stepMap.size >= 3
    val actMap = if (useSteps) stepMap else kcalMap
    val actDay = when {
        actMap.containsKey(latestDate.minusDays(1)) -> latestDate.minusDays(1)
        actMap.containsKey(latestDate) -> latestDate
        else -> null
    }
    if (actDay != null) {
        val actSeries = actMap.entries.map { it.key to it.value }
        val actVal = actMap[actDay]
        val priorAct = RecoveryMath.priorWindow(actSeries, actDay, 28L)
        if (actVal != null && priorAct.size >= 2) {
            val baseAct = RecoveryMath.medianOf(priorAct) ?: actVal
            val floor = if (useSteps) max(1200.0, baseAct * 0.15) else max(80.0, baseAct * 0.15)
            val scale = RecoveryMath.robustScale(priorAct, floor = floor)
            val rawZ = ((actVal - baseAct) / scale).coerceIn(-3.0, 4.0)
            // Moderate-to-solid movement scores well; extreme overload spikes pull inward.
            val balancedZ = (if (rawZ <= 1.5) rawZ else 1.5 - 1.2 * (rawZ - 1.5)).coerceIn(-3.0, 2.2)
            val r = mapZToRadial(balancedZ)
            val unitLabel = if (useSteps) "steps" else "cal"
            val todayStr = "${Math.round(actVal)} $unitLabel"
            val baseStr = "${Math.round(baseAct)} $unitLabel"
            axes.add(
                BiometricRadarAxis(
                    kind = RadarAxisKind.ACTIVITY,
                    radial = r,
                    zScore = balancedZ,
                    tier = classifyRadialTier(r),
                    todayLabel = todayStr,
                    baselineLabel = baseStr,
                    detailText = "Load: $todayStr (${formatSignedSd(rawZ)} vs $baseStr base)",
                )
            )
        }
    }

    if (axes.size < 3) {
        return BiometricRadarResult(
            state = CardState.gate("nights with baseline vitals", minOf(validNights, BIOMETRIC_RADAR_MIN_NIGHTS - 1), BIOMETRIC_RADAR_MIN_NIGHTS),
            latestDate = latestDate.toString(),
            validNights = validNights,
            axes = axes,
            balanceScorePct = null,
            strainAlert = false,
            strongestAxis = null,
            limitingAxis = null,
        )
    }

    val scorePct = (axes.map { it.radial }.average() * 100.0).coerceIn(0.0, 100.0)
    val strainAlert = axes.count { it.radial < 0.35 } >= 2
    val strongest = axes.maxByOrNull { it.radial }
    val limiting = axes.minByOrNull { it.radial }

    val historyScores = buildList {
        for (qDay in qualifyingDates) {
            val qNight = nights[qDay] ?: continue
            val radials = ArrayList<Double>(5)
            val sVal = RecoveryMath.validInBedH(qNight.inBedH)
            val pSleep = RecoveryMath.priorWindow(sleepSeries, qDay, 28L)
            if (sVal != null && pSleep.size >= 2) {
                val base = RecoveryMath.medianOf(pSleep) ?: sVal
                val sc = RecoveryMath.robustScale(pSleep, floor = 0.50)
                radials.add(mapZToRadial(((sVal - base) / sc).coerceIn(-3.0, 3.0)))
            }
            val hVal = RecoveryMath.lnHrv(qNight.hrvMs)
            val pHrv = RecoveryMath.priorWindow(hrvLnSeries, qDay, 28L)
            if (hVal != null && pHrv.size >= 2) {
                val base = RecoveryMath.medianOf(pHrv) ?: hVal
                val sc = RecoveryMath.robustScale(pHrv, floor = 0.08)
                radials.add(mapZToRadial(((hVal - base) / sc).coerceIn(-3.0, 3.0)))
            }
            val rVal = RecoveryMath.validRhr(qNight.rhr)
            val pRhr = RecoveryMath.priorWindow(rhrSeries, qDay, 28L)
            if (rVal != null && pRhr.size >= 2) {
                val base = RecoveryMath.medianOf(pRhr) ?: rVal
                val sc = RecoveryMath.robustScale(pRhr, floor = 1.5)
                radials.add(mapZToRadial(((base - rVal) / sc).coerceIn(-3.0, 3.0)))
            }
            val tVal = qNight.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }
            val pTemp = RecoveryMath.priorWindow(tempSeries, qDay, 28L)
            if (tVal != null && pTemp.size >= 2) {
                val base = RecoveryMath.medianOf(pTemp) ?: tVal
                val sc = max(RecoveryMath.robustScale(pTemp, floor = 0.20), 0.25)
                radials.add(mapZToRadial(((0.30 - abs(tVal - base)) / sc).coerceIn(-3.0, 2.2)))
            }
            val eVal = qNight.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }
            val pEff = RecoveryMath.priorWindow(effSeries, qDay, 28L)
            if (eVal != null && pEff.size >= 2) {
                val base = RecoveryMath.medianOf(pEff) ?: eVal
                val sc = RecoveryMath.robustScale(pEff, floor = 2.5)
                radials.add(mapZToRadial(((eVal - base) / sc).coerceIn(-3.0, 3.0)))
            }
            if (radials.size >= 2) {
                add(qDay.toString() to (radials.average() * 100.0).coerceIn(0.0, 100.0))
            }
        }
    }

    return BiometricRadarResult(
        state = CardState.Ready,
        latestDate = latestDate.toString(),
        validNights = validNights,
        axes = axes,
        balanceScorePct = scorePct,
        strainAlert = strainAlert,
        strongestAxis = strongest,
        limitingAxis = limiting,
        historyScores = historyScores,
    )
}

private fun mapZToRadial(z: Double): Double {
    if (!z.isFinite()) return 0.50
    return (0.50 + 0.22 * z).coerceIn(0.08, 0.98)
}

private fun classifyRadialTier(radial: Double): RadarAxisTier = when {
    radial >= 0.60 -> RadarAxisTier.STRONG
    radial >= 0.38 -> RadarAxisTier.STEADY
    radial >= 0.22 -> RadarAxisTier.WATCH
    else -> RadarAxisTier.LOW
}

// ── Widget 2: Daytime Restorative State Ribbon (Day-1 Live) ─────────────────────────────────
// Verkuil 2016 · Kistler 1998 · Shaffer & Ginsberg 2017

enum class RestorativeZone(val label: String) {
    RESTORED("Restored"),
    RELAXED("Relaxed"),
    ENGAGED("Engaged"),
    HIGH_LOAD("High Load"),
}

data class RestorativeBucket(
    val slotIndex: Int,          // 0..95 (15-min slot in local day)
    val startHour: Double,       // decimal local hour, e.g. 9.25 = 09:15
    val durationMin: Int,        // 15 for raw/profile buckets, 60 for hourly-only fallback
    val timeLabel: String,       // "HH:mm"
    val arousalScore: Double,    // 4.0..96.0 (lower = restored, higher = high load)
    val zone: RestorativeZone,
    val hrBpm: Double,
    val rmssdMs: Double?,
    val tempC: Double?,
    val met: Double?,
    val isActiveMovement: Boolean,
)

data class DaytimeRestorativeResult(
    val state: CardState,
    val targetDate: String?,
    val isToday: Boolean,
    val buckets: List<RestorativeBucket>,
    val hrRefBpm: Double?,
    val hrvRefMs: Double?,
    val restoredMin: Int,
    val relaxedMin: Int,
    val engagedMin: Int,
    val highLoadMin: Int,
    val totalObservedMin: Int,
    val usesHourlyFallback: Boolean,
)

private class MutableSlotSignals {
    val hrSamples = ArrayList<Double>()
    val ibiSamples = ArrayList<Double>()
    val tempSamples = ArrayList<Double>()
    val metSamples = ArrayList<Double>()
    val motionSecSamples = ArrayList<Double>()
}

fun computeDaytimeRestorativeRibbon(
    ctx: CardContext,
    zone: ZoneId = ZoneId.systemDefault(),
): DaytimeRestorativeResult {
    val today = safeInstantOfEpochSecond(ctx.nowUnix).atZone(zone).toLocalDate()
    val hourlyPayload = decodeHourlyHr(ctx.hourlyHrRaw)

    // Pass 1: Collect dated slots from raw ring events (Day-1 live path).
    val rawDaySlots = TreeMap<LocalDate, MutableMap<Int, MutableSlotSignals>>()
    fun slotFor(day: LocalDate, slot: Int): MutableSlotSignals {
        val dayMap = rawDaySlots.getOrPut(day) { HashMap() }
        return dayMap.getOrPut(slot.coerceIn(0, 95)) { MutableSlotSignals() }
    }

    for (ev in ctx.events) {
        val json = ev.json ?: continue
        val baseUnix = ctx.unixOf(ev) ?: continue
        if (!isValidEpochSec(baseUnix)) continue
        when (ev.tag) {
            TAG_GREEN_IBI_QUALITY, TAG_IBI_EVENT -> {
                val zdt = safeInstantOfEpochSecond(baseUnix).atZone(zone)
                val s = slotFor(zdt.toLocalDate(), zdt.hour * 4 + zdt.minute / 15)
                val hrs = extractJsonDoubles(json, "hr_bpm", "bpm", "hr")
                val ibis = extractJsonDoubles(json, "ibi_ms", "ibi", "ibis")
                for (h in hrs) {
                    if (h in 30.0..220.0) s.hrSamples.add(h)
                }
                for (ibi in ibis) {
                    if (ibi in MIN_VALID_IBI_MS..MAX_VALID_IBI_MS) {
                        s.ibiSamples.add(ibi)
                        if (hrs.isEmpty()) {
                            val derivedHr = 60_000.0 / ibi
                            if (derivedHr in 30.0..220.0) s.hrSamples.add(derivedHr)
                        }
                    }
                }
            }

            TAG_TEMP_EVENT -> {
                val readings = extractJsonDoubles(json, "temps_c", "temp_c", "temp", "temperature")
                    .filter { it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }
                val skinC = readings.maxOrNull() ?: continue
                val zdt = safeInstantOfEpochSecond(baseUnix).atZone(zone)
                slotFor(zdt.toLocalDate(), zdt.hour * 4 + zdt.minute / 15).tempSamples.add(skinC)
            }

            TAG_SLEEP_TEMP_EVENT -> {
                val readings = extractJsonDoubles(json, "temps_c", "temp_c", "temp", "temperature")
                readings.forEachIndexed { idx, c ->
                    if (c in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C) {
                        val sampleUnix = baseUnix + idx.toLong()
                        if (!isValidEpochSec(sampleUnix)) return@forEachIndexed
                        val zdt = safeInstantOfEpochSecond(sampleUnix).atZone(zone)
                        slotFor(zdt.toLocalDate(), zdt.hour * 4 + zdt.minute / 15).tempSamples.add(c)
                    }
                }
            }

            TAG_ACTIVITY_INFO -> {
                val metArr = json["met"] as? JsonArray ?: continue
                metArr.forEachIndexed { idx, elem ->
                    val met = (elem as? JsonPrimitive)?.doubleOrNull ?: return@forEachIndexed
                    if (!met.isFinite() || met !in MIN_VALID_MET..MAX_VALID_MET) return@forEachIndexed
                    val sampleUnix = baseUnix + idx.toLong() * 60L
                    if (!isValidEpochSec(sampleUnix)) return@forEachIndexed
                    val zdt = safeInstantOfEpochSecond(sampleUnix).atZone(zone)
                    slotFor(zdt.toLocalDate(), zdt.hour * 4 + zdt.minute / 15).metSamples.add(met)
                }
            }

            TAG_MOTION_EVENT -> {
                val motSec = ev.num("motion_seconds")?.takeIf { it.isFinite() && it >= 0.0 }
                val lowInt = ev.num("low_intensity")?.takeIf { it.isFinite() && it >= 0.0 }
                val proxy = motSec ?: lowInt?.let { it * 10.0 } ?: continue
                val zdt = safeInstantOfEpochSecond(baseUnix).atZone(zone)
                slotFor(zdt.toLocalDate(), zdt.hour * 4 + zdt.minute / 15).motionSecSamples.add(proxy)
            }
        }
    }

    // Merge telemetry temps as a gentle fallback when raw events did not include tag 70 directly.
    for ((unixSec, tempC) in ctx.telemetry.tempsC) {
        if (!isValidEpochSec(unixSec) || !tempC.isFinite() || tempC !in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C) continue
        val zdt = safeInstantOfEpochSecond(unixSec).atZone(zone)
        val dayMap = rawDaySlots[zdt.toLocalDate()] ?: continue
        val slot = zdt.hour * 4 + zdt.minute / 15
        val existing = dayMap[slot]
        if (existing != null && existing.tempSamples.isEmpty()) {
            existing.tempSamples.add(tempC)
        }
    }

    // Index hourlyHrRaw bins by LocalDate -> hour -> median bpm.
    val hourlyHrByDay = TreeMap<LocalDate, MutableMap<Int, MutableList<Double>>>()
    if (hourlyPayload != null) {
        for (bin in hourlyPayload.bins) {
            if (bin.hour !in 0..23) continue
            val bpm = bin.median?.takeIf { it.isFinite() && it in 30.0..220.0 }
                ?: listOfNotNull(bin.low, bin.high, bin.min, bin.max)
                    .filter { it.isFinite() && it in 30.0..220.0 }
                    .let { if (it.isEmpty()) null else it.average() }
                ?: continue
            val day = parseStoredLocalDay(bin.ymd)
                ?: bin.unix.takeIf(::isValidEpochSec)?.let { safeInstantOfEpochSecond(it).atZone(zone).toLocalDate() }
                ?: continue
            val hourMap = hourlyHrByDay.getOrPut(day) { HashMap() }
            hourMap.getOrPut(bin.hour) { ArrayList() }.add(bpm)
        }
    }

    // Choose target day: prefer today if it has HR samples, otherwise the newest day with HR data.
    val daysWithRawHr = rawDaySlots.entries
        .filter { (_, slots) -> slots.values.any { it.hrSamples.isNotEmpty() } }
        .map { it.key }
    val allHrDays = (daysWithRawHr + hourlyHrByDay.keys).distinct().sorted()
    val targetDay = when {
        allHrDays.contains(today) -> today
        else -> allHrDays.lastOrNull()
    }

    if (targetDay == null) {
        return emptyRestorativeResult(null, false)
    }

    // Determine sleeping minute intervals on targetDay so overnight sleep is excluded.
    val sleepRangesMin = extractSleepMinutesOnDay(ctx.summary, targetDay)
    fun isDuringSleep(centerMin: Int): Boolean =
        sleepRangesMin.any { (startM, endM) -> centerMin in startM..endM }

    val targetDayStr = targetDay.toString()
    val profile96 = ctx.summary.activityProfile[targetDayStr]?.takeIf { it.size >= 24 }
    val rawSlotsForDay = rawDaySlots[targetDay].orEmpty()
    val hourlyForDay = hourlyHrByDay[targetDay].orEmpty()

    // Determine whether we have 15-min native granularity (raw HR or hourly HR + 15-min profile).
    val hasRawHrOnDay = rawSlotsForDay.values.any { it.hrSamples.isNotEmpty() }
    val usesHourlyOnly = !hasRawHrOnDay && profile96 == null

    data class RawBucketPrep(
        val slot: Int,
        val durationMin: Int,
        val hr: Double,
        val rmssd: Double?,
        val tempC: Double?,
        val met: Double?,
    )

    val prepped = ArrayList<RawBucketPrep>()
    if (!usesHourlyOnly) {
        for (slot in 0 until 96) {
            val centerMin = slot * 15 + 7
            if (isDuringSleep(centerMin)) continue
            val raw = rawSlotsForDay[slot]
            val hour = slot / 4
            val hr = raw?.hrSamples?.takeIf { it.isNotEmpty() }?.let { RecoveryMath.medianOf(it) }
                ?: hourlyForDay[hour]?.let { RecoveryMath.medianOf(it) }
                ?: continue
            val rmssd = raw?.ibiSamples?.let { computeCleanRmssd(it) }
            val tempC = raw?.tempSamples?.takeIf { it.isNotEmpty() }?.let { RecoveryMath.medianOf(it) }
            val met = when {
                raw != null && raw.metSamples.isNotEmpty() -> RecoveryMath.meanOf(raw.metSamples)
                profile96 != null -> {
                    val idx = ((slot.toDouble() / 96.0) * profile96.size).toInt().coerceIn(0, profile96.lastIndex)
                    profile96[idx].takeIf { it.isFinite() && it >= 0.0 }?.let { 1.0 + it }
                }
                raw != null && raw.motionSecSamples.isNotEmpty() -> {
                    val meanMot = RecoveryMath.meanOf(raw.motionSecSamples) ?: 0.0
                    1.0 + (meanMot / 15.0).coerceIn(0.0, 5.0)
                }
                else -> null
            }
            prepped.add(RawBucketPrep(slot = slot, durationMin = 15, hr = hr, rmssd = rmssd, tempC = tempC, met = met))
        }
    } else {
        for (hour in 0 until 24) {
            val centerMin = hour * 60 + 30
            if (isDuringSleep(centerMin)) continue
            val hr = hourlyForDay[hour]?.let { RecoveryMath.medianOf(it) } ?: continue
            prepped.add(RawBucketPrep(slot = hour * 4, durationMin = 60, hr = hr, rmssd = null, tempC = null, met = null))
        }
    }

    val gate = CardState.gate("15 minute daytime wear intervals", prepped.size, RESTORATIVE_RIBBON_MIN_BUCKETS)
    if (prepped.isEmpty()) {
        return emptyRestorativeResult(targetDayStr, targetDay == today)
    }

    // Personal physiological anchors (with Day-1 live self-calibrating fallback).
    val recentNights = RecoveryMath.primaryNightsByWakeDay(ctx.summary).values.toList().takeLast(7)
    val recentRhrs = recentNights.mapNotNull { RecoveryMath.validRhr(it.rhr) }
    val recentHrvs = recentNights.mapNotNull { RecoveryMath.validHrv(it.hrvMs) }

    val hrRef = RecoveryMath.medianOf(recentRhrs)
        ?: quantileLinear(prepped.map { it.hr }, 0.10)?.coerceAtLeast(40.0)
        ?: prepped.minOf { it.hr }.coerceAtLeast(40.0)

    val dayRmssds = prepped.mapNotNull { it.rmssd }
    val hrvRef = if (dayRmssds.size >= 3) {
        RecoveryMath.medianOf(dayRmssds)
    } else {
        RecoveryMath.medianOf(recentHrvs) ?: RecoveryMath.medianOf(dayRmssds)
    }

    val dayTemps = prepped.mapNotNull { it.tempC }
    val tempRef = if (dayTemps.size >= 3) RecoveryMath.medianOf(dayTemps) else null

    val buckets = ArrayList<RestorativeBucket>(prepped.size)
    var restoredMin = 0
    var relaxedMin = 0
    var engagedMin = 0
    var highLoadMin = 0

    for (b in prepped) {
        val metEff = b.met ?: 1.15
        val isActive = metEff >= 2.2
        val score = if (isActive) {
            (52.0 + ((metEff - 2.2) / 4.0) * 20.0).coerceIn(52.0, 72.0)
        } else {
            val hrMetabolic = hrRef + 12.0 * max(0.0, metEff - 1.2)
            val hrScale = max(8.0, hrRef * 0.16)
            val hrExcess = (b.hr - hrMetabolic) / hrScale

            var weightedSum = 0.50 * hrExcess
            var totalWeight = 0.50

            if (b.rmssd != null && hrvRef != null && hrvRef > 1.0 && b.rmssd > 1.0) {
                val hrvDrop = (ln(hrvRef) - ln(b.rmssd)) / 0.45
                weightedSum += 0.35 * hrvDrop
                totalWeight += 0.35
            }
            if (b.tempC != null && tempRef != null) {
                val vasoDrop = ((tempRef - b.tempC) / 1.5).coerceIn(-0.8, 1.5)
                weightedSum += 0.15 * vasoDrop
                totalWeight += 0.15
            }

            val rawZ = weightedSum / totalWeight
            (40.0 + 24.0 * rawZ).coerceIn(4.0, 96.0)
        }

        val zoneLabel = when {
            isActive -> RestorativeZone.ENGAGED
            score < 28.0 -> RestorativeZone.RESTORED
            score < 50.0 -> RestorativeZone.RELAXED
            score < 74.0 -> RestorativeZone.ENGAGED
            else -> RestorativeZone.HIGH_LOAD
        }

        when (zoneLabel) {
            RestorativeZone.RESTORED -> restoredMin += b.durationMin
            RestorativeZone.RELAXED -> relaxedMin += b.durationMin
            RestorativeZone.ENGAGED -> engagedMin += b.durationMin
            RestorativeZone.HIGH_LOAD -> highLoadMin += b.durationMin
        }

        val totalMins = b.slot * 15
        buckets.add(
            RestorativeBucket(
                slotIndex = b.slot,
                startHour = totalMins / 60.0,
                durationMin = b.durationMin,
                timeLabel = "%02d:%02d".format(totalMins / 60, totalMins % 60),
                arousalScore = score,
                zone = zoneLabel,
                hrBpm = b.hr,
                rmssdMs = b.rmssd,
                tempC = b.tempC,
                met = b.met,
                isActiveMovement = isActive,
            )
        )
    }

    return DaytimeRestorativeResult(
        state = gate,
        targetDate = targetDayStr,
        isToday = targetDay == today,
        buckets = buckets,
        hrRefBpm = hrRef,
        hrvRefMs = hrvRef,
        restoredMin = restoredMin,
        relaxedMin = relaxedMin,
        engagedMin = engagedMin,
        highLoadMin = highLoadMin,
        totalObservedMin = restoredMin + relaxedMin + engagedMin + highLoadMin,
        usesHourlyFallback = usesHourlyOnly,
    )
}

private fun emptyRestorativeResult(targetDate: String?, isToday: Boolean): DaytimeRestorativeResult =
    DaytimeRestorativeResult(
        state = CardState.gate("15 minute daytime wear intervals", 0, RESTORATIVE_RIBBON_MIN_BUCKETS),
        targetDate = targetDate,
        isToday = isToday,
        buckets = emptyList(),
        hrRefBpm = null,
        hrvRefMs = null,
        restoredMin = 0,
        relaxedMin = 0,
        engagedMin = 0,
        highLoadMin = 0,
        totalObservedMin = 0,
        usesHourlyFallback = false,
    )

// ── Widget 3: 2D Training Zone Quadrant Map + 14-Day Comet Trail ────────────────────────────
// Impellizzeri 2019 · Kellmann 2018

enum class TrainingZone(val label: String, val guidance: String) {
    PRIMED("Primed", "Low recent load paired with strong autonomic recovery."),
    BUILD("Build", "Higher recent load while recovery stays at or above your baseline."),
    RECOVER("Recover", "Lower recent load alongside muted recovery signals."),
    OVERREACH("Overreach", "Heavy recent load paired with suppressed recovery signals."),
}

data class TrainingTrailPoint(
    val date: String,
    val strainZ: Double,       // [-2.5, +2.5], 3-day rolling external load z-score
    val recoveryZ: Double,     // [-2.5, +2.5], autonomic recovery z-score (+lnHRV, -RHR)
    val zone: TrainingZone,
    val load3d: Double,
    val hrvMs: Double?,
    val rhrBpm: Double?,
)

data class TrainingQuadrantResult(
    val state: CardState,
    val pairedDays: Int,
    val loadSource: ExternalLoadSource,
    val trail: List<TrainingTrailPoint>,  // oldest -> newest, up to 14 days
    val latestZone: TrainingZone?,
    val driftStrain7d: Double?,
    val driftRecovery7d: Double?,
    val primedDays: Int,
    val buildDays: Int,
    val recoverDays: Int,
    val overreachDays: Int,
    val allTrail: List<TrainingTrailPoint> = trail,
)

fun computeTrainingQuadrantTrail(summary: Summary): TrainingQuadrantResult {
    val nights = RecoveryMath.primaryNightsByWakeDay(summary)
    val loadSeries = extractDailyExternalLoads(summary)
    val loadByDate = loadSeries.byDate

    data class PairedDay(
        val date: LocalDate,
        val load3d: Double,
        val lnHrv: Double?,
        val hrvMs: Double?,
        val rhr: Double?,
    )

    val paired = ArrayList<PairedDay>()
    for ((day, night) in nights) {
        val hrv = RecoveryMath.validHrv(night.hrvMs)
        val rhr = RecoveryMath.validRhr(night.rhr)
        if (hrv == null && rhr == null) continue

        // Prefer 3-day rolling window ending on day (or prior 3 days if today's activity has not synced yet).
        val sameDayWin = listOfNotNull(
            loadByDate[day.minusDays(2)],
            loadByDate[day.minusDays(1)],
            loadByDate[day],
        )
        val priorDayWin = listOfNotNull(
            loadByDate[day.minusDays(3)],
            loadByDate[day.minusDays(2)],
            loadByDate[day.minusDays(1)],
        )
        val chosenWin = if (loadByDate.containsKey(day)) sameDayWin else priorDayWin
        if (chosenWin.isEmpty()) continue
        val load3d = RecoveryMath.meanOf(chosenWin) ?: continue

        paired.add(
            PairedDay(
                date = day,
                load3d = load3d,
                lnHrv = hrv?.let { ln(it) },
                hrvMs = hrv,
                rhr = rhr,
            )
        )
    }

    val totalPaired = paired.size
    if (totalPaired < TRAINING_QUADRANT_MIN_PAIRED) {
        return TrainingQuadrantResult(
            state = CardState.gate("days with load and recovery", totalPaired, TRAINING_QUADRANT_MIN_PAIRED),
            pairedDays = totalPaired,
            loadSource = loadSeries.source,
            trail = emptyList(),
            latestZone = null,
            driftStrain7d = null,
            driftRecovery7d = null,
            primedDays = 0,
            buildDays = 0,
            recoverDays = 0,
            overreachDays = 0,
        )
    }

    val working = paired
    val loadPairs = working.map { it.date to it.load3d }
    val lnHrvPairs = working.mapNotNull { p -> p.lnHrv?.let { p.date to it } }
    val rhrPairs = working.mapNotNull { p -> p.rhr?.let { p.date to it } }

    // Evaluate strictly causal z-scores across all eligible paired days.
    val trailAll = ArrayList<TrainingTrailPoint>(working.size)

    for (i in working.indices) {
        val p = working[i]
        val priorLoads = RecoveryMath.priorWindow(loadPairs, p.date, 28L)
        if (priorLoads.size < 2) continue

        val baseLoad = RecoveryMath.medianOf(priorLoads) ?: continue
        val loadScale = RecoveryMath.robustScale(priorLoads, floor = max(1.0, baseLoad * 0.12))
        val strainZ = ((p.load3d - baseLoad) / loadScale).coerceIn(-2.5, 2.5)

        val priorLnHrv = RecoveryMath.priorWindow(lnHrvPairs, p.date, 28L)
        val priorRhr = RecoveryMath.priorWindow(rhrPairs, p.date, 28L)

        val hrvZ = if (p.lnHrv != null && priorLnHrv.size >= 2) {
            val med = RecoveryMath.medianOf(priorLnHrv) ?: p.lnHrv
            val sd = RecoveryMath.robustScale(priorLnHrv, floor = 0.08)
            ((p.lnHrv - med) / sd).coerceIn(-3.0, 3.0)
        } else {
            null
        }

        val rhrZ = if (p.rhr != null && priorRhr.size >= 2) {
            val med = RecoveryMath.medianOf(priorRhr) ?: p.rhr
            val sd = RecoveryMath.robustScale(priorRhr, floor = 1.5)
            ((p.rhr - med) / sd).coerceIn(-3.0, 3.0)
        } else {
            null
        }

        val recZ = when {
            hrvZ != null && rhrZ != null -> (0.5 * hrvZ - 0.5 * rhrZ).coerceIn(-2.5, 2.5)
            hrvZ != null -> hrvZ.coerceIn(-2.5, 2.5)
            rhrZ != null -> (-rhrZ).coerceIn(-2.5, 2.5)
            else -> continue
        }

        trailAll.add(
            TrainingTrailPoint(
                date = p.date.toString(),
                strainZ = strainZ,
                recoveryZ = recZ,
                zone = classifyTrainingZone(strainZ, recZ),
                load3d = p.load3d,
                hrvMs = p.hrvMs,
                rhrBpm = p.rhr,
            )
        )
    }

    val trail = trailAll.takeLast(14)
    if (trail.size < 3) {
        return TrainingQuadrantResult(
            state = CardState.gate("days with load and recovery", minOf(totalPaired, TRAINING_QUADRANT_MIN_PAIRED - 1), TRAINING_QUADRANT_MIN_PAIRED),
            pairedDays = totalPaired,
            loadSource = loadSeries.source,
            trail = trail,
            latestZone = null,
            driftStrain7d = null,
            driftRecovery7d = null,
            primedDays = 0,
            buildDays = 0,
            recoverDays = 0,
            overreachDays = 0,
        )
    }

    val latest = trail.last()
    val refIdx = max(0, trail.lastIndex - 6)
    val refPt = trail[refIdx]

    return TrainingQuadrantResult(
        state = CardState.Ready,
        pairedDays = totalPaired,
        loadSource = loadSeries.source,
        trail = trail,
        latestZone = latest.zone,
        driftStrain7d = latest.strainZ - refPt.strainZ,
        driftRecovery7d = latest.recoveryZ - refPt.recoveryZ,
        primedDays = trail.count { it.zone == TrainingZone.PRIMED },
        buildDays = trail.count { it.zone == TrainingZone.BUILD },
        recoverDays = trail.count { it.zone == TrainingZone.RECOVER },
        overreachDays = trail.count { it.zone == TrainingZone.OVERREACH },
        allTrail = trailAll,
    )
}

private fun classifyTrainingZone(strainZ: Double, recoveryZ: Double): TrainingZone = when {
    strainZ < 0.0 && recoveryZ >= 0.0 -> TrainingZone.PRIMED
    strainZ >= 0.0 && recoveryZ >= 0.0 -> TrainingZone.BUILD
    strainZ < 0.0 && recoveryZ < 0.0 -> TrainingZone.RECOVER
    else -> TrainingZone.OVERREACH
}

// ── Shared pure-JVM helpers ─────────────────────────────────────────────────────────────────

private fun extractJsonDoubles(json: JsonObject, vararg keys: String): List<Double> {
    for (key in keys) {
        val elem: JsonElement = json[key] ?: continue
        when (elem) {
            is JsonArray -> {
                val out = ArrayList<Double>(elem.size)
                for (item in elem) {
                    val v = (item as? JsonPrimitive)?.doubleOrNull
                    if (v != null && v.isFinite()) out.add(v)
                }
                if (out.isNotEmpty()) return out
            }
            is JsonPrimitive -> {
                val v = elem.doubleOrNull
                if (v != null && v.isFinite()) return listOf(v)
            }
            else -> Unit
        }
    }
    return emptyList()
}

internal fun computeCleanRmssd(ibisMs: List<Double>): Double? {
    if (ibisMs.size < MIN_RMSSD_PAIRS + 1) return null
    var sumSq = 0.0
    var pairs = 0
    for (i in 1 until ibisMs.size) {
        val prev = ibisMs[i - 1]
        val curr = ibisMs[i]
        if (prev !in MIN_VALID_IBI_MS..MAX_VALID_IBI_MS) continue
        if (curr !in MIN_VALID_IBI_MS..MAX_VALID_IBI_MS) continue
        val diff = curr - prev
        if (abs(diff) > MAX_IBI_STEP_DIFF_MS) continue
        sumSq += diff * diff
        pairs++
    }
    if (pairs < MIN_RMSSD_PAIRS) return null
    val rmssd = sqrt(sumSq / pairs.toDouble())
    return rmssd.takeIf { it.isFinite() && it in 5.0..250.0 }
}

private fun extractSleepMinutesOnDay(summary: Summary, targetDay: LocalDate): List<Pair<Int, Int>> {
    val ranges = ArrayList<Pair<Int, Int>>()
    val targetEpochMinStart = targetDay.toEpochDay() * 1440L
    val targetEpochMinEnd = targetEpochMinStart + 1440L

    for (night in summary.nights) {
        val inBed = night.inBedH?.takeIf { it.isFinite() && it >= 3.0 && it <= 24.0 } ?: continue
        val onsetDate = parseStoredLocalDay(night.ymd) ?: continue
        val startMin = parseHmMinutes(night.start) ?: continue
        val endMin = parseHmMinutes(night.end) ?: continue

        val startAbs = onsetDate.toEpochDay() * 1440L + startMin
        val endAbs = if (endMin < startMin) {
            (onsetDate.toEpochDay() + 1L) * 1440L + endMin
        } else if (endMin == startMin) {
            startAbs + (inBed * 60.0).roundToInt().toLong()
        } else {
            onsetDate.toEpochDay() * 1440L + endMin
        }

        val overlapStart = max(startAbs, targetEpochMinStart)
        val overlapEnd = min(endAbs, targetEpochMinEnd)
        if (overlapEnd > overlapStart) {
            ranges.add((overlapStart - targetEpochMinStart).toInt() to (overlapEnd - targetEpochMinStart).toInt())
        }
    }
    return ranges
}

private fun parseHmMinutes(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split(":")
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h * 60 + m
}

private fun quantileLinear(values: List<Double>, p: Double): Double? {
    val sorted = values.filter { it.isFinite() }.sorted()
    if (sorted.isEmpty()) return null
    if (sorted.size == 1) return sorted[0]
    val idx = p.coerceIn(0.0, 1.0) * (sorted.size - 1)
    val lo = floor(idx).toInt().coerceIn(0, sorted.lastIndex)
    val hi = min(lo + 1, sorted.lastIndex)
    if (lo == hi) return sorted[lo]
    val frac = idx - lo
    val interp = sorted[lo] * (1.0 - frac) + sorted[hi] * frac
    return if (interp.isFinite()) interp else sorted[lo]
}

internal fun formatHoursCompact(hours: Double): String {
    if (!hours.isFinite() || hours <= 0.0) return "n/a"
    val totalMin = Math.round(hours * 60.0)
    val h = totalMin / 60L
    val m = totalMin % 60L
    return "${h}h ${"%02d".format(m)}m"
}

internal fun formatMinutesCompact(minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    val h = safe / 60
    val m = safe % 60
    return if (h > 0) "${h}h ${"%02d".format(m)}m" else "${m}m"
}

private fun formatSignedSd(z: Double): String {
    if (!z.isFinite()) return "0.0 SD"
    val normalized = if (abs(z) < 0.05) 0.0 else z
    return "%+.1f SD".format(normalized)
}
