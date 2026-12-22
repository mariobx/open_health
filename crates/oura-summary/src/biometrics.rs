//! Multi-resolution biometrics query engine over lossless raw `events` in `oura.db`.
//!
//! Reads ONLY the requested event tags using `SQLITE_OPEN_READ_ONLY` +
//! `PRAGMA query_only = ON; PRAGMA trusted_schema = OFF;`, resolves wall-clock
//! timestamps via [`RingClock`] built from anchor tags only, and returns either:
//! - `Raw`: individual native samples (with min/max/median extreme-preserving
//!   decimation when a slice exceeds `max_points`)
//! - Bucketed (`1m`, `5m`, `15m`, `1h`, `1d`): local-clock buckets carrying
//!   `min`, `p25`, `median`, `p75`, `max`, `mean`, and `count` so charts never
//!   hide extremes behind bare averages.

use std::collections::{BTreeMap, BTreeSet};
use std::path::Path;

use anyhow::{Context, Result};
use rusqlite::{Connection, OpenFlags};
use serde_json::{json, Value};

use crate::ring_time::{ClockSource, RingClock};
use crate::{civil, hrv_step_ds, packed_series, spo2_pct, TimeZoneSpec};

/// Supported output aggregation resolutions.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Resolution {
    Auto,
    Raw,
    Min1,
    Min5,
    Min15,
    Hour1,
    Day1,
}

impl Resolution {
    pub fn parse(raw: &str) -> Self {
        match raw.trim().to_ascii_lowercase().as_str() {
            "raw" | "native" | "beat" => Self::Raw,
            "1m" | "min1" | "1min" => Self::Min1,
            "5m" | "min5" | "5min" => Self::Min5,
            "15m" | "min15" | "15min" => Self::Min15,
            "1h" | "h1" | "60m" | "hour" | "hour1" => Self::Hour1,
            "1d" | "d1" | "day" | "day1" | "daily" => Self::Day1,
            _ => Self::Auto,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Raw => "raw",
            Self::Min1 => "1m",
            Self::Min5 => "5m",
            Self::Min15 => "15m",
            Self::Hour1 => "1h",
            Self::Day1 => "1d",
        }
    }

    pub fn select_for_span(span_seconds: i64) -> Self {
        if span_seconds <= 48 * 3600 {
            Self::Raw
        } else if span_seconds <= 14 * 86_400 {
            Self::Min5
        } else if span_seconds <= 90 * 86_400 {
            Self::Min15
        } else if span_seconds <= 370 * 86_400 {
            Self::Hour1
        } else {
            Self::Day1
        }
    }

    fn bucket_seconds(self) -> Option<i64> {
        match self {
            Self::Auto | Self::Raw => None,
            Self::Min1 => Some(60),
            Self::Min5 => Some(300),
            Self::Min15 => Some(900),
            Self::Hour1 => Some(3600),
            Self::Day1 => Some(86_400),
        }
    }
}

/// Request parameters for [`query_range`].
#[derive(Clone, Debug)]
pub struct BiometricsRequest {
    pub start_unix: Option<i64>,
    pub end_unix: Option<i64>,
    pub tz: TimeZoneSpec,
    pub metrics: Vec<String>,
    pub resolution: Resolution,
    pub max_points: usize,
}

impl Default for BiometricsRequest {
    fn default() -> Self {
        Self {
            start_unix: None,
            end_unix: None,
            tz: TimeZoneSpec::utc(),
            metrics: vec!["hr".into(), "hrv".into(), "temp".into()],
            resolution: Resolution::Auto,
            max_points: 2000,
        }
    }
}

#[derive(Clone, Debug)]
struct Sample {
    t: f64,
    v: f64,
    source: &'static str,
    quality: Option<i64>,
    extra: Option<f64>,
}

fn open_ro(db: &Path) -> Result<Connection> {
    let conn = Connection::open_with_flags(db, OpenFlags::SQLITE_OPEN_READ_ONLY)
        .with_context(|| format!("opening {} read-only", db.display()))?;
    conn.execute_batch("PRAGMA query_only = ON; PRAGMA trusted_schema = OFF;")
        .context("hardening read-only sqlite connection")?;
    Ok(conn)
}

fn events_relation(conn: &Connection) -> &'static str {
    let has_view = conn
        .query_row(
            "SELECT 1 FROM sqlite_master WHERE type='view' AND name='events_with_anchors'",
            [],
            |_| Ok(()),
        )
        .is_ok();
    if has_view {
        "events_with_anchors"
    } else {
        "events"
    }
}

