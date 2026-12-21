//! IANA timezone resolution backed by `jiff` with bundled tzdata.
//!
//! Replaces fixed scalar UTC offsets (`OffsetHours`) so DST transitions never
//! shift historical or future sleep nights, intraday bins, or calendar day keys
//! by an hour.

use anyhow::{anyhow, Result};
use jiff::tz::TimeZone;
use jiff::Timestamp;

/// Timezone specification resolving exact UTC offsets per instant.
#[derive(Clone, Debug)]
pub enum TimeZoneSpec {
    /// Named IANA timezone (e.g. `"America/New_York"`), DST-aware per timestamp.
    Iana(String, TimeZone),
    /// Fixed UTC offset in whole seconds (legacy `--tz-offset` compatibility).
    FixedOffsetSecs(i32),
}

impl TimeZoneSpec {
    /// Parse an optional IANA timezone name or fallback fixed-hour offset.
    ///
    /// Precedence:
    /// 1. Explicit `iana_or_offset` (accepts `"America/New_York"`, `"UTC"`, or numeric hours like `"-5"` / `"+5.5"`).
    /// 2. Explicit `fallback_offset_hours`.
    /// 3. `OURA_TZ` environment variable.
    /// 4. `TZ` environment variable.
    /// 5. OS system timezone via `jiff::tz::TimeZone::system()`.
    /// 6. UTC.
    pub fn parse(iana_or_offset: Option<&str>, fallback_offset_hours: Option<f64>) -> Result<Self> {
        if let Some(raw) = iana_or_offset.map(str::trim).filter(|s| !s.is_empty()) {
            return Self::parse_str(raw);
        }
        if let Some(hours) = fallback_offset_hours {
            return Self::from_offset_hours(hours);
        }
        for env_key in ["OURA_TZ", "TZ"] {
            if let Ok(val) = std::env::var(env_key) {
                let trimmed = val.trim();
                if !trimmed.is_empty() {
                    if let Ok(spec) = Self::parse_str(trimmed) {
                        return Ok(spec);
                    }
                }
            }
        }
        let sys = TimeZone::try_system().unwrap_or_else(|_| TimeZone::UTC);
        if let Some(name) = sys.iana_name() {
            return Ok(Self::Iana(name.to_string(), sys));
        }
        let now_off = sys.to_offset(Timestamp::now()).seconds();
        Ok(Self::FixedOffsetSecs(now_off))
    }

    /// Parse a single string that is either an IANA timezone name or numeric UTC offset hours.
    pub fn parse_str(raw: &str) -> Result<Self> {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            return Err(anyhow!("timezone string is empty"));
        }
        if let Ok(hours) = trimmed.parse::<f64>() {
            return Self::from_offset_hours(hours);
        }
        let tz = TimeZone::get(trimmed)
            .map_err(|e| anyhow!("invalid IANA timezone '{trimmed}': {e}"))?;
        let name = tz.iana_name().unwrap_or(trimmed).to_string();
        Ok(Self::Iana(name, tz))
    }

    /// Build a fixed-offset spec from UTC offset hours (`-24.0..=24.0`).
    pub fn from_offset_hours(hours: f64) -> Result<Self> {
        anyhow::ensure!(
            hours.is_finite() && (-24.0..=24.0).contains(&hours),
            "invalid UTC offset hours: {hours}"
        );
        let secs = (hours * 3600.0).round() as i32;
        Ok(Self::FixedOffsetSecs(secs))
    }

    /// Build UTC fixed spec.
    pub fn utc() -> Self {
        Self::Iana("UTC".to_string(), TimeZone::UTC)
    }

    /// Exact UTC offset in seconds at the given Unix timestamp (seconds since epoch).
    pub fn offset_seconds_at(&self, unix_s: i64) -> i64 {
        match self {
            Self::Iana(_, tz) => Timestamp::from_second(unix_s)
                .map(|ts| tz.to_offset(ts).seconds() as i64)
                .unwrap_or(0),
            Self::FixedOffsetSecs(secs) => *secs as i64,
        }
    }

    /// Offset in hours at the given Unix timestamp.
    pub fn offset_hours_at(&self, unix_s: i64) -> f64 {
        self.offset_seconds_at(unix_s) as f64 / 3600.0
    }

    /// Current offset in hours (`now`).
    pub fn current_offset_hours(&self) -> f64 {
        self.offset_seconds_at(Timestamp::now().as_second()) as f64 / 3600.0
    }

    /// Human-readable canonical name (e.g. `"America/New_York"` or `"-05:00"`).
    pub fn name(&self) -> String {
        match self {
            Self::Iana(n, _) => n.clone(),
            Self::FixedOffsetSecs(secs) => {
                if *secs == 0 {
                    "UTC".to_string()
                } else {
                    let sign = if *secs < 0 { '-' } else { '+' };
                    let abs = (*secs as i64).abs();
                    format!("{sign}{:02}:{:02}", abs / 3600, (abs % 3600) / 60)
                }
            }
        }
    }

    /// Convert a local civil date (`YYYY-MM-DD`) start-of-day (`00:00:00`) to UTC unix seconds.
    pub fn local_date_start_unix(&self, ymd: &str) -> Option<i64> {
        let mut parts = ymd.trim().split('-');
        let y: i16 = parts.next()?.parse().ok()?;
        let m: i8 = parts.next()?.parse().ok()?;
        let d: i8 = parts.next()?.parse().ok()?;
        if parts.next().is_some() {
            return None;
        }
        let dt = jiff::civil::Date::new(y, m, d).ok()?.at(0, 0, 0, 0);
        match self {
            Self::Iana(_, tz) => tz.to_ambiguous_zoned(dt).compatible().ok().map(|z| z.timestamp().as_second()),
            Self::FixedOffsetSecs(secs) => {
                let utc_days = crate::days_from_civil(y as i64, m as u32, d as u32);
                Some(utc_days * 86_400 - *secs as i64)
            }
        }
    }
}

