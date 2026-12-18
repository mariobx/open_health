# Customizable Dashboard

The customizable Dashboard separates widget metadata, preset state rules, and local storage into four Kotlin files under `md.thomas.openoura.cards.dashboard`. `DashboardModels.kt` defines the immutable data classes (`WidgetGroup`, `DashboardWidgetSpec`, `DashboardPreset`, and `DashboardConfig`). `DashboardWidgetCatalog.kt` registers all 128 pinnable widgets with stable namespaced IDs. `DashboardPresetsEngine.kt` provides the 10 built in presets, pure state mutation functions, sanitization rules, and JSON serialization. `DashboardPresetStore.kt` persists configuration to private app storage. Both `DashboardWidgetCatalog` and `DashboardPresetsEngine` have zero `android.*` or `androidx.*` imports, so the entire catalog and preset state machine run as pure JVM code under unit tests.

## Architecture and Data Flow

At startup, `DashboardPresetStore.load(context)` reads `dashboard-presets.json` from `context.filesDir` and passes the raw UTF-8 text to `DashboardPresetsEngine.decodeConfig(raw)`. `decodeConfig` parses the payload with lenient `kotlinx.serialization` settings (`ignoreUnknownKeys = true`, `isLenient = true`, `encodeDefaults = true`) and passes the decoded value through `DashboardPresetsEngine.sanitize`. When the file is missing, empty, larger than 1 MiB, or malformed, the store returns `DashboardPresetsEngine.defaultConfig()` so corrupted local state never blocks the screen.

Every user action invokes a pure function on `DashboardPresetsEngine` that accepts the current `DashboardConfig` and returns a new immutable `DashboardConfig`. When saving, `DashboardPresetStore.save(context, config)` sanitizes the configuration, writes UTF-8 JSON to `dashboard-presets.json.tmp`, and moves the temporary file over `dashboard-presets.json` via `Files.move` with `StandardCopyOption.REPLACE_EXISTING` and `StandardCopyOption.ATOMIC_MOVE`. If the filesystem throws `AtomicMoveNotSupportedException`, the store falls back to a standard `REPLACE_EXISTING` move. On write failure, the temporary file is removed so the previous valid file stays intact. The store writes nothing to diagnostic logs, so custom preset names and widget layouts never appear in log output.

## 128 Widget Registry

Every pinnable card in `DashboardWidgetCatalog.all` has a unique `<namespace>:<key>` identifier. For the eight wearable data domains, the key after the colon matches the exact `DomainCardEntry.key` emitted by that domain's card builder. For Trend Engine charts, the key matches `TrendMetric.id` directly from `TrendMetric.entries`. For DNA Lab panels, the key maps to one of the 11 panel cards rendered in `DnaPanelCards.kt`. Across all 11 groups, 52 widgets are marked `dayOneLive = true` because they render from single day telemetry, profile fields, ring diagnostics, or the cached DNA report without waiting for multi night sleep history.

| Group | Prefix | Total | Day 1 Live | DataDomain | Live Key Source |
| :--- | :--- | ---: | ---: | :--- | :--- |
| `OVERVIEW` | `overview:` | 5 | 5 | `null` | Overview summary cards (`today`, `vitals`, `digest`, `cardio_summary`, `device_summary`) |
| `HEART` | `heart:` | 14 | 10 | `DataDomain.HEART` | `buildHeartCardEntries` |
| `SLEEP` | `sleep:` | 13 | 0 | `DataDomain.SLEEP` | `buildSleepCardEntries` |
| `ACTIVITY` | `activity:` | 13 | 6 | `DataDomain.ACTIVITY` | `buildActivityCardEntries` |
| `RECOVERY` | `recovery:` | 11 | 0 | `DataDomain.RECOVERY` | `buildRecoveryCards` |
| `BODY` | `body:` | 13 | 5 | `DataDomain.BODY` | `buildBodyCardEntries` |
| `RHYTHM` | `rhythm:` | 14 | 2 | `DataDomain.RHYTHM` | `buildRhythmCardEntries` |
| `LINKS` | `links:` | 13 | 2 | `DataDomain.LINKS` | `buildLinksCardEntries` |
| `RING` | `ring:` | 12 | 11 | `DataDomain.RING` | `buildRingCardEntries` |
| `TRENDS` | `trend:` | 9 | 0 | `null` | `TrendMetric.entries` |
| `DNA` | `dna:` | 11 | 11 | `null` | DNA Lab panel cards (`coverage` through `scores`) |
| Total | | 128 | 52 | | |