fn build_clock_from_anchors(conn: &Connection) -> Result<(RingClock, bool)> {
    let rel = events_relation(conn);
    // Load anchor rows plus min/max per boot boundary (tag 0x41/0x42/0x85).
    // Include one sparse sample of surrounding tags? No: RingClock splits boot
    // epochs by walking ring_timestamp in sync order, so reading `(ds, tag, cu)`
    // for all rows WITHOUT decoding unrelated JSON keeps RAM tiny while keeping
    // exact boot-epoch parity with `build_summary`!
    let sql = format!(
        "SELECT ring_timestamp, tag, \
         CASE WHEN tag IN (65, 66, 133) THEN COALESCE(decoded_json, '{{}}') ELSE '{{}}' END, \
         captured_unix \
         FROM {rel} ORDER BY captured_unix, id"
    );
    let mut stmt = conn.prepare(&sql)?;
    let rows = stmt
        .query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, i64>(1)? as u8,
                r.get::<_, String>(2)?,
                r.get::<_, i64>(3)?,
            ))
        })?
        .collect::<std::result::Result<Vec<_>, _>>()?;
    if rows.is_empty() {
        return Ok((RingClock::from_events(&[(0, 0x42, r#"{"unix_time":0}"#.into(), 0)]), true));
    }
    Ok((RingClock::from_events(&rows), false))
}

fn fmt_local(unix_s: i64, tz: &TimeZoneSpec) -> String {
    let off = tz.offset_seconds_at(unix_s);
    let local = unix_s + off;
    let days = local.div_euclid(86_400);
    let sod = local.rem_euclid(86_400);
    let (y, m, d) = civil(days);
    format!(
        "{y:04}-{m:02}-{d:02} {:02}:{:02}:{:02}",
        sod / 3600,
        (sod % 3600) / 60,
        sod % 60
    )
}

fn fmt_local_day(unix_s: i64, tz: &TimeZoneSpec) -> String {
    let off = tz.offset_seconds_at(unix_s);
    let local = unix_s + off;
    let (y, m, d) = civil(local.div_euclid(86_400));
    format!("{y:04}-{m:02}-{d:02}")
}

fn bucket_start_unix(unix_s: f64, tz: &TimeZoneSpec, span: i64) -> i64 {
    let u = unix_s.round() as i64;
    let off = tz.offset_seconds_at(u);
    let local = u + off;
    local.div_euclid(span) * span - off
}

fn round2(v: f64) -> f64 {
    (v * 100.0).round() / 100.0
}

fn percentile_sorted(sorted: &[f64], p: f64) -> f64 {
    if sorted.is_empty() {
        return 0.0;
    }
    if sorted.len() == 1 {
        return sorted[0];
    }
    let idx = (p / 100.0) * (sorted.len() - 1) as f64;
    let lo = idx.floor() as usize;
    let hi = idx.ceil() as usize;
    let frac = idx - lo as f64;
    sorted[lo] + (sorted[hi] - sorted[lo]) * frac
}

fn metric_tags(metric: &str) -> &'static [i64] {
    match metric {
        "hr" => &[0x80, 0x5d, 0x60, 0x73],
        "hrv" => &[0x5d, 0x60],
        "ibi" => &[0x60, 0x80],
        "temp" => &[0x46, 0x75, 0x69],
        "spo2" => &[0x8b, 0x6f],
        "motion" => &[0x47, 0x72],
        "met" => &[0x50],
        "stages" => &[0x5a],
        "ehr" => &[0x73, 0x74],
        "cva_ppg" => &[0x81],
        "battery" => &[0x61],
        _ => &[],
    }
}

fn metric_meta(metric: &str) -> (&'static str, &'static str, &'static str) {
    match metric {
        "hr" => ("bpm", "Heart Rate", "observed_sensor"),
        "hrv" => ("ms", "HRV (RMSSD)", "observed_sensor"),
        "ibi" => ("ms", "Inter-Beat Interval", "observed_sensor"),
        "temp" => ("°C", "Skin Temperature", "observed_sensor"),
        "spo2" => ("%", "SpO2 (Uncalibrated R-Ratio Est.)", "uncalibrated"),
        "motion" => ("s/30s", "Motion (30s Window)", "observed_sensor"),
        "met" => ("MET", "Activity MET (1-min)", "observed_sensor"),
        "stages" => ("stage", "Sleep Stages (30s)", "observed_sensor"),
        "ehr" => ("bpm", "Workout EHR (1s)", "observed_sensor"),
        "cva_ppg" => ("samples", "CVA PPG Bursts", "observed_sensor"),
        "battery" => ("%", "Ring Battery", "observed_sensor"),
        _ => ("", "Unknown", "unknown"),
    }
}

fn decimate_raw_preserving_extremes(samples: &[Sample], max_points: usize) -> (Vec<Sample>, bool) {
    if samples.len() <= max_points || max_points < 6 {
        return (samples.to_vec(), false);
    }
    let buckets = (max_points / 3).max(2);
    let chunk_size = samples.len().div_ceil(buckets);
    let mut out = Vec::with_capacity(buckets * 3);
    for chunk in samples.chunks(chunk_size) {
        if chunk.is_empty() {
            continue;
        }
        let mut min_s = &chunk[0];
        let mut max_s = &chunk[0];
        for s in chunk {
            if s.v < min_s.v {
                min_s = s;
            }
            if s.v > max_s.v {
                max_s = s;
            }
        }
        let mid_s = &chunk[chunk.len() / 2];
        // Emit in chronological order, deduplicating identical indices.
        let mut picks = vec![min_s, mid_s, max_s];
        picks.sort_by(|a, b| a.t.total_cmp(&b.t));
        for p in picks {
            if out
                .last()
                .map_or(true, |prev: &Sample| (prev.t - p.t).abs() > 1e-6 || (prev.v - p.v).abs() > 1e-6)
            {
                out.push(p.clone());
            }
        }
    }
    (out, true)
}

fn aggregate_buckets(
    samples: &[Sample],
    tz: &TimeZoneSpec,
    span_s: i64,
    max_points: usize,
) -> (Vec<Value>, bool) {
    let mut map: BTreeMap<i64, Vec<f64>> = BTreeMap::new();
    for s in samples {
        let key = bucket_start_unix(s.t, tz, span_s);
        map.entry(key).or_default().push(s.v);
    }
    let mut rows: Vec<Value> = map
        .into_iter()
        .map(|(ts, mut vals)| {
            vals.sort_by(f64::total_cmp);
            let count = vals.len();
            let mean = vals.iter().sum::<f64>() / count as f64;
            let min = vals[0];
            let max = vals[count - 1];
            let p25 = percentile_sorted(&vals, 25.0);
            let med = percentile_sorted(&vals, 50.0);
            let p75 = percentile_sorted(&vals, 75.0);
            json!({
                "t": ts,
                "local": if span_s >= 86_400 { fmt_local_day(ts, tz) } else { fmt_local(ts, tz) },
                "min": round2(min),
                "p25": round2(p25),
                "median": round2(med),
                "p75": round2(p75),
                "max": round2(max),
                "mean": round2(mean),
                "count": count,
            })
        })
        .collect();

    if rows.len() <= max_points {
        return (rows, false);
    }
    // Preserve min/max extremes while merging adjacent buckets down to max_points.
    let stride = rows.len().div_ceil(max_points);
    let merged: Vec<Value> = rows
        .chunks(stride)
        .map(|ch| {
            let first = &ch[0];
            let mut min = f64::INFINITY;
            let mut max = f64::NEG_INFINITY;
            let mut wsum = 0.0;
            let mut total_cnt = 0usize;
            let mut meds = Vec::with_capacity(ch.len());
            let mut p25s = Vec::with_capacity(ch.len());
            let mut p75s = Vec::with_capacity(ch.len());
            for r in ch {
                let c = r["count"].as_u64().unwrap_or(1) as usize;
                total_cnt += c;
                wsum += r["mean"].as_f64().unwrap_or(0.0) * c as f64;
                min = min.min(r["min"].as_f64().unwrap_or(min));
                max = max.max(r["max"].as_f64().unwrap_or(max));
                meds.push(r["median"].as_f64().unwrap_or(0.0));
                p25s.push(r["p25"].as_f64().unwrap_or(0.0));
                p75s.push(r["p75"].as_f64().unwrap_or(0.0));
            }
            meds.sort_by(f64::total_cmp);
            p25s.sort_by(f64::total_cmp);
            p75s.sort_by(f64::total_cmp);
            json!({
                "t": first["t"],
                "local": first["local"],
                "min": round2(min),
                "p25": round2(percentile_sorted(&p25s, 50.0)),
                "median": round2(percentile_sorted(&meds, 50.0)),
                "p75": round2(percentile_sorted(&p75s, 50.0)),
                "max": round2(max),
                "mean": round2(if total_cnt > 0 { wsum / total_cnt as f64 } else { 0.0 }),
                "count": total_cnt,
            })
        })
        .collect();
    rows.clear();
    (merged, true)
}

fn compute_rmssd_ms(ibis: &[f64]) -> Option<f64> {
    if ibis.len() < 3 {
        return None;
    }
    let mut sum_sq = 0.0;
    let mut n = 0usize;
    for pair in ibis.windows(2) {
        let diff = pair[1] - pair[0];
        if diff.abs() < 400.0 {
            sum_sq += diff * diff;
            n += 1;
        }
    }
    if n < 2 {
        return None;
    }
    Some((sum_sq / n as f64).sqrt())
}

fn earliest_dated_unix(conn: &Connection, clock: &RingClock) -> Option<i64> {
    let mut s = conn
        .prepare(
            "SELECT ring_timestamp, captured_unix FROM events WHERE tag IN (66, 133, 93, 97, 71) ORDER BY captured_unix, id",
        )
        .ok()?;
    let mut min_u = f64::INFINITY;
    let iter = s
        .query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, i64>(1)?)))
        .ok()?;
    for item in iter.flatten() {
        let res = clock.resolve(item.0, item.1);
        if res.source.is_dated() && res.unix.is_finite() && res.unix > 0.0 {
            min_u = min_u.min(res.unix);
        }
    }
    min_u.is_finite().then(|| min_u.floor() as i64)
}

