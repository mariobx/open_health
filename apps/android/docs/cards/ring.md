# Ring & Data Cards

The Ring & Data domain covers the Oura Ring hardware and its local data pipeline. Every card in this screen inspects device power, raw sensor stream counts, optical signal integrity, wear state transitions, recording coverage, Bluetooth sync cadence, internal clock drift, local storage, or firmware diagnostics. Physiological values and clinical interpretations are excluded from this screen; heart rate and HRV belong in Heart, skin temperature belongs in Body, movement intensity belongs in Activity, and cross metric relationships belong in Links.

The screen organizes 12 cards into four filter sections: Power, Sensors, Coverage, and System. Eleven of the 12 cards activate immediately on Day 1 from a few hours of raw ring events with zero completed nights. Charge Cycles stays gated until the battery log records its first charging climb.

## Power

### Battery Drain

Question: How fast is the ring battery draining and how long will it last?

Source: `debug_data` packets (tag 97, subtype `0x24`, fields `battery_pct` and `voltage_mv`) extracted into `telemetry.batterySamples`.

Method: Calls the shared `computeBatteryForecast` engine and renders `BatteryDrainChart`. The engine sorts valid readings (0% to 100%) chronologically, isolates the latest continuous discharge segment after any upward charge jump above 2%, and computes a linear drain rate in percent per day once the segment spans at least 1 hour and drops by at least 1%. Remaining autonomy is shown in days, switching to hours when under 24 hours remain.

Gate: Ready at 1 valid battery reading (`CardState.gate("battery reading", count, 1)`). Drain rate and remaining autonomy stay hidden until the active discharge segment reaches at least 1 hour and a 1% drop.

Citation: Plett 2015.

### Charge Cycles

Question: How often is the ring charged and how much capacity is added?

Source: `debug_data` packets (tag 97, subtype `0x24`, fields `battery_pct` and `voltage_mv`) via `telemetry.batterySamples`.

Method: Sorts and deduplicates battery samples by timestamp, then scans for consecutive upward rises that accumulate at least a 3% gain (ignoring 1% to 2% fuel gauge bounce). Trailing flat plateaus at 100% are trimmed so leaving the ring on the charger after reaching full capacity does not inflate charge duration. If a charge jump occurs across a telemetry gap longer than 3 hours, the capacity gain still counts toward total cycles while its duration is excluded from average charge time. Total percentage gained divided by 100 gives cumulative equivalent full cycles (EFC).

Gate: Ready at 1 completed charge session of at least 3% gain (`CardState.gate("charge session", count, 1)`).

Citation: Plett 2015.

### Battery Voltage

Question: How does cell voltage track charge level and brownout headroom?

Source: `debug_data` packets (tag 97, subtype `0x24`, paired `battery_pct` and `voltage_mv` filtered to 2500 to 4600 mV).

Method: Plots terminal voltage against reported state of charge, aggregates readings into 10% charge buckets to draw a median curve, and computes headroom above the 3400 mV Bluetooth radio brownout threshold. Once readings span at least 5% of battery capacity, ordinary least squares regression estimates voltage slope in millivolts per 10% charge.

Gate: Ready at 3 valid voltage readings (`CardState.gate("voltage readings", count, 3)`).

Citation: Plett 2015.

## Sensors

### Sensor Streams

Question: Which ring sensor streams are recording and in what share?

Source: `quick_summary_json` (`event_counts` and `decoded_events`) decoded via `decodeQuickSummary` and `buildSensorStreamBreakdown`, with raw tag fallback over `ctx.events` (tags 65 to 139).

Method: Maps raw firmware event kinds and numeric tags into friendly non physiological stream families (Green IBI, Skin Temp, Motion, Activity MET, Step Features, BLE Sync, Time Sync, Wear State, Ring State, Feature Session, Self Test, RTC Beacon, Ring Boot, Battery & Debug), merges sibling tags from the same sensor family, computes percentage shares of total volume, and renders the shared `SensorStreamBars` chart along with total decoded share.

Gate: Ready at 1 synced event (`CardState.gate("synced event", count, 1)`).

Citation: Direct ring telemetry count.

### PPG Signal Quality

Question: How clean is the optical pulse stream and how much is artifact?

Source: `green_ibi_quality_event` packets (tag 128, arrays `quality` and `ibi_ms`).

Method: Audits each optical sample across three data integrity checks without computing heart rate or HRV. First, it checks the firmware quality flag (`quality = 1`). Second, it verifies that the inter beat interval sits inside the physiological 300 to 2000 ms window. Third, it evaluates adjacent in range pairs inside each packet (and across consecutive packets separated by at most 15 seconds) and flags relative beat to beat jumps above 30% as motion or ectopic artifacts. Combined clean yield is the share of samples passing all three checks, summarized per local hour and labelled as clean fit, moderate noise, or noisy signal.

Gate: Ready at 20 raw optical beat samples (`CardState.gate("PPG beat samples", count, 20)`).

Citation: Orphanidou 2015; Lipponen 2019.

### Feature Sessions

Question: Which background ring features ran and how did each session end?

Source: `feature_session` packets (tag 108, fields `feature_id`, `session_status`, `status_name`, and optional `value`).

