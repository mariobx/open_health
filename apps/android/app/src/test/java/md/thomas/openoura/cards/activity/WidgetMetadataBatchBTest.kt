package md.thomas.openoura.cards.activity

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.aggregations.MotionSample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.core.AllTimeGraphEngine
import md.thomas.openoura.cards.core.AllTimeRange
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DataTrustLevel
import md.thomas.openoura.cards.core.WidgetMetadataBatchB
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import md.thomas.openoura.cards.rhythm.RhythmTestFixtures
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.IllnessBiomarker
import md.thomas.openoura.data.IllnessResult
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Trend
import md.thomas.openoura.data.Vitals
import md.thomas.openoura.data.WorkoutSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos

/**
 * Contract, style, accuracy, unit, citation, and inspector series tests covering all 43
 * Batch B widgets (`14 activity:*` + `13 body:*` + `16 rhythm:*`).
 */
class WidgetMetadataBatchBTest {

    private val batchBDomains = setOf(
        DataDomain.ACTIVITY,
        DataDomain.BODY,
        DataDomain.RHYTHM,
    )

    private val expectedCatalogIds: Set<String> = DashboardWidgetCatalog.all
        .filter { it.domain in batchBDomains }
        .map { it.id }
        .toSet()

    @Test
    fun metadataCoversExact43BatchBWidgetIdsFromDashboardCatalog() {
        assertEquals(43, expectedCatalogIds.size)
        assertEquals(14, expectedCatalogIds.count { it.startsWith("activity:") })
        assertEquals(13, expectedCatalogIds.count { it.startsWith("body:") })
        assertEquals(16, expectedCatalogIds.count { it.startsWith("rhythm:") })

        assertEquals(expectedCatalogIds, WidgetMetadataBatchB.metadata.keys)
        for (id in expectedCatalogIds) {
            val meta = WidgetMetadataBatchB.forWidget(id)
            assertNotNull("Missing metadata for $id", meta)
            assertEquals(id, meta!!.widgetId)
            val bareKey = id.substringAfter(':')
            assertEquals(meta, WidgetMetadataBatchB.forWidget(bareKey))
        }
    }

    @Test
    fun allProseFieldsObeyMarioWritingStyleWithZeroEmEnOrDoubleHyphenDashes() {
        val bannedAiWords = listOf(
            "delve",
            "tapestry",
            "leverage",
            "utilize",
            "utilization",
            "seamless",
            "pivotal",
            "crucial",
            "landscape",
            "ecosystem",
            "realm",
            "multifaceted",
            "intricate",
            "nuanced",
            "cultivate",
            "bolster",
            "underscore",
            "streamline",
            "embark",
            "testament",
            "meticulous",
            "commendable",
            "moreover",
            "furthermore",
            "additionally",
            "in order to",
            "due to the fact that",
        )

        for ((id, meta) in WidgetMetadataBatchB.metadata) {
            val proseFields = listOfNotNull(
                "plainSubtitle" to meta.plainSubtitle,
                "whatItMeans" to meta.whatItMeans,
                "whatMovesIt" to meta.whatMovesIt,
                meta.trustNote?.let { "trustNote" to it },
                "formulaSummary" to meta.formulaSummary,
            )
            for ((fieldName, text) in proseFields) {
                assertTrue("$id.$fieldName must not be blank", text.isNotBlank())
                assertFalse("$id.$fieldName contains em dash: $text", text.contains('\u2014'))
                assertFalse("$id.$fieldName contains en dash: $text", text.contains('\u2013'))
                assertFalse("$id.$fieldName contains double hyphen: $text", text.contains("--"))
                val lower = text.lowercase()
                for (banned in bannedAiWords) {
                    assertFalse("$id.$fieldName contains banned AI tell '$banned': $text", lower.contains(banned))
                }
            }
            assertTrue("$id.summaryPaths must not be empty", meta.summaryPaths.isNotEmpty())
        }
    }

    @Test
    fun allCitationsAcrossAll43EntriesResolveInCitationRegistry() {
        for ((id, meta) in WidgetMetadataBatchB.metadata) {
            assertTrue("$id must have at least 1 citationKey", meta.citationKeys.isNotEmpty())
            for (key in meta.citationKeys) {
                val resolved = CitationRegistry.lookup(key)
                assertNotNull("Unresolved citationKey '$key' in $id", resolved)
            }
            val joined = meta.citationKeys.joinToString(" · ")
            assertTrue("Unresolved compound citation '$joined' in $id", CitationRegistry.unresolvedTokens(joined).isEmpty())
            assertTrue("Expected resolved refs for '$joined' in $id", CitationRegistry.resolveAll(joined).isNotEmpty())
        }
    }

