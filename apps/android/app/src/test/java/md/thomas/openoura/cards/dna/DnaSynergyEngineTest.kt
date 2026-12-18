package md.thomas.openoura.cards.dna

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Cardio
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Fitness
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import md.thomas.openoura.dna.DnaGenoInterp
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.DnaReport
import md.thomas.openoura.dna.DnaScoreBand
import md.thomas.openoura.dna.DnaScoreResult
import md.thomas.openoura.dna.DnaTraitResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DnaSynergyEngineTest {

    private fun sampleDnaSuite(
        chronotypeFrac: Double = 0.85,    // Morning lark
        enduranceFrac: Double = 0.80,     // Endurance leaning
        lipidsFrac: Double = 0.15,        // Low lipid risk -> favorable (0.85 after inversion)
        comtGenotype: String = "GG",      // Warrior -> 0.85 steady vagal tone
        adaGenotype: String = "GA",       // Deeper slow-wave sleep
    ): DnaPanelsEngine.DnaSuiteSnapshot {
        val report = DnaReport(
            file = "sample_genome.txt",
            build = "GRCh37",
            traits = listOf(
                DnaTraitResult(
                    id = "ada_sleep",
                    name = "ADA Slow-Wave Sleep",
                    category = "sleep",
                    rsid = "rs73598374",
                    found = true,
                    genotype = adaGenotype,
                    interp = DnaGenoInterp(label = "Deeper SWS", magnitude = "good"),
                ),
                DnaTraitResult(
                    id = "comt_val158met",
                    name = "COMT Val158Met",
                    category = "neuro",
                    rsid = "rs4680",
                    found = true,
                    genotype = comtGenotype,
                    interp = DnaGenoInterp(label = "Warrior", magnitude = "good"),
                ),
                DnaTraitResult(
                    id = "apoe_1",
                    name = "APOE rs429358",
                    category = "cardio",
                    rsid = "rs429358",
                    found = true,
                    genotype = "TT",
                    interp = DnaGenoInterp(label = "No e4", magnitude = "good"),
                ),
                DnaTraitResult(
                    id = "apoe_2",
                    name = "APOE rs7412",
                    category = "cardio",
                    rsid = "rs7412",
                    found = true,
                    genotype = "CT",
                    interp = DnaGenoInterp(label = "e2/e3", magnitude = "good"),
                ),
                DnaTraitResult(
                    id = "actn3",
                    name = "ACTN3",
                    category = "athletic",
                    rsid = "rs1815739",
                    found = true,
                    genotype = "TT",
                    interp = DnaGenoInterp(label = "Endurance", magnitude = "good"),
                ),
            ),
            scores = listOf(
                DnaScoreResult(
                    id = "sleep-chronotype-morning",
                    name = "Morning Chronotype",
                    category = "sleep",
                    source = "builtin",
                    metric = "band",
                    matched = 5,
                    total = 5,
                    fraction = chronotypeFrac,
                    band = DnaScoreBand(label = "Morning leaning", magnitude = "good"),
                ),
                DnaScoreResult(
                    id = "endurance-vs-power",
                    name = "Endurance vs Power",
                    category = "athletic",
                    source = "builtin",
                    metric = "band",
                    matched = 4,
                    total = 4,
                    fraction = enduranceFrac,
                    band = DnaScoreBand(label = "Endurance leaning", magnitude = "good"),
                ),
                DnaScoreResult(
                    id = "cardiometabolic-lipids",
                    name = "Cardiometabolic Lipids",
                    category = "cardio",
                    source = "builtin",
                    metric = "band",
                    matched = 7,
                    total = 7,
                    fraction = lipidsFrac,
                    band = DnaScoreBand(label = "Lower load", magnitude = "good"),
                ),
            ),
        )
        return DnaPanelsEngine.buildSuite(report)
    }

    @Test
    fun synergyGatesCleanlyWhenNoDnaReportLoaded() {
        val model = computeDnaRingSynergy(dnaSuite = null, summary = Summary())
        assertTrue(model.state is CardState.NeedsData)
        assertTrue(model.tracks.isEmpty())
        assertEquals(0, model.matchedTrackCount)
    }

    @Test
    fun synergyIsDayOneLiveWithGracefulWaitingForRingBaselineMarkers() {
        val suite = sampleDnaSuite()
        val model = computeDnaRingSynergy(dnaSuite = suite, summary = Summary())

        assertEquals(CardState.Ready, model.state)
        assertEquals(5, model.tracks.size)
        assertEquals(5, model.dnaReadyTrackCount)
        assertEquals(0, model.matchedTrackCount)
        assertEquals("DNA loaded", model.headline)
        assertNull(model.concordancePct)

        for (track in model.tracks) {
            assertNotNull("Expected DNA position on Day 1 for ${track.id}", track.dnaPosition)
            assertNull("Expected null ring position on Day 1 for ${track.id}", track.ringPosition)
            assertEquals(SynergyAlignment.WAITING_RING, track.alignment)
            assertEquals("Waiting for ring baseline", track.ringValueLabel)
            assertNotNull(track.ringRequirementHint)
        }
    }

    @Test
    fun synergyComputesFullFiveTrackAlignmentWhenRingMatchesGenetics() {
        val suite = sampleDnaSuite(
            chronotypeFrac = 0.85, // Morning lark
            enduranceFrac = 0.82,  // Endurance
            lipidsFrac = 0.12,     // Very favorable lipids -> ~0.85
            comtGenotype = "GG",   // Steady vagal tone -> 0.85
            adaGenotype = "GA",    // Deeper SWS -> 0.78
        )
        val base = LocalDate.of(2026, 12, 1)
        val nights = (0 until 7).map { i ->
            NightRow(
                ymd = base.plusDays(i.toLong()).toString(),
                start = "22:00", // midpoint = 02:15 (morning lark!)
                end = "06:30",
                inBedH = 8.5,    // long + deep sleep
                deepPct = 22.0,
                hrvMs = 95.0,    // high vagal tone for age 30
                rhr = 47.0,      // endurance resting HR
            )
        }
        val daily = (0 until 7).associate { i ->
            base.plusDays(i.toLong()).toString() to DailyStat(steps = 11_500.0)
        }
        val summary = Summary(
            nights = nights,
            activityDaily = daily,
            profile = Profile(age = 30.0, sex = "M"),
            fitness = Fitness(vo2max = 54.0),
            cardio = Cardio(vascularAge = 24.0, chronologicalAge = 30.0), // 6 yr younger -> favorable!
        )

        val model = computeDnaRingSynergy(dnaSuite = suite, summary = summary)
        assertEquals(CardState.Ready, model.state)
        assertEquals(5, model.matchedTrackCount)
        assertEquals(5, model.alignedTrackCount)
        assertEquals("5/5 aligned", model.headline)
        assertTrue("Expected high concordance %, got ${model.concordancePct}", model.concordancePct!! > 82.0)

        for (track in model.tracks) {
            assertEquals("Expected aligned track for ${track.id}", SynergyAlignment.ALIGNED, track.alignment)
            assertNotNull(track.dnaPosition)
            assertNotNull(track.ringPosition)
            assertNotNull(track.alignmentScore)
        }
    }

    @Test
    fun synergyFlagsDivergenceWhenRingLifestyleRunsOppositeToGenetics() {
        val suite = sampleDnaSuite(
            chronotypeFrac = 0.90, // strong genetic morning lark
            comtGenotype = "GG",   // strong Warrior steady genetics (0.85)
        )
        val base = LocalDate.of(2026, 12, 1)
        // Observed ring: very late night owl (02:30 -> 10:00, midpoint 06:15 -> ringPos ~0.04) and very low HRV (24 ms)
        val nights = (0 until 6).map { i ->
            NightRow(
                ymd = base.plusDays(i.toLong()).toString(),
                start = "02:30",
                end = "10:00",
                inBedH = 7.5,
                hrvMs = 24.0,
                rhr = 68.0,
            )
        }
        val summary = Summary(nights = nights, profile = Profile(age = 30.0))

        val model = computeDnaRingSynergy(dnaSuite = suite, summary = summary)
        val chrono = model.tracks.first { it.id == "chronotype" }
        val stress = model.tracks.first { it.id == "stress_hrv" }
        assertEquals(SynergyAlignment.DIVERGENT, chrono.alignment)
        assertEquals(SynergyAlignment.DIVERGENT, stress.alignment)
        assertTrue(chrono.alignmentScore!! < 0.30)
        assertTrue(stress.alignmentScore!! < 0.30)
    }
}