Method: Maps `feature_id` values to firmware features (such as Daytime HR, Exercise HR, SpO2 Sensing, Resting HR, Real Steps, and CVA PPG) and classifies each `status_name` (or fallback `session_status` code) into starts, normal completions, interruptions (excessive movement, charging, off finger, low battery, firmware update, or no movement), or unexpected errors. Normal completion percentage divides normal ends by all ended sessions.

Gate: Ready at 1 feature session event (`CardState.gate("feature session", count, 1)`).

Citation: Direct ring firmware protocol telemetry.

## Coverage

### Wear & Ring State

Question: When was the ring worn, off finger, or on the charger?

Source: `wear_event` (tag 83, fields `state` and `text`) and `state_change` (tag 69, fields `state` and `text`) placed onto local wall time through `RingClock`.

Method: Places wear and state transitions chronologically onto the target local calendar day, carrying over the active state across midnight when an earlier transition precedes 00:00. Text descriptors (such as `chg. started`, `chg. stopped`, and `off_finger`) take precedence over numeric state bytes, while feature toggle events (`fea off`) preserve the prior wear phase when active. The trailing open interval stops at the latest observed ring event timestamp capped by current wall time so unrecorded hours are never fabricated. Daily worn minutes are checked against the 10 hour (600 minute) valid wear day standard.

Gate: Ready at 1 dated wear or state transition (`CardState.gate("wear or state event", count, 1)`).

Citation: Troiano 2008; Migueles 2017.

### Hourly Coverage

Question: Which hours across recent days have continuous recordings vs gaps?

Source: All `RingClock` dated events in `EventStore` resolved via `ctx.unixOf`.

Method: Bins every dated event by local calendar date and clock hour (00 to 23) across up to the latest 14 contiguous calendar days. Cell shading scales logarithmically against the peak hourly packet count so quiet overnight hours and busy daytime hours both remain visible. Across the span from the first observed hour to the last observed hour, the engine counts active hours, internal recording gap hours, longest continuous recording streak, and the number of calendar days with at least 10 active hours.

Gate: Ready at 1 dated ring event (`CardState.gate("dated event", count, 1)`).

Citation: Choi 2011; Migueles 2017.

### Storage Inventory

Question: How much local ring history is stored on this phone?

Source: `livePulse.totalEvents`, `quick_summary_json` (`decoded_events`, `event_counts`, `next_cursor`), `summary.device`, `summary.nights`, and dated `EventStore` timestamps.

Method: Combines core database totals and decoded event counts to compute decoded percentage, counts distinct observed calendar days and recorded nights, finds the earliest and latest dated events to report total wall clock span, and calculates average event ingest rate per hour once the span reaches at least 15 minutes.

Gate: Ready at 1 stored event (`CardState.gate("stored event", count, 1)`).

Citation: Direct local SQLite store inventory.

## System

### BLE Sync Cadence

Question: How often does the ring sync over Bluetooth and how fresh is it?

Source: `ble_connection` (tag 91), `time_sync` (tag 66), and `livePulse.lastSyncUnix`.

Method: Collects wall clock timestamps from BLE connection events, time sync packets, and the core last sync timestamp, then merges bursts within a 5 minute window into discrete sync sessions so multi packet handshakes are not double counted. Computes median, minimum, and maximum intervals between consecutive sessions and classifies elapsed time since the latest sync as fresh (up to 2 hours), recent (up to 12 hours), or overdue (beyond 12 hours).

Gate: Ready at 1 sync event or last sync timestamp (`CardState.gate("sync event", count, 1)`).

Citation: Direct BLE transport telemetry.

### RTC Clock Health

Question: How closely is the ring's internal clock tracking wall time?

Source: `rtc_beacon` (tag 133, `unix_time`), `time_sync` (tag 66, `unix_time` and `source`), `ring_start` (tag 65), and `EventStore.RingClock`.

Method: Splits sync ordered events into monotonic boot epochs whenever the decisecond counter jumps backward by more than 6 hours. Within each boot epoch, consecutive ring anchors separated by at least 60 seconds compare ring counter elapsed time (`delta_ds / 10`) against authoritative wall clock elapsed time. Intervals that disagree by more than the 2% (or 30 minute floor) agreement band are flagged as counter stalls or jumps instead of being blended into crystal drift. Consistent intervals yield median oscillator drift in parts per million (ppm) and seconds per day, alongside `RingClock` anchor residuals and near live capture offset.

Gate: Ready at 1 clock anchor (`CardState.gate("clock anchor", count, 1)`).

Citation: IEEE 1139.

### Hardware & Firmware

Question: What firmware, boot records, and self test diagnostics does the ring report?

Source: `summary.device`, `quick_summary_json.device`, `ring_start` (tag 65, JSON fields or raw 14 byte body), `self_test_data_event` (tag 121, raw `subtype` byte), and `scan_start` / `scan_end` (tags 130 and 131).

Method: Reads reported serial number and firmware version, extracts firmware, bootloader, API versions, and raw reboot reason codes from every tag 65 record (decoding the 14 byte little endian binary layout directly when historical rows lack JSON), and tracks firmware changes across boots. Self test diagnostic packets are tallied strictly by raw hexadecimal subtype byte without inferring undocumented pass or fail outcomes.

Gate: Ready when at least 1 device metadata record, boot event, or self test packet exists (`CardState.gate("device or boot record", count, 1)`).

Citation: Direct ring hardware diagnostics.