    @Test
    fun provenanceAndUsaUnitsEnforceSpo2UncalibratedAndStepsAccuracyRules() {
        val spo2Summary = WidgetMetadataBatchB.forWidget("body:body_spo2_summary")!!
        val spo2Dips = WidgetMetadataBatchB.forWidget("body:body_spo2_dips")!!
        assertEquals(DataTrustLevel.UNCALIBRATED, spo2Summary.trustLevel)
        assertEquals(DataTrustLevel.UNCALIBRATED, spo2Dips.trustLevel)
        assertTrue(spo2Summary.whatItMeans.contains("92%"))
        assertTrue(spo2Summary.trustNote!!.contains("105.2"))

        val stepsMeta = WidgetMetadataBatchB.forWidget("activity:activity_steps_tier")!!
        assertEquals(DataTrustLevel.ESTIMATE, stepsMeta.trustLevel)
        assertTrue(stepsMeta.trustNote!!.contains("126"))
        assertTrue(stepsMeta.trustNote!!.contains("127"))

        val energyMeta = WidgetMetadataBatchB.forWidget("activity:activity_energy_pal")!!
        assertEquals(DataTrustLevel.ESTIMATE, energyMeta.trustLevel)
        assertTrue(energyMeta.trustNote!!.contains("Schofield"))

        // Check USA units across user-facing prose (plainSubtitle, whatItMeans, whatMovesIt)
        val forbiddenMetricTokens = listOf("°c", " km", " kg", " cm")
        for ((id, meta) in WidgetMetadataBatchB.metadata) {
            val userCopy = "${meta.plainSubtitle} ${meta.whatItMeans} ${meta.whatMovesIt}".lowercase()
            for (badUnit in forbiddenMetricTokens) {
                assertFalse("$id leaked non-USA unit '$badUnit' in user copy: $userCopy", userCopy.contains(badUnit))
            }
        }
    }

    @Test
    fun buildInspectorSeriesReturnsNonNullFiniteDailyHistoryAndRowsForAll43Widgets() {
        val ctx = buildRichBatchBContext()

        // Unknown / non-Batch-B IDs return null so Batch A/B/C chaining works cleanly
        assertNull(WidgetMetadataBatchB.buildInspectorSeries("heart:live_hr", ctx, ZoneOffset.UTC))
        assertNull(WidgetMetadataBatchB.buildInspectorSeries("sleep:sleep_debt", ctx, ZoneOffset.UTC))
        assertNull(WidgetMetadataBatchB.buildInspectorSeries("unknown:missing", ctx, ZoneOffset.UTC))

        for (id in expectedCatalogIds) {
            val series = WidgetMetadataBatchB.buildInspectorSeries(id, ctx, ZoneOffset.UTC)
            assertNotNull("Expected non-null AllTimeSeriesData for $id", series)
            series!!
            assertTrue("$id title must not be blank", series.title.isNotBlank())
            assertTrue("$id unit must not be blank", series.unit.isNotBlank())
            assertTrue("$id showAverageLine must be true", series.showAverageLine)
            assertTrue("$id points must not be empty", series.points.isNotEmpty())
            assertTrue("$id points must all be finite", series.points.all { it.value.isFinite() })
            assertTrue("$id detailRows must not be empty", series.detailRows.isNotEmpty())

            // Chronological order check
            for (i in 1 until series.points.size) {
                assertTrue(
                    "$id points out of chronological order at $i: ${series.points[i - 1].day} > ${series.points[i].day}",
                    series.points[i - 1].day <= series.points[i].day,
                )
            }

            // Verify AllTimeGraphEngine slices 7D, 30D, 90D, 1Y, and ALL cleanly
            for (range in AllTimeRange.entries) {
                val stats = AllTimeGraphEngine.slice(series.points, range)
                assertNotNull("$id failed AllTimeGraphEngine.slice($range)", stats)
                assertTrue(stats!!.mean.isFinite())
            }

            // Zero dashes in inspector output strings
            val stringsToCheck = buildList {
                add(series.title)
                add(series.unit)
                series.emptyHint?.let(::add)
                for (pt in series.points) pt.label?.let(::add)
                for (row in series.detailRows) {
                    add(row.label)
                    add(row.value)
                    row.detail?.let(::add)
                }
            }
            for (s in stringsToCheck) {
                assertFalse("$id inspector string contains em dash: $s", s.contains('\u2014'))
                assertFalse("$id inspector string contains en dash: $s", s.contains('\u2013'))
                assertFalse("$id inspector string contains double hyphen: $s", s.contains("--"))
            }
        }
    }