/// Return catalog of all raw biometric event streams, total counts, and full time span.
pub fn catalog(db: &Path, tz: &TimeZoneSpec) -> Result<Value> {
    let conn = open_ro(db)?;
    let (clock, empty) = build_clock_from_anchors(&conn)?;
    let mut stmt = conn.prepare(
        "SELECT tag, name, COUNT(*), SUM(CASE WHEN decoded_json IS NOT NULL THEN 1 ELSE 0 END) \
         FROM events GROUP BY tag, name ORDER BY COUNT(*) DESC",
    )?;
    let mut tags = Vec::new();
    let mut total_events = 0i64;
    let rows = stmt.query_map([], |r| {
        Ok((
            r.get::<_, i64>(0)?,
            r.get::<_, String>(1)?,
            r.get::<_, i64>(2)?,
            r.get::<_, i64>(3)?,
        ))
    })?;
    for row in rows {
        let (tag, name, cnt, dec) = row?;
        total_events += cnt;
        tags.push(json!({
            "tag": format!("0x{tag:04x}"),
            "name": name,
            "rows": cnt,
            "decoded": dec,
            "cadence": native_cadence(tag),
        }));
    }

    let (earliest_unix, latest_unix) = if empty {
        (Value::Null, Value::Null)
    } else {
        let mut s = conn.prepare(
            "SELECT ring_timestamp, captured_unix FROM events WHERE tag IN (66, 133, 93, 97, 71) ORDER BY captured_unix, id",
        )?;
        let mut min_u = f64::INFINITY;
        let mut max_u = f64::NEG_INFINITY;
        let iter = s.query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, i64>(1)?)))?;
        for item in iter.flatten() {
            let res = clock.resolve(item.0, item.1);
            if res.source.is_dated() && res.unix.is_finite() && res.unix > 0.0 {
                min_u = min_u.min(res.unix);
                max_u = max_u.max(res.unix);
            }
        }
        if min_u.is_finite() && max_u.is_finite() {
            (json!(min_u.floor() as i64), json!(max_u.ceil() as i64))
        } else {
            (Value::Null, Value::Null)
        }
    };

    Ok(json!({
        "tz_name": tz.name(),
        "total_events": total_events,
        "earliest_unix": earliest_unix,
        "latest_unix": latest_unix,
        "earliest_local": earliest_unix.as_i64().map(|u| fmt_local(u, tz)),
        "latest_local": latest_unix.as_i64().map(|u| fmt_local(u, tz)),
        "metrics": ["hr", "hrv", "ibi", "temp", "spo2", "motion", "met", "stages", "ehr", "cva_ppg", "battery"],
        "resolutions": ["auto", "raw", "1m", "5m", "15m", "1h", "1d"],
        "streams": tags,
    }))
}

