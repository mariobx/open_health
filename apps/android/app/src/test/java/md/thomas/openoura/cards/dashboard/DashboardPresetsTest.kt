package md.thomas.openoura.cards.dashboard

import md.thomas.openoura.cards.activity.buildActivityCardEntries
import md.thomas.openoura.cards.body.buildBodyCardEntries
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.heart.buildHeartCardEntries
import md.thomas.openoura.cards.links.buildLinksCardEntries
import md.thomas.openoura.cards.recovery.buildRecoveryCards
import md.thomas.openoura.cards.rhythm.buildRhythmCardEntries
import md.thomas.openoura.cards.ring.buildRingCardEntries
import md.thomas.openoura.cards.sleep.buildSleepCardEntries
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.TrendMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Pure JVM unit tests covering [DashboardWidgetCatalog], [DashboardPresetsEngine],
 * [DashboardPresetStore], and exact alignment against every live domain card builder
 * and [TrendMetric].
 */
class DashboardPresetsTest {

    private val emptyCtx = CardContext(Summary())

    // ── A. Catalog Integrity & Live Domain Cross-Checks ──────────────────────────────────────

    @Test
    fun `catalog contains exactly 142 widgets with zero duplicate IDs`() {
        val all = DashboardWidgetCatalog.all
        assertEquals(142, all.size)
        val uniqueIds = all.map { it.id }.toSet()
        assertEquals(142, uniqueIds.size)
    }

    @Test
    fun `catalog has exact expected counts per WidgetGroup`() {
        val expected = mapOf(
            WidgetGroup.OVERVIEW to 5,
            WidgetGroup.HEART to 16,
            WidgetGroup.SLEEP to 16,
            WidgetGroup.ACTIVITY to 14,
            WidgetGroup.RECOVERY to 14,
            WidgetGroup.BODY to 13,
            WidgetGroup.RHYTHM to 16,
            WidgetGroup.LINKS to 15,
            WidgetGroup.RING to 12,
            WidgetGroup.TRENDS to 9,
            WidgetGroup.DNA to 12,
        )
        assertEquals(WidgetGroup.entries.size, expected.size)
        for ((group, count) in expected) {
            assertEquals("Mismatch for $group", count, DashboardWidgetCatalog.byGroup(group).size)
        }
        assertEquals(142, expected.values.sum())
    }

    @Test
    fun `every catalog entry has non-blank title, subtitle, and valid namespace prefix`() {
        val expectedPrefixes = mapOf(
            WidgetGroup.OVERVIEW to "overview:",
            WidgetGroup.HEART to "heart:",
            WidgetGroup.SLEEP to "sleep:",
            WidgetGroup.ACTIVITY to "activity:",
            WidgetGroup.RECOVERY to "recovery:",
            WidgetGroup.BODY to "body:",
            WidgetGroup.RHYTHM to "rhythm:",
            WidgetGroup.LINKS to "links:",
            WidgetGroup.RING to "ring:",
            WidgetGroup.TRENDS to "trend:",
            WidgetGroup.DNA to "dna:",
        )
        for (spec in DashboardWidgetCatalog.all) {
            assertTrue("Blank title for ${spec.id}", spec.title.isNotBlank())
            assertTrue("Blank subtitle for ${spec.id}", spec.subtitle.isNotBlank())
            val prefix = expectedPrefixes.getValue(spec.group)
            assertTrue("ID ${spec.id} must start with $prefix", spec.id.startsWith(prefix))
            assertTrue(
                "ID ${spec.id} must have non-empty key",
                spec.id.removePrefix(prefix).isNotBlank(),
            )
        }
    }

    @Test
    fun `domain property matches WidgetGroup across all 128 widgets`() {
        val expectedDomain = mapOf(
            WidgetGroup.OVERVIEW to null,
            WidgetGroup.HEART to DataDomain.HEART,
            WidgetGroup.SLEEP to DataDomain.SLEEP,
            WidgetGroup.ACTIVITY to DataDomain.ACTIVITY,
            WidgetGroup.RECOVERY to DataDomain.RECOVERY,
            WidgetGroup.BODY to DataDomain.BODY,
            WidgetGroup.RHYTHM to DataDomain.RHYTHM,
            WidgetGroup.LINKS to DataDomain.LINKS,
            WidgetGroup.RING to DataDomain.RING,
            WidgetGroup.TRENDS to null,
            WidgetGroup.DNA to null,
        )
        for (spec in DashboardWidgetCatalog.all) {
            assertEquals("Domain mismatch on ${spec.id}", expectedDomain[spec.group], spec.domain)
        }
    }