    @Test
    fun buildInspectorSeriesDegradesGracefullyWhenStepsAreNullWithoutZeroFabrication() {
        val baseContext = buildRichBatchBContext()
        val nullStepsDaily = baseContext.summary.activityDaily.mapValues { (_, st) ->
            st.copy(steps = null, distanceM = null)
        }
        val rawStepEvents = baseContext.events + listOf(
            EventStore.Ev(ds = 900_000L, tag = 126, json = null, cu = baseContext.nowUnix, body = byteArrayOf(1)),
            EventStore.Ev(ds = 900_030L, tag = 127, json = null, cu = baseContext.nowUnix, body = byteArrayOf(2)),
        )
        val ctxNullSteps = baseContext.copy(
            summary = baseContext.summary.copy(activityDaily = nullStepsDaily),
            events = rawStepEvents,
        )

        val stepsSeries = WidgetMetadataBatchB.buildInspectorSeries("activity:activity_steps_tier", ctxNullSteps, ZoneOffset.UTC)!!
        assertTrue("Unverified null steps must produce empty points, never fake 0s", stepsSeries.points.isEmpty())
        assertTrue(stepsSeries.detailRows.any { (it.detail ?: "").contains("126") })

        val distSeries = WidgetMetadataBatchB.buildInspectorSeries("activity:activity_distance_miles", ctxNullSteps, ZoneOffset.UTC)!!
        assertTrue("Unverified null distance must produce empty points", distSeries.points.isEmpty())

        // Streaks & Bests falls back to active kcal history instead of fake 0 step points
        val streaksSeries = WidgetMetadataBatchB.buildInspectorSeries("activity:activity_streaks_bests", ctxNullSteps, ZoneOffset.UTC)!!
        assertEquals("kcal", streaksSeries.unit)
        assertTrue(streaksSeries.points.isNotEmpty())

        // Weekly rhythm switches away from steps to sleep/HRV automatically
        val weeklySeries = WidgetMetadataBatchB.buildInspectorSeries("rhythm:weekly_rhythm", ctxNullSteps, ZoneOffset.UTC)!!
        assertTrue(weeklySeries.points.isNotEmpty())
        assertFalse(weeklySeries.unit == "steps")
    }