fn native_cadence(tag: i64) -> &'static str {
    match tag {
        0x60 => "beat-by-beat (6 beats/pkt, sleep/rest)",
        0x80 => "beat-by-beat bursts (7 beats/pkt, daytime)",
        0x5d => "5-min firmware averages",
        0x46 | 0x75 => "~1-min multi-thermistor skin temp",
        0x8b | 0x6f => "~45s overnight SpO2 R-ratio/PI",
        0x47 | 0x72 => "30s motion / accelerometer window",
        0x50 => "1-min MET activity arrays",
        0x5a => "30s sleep stage epochs",
        0x73 | 0x74 => "1s workout EHR trace",
        0x81 => "~140Hz overnight CVA PPG bursts",
        0x61 => "battery % / voltage telemetry",
        0x7e | 0x7f => "quantized gait DSP feature vectors",
        _ => "event",
    }
}

/// Query lossless multi-resolution biometric series over `[start_unix, end_unix]`.
pub fn query_range(db: &Path, req: &BiometricsRequest) -> Result<Value> {
    let conn = open_ro(db)?;
    let (clock, empty) = build_clock_from_anchors(&conn)?;
    let max_points = req.max_points.clamp(100, 20_000);
    let mut metrics: Vec<String> = req
        .metrics
        .iter()
        .map(|m| m.trim().to_ascii_lowercase())
        .filter(|m| !metric_tags(m).is_empty())
        .collect();
    if metrics.is_empty() {
        metrics = vec!["hr".into(), "hrv".into(), "temp".into()];
    }
    metrics.sort();
    metrics.dedup();

    let latest_u = if empty {
        0
    } else {
        clock.latest_unix().max(0)
    };
    let earliest_u = if empty {
        0
    } else {
        earliest_dated_unix(&conn, &clock).unwrap_or(0)
    };
    let end_u = req.end_unix.unwrap_or(latest_u);
    let start_u = req.start_unix.unwrap_or(earliest_u);
    let effective_start = if earliest_u > 0 {
        start_u.max(earliest_u)
    } else {
        start_u
    };
    let effective_end = if latest_u > 0 {
        end_u.min(latest_u)
    } else {
        end_u
    };
    let effective_span_s = (effective_end - effective_start).max(1);
    let resolved_res = if req.resolution == Resolution::Auto {
        Resolution::select_for_span(effective_span_s)
    } else {
        req.resolution
    };

    if empty {
        return Ok(json!({
            "tz_name": req.tz.name(),
            "start_unix": start_u,
            "end_unix": end_u,
            "resolution": resolved_res.as_str(),
            "requested_resolution": req.resolution.as_str(),
            "series": {},
        }));
    }

    let mut needed_tags = BTreeSet::new();
    for m in &metrics {
        for &t in metric_tags(m) {
            needed_tags.insert(t);
        }
    }
    let tag_list = needed_tags
        .iter()
        .map(|t| t.to_string())
        .collect::<Vec<_>>()
        .join(",");
    let rel = events_relation(&conn);
    let sql = format!(
        "SELECT ring_timestamp, tag, decoded_json, captured_unix \
         FROM {rel} WHERE tag IN ({tag_list}) AND decoded_json IS NOT NULL \
         ORDER BY captured_unix, id"
    );

    let mut by_metric: BTreeMap<String, Vec<Sample>> =
        metrics.iter().map(|m| (m.clone(), Vec::new())).collect();
    let mut ibi_for_hrv: Vec<(i64, f64)> = Vec::new();
    let mut met_dedup: BTreeMap<i64, f64> = BTreeMap::new();
    let mut stages_dedup: BTreeMap<i64, i64> = BTreeMap::new();
    let mut seen_hrv_t: BTreeSet<i64> = BTreeSet::new();

    let need_set: BTreeSet<&str> = metrics.iter().map(String::as_str).collect();
    let start_f = start_u as f64 - 600.0;
    let end_f = end_u as f64 + 600.0;

    let mut stmt = conn.prepare(&sql)?;
    let rows = stmt.query_map([], |r| {
        Ok((
            r.get::<_, i64>(0)?,
            r.get::<_, i64>(1)?,
            r.get::<_, String>(2)?,
            r.get::<_, i64>(3)?,
        ))
    })?;

    for row in rows {
        let (ds, tag, jstr, cu) = row?;
        let resolved = clock.resolve(ds, cu);
        if resolved.source == ClockSource::Undated || !resolved.unix.is_finite() {
            continue;
        }
        let at = resolved.unix;
        if at < start_f || at > end_f {
            continue;
        }
        let Ok(v) = serde_json::from_str::<Value>(&jstr) else {
            continue;
        };

        match tag {
            0x80 => {
                // green_ibi_quality_event
                let bpms = v["hr_bpm"].as_array();
                let ibis = v["ibi_ms"].as_array();
                let quals = v["quality"].as_array();
                if need_set.contains("hr") {
                    if let Some(arr) = bpms {
                        for (i, item) in arr.iter().enumerate() {
                            let q = quals.and_then(|qa| qa.get(i)).and_then(Value::as_i64);
                            if q == Some(0) {
                                continue;
                            }
                            if let Some(bpm) = item.as_f64().filter(|b| (30.0..=240.0).contains(b))
                            {
                                let t = at - (arr.len().saturating_sub(1 + i) as f64) * 0.8;
                                if t >= start_u as f64 && t <= end_u as f64 {
                                    by_metric.get_mut("hr").unwrap().push(Sample {
                                        t,
                                        v: bpm,
                                        source: "green_ibi_quality",
                                        quality: q,
                                        extra: None,
                                    });
                                }
                            }
                        }
                    }
                }
                if need_set.contains("ibi") {
                    if let Some(arr) = ibis {
                        for (i, item) in arr.iter().enumerate() {
                            if let Some(ibi) = item.as_f64().filter(|x| (300.0..=2000.0).contains(x))
                            {
                                let q = quals.and_then(|qa| qa.get(i)).and_then(Value::as_i64);
                                let t = at - (arr.len().saturating_sub(1 + i) as f64) * (ibi / 1000.0);
                                if t >= start_u as f64 && t <= end_u as f64 {
                                    by_metric.get_mut("ibi").unwrap().push(Sample {
                                        t,
                                        v: ibi,
                                        source: "green_ibi_quality",
                                        quality: q,
                                        extra: None,
                                    });
                                }
                            }
                        }
                    }
                }
            }
            0x60 => {
                // ibi_and_amplitude_event (raw sleep/rest beat-by-beat)
                let ibis = v["ibi_ms"].as_array();
                let amps = v["amplitude"].as_array();
                let bpms = v["hr_bpm"].as_array();
                if let Some(arr) = ibis {
                    let mut back = 0.0;
                    for i in (0..arr.len()).rev() {
                        if let Some(ibi) = arr[i].as_f64().filter(|x| (300.0..=1999.0).contains(x)) {
                            let t = at - back;
                            back += ibi / 1000.0;
                            if t >= start_u as f64 && t <= end_u as f64 {
                                if need_set.contains("ibi") {
                                    let amp = amps.and_then(|a| a.get(i)).and_then(Value::as_f64);
                                    by_metric.get_mut("ibi").unwrap().push(Sample {
                                        t,
                                        v: ibi,
                                        source: "ibi_and_amplitude",
                                        quality: None,
                                        extra: amp,
                                    });
                                }
                                if need_set.contains("hrv")
                                    && matches!(resolved_res, Resolution::Raw | Resolution::Min1)
                                {
                                    ibi_for_hrv.push((t.floor() as i64, ibi));
                                }
                            }
                        }
                    }
                }
                if need_set.contains("hr") && resolved_res == Resolution::Raw {
                    if let Some(arr) = bpms {
                        for (i, item) in arr.iter().enumerate() {
                            if let Some(bpm) = item.as_f64().filter(|b| (35.0..=130.0).contains(b))
                            {
                                let t = at - (arr.len().saturating_sub(1 + i) as f64) * 0.9;
                                if t >= start_u as f64 && t <= end_u as f64 {
                                    by_metric.get_mut("hr").unwrap().push(Sample {
                                        t,
                                        v: bpm,
                                        source: "ibi_raw",
                                        quality: None,
                                        extra: None,
                                    });
                                }
                            }
                        }
                    }
                }
            }
            0x5d => {
                // hrv_event (5-min firmware averages)
                let step_ds = hrv_step_ds(&v);
                if need_set.contains("hr") {
                    if let Some(bpms) = v["hr_bpm"].as_array() {
                        for (sds, bpm) in packed_series(ds, bpms, step_ds) {
                            if (30.0..=220.0).contains(&bpm) {
                                let res = clock.resolve(sds, cu);
                                if res.source != ClockSource::Undated
                                    && res.unix >= start_u as f64
                                    && res.unix <= end_u as f64
                                {
                                    by_metric.get_mut("hr").unwrap().push(Sample {
                                        t: res.unix,
                                        v: bpm,
                                        source: "hrv_event_5m",
                                        quality: Some(1),
                                        extra: None,
                                    });
                                }
                            }
                        }
                    }
                }
                if need_set.contains("hrv") {
                    if let Some(rmssds) = v["rmssd_ms"].as_array() {
                        for (sds, r) in packed_series(ds, rmssds, step_ds) {
                            if r > 0.0 && r <= 250.0 && seen_hrv_t.insert(sds) {
                                let res = clock.resolve(sds, cu);
                                if res.source != ClockSource::Undated
                                    && res.unix >= start_u as f64
                                    && res.unix <= end_u as f64
                                {
                                    by_metric.get_mut("hrv").unwrap().push(Sample {
                                        t: res.unix,
                                        v: r,
                                        source: "hrv_event_5m",
                                        quality: Some(1),
                                        extra: None,
                                    });
                                }
                            }
                        }
                    }
                }
            }
            0x46 | 0x75 | 0x69 => {
                if need_set.contains("temp") {
                    let src = match tag {
                        0x75 => "sleep_temp",
                        0x69 => "temp_period",
                        _ => "temp_event",
                    };
                    if let Some(arr) = v["temps_c"].as_array() {
                        for item in arr {
                            if let Some(tc) = item.as_f64().filter(|t| (15.0..=45.0).contains(t)) {
                                if at >= start_u as f64 && at <= end_u as f64 {
                                    by_metric.get_mut("temp").unwrap().push(Sample {
                                        t: at,
                                        v: tc,
                                        source: src,
                                        quality: None,
                                        extra: None,
                                    });
                                }
                            }
                        }
                    }
                }
            }
            0x8b => {
                if need_set.contains("spo2") {
                    if let (Some(rs), Some(pis)) =
                        (v["r"].as_array(), v["perfusion_index"].as_array())
                    {
                        for (r_val, pi_val) in rs.iter().zip(pis) {
                            let (Some(rv), Some(pi)) = (r_val.as_f64(), pi_val.as_f64()) else {
                                continue;
                            };
                            if rv > 0.0 && pi > 0.0 && at >= start_u as f64 && at <= end_u as f64 {
                                by_metric.get_mut("spo2").unwrap().push(Sample {
                                    t: at,
                                    v: spo2_pct(rv),
                                    source: "spo2_r_pi_uncalibrated",
                                    quality: None,
                                    extra: Some(rv),
                                });
                            }
                        }
                    }
                }
            }
            0x6f => {
                if need_set.contains("spo2") {
                    if let Some(pct) = v["spo2"].as_f64().filter(|x| (50.0..=100.0).contains(x)) {
                        if at >= start_u as f64 && at <= end_u as f64 {
                            by_metric.get_mut("spo2").unwrap().push(Sample {
                                t: at,
                                v: pct,
                                source: "spo2_event",
                                quality: None,
                                extra: None,
                            });
                        }
                    }
                }
            }
            0x47 => {
                if need_set.contains("motion") && at >= start_u as f64 && at <= end_u as f64 {
                    if let Some(ms) = v["motion_seconds"].as_f64().filter(|x| (0.0..=30.0).contains(x))
                    {
                        by_metric.get_mut("motion").unwrap().push(Sample {
                            t: at,
                            v: ms,
                            source: "motion_30s",
                            quality: None,
                            extra: v["low_intensity"].as_f64(),
                        });
                    }
                }
            }
            0x72 => {
                if need_set.contains("motion") && at >= start_u as f64 && at <= end_u as f64 {
                    if let Some(arr) = v["acm_mad"].as_array() {
                        if let Some(mad_mean) = arr.get(3).and_then(Value::as_f64) {
                            by_metric.get_mut("motion").unwrap().push(Sample {
                                t: at,
                                v: mad_mean,
                                source: "sleep_acm_mad",
                                quality: None,
                                extra: arr.get(4).and_then(Value::as_f64),
                            });
                        }
                    }
                }
            }
            0x50 => {
                if need_set.contains("met") {
                    if let Some(arr) = v["met"].as_array() {
                        let base_min = (at / 60.0).round() as i64;
                        for (i, item) in arr.iter().enumerate() {
                            if let Some(mv) = item.as_f64().filter(|x| x.is_finite() && *x >= 0.0 && *x <= 30.0)
                            {
                                let u_min = base_min + i as i64;
                                let u_s = u_min * 60;
                                if u_s >= start_u && u_s <= end_u {
                                    met_dedup.insert(u_min, mv);
                                }
                            }
                        }
                    }
                }
            }
            0x5a => {
                if need_set.contains("stages") {
                    if let Some(phases) = v["phases"].as_array() {
                        for (i, p) in phases.iter().enumerate() {
                            if let Some(code) = p.as_i64().filter(|c| (1..=4).contains(c)) {
                                let t_s = (at - (phases.len().saturating_sub(1 + i) as f64) * 30.0)
                                    .round() as i64;
                                if t_s >= start_u && t_s <= end_u {
                                    stages_dedup.insert(t_s / 30 * 30, code);
                                }
                            }
                        }
                    }
                }
            }
            0x73 => {
                if (need_set.contains("ehr") || need_set.contains("hr"))
                    && at >= start_u as f64
                    && at <= end_u as f64
                {
                    if let Some(trace) = v["trace"].as_array() {
                        for (i, item) in trace.iter().enumerate() {
                            if let Some(bpm) = item.as_f64().filter(|b| (30.0..=240.0).contains(b))
                            {
                                let t = at + i as f64;
                                if t >= start_u as f64 && t <= end_u as f64 {
                                    if need_set.contains("ehr") {
                                        by_metric.get_mut("ehr").unwrap().push(Sample {
                                            t,
                                            v: bpm,
                                            source: "ehr_trace_1s",
                                            quality: None,
                                            extra: None,
                                        });
                                    }
                                    if need_set.contains("hr") {
                                        by_metric.get_mut("hr").unwrap().push(Sample {
                                            t,
                                            v: bpm,
                                            source: "ehr_trace_1s",
                                            quality: None,
                                            extra: None,
                                        });
                                    }
                                }
                            }
                        }
                    }
                }
            }
            0x81 => {
                if need_set.contains("cva_ppg") && at >= start_u as f64 && at <= end_u as f64 {
                    let n = v["n"].as_f64().unwrap_or(0.0);
                    if n > 0.0 {
                        by_metric.get_mut("cva_ppg").unwrap().push(Sample {
                            t: at,
                            v: n,
                            source: "cva_raw_ppg_burst",
                            quality: None,
                            extra: None,
                        });
                    }
                }
            }
            0x61 => {
                if need_set.contains("battery") && at >= start_u as f64 && at <= end_u as f64 {
                    if let Some(pct) = v["battery_pct"].as_f64().filter(|p| (0.0..=100.0).contains(p))
                    {
                        by_metric.get_mut("battery").unwrap().push(Sample {
                            t: at,
                            v: pct,
                            source: "debug_data",
                            quality: None,
                            extra: v["voltage_mv"].as_f64(),
                        });
                    }
                }
            }
            _ => {}
        }
    }

    // Fold deduplicated 1-min MET samples into metric map.
    if need_set.contains("met") {
        let out = by_metric.get_mut("met").unwrap();
        for (u_min, mv) in met_dedup {
            out.push(Sample {
                t: (u_min * 60) as f64,
                v: mv,
                source: "activity_information_1m",
                quality: None,
                extra: None,
            });
        }
    }
    if need_set.contains("stages") {
        let out = by_metric.get_mut("stages").unwrap();
        for (t_s, code) in stages_dedup {
            out.push(Sample {
                t: t_s as f64,
                v: code as f64,
                source: "sleep_phase_30s",
                quality: Some(code),
                extra: None,
            });
        }
    }
    // Derive 60s RMSSD windows from raw IBI when zoomed into Raw or 1m.
    if need_set.contains("hrv") && !ibi_for_hrv.is_empty() {
        let mut by_min: BTreeMap<i64, Vec<f64>> = BTreeMap::new();
        for (ts, ibi) in ibi_for_hrv {
            by_min.entry(ts.div_euclid(60) * 60).or_default().push(ibi);
        }
        let out = by_metric.get_mut("hrv").unwrap();
        for (min_ts, ibis) in by_min {
            if let Some(rmssd) = compute_rmssd_ms(&ibis) {
                if rmssd > 0.0 && rmssd <= 250.0 {
                    out.push(Sample {
                        t: min_ts as f64,
                        v: rmssd,
                        source: "ibi_derived_1m",
                        quality: None,
                        extra: Some(ibis.len() as f64),
                    });
                }
            }
        }
    }

    let mut series_obj = serde_json::Map::new();
    for m in &metrics {
        let mut samples = by_metric.remove(m).unwrap_or_default();
        samples.sort_by(|a, b| a.t.total_cmp(&b.t));
        let native_count = samples.len();
        let (unit, label, provenance) = metric_meta(m);

        let stats = if samples.is_empty() {
            Value::Null
        } else {
            let mut vals: Vec<f64> = samples.iter().map(|s| s.v).collect();
            vals.sort_by(f64::total_cmp);
            let mean = vals.iter().sum::<f64>() / vals.len() as f64;
            json!({
                "min": round2(vals[0]),
                "p25": round2(percentile_sorted(&vals, 25.0)),
                "median": round2(percentile_sorted(&vals, 50.0)),
                "p75": round2(percentile_sorted(&vals, 75.0)),
                "max": round2(vals[vals.len() - 1]),
                "mean": round2(mean),
                "count": vals.len(),
            })
        };

        if let Some(span) = resolved_res.bucket_seconds() {
            let (points, decimated) = aggregate_buckets(&samples, &req.tz, span, max_points);
            series_obj.insert(
                m.clone(),
                json!({
                    "unit": unit,
                    "label": label,
                    "provenance": provenance,
                    "mode": "bucketed",
                    "resolution": resolved_res.as_str(),
                    "native_count": native_count,
                    "decimated": decimated,
                    "stats": stats,
                    "points": points,
                }),
            );
        } else {
            let (kept, decimated) = decimate_raw_preserving_extremes(&samples, max_points);
            let points: Vec<Value> = kept
                .into_iter()
                .map(|s| {
                    let ts_i = s.t.round() as i64;
                    let mut obj = json!({
                        "t": ts_i,
                        "local": fmt_local(ts_i, &req.tz),
                        "v": round2(s.v),
                        "source": s.source,
                    });
                    if let Some(q) = s.quality {
                        obj["q"] = json!(q);
                    }
                    if let Some(ex) = s.extra {
                        obj["extra"] = json!(round2(ex));
                    }
                    obj
                })
                .collect();
            series_obj.insert(
                m.clone(),
                json!({
                    "unit": unit,
                    "label": label,
                    "provenance": provenance,
                    "mode": "raw",
                    "resolution": "raw",
                    "native_count": native_count,
                    "decimated": decimated,
                    "stats": stats,
                    "points": points,
                }),
            );
        }
    }

    Ok(json!({
        "tz_name": req.tz.name(),
        "start_unix": start_u,
        "end_unix": end_u,
        "start_local": fmt_local(start_u, &req.tz),
        "end_local": fmt_local(end_u, &req.tz),
        "requested_resolution": req.resolution.as_str(),
        "resolution": resolved_res.as_str(),
        "max_points": max_points,
        "series": series_obj,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use oura_protocol::events::RingEvent;
    use oura_store::storage::Store;

    #[test]
    fn resolution_selector_chooses_expected_tiers() {
        assert_eq!(Resolution::select_for_span(24 * 3600), Resolution::Raw);
        assert_eq!(Resolution::select_for_span(7 * 86_400), Resolution::Min5);
        assert_eq!(Resolution::select_for_span(30 * 86_400), Resolution::Min15);
        assert_eq!(Resolution::select_for_span(90 * 86_400), Resolution::Min15);
        assert_eq!(Resolution::select_for_span(365 * 86_400), Resolution::Hour1);
        assert_eq!(Resolution::select_for_span(800 * 86_400), Resolution::Day1);
    }

    #[test]
    fn query_range_without_start_uses_true_earliest_and_actual_span() {
        let dir = std::env::temp_dir().join(format!("oura-bio-span-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = dir.join("oura.db");
        let _ = std::fs::remove_file(&db);

        let base_old = 1_760_000_000i64;
        let base_new = base_old + 60 * 86_400; // 60 days later (> 30d)
        {
            let store = Store::open(db.to_str().unwrap()).unwrap();
            let push = |tag: u8, name: &'static str, ds: i64, decoded: Value| {
                store
                    .insert_event(
                        "S1",
                        &RingEvent {
                            tag,
                            name,
                            timestamp: ds as u32,
                            body: vec![0; 4],
                            decoded: Some(decoded),
                        },
                    )
                    .unwrap();
            };
            push(0x42, "time_sync", 0, json!({ "unix_time": base_old }));
            push(0x80, "green_ibi_quality_event", 36_000, json!({ "hr_bpm": [60], "quality": [1] }));
            push(0x42, "time_sync", 60 * 86_400 * 10, json!({ "unix_time": base_new }));
            push(0x80, "green_ibi_quality_event", 60 * 86_400 * 10 + 36_000, json!({ "hr_bpm": [72], "quality": [1] }));
            push(0x42, "time_sync", 60 * 86_400 * 10 + 72_000, json!({ "unix_time": base_new + 7200 }));
        }
        let conn = Connection::open(&db).unwrap();
        conn.execute("UPDATE events SET captured_unix = ?1", [base_new + 7200]).unwrap();
        drop(conn);

        // Request with start_unix: None must include the 60-day-old sample and select 15m (not 1d).
        let out = query_range(
            &db,
            &BiometricsRequest {
                start_unix: None,
                end_unix: None,
                tz: TimeZoneSpec::utc(),
                metrics: vec!["hr".into()],
                resolution: Resolution::Auto,
                max_points: 1000,
            },
        )
        .unwrap();
        assert_eq!(out["resolution"], "15m");
        assert_eq!(out["series"]["hr"]["native_count"], 2);

        // Explicit 1-year start on a 60-day DB must clamp auto resolution to the actual 60d span (15m).
        let clamped = query_range(
            &db,
            &BiometricsRequest {
                start_unix: Some(base_new - 365 * 86_400),
                end_unix: Some(base_new + 7200),
                tz: TimeZoneSpec::utc(),
                metrics: vec!["hr".into()],
                resolution: Resolution::Auto,
                max_points: 1000,
            },
        )
        .unwrap();
        assert_eq!(clamped["resolution"], "15m");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn decimation_preserves_min_and_max_extremes() {
        let mut samples = Vec::new();
        for i in 0..500 {
            let v = if i == 123 {
                38.0
            } else if i == 377 {
                192.0
            } else {
                65.0
            };
            samples.push(Sample {
                t: 1_700_000_000.0 + i as f64,
                v,
                source: "test",
                quality: None,
                extra: None,
            });
        }
        let (dec, flag) = decimate_raw_preserving_extremes(&samples, 120);
        assert!(flag);
        assert!(dec.iter().any(|s| (s.v - 38.0).abs() < 0.01));
        assert!(dec.iter().any(|s| (s.v - 192.0).abs() < 0.01));
    }

    #[test]
    fn query_range_returns_raw_and_bucketed_series_with_dst_labels() {
        let dir = std::env::temp_dir().join(format!("oura-bio-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let db = dir.join("oura.db");
        let _ = std::fs::remove_file(&db);

        let base_jan = 1_768_453_200i64; // 2026-01-15 00:00:00 EST (-05:00)
        {
            let store = Store::open(db.to_str().unwrap()).unwrap();
            let push = |tag: u8, name: &'static str, ds: i64, decoded: Value| {
                store
                    .insert_event(
                        "S1",
                        &RingEvent {
                            tag,
                            name,
                            timestamp: ds as u32,
                            body: vec![0; 4],
                            decoded: Some(decoded),
                        },
                    )
                    .unwrap();
            };
            push(0x42, "time_sync", 0, json!({ "unix_time": base_jan }));
            push(0x80, "green_ibi_quality_event", 36_000, json!({ "hr_bpm": [58, 62, 74], "quality": [1, 1, 1] }));
            push(0x46, "temp_event", 36_000, json!({ "temps_c": [34.1, 34.3] }));
            push(0x61, "debug_data", 36_000, json!({ "battery_pct": 88, "voltage_mv": 4010 }));
        }
        // Make sure captured_unix allows projection around base_jan
        let conn = Connection::open(&db).unwrap();
        conn.execute("UPDATE events SET captured_unix = ?1", [base_jan + 7200]).unwrap();
        drop(conn);

        let tz = TimeZoneSpec::parse_str("America/New_York").unwrap();
        let raw_out = query_range(
            &db,
            &BiometricsRequest {
                start_unix: Some(base_jan),
                end_unix: Some(base_jan + 10_000),
                tz: tz.clone(),
                metrics: vec!["hr".into(), "temp".into(), "battery".into()],
                resolution: Resolution::Raw,
                max_points: 500,
            },
        )
        .unwrap();
        assert_eq!(raw_out["tz_name"], "America/New_York");
        assert_eq!(raw_out["resolution"], "raw");
        assert_eq!(raw_out["series"]["hr"]["points"].as_array().unwrap().len(), 3);
        let first_local = raw_out["series"]["hr"]["points"][0]["local"].as_str().unwrap();
        assert!(first_local.starts_with("2026-01-15 00:59"), "got {first_local}");
        assert_eq!(raw_out["series"]["battery"]["points"][0]["v"], 88.0);

        let bucket_out = query_range(
            &db,
            &BiometricsRequest {
                start_unix: Some(base_jan),
                end_unix: Some(base_jan + 10_000),
                tz,
                metrics: vec!["hr".into()],
                resolution: Resolution::Hour1,
                max_points: 500,
            },
        )
        .unwrap();
        assert_eq!(bucket_out["series"]["hr"]["mode"], "bucketed");
        assert_eq!(bucket_out["series"]["hr"]["points"][0]["min"], 58.0);
        assert_eq!(bucket_out["series"]["hr"]["points"][0]["max"], 62.0);
        assert_eq!(bucket_out["series"]["hr"]["points"][1]["median"], 74.0);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
