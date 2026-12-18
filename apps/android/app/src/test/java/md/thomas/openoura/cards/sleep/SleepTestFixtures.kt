package md.thomas.openoura.cards.sleep

import md.thomas.openoura.data.NightMetrics
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.SleepDebtDay
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import java.time.LocalDate

/** Deterministic synthetic Summary / NightRow / SleepDebt builders for Sleep domain tests. */
internal object SleepTestFixtures {

    /** Creates an overnight primary night waking on [wakeYmd] (onset = wakeYmd - 1 when crossing midnight). */
    fun night(
        wakeYmd: String,
        start: String = "23:00",
        end: String = "07:00",
        inBedH: Double = 8.0,
        efficiency: Double? = null,
        deepPct: Double? = null,
        lightPct: Double? = null,
        remPct: Double? = null,
        wakePct: Double? = null,
        stages: List<Int>? = null,
        metrics: NightMetrics? = null,
    ): NightRow {
        val wakeDate = LocalDate.parse(wakeYmd)
        val onsetDate = if (end < start) wakeDate.minusDays(1) else wakeDate
        return NightRow(
            ymd = onsetDate.toString(),
            start = start,
            end = end,
            inBedH = inBedH,
            efficiency = efficiency,
            deepPct = deepPct,
            lightPct = lightPct,
            remPct = remPct,
            wakePct = wakePct,
            stages = stages,
            metrics = metrics,
        )
    }

    /** Creates a same-day daytime nap episode on [dayYmd]. */
    fun nap(
        dayYmd: String,
        start: String = "13:30",
        end: String = "14:00",
        inBedH: Double = 0.5,
        metrics: NightMetrics? = null,
        stages: List<Int>? = null,
    ): NightRow = NightRow(
        ymd = dayYmd,
        start = start,
        end = end,
        inBedH = inBedH,
        metrics = metrics,
        stages = stages,
    )

    /** Builds a staged 30-second epoch sequence from `(stageCode to epochCount)` pairs. */
    fun stageRun(vararg pairs: Pair<Int, Int>): List<Int> =
        pairs.flatMap { (code, count) -> List(count) { code } }

    /** Builds a clean realistic 8h staged hypnogram (960 x 30s epochs): 10m SOL, front-loaded deep, 4 REM cycles, 15m WASO. */
    fun textbookHypnogram960(): List<Int> = stageRun(
        4 to 20,  // 10m SOL
        1 to 120, // 60m deep (first half)
        2 to 60,  // 30m light -> REM latency = 180 epochs = 90m
        3 to 30,  // cycle 1 REM (15m)
        2 to 100, // 50m light
        1 to 50,  // 25m deep (first half)
        4 to 10,  // 5m awakening #1
        2 to 60,  // 30m light
        3 to 40,  // cycle 2 REM (20m)
        2 to 120, // 60m light
        4 to 20,  // 10m awakening #2 (long >= 5m)
        2 to 80,  // 40m light
        3 to 60,  // cycle 3 REM (30m)
        2 to 110, // 55m light
        3 to 70,  // cycle 4 REM (35m)
        4 to 10,  // 5m trailing wake
    )

    fun summaryOf(
        nights: List<NightRow> = emptyList(),
        age: Double? = 32.0,
        sleepDebt: SleepDebtSummary? = null,
    ): Summary = Summary(
        nights = nights,
        profile = age?.let { Profile(age = it) },
        sleepDebt = sleepDebt,
    )

    fun debtSummary(
        debtMin: Double = 180.0,
        recentShortfallMin: Double = 45.0,
        valid: Boolean = true,
        needH: Double = 8.0,
        validDays: Int = 10,
        state: String = "low",
        days: List<SleepDebtDay> = defaultDebtDays(14, needH),
    ): SleepDebtSummary = SleepDebtSummary(
        debtMin = debtMin,
        recentShortfallMin = recentShortfallMin,
        valid = valid,
        needH = needH,
        validDays = validDays,
        windowDays = 14,
        state = state,
        days = days,
    )

    fun defaultDebtDays(count: Int, needH: Double = 8.0): List<SleepDebtDay> {
        val anchor = LocalDate.parse("2026-04-14")
        return (count - 1 downTo 0).map { back ->
            val d = anchor.minusDays(back.toLong()).toString()
            val slept = 435.0 // 7h 15m
            val need = needH * 60.0
            SleepDebtDay(
                date = d,
                totalSleepMin = slept,
                sleepNeedMin = need,
                shortfallMin = need - slept,
                cumulativeDebtMin = if (back <= count - 5) 180.0 else null,
                validDays = count - back,
            )
        }
    }
}
