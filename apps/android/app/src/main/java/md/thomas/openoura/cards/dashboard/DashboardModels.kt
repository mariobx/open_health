package md.thomas.openoura.cards.dashboard

import kotlinx.serialization.Serializable
import md.thomas.openoura.cards.core.DataDomain

/** Category groupings shown in the Dashboard Widget Picker. */
enum class WidgetGroup(val label: String) {
    OVERVIEW("Overview"),
    HEART("Heart"),
    SLEEP("Sleep"),
    ACTIVITY("Activity"),
    RECOVERY("Recovery"),
    BODY("Body"),
    RHYTHM("Rhythm"),
    LINKS("Links"),
    RING("Ring"),
    TRENDS("Trends"),
    DNA("DNA"),
}

/**
 * Immutable catalog descriptor for any pinnable Dashboard widget (Overview summaries,
 * all 103 domain cards, all 9 Trend Engine charts, and all 11 DNA Lab panel cards).
 */
data class DashboardWidgetSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val group: WidgetGroup,
    val domain: DataDomain? = null,
    val dayOneLive: Boolean = false,
)

/** A named collection of ordered widget IDs that can be swapped on the Dashboard in one tap. */
@Serializable
data class DashboardPreset(
    val id: String,
    val name: String,
    val tagline: String = "",
    val widgetIds: List<String> = emptyList(),
    val builtIn: Boolean = false,
)

/** Complete persisted Dashboard preset library and active preset selection. */
@Serializable
data class DashboardConfig(
    val activePresetId: String,
    val presets: List<DashboardPreset>,
)