`DashboardWidgetCatalog` exposes direct lookup and filtering helpers for the picker UI and renderer:

1. `byId(id)` returns the matching `DashboardWidgetSpec` or `null` for unknown IDs.
2. `byGroup(group)` returns the canonical ordered list for one `WidgetGroup`.
3. `dayOneWidgets()` returns all 52 widgets marked `dayOneLive = true`.
4. `filter(query, group, dayOneOnly)` narrows by optional group and Day 1 flag, then matches every whitespace separated query token case insensitively against widget title, subtitle, ID, group label, and domain title.
5. `extractDomainCardKey(widgetId)`, `extractTrendMetricId(widgetId)`, `extractDnaCardKey(widgetId)`, and `extractOverviewKey(widgetId)` validate the ID against the catalog first and return `null` if the ID is unknown or belongs to another namespace.

## Built In Presets

`DashboardPresetsEngine.BUILT_IN_PRESETS` defines 10 curated layouts in canonical display order. On a fresh install, `daily_overview` is active. The `live_telemetry` preset contains 10 widgets that are all `dayOneLive = true`, giving a newly synced ring a complete live dashboard before the first overnight sleep record exists.

| Preset ID | Name | Widgets | Focus |
| :--- | :--- | ---: | :--- |
| `daily_overview` | Daily Overview | 7 | Balanced daily summary with live HR, live skin temp, live METs, Symptom Radar, and battery drain |
| `live_telemetry` | Live Telemetry | 10 | Day 1 raw sensor streams, beat to beat HRV (Poincare, DFA alpha1), live HR motion coupling, PPG quality, and battery |
| `morning_checkin` | Morning Check-In | 8 | Open Readiness, HRV SWC corridor, resting HR shift, sleep vs need, sleep debt, nightly temp deviation, and Symptom Radar |
| `athlete_training` | Athlete & Training | 9 | Readiness, autonomic balance, EWMA workload ratio, Banister fitness and form, strain vs recovery, HR zones, WHO goal, Peak MX, and VO2max |
| `deep_sleep` | Deep Sleep | 9 | Sleep vs need, sleep debt, bed and wake window, schedule consistency, SRI, efficiency, latency and WASO, stages vs norms, and nocturnal HR curve |
| `circadian_rhythm` | Circadian & Rhythm | 8 | 24 hour HR, activity, and skin temp clocks, phase map, M10 and L5 amplitude, chronotype MSFsc, social jetlag, and weekly rhythm |
| `cardio_longevity` | Cardio & Longevity | 9 | Live HR, resting HR, Poincare stress, Lomb-Scargle spectrum, PRSA vagal braking, VO2max, vascular age, body mass range, and ApoE cardio DNA panel |
| `science_links` | Science & Links | 7 | FDR verified strongest links, 8 by 8 correlation matrix, activity and bedtime drivers, thermal cardiac coupling, N of 1 activity split, and lag explorer |
| `ring_ops` | Ring Ops | 10 | Battery drain, charge cycles, voltage, sensor streams, PPG quality, wear state, hourly coverage, BLE sync cadence, RTC clock health, and hardware diagnostics |
| `minimal` | Minimal | 4 | Compact essentials with Today's Summary, Vitals Grid, Nightly HRV Trend, and Battery Drain |

## Custom Preset Workflow and Protection Rules

Switching presets calls `selectPreset(config, presetId)`, which updates `activePresetId` only when the target exists in `config.presets`. Pinning, unpinning, and reordering widgets work identically across built in and custom presets. `addWidget` verifies that `widgetId` exists in `DashboardWidgetCatalog` and skips duplicates. `removeWidget` drops a pinned widget and allows a preset to reach zero widgets while a user rebuilds it. `moveWidget` removes the item at `fromIndex` and reinserts it at `toIndex`, returning the input unchanged when either index is out of bounds or equal.

