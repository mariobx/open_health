package md.thomas.openoura.cards.core

/**
 * Honest provenance classification shown on every OpenHealth widget and exported to
 * `widgets_catalog.json` for `openhealth-mcp`.
 */
enum class DataTrustLevel(val id: String, val badgeLabel: String, val shortMeaning: String) {
    SENSOR("sensor", "Sensor", "Direct measurement recorded by your Oura Ring 5 hardware."),
    DERIVED("derived", "Derived", "Calculated directly from your ring sensor streams with a published formula."),
    ESTIMATE("estimate", "Estimate", "Approximated from profile stats or indirect motion proxies, not a direct sensor count."),
    UNCALIBRATED("uncalibrated", "Uncalibrated", "Raw sensor ratio converted with a generic curve not yet calibrated for Gen 5."),
}

/** Key-value row rendered inside the Full-Data Inspector for non-time-series or multi-attribute widgets. */
data class WidgetInspectorRow(
    val label: String,
    val value: String,
    val detail: String? = null,
)

/**
 * Three-part beginner-friendly plain-English guide and data-trust metadata for one of the 142
 * Dashboard / Data catalog widgets. Shared between Android cards and `widgets_catalog.json`.
 */
data class WidgetPlainMetadata(
    val widgetId: String,
    val plainSubtitle: String,
    val whatItMeans: String,
    val whatMovesIt: String,
    val trustLevel: DataTrustLevel,
    val trustNote: String? = null,
    val formulaSummary: String,
    val summaryPaths: List<String> = emptyList(),
    val citationKeys: List<String> = emptyList(),
)