    @Test
    fun `all 14 heart catalog keys match buildHeartCardEntries exactly in order`() {
        val liveKeys = buildHeartCardEntries(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.HEART)
            .map { it.id.removePrefix(DashboardWidgetCatalog.HEART_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 13 sleep catalog keys match buildSleepCardEntries exactly in order`() {
        val liveKeys = buildSleepCardEntries(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.SLEEP)
            .map { it.id.removePrefix(DashboardWidgetCatalog.SLEEP_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 13 activity catalog keys match buildActivityCardEntries exactly in order`() {
        val liveKeys = buildActivityCardEntries(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.ACTIVITY)
            .map { it.id.removePrefix(DashboardWidgetCatalog.ACTIVITY_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 11 recovery catalog keys match buildRecoveryCards exactly in order`() {
        val liveKeys = buildRecoveryCards(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.RECOVERY)
            .map { it.id.removePrefix(DashboardWidgetCatalog.RECOVERY_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 13 body catalog keys match buildBodyCardEntries exactly in order`() {
        val liveKeys = buildBodyCardEntries(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.BODY)
            .map { it.id.removePrefix(DashboardWidgetCatalog.BODY_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 14 rhythm catalog keys match buildRhythmCardEntries exactly in order`() {
        val liveKeys = buildRhythmCardEntries(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.RHYTHM)
            .map { it.id.removePrefix(DashboardWidgetCatalog.RHYTHM_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 13 links catalog keys match buildLinksCardEntries exactly in order`() {
        val liveKeys = buildLinksCardEntries(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.LINKS)
            .map { it.id.removePrefix(DashboardWidgetCatalog.LINKS_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 12 ring catalog keys match buildRingCardEntries exactly in order`() {
        val liveKeys = buildRingCardEntries(emptyCtx).map { it.key }
        val catalogKeys = DashboardWidgetCatalog.byGroup(WidgetGroup.RING)
            .map { it.id.removePrefix(DashboardWidgetCatalog.RING_PREFIX) }
        assertEquals(liveKeys, catalogKeys)
    }

    @Test
    fun `all 9 trend catalog keys match TrendMetric entries exactly in order`() {
        val expectedIds = TrendMetric.entries.map { it.id }
        val catalogIds = DashboardWidgetCatalog.byGroup(WidgetGroup.TRENDS)
            .map { it.id.removePrefix(DashboardWidgetCatalog.TREND_PREFIX) }
        assertEquals(expectedIds, catalogIds)
    }

    @Test
    fun `all 12 dna catalog keys exist and are marked Day-1 live`() {
        val expectedDnaKeys = listOf(
            "coverage",
            "category_matrix",
            "pgx",
            "nutrigenomics",
            "athletic",
            "sleep",
            "cardio",
            "neuro",
            "immune",
            "sensory",
            "scores",
            "dna_ring_synergy",
        )
        val dnaWidgets = DashboardWidgetCatalog.byGroup(WidgetGroup.DNA)
        assertEquals(expectedDnaKeys, dnaWidgets.map { it.id.removePrefix("dna:") })
        assertTrue(dnaWidgets.all { it.dayOneLive })
    }

    @Test
    fun `dayOneWidgets returns exact Day-1 live widgets across all groups`() {
        val dayOne = DashboardWidgetCatalog.dayOneWidgets()
        assertEquals(56, dayOne.size)
        assertEquals(5, dayOne.count { it.group == WidgetGroup.OVERVIEW })
        assertEquals(10, dayOne.count { it.group == WidgetGroup.HEART })
        assertEquals(0, dayOne.count { it.group == WidgetGroup.SLEEP })
        assertEquals(7, dayOne.count { it.group == WidgetGroup.ACTIVITY })
        assertEquals(1, dayOne.count { it.group == WidgetGroup.RECOVERY })
        assertEquals(5, dayOne.count { it.group == WidgetGroup.BODY })
        assertEquals(3, dayOne.count { it.group == WidgetGroup.RHYTHM })
        assertEquals(2, dayOne.count { it.group == WidgetGroup.LINKS })
        assertEquals(11, dayOne.count { it.group == WidgetGroup.RING })
        assertEquals(0, dayOne.count { it.group == WidgetGroup.TRENDS })
        assertEquals(12, dayOne.count { it.group == WidgetGroup.DNA })
        assertFalse(DashboardWidgetCatalog.byId("ring:ring_charge_cycles")!!.dayOneLive)
        assertTrue(DashboardWidgetCatalog.byId("heart:vo2max_fitness")!!.dayOneLive)
        assertFalse(DashboardWidgetCatalog.byId("heart:vascular_age")!!.dayOneLive)
    }

    @Test
    fun `extraction helpers parse registered keys and reject wrong namespaces or unknown IDs`() {
        assertEquals(
            DataDomain.HEART to "poincare_stress",
            DashboardWidgetCatalog.extractDomainCardKey("heart:poincare_stress"),
        )
        assertEquals(
            DataDomain.RING to "ring_ppg_quality",
            DashboardWidgetCatalog.extractDomainCardKey("ring:ring_ppg_quality"),
        )
        assertNull(DashboardWidgetCatalog.extractDomainCardKey("heart:does_not_exist"))
        assertNull(DashboardWidgetCatalog.extractDomainCardKey("overview:today"))
        assertNull(DashboardWidgetCatalog.extractDomainCardKey("trend:steps"))
        assertNull(DashboardWidgetCatalog.extractDomainCardKey("dna:cardio"))

        assertEquals(
            "stored_average_hrv",
            DashboardWidgetCatalog.extractTrendMetricId("trend:stored_average_hrv"),
        )
        assertNull(DashboardWidgetCatalog.extractTrendMetricId("trend:nonexistent"))
        assertNull(DashboardWidgetCatalog.extractTrendMetricId("heart:live_hr"))

        assertEquals("cardio", DashboardWidgetCatalog.extractDnaCardKey("dna:cardio"))
        assertNull(DashboardWidgetCatalog.extractDnaCardKey("dna:nonexistent"))
        assertNull(DashboardWidgetCatalog.extractDnaCardKey("overview:today"))

        assertEquals("vitals", DashboardWidgetCatalog.extractOverviewKey("overview:vitals"))
        assertNull(DashboardWidgetCatalog.extractOverviewKey("overview:bogus"))
        assertNull(DashboardWidgetCatalog.extractOverviewKey("dna:cardio"))
    }

    // ── B. Catalog Lookup & Search / Filter ──────────────────────────────────────────────────

    @Test
    fun `byId resolves known widgets and returns null for unknown or empty IDs`() {
        val today = DashboardWidgetCatalog.byId("overview:today")
        assertNotNull(today)
        assertEquals("Today's Summary", today!!.title)
        assertEquals(WidgetGroup.OVERVIEW, today.group)
        assertNull(DashboardWidgetCatalog.byId(""))
        assertNull(DashboardWidgetCatalog.byId("heart:missing"))
        assertNull(DashboardWidgetCatalog.byId("unknown:widget"))
    }

    @Test
    fun `byGroup returns entries strictly belonging to requested group`() {
        for (group in WidgetGroup.entries) {
            val entries = DashboardWidgetCatalog.byGroup(group)
            assertTrue(entries.isNotEmpty())
            assertTrue(entries.all { it.group == group })
        }
    }

    @Test
    fun `filter with defaults returns entire 128 widget catalog`() {
        assertEquals(DashboardWidgetCatalog.all, DashboardWidgetCatalog.filter())
    }

    @Test
    fun `filter by group narrows to that group`() {
        val trends = DashboardWidgetCatalog.filter(group = WidgetGroup.TRENDS)
        assertEquals(9, trends.size)
        assertTrue(trends.all { it.group == WidgetGroup.TRENDS })
    }

    @Test
    fun `filter by dayOneOnly returns exact Day-1 live subset`() {
        val live = DashboardWidgetCatalog.filter(dayOneOnly = true)
        assertEquals(DashboardWidgetCatalog.dayOneWidgets(), live)
    }

    @Test
    fun `filter matches query case-insensitively across title, subtitle, ID, and group label`() {
        val byTitle = DashboardWidgetCatalog.filter(query = "POINCARE")
        assertTrue(byTitle.any { it.id == "heart:poincare_stress" })

        val bySubtitle = DashboardWidgetCatalog.filter(query = "baevsky")
        assertTrue(bySubtitle.any { it.id == "heart:poincare_stress" })

        val byId = DashboardWidgetCatalog.filter(query = "ewma_acwr")
        assertEquals(listOf("recovery:ewma_acwr"), byId.map { it.id })

        val byGroupLabel = DashboardWidgetCatalog.filter(query = "trends")
        assertTrue(byGroupLabel.size >= 9)
        assertTrue(byGroupLabel.any { it.id == "trend:steps" })
    }

    @Test
    fun `filter supports multi-token queries combined with group and dayOneOnly`() {
        val results = DashboardWidgetCatalog.filter(
            query = "  skin   temp  ",
            group = WidgetGroup.BODY,
            dayOneOnly = true,
        )
        assertEquals(
            listOf("body:body_live_skin_temp", "body:body_raw_thermal_trace"),
            results.map { it.id },
        )

        val noMatch = DashboardWidgetCatalog.filter(
            query = "sleep debt",
            group = WidgetGroup.SLEEP,
            dayOneOnly = true,
        )
        assertTrue(noMatch.isEmpty())
    }

    // ── C. Built-in Presets & Default Config ─────────────────────────────────────────────────

    @Test
    fun `BUILT_IN_PRESETS contains all 12 curated presets with unique IDs and builtIn true`() {
        val builtIns = DashboardPresetsEngine.BUILT_IN_PRESETS
        assertEquals(12, builtIns.size)
        assertEquals(
            listOf(
                "daily_overview",
                "live_telemetry",
                "morning_checkin",
                "athlete_training",
                "deep_sleep",
                "circadian_rhythm",
                "cardio_longevity",
                "science_links",
                "ring_ops",
                "minimal",
                "visual_studio",
                "oura_today",
            ),
            builtIns.map { it.id },
        )
        assertTrue(builtIns.all { it.builtIn })
        assertTrue(builtIns.all { it.name.isNotBlank() && it.tagline.isNotBlank() })
    }

    @Test
    fun `every built-in preset widget ID exists in catalog with zero duplicates`() {
        for (preset in DashboardPresetsEngine.BUILT_IN_PRESETS) {
            assertTrue("Preset ${preset.id} must not be empty", preset.widgetIds.isNotEmpty())
            assertEquals(
                "Duplicate widgets inside preset ${preset.id}",
                preset.widgetIds.size,
                preset.widgetIds.toSet().size,
            )
            for (widgetId in preset.widgetIds) {
                assertNotNull(
                    "Built-in preset ${preset.id} references unknown widget $widgetId",
                    DashboardWidgetCatalog.byId(widgetId),
                )
            }
        }
    }

    @Test
    fun `live_telemetry built-in preset contains exclusively Day-1 live widgets`() {
        val livePreset = DashboardPresetsEngine.BUILT_IN_PRESETS.first { it.id == "live_telemetry" }
        assertEquals(10, livePreset.widgetIds.size)
        for (widgetId in livePreset.widgetIds) {
            val spec = DashboardWidgetCatalog.byId(widgetId)!!
            assertTrue("Expected $widgetId to be dayOneLive", spec.dayOneLive)
        }
    }

    @Test
    fun `defaultConfig activates daily_overview with all 12 built-ins`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        assertEquals("daily_overview", cfg.activePresetId)
        assertEquals(12, cfg.presets.size)
        assertEquals("Daily Overview", DashboardPresetsEngine.activePreset(cfg).name)
    }

    @Test
    fun `activePreset resolves valid ID and falls back safely when missing or empty`() {
        val cfg = DashboardPresetsEngine.selectPreset(DashboardPresetsEngine.defaultConfig(), "minimal")
        assertEquals("minimal", DashboardPresetsEngine.activePreset(cfg).id)

        val unknownActive = cfg.copy(activePresetId = "does_not_exist")
        assertEquals("daily_overview", DashboardPresetsEngine.activePreset(unknownActive).id)

        val emptyPresets = DashboardConfig(activePresetId = "missing", presets = emptyList())
        assertEquals("daily_overview", DashboardPresetsEngine.activePreset(emptyPresets).id)
    }

    @Test
    fun `isBuiltInModified distinguishes unmodified built-in, modified built-in, and custom preset`() {
        val canonical = DashboardPresetsEngine.BUILT_IN_PRESETS.first { it.id == "minimal" }
        assertFalse(DashboardPresetsEngine.isBuiltInModified(canonical))

        val reordered = canonical.copy(widgetIds = canonical.widgetIds.reversed())
        assertTrue(DashboardPresetsEngine.isBuiltInModified(reordered))

        val renamed = canonical.copy(name = "Renamed")
        assertTrue(DashboardPresetsEngine.isBuiltInModified(renamed))

        val retagged = canonical.copy(tagline = "Other tagline")
        assertTrue(DashboardPresetsEngine.isBuiltInModified(retagged))

        val custom = DashboardPreset(
            id = "custom_mine",
            name = "Mine",
            widgetIds = listOf("overview:today"),
            builtIn = false,
        )
        assertFalse(DashboardPresetsEngine.isBuiltInModified(custom))
    }

    // ── D. Sanitize & Migration ──────────────────────────────────────────────────────────────

    @Test
    fun `sanitize on defaultConfig returns identical config`() {
        val defaults = DashboardPresetsEngine.defaultConfig()
        assertEquals(defaults, DashboardPresetsEngine.sanitize(defaults))
    }

    @Test
    fun `sanitize deduplicates preset IDs keeping first occurrence`() {
        val first = DashboardPreset(
            id = "custom_focus",
            name = "First",
            widgetIds = listOf("overview:today"),
            builtIn = false,
        )
        val second = DashboardPreset(
            id = "custom_focus",
            name = "Duplicate",
            widgetIds = listOf("overview:vitals"),
            builtIn = false,
        )
        val raw = DashboardConfig(
            activePresetId = "custom_focus",
            presets = listOf(first, second),
        )
        val clean = DashboardPresetsEngine.sanitize(raw)
        val matching = clean.presets.filter { it.id == "custom_focus" }
        assertEquals(1, matching.size)
        assertEquals("First", matching.single().name)
        assertEquals(listOf("overview:today"), matching.single().widgetIds)
    }

    @Test
    fun `sanitize deduplicates widget IDs and drops unknown widget IDs`() {
        val custom = DashboardPreset(
            id = "custom_clean",
            name = "Clean Me",
            widgetIds = listOf(
                "overview:today",
                "bogus:widget",
                "overview:today",
                "  heart:live_hr  ",
                "dna:cardio",
                "heart:live_hr",
            ),
            builtIn = false,
        )
        val clean = DashboardPresetsEngine.sanitize(
            DashboardConfig(activePresetId = "custom_clean", presets = listOf(custom))
        )
        val saved = clean.presets.first { it.id == "custom_clean" }
        assertEquals(
            listOf("overview:today", "heart:live_hr", "dna:cardio"),
            saved.widgetIds,
        )
    }

    @Test
    fun `sanitize preserves user edits to built-in presets while enforcing canonical built-in order`() {
        val editedMinimal = DashboardPreset(
            id = "minimal",
            name = "Minimal",
            tagline = "Compact 4-widget daily essentials",
            widgetIds = listOf("overview:today", "dna:pgx"),
            builtIn = false, // even if corrupted flag, sanitize restores builtIn = true
        )
        val raw = DashboardConfig(
            activePresetId = "minimal",
            presets = listOf(editedMinimal),
        )
        val clean = DashboardPresetsEngine.sanitize(raw)
        assertEquals(12, clean.presets.size)
        assertEquals(
            DashboardPresetsEngine.BUILT_IN_PRESETS.map { it.id },
            clean.presets.map { it.id },
        )
        val minimalAfter = clean.presets.first { it.id == "minimal" }
        assertEquals("minimal", minimalAfter.id)
        assertTrue(minimalAfter.builtIn)
        assertEquals(listOf("overview:today", "dna:pgx"), minimalAfter.widgetIds)
    }

    @Test
    fun `sanitize backfills missing built-in presets on app upgrade and preserves custom presets after`() {
        val legacyBuiltIn = DashboardPreset(
            id = "daily_overview",
            name = "Daily Overview",
            widgetIds = listOf("overview:today", "heart:live_hr"),
            builtIn = true,
        )
        val custom = DashboardPreset(
            id = "custom_race_week",
            name = "Race Week",
            tagline = "Taper view",
            widgetIds = listOf("recovery:banister_pmc", "heart:vo2max_fitness"),
            builtIn = false,
        )
        val migrated = DashboardPresetsEngine.sanitize(
            DashboardConfig(
                activePresetId = "custom_race_week",
                presets = listOf(custom, legacyBuiltIn),
            )
        )
        assertEquals(13, migrated.presets.size)
        assertEquals("custom_race_week", migrated.activePresetId)
        assertEquals(
            DashboardPresetsEngine.BUILT_IN_PRESETS.map { it.id } + "custom_race_week",
            migrated.presets.map { it.id },
        )
        assertEquals(listOf("overview:today", "heart:live_hr"), migrated.presets[0].widgetIds)
        assertEquals("Race Week", migrated.presets.last().name)
    }

    @Test
    fun `sanitize drops custom presets with blank names and forces custom builtIn false`() {
        val blankCustom = DashboardPreset(id = "custom_empty", name = "   ", builtIn = false)
        val spoofedBuiltIn = DashboardPreset(
            id = "custom_spoof",
            name = "Spoof",
            widgetIds = listOf("overview:today"),
            builtIn = true,
        )
        val clean = DashboardPresetsEngine.sanitize(
            DashboardConfig(
                activePresetId = "custom_empty",
                presets = listOf(blankCustom, spoofedBuiltIn),
            )
        )
        assertNull(clean.presets.firstOrNull { it.id == "custom_empty" })
        val spoof = clean.presets.first { it.id == "custom_spoof" }
        assertFalse(spoof.builtIn)
        assertEquals("daily_overview", clean.activePresetId)
    }

    @Test
    fun `sanitize falls back activePresetId to daily_overview when active ID does not exist`() {
        val clean = DashboardPresetsEngine.sanitize(
            DashboardConfig(activePresetId = "ghost_preset", presets = emptyList())
        )
        assertEquals("daily_overview", clean.activePresetId)
    }

    // ── E. Preset Selection & Widget Mutations ───────────────────────────────────────────────

    @Test
    fun `selectPreset switches activePresetId when target exists`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val updated = DashboardPresetsEngine.selectPreset(cfg, "ring_ops")
        assertEquals("ring_ops", updated.activePresetId)
        assertEquals("Ring Ops", DashboardPresetsEngine.activePreset(updated).name)
    }

    @Test
    fun `selectPreset returns unchanged config for unknown preset ID`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val updated = DashboardPresetsEngine.selectPreset(cfg, "no_such_preset")
        assertEquals(cfg, updated)
    }

    @Test
    fun `addWidget appends valid widget ID to target preset`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val updated = DashboardPresetsEngine.addWidget(cfg, "minimal", "dna:cardio")
        val minimal = updated.presets.first { it.id == "minimal" }
        assertEquals(5, minimal.widgetIds.size)
        assertEquals("dna:cardio", minimal.widgetIds.last())
    }

    @Test
    fun `addWidget prevents duplicates and ignores unknown widget or preset IDs`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val dup = DashboardPresetsEngine.addWidget(cfg, "minimal", "overview:today")
        assertEquals(cfg, dup)

        val unknownWidget = DashboardPresetsEngine.addWidget(cfg, "minimal", "heart:bogus")
        assertEquals(cfg, unknownWidget)

        val unknownPreset = DashboardPresetsEngine.addWidget(cfg, "missing_preset", "dna:cardio")
        assertEquals(cfg, unknownPreset)
    }

    @Test
    fun `removeWidget removes pinned widget and allows clearing all widgets in a preset`() {
        var cfg = DashboardPresetsEngine.defaultConfig()
        val initialIds = cfg.presets.first { it.id == "minimal" }.widgetIds
        for (id in initialIds) {
            cfg = DashboardPresetsEngine.removeWidget(cfg, "minimal", id)
        }
        val minimal = cfg.presets.first { it.id == "minimal" }
        assertTrue(minimal.widgetIds.isEmpty())
    }

    @Test
    fun `removeWidget is a no-op when widget or preset is not found`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        assertEquals(cfg, DashboardPresetsEngine.removeWidget(cfg, "minimal", "dna:pgx"))
        assertEquals(cfg, DashboardPresetsEngine.removeWidget(cfg, "missing", "overview:today"))
    }

    @Test
    fun `moveWidget swaps adjacent items up and down`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val movedDown = DashboardPresetsEngine.moveWidget(cfg, "minimal", 0, 1)
        assertEquals(
            listOf(
                "overview:vitals",
                "overview:today",
                "trend:stored_average_hrv",
                "ring:ring_battery_drain",
            ),
            movedDown.presets.first { it.id == "minimal" }.widgetIds,
        )
        val movedBackUp = DashboardPresetsEngine.moveWidget(movedDown, "minimal", 1, 0)
        assertEquals(cfg, movedBackUp)
    }

    @Test
    fun `moveWidget shifts items cleanly across multiple positions`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val firstToLast = DashboardPresetsEngine.moveWidget(cfg, "minimal", 0, 3)
        assertEquals(
            listOf(
                "overview:vitals",
                "trend:stored_average_hrv",
                "ring:ring_battery_drain",
                "overview:today",
            ),
            firstToLast.presets.first { it.id == "minimal" }.widgetIds,
        )
        val lastToSecond = DashboardPresetsEngine.moveWidget(firstToLast, "minimal", 3, 1)
        assertEquals(
            listOf(
                "overview:vitals",
                "overview:today",
                "trend:stored_average_hrv",
                "ring:ring_battery_drain",
            ),
            lastToSecond.presets.first { it.id == "minimal" }.widgetIds,
        )
    }

    @Test
    fun `moveWidget ignores out-of-bounds indices, same index, and unknown preset`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        assertEquals(cfg, DashboardPresetsEngine.moveWidget(cfg, "minimal", 2, 2))
        assertEquals(cfg, DashboardPresetsEngine.moveWidget(cfg, "minimal", -1, 1))
        assertEquals(cfg, DashboardPresetsEngine.moveWidget(cfg, "minimal", 0, 4))
        assertEquals(cfg, DashboardPresetsEngine.moveWidget(cfg, "minimal", 10, 0))
        assertEquals(cfg, DashboardPresetsEngine.moveWidget(cfg, "unknown", 0, 1))
    }

    @Test
    fun `modifying built-in marks isBuiltInModified true until resetBuiltInPreset`() {
        val base = DashboardPresetsEngine.defaultConfig()
        val edited = DashboardPresetsEngine.addWidget(base, "daily_overview", "dna:pgx")
        assertTrue(DashboardPresetsEngine.isBuiltInModified(edited.presets.first { it.id == "daily_overview" }))

        val reset = DashboardPresetsEngine.resetBuiltInPreset(edited, "daily_overview")
        assertFalse(DashboardPresetsEngine.isBuiltInModified(reset.presets.first { it.id == "daily_overview" }))
        assertEquals(base, reset)
    }

    @Test
    fun `resetBuiltInPreset restores canonical widgetIds, name, and tagline and ignores custom presets`() {
        val base = DashboardPresetsEngine.defaultConfig()
        val mutatedBuiltIn = base.copy(
            presets = base.presets.map { p ->
                if (p.id == "ring_ops") {
                    p.copy(name = "Tampered", tagline = "Old", widgetIds = listOf("overview:today"))
                } else {
                    p
                }
            }
        )
        val restored = DashboardPresetsEngine.resetBuiltInPreset(mutatedBuiltIn, "ring_ops")
        assertEquals(base, restored)

        val withCustom = DashboardPresetsEngine.createCustomPreset(
            base,
            name = "Custom Set",
            widgetIds = listOf("overview:today"),
        )
        assertEquals(
            withCustom,
            DashboardPresetsEngine.resetBuiltInPreset(withCustom, withCustom.activePresetId),
        )
    }

    // ── F. Custom Presets Lifecycle ──────────────────────────────────────────────────────────

    @Test
    fun `createCustomPreset trims name, cleans widgets, sets builtIn false, and switches active`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val created = DashboardPresetsEngine.createCustomPreset(
            config = cfg,
            name = "  Morning Lab  ",
            widgetIds = listOf("heart:live_hr", "bogus:id", "heart:live_hr", "dna:cardio"),
            tagline = "  My fast check  ",
        )
        assertEquals("custom_morning_lab", created.activePresetId)
        val preset = DashboardPresetsEngine.activePreset(created)
        assertEquals("Morning Lab", preset.name)
        assertEquals("My fast check", preset.tagline)
        assertFalse(preset.builtIn)
        assertEquals(listOf("heart:live_hr", "dna:cardio"), preset.widgetIds)
    }

    @Test
    fun `createCustomPreset rejects blank or whitespace-only name`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        assertEquals(cfg, DashboardPresetsEngine.createCustomPreset(cfg, "", listOf("overview:today")))
        assertEquals(cfg, DashboardPresetsEngine.createCustomPreset(cfg, "   \t\n ", listOf("overview:today")))
    }

    @Test
    fun `createCustomPreset truncates names longer than 32 characters`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val longName = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789EXTRA"
        val updated = DashboardPresetsEngine.createCustomPreset(cfg, longName, listOf("overview:today"))
        val preset = DashboardPresetsEngine.activePreset(updated)
        assertEquals(32, preset.name.length)
        assertEquals("ABCDEFGHIJKLMNOPQRSTUVWXYZ012345", preset.name)
    }

    @Test
    fun `createCustomPreset generates deterministic collision-free slugs`() {
        var cfg = DashboardPresetsEngine.defaultConfig()
        cfg = DashboardPresetsEngine.createCustomPreset(cfg, "Recovery Focus", listOf("overview:today"))
        assertEquals("custom_recovery_focus", cfg.activePresetId)

        cfg = DashboardPresetsEngine.createCustomPreset(cfg, "Recovery Focus!", listOf("overview:vitals"))
        assertEquals("custom_recovery_focus_2", cfg.activePresetId)

        cfg = DashboardPresetsEngine.createCustomPreset(cfg, "recovery   focus", listOf("heart:live_hr"))
        assertEquals("custom_recovery_focus_3", cfg.activePresetId)

        cfg = DashboardPresetsEngine.createCustomPreset(cfg, "!!!", listOf("overview:today"))
        assertEquals("custom_preset", cfg.activePresetId)

        cfg = DashboardPresetsEngine.createCustomPreset(cfg, "???", listOf("overview:vitals"))
        assertEquals("custom_preset_2", cfg.activePresetId)
    }

    @Test
    fun `duplicatePreset clones widgetIds and tagline into a new active custom preset`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        val duplicated = DashboardPresetsEngine.duplicatePreset(cfg, "deep_sleep", "My Sleep Lab")
        assertEquals("custom_my_sleep_lab", duplicated.activePresetId)
        val source = cfg.presets.first { it.id == "deep_sleep" }
        val copy = DashboardPresetsEngine.activePreset(duplicated)
        assertEquals("My Sleep Lab", copy.name)
        assertEquals(source.tagline, copy.tagline)
        assertEquals(source.widgetIds, copy.widgetIds)
        assertFalse(copy.builtIn)
    }

    @Test
    fun `duplicatePreset ignores unknown source ID or blank name`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        assertEquals(cfg, DashboardPresetsEngine.duplicatePreset(cfg, "missing_id", "Valid Name"))
        assertEquals(cfg, DashboardPresetsEngine.duplicatePreset(cfg, "deep_sleep", "   "))
    }

    @Test
    fun `renamePreset renames custom preset with trim and 32-char limit`() {
        val cfg = DashboardPresetsEngine.createCustomPreset(
            DashboardPresetsEngine.defaultConfig(),
            name = "Draft",
            widgetIds = listOf("overview:today"),
        )
        val renamed = DashboardPresetsEngine.renamePreset(cfg, "custom_draft", "  Final View  ")
        assertEquals("Final View", renamed.presets.first { it.id == "custom_draft" }.name)

        val longRename = DashboardPresetsEngine.renamePreset(
            renamed,
            "custom_draft",
            "1234567890123456789012345678901234567890",
        )
        assertEquals(32, longRename.presets.first { it.id == "custom_draft" }.name.length)
    }

    @Test
    fun `renamePreset protects all built-in presets and rejects blank names`() {
        val cfg = DashboardPresetsEngine.createCustomPreset(
            DashboardPresetsEngine.defaultConfig(),
            name = "Editable",
            widgetIds = listOf("overview:today"),
        )
        for (builtIn in DashboardPresetsEngine.BUILT_IN_PRESETS) {
            assertEquals(cfg, DashboardPresetsEngine.renamePreset(cfg, builtIn.id, "Hacked"))
        }
        assertEquals(cfg, DashboardPresetsEngine.renamePreset(cfg, "custom_editable", "   "))
    }

    @Test
    fun `deletePreset removes inactive custom preset without changing activePresetId`() {
        val withCustom = DashboardPresetsEngine.createCustomPreset(
            DashboardPresetsEngine.defaultConfig(),
            name = "Temp",
            widgetIds = listOf("overview:today"),
        )
        val onMinimal = DashboardPresetsEngine.selectPreset(withCustom, "minimal")
        val deleted = DashboardPresetsEngine.deletePreset(onMinimal, "custom_temp")
        assertEquals("minimal", deleted.activePresetId)
        assertNull(deleted.presets.firstOrNull { it.id == "custom_temp" })
    }

    @Test
    fun `deletePreset falls back activePresetId to daily_overview when active custom preset is deleted`() {
        val withCustom = DashboardPresetsEngine.createCustomPreset(
            DashboardPresetsEngine.defaultConfig(),
            name = "Active Custom",
            widgetIds = listOf("overview:today"),
        )
        assertEquals("custom_active_custom", withCustom.activePresetId)

        val deleted = DashboardPresetsEngine.deletePreset(withCustom, "custom_active_custom")
        assertEquals("daily_overview", deleted.activePresetId)
        assertNull(deleted.presets.firstOrNull { it.id == "custom_active_custom" })
    }

    @Test
    fun `deletePreset protects every built-in preset from deletion`() {
        val cfg = DashboardPresetsEngine.defaultConfig()
        for (builtIn in DashboardPresetsEngine.BUILT_IN_PRESETS) {
            val after = DashboardPresetsEngine.deletePreset(cfg, builtIn.id)
            assertEquals(cfg, after)
            assertEquals(12, after.presets.size)
        }
    }

    // ── G. JSON Codec & Local File Store ─────────────────────────────────────────────────────

    @Test
    fun `encodeConfig and decodeConfig round-trip customized built-ins and custom presets`() {
        var cfg = DashboardPresetsEngine.defaultConfig()
        cfg = DashboardPresetsEngine.addWidget(cfg, "daily_overview", "dna:pgx")
        cfg = DashboardPresetsEngine.moveWidget(cfg, "minimal", 0, 3)
        cfg = DashboardPresetsEngine.createCustomPreset(
            cfg,
            name = "Night Ops",
            widgetIds = listOf("sleep:sleep_debt", "rhythm:social_jetlag", "trend:resting_hr"),
            tagline = "Evening wind-down",
        )

        val raw = DashboardPresetsEngine.encodeConfig(cfg)
        val decoded = DashboardPresetsEngine.decodeConfig(raw)
        assertEquals(cfg, decoded)
    }

    @Test
    fun `decodeConfig recovers to defaultConfig on blank, truncated, or malformed JSON`() {
        val defaults = DashboardPresetsEngine.defaultConfig()
        assertEquals(defaults, DashboardPresetsEngine.decodeConfig(""))
        assertEquals(defaults, DashboardPresetsEngine.decodeConfig("   \n\t  "))
        assertEquals(defaults, DashboardPresetsEngine.decodeConfig("{not valid json"))
        assertEquals(defaults, DashboardPresetsEngine.decodeConfig("[]"))
        assertEquals(defaults, DashboardPresetsEngine.decodeConfig("{\"activePresetId\": 123}"))
    }

    @Test
    fun `decodeConfig ignores unknown fields and strips removed or unknown widget IDs`() {
        val raw = """
            {
              "schemaVersion": 99,
              "activePresetId": "custom_old",
              "presets": [
                {
                  "id": "custom_old",
                  "name": "Legacy",
                  "tagline": "From older build",
                  "widgetIds": ["overview:today", "deprecated:card", "heart:live_hr", "overview:today"],
                  "builtIn": false,
                  "extraIgnored": true
                }
              ]
            }
        """.trimIndent()
        val decoded = DashboardPresetsEngine.decodeConfig(raw)
        assertEquals("custom_old", decoded.activePresetId)
        assertEquals(13, decoded.presets.size)
        val legacy = decoded.presets.first { it.id == "custom_old" }
        assertEquals(listOf("overview:today", "heart:live_hr"), legacy.widgetIds)
    }

    @Test
    fun `decodeConfig migrates partial JSON missing newer built-in presets`() {
        val raw = """
            {
              "activePresetId": "minimal",
              "presets": [
                {
                  "id": "minimal",
                  "name": "Minimal",
                  "tagline": "Compact 4-widget daily essentials",
                  "widgetIds": ["overview:today", "dna:cardio"],
                  "builtIn": true
                }
              ]
            }
        """.trimIndent()
        val migrated = DashboardPresetsEngine.decodeConfig(raw)
        assertEquals("minimal", migrated.activePresetId)
        assertEquals(12, migrated.presets.size)
        assertEquals(
            DashboardPresetsEngine.BUILT_IN_PRESETS.map { it.id },
            migrated.presets.map { it.id },
        )
        assertEquals(
            listOf("overview:today", "dna:cardio"),
            migrated.presets.first { it.id == "minimal" }.widgetIds,
        )
        // Missing built-ins were backfilled with canonical widgets.
        val canonicalRingOps = DashboardPresetsEngine.BUILT_IN_PRESETS.first { it.id == "ring_ops" }
        assertEquals(canonicalRingOps, migrated.presets.first { it.id == "ring_ops" })
    }

    @Test
    fun `DashboardPresetStore saves atomically, reloads state, and leaves no temp file`() {
        val tmpDir = Files.createTempDirectory("dashboard-preset-store-test").toFile()
        try {
            var cfg = DashboardPresetsEngine.defaultConfig()
            cfg = DashboardPresetsEngine.createCustomPreset(
                cfg,
                name = "Lab Bench",
                widgetIds = listOf("ring:ring_ppg_quality", "heart:dfa_alpha1"),
                tagline = "Signal diagnostics",
            )
            DashboardPresetStore.saveToDir(tmpDir, cfg)

            val savedFile = File(tmpDir, DashboardPresetStore.FILE_NAME)
            val tempFile = File(tmpDir, "${DashboardPresetStore.FILE_NAME}.tmp")
            assertTrue(savedFile.isFile)
            assertFalse(tempFile.exists())

            val reloaded = DashboardPresetStore.loadFromDir(tmpDir)
            assertEquals(cfg, reloaded)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `DashboardPresetStore recovers defaults on missing or corrupt file and resets cleanly`() {
        val tmpDir = Files.createTempDirectory("dashboard-preset-store-recovery").toFile()
        try {
            val defaults = DashboardPresetsEngine.defaultConfig()
            assertEquals(defaults, DashboardPresetStore.loadFromDir(tmpDir))

            val file = File(tmpDir, DashboardPresetStore.FILE_NAME)
            file.writeText("<<<corrupt payload>>>", Charsets.UTF_8)
            assertEquals(defaults, DashboardPresetStore.loadFromDir(tmpDir))

            val custom = DashboardPresetsEngine.createCustomPreset(
                defaults,
                name = "Temporary",
                widgetIds = listOf("overview:today"),
            )
            DashboardPresetStore.saveToDir(tmpDir, custom)
            assertEquals("custom_temporary", DashboardPresetStore.loadFromDir(tmpDir).activePresetId)

            val afterReset = DashboardPresetStore.resetInDir(tmpDir)
            assertEquals(defaults, afterReset)
            assertEquals(defaults, DashboardPresetStore.loadFromDir(tmpDir))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
