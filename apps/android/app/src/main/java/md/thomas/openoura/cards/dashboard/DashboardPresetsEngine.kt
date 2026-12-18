package md.thomas.openoura.cards.dashboard

import kotlinx.serialization.json.Json
import java.util.Locale

/**
 * Pure JVM preset library, mutation engine, sanitizer, and JSON codec for the customizable
 * Dashboard. Zero Android or Compose dependencies so all logic is fast and unit testable.
 */
object DashboardPresetsEngine {

    const val DEFAULT_PRESET_ID: String = "daily_overview"
    const val MAX_PRESET_NAME_LENGTH: Int = 32
    private const val MAX_SLUG_LENGTH: Int = 24

    private val PresetJson: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

    /** Twelve curated built-in presets shipped with every install in canonical display order. */
    val BUILT_IN_PRESETS: List<DashboardPreset> = listOf(
        DashboardPreset(
            id = "daily_overview",
            name = "Daily Overview",
            tagline = "Balanced daily summary with live sensor data",
            widgetIds = listOf(
                "overview:today",
                "overview:vitals",
                "heart:live_hr",
                "body:body_live_skin_temp",
                "activity:activity_live_met",
                "body:body_symptom_radar",
                "ring:ring_battery_drain",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "live_telemetry",
            name = "Live Telemetry",
            tagline = "Live sensor streams and beat to beat HRV from day 1",
            widgetIds = listOf(
                "heart:live_hr",
                "heart:hourly_hr",
                "heart:poincare_stress",
                "heart:dfa_alpha1",
                "body:body_live_skin_temp",
                "body:body_raw_thermal_trace",
                "activity:activity_live_met",
                "links:links_live_hr_motion",
                "ring:ring_ppg_quality",
                "ring:ring_battery_drain",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "morning_checkin",
            name = "Morning Check In",
            tagline = "Readiness, overnight recovery, sleep debt, and early signs",
            widgetIds = listOf(
                "overview:today",
                "recovery:open_readiness",
                "recovery:hrv_swc_corridor",
                "recovery:rhr_baseline_deviation",
                "sleep:sleep_duration_need",
                "sleep:sleep_debt",
                "body:body_nightly_temp_deviation",
                "body:body_symptom_radar",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "athlete_training",
            name = "Athlete & Training",
            tagline = "Workload ratio, fitness and form, HR zones, and VO2max",
            widgetIds = listOf(
                "recovery:open_readiness",
                "recovery:autonomic_quadrant",
                "recovery:ewma_acwr",
                "recovery:banister_pmc",
                "recovery:strain_vs_recovery",
                "heart:hr_zones",
                "activity:activity_who_goal",
                "activity:activity_peak_mx",
                "heart:vo2max_fitness",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "deep_sleep",
            name = "Deep Sleep",
            tagline = "Duration, sleep debt, regularity, efficiency, and sleep stages",
            widgetIds = listOf(
                "sleep:sleep_duration_need",
                "sleep:sleep_debt",
                "sleep:sleep_timing_bars",
                "sleep:sleep_schedule_consistency",
                "sleep:sleep_regularity_index",
                "sleep:sleep_efficiency",
                "sleep:sleep_sol_waso",
                "sleep:sleep_architecture_norms",
                "heart:nocturnal_curve",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "circadian_rhythm",
            name = "Circadian & Rhythm",
            tagline = "24 hour clocks, body clock alignment, chronotype, and social jetlag",
            widgetIds = listOf(
                "rhythm:hr_clock",
                "rhythm:activity_clock",
                "rhythm:temp_clock",
                "rhythm:phase_alignment",
                "rhythm:npcra_m10_l5",
                "rhythm:chronotype_msfsc",
                "rhythm:social_jetlag",
                "rhythm:weekly_rhythm",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "cardio_longevity",
            name = "Cardio & Longevity",
            tagline = "Heartbeat structure, aerobic fitness, body build, and APOE",
            widgetIds = listOf(
                "heart:live_hr",
                "heart:resting_hr",
                "heart:poincare_stress",
                "heart:lomb_scargle",
                "heart:prsa_dc_ac",
                "heart:vo2max_fitness",
                "heart:vascular_age",
                "body:body_mass_range",
                "dna:cardio",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "science_links",
            name = "Science & Links",
            tagline = "Verified links, top drivers, and personal split comparisons",
            widgetIds = listOf(
                "links:links_strongest",
                "links:links_matrix",
                "links:links_activity_recovery",
                "links:links_bedtime_recovery",
                "links:links_thermal_cardiac",
                "links:links_exp_activity",
                "links:links_lag_explorer",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "ring_ops",
            name = "Ring Ops",
            tagline = "Battery, PPG quality, wear coverage, sync health, and RTC",
            widgetIds = listOf(
                "ring:ring_battery_drain",
                "ring:ring_charge_cycles",
                "ring:ring_battery_voltage",
                "ring:ring_sensor_streams",
                "ring:ring_ppg_quality",
                "ring:ring_wear_state",
                "ring:ring_hourly_coverage",
                "ring:ring_ble_sync",
                "ring:ring_rtc_clock",
                "ring:ring_hardware_diagnostics",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "minimal",
            name = "Minimal",
            tagline = "Compact 4 widget daily summary",
            widgetIds = listOf(
                "overview:today",
                "overview:vitals",
                "trend:stored_average_hrv",
                "ring:ring_battery_drain",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "visual_studio",
            name = "Visual Studio",
            tagline = "Radar, polar clock, streamgraph, calendar grid, chord flow, and DNA synergy",
            widgetIds = listOf(
                "recovery:biometric_radar",
                "recovery:daytime_restorative_ribbon",
                "rhythm:polar_energy_rose",
                "recovery:training_quadrant_trail",
                "sleep:sleep_architecture_stream",
                "rhythm:consistency_calendar_grid",
                "sleep:sleep_stage_transitions",
                "links:nocturnal_temp_hr_curve",
                "links:bedtime_sweet_spot",
                "dna:dna_ring_synergy",
            ),
            builtIn = true,
        ),
        DashboardPreset(
            id = "oura_today",
            name = "Oura Today",
            tagline = "Today summary, daytime restorative state, pace cone, radar, and overnight curves",
            widgetIds = listOf(
                "overview:today",
                "overview:vitals",
                "recovery:daytime_restorative_ribbon",
                "activity:intraday_pace_cone",
                "recovery:biometric_radar",
                "heart:nocturnal_hrv_curve",
                "links:nocturnal_temp_hr_curve",
                "sleep:overnight_restlessness",
                "body:body_symptom_radar",
            ),
            builtIn = true,
        ),
    )

    private val builtInById: Map<String, DashboardPreset> = BUILT_IN_PRESETS.associateBy { it.id }

    /** Returns the initial Dashboard configuration with `daily_overview` active. */
    fun defaultConfig(): DashboardConfig = DashboardConfig(
        activePresetId = DEFAULT_PRESET_ID,
        presets = BUILT_IN_PRESETS,
    )

    /** Resolves the active preset, safely falling back to `daily_overview` or the first preset. */
    fun activePreset(config: DashboardConfig): DashboardPreset =
        config.presets.firstOrNull { it.id == config.activePresetId }
            ?: config.presets.firstOrNull { it.id == DEFAULT_PRESET_ID }
            ?: config.presets.firstOrNull()
            ?: BUILT_IN_PRESETS.first()

    /** True when [preset] is a built-in preset whose widgets, name, or tagline differ from canonical defaults. */
    fun isBuiltInModified(preset: DashboardPreset): Boolean {
        val canonical = builtInById[preset.id] ?: return false
        return preset.widgetIds != canonical.widgetIds ||
            preset.name != canonical.name ||
            preset.tagline != canonical.tagline
    }

    /**
     * Normalizes a loaded or edited [DashboardConfig]:
     * - Deduplicates preset IDs (first occurrence wins) and widget IDs within every preset.
     * - Drops unknown widget IDs not present in [DashboardWidgetCatalog].
     * - Guarantees all 10 built-in presets exist in canonical order while preserving user edits.
     * - Preserves valid custom presets afterward with `builtIn = false`.
     * - Ensures `activePresetId` resolves to an existing preset (falling back to `daily_overview`).
     */
    fun sanitize(config: DashboardConfig): DashboardConfig {
        val uniqueIncoming = LinkedHashMap<String, DashboardPreset>()
        for (preset in config.presets) {
            val cleanId = preset.id.trim()
            if (cleanId.isEmpty() || cleanId in uniqueIncoming) continue
            uniqueIncoming[cleanId] = preset.copy(id = cleanId)
        }

        val sanitizedPresets = ArrayList<DashboardPreset>(BUILT_IN_PRESETS.size + uniqueIncoming.size)

        // 1. Built-ins first in canonical order (preserves user customizations, migrates newly added built-ins).
        for (canonical in BUILT_IN_PRESETS) {
            val existing = uniqueIncoming[canonical.id]
            if (existing == null) {
                sanitizedPresets.add(canonical)
            } else {
                val cleanName = normalizePresetName(existing.name).ifEmpty { canonical.name }
                val cleanTagline = existing.tagline.trim().ifEmpty { canonical.tagline }
                sanitizedPresets.add(
                    DashboardPreset(
                        id = canonical.id,
                        name = cleanName,
                        tagline = cleanTagline,
                        widgetIds = sanitizeWidgetIds(existing.widgetIds),
                        builtIn = true,
                    )
                )
            }
        }

        // 2. Custom presets after built-ins in their saved order.
        for ((id, preset) in uniqueIncoming) {
            if (id in builtInById) continue
            val cleanName = normalizePresetName(preset.name)
            if (cleanName.isEmpty()) continue
            sanitizedPresets.add(
                DashboardPreset(
                    id = id,
                    name = cleanName,
                    tagline = preset.tagline.trim(),
                    widgetIds = sanitizeWidgetIds(preset.widgetIds),
                    builtIn = false,
                )
            )
        }

        val cleanActive = config.activePresetId.trim()
        val resolvedActive = if (sanitizedPresets.any { it.id == cleanActive }) {
            cleanActive
        } else {
            DEFAULT_PRESET_ID
        }

        return DashboardConfig(
            activePresetId = resolvedActive,
            presets = sanitizedPresets,
        )
    }

    /** Switches the active preset to [presetId] if it exists in [config]. */
    fun selectPreset(config: DashboardConfig, presetId: String): DashboardConfig {
        if (config.presets.none { it.id == presetId }) return config
        if (config.activePresetId == presetId) return config
        return config.copy(activePresetId = presetId)
    }

    /** Appends [widgetId] to [presetId] if known in [DashboardWidgetCatalog] and not already pinned. */
    fun addWidget(config: DashboardConfig, presetId: String, widgetId: String): DashboardConfig {
        if (DashboardWidgetCatalog.byId(widgetId) == null) return config
        var changed = false
        val updated = config.presets.map { preset ->
            if (preset.id == presetId && widgetId !in preset.widgetIds) {
                changed = true
                preset.copy(widgetIds = preset.widgetIds + widgetId)
            } else {
                preset
            }
        }
        return if (changed) config.copy(presets = updated) else config
    }

    /** Removes [widgetId] from [presetId] if present. */
    fun removeWidget(config: DashboardConfig, presetId: String, widgetId: String): DashboardConfig {
        var changed = false
        val updated = config.presets.map { preset ->
            if (preset.id == presetId && widgetId in preset.widgetIds) {
                changed = true
                preset.copy(widgetIds = preset.widgetIds.filterNot { it == widgetId })
            } else {
                preset
            }
        }
        return if (changed) config.copy(presets = updated) else config
    }

    /** Moves the widget at [fromIndex] to [toIndex] within [presetId], ignoring out-of-bounds or no-op moves. */
    fun moveWidget(
        config: DashboardConfig,
        presetId: String,
        fromIndex: Int,
        toIndex: Int,
    ): DashboardConfig {
        if (fromIndex == toIndex) return config
        var changed = false
        val updated = config.presets.map { preset ->
            if (preset.id == presetId &&
                fromIndex in preset.widgetIds.indices &&
                toIndex in preset.widgetIds.indices
            ) {
                changed = true
                val reordered = preset.widgetIds.toMutableList()
                val moved = reordered.removeAt(fromIndex)
                reordered.add(toIndex, moved)
                preset.copy(widgetIds = reordered)
            } else {
                preset
            }
        }
        return if (changed) config.copy(presets = updated) else config
    }

    /**
     * Creates a new custom preset, appends it to [config], and activates it immediately.
     * Trims [name] to at most [MAX_PRESET_NAME_LENGTH] characters and returns [config] unchanged
     * if the normalized name is blank. Generates a deterministic collision-free `custom_<slug>` ID.
     */
    fun createCustomPreset(
        config: DashboardConfig,
        name: String,
        widgetIds: List<String>,
        tagline: String = "",
    ): DashboardConfig {
        val cleanName = normalizePresetName(name)
        if (cleanName.isEmpty()) return config

        val existingIds = buildSet {
            addAll(builtInById.keys)
            for (preset in config.presets) add(preset.id)
        }
        val newId = generateUniqueCustomId(cleanName, existingIds)
        val created = DashboardPreset(
            id = newId,
            name = cleanName,
            tagline = tagline.trim(),
            widgetIds = sanitizeWidgetIds(widgetIds),
            builtIn = false,
        )
        return config.copy(
            activePresetId = newId,
            presets = config.presets + created,
        )
    }

    /** Duplicates [sourcePresetId] as a new custom preset named [newName] and activates it. */
    fun duplicatePreset(
        config: DashboardConfig,
        sourcePresetId: String,
        newName: String,
    ): DashboardConfig {
        val source = config.presets.firstOrNull { it.id == sourcePresetId } ?: return config
        return createCustomPreset(
            config = config,
            name = newName,
            widgetIds = source.widgetIds,
            tagline = source.tagline,
        )
    }

    /** Renames a custom preset (built-ins are protected and returned unchanged). */
    fun renamePreset(config: DashboardConfig, presetId: String, newName: String): DashboardConfig {
        val cleanName = normalizePresetName(newName)
        if (cleanName.isEmpty()) return config
        if (presetId in builtInById) return config

        var changed = false
        val updated = config.presets.map { preset ->
            if (preset.id == presetId && !preset.builtIn && preset.name != cleanName) {
                changed = true
                preset.copy(name = cleanName)
            } else {
                preset
            }
        }
        return if (changed) config.copy(presets = updated) else config
    }

    /**
     * Deletes a custom preset (built-ins are protected and returned unchanged).
     * If the deleted preset was active, falls back `activePresetId` to `daily_overview`.
     */
    fun deletePreset(config: DashboardConfig, presetId: String): DashboardConfig {
        if (presetId in builtInById) return config
        val target = config.presets.firstOrNull { it.id == presetId } ?: return config
        if (target.builtIn) return config

        val remaining = config.presets.filterNot { it.id == presetId }
        val nextActive = if (config.activePresetId == presetId) {
            if (remaining.any { it.id == DEFAULT_PRESET_ID }) {
                DEFAULT_PRESET_ID
            } else {
                remaining.firstOrNull()?.id ?: DEFAULT_PRESET_ID
            }
        } else {
            config.activePresetId
        }
        return config.copy(
            activePresetId = nextActive,
            presets = remaining,
        )
    }

    /** Restores a built-in preset's canonical `widgetIds`, `name`, and `tagline`. */
    fun resetBuiltInPreset(config: DashboardConfig, presetId: String): DashboardConfig {
        val canonical = builtInById[presetId] ?: return config
        var changed = false
        val updated = config.presets.map { preset ->
            if (preset.id == presetId && preset != canonical) {
                changed = true
                canonical
            } else {
                preset
            }
        }
        return if (changed) config.copy(presets = updated) else config
    }

    /** Serializes [config] to compact UTF-8 JSON. */
    fun encodeConfig(config: DashboardConfig): String =
        PresetJson.encodeToString(DashboardConfig.serializer(), config)

    /**
     * Decodes a persisted JSON payload into a sanitized [DashboardConfig].
     * Returns [defaultConfig] on blank or malformed JSON so corruption never blocks launch.
     */
    fun decodeConfig(raw: String): DashboardConfig {
        if (raw.isBlank()) return defaultConfig()
        val decoded = try {
            PresetJson.decodeFromString(DashboardConfig.serializer(), raw)
        } catch (_: Throwable) {
            return defaultConfig()
        }
        return sanitize(decoded)
    }

    private fun normalizePresetName(raw: String): String {
        val cleaned = raw.filter { !it.isISOControl() }.trim()
        val sliced = cleaned.take(MAX_PRESET_NAME_LENGTH)
        val safe = if (sliced.isNotEmpty() && Character.isHighSurrogate(sliced.last())) {
            sliced.dropLast(1)
        } else {
            sliced
        }
        return safe.trim()
    }

    private fun sanitizeWidgetIds(ids: List<String>): List<String> =
        ids.asSequence()
            .map { it.trim() }
            .filter { DashboardWidgetCatalog.byId(it) != null }
            .distinct()
            .toList()

    private fun generateUniqueCustomId(name: String, existingIds: Set<String>): String {
        val slug = name.lowercase(Locale.US)
            .replace(NON_ALNUM_REGEX, "_")
            .trim('_')
            .take(MAX_SLUG_LENGTH)
            .trim('_')
            .ifEmpty { "preset" }
        val base = "custom_$slug"
        if (base !in existingIds) return base
        var suffix = 2
        while ("${base}_$suffix" in existingIds) {
            suffix++
        }
        return "${base}_$suffix"
    }
}