    private fun buildRichBatchBContext(): CardContext {
        val startDate = LocalDate.of(2026, 4, 1) // Wednesday
        val numDays = 14
        val lastDay = startDate.plusDays((numDays - 1).toLong())
        val lastDayStartUnix = lastDay.atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        val nowUnix = lastDayStartUnix + 16 * 3600L // 16:00 UTC

        val nights = ArrayList<NightRow>(numDays)
        val activityDaily = LinkedHashMap<String, DailyStat>(numDays)
        val activityProfile = LinkedHashMap<String, List<Double>>(numDays)

        for (i in 0 until numDays) {
            val d = startDate.plusDays(i.toLong())
            val isWeekend = d.dayOfWeek.value >= 6
            val onset = if (isWeekend) "00:30" else "23:00"
            val wake = if (isWeekend) "08:30" else "07:00"
            val onsetYmd = if (isWeekend) d.toString() else d.minusDays(1).toString()
            val spo2Trace = listOf(94.0, 94.0, 93.0, 90.0, 93.5, 94.0, 93.0, 93.0, 89.5, 93.5, 94.0, 93.0)
            val tempTrace = listOf(34.2, 34.9, 35.4, 35.6, 35.5, 35.5, 35.1, 34.8)

            nights.add(
                NightRow(
                    date = onsetYmd,
                    ymd = onsetYmd,
                    start = onset,
                    end = wake,
                    inBedH = if (isWeekend) 8.0 else 8.0,
                    hrvMs = 58.0 + (i % 5) * 2.0,
                    rhr = 53.0 - (i % 3),
                    skinTemp = 35.2 + (i % 4) * 0.08,
                    spo2Mean = 93.0,
                    breathRate = 14.6 + (i % 3) * 0.2,
                    series = NightSeries(
                        spo2 = spo2Trace,
                        temp = tempTrace,
                    ),
                )
            )

            val steps = 8_200.0 + i * 250.0
            activityDaily[d.toString()] = DailyStat(
                activeKcal = 460.0 + i * 15.0,
                totalKcal = 2_240.0 + i * 15.0,
                steps = steps,
                distanceM = steps * 0.762,
            )

            // Biphasic + active circadian 96-bin profile with afternoon peak & vigorous burst
            val peakShift = (i % 3) * 0.25
            val bins = List(96) { slot ->
                val h = slot * 0.25
                val wave24 = 1.6 + 1.2 * cos(2.0 * PI * (h - (14.5 + peakShift)) / 24.0)
                val wave12 = 0.45 * cos(4.0 * PI * (h - 9.0) / 24.0)
                when (slot) {
                    36, 37 -> 6.6
                    else -> (wave24 + wave12).coerceAtLeast(0.4)
                }
            }
            activityProfile[d.toString()] = bins
        }

        val hrBins = ArrayList<RhythmTestFixtures.HrBinSpec>()
        for (i in 0 until 3) {
            val d = lastDay.minusDays((2 - i).toLong()).toString()
            for (h in 0 until 24) {
                val bpm = 64.0 + 11.0 * cos(2.0 * PI * (h - 15.5) / 24.0)
                hrBins.add(RhythmTestFixtures.HrBinSpec(ymd = d, hour = h, median = bpm, min = bpm - 5.0, max = bpm + 7.0))
            }
        }
        val hourlyHrRaw = RhythmTestFixtures.hourlyHrJson(hrBins)

        val tempsC = (0 until 24).map { h ->
            val tempC = if (h >= 20 || h <= 5) 35.6 else 32.8
            (lastDayStartUnix + h * 3600L) to tempC
        }
        val motionSamples = (0 until 10).map { k ->
            MotionSample(unixSec = lastDayStartUnix + 9 * 3600L + k * 30L, motionSeconds = 18.0, lowIntensity = 8.0)
        }

        val metValues = MutableList(120) { idx ->
            when (idx) {
                10, 11 -> 6.8
                40 -> 6.4
                in 60..63 -> 3.8
                else -> 1.6
            }
        }
        val events = listOf(
            EventStore.Ev(
                ds = 10_000L,
                tag = 66,
                json = buildJsonObject { put("unix_time", lastDayStartUnix + 8 * 3600L) },
                cu = nowUnix,
                body = null,
            ),
            EventStore.Ev(
                ds = 10_000L,
                tag = TAG_ACTIVITY_INFO,
                json = buildJsonObject {
                    put("met", JsonArray(metValues.map { JsonPrimitive(it) }))
                },
                cu = nowUnix,
                body = null,
            ),
            EventStore.Ev(
                ds = 10_000L,
                tag = TAG_MOTION_EVENT,
                json = buildJsonObject {
                    put("motion_seconds", 20.0)
                    put("low_intensity", 8.0)
                },
                cu = nowUnix,
                body = null,
            ),
        ) + (1 until 6).map { k ->
            EventStore.Ev(
                ds = 10_000L + k * 300L,
                tag = TAG_MOTION_EVENT,
                json = buildJsonObject {
                    put("motion_seconds", 15.0)
                    put("low_intensity", 6.0)
                },
                cu = nowUnix,
                body = null,
            )
        }

        val symptoms = IllnessResult(
            available = true,
            status = "NO_SIGNS",
            trafficLight = "NO_SIGNS",
            score = 0.18,
            decision = 0,
            date = lastDay.toString(),
            daysWithData = numDays,
            biomarkers = listOf(
                IllnessBiomarker("TemperatureDeviation", 0.1, -0.3, 0.3, false, label = "skin temperature", z = 0.3),
                IllnessBiomarker("AverageBreath", 14.8, 13.8, 15.8, false, label = "respiratory rate", z = 0.1),
            ),
        )

        val workouts = listOf(
            WorkoutSession(
                start = "$lastDay 09:00",
                end = "$lastDay 09:35",
                durationMin = 35,
                label = "walking",
                isWorkout = 0.92,
            ),
        )

        val summary = Summary(
            nights = nights,
            vitals = Vitals(hrv = Trend(baseline = 60.0), rhr = Trend(baseline = 52.0)),
            activityProfile = activityProfile,
            activityDaily = activityDaily,
            profile = Profile(sex = "M", age = 31.0, heightM = 1.78, weightKg = 76.0),
            sleepDebt = SleepDebtSummary(valid = true, needH = 7.8, validDays = numDays),
            symptoms = symptoms,
            workouts = workouts,
        )

        return CardContext(
            summary = summary,
            hourlyHrRaw = hourlyHrRaw,
            telemetry = RawRingTelemetry(tempsC = tempsC, motionSamples = motionSamples),
            events = events,
            nowUnix = nowUnix,
        )
    }
}