Built in presets remain editable so a user can tailor a default view without losing the ability to recover it. `isBuiltInModified(preset)` compares a preset's `widgetIds`, `name`, and `tagline` against the canonical entry in `BUILT_IN_PRESETS`. Both `renamePreset` and `deletePreset` refuse to modify built in presets. Calling `resetBuiltInPreset(config, presetId)` restores the canonical `widgetIds`, `name`, and `tagline` for that built in preset while leaving every other preset untouched.

Users can create their own presets from scratch with `createCustomPreset(config, name, widgetIds, tagline)` or clone any existing preset with `duplicatePreset(config, sourcePresetId, newName)`. Both operations trim the name to at most 32 characters, reject blank names by returning `config` unchanged, filter out unknown or duplicate widget IDs, mark `builtIn = false`, and activate the newly created preset immediately. Custom IDs are generated deterministically from the lowercased ASCII slug (`custom_<slug>`, or `custom_preset` when no ASCII letters or digits exist), appending `_2`, `_3`, and higher suffixes whenever an ID already exists. `renamePreset` updates a custom preset's name under the same 32 character limit. `deletePreset` removes a custom preset and switches `activePresetId` back to `daily_overview` if the deleted preset was active.

## Persistence Format and Upgrade Migration

Persisted layouts live in `context.filesDir/dashboard-presets.json` using the serialized shape of `DashboardConfig`:

```json
{
  "activePresetId": "daily_overview",
  "presets": [
    {
      "id": "daily_overview",
      "name": "Daily Overview",
      "tagline": "Balanced daily summary with live telemetry",
      "widgetIds": [
        "overview:today",
        "overview:vitals",
        "heart:live_hr",
        "body:body_live_skin_temp",
        "activity:activity_live_met",
        "body:body_symptom_radar",
        "ring:ring_battery_drain"
      ],
      "builtIn": true
    },
    {
      "id": "custom_morning_lab",
      "name": "Morning Lab",
      "tagline": "Quick telemetry check",
      "widgetIds": [
        "heart:live_hr",
        "dna:cardio"
      ],
      "builtIn": false
    }
  ]
}
```

Whenever `decodeConfig` loads saved JSON or `DashboardPresetStore.save` writes to disk, `DashboardPresetsEngine.sanitize` enforces five invariants:

1. Duplicate preset IDs collapse to the first occurrence, and duplicate or unknown widget IDs inside each preset are removed.
2. All 10 built in presets are emitted first in canonical order with `builtIn = true`. User edits to existing built in presets stay intact, and any new built in presets introduced in a future app release are backfilled automatically.
3. Custom presets follow the built ins in saved order with `builtIn = false`; entries with blank normalized names are dropped.
4. `activePresetId` falls back to `daily_overview` if the stored ID no longer resolves to a preset.
5. `DashboardPresetStore.resetAll(context)` restores factory defaults and atomically overwrites `dashboard-presets.json`.

## Verification

`DashboardPresetsTest.kt` runs as a pure JVM JUnit 4 suite under `:app:testLiteDebugUnitTest`. It checks the exact 128 widget total, per group counts, Day 1 live flags, multi token filtering, and namespace extraction helpers. To prevent silent drift between the Dashboard and domain screens, the suite instantiates all eight live domain builders (`buildHeartCardEntries`, `buildSleepCardEntries`, `buildActivityCardEntries`, `buildRecoveryCards`, `buildBodyCardEntries`, `buildRhythmCardEntries`, `buildLinksCardEntries`, and `buildRingCardEntries`) with an empty `CardContext(Summary())` and asserts exact key and order equality alongside `TrendMetric.entries`. Additional tests cover all preset mutations, built in protection and reset behavior, slug collision handling, JSON upgrade migrations, corrupt payload recovery, and atomic file persistence in `DashboardPresetStore`.