impl Default for TimeZoneSpec {
    fn default() -> Self {
        Self::utc()
    }
}

impl From<crate::OffsetHours> for TimeZoneSpec {
    fn from(v: crate::OffsetHours) -> Self {
        if !v.0.is_finite() || !(-24.0..=24.0).contains(&v.0) {
            Self::FixedOffsetSecs(0)
        } else {
            Self::FixedOffsetSecs((v.0 * 3600.0).round() as i32)
        }
    }
}

impl From<f64> for TimeZoneSpec {
    fn from(v: f64) -> Self {
        Self::from(crate::OffsetHours(v))
    }
}

impl From<i64> for TimeZoneSpec {
    fn from(v: i64) -> Self {
        Self::from(crate::OffsetHours(v as f64))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn america_new_york_handles_est_and_edt_transitions() {
        let tz = TimeZoneSpec::parse_str("America/New_York").unwrap();
        // 2026-01-15T12:00:00Z -> EST (-05:00)
        assert_eq!(tz.offset_seconds_at(1_768_478_400), -5 * 3600);
        // 2026-07-15T12:00:00Z -> EDT (-04:00)
        assert_eq!(tz.offset_seconds_at(1_784_116_800), -4 * 3600);
        // Just before spring-forward (2026-03-08 06:59:59Z = 01:59:59 EST)
        assert_eq!(tz.offset_seconds_at(1_772_953_199), -5 * 3600);
        // Just after spring-forward (2026-03-08 07:00:00Z = 03:00:00 EDT)
        assert_eq!(tz.offset_seconds_at(1_772_953_200), -4 * 3600);
        // Just before fall-back (2026-11-01 05:59:59Z = 01:59:59 EDT)
        assert_eq!(tz.offset_seconds_at(1_793_512_799), -4 * 3600);
        // Just after fall-back (2026-11-01 06:00:00Z = 01:00:00 EST)
        assert_eq!(tz.offset_seconds_at(1_793_512_800), -5 * 3600);
        assert_eq!(tz.name(), "America/New_York");
    }

    #[test]
    fn fixed_offset_and_half_hour_zones_parse_cleanly() {
        let neg = TimeZoneSpec::parse_str("-5").unwrap();
        assert_eq!(neg.offset_seconds_at(0), -5 * 3600);
        assert_eq!(neg.name(), "-05:00");

        let ist = TimeZoneSpec::parse_str("5.5").unwrap();
        assert_eq!(ist.offset_seconds_at(0), 19_800);
        assert_eq!(ist.name(), "+05:30");

        let kolkata = TimeZoneSpec::parse_str("Asia/Kolkata").unwrap();
        assert_eq!(kolkata.offset_seconds_at(0), 19_800);
    }

    #[test]
    fn local_date_start_unix_respects_dst() {
        let tz = TimeZoneSpec::parse_str("America/New_York").unwrap();
        let jan = tz.local_date_start_unix("2026-01-15").unwrap();
        let jul = tz.local_date_start_unix("2026-07-15").unwrap();
        // 2026-01-15T05:00:00Z and 2026-07-15T04:00:00Z
        assert_eq!(jan, 1_768_453_200);
        assert_eq!(jul, 1_784_088_000);
    }
}
