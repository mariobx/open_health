//! Read-only `openhealth-mcp` Model Context Protocol (MCP) server.
//!
//! Supports both transports required by local agents and homelab deployments:
//! - `oura --db <path> mcp` -> newline-delimited JSON-RPC 2.0 over **stdio**
//!   (all diagnostic logs strictly go to stderr).
//! - `oura --db <path> mcp --http <host:port>` -> **Streamable HTTP** MCP server
//!   on `POST /mcp` (with `202 Accepted` for notifications/responses and
//!   constant-time `OPENHEALTH_MCP_TOKEN` Bearer authentication) plus `GET /healthz`.
//!
//! Security & data-integrity invariants:
//! - Strictly read-only: opens SQLite exclusively with `SQLITE_OPEN_READ_ONLY` via
//!   `oura_summary::build_summary_read_only` and `oura_summary::hourly_hr`.
//! - Exposes zero write, delete, sync, or BLE mutation tools.
//! - Never reads, prints, or exposes ring auth keys or raw bearer tokens.

use std::collections::{BTreeMap, HashMap};
use std::io::{BufRead, Write};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime};

use anyhow::{anyhow, Context, Result};
use rusqlite::OpenFlags;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

use oura_dna::{Catalog, ScoreSpec, VcfSource};
use oura_summary::{
    bedtime_overrides_path, biometrics, build_summary_read_only_with_tz, feature_modes_path,
    hourly_hr, profile_path, stage_nights_from_signals, ModelInputs, ModelOutputs, ModelRunner,
    TimeZoneSpec,
};
use subtle::ConstantTimeEq;

use crate::dashboard::{
    extract_papers_from_index, paper_entry_filename, resolve_papers_dir_override,
    validate_paper_filename,
};

const EMBEDDED_DNA_CATALOG: &str = include_str!("../../../dna/catalog.json");
const DEFAULT_WIDGETS_CATALOG: &str = "/var/lib/openhealth/widgets_catalog.json";
const DEFAULT_DNA_DIR: &str = "/var/lib/openhealth/dna";
const MAX_HTTP_MCP_BODY: usize = 4 * 1024 * 1024;
const HTTP_READ_TIMEOUT: Duration = Duration::from_secs(30);

/// Configuration for the read-only `openhealth-mcp` server.
#[derive(Clone, Debug)]
pub struct McpConfig {
    pub db: PathBuf,
    pub tz: TimeZoneSpec,
    pub widgets_catalog: PathBuf,
    pub papers_dir: PathBuf,
    pub dna_files_dir: Option<PathBuf>,
    pub dna_catalog_path: Option<PathBuf>,
    pub bearer_token: Option<String>,
    pub insecure_no_auth: bool,
}

impl McpConfig {
    pub fn resolve_with_tz(
        db: PathBuf,
        tz: TimeZoneSpec,
        widgets_catalog: Option<PathBuf>,
        papers_dir: Option<PathBuf>,
        dna_files: Option<PathBuf>,
        dna_catalog: Option<PathBuf>,
        insecure_no_auth: bool,
    ) -> Self {
        let resolved_widgets = resolve_widgets_catalog_path(widgets_catalog.as_deref());
        let resolved_papers = resolve_papers_dir_override(papers_dir.as_deref());
        let resolved_dna_dir = resolve_dna_files_dir(dna_files.as_deref());
        let resolved_dna_cat =
            resolve_dna_catalog_path(dna_catalog.as_deref(), resolved_dna_dir.as_deref());
        let bearer_token = std::env::var("OPENHEALTH_MCP_TOKEN")
            .ok()
            .filter(|s| !s.trim().is_empty())
            .map(|s| s.trim().to_string());
        Self {
            db,
            tz,
            widgets_catalog: resolved_widgets,
            papers_dir: resolved_papers,
            dna_files_dir: resolved_dna_dir,
            dna_catalog_path: resolved_dna_cat,
            bearer_token,
            insecure_no_auth,
        }
    }
}

fn expand_tilde(p: &Path) -> PathBuf {
    if let Ok(rest) = p.strip_prefix("~") {
        if let Some(home) = std::env::var_os("HOME") {
            return PathBuf::from(home).join(rest);
        }
    }
    p.to_path_buf()
}

fn repo_root() -> Option<PathBuf> {
    crate::pyrunner::repo_root(Path::new("tools/run_activity_model.py"))
}

fn resolve_widgets_catalog_path(override_path: Option<&Path>) -> PathBuf {
    if let Some(p) = override_path {
        if !p.as_os_str().is_empty() {
            return expand_tilde(p);
        }
    }
    if let Some(env_val) = std::env::var_os("OURA_WIDGETS_CATALOG") {
        let s = env_val.to_string_lossy();
        if !s.trim().is_empty() {
            return expand_tilde(Path::new(s.trim()));
        }
    }
    let sys = PathBuf::from(DEFAULT_WIDGETS_CATALOG);
    if sys.exists() {
        return sys;
    }
    for rel in ["widgets_catalog.json", "docs/widgets_catalog.json"] {
        let p = PathBuf::from(rel);
        if p.exists() {
            return p;
        }
        if let Some(root) = repo_root() {
            let rp = root.join(rel);
            if rp.exists() {
                return rp;
            }
        }
    }
    sys
}

fn resolve_dna_files_dir(override_dir: Option<&Path>) -> Option<PathBuf> {
    if let Some(d) = override_dir {
        if !d.as_os_str().is_empty() {
            return Some(expand_tilde(d));
        }
    }
    if let Some(env_val) = std::env::var_os("OURA_DNA_FILES") {
        let s = env_val.to_string_lossy();
        if !s.trim().is_empty() {
            return Some(expand_tilde(Path::new(s.trim())));
        }
    }
    let sys = PathBuf::from(DEFAULT_DNA_DIR);
    if sys.exists() {
        return Some(sys);
    }
    repo_root()
        .map(|r| r.join("dna/files"))
        .filter(|p| p.exists())
}

fn resolve_dna_catalog_path(
    override_path: Option<&Path>,
    dna_files_dir: Option<&Path>,
) -> Option<PathBuf> {
    if let Some(p) = override_path {
        if !p.as_os_str().is_empty() {
            let ep = expand_tilde(p);
            if ep.is_file() {
                return Some(ep);
            }
        }
    }
    if let Some(env_val) = std::env::var_os("OURA_DNA_CATALOG") {
        let s = env_val.to_string_lossy();
        if !s.trim().is_empty() {
            let ep = expand_tilde(Path::new(s.trim()));
            if ep.is_file() {
                return Some(ep);
            }
        }
    }
    if let Some(dir) = dna_files_dir {
        let direct = dir.join("catalog.json");
        if direct.is_file() {
            return Some(direct);
        }
        if let Some(parent) = dir.parent() {
            let sibling = parent.join("catalog.json");
            if sibling.is_file() {
                return Some(sibling);
            }
        }
    }
    let sys = PathBuf::from(DEFAULT_DNA_DIR).join("catalog.json");
    if sys.is_file() {
        return Some(sys);
    }
    repo_root()
        .map(|r| r.join("dna/catalog.json"))
        .filter(|p| p.is_file())
}

fn mtime(p: &Path) -> Option<SystemTime> {
    std::fs::metadata(p).and_then(|m| m.modified()).ok()
}

/// Pure-Rust read-only model runner for MCP: uses nocturnal HR/HRV/motion signal
/// staging (opening SQLite strictly read-only) when ring-staged hypnograms are absent.
struct ReadOnlySignalRunner;
impl ModelRunner for ReadOnlySignalRunner {
    fn run(&self, input: ModelInputs) -> ModelOutputs {
        let sleep_batch = if input.sleep_ranges.is_empty() {
            None
        } else {
            stage_nights_from_signals(input.db, input.sleep_ranges)
        };
        ModelOutputs {
            sleep_batch,
            ..Default::default()
        }
    }
}

type SummaryToken = (
    Option<SystemTime>,
    Option<SystemTime>,
    Option<SystemTime>,
    Option<SystemTime>,
);

struct CachedSummary {
    token: SummaryToken,
    value: Arc<Value>,
}

struct CachedDna {
    vcf_path: PathBuf,
    vcf_mtime: Option<SystemTime>,
    cat_mtime: Option<SystemTime>,
    report_json: Arc<Value>,
}

const MAX_PAPER_TEXT_CACHE_ENTRIES: usize = 8;
const MAX_PAPER_TEXT_CACHE_BYTES: usize = 8 * 1024 * 1024;
const MAX_PAPER_PDF_BYTES_MCP: u64 = 32 * 1024 * 1024;
const MAX_JSONRPC_BATCH: usize = 16;

struct CachedPaperText {
    pdf_mtime: Option<SystemTime>,
    last_used: u64,
    extractor: &'static str,
    text: String,
}

struct PaperTextCache {
    tick: u64,
    total_bytes: usize,
    entries: HashMap<String, CachedPaperText>,
}

/// Shared, thread-safe read-only state for the MCP server (zero disk writes).
pub struct McpServer {
    cfg: McpConfig,
    summary_build_lock: Mutex<()>,
    dna_build_lock: Mutex<()>,
    summary_cache: Mutex<Option<CachedSummary>>,
    dna_cache: Mutex<Option<CachedDna>>,
    paper_text_cache: Mutex<PaperTextCache>,
}

impl McpServer {
    pub fn new(cfg: McpConfig) -> Self {
        Self {
            cfg,
            summary_build_lock: Mutex::new(()),
            dna_build_lock: Mutex::new(()),
            summary_cache: Mutex::new(None),
            dna_cache: Mutex::new(None),
            paper_text_cache: Mutex::new(PaperTextCache {
                tick: 0,
                total_bytes: 0,
                entries: HashMap::new(),
            }),
        }
    }

    fn summary_token(&self) -> SummaryToken {
        (
            mtime(&self.cfg.db),
            mtime(&profile_path(&self.cfg.db)),
            mtime(&feature_modes_path(&self.cfg.db)),
            mtime(&bedtime_overrides_path(&self.cfg.db)),
        )
    }

    /// Load or reuse the read-only summary JSON, explicitly verifying SQLite opens
    /// with `SQLITE_OPEN_READ_ONLY`.
    fn summary(&self) -> Result<Arc<Value>> {
        if !self.cfg.db.exists() {
            return Err(anyhow!(
                "SQLite database not found at {}",
                self.cfg.db.display()
            ));
        }
        // Explicitly verify read-only open with defensive pragmas before computation.
        let ro_check =
            rusqlite::Connection::open_with_flags(&self.cfg.db, OpenFlags::SQLITE_OPEN_READ_ONLY)
                .with_context(|| format!("opening {} read-only", self.cfg.db.display()))?;
        ro_check
            .execute_batch("PRAGMA query_only = ON; PRAGMA trusted_schema = OFF;")
            .context("setting read-only pragmas")?;
        drop(ro_check);

        let token = self.summary_token();
        if let Ok(guard) = self.summary_cache.lock() {
            if let Some(cached) = guard.as_ref() {
                if cached.token == token {
                    return Ok(cached.value.clone());
                }
            }
        }

        // Single-flight lock avoids duplicate cold rebuilds under concurrent requests.
        let _build_guard = self.summary_build_lock.lock().unwrap_or_else(|e| e.into_inner());
        let token = self.summary_token();
        if let Ok(guard) = self.summary_cache.lock() {
            if let Some(cached) = guard.as_ref() {
                if cached.token == token {
                    return Ok(cached.value.clone());
                }
            }
        }

        let built = Arc::new(build_summary_read_only_with_tz(
            &self.cfg.db,
            &self.cfg.tz,
            &ReadOnlySignalRunner,
        )?);
        if self.summary_token() == token {
            if let Ok(mut guard) = self.summary_cache.lock() {
                *guard = Some(CachedSummary {
                    token,
                    value: built.clone(),
                });
            }
        }
        Ok(built)
    }

    fn load_widgets_catalog(&self) -> (Vec<Value>, bool) {
        if let Ok(bytes) = std::fs::read(&self.cfg.widgets_catalog) {
            if let Ok(val) = serde_json::from_slice::<Value>(&bytes) {
                if let Some(arr) = val.get("widgets").and_then(Value::as_array) {
                    return (arr.clone(), true);
                }
                if let Some(arr) = val.as_array() {
                    return (arr.clone(), true);
                }
            }
        }
        (Vec::new(), false)
    }

    fn load_papers_index(&self) -> (Vec<Value>, bool) {
        let index_path = self.cfg.papers_dir.join("index.json");
        let Ok(bytes) = std::fs::read(&index_path) else {
            return (Vec::new(), false);
        };
        let Ok(val) = serde_json::from_slice::<Value>(&bytes) else {
            return (Vec::new(), false);
        };
        (extract_papers_from_index(&val), true)
    }

    fn load_dna_catalog(&self) -> Result<(Catalog, Option<SystemTime>)> {
        if let Some(cat_path) = &self.cfg.dna_catalog_path {
            if cat_path.is_file() {
                let mt = mtime(cat_path);
                return Ok((Catalog::load(cat_path)?, mt));
            }
        }
        Ok((Catalog::from_json_bytes(EMBEDDED_DNA_CATALOG.as_bytes())?, None))
    }

    fn find_primary_vcf(&self) -> Option<PathBuf> {
        let dir = self.cfg.dna_files_dir.as_ref()?;
        if dir.is_file() && dir.to_string_lossy().ends_with(".vcf.gz") {
            return Some(dir.clone());
        }
        let rd = std::fs::read_dir(dir).ok()?;
        let mut candidates: Vec<(bool, String, PathBuf)> = Vec::new();
        for e in rd.flatten() {
            let name = e.file_name().to_string_lossy().to_string();
            if !name.ends_with(".vcf.gz") {
                continue;
            }
            let lower = name.to_ascii_lowercase();
            let scoreable = !lower.contains(".cnv.") && !lower.contains(".sv.");
            let preferred =
                scoreable && (lower.contains("snp") || lower.contains("indel") || lower.contains("genome"));
            candidates.push((preferred || scoreable, name, e.path()));
        }
        candidates.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
        candidates.into_iter().next().map(|(_, _, p)| p)
    }

    fn load_dna_report(&self) -> Result<(Arc<Value>, PathBuf, Catalog)> {
        let vcf_path = self.find_primary_vcf().ok_or_else(|| {
            anyhow!(
                "no genome *.vcf.gz found (configure OURA_DNA_FILES, currently {:?})",
                self.cfg.dna_files_dir
            )
        })?;
        let (catalog, cat_mtime) = self.load_dna_catalog()?;
        let vcf_mtime = mtime(&vcf_path);

        if let Ok(guard) = self.dna_cache.lock() {
            if let Some(cached) = guard.as_ref() {
                if cached.vcf_path == vcf_path
                    && cached.vcf_mtime == vcf_mtime
                    && cached.cat_mtime == cat_mtime
                {
                    return Ok((cached.report_json.clone(), vcf_path, catalog));
                }
            }
        }

        let _build_guard = self.dna_build_lock.lock().unwrap_or_else(|e| e.into_inner());
        if let Ok(guard) = self.dna_cache.lock() {
            if let Some(cached) = guard.as_ref() {
                if cached.vcf_path == vcf_path
                    && cached.vcf_mtime == vcf_mtime
                    && cached.cat_mtime == cat_mtime
                {
                    return Ok((cached.report_json.clone(), vcf_path, catalog));
                }
            }
        }

        let mut specs: Vec<ScoreSpec> = catalog.builtin_scores();
        // Load any local PGS Catalog files sitting alongside the DNA directory.
        let mut pgs_dirs = Vec::new();
        if let Some(d) = &self.cfg.dna_files_dir {
            pgs_dirs.push(d.join("scores"));
            if let Some(p) = d.parent() {
                pgs_dirs.push(p.join("scores"));
            }
        }
        if let Some(root) = repo_root() {
            pgs_dirs.push(root.join("dna/scores"));
        }
        let mut seen_pgs = std::collections::HashSet::new();
        for sdir in pgs_dirs {
            if let Ok(rd) = std::fs::read_dir(sdir) {
                for e in rd.flatten() {
                    let fname = e.file_name().to_string_lossy().to_string();
                    if (fname.ends_with(".txt") || fname.ends_with(".txt.gz"))
                        && seen_pgs.insert(fname)
                    {
                        if let Ok(spec) = oura_dna::pgs::load(&e.path()) {
                            specs.push(spec);
                        }
                    }
                }
            }
        }

        let rep = oura_dna::build_report(&VcfSource::open(&vcf_path), &catalog, &specs)?;
        let val = Arc::new(serde_json::to_value(&rep)?);
        if let Ok(mut guard) = self.dna_cache.lock() {
            *guard = Some(CachedDna {
                vcf_path: vcf_path.clone(),
                vcf_mtime,
                cat_mtime,
                report_json: val.clone(),
            });
        }
        Ok((val, vcf_path, catalog))
    }
}

/// Constant-time SHA-256 digest comparison for HTTP Bearer token verification.
pub fn constant_time_eq(expected: &[u8], provided: &[u8]) -> bool {
    let eh = Sha256::digest(expected);
    let ph = Sha256::digest(provided);
    eh.as_slice().ct_eq(ph.as_slice()).into()
}

// ── JSON-RPC 2.0 + MCP Protocol Layer ─────────────────────────────────────────

fn negotiate_protocol_version(requested: Option<&str>) -> &'static str {
    match requested {
        Some("2024-11-05") => "2024-11-05",
        Some("2025-03-26") => "2025-03-26",
        _ => "2025-03-26",
    }
}

fn rpc_ok(id: Value, result: Value) -> Value {
    json!({
        "jsonrpc": "2.0",
        "id": id,
        "result": result,
    })
}

fn rpc_err(id: Value, code: i64, message: impl Into<String>) -> Value {
    json!({
        "jsonrpc": "2.0",
        "id": id,
        "error": {
            "code": code,
            "message": message.into(),
        },
    })
}

fn tool_ok(payload: Value) -> Value {
    let text = serde_json::to_string_pretty(&payload).unwrap_or_else(|_| payload.to_string());
    json!({
        "content": [
            {
                "type": "text",
                "text": text,
            }
        ],
        "structuredContent": payload,
        "isError": false,
    })
}

fn tool_err(message: impl Into<String>) -> Value {
    let msg = message.into();
    json!({
        "content": [
            {
                "type": "text",
                "text": msg,
            }
        ],
        "isError": true,
    })
}

pub fn tools_list_schema() -> Value {
    let ro_annotations = json!({
        "readOnlyHint": true,
        "destructiveHint": false,
        "idempotentHint": true,
        "openWorldHint": false,
    });
    json!({
        "tools": [
            {
                "name": "list_widgets",
                "description": "List OpenHealth dashboard and domain widgets from widgets_catalog.json, optionally filtered by domain, trust_level, or search query.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "domain": {
                            "type": "string",
                            "description": "Optional domain or widget group filter (e.g. 'sleep', 'heart', 'recovery', 'activity', 'body', 'rhythm', 'links', 'ring', 'dna', 'trends', 'overview')."
                        },
                        "trust_level": {
                            "type": "string",
                            "description": "Optional trust/accuracy tier filter (e.g. 'observed_sensor', 'derived_formula', 'estimate', 'uncalibrated', 'verified')."
                        },
                        "query": {
                            "type": "string",
                            "description": "Optional case-insensitive multi-token search query across widget ID, title, subtitle, guide, and citations."
                        }
                    },
                    "additionalProperties": false
                }
            },
            {
                "name": "get_widget_snapshot",
                "description": "Inspect one OpenHealth widget in full: plain-English 3-part guide (plainSubtitle, whatItMeans, whatMovesIt), trustLevel, trustNote, formulaSummary, linked citations and OpenCloud research PDFs, plus the live biometric series and window stats (latest, average, min, max, recorded_days) from oura.db / DNA.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "widget_id": {
                            "type": "string",
                            "description": "Stable widget identifier (e.g. 'sleep:sleep_debt', 'heart:resting_hr', 'body:body_spo2_summary', 'dna:cardio')."
                        },
                        "days": {
                            "type": "integer",
                            "default": 30,
                            "minimum": 1,
                            "maximum": 3650,
                            "description": "Trailing window in days for live biometric series and stats (default: 30)."
                        }
                    },
                    "required": ["widget_id"],
                    "additionalProperties": false
                }
            },
            {
                "name": "get_sleep_nights",
                "description": "Return deduplicated sleep nights, published-norm sleep scores and components, clinical sleep metrics (SOL, WASO, REM latency, cycles, fragmentation), nocturnal RHR, HRV, skin temperature, breathing rate, SpO2 (with calibration provenance), and 14-day sleep_debt.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "days": {
                            "type": "integer",
                            "default": 30,
                            "minimum": 1,
                            "maximum": 3650,
                            "description": "Trailing calendar days of sleep nights to include (default: 30)."
                        },
                        "include_series": {
                            "type": "boolean",
                            "default": false,
                            "description": "Include per-epoch hypnogram arrays and intra-night HR/HRV/temp/SpO2/motion series (default: false)."
                        }
                    },
                    "additionalProperties": false
                }
            },
            {
                "name": "get_activity_daily",
                "description": "Return daily activity records with deduplicated MET active_kcal, Schofield bmr_kcal_day, kcal_source, explicit steps_verified status, paired real_step_packets count, and detected workout sessions.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "days": {
                            "type": "integer",
                            "default": 30,
                            "minimum": 1,
                            "maximum": 3650,
                            "description": "Trailing calendar days of daily activity records (default: 30)."
                        },
                        "include_profile": {
                            "type": "boolean",
                            "default": false,
                            "description": "Include the 96 x 15-minute MET-above-rest intraday movement profile per day (default: false)."
                        }
                    },
                    "additionalProperties": false
                }
            },
            {
                "name": "get_vitals_series",
                "description": "Return a chronological biometric series with window stats (latest, average, min, max, recorded_days) and calibration/provenance metadata.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "metric": {
                            "type": "string",
                            "enum": ["hrv", "rhr", "spo2", "temp", "resp_rate", "hourly_hr", "battery"],
                            "description": "Biometric or device series to query."
                        },
                        "days": {
                            "type": "integer",
                            "default": 30,
                            "minimum": 1,
                            "maximum": 3650,
                            "description": "Trailing window in days (default: 30)."
                        }
                    },
                    "required": ["metric"],
                    "additionalProperties": false
                }
            },
            {
                "name": "get_dna_panels",
                "description": "Return local DNA trait findings, category summaries, polygenic/illustrative scores, and optional direct rsID / chr:pos VCF variant lookup via oura_dna.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "category": {
                            "type": "string",
                            "description": "Optional trait/score category filter (e.g. 'sleep', 'athletic', 'nutrition', 'cardio', 'neuro', 'pharma', 'traits', 'immune', 'pgs')."
                        },
                        "rsid": {
                            "type": "string",
                            "description": "Optional rsID (e.g. 'rs429358') or locus ('chr19:44908684'); triggers direct VCF lookup if outside the trait catalog."
                        },
                        "query": {
                            "type": "string",
                            "description": "Optional search query matching trait names, notes, categories, or rsIDs."
                        },
                        "include_genotypes": {
                            "type": "boolean",
                            "default": true,
                            "description": "Include raw allele genotype strings in returned trait records (default: true)."
                        }
                    },
                    "additionalProperties": false
                }
            },
            {
                "name": "list_papers",
                "description": "List peer-reviewed research papers from papers-cache/index.json with OpenCloud path, local cache status, open-access status, SHA-256, and widgets citing each paper.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "citation_key": {
                            "type": "string",
                            "description": "Optional citation key filter (e.g. 'Ohayon 2017', 'Boulos 2019')."
                        },
                        "query": {
                            "type": "string",
                            "description": "Optional search query across citation key, paper title, filename, and citing widgets."
                        },
                        "only_downloaded": {
                            "type": "boolean",
                            "default": false,
                            "description": "Return only papers whose PDF is currently downloaded in the local papers cache."
                        }
                    },
                    "additionalProperties": false
                }
            },
            {
                "name": "read_paper_excerpt",
                "description": "Extract clean readable text excerpts from a cached research PDF by citation key or filename (cached in bounded in-memory LRU, zero disk writes), optionally starting at page_start and filtering paragraphs around query.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "filename_or_key": {
                            "type": "string",
                            "description": "Citation key (e.g. 'Ohayon 2017') or validated PDF basename (e.g. 'Ohayon_2017.pdf')."
                        },
                        "query": {
                            "type": "string",
                            "description": "Optional keyword/phrase filter returning the highest-relevance paragraphs with page numbers."
                        },
                        "page_start": {
                            "type": "integer",
                            "default": 1,
                            "minimum": 1,
                            "description": "1-indexed page number to begin reading from (default: 1)."
                        },
                        "max_chars": {
                            "type": "integer",
                            "default": 8000,
                            "minimum": 200,
                            "maximum": 64000,
                            "description": "Maximum total characters of excerpt text to return (default: 8000)."
                        }
                    },
                    "required": ["filename_or_key"],
                    "additionalProperties": false
                }
            },
            {
                "name": "get_intraday_biometrics",
                "description": "Query multi-resolution lossless biometric series straight from raw SQLite events for any date range or trailing window (hr, hrv, ibi, temp, spo2, motion, met, stages, ehr, cva_ppg, battery) at auto/raw/1m/5m/15m/1h/1d resolution with min/p25/median/p75/max spread.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {
                        "start_date": { "type": "string", "description": "Optional local start date YYYY-MM-DD." },
                        "end_date": { "type": "string", "description": "Optional local end date YYYY-MM-DD (inclusive)." },
                        "start_unix": { "type": "integer", "description": "Optional UTC start unix seconds." },
                        "end_unix": { "type": "integer", "description": "Optional UTC end unix seconds." },
                        "metrics": {
                            "type": "array",
                            "items": { "type": "string" },
                            "description": "Metrics to return: hr, hrv, ibi, temp, spo2, motion, met, stages, ehr, cva_ppg, battery."
                        },
                        "resolution": {
                            "type": "string",
                            "enum": ["auto", "raw", "1m", "5m", "15m", "1h", "1d"],
                            "default": "auto"
                        },
                        "max_points": {
                            "type": "integer",
                            "default": 500,
                            "minimum": 100,
                            "maximum": 2000
                        }
                    },
                    "additionalProperties": false
                }
            },
            {
                "name": "get_device_and_accuracy_status",
                "description": "Return Oura ring serial, firmware, battery %, sync freshness, days of data, stream packet counts, clock diagnostics, and active calibration/accuracy warnings.",
                "annotations": ro_annotations,
                "inputSchema": {
                    "type": "object",
                    "properties": {},
                    "additionalProperties": false
                }
            }
        ]
    })
}

/// Process a parsed JSON-RPC 2.0 payload (single object or batch array).
/// Returns `None` when the payload consists solely of notifications/responses
/// (no reply line on stdio; `202 Accepted` on Streamable HTTP).
pub fn handle_jsonrpc_value(server: &McpServer, payload: &Value) -> Option<Value> {
    if let Some(batch) = payload.as_array() {
        if batch.is_empty() {
            return Some(rpc_err(Value::Null, -32600, "Invalid Request: empty batch"));
        }
        if batch.len() > MAX_JSONRPC_BATCH {
            return Some(rpc_err(
                Value::Null,
                -32600,
                format!("Invalid Request: batch size exceeds maximum of {MAX_JSONRPC_BATCH}"),
            ));
        }
        let mut responses = Vec::new();
        for item in batch {
            if let Some(resp) = handle_single_rpc(server, item) {
                responses.push(resp);
            }
        }
        if responses.is_empty() {
            None
        } else {
            Some(Value::Array(responses))
        }
    } else if payload.is_object() {
        handle_single_rpc(server, payload)
    } else {
        Some(rpc_err(
            Value::Null,
            -32600,
            "Invalid Request: expected JSON-RPC object or batch array",
        ))
    }
}

fn handle_single_rpc(server: &McpServer, msg: &Value) -> Option<Value> {
    let Some(obj) = msg.as_object() else {
        return Some(rpc_err(Value::Null, -32600, "Invalid Request"));
    };
    let has_id = obj.contains_key("id");
    let id = obj.get("id").cloned().unwrap_or(Value::Null);
    let Some(method) = obj.get("method").and_then(Value::as_str) else {
        // A JSON-RPC response from the client (has result/error, no method) takes no reply.
        if !has_id || obj.contains_key("result") || obj.contains_key("error") {
            return None;
        }
        return Some(rpc_err(id, -32600, "Invalid Request: missing method"));
    };

    // Notifications (no "id" member, e.g. notifications/initialized) must NEVER receive a response.
    if !has_id {
        return None;
    }

    let params = obj.get("params").cloned().unwrap_or_else(|| json!({}));
    match method {
        "initialize" => {
            let req_ver = params.get("protocolVersion").and_then(Value::as_str);
            let ver = negotiate_protocol_version(req_ver);
            Some(rpc_ok(
                id,
                json!({
                    "protocolVersion": ver,
                    "capabilities": {
                        "tools": {
                            "listChanged": false
                        }
                    },
                    "serverInfo": {
                        "name": "openhealth-mcp",
                        "version": env!("CARGO_PKG_VERSION")
                    },
                    "instructions": "Read-only OpenHealth biometric, widget guide, research paper, and local DNA analysis server. Always surface calibration and provenance notes (such as uncalibrated_quadratic SpO2, unavailable_requires_step_decoder steps, and jackson_anthropometric_estimate VO2max) when explaining values."
                }),
            ))
        }
        "ping" => Some(rpc_ok(id, json!({}))),
        "resources/list" => Some(rpc_ok(id, json!({ "resources": [] }))),
        "resources/templates/list" => Some(rpc_ok(id, json!({ "resourceTemplates": [] }))),
        "prompts/list" => Some(rpc_ok(id, json!({ "prompts": [] }))),
        "tools/list" => Some(rpc_ok(id, tools_list_schema())),
        "tools/call" => {
            let Some(name) = params.get("name").and_then(Value::as_str) else {
                return Some(rpc_err(id, -32602, "Invalid params: missing tool name"));
            };
            let args = params.get("arguments").cloned().unwrap_or_else(|| json!({}));
            if !args.is_object() {
                return Some(rpc_err(
                    id,
                    -32602,
                    "Invalid params: arguments must be a JSON object",
                ));
            }
            match dispatch_tool_call(server, name, &args) {
                Ok(Some(res)) => Some(rpc_ok(id, res)),
                Ok(None) => Some(rpc_err(id, -32602, format!("Unknown tool: {name}"))),
                Err(e) => Some(rpc_ok(id, tool_err(format!("{name} failed: {e}")))),
            }
        }
        _ => Some(rpc_err(id, -32601, format!("Method not found: {method}"))),
    }
}

// ── Widget & Paper Field Helpers ──────────────────────────────────────────────

fn str_field<'a>(v: &'a Value, keys: &[&str]) -> Option<&'a str> {
    for k in keys {
        if let Some(s) = v.get(*k).and_then(Value::as_str) {
            if !s.is_empty() {
                return Some(s);
            }
        }
    }
    None
}

fn str_vec_field(v: &Value, keys: &[&str]) -> Vec<String> {
    for k in keys {
        if let Some(arr) = v.get(*k).and_then(Value::as_array) {
            let out: Vec<String> = arr
                .iter()
                .filter_map(|item| {
                    item.as_str().map(str::to_string).or_else(|| {
                        str_field(item, &["key", "citation_key", "filename", "file"])
                            .map(str::to_string)
                    })
                })
                .collect();
            return out;
        }
    }
    Vec::new()
}

fn widget_domain_of(w: &Value) -> String {
    if let Some(d) = str_field(w, &["domain", "group", "category"]) {
        return d.to_string();
    }
    if let Some(id) = w.get("id").and_then(Value::as_str) {
        if let Some((prefix, _)) = id.split_once(':') {
            return prefix.to_string();
        }
    }
    "general".to_string()
}

#[derive(Clone, Copy, Debug)]
struct WindowStats {
    latest: Option<f64>,
    average: Option<f64>,
    min: Option<f64>,
    max: Option<f64>,
    count: usize,
}

fn compute_stats(values: &[f64], dp: i32) -> WindowStats {
    let finite: Vec<f64> = values.iter().copied().filter(|v| v.is_finite()).collect();
    if finite.is_empty() {
        return WindowStats {
            latest: None,
            average: None,
            min: None,
            max: None,
            count: 0,
        };
    }
    let scale = 10f64.powi(dp);
    let rnd = |x: f64| (x * scale).round() / scale;
    let latest = finite.last().copied().map(rnd);
    let sum: f64 = finite.iter().sum();
    let avg = rnd(sum / finite.len() as f64);
    let min = rnd(finite.iter().copied().fold(f64::INFINITY, f64::min));
    let max = rnd(finite.iter().copied().fold(f64::NEG_INFINITY, f64::max));
    WindowStats {
        latest,
        average: Some(avg),
        min: Some(min),
        max: Some(max),
        count: finite.len(),
    }
}

fn stats_to_json(st: WindowStats, recorded_days: usize) -> Value {
    json!({
        "latest": st.latest,
        "average": st.average,
        "min": st.min,
        "max": st.max,
        "sample_count": st.count,
        "recorded_days": recorded_days,
    })
}

fn parse_ymd_days(ymd: &str) -> Option<i64> {
    let mut parts = ymd.split('-');
    let y: i64 = parts.next()?.parse().ok()?;
    let m: u32 = parts.next()?.parse().ok()?;
    let d: u32 = parts.next()?.parse().ok()?;
    Some(oura_summary::days_from_civil(y, m, d))
}

fn filter_nights_window(nights_newest_first: &[Value], days: i64) -> Vec<Value> {
    if nights_newest_first.is_empty() {
        return Vec::new();
    }
    if days <= 0 {
        return nights_newest_first.to_vec();
    }
    let anchor_day = nights_newest_first
        .iter()
        .filter_map(|n| {
            str_field(n, &["wake_ymd", "ymd"]).and_then(parse_ymd_days)
        })
        .max();
    let Some(anchor) = anchor_day else {
        return nights_newest_first.iter().take(days as usize).cloned().collect();
    };
    let cutoff = anchor - (days - 1);
    nights_newest_first
        .iter()
        .filter(|n| {
            str_field(n, &["wake_ymd", "ymd"])
                .and_then(parse_ymd_days)
                .is_none_or(|d| d >= cutoff)
        })
        .cloned()
        .collect()
}

/// Chronological (oldest-first) primary night per `wake_ymd` (longest `in_bed_h` wins).
fn primary_nights_chronological(nights_in_window: &[Value]) -> Vec<(String, Value)> {
    let mut by_day: BTreeMap<String, (f64, Value)> = BTreeMap::new();
    for n in nights_in_window {
        let Some(day) = str_field(n, &["wake_ymd", "ymd"]).map(str::to_string) else {
            continue;
        };
        let dur = n.get("in_bed_h").and_then(Value::as_f64).unwrap_or(0.0);
        match by_day.get(&day) {
            Some((prev_dur, _)) if *prev_dur >= dur => {}
            _ => {
                by_day.insert(day, (dur, n.clone()));
            }
        }
    }
    by_day.into_iter().map(|(d, (_, n))| (d, n)).collect()
}

fn filter_activity_days(
    activity_daily: &serde_json::Map<String, Value>,
    days: i64,
) -> Vec<(String, Value)> {
    let mut rows: Vec<(String, i64, Value)> = activity_daily
        .iter()
        .map(|(k, v)| (k.clone(), parse_ymd_days(k).unwrap_or(0), v.clone()))
        .collect();
    rows.sort_by(|a, b| a.0.cmp(&b.0));
    if days > 0 {
        if let Some(anchor) = rows.iter().map(|r| r.1).max() {
            let cutoff = anchor - (days - 1);
            rows.retain(|r| r.1 >= cutoff);
        }
    }
    rows.into_iter().map(|(k, _, v)| (k, v)).collect()
}

// ── Tool Implementations (9 Rich Read-Only Tools) ─────────────────────────────

fn dispatch_tool_call(server: &McpServer, name: &str, args: &Value) -> Result<Option<Value>> {
    let out = match name {
        "list_widgets" => tool_list_widgets(server, args)?,
        "get_widget_snapshot" => tool_get_widget_snapshot(server, args)?,
        "get_sleep_nights" => tool_get_sleep_nights(server, args)?,
        "get_activity_daily" => tool_get_activity_daily(server, args)?,
        "get_vitals_series" => tool_get_vitals_series(server, args)?,
        "get_dna_panels" => tool_get_dna_panels(server, args)?,
        "list_papers" => tool_list_papers(server, args)?,
        "read_paper_excerpt" => tool_read_paper_excerpt(server, args)?,
        "get_device_and_accuracy_status" => tool_get_device_and_accuracy_status(server)?,
        "get_intraday_biometrics" => tool_get_intraday_biometrics(server, args)?,
        _ => return Ok(None),
    };
    Ok(Some(out))
}

fn tool_list_widgets(server: &McpServer, args: &Value) -> Result<Value> {
    let (catalog, catalog_available) = server.load_widgets_catalog();
    let domain_filter = args
        .get("domain")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let trust_filter = args
        .get("trust_level")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let tokens: Vec<String> = args
        .get("query")
        .and_then(Value::as_str)
        .unwrap_or("")
        .split_whitespace()
        .map(|t| t.to_ascii_lowercase())
        .filter(|t| !t.is_empty())
        .collect();

    let mut matched = Vec::new();
    for w in &catalog {
        let id = str_field(w, &["id", "widget_id"]).unwrap_or("");
        let title = str_field(w, &["title", "name"]).unwrap_or("");
        let domain = widget_domain_of(w);
        let plain_subtitle =
            str_field(w, &["plainSubtitle", "plain_subtitle", "subtitle"]).unwrap_or("");
        let trust_level = str_field(w, &["trustLevel", "trust_level"]).unwrap_or("unspecified");
        let citation_keys = str_vec_field(w, &["citationKeys", "citation_keys", "citations"]);
        let opencloud_papers =
            str_vec_field(w, &["opencloudPapers", "opencloud_papers", "papers"]);
        let what_it_means = str_field(w, &["whatItMeans", "what_it_means"]).unwrap_or("");

        if let Some(df) = &domain_filter {
            let id_prefix = id.split(':').next().unwrap_or("");
            if !domain.eq_ignore_ascii_case(df) && !id_prefix.eq_ignore_ascii_case(df) {
                continue;
            }
        }
        if let Some(tf) = &trust_filter {
            if !trust_level.to_ascii_lowercase().contains(tf) {
                continue;
            }
        }
        if !tokens.is_empty() {
            let hay = format!(
                "{id} {title} {domain} {plain_subtitle} {what_it_means} {trust_level} {}",
                citation_keys.join(" ")
            )
            .to_ascii_lowercase();
            if !tokens.iter().all(|tok| hay.contains(tok)) {
                continue;
            }
        }

        matched.push(json!({
            "id": id,
            "title": title,
            "domain": domain,
            "plainSubtitle": plain_subtitle,
            "trustLevel": trust_level,
            "citationKeys": citation_keys,
            "opencloudPapers": opencloud_papers,
        }));
    }

    Ok(tool_ok(json!({
        "catalog_available": catalog_available,
        "catalog_path": server.cfg.widgets_catalog.display().to_string(),
        "count": matched.len(),
        "widgets": matched,
    })))
}

fn enrich_widget_papers(
    server: &McpServer,
    widget: &Value,
    papers_index: &[Value],
) -> (Vec<Value>, Vec<Value>) {
    let citation_keys = str_vec_field(widget, &["citationKeys", "citation_keys", "citations"]);
    let raw_papers = str_vec_field(widget, &["opencloudPapers", "opencloud_papers", "papers"]);

    let mut citations_out = Vec::new();
    let mut papers_out = Vec::new();
    let mut seen_files = std::collections::HashSet::new();

    for key in &citation_keys {
        let matched_paper = papers_index.iter().find(|p| {
            str_field(p, &["citation_key", "key"]).is_some_and(|k| k.eq_ignore_ascii_case(key))
        });
        if let Some(p) = matched_paper {
            let fname = paper_entry_filename(p);
            let local_avail = fname
                .as_deref()
                .is_some_and(|f| server.cfg.papers_dir.join(f).is_file());
            citations_out.push(json!({
                "citation_key": key,
                "title": str_field(p, &["title"]),
                "year": p.get("year"),
                "url": str_field(p, &["url"]),
                "oa_status": str_field(p, &["oa_status", "kind", "status"]),
                "filename": fname,
                "local_available": local_avail,
            }));
            if let Some(f) = fname {
                if seen_files.insert(f.clone()) {
                    papers_out.push(build_paper_link_entry(server, &f, Some(p)));
                }
            }
        } else {
            citations_out.push(json!({
                "citation_key": key,
            }));
        }
    }

    for fname_or_path in &raw_papers {
        let base = fname_or_path.rsplit('/').next().unwrap_or(fname_or_path);
        if validate_paper_filename(base).is_ok() && seen_files.insert(base.to_string()) {
            let idx_entry = papers_index
                .iter()
                .find(|p| paper_entry_filename(p).as_deref() == Some(base));
            papers_out.push(build_paper_link_entry(server, base, idx_entry));
        }
    }

    (citations_out, papers_out)
}

fn build_paper_link_entry(server: &McpServer, filename: &str, idx_entry: Option<&Value>) -> Value {
    let local_path = server.cfg.papers_dir.join(filename);
    let local_available = local_path.is_file();
    let opencloud_path = idx_entry
        .and_then(|p| str_field(p, &["opencloud_path"]))
        .map(str::to_string)
        .unwrap_or_else(|| format!("Documents/OpenHealth-Papers/{filename}"));
    json!({
        "filename": filename,
        "citation_key": idx_entry.and_then(|p| str_field(p, &["citation_key", "key"])),
        "title": idx_entry.and_then(|p| str_field(p, &["title"])),
        "oa_status": idx_entry.and_then(|p| str_field(p, &["oa_status", "kind", "status"])),
        "sha256": idx_entry.and_then(|p| str_field(p, &["sha256", "sha"])),
        "local_available": local_available,
        "api_path": format!("/api/papers/{filename}"),
        "opencloud_path": opencloud_path,
    })
}

fn extract_live_widget_biometrics(server: &McpServer, widget_id: &str, days: i64) -> Value {
    let id_low = widget_id.to_ascii_lowercase();
    let (prefix, key) = id_low
        .split_once(':')
        .unwrap_or(("overview", id_low.as_str()));

    // DNA widgets pull from `oura_dna` (plus summary synergy when requested).
    if prefix == "dna" {
        return match server.load_dna_report() {
            Ok((rep, vcf_path, _)) => {
                let category_filter = match key {
                    "pgx" | "pharma" => Some("pharma"),
                    "nutrigenomics" | "nutrition" => Some("nutrition"),
                    "athletic" => Some("athletic"),
                    "sleep" => Some("sleep"),
                    "cardio" => Some("cardio"),
                    "neuro" => Some("neuro"),
                    "immune" => Some("immune"),
                    "sensory" | "traits" => Some("traits"),
                    _ => None,
                };
                let traits = rep["traits"].as_array().cloned().unwrap_or_default();
                let filtered_traits: Vec<Value> = traits
                    .iter()
                    .filter(|t| {
                        category_filter.is_none_or(|c| {
                            t["category"]
                                .as_str()
                                .is_some_and(|tc| tc.eq_ignore_ascii_case(c))
                        })
                    })
                    .cloned()
                    .collect();
                let matched_count = filtered_traits
                    .iter()
                    .filter(|t| t["found"] == true && t["no_call"] == false)
                    .count();
                let watch_count = filtered_traits
                    .iter()
                    .filter(|t| t["interp"]["magnitude"] == "watch")
                    .count();
                let mut ring_context = Value::Null;
                if key == "dna_ring_synergy" {
                    if let Ok(sum) = server.summary() {
                        ring_context = json!({
                            "vitals": sum["vitals"],
                            "sleep_need_h": sum["sleep_debt"]["need_h"],
                            "vo2max": sum["fitness"],
                        });
                    }
                }
                json!({
                    "available": true,
                    "metric": format!("dna_panel:{key}"),
                    "genome_file": vcf_path.file_name().map(|f| f.to_string_lossy().to_string()),
                    "genome_build": rep["build"],
                    "latest": matched_count,
                    "average": null,
                    "min": null,
                    "max": null,
                    "recorded_days": null,
                    "matched_traits": matched_count,
                    "total_panel_traits": filtered_traits.len(),
                    "watch_variants": watch_count,
                    "traits": filtered_traits,
                    "scores": if matches!(key, "scores" | "coverage" | "category_matrix") || category_filter.is_some() {
                        rep["scores"].clone()
                    } else {
                        json!([])
                    },
                    "ring_synergy_context": ring_context,
                })
            }
            Err(e) => json!({
                "available": false,
                "metric": format!("dna_panel:{key}"),
                "error": e.to_string(),
            }),
        };
    }

    let summary = match server.summary() {
        Ok(s) => s,
        Err(e) => {
            return json!({
                "available": false,
                "error": e.to_string(),
            })
        }
    };

    let all_nights = summary["nights"].as_array().cloned().unwrap_or_default();
    let windowed_nights = filter_nights_window(&all_nights, days);
    let primary_nights = primary_nights_chronological(&windowed_nights);

    let empty_map = serde_json::Map::new();
    let act_map = summary["activity_daily"].as_object().unwrap_or(&empty_map);
    let act_days = filter_activity_days(act_map, days);

    // Helper closure to build standard nightly metric series + stats.
    let nightly_series_snapshot =
        |metric_name: &str, unit: &str, dp: i32, warn: Option<&str>, pick: &dyn Fn(&Value) -> Option<f64>| -> Value {
            let mut series = Vec::new();
            let mut vals = Vec::new();
            for (day, n) in &primary_nights {
                if let Some(v) = pick(n).filter(|x| x.is_finite()) {
                    vals.push(v);
                    series.push(json!({ "date": day, "value": v }));
                }
            }
            let st = compute_stats(&vals, dp);
            let mut obj = stats_to_json(st, vals.len());
            if let Some(m) = obj.as_object_mut() {
                m.insert("available".into(), json!(!vals.is_empty()));
                m.insert("metric".into(), json!(metric_name));
                m.insert("unit".into(), json!(unit));
                m.insert("series".into(), json!(series));
                if let Some(w) = warn {
                    m.insert("accuracy_warning".into(), json!(w));
                }
            }
            obj
        };

    // Route specific widget keys to their exact underlying live biometric data!
    if key.contains("spo2") || key == "blood_oxygen" {
        let warn = if summary["accuracy_notes"]["spo2_calibration"] == "uncalibrated_quadratic" {
            Some("SpO2 values use the uncalibrated Gen 4/Oreo simple quadratic (105.2 - 5.1*R - 13.4*R^2) and are not factory-calibrated per Ring 5 unit.")
        } else {
            None
        };
        return nightly_series_snapshot("spo2_mean", "%", 1, warn, &|n| n["spo2_mean"].as_f64());
    }
    if key.contains("respiratory") || key.contains("breath") {
        return nightly_series_snapshot("breath_rate", "br/min", 1, None, &|n| {
            n["breath_rate"].as_f64()
        });
    }
    if key.contains("symptom_radar") {
        let mut base = nightly_series_snapshot("skin_temp_c", "°C", 2, None, &|n| {
            n["skin_temp"].as_f64()
        });
        base["symptom_radar"] = if !summary["illness"].is_null() {
            summary["illness"].clone()
        } else {
            summary["symptoms"].clone()
        };
        return base;
    }
    if key.contains("temp") && prefix != "links" {
        let is_f = key == "skin_temp_f";
        return nightly_series_snapshot(
            if is_f { "skin_temp_f" } else { "skin_temp_c" },
            if is_f { "°F" } else { "°C" },
            2,
            None,
            &move |n| {
                n["skin_temp"]
                    .as_f64()
                    .map(|c| if is_f { (c * 1.8 + 32.0) * 10.0 / 10.0 } else { c })
            },
        );
    }
    if key == "sleep_debt" {
        let debt = &summary["sleep_debt"];
        let days_arr = debt["days"].as_array().cloned().unwrap_or_default();
        let vals: Vec<f64> = days_arr
            .iter()
            .filter_map(|d| d["cumulative_debt_min"].as_f64())
            .collect();
        let st = compute_stats(&vals, 1);
        let mut out = stats_to_json(st, debt["valid_days"].as_u64().unwrap_or(0) as usize);
        out["available"] = json!(debt["valid"].as_bool().unwrap_or(false));
        out["metric"] = json!("sleep_debt_min");
        out["unit"] = json!("min");
        out["sleep_debt"] = debt.clone();
        return out;
    }
    if key == "sleep_efficiency" {
        return nightly_series_snapshot("sleep_efficiency", "%", 1, None, &|n| {
            n["efficiency"].as_f64()
        });
    }
    if key == "sleep_sol_waso" || key == "post_onset_awake_seconds" {
        let is_sec = key == "post_onset_awake_seconds";
        let mut out = nightly_series_snapshot(
            if is_sec { "waso_sec" } else { "waso_min" },
            if is_sec { "s" } else { "min" },
            1,
            None,
            &move |n| {
                n["metrics"]["waso_min"]
                    .as_f64()
                    .map(|m| if is_sec { m * 60.0 } else { m })
            },
        );
        let sol_vals: Vec<f64> = primary_nights
            .iter()
            .filter_map(|(_, n)| n["metrics"]["sol_min"].as_f64())
            .collect();
        out["sol_min_stats"] = stats_to_json(compute_stats(&sol_vals, 1), sol_vals.len());
        return out;
    }
    if key == "sleep_fragmentation" {
        return nightly_series_snapshot("frag_index", "transitions/h", 1, None, &|n| {
            n["metrics"]["frag_index"].as_f64()
        });
    }
    if key.contains("architecture") || key.contains("stage") {
        let mut out = nightly_series_snapshot("deep_pct", "%", 1, None, &|n| {
            n["deep_pct"].as_f64()
        });
        let rem_vals: Vec<f64> = primary_nights
            .iter()
            .filter_map(|(_, n)| n["rem_pct"].as_f64())
            .collect();
        out["rem_pct_stats"] = stats_to_json(compute_stats(&rem_vals, 1), rem_vals.len());
        return out;
    }
    if key == "sleep_ultradian_balance" {
        return nightly_series_snapshot("deep_first_half_pct", "%", 1, None, &|n| {
            n["metrics"]["deep_first_half_pct"].as_f64()
        });
    }
    if key == "sleep_cycles_rem_latency" {
        let mut out = nightly_series_snapshot("sleep_cycles", "cycles", 1, None, &|n| {
            n["metrics"]["cycles"].as_f64()
        });
        let rem_lat: Vec<f64> = primary_nights
            .iter()
            .filter_map(|(_, n)| n["metrics"]["rem_latency_min"].as_f64())
            .collect();
        out["rem_latency_min_stats"] = stats_to_json(compute_stats(&rem_lat, 1), rem_lat.len());
        return out;
    }
    if prefix == "sleep" || key == "sleep_duration" {
        let mut out = nightly_series_snapshot("sleep_hours", "h", 2, None, &|n| {
            n["metrics"]["asleep_min"]
                .as_f64()
                .map(|m| (m / 60.0 * 100.0).round() / 100.0)
                .or_else(|| n["in_bed_h"].as_f64())
        });
        out["sleep_need_h"] = summary["sleep_debt"]["need_h"].clone();
        return out;
    }
    if key.contains("vo2max") || key == "cardio_summary" {
        return json!({
            "available": true,
            "metric": "vo2max",
            "unit": "ml/kg/min",
            "latest": summary["fitness"]["vo2max"],
            "average": summary["fitness"]["vo2max"],
            "min": summary["fitness"]["vo2max"],
            "max": summary["fitness"]["vo2max"],
            "recorded_days": 1,
            "fitness": summary["fitness"],
            "cardio": summary["cardio"],
            "accuracy_warning": "VO2max is a non-exercise Jackson anthropometric estimate from profile age, sex, and weight; it uses zero ring sensor data.",
        });
    }
    if key.contains("vascular_age") {
        let va = summary["cardio"]["vascular_age"].as_f64();
        return json!({
            "available": va.is_some(),
            "metric": "vascular_age",
            "unit": "years",
            "latest": va,
            "average": va,
            "min": va,
            "max": va,
            "recorded_days": usize::from(va.is_some()),
            "cardio": summary["cardio"],
        });
    }
    if matches!(
        key,
        "live_hr" | "hourly_hr" | "hr_spread" | "hr_zones" | "hr_clock" | "hr_cosinor"
    ) {
        if let Ok(h) = hourly_hr::hourly_hr_with_tz(&server.cfg.db, &server.cfg.tz, days.max(1) as u32)
        {
            let hours = h["hours"].as_array().cloned().unwrap_or_default();
            let medians: Vec<f64> = hours
                .iter()
                .filter_map(|b| b["median"].as_f64())
                .collect();
            let distinct_days: std::collections::BTreeSet<&str> = hours
                .iter()
                .filter_map(|b| b["ymd"].as_str())
                .collect();
            let mut out = stats_to_json(compute_stats(&medians, 1), distinct_days.len());
            out["available"] = json!(!hours.is_empty());
            out["metric"] = json!("hourly_hr_median_bpm");
            out["unit"] = json!("bpm");
            out["latest_green_ibi"] = h["latest"].clone();
            out["hourly_bars_count"] = json!(hours.len());
            out["recent_hours"] = json!(hours.into_iter().rev().take(48).rev().collect::<Vec<_>>());
            return out;
        }
    }
    if key.contains("resting_hr")
        || key.contains("rhr")
        || key.contains("nocturnal_dip")
        || key.contains("nocturnal_curve")
    {
        let mut out = nightly_series_snapshot("rhr", "bpm", 1, None, &|n| n["rhr"].as_f64());
        out["baseline"] = summary["vitals"]["rhr"]["baseline"].clone();
        return out;
    }
    if key.contains("steps") || key.contains("distance") || key == "activity_streaks_bests" {
        let mut series = Vec::new();
        let mut packet_vals = Vec::new();
        let mut step_vals = Vec::new();
        for (day, row) in &act_days {
            let pkts = row["real_step_packets"].as_f64().unwrap_or(0.0);
            packet_vals.push(pkts);
            if let Some(s) = row["steps"].as_f64() {
                step_vals.push(s);
            }
            series.push(json!({
                "date": day,
                "steps": row["steps"],
                "distance_m": row["distance_m"],
                "steps_verified": row["steps_verified"],
                "steps_source": row["steps_source"],
                "real_step_packets": row["real_step_packets"],
            }));
        }
        let verified = !step_vals.is_empty();
        let mut out = if verified {
            stats_to_json(compute_stats(&step_vals, 0), step_vals.len())
        } else {
            json!({
                "latest": null,
                "average": null,
                "min": null,
                "max": null,
                "sample_count": 0,
                "recorded_days": act_days.len(),
            })
        };
        out["available"] = json!(verified);
        out["metric"] = json!("steps");
        out["unit"] = json!("steps");
        out["steps_verified"] = json!(verified);
        out["steps_source"] = json!(if verified {
            "steps_motion_decoder"
        } else {
            "unavailable_requires_step_decoder"
        });
        out["real_step_packets_stats"] =
            stats_to_json(compute_stats(&packet_vals, 0), packet_vals.len());
        out["series"] = json!(series);
        if !verified {
            out["accuracy_warning"] = json!("Verified pedometer step counts require running steps_motion_decoder_2_0_0 over paired real_step_event_feature_1/2 (0x7e/0x7f) packets. MET-threshold step guesses are disabled; real_step_packets shows raw gait feature packets captured by the ring.");
        }
        return out;
    }
    if prefix == "activity"
        || key == "active_calories"
        || key.contains("acwr")
        || key.contains("monotony")
        || key.contains("banister")
    {
        let mut series = Vec::new();
        let mut kcal_vals = Vec::new();
        for (day, row) in &act_days {
            if let Some(k) = row["active_kcal"].as_f64() {
                kcal_vals.push(k);
                series.push(json!({
                    "date": day,
                    "active_kcal": k,
                    "total_kcal": row["total_kcal"],
                    "bmr_kcal_day": row["bmr_kcal_day"],
                    "real_step_packets": row["real_step_packets"],
                }));
            }
        }
        let mut out = stats_to_json(compute_stats(&kcal_vals, 1), kcal_vals.len());
        out["available"] = json!(!kcal_vals.is_empty());
        out["metric"] = json!("active_kcal");
        out["unit"] = json!("kcal");
        out["kcal_source"] = json!("met_schofield_estimate");
        out["series"] = json!(series);
        out["sessions"] = summary["activity"].clone();
        return out;
    }
    if matches!(
        key,
        "body_mass_range" | "body_resting_metabolism" | "body_compartments"
    ) {
        let h = summary["profile"]["height_m"].as_f64().unwrap_or(1.78);
        let w = summary["profile"]["weight_kg"].as_f64().unwrap_or(75.0);
        let bmi = if h > 0.0 {
            ((w / (h * h)) * 10.0).round() / 10.0
        } else {
            0.0
        };
        return json!({
            "available": true,
            "metric": "anthropometrics",
            "unit": "kg/m^2",
            "latest": bmi,
            "average": bmi,
            "min": bmi,
            "max": bmi,
            "recorded_days": 1,
            "profile": summary["profile"],
            "bmi": bmi,
        });
    }
    if prefix == "ring" || key == "device_summary" {
        let hist = summary["device"]["battery_history"]
            .as_array()
            .cloned()
            .unwrap_or_default();
        let pcts: Vec<f64> = hist
            .iter()
            .filter_map(|pt| pt.get(1).and_then(Value::as_f64))
            .collect();
        let days_set: std::collections::BTreeSet<i64> = hist
            .iter()
            .filter_map(|pt| pt.get(0).and_then(Value::as_f64))
            .map(|u| {
                let ui = u.round() as i64;
                (ui + server.cfg.tz.offset_seconds_at(ui)).div_euclid(86_400)
            })
            .collect();
        let mut out = stats_to_json(compute_stats(&pcts, 1), days_set.len());
        if out["latest"].is_null() {
            out["latest"] = summary["device"]["battery_pct"].clone();
        }
        out["available"] = json!(true);
        out["metric"] = json!("ring_device_telemetry");
        out["unit"] = json!("%");
        out["device"] = summary["device"].clone();
        out["clock"] = summary["clock"].clone();
        return out;
    }
    if prefix == "overview" && matches!(key, "today" | "vitals" | "digest") {
        let latest_night = windowed_nights.first().cloned().unwrap_or(Value::Null);
        let latest_act = act_days
            .last()
            .map(|(d, v)| json!({ "date": d, "activity": v }))
            .unwrap_or(Value::Null);
        return json!({
            "available": true,
            "metric": format!("overview:{key}"),
            "digest": summary["digest"],
            "vitals": summary["vitals"],
            "latest_night": strip_heavy_night_series(&latest_night, false),
            "latest_activity": latest_act,
            "recorded_days": primary_nights.len().max(act_days.len()),
        });
    }

    // Default for HRV / recovery / links / rhythm widgets: nightly HRV RMSSD series + RHR & activity context.
    let mut out = nightly_series_snapshot("hrv_ms", "ms", 1, None, &|n| n["hrv_ms"].as_f64());
    out["baseline"] = summary["vitals"]["hrv"]["baseline"].clone();
    out["rhr_latest"] = summary["vitals"]["rhr"]["latest"].clone();
    out
}

fn tool_get_widget_snapshot(server: &McpServer, args: &Value) -> Result<Value> {
    let Some(req_id) = args
        .get("widget_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    else {
        return Ok(tool_err("widget_id is required"));
    };
    let days = args.get("days").and_then(Value::as_i64).unwrap_or(30).max(1);

    let (catalog, catalog_available) = server.load_widgets_catalog();
    let found_widget = catalog
        .iter()
        .find(|w| {
            str_field(w, &["id", "widget_id"]).is_some_and(|id| id.eq_ignore_ascii_case(req_id))
        })
        .or_else(|| {
            // Allow bare suffix match when unambiguous (e.g. "sleep_debt" -> "sleep:sleep_debt").
            let suffix = format!(":{}", req_id.to_ascii_lowercase());
            catalog.iter().find(|w| {
                str_field(w, &["id", "widget_id"])
                    .is_some_and(|id| id.to_ascii_lowercase().ends_with(&suffix))
            })
        });

    if catalog_available && found_widget.is_none() {
        return Ok(tool_err(format!(
            "widget_id {req_id:?} not found in {}",
            server.cfg.widgets_catalog.display()
        )));
    }

    let resolved_id = found_widget
        .and_then(|w| str_field(w, &["id", "widget_id"]))
        .unwrap_or(req_id);
    let (papers_index, _) = server.load_papers_index();
    let (citations, opencloud_papers) = match found_widget {
        Some(w) => enrich_widget_papers(server, w, &papers_index),
        None => (Vec::new(), Vec::new()),
    };

    let plain_subtitle = found_widget
        .and_then(|w| str_field(w, &["plainSubtitle", "plain_subtitle", "subtitle"]))
        .unwrap_or("");
    let what_it_means = found_widget
        .and_then(|w| str_field(w, &["whatItMeans", "what_it_means", "description"]))
        .unwrap_or("");
    let what_moves_it = found_widget
        .and_then(|w| str_field(w, &["whatMovesIt", "what_moves_it"]))
        .unwrap_or("");
    let trust_level = found_widget
        .and_then(|w| str_field(w, &["trustLevel", "trust_level"]))
        .unwrap_or("unspecified");
    let trust_note = found_widget
        .and_then(|w| str_field(w, &["trustNote", "trust_note"]))
        .unwrap_or("");
    let formula_summary = found_widget
        .and_then(|w| str_field(w, &["formulaSummary", "formula_summary", "method"]))
        .unwrap_or("");
    let title = found_widget
        .and_then(|w| str_field(w, &["title", "name"]))
        .unwrap_or(resolved_id);
    let domain = found_widget
        .map(widget_domain_of)
        .unwrap_or_else(|| resolved_id.split(':').next().unwrap_or("general").to_string());

    let live_data = extract_live_widget_biometrics(server, resolved_id, days);

    Ok(tool_ok(json!({
        "widget_id": resolved_id,
        "title": title,
        "domain": domain,
        "catalog_available": catalog_available,
        "plainSubtitle": plain_subtitle,
        "whatItMeans": what_it_means,
        "whatMovesIt": what_moves_it,
        "guide": {
            "plainSubtitle": plain_subtitle,
            "whatItMeans": what_it_means,
            "whatMovesIt": what_moves_it,
        },
        "trustLevel": trust_level,
        "trustNote": trust_note,
        "formulaSummary": formula_summary,
        "citations": citations,
        "opencloud_papers": opencloud_papers,
        "window_days": days,
        "live_data": live_data,
    })))
}

fn strip_heavy_night_series(night: &Value, include_series: bool) -> Value {
    if include_series {
        return night.clone();
    }
    let Some(obj) = night.as_object() else {
        return night.clone();
    };
    let mut clean = serde_json::Map::with_capacity(obj.len());
    for (k, v) in obj {
        if matches!(
            k.as_str(),
            "series" | "series_t" | "stages" | "stages_full" | "stages_5min"
        ) {
            continue;
        }
        clean.insert(k.clone(), v.clone());
    }
    Value::Object(clean)
}

fn tool_get_sleep_nights(server: &McpServer, args: &Value) -> Result<Value> {
    let days = args.get("days").and_then(Value::as_i64).unwrap_or(30);
    let start_date = args.get("start_date").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty());
    let end_date = args.get("end_date").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty());
    let include_series = args
        .get("include_series")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let summary = server.summary()?;
    let all_nights = summary["nights"].as_array().cloned().unwrap_or_default();
    let filtered = if start_date.is_some() || end_date.is_some() {
        all_nights
            .into_iter()
            .filter(|n| {
                let ymd = n["wake_ymd"].as_str().or_else(|| n["ymd"].as_str()).unwrap_or("");
                start_date.map_or(true, |s| ymd >= s) && end_date.map_or(true, |e| ymd <= e)
            })
            .collect()
    } else {
        filter_nights_window(&all_nights, days)
    };
    let primary = primary_nights_chronological(&filtered);
    let nights_out: Vec<Value> = filtered
        .iter()
        .map(|n| strip_heavy_night_series(n, include_series))
        .collect();

    let sleep_h_vals: Vec<f64> = primary
        .iter()
        .filter_map(|(_, n)| {
            n["metrics"]["asleep_min"]
                .as_f64()
                .map(|m| m / 60.0)
                .or_else(|| n["in_bed_h"].as_f64())
        })
        .collect();

    Ok(tool_ok(json!({
        "window_days": days,
        "include_series": include_series,
        "episode_count": nights_out.len(),
        "recorded_wake_days": primary.len(),
        "sleep_hours_stats": stats_to_json(compute_stats(&sleep_h_vals, 2), sleep_h_vals.len()),
        "sleep_debt": summary["sleep_debt"],
        "spo2_calibration_warning": if summary["accuracy_notes"]["spo2_calibration"] == "uncalibrated_quadratic" {
            json!("Nightly spo2_mean values use Oura's Gen 4/Oreo simple quadratic (105.2 - 5.1*R - 13.4*R^2) over raw spo2_r_pi_event R-ratios and are not factory-calibrated per Ring 5 unit.")
        } else {
            Value::Null
        },
        "nights": nights_out,
    })))
}

fn tool_get_activity_daily(server: &McpServer, args: &Value) -> Result<Value> {
    let days = args.get("days").and_then(Value::as_i64).unwrap_or(30);
    let start_date = args.get("start_date").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty());
    let end_date = args.get("end_date").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty());
    let include_profile = args
        .get("include_profile")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let summary = server.summary()?;
    let empty_map = serde_json::Map::new();
    let act_map = summary["activity_daily"].as_object().unwrap_or(&empty_map);
    let prof_map = summary["activity_profile"].as_object().unwrap_or(&empty_map);
    let rows = if start_date.is_some() || end_date.is_some() {
        let mut r: Vec<(String, Value)> = act_map
            .iter()
            .filter(|(k, _)| {
                start_date.map_or(true, |s| k.as_str() >= s) && end_date.map_or(true, |e| k.as_str() <= e)
            })
            .map(|(k, v)| (k.clone(), v.clone()))
            .collect();
        r.sort_by(|a, b| a.0.cmp(&b.0));
        r
    } else {
        filter_activity_days(act_map, days)
    };

    let mut kcal_vals = Vec::new();
    let mut total_packets: usize = 0;
    let mut daily_records = Vec::with_capacity(rows.len());
    let mut included_dates = std::collections::HashSet::new();

    for (date, val) in &rows {
        included_dates.insert(date.clone());
        if let Some(k) = val["active_kcal"].as_f64() {
            kcal_vals.push(k);
        }
        total_packets += val["real_step_packets"].as_u64().unwrap_or(0) as usize;
        let mut rec = val.clone();
        if let Some(obj) = rec.as_object_mut() {
            obj.insert("date".into(), json!(date));
            if include_profile {
                obj.insert(
                    "met_above_rest_15m".into(),
                    prof_map.get(date).cloned().unwrap_or(Value::Null),
                );
            }
        }
        daily_records.push(rec);
    }

    let sessions: Vec<Value> = summary["activity"]
        .as_array()
        .map(|arr| {
            arr.iter()
                .filter(|s| {
                    s["start"]
                        .as_str()
                        .and_then(|st| st.get(..10))
                        .is_some_and(|ymd| included_dates.is_empty() || included_dates.contains(ymd))
                })
                .cloned()
                .collect()
        })
        .unwrap_or_default();

    Ok(tool_ok(json!({
        "window_days": days,
        "recorded_days": daily_records.len(),
        "active_kcal_stats": stats_to_json(compute_stats(&kcal_vals, 1), kcal_vals.len()),
        "real_step_packets_in_window": total_packets,
        "steps_note": summary["accuracy_notes"]["steps_note"],
        "kcal_note": summary["accuracy_notes"]["kcal_note"],
        "daily": daily_records,
        "sessions": sessions,
    })))
}

fn tool_get_vitals_series(server: &McpServer, args: &Value) -> Result<Value> {
    let Some(metric) = args.get("metric").and_then(Value::as_str).map(str::trim) else {
        return Ok(tool_err("metric is required"));
    };
    let days = args.get("days").and_then(Value::as_i64).unwrap_or(30).max(1);

    if metric == "hourly_hr" {
        let h = hourly_hr::hourly_hr_with_tz(&server.cfg.db, &server.cfg.tz, days as u32)?;
        let hours = h["hours"].as_array().cloned().unwrap_or_default();
        let medians: Vec<f64> = hours
            .iter()
            .filter_map(|b| b["median"].as_f64())
            .collect();
        let recorded_days: std::collections::BTreeSet<&str> = hours
            .iter()
            .filter_map(|b| b["ymd"].as_str())
            .collect();
        let st = compute_stats(&medians, 1);
        return Ok(tool_ok(json!({
            "metric": "hourly_hr",
            "unit": "bpm",
            "window_days": days,
            "latest": h["latest"]["bpm"].as_f64().or(st.latest),
            "latest_reading": h["latest"],
            "average": st.average,
            "min": st.min,
            "max": st.max,
            "recorded_days": recorded_days.len(),
            "provenance": {
                "category": "Observed Sensor",
                "streams": ["green_ibi_quality_event (0x80, quality == 1)", "hrv_event (0x5d, 5-min averages)"],
                "excluded_streams": ["ibi_and_amplitude_event (0x60, unvalidated high-BPM tail excluded)"],
                "band": "low/high are 5th/95th percentiles per local clock hour"
            },
            "series": hours,
        })));
    }

    let summary = server.summary()?;

    if metric == "battery" {
        let hist = summary["device"]["battery_history"]
            .as_array()
            .cloned()
            .unwrap_or_default();
        let newest_u = hist.last().and_then(|p| p[0].as_f64());
        let cut = newest_u.map(|u| u - (days as f64) * 86_400.0).unwrap_or(0.0);
        let mut series = Vec::new();
        let mut vals = Vec::new();
        let mut day_set = std::collections::BTreeSet::new();
        for pt in &hist {
            if let (Some(u), Some(pct)) = (
                pt.get(0).and_then(Value::as_f64),
                pt.get(1).and_then(Value::as_f64),
            ) {
                if u >= cut {
                    vals.push(pct);
                    let ui = u.round() as i64;
                    day_set.insert((ui + server.cfg.tz.offset_seconds_at(ui)).div_euclid(86_400));
                    series.push(json!({ "unix": ui, "value": pct }));
                }
            }
        }
        let st = compute_stats(&vals, 1);
        return Ok(tool_ok(json!({
            "metric": "battery",
            "unit": "%",
            "window_days": days,
            "latest": st.latest.or_else(|| summary["device"]["battery_pct"].as_f64()),
            "battery_v": summary["device"]["battery_v"],
            "average": st.average,
            "min": st.min,
            "max": st.max,
            "recorded_days": day_set.len(),
            "provenance": {
                "category": "Observed Sensor",
                "streams": ["debug_data.battery_level_changed (0x61/0x24)"],
                "note": "Summary retains up to 14 days of battery history."
            },
            "series": series,
        })));
    }

    let all_nights = summary["nights"].as_array().cloned().unwrap_or_default();
    let windowed = filter_nights_window(&all_nights, days);
    let primary = primary_nights_chronological(&windowed);

    let (field, unit, dp, provenance) = match metric {
        "hrv" => (
            "hrv_ms",
            "ms",
            1,
            json!({
                "category": "Observed Sensor",
                "definition": "mean_nocturnal_5min_rmssd_ms",
                "streams": ["hrv_event.rmssd_ms (0x5d)"],
                "baseline": summary["vitals"]["hrv"]["baseline"],
            }),
        ),
        "rhr" => (
            "rhr",
            "bpm",
            1,
            json!({
                "category": "Observed Sensor",
                "definition": "minimum_5min_hrv_event_window_bpm",
                "streams": ["hrv_event.hr_bpm (0x5d)"],
                "baseline": summary["vitals"]["rhr"]["baseline"],
            }),
        ),
        "spo2" => (
            "spo2_mean",
            "%",
            1,
            json!({
                "category": "Uncalibrated",
                "calibration": summary["accuracy_notes"]["spo2_calibration"],
                "formula": summary["accuracy_notes"]["spo2_formula"],
                "warning": summary["accuracy_notes"]["spo2_note"],
                "streams": ["spo2_r_pi_event (0x8b)"],
            }),
        ),
        "temp" => (
            "skin_temp",
            "°C",
            2,
            json!({
                "category": "Derived Formula",
                "definition": "ecore nightly_temperature (7-sample median, 30-sample windows with range < 2.50 C, second-highest window maximum; mean fallback on < 4 windows)",
                "streams": ["sleep_temp_event (0x75)"],
            }),
        ),
        "resp_rate" => (
            "breath_rate",
            "br/min",
            1,
            json!({
                "category": "Observed Sensor",
                "definition": "median of nocturnal sleep_period_information_2.breath windows where sleep_state == 1",
                "streams": ["sleep_period_information_2 (0x6a)"],
            }),
        ),
        other => {
            return Ok(tool_err(format!(
                "unsupported metric {other:?}; expected one of hrv, rhr, spo2, temp, resp_rate, hourly_hr, battery"
            )))
        }
    };

    let mut series = Vec::new();
    let mut vals = Vec::new();
    for (day, n) in &primary {
        if let Some(v) = n.get(field).and_then(Value::as_f64).filter(|x| x.is_finite()) {
            vals.push(v);
            series.push(json!({ "date": day, "value": v }));
        }
    }
    let st = compute_stats(&vals, dp);

    Ok(tool_ok(json!({
        "metric": metric,
        "unit": unit,
        "window_days": days,
        "latest": st.latest,
        "average": st.average,
        "min": st.min,
        "max": st.max,
        "recorded_days": vals.len(),
        "provenance": provenance,
        "series": series,
    })))
}

fn tool_get_dna_panels(server: &McpServer, args: &Value) -> Result<Value> {
    let category_filter = args
        .get("category")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let rsid_filter = args
        .get("rsid")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    let query_tokens: Vec<String> = args
        .get("query")
        .and_then(Value::as_str)
        .unwrap_or("")
        .split_whitespace()
        .map(|t| t.to_ascii_lowercase())
        .filter(|t| !t.is_empty())
        .collect();
    let include_genotypes = args
        .get("include_genotypes")
        .and_then(Value::as_bool)
        .unwrap_or(true);

    let (rep, vcf_path, catalog) = server.load_dna_report()?;
    let all_traits = rep["traits"].as_array().cloned().unwrap_or_default();
    let all_scores = rep["scores"].as_array().cloned().unwrap_or_default();

    // Build per-category panel summary counts across the whole genome report.
    let mut panel_counts: BTreeMap<String, (usize, usize, usize, usize, usize)> = BTreeMap::new();
    for t in &all_traits {
        let cat = t["category"].as_str().unwrap_or("other").to_string();
        let entry = panel_counts.entry(cat).or_default();
        entry.0 += 1; // total
        if t["found"] == true && t["no_call"] == false {
            entry.1 += 1; // matched
            match t["interp"]["magnitude"].as_str() {
                Some("good") => entry.2 += 1,
                Some("watch") => entry.4 += 1,
                _ => entry.3 += 1,
            }
        }
    }
    let panels_summary: Vec<Value> = panel_counts
        .into_iter()
        .map(|(cat, (total, matched, good, neutral, watch))| {
            json!({
                "category": cat,
                "total_traits": total,
                "matched_traits": matched,
                "good_count": good,
                "neutral_count": neutral,
                "watch_count": watch,
            })
        })
        .collect();

    let mut traits_out = Vec::new();
    for t in &all_traits {
        let cat = t["category"].as_str().unwrap_or("");
        let rsid = t["rsid"].as_str().unwrap_or("");
        let name = t["name"].as_str().unwrap_or("");
        let note = t["note"].as_str().unwrap_or("");
        let label = t["interp"]["label"].as_str().unwrap_or("");

        if let Some(cf) = &category_filter {
            if !cat.eq_ignore_ascii_case(cf) {
                continue;
            }
        }
        if let Some(rf) = &rsid_filter {
            let pos_str = format!("{}:{}", t["chrom"].as_str().unwrap_or(""), t["pos"]);
            let chr_pos_str = format!("chr{pos_str}");
            if !rsid.eq_ignore_ascii_case(rf)
                && !pos_str.eq_ignore_ascii_case(rf)
                && !chr_pos_str.eq_ignore_ascii_case(rf)
            {
                continue;
            }
        }
        if !query_tokens.is_empty() {
            let hay = format!("{cat} {rsid} {name} {note} {label}").to_ascii_lowercase();
            if !query_tokens.iter().all(|tok| hay.contains(tok)) {
                continue;
            }
        }

        let mut item = t.clone();
        if !include_genotypes {
            if let Some(obj) = item.as_object_mut() {
                obj.insert("genotype".into(), Value::Null);
            }
        }
        traits_out.push(item);
    }

    let scores_out: Vec<Value> = all_scores
        .into_iter()
        .filter(|s| {
            let cat = s["category"].as_str().unwrap_or("");
            let name = s["name"].as_str().unwrap_or("");
            let id = s["id"].as_str().unwrap_or("");
            if let Some(cf) = &category_filter {
                if !cat.eq_ignore_ascii_case(cf) && !(cf == "pgs" && s["source"] == "pgs") {
                    return false;
                }
            }
            if let Some(rf) = &rsid_filter {
                let has_rs = s["contributors"]
                    .as_array()
                    .is_some_and(|cs| cs.iter().any(|c| c["rsid"].as_str().is_some_and(|r| r.eq_ignore_ascii_case(rf))));
                if !has_rs {
                    return false;
                }
            }
            if !query_tokens.is_empty() {
                let hay = format!("{id} {name} {cat}").to_ascii_lowercase();
                if !query_tokens.iter().all(|tok| hay.contains(tok)) {
                    return false;
                }
            }
            true
        })
        .map(|mut s| {
            if !include_genotypes {
                if let Some(obj) = s.as_object_mut() {
                    obj.insert("contributors".into(), json!([]));
                }
            }
            s
        })
        .collect();

    // Direct raw VCF lookup when `rsid` (or `chr:pos`) is passed!
    let mut raw_rsid_lookup = Value::Null;
    if let Some(rf) = &rsid_filter {
        let src = VcfSource::open(&vcf_path);
        match src.lookup(rf) {
            Ok(Some(g)) => {
                let cat_match = catalog.traits.iter().find(|t| {
                    t.rsid.eq_ignore_ascii_case(rf)
                        || g.rsid
                            .split(';')
                            .any(|id| id.trim().eq_ignore_ascii_case(&t.rsid))
                });
                let annotation = cat_match.map(|t| {
                    let (strand_geno, interp) =
                        oura_dna::interpret_trait(t, g.key.clone(), g.no_call);
                    json!({
                        "trait": t.name,
                        "category": t.category,
                        "catalog_strand_genotype": if include_genotypes { json!(strand_geno) } else { Value::Null },
                        "interp": interp,
                        "note": t.note,
                        "source_url": t.source_url,
                    })
                });
                let mut g_val = serde_json::to_value(&g).unwrap_or(Value::Null);
                if !include_genotypes {
                    if let Some(obj) = g_val.as_object_mut() {
                        obj.remove("alleles");
                        obj.remove("key");
                    }
                }
                raw_rsid_lookup = json!({
                    "query": rf,
                    "found_in_vcf": true,
                    "variant": g_val,
                    "catalog_annotation": annotation,
                });
            }
            Ok(None) => {
                raw_rsid_lookup = json!({
                    "query": rf,
                    "found_in_vcf": false,
                });
            }
            Err(e) => {
                raw_rsid_lookup = json!({
                    "query": rf,
                    "error": e.to_string(),
                });
            }
        }
    }

    Ok(tool_ok(json!({
        "genome_file": vcf_path.file_name().map(|f| f.to_string_lossy().to_string()),
        "build": rep["build"],
        "include_genotypes": include_genotypes,
        "traits_total": rep["traits_total"],
        "traits_missing": rep["traits_missing"],
        "panels_summary": panels_summary,
        "traits": traits_out,
        "scores": scores_out,
        "rsid_lookup": raw_rsid_lookup,
    })))
}

fn sha256_file_hex(path: &Path) -> Option<String> {
    let bytes = std::fs::read(path).ok()?;
    let mut h = Sha256::new();
    h.update(&bytes);
    Some(format!("{:x}", h.finalize()))
}

fn build_widget_citation_reverse_map(widgets: &[Value]) -> HashMap<String, Vec<String>> {
    let mut by_token: HashMap<String, Vec<String>> = HashMap::new();
    for w in widgets {
        let Some(wid) = str_field(w, &["id", "widget_id"]) else {
            continue;
        };
        for ck in str_vec_field(w, &["citationKeys", "citation_keys", "citations"]) {
            by_token
                .entry(ck.to_ascii_lowercase())
                .or_default()
                .push(wid.to_string());
        }
        for pf in str_vec_field(w, &["opencloudPapers", "opencloud_papers", "papers"]) {
            let base = pf.rsplit('/').next().unwrap_or(&pf).to_ascii_lowercase();
            by_token.entry(base).or_default().push(wid.to_string());
        }
    }
    for list in by_token.values_mut() {
        list.sort();
        list.dedup();
    }
    by_token
}

fn tool_list_papers(server: &McpServer, args: &Value) -> Result<Value> {
    let (papers, index_available) = server.load_papers_index();
    if !index_available {
        return Ok(tool_err("papers index.json is missing or unreadable (fail-closed)"));
    }
    let (widgets, _) = server.load_widgets_catalog();
    let widget_map = build_widget_citation_reverse_map(&widgets);

    let key_filter = args
        .get("citation_key")
        .and_then(Value::as_str)
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let query_tokens: Vec<String> = args
        .get("query")
        .and_then(Value::as_str)
        .unwrap_or("")
        .split_whitespace()
        .map(|t| t.to_ascii_lowercase())
        .filter(|t| !t.is_empty())
        .collect();
    let only_downloaded = args
        .get("only_downloaded")
        .and_then(Value::as_bool)
        .unwrap_or(false);

    let mut out = Vec::new();
    for p in &papers {
        let ckey = str_field(p, &["citation_key", "key"]).unwrap_or("");
        let title = str_field(p, &["title"]).unwrap_or("");
        let fname = paper_entry_filename(p);
        let local_path = fname.as_deref().map(|f| server.cfg.papers_dir.join(f));
        let downloaded = local_path.as_deref().is_some_and(Path::is_file);
        if only_downloaded && !downloaded {
            continue;
        }
        if let Some(kf) = &key_filter {
            if !ckey.to_ascii_lowercase().contains(kf) {
                continue;
            }
        }

        let mut citing: Vec<String> = str_vec_field(p, &["widgets", "cited_by", "citedByWidgets"]);
        if !ckey.is_empty() {
            if let Some(ws) = widget_map.get(&ckey.to_ascii_lowercase()) {
                citing.extend(ws.iter().cloned());
            }
        }
        if let Some(f) = &fname {
            if let Some(ws) = widget_map.get(&f.to_ascii_lowercase()) {
                citing.extend(ws.iter().cloned());
            }
        }
        citing.sort();
        citing.dedup();

        if !query_tokens.is_empty() {
            let hay = format!(
                "{ckey} {title} {} {}",
                fname.as_deref().unwrap_or(""),
                citing.join(" ")
            )
            .to_ascii_lowercase();
            if !query_tokens.iter().all(|tok| hay.contains(tok)) {
                continue;
            }
        }

        let sha = str_field(p, &["sha256", "sha"])
            .map(str::to_string)
            .or_else(|| {
                if downloaded {
                    local_path.as_deref().and_then(sha256_file_hex)
                } else {
                    None
                }
            });
        let opencloud_path = str_field(p, &["opencloud_path"])
            .map(str::to_string)
            .or_else(|| {
                fname
                    .as_deref()
                    .map(|f| format!("Documents/OpenHealth-Papers/{f}"))
            });

        out.push(json!({
            "citation_key": ckey,
            "title": title,
            "year": p.get("year"),
            "filename": fname,
            "opencloud_path": opencloud_path,
            "api_path": fname.as_deref().map(|f| format!("/api/papers/{f}")),
            "oa_status": str_field(p, &["oa_status", "kind", "status"]),
            "url": str_field(p, &["url"]),
            "sha256": sha,
            "local_downloaded": downloaded,
            "cited_by_widgets": citing,
        }));
    }

    Ok(tool_ok(json!({
        "index_available": index_available,
        "papers_dir": server.cfg.papers_dir.display().to_string(),
        "count": out.len(),
        "papers": out,
    })))
}

/// Pure-Rust fallback text extractor for uncompressed PDF content streams when
/// `pdftotext` is unavailable on `PATH`.
fn extract_pdf_text_pure_rust_fallback(pdf_bytes: &[u8]) -> Option<String> {
    if !pdf_bytes.starts_with(b"%PDF-") {
        return None;
    }
    let raw = String::from_utf8_lossy(pdf_bytes);
    let mut chunks: Vec<String> = Vec::new();
    let bytes = raw.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'(' {
            i += 1;
            let mut s = String::new();
            let mut depth = 1usize;
            while i < bytes.len() && depth > 0 {
                match bytes[i] {
                    b'\\' if i + 1 < bytes.len() => {
                        let esc = bytes[i + 1];
                        match esc {
                            b'n' => s.push('\n'),
                            b'r' => s.push('\r'),
                            b't' => s.push('\t'),
                            b'(' | b')' | b'\\' => s.push(esc as char),
                            _ => s.push(esc as char),
                        }
                        i += 2;
                    }
                    b'(' => {
                        depth += 1;
                        s.push('(');
                        i += 1;
                    }
                    b')' => {
                        depth -= 1;
                        if depth > 0 {
                            s.push(')');
                        }
                        i += 1;
                    }
                    b => {
                        if b.is_ascii_graphic() || b == b' ' {
                            s.push(b as char);
                        }
                        i += 1;
                    }
                }
            }
            let trimmed = s.trim();
            if trimmed.len() >= 2 && trimmed.chars().any(|c| c.is_ascii_alphabetic()) {
                chunks.push(trimmed.to_string());
            }
        } else {
            i += 1;
        }
    }
    if chunks.is_empty() {
        None
    } else {
        Some(chunks.join(" "))
    }
}

fn tool_get_intraday_biometrics(server: &McpServer, args: &Value) -> Result<Value> {
    let start_unix = args
        .get("start_unix")
        .and_then(Value::as_i64)
        .or_else(|| {
            args.get("start_date")
                .and_then(Value::as_str)
                .and_then(|d| server.cfg.tz.local_date_start_unix(d))
        });
    let end_unix = args
        .get("end_unix")
        .and_then(Value::as_i64)
        .or_else(|| {
            args.get("end_date")
                .and_then(Value::as_str)
                .and_then(|d| server.cfg.tz.local_date_start_unix(d).map(|s| s + 86_399))
        });
    let metrics: Vec<String> = match args.get("metrics") {
        Some(Value::Array(arr)) => arr
            .iter()
            .filter_map(Value::as_str)
            .map(str::to_string)
            .collect(),
        Some(Value::String(s)) => s.split(',').map(|x| x.trim().to_string()).collect(),
        _ => vec!["hr".into(), "hrv".into(), "temp".into(), "spo2".into(), "motion".into()],
    };
    let resolution = args
        .get("resolution")
        .and_then(Value::as_str)
        .map(biometrics::Resolution::parse)
        .unwrap_or(biometrics::Resolution::Auto);
    let max_points = args
        .get("max_points")
        .and_then(Value::as_u64)
        .unwrap_or(500)
        .clamp(100, 2000) as usize;
    let out = biometrics::query_range(
        &server.cfg.db,
        &biometrics::BiometricsRequest {
            start_unix,
            end_unix,
            tz: server.cfg.tz.clone(),
            metrics,
            resolution,
            max_points,
        },
    )?;
    Ok(tool_ok(out))
}

fn extract_or_read_cached_paper_text(
    server: &McpServer,
    papers_dir: &Path,
    filename: &str,
) -> Result<(String, bool, &'static str)> {
    let pdf_path = papers_dir.join(filename);
    let meta = std::fs::symlink_metadata(&pdf_path)
        .with_context(|| format!("PDF not cached locally at {}", pdf_path.display()))?;
    if meta.file_type().is_symlink() || !meta.is_file() {
        return Err(anyhow!("refusing non-regular file {}", pdf_path.display()));
    }
    if meta.len() > MAX_PAPER_PDF_BYTES_MCP {
        return Err(anyhow!("PDF exceeds maximum allowed size of 32 MiB"));
    }
    let pdf_mt = meta.modified().ok();

    // Strictly in-memory LRU cache (zero disk writes under ProtectSystem=strict).
    if let Ok(mut cache) = server.paper_text_cache.lock() {
        if let Some(hit) = cache.entries.get(filename).filter(|e| e.pdf_mtime == pdf_mt) {
            let text = hit.text.clone();
            let extractor = hit.extractor;
            cache.tick += 1;
            let t = cache.tick;
            if let Some(m) = cache.entries.get_mut(filename) {
                m.last_used = t;
            }
            return Ok((text, true, extractor));
        }
    }

    // Primary extractor: bounded `pdftotext -- <pdf> -` (15s timeout, 4 MiB stdout cap).
    let extracted = {
        const MAX_OUT: usize = 4 * 1024 * 1024;
        let spawned = Command::new("pdftotext")
            .arg("--")
            .arg(&pdf_path)
            .arg("-")
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::null())
            .spawn();
        if let Ok(mut child) = spawned {
            if let Some(mut stdout) = child.stdout.take() {
                let reader = std::thread::spawn(move || {
                    use std::io::Read;
                    let mut buf = Vec::new();
                    let _ = stdout.by_ref().take((MAX_OUT + 1) as u64).read_to_end(&mut buf);
                    buf
                });
                let deadline = std::time::Instant::now() + Duration::from_secs(15);
                let ok_exit = loop {
                    match child.try_wait() {
                        Ok(Some(st)) => break st.success(),
                        Ok(None) => {
                            if std::time::Instant::now() >= deadline {
                                let _ = child.kill();
                                let _ = child.wait();
                                break false;
                            }
                            std::thread::sleep(Duration::from_millis(25));
                        }
                        Err(_) => break false,
                    }
                };
                if let Ok(buf) = reader.join() {
                    if ok_exit && buf.len() <= MAX_OUT {
                        let txt = String::from_utf8_lossy(&buf).into_owned();
                        if !txt.trim().is_empty() {
                            Some((txt, "pdftotext"))
                        } else {
                            None
                        }
                    } else {
                        None
                    }
                } else {
                    None
                }
            } else {
                let _ = child.kill();
                let _ = child.wait();
                None
            }
        } else {
            None
        }
    };

    let (text, extractor) = match extracted {
        Some(pair) => pair,
        None => {
            let pdf_bytes = std::fs::read(&pdf_path)?;
            if let Some(fallback_txt) = extract_pdf_text_pure_rust_fallback(&pdf_bytes) {
                (fallback_txt, "pure_rust_fallback")
            } else {
                return Err(anyhow!(
                    "could not extract readable text from {} (pdftotext unavailable or PDF contains no extractable text layer)",
                    filename
                ));
            }
        }
    };

    // Store in bounded in-memory LRU cache only (never write to disk).
    if text.len() <= MAX_PAPER_TEXT_CACHE_BYTES {
        if let Ok(mut cache) = server.paper_text_cache.lock() {
            if let Some(old) = cache.entries.remove(filename) {
                cache.total_bytes = cache.total_bytes.saturating_sub(old.text.len());
            }
            while cache.entries.len() >= MAX_PAPER_TEXT_CACHE_ENTRIES
                || cache.total_bytes + text.len() > MAX_PAPER_TEXT_CACHE_BYTES
            {
                let Some(evict_k) = cache
                    .entries
                    .iter()
                    .min_by_key(|(_, v)| v.last_used)
                    .map(|(k, _)| k.clone())
                else {
                    break;
                };
                if let Some(ev) = cache.entries.remove(&evict_k) {
                    cache.total_bytes = cache.total_bytes.saturating_sub(ev.text.len());
                }
            }
            cache.tick += 1;
            let t = cache.tick;
            cache.total_bytes += text.len();
            cache.entries.insert(
                filename.to_string(),
                CachedPaperText {
                    pdf_mtime: pdf_mt,
                    last_used: t,
                    extractor,
                    text: text.clone(),
                },
            );
        }
    }

    Ok((text, false, extractor))
}

fn tool_read_paper_excerpt(server: &McpServer, args: &Value) -> Result<Value> {
    let Some(target) = args
        .get("filename_or_key")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    else {
        return Ok(tool_err("filename_or_key is required"));
    };
    let page_start = args
        .get("page_start")
        .and_then(Value::as_u64)
        .unwrap_or(1)
        .max(1) as usize;
    let max_chars = args
        .get("max_chars")
        .and_then(Value::as_u64)
        .unwrap_or(8_000)
        .clamp(200, 64_000) as usize;
    let query_tokens: Vec<String> = args
        .get("query")
        .and_then(Value::as_str)
        .unwrap_or("")
        .split_whitespace()
        .map(|t| t.to_ascii_lowercase())
        .filter(|t| !t.is_empty())
        .collect();

    let (papers, index_available) = server.load_papers_index();
    if !index_available {
        return Ok(tool_err("papers index.json is missing or unreadable (fail-closed)"));
    }
    let matched_entry = papers.iter().find(|p| {
        str_field(p, &["citation_key", "key"]).is_some_and(|k| k.eq_ignore_ascii_case(target))
            || paper_entry_filename(p).is_some_and(|f| {
                f.eq_ignore_ascii_case(target)
                    || f.trim_end_matches(".pdf").eq_ignore_ascii_case(target)
            })
    });

    let resolved_filename = if let Some(entry) = matched_entry {
        match paper_entry_filename(entry) {
            Some(f) => f,
            None => {
                return Ok(tool_err(format!(
                    "citation {target:?} matched in index.json but has no local PDF filename"
                )))
            }
        }
    } else {
        match validate_paper_filename(target) {
            Ok(f) => {
                if index_available
                    && !papers
                        .iter()
                        .filter_map(paper_entry_filename)
                        .any(|x| x == f)
                {
                    return Ok(tool_err(format!(
                        "{f} is not listed in papers index.json"
                    )));
                }
                f.to_string()
            }
            Err(_) => {
                return Ok(tool_err(format!(
                    "could not resolve {target:?} to a citation key or valid [A-Za-z0-9._-]+.pdf filename"
                )))
            }
        }
    };

    let (full_text, from_cache, extractor) =
        match extract_or_read_cached_paper_text(server, &server.cfg.papers_dir, &resolved_filename) {
            Ok(t) => t,
            Err(e) => return Ok(tool_err(e.to_string())),
        };

    let raw_pages: Vec<&str> = full_text.split('\x0c').collect();
    let total_pages = raw_pages
        .iter()
        .rposition(|p| !p.trim().is_empty())
        .map_or(1, |idx| idx + 1);
    if page_start > total_pages {
        return Ok(tool_err(format!(
            "page_start ({page_start}) exceeds total_pages ({total_pages}) for {resolved_filename}"
        )));
    }

    // Split pages >= page_start into clean paragraphs tagged with their 1-indexed page number.
    let mut paragraphs: Vec<(usize, String)> = Vec::new();
    for (idx, page_body) in raw_pages
        .iter()
        .take(total_pages)
        .enumerate()
        .skip(page_start - 1)
    {
        let page_num = idx + 1;
        for block in page_body.split("\n\n") {
            let normalized: String = block.split_whitespace().collect::<Vec<_>>().join(" ");
            if !normalized.is_empty() {
                paragraphs.push((page_num, normalized));
            }
        }
    }

    let selected: Vec<(usize, String)> = if query_tokens.is_empty() {
        paragraphs
    } else {
        let mut scored: Vec<(usize, usize, usize, String)> = paragraphs
            .into_iter()
            .enumerate()
            .filter_map(|(ord, (pg, para))| {
                let low = para.to_ascii_lowercase();
                let hits = query_tokens.iter().filter(|t| low.contains(t.as_str())).count();
                (hits > 0).then_some((hits, ord, pg, para))
            })
            .collect();
        // Highest token coverage first, then natural document order.
        scored.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.cmp(&b.1)));
        scored.into_iter().map(|(_, _, pg, para)| (pg, para)).collect()
    };

    let mut excerpts = Vec::new();
    let mut used_chars = 0usize;
    let mut truncated = false;
    for (pg, para) in selected {
        if used_chars >= max_chars {
            truncated = true;
            break;
        }
        let remaining = max_chars - used_chars;
        if para.len() <= remaining {
            used_chars += para.len();
            excerpts.push(json!({ "page": pg, "text": para }));
        } else {
            let mut cut = remaining;
            while cut > 0 && !para.is_char_boundary(cut) {
                cut -= 1;
            }
            if cut > 0 {
                excerpts.push(json!({ "page": pg, "text": format!("{}...", &para[..cut]) }));
                used_chars += cut;
            }
            truncated = true;
            break;
        }
    }

    Ok(tool_ok(json!({
        "filename": resolved_filename,
        "citation_key": matched_entry.and_then(|p| str_field(p, &["citation_key", "key"])),
        "title": matched_entry.and_then(|p| str_field(p, &["title"])),
        "year": matched_entry.and_then(|p| p.get("year").cloned()),
        "oa_status": matched_entry.and_then(|p| str_field(p, &["oa_status", "kind", "status"])),
        "opencloud_path": matched_entry
            .and_then(|p| str_field(p, &["opencloud_path"]))
            .map(str::to_string)
            .unwrap_or_else(|| format!("Documents/OpenHealth-Papers/{resolved_filename}")),
        "api_path": format!("/api/papers/{resolved_filename}"),
        "page_start": page_start,
        "total_pages": total_pages,
        "cached": from_cache,
        "extractor": extractor,
        "chars_returned": used_chars,
        "truncated": truncated,
        "excerpts": excerpts,
    })))
}

fn tool_get_device_and_accuracy_status(server: &McpServer) -> Result<Value> {
    let summary = server.summary()?;
    let dev = &summary["device"];
    let notes = &summary["accuracy_notes"];
    let clock = &summary["clock"];

    let mut warnings: Vec<String> = Vec::new();
    if notes["spo2_calibration"] == "uncalibrated_quadratic" {
        warnings.push(
            "SpO2 uses Oura's Gen 4/Oreo simple quadratic (105.2 - 5.1*R - 13.4*R^2) over spo2_r_pi_event R-ratios and is not factory-calibrated per Ring 5 unit."
                .to_string(),
        );
    }
    if notes["steps_verified"] == false {
        warnings.push(format!(
            "Verified daily step counts are unavailable without steps_motion_decoder_2_0_0; {} paired raw gait feature packets (0x7e/0x7f) are stored in oura.db.",
            notes["real_step_packets_total"].as_u64().unwrap_or(0)
        ));
    }
    warnings.push(
        "Fitness VO2max is a non-exercise Jackson anthropometric estimate from profile age, sex, and weight (uses_ring_sensors = false)."
            .to_string(),
    );
    if let Some(cw) = clock["warnings"].as_array() {
        for w in cw {
            if let Some(s) = w.as_str() {
                warnings.push(s.to_string());
            }
        }
    }

    Ok(tool_ok(json!({
        "read_only": true,
        "serial": dev["serial"],
        "hardware_id": dev["hardware_id"],
        "firmware": dev["firmware"],
        "api_version": dev["api_version"],
        "battery_pct": dev["battery_pct"],
        "battery_v": dev["battery_v"],
        "battery_recorded": dev["battery_recorded"],
        "battery_recorded_hm": dev["battery_recorded_hm"],
        "battery_fresh_hours": dev["battery_fresh_hours"],
        "synced": dev["synced"],
        "synced_hm": dev["synced_hm"],
        "sync_fresh_hours": dev["fresh_hours"],
        "days_of_data": dev["days_of_data"],
        "observed_days": dev["observed_days"],
        "observed_coverage_days": dev["observed_coverage_days"],
        "nights_count": dev["nights"],
        "raw_events": dev["raw_events"],
        "decoded_events": dev["decoded_events"],
        "streams": dev["streams"],
        "event_counts": dev["event_counts"],
        "measuring": dev["measuring"],
        "insights": dev["insights"],
        "clock": clock,
        "accuracy_notes": notes,
        "active_warnings": warnings,
    })))
}

// ── Stdio Transport ───────────────────────────────────────────────────────────

/// Run `openhealth-mcp` over stdin/stdout (newline-delimited JSON-RPC 2.0).
pub fn run_stdio(cfg: McpConfig) -> Result<()> {
    let server = McpServer::new(cfg);
    let stdin = std::io::stdin();
    let stdout = std::io::stdout();
    let mut reader = stdin.lock();
    let mut writer = stdout.lock();
    let mut line = String::new();

    loop {
        line.clear();
        let n = reader.read_line(&mut line).context("reading MCP stdin")?;
        if n == 0 {
            break;
        }
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let resp = match serde_json::from_str::<Value>(trimmed) {
            Ok(val) => handle_jsonrpc_value(&server, &val),
            Err(e) => Some(rpc_err(Value::Null, -32700, format!("Parse error: {e}"))),
        };
        if let Some(resp_val) = resp {
            let encoded = serde_json::to_string(&resp_val)?;
            writeln!(writer, "{encoded}")?;
            writer.flush()?;
        }
    }
    Ok(())
}

// ── Streamable HTTP Transport (`--http <host:port>`) ──────────────────────────

fn http_header<'a>(req: &'a str, name: &str) -> Option<&'a str> {
    req.lines().skip(1).find_map(|l| {
        let (k, v) = l.split_once(':')?;
        k.trim().eq_ignore_ascii_case(name).then(|| v.trim())
    })
}

fn is_allowed_mcp_origin(origin: &str) -> bool {
    let o = origin.trim().to_ascii_lowercase();
    if o.is_empty() || o == "https://oura.pakbania.nyc" || o == "https://oura.pakbania.nyc:443" {
        return true;
    }
    for base in ["http://127.0.0.1", "http://localhost"] {
        if o == base {
            return true;
        }
        if let Some(port) = o.strip_prefix(base).and_then(|rest| rest.strip_prefix(':')) {
            if !port.is_empty() && port.bytes().all(|b| b.is_ascii_digit()) {
                return true;
            }
        }
    }
    false
}

fn validate_mcp_host_origin(head: &str, bound_addr: std::net::SocketAddr) -> bool {
    let Some(host_raw) = http_header(head, "host") else {
        return false;
    };
    let host = host_raw.to_ascii_lowercase();
    let port = bound_addr.port();
    let host_ok = host == format!("127.0.0.1:{port}")
        || host == format!("localhost:{port}")
        || host == bound_addr.to_string().to_ascii_lowercase()
        || host == "oura.pakbania.nyc"
        || host == "oura.pakbania.nyc:443"
        || std::env::var("OPENHEALTH_MCP_ALLOWED_HOSTS")
            .ok()
            .is_some_and(|env| {
                env.split(',')
                    .any(|h| !h.trim().is_empty() && h.trim().eq_ignore_ascii_case(&host))
            });
    if !host_ok {
        return false;
    }
    if let Some(origin) = http_header(head, "origin") {
        if !is_allowed_mcp_origin(origin) {
            return false;
        }
    }
    true
}

async fn read_http_request(sock: &mut TcpStream) -> Result<Vec<u8>> {
    let mut buf = Vec::with_capacity(8192);
    let mut chunk = [0u8; 16384];
    let mut want: Option<usize> = None;
    loop {
        if let Some(total) = want {
            if buf.len() >= total {
                buf.truncate(total);
                return Ok(buf);
            }
        }
        let n = tokio::time::timeout(HTTP_READ_TIMEOUT, sock.read(&mut chunk))
            .await
            .map_err(|_| anyhow!("HTTP request read timed out"))??;
        if n == 0 {
            if let Some(total) = want {
                if buf.len() < total {
                    return Err(anyhow!("truncated HTTP request body"));
                }
            }
            return Ok(buf);
        }
        let scan_from = buf.len().saturating_sub(3);
        buf.extend_from_slice(&chunk[..n]);
        if want.is_none() {
            if let Some(rel) = buf[scan_from..].windows(4).position(|w| w == b"\r\n\r\n") {
                let pos = scan_from + rel;
                let head = String::from_utf8_lossy(&buf[..pos]);
                if http_header(&head, "transfer-encoding").is_some() {
                    return Err(anyhow!("chunked transfer-encoding not supported"));
                }
                let cl_values: Vec<&str> = head
                    .lines()
                    .skip(1)
                    .filter_map(|l| {
                        let (k, v) = l.split_once(':')?;
                        k.trim().eq_ignore_ascii_case("content-length").then(|| v.trim())
                    })
                    .collect();
                if cl_values.len() > 1 {
                    return Err(anyhow!("duplicate Content-Length headers rejected"));
                }
                let len = match cl_values.first() {
                    Some(v) => v.parse::<usize>().map_err(|_| anyhow!("invalid Content-Length"))?,
                    None => 0,
                };
                let total = pos
                    .checked_add(4)
                    .and_then(|h| h.checked_add(len))
                    .ok_or_else(|| anyhow!("HTTP request too large"))?;
                if total > MAX_HTTP_MCP_BODY {
                    return Err(anyhow!("HTTP request exceeds 4 MB limit"));
                }
                want = Some(total);
            } else if buf.len() > 65_536 {
                return Err(anyhow!("HTTP headers too large"));
            }
        }
    }
}

async fn write_http_response(
    sock: &mut TcpStream,
    status: &str,
    content_type: Option<&str>,
    extra_headers: &[(&str, &str)],
    body: &[u8],
) -> Result<()> {
    let mut head = format!("HTTP/1.1 {status}\r\nContent-Length: {}\r\n", body.len());
    if let Some(ct) = content_type {
        head.push_str(&format!("Content-Type: {ct}\r\n"));
    }
    for (k, v) in extra_headers {
        head.push_str(&format!("{k}: {v}\r\n"));
    }
    head.push_str("Cache-Control: no-store\r\nConnection: close\r\n\r\n");
    sock.write_all(head.as_bytes()).await?;
    if !body.is_empty() {
        sock.write_all(body).await?;
    }
    Ok(())
}

fn verify_bearer_header(expected_token: Option<&str>, auth_header: Option<&str>) -> bool {
    let Some(expected) = expected_token.filter(|s| !s.is_empty()) else {
        return false;
    };
    let Some(raw) = auth_header else {
        return false;
    };
    let Some((scheme, rest)) = raw.trim().split_once(' ') else {
        return false;
    };
    if !scheme.eq_ignore_ascii_case("Bearer") {
        return false;
    }
    constant_time_eq(expected.as_bytes(), rest.trim().as_bytes())
}

async fn handle_http_connection(
    mut sock: TcpStream,
    server: Arc<McpServer>,
    bound_addr: std::net::SocketAddr,
) -> Result<()> {
    let raw = read_http_request(&mut sock).await?;
    if raw.is_empty() {
        return Ok(());
    }
    let Some(head_end) = raw.windows(4).position(|w| w == b"\r\n\r\n") else {
        return write_http_response(
            &mut sock,
            "400 Bad Request",
            Some("application/json"),
            &[],
            b"{\"error\":\"malformed HTTP headers\"}",
        )
        .await;
    };
    let head = String::from_utf8_lossy(&raw[..head_end]);
    let body = &raw[head_end + 4..];
    let first_line = head.lines().next().unwrap_or("");
    let mut parts = first_line.split_whitespace();
    let method = parts.next().unwrap_or("");
    let target = parts.next().unwrap_or("/");
    let path = target.split('?').next().unwrap_or(target);

    if method == "GET" && path == "/healthz" {
        let ok = serde_json::to_vec(&json!({
            "ok": true,
            "service": "openhealth-mcp",
            "read_only": true,
        }))?;
        return write_http_response(
            &mut sock,
            "200 OK",
            Some("application/json"),
            &[],
            &ok,
        )
        .await;
    }

    if path != "/mcp" {
        return write_http_response(
            &mut sock,
            "404 Not Found",
            Some("application/json"),
            &[],
            b"{\"error\":\"not found\"}",
        )
        .await;
    }

    if !validate_mcp_host_origin(&head, bound_addr) {
        return write_http_response(
            &mut sock,
            "403 Forbidden",
            Some("application/json"),
            &[],
            b"{\"error\":\"forbidden host or origin\"}",
        )
        .await;
    }

    if !server.cfg.insecure_no_auth
        && !verify_bearer_header(
            server.cfg.bearer_token.as_deref(),
            http_header(&head, "authorization"),
        )
    {
        return write_http_response(
            &mut sock,
            "401 Unauthorized",
            Some("application/json"),
            &[("WWW-Authenticate", "Bearer realm=\"openhealth-mcp\"")],
            b"{\"error\":\"unauthorized\"}",
        )
        .await;
    }

    match method {
        "OPTIONS" => {
            write_http_response(
                &mut sock,
                "204 No Content",
                None,
                &[("Allow", "POST, DELETE, OPTIONS")],
                b"",
            )
            .await
        }
        "DELETE" => write_http_response(&mut sock, "204 No Content", None, &[], b"").await,
        "GET" => {
            // Per MCP Streamable HTTP (2025-03-26), returning 405 Method Not Allowed on GET /mcp
            // cleanly informs clients that server-push SSE is unused and POST /mcp is active.
            write_http_response(
                &mut sock,
                "405 Method Not Allowed",
                Some("application/json"),
                &[("Allow", "POST, DELETE, OPTIONS")],
                b"{\"error\":\"use POST /mcp for JSON-RPC messages\"}",
            )
            .await
        }
        "POST" => {
            let parsed = match serde_json::from_slice::<Value>(body) {
                Ok(v) => v,
                Err(e) => {
                    let err_bytes =
                        serde_json::to_vec(&rpc_err(Value::Null, -32700, format!("Parse error: {e}")))?;
                    return write_http_response(
                        &mut sock,
                        "200 OK",
                        Some("application/json"),
                        &[],
                        &err_bytes,
                    )
                    .await;
                }
            };
            let srv = server.clone();
            let resp_opt =
                tokio::task::spawn_blocking(move || handle_jsonrpc_value(&srv, &parsed))
                    .await
                    .map_err(|e| anyhow!(e))?;
            match resp_opt {
                Some(resp_val) => {
                    let bytes = serde_json::to_vec(&resp_val)?;
                    write_http_response(
                        &mut sock,
                        "200 OK",
                        Some("application/json"),
                        &[],
                        &bytes,
                    )
                    .await
                }
                None => write_http_response(&mut sock, "202 Accepted", None, &[], b"").await,
            }
        }
        _ => {
            write_http_response(
                &mut sock,
                "405 Method Not Allowed",
                Some("application/json"),
                &[("Allow", "POST, DELETE, OPTIONS")],
                b"{\"error\":\"method not allowed\"}",
            )
            .await
        }
    }
}

/// Bind and serve Streamable HTTP MCP on `addr` (`<host:port>`).
pub async fn serve_http(addr: &str, cfg: McpConfig) -> Result<()> {
    let listener = TcpListener::bind(addr)
        .await
        .with_context(|| format!("binding MCP HTTP listener on {addr}"))?;
    serve_http_on_listener(listener, cfg).await
}

pub async fn serve_http_on_listener(listener: TcpListener, cfg: McpConfig) -> Result<()> {
    let bound = listener.local_addr()?;
    if !bound.ip().is_loopback() && cfg.bearer_token.is_none() && !cfg.insecure_no_auth {
        return Err(anyhow!(
            "refusing to bind non-loopback HTTP MCP ({bound}) without OPENHEALTH_MCP_TOKEN (pass --insecure-no-auth to override)"
        ));
    }
    eprintln!(
        "openhealth-mcp listening on http://{bound}/mcp (health: http://{bound}/healthz, auth_required={}, disk_read_only=true)",
        cfg.bearer_token.is_some()
    );
    let server = Arc::new(McpServer::new(cfg));
    let conn_limit = Arc::new(tokio::sync::Semaphore::new(16));
    loop {
        let (sock, _) = listener.accept().await?;
        let Ok(permit) = conn_limit.clone().try_acquire_owned() else {
            drop(sock);
            continue;
        };
        let srv = server.clone();
        tokio::spawn(async move {
            let _permit = permit;
            let _ = handle_http_connection(sock, srv, bound).await;
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use oura_store::storage::Store;

    fn gzip_stored(data: &[u8]) -> Vec<u8> {
        assert!(data.len() <= u16::MAX as usize);
        let mut crc: u32 = 0xffff_ffff;
        for &b in data {
            crc ^= u32::from(b);
            for _ in 0..8 {
                crc = if (crc & 1) != 0 {
                    (crc >> 1) ^ 0xedb8_8320
                } else {
                    crc >> 1
                };
            }
        }
        crc = !crc;
        let len = data.len() as u16;
        let nlen = !len;
        let mut out = Vec::with_capacity(data.len() + 23);
        out.extend_from_slice(&[0x1f, 0x8b, 0x08, 0x00, 0, 0, 0, 0, 0x00, 0x03]);
        out.push(0x01);
        out.extend_from_slice(&len.to_le_bytes());
        out.extend_from_slice(&nlen.to_le_bytes());
        out.extend_from_slice(data);
        out.extend_from_slice(&crc.to_le_bytes());
        out.extend_from_slice(&(data.len() as u32).to_le_bytes());
        out
    }

    fn build_fixture_workspace() -> (PathBuf, McpConfig) {
        let nonce = SystemTime::now()
            .duration_since(SystemTime::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("oura-mcp-test-{}-{nonce}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();

        // 1. Seed SQLite oura.db with device, time_sync, bedtime_period, hrv_event,
        //    sleep_temp_event, spo2_r_pi_event, activity_information, paired 0x7e/0x7f, battery.
        let db = dir.join("oura.db");
        {
            let _ = Store::open(&db).unwrap();
        }
        let conn = rusqlite::Connection::open(&db).unwrap();
        let anchor_unix = oura_summary::days_from_civil(2026, 12, 20) * 86_400;
        conn.execute(
            "INSERT INTO device (serial, hardware_id, firmware, api_version, mac, updated_unix)
             VALUES ('RING5TEST', 'gen5', '2.1.25', '2.1.0', 'AA:BB:CC:DD:EE:FF', ?1)",
            rusqlite::params![anchor_unix + 36_000],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO sync_state (serial, next_cursor, last_sync_unix) VALUES ('RING5TEST', 42, ?1)",
            rusqlite::params![anchor_unix + 36_000],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
             VALUES ('RING5TEST', 66, 'time_sync', 0, X'00000000', ?1, ?2)",
            rusqlite::params![format!("{{\"unix_time\":{anchor_unix}}}"), anchor_unix],
        )
        .unwrap();
        // 8-hour night: ds 10_000 .. 298_000 (inserted in monotonic ring_timestamp order)
        for i in 0..=96 {
            let ds = 10_000 + i * 3_000;
            conn.execute(
                "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
                 VALUES ('RING5TEST', 93, 'hrv_event', ?1, X'343C', '{\"hr_bpm\":[52],\"rmssd_ms\":[60],\"interval_min\":5}', ?2)",
                rusqlite::params![ds, anchor_unix + 35_000],
            )
            .unwrap();
            conn.execute(
                "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
                 VALUES ('RING5TEST', 71, 'motion_event', ?1, X'01000000', '{\"motion_seconds\":1}', ?2)",
                rusqlite::params![ds, anchor_unix + 35_000],
            )
            .unwrap();
            if i == 15 {
                conn.execute(
                    "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
                     VALUES ('RING5TEST', 117, 'sleep_temp_event', ?1, X'AC0D', '{\"temps_c\":[35.2,35.3]}', ?2)",
                    rusqlite::params![ds + 100, anchor_unix + 35_000],
                )
                .unwrap();
                conn.execute(
                    "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
                     VALUES ('RING5TEST', 139, 'spo2_r_pi_event', ?1, X'00200080', '{\"r\":[0.52,0.54],\"perfusion_index\":[0.02,0.02]}', ?2)",
                    rusqlite::params![ds + 200, anchor_unix + 35_000],
                )
                .unwrap();
            }
        }
        conn.execute(
            "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
             VALUES ('RING5TEST', 118, 'bedtime_period', 298000, X'10270000508C0400',
                     '{\"bedtime_start_ds\":10000,\"bedtime_end_ds\":298000,\"duration_hours\":8.0}', ?1)",
            rusqlite::params![anchor_unix + 35_000],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
             VALUES ('RING5TEST', 80, 'activity_information', 320000, X'000B2328',
                     '{\"state\":0,\"met\":[1.1,3.5,4.0]}', ?1)",
            rusqlite::params![anchor_unix + 35_500],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
             VALUES ('RING5TEST', 126, 'real_step_event_feature_1', 321000, ?1, '{\"_status\":\"part1_raw\"}', ?2)",
            rusqlite::params![vec![1u8; 14], anchor_unix + 35_500],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
             VALUES ('RING5TEST', 127, 'real_step_event_feature_2', 321001, ?1, '{\"_status\":\"part2_raw\"}', ?2)",
            rusqlite::params![vec![2u8; 14], anchor_unix + 35_500],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
             VALUES ('RING5TEST', 97, 'debug_data', 330000, X'2455', '{\"battery_pct\":85,\"voltage_mv\":4120}', ?1)",
            rusqlite::params![anchor_unix + 35_800],
        )
        .unwrap();
        drop(conn);

        // 2. Seed widgets_catalog.json
        let widgets_path = dir.join("widgets_catalog.json");
        std::fs::write(
            &widgets_path,
            serde_json::to_vec(&json!({
                "widgets": [
                    {
                        "id": "body:body_spo2_summary",
                        "title": "Nightly Blood Oxygen",
                        "domain": "body",
                        "plainSubtitle": "Overnight blood oxygen average from red and infrared light.",
                        "whatItMeans": "Tracks overnight peripheral oxygen saturation trends.",
                        "whatMovesIt": "Altitude, nasal congestion, and ring fit shift readings.",
                        "trustLevel": "uncalibrated",
                        "trustNote": "Uses Gen 4 quadratic coefficients over raw R-ratios.",
                        "formulaSummary": "105.2 - 5.1*R - 13.4*R^2 clamped to [85, 100]",
                        "citationKeys": ["Ohayon 2017"],
                        "opencloudPapers": ["Ohayon_2017.pdf"]
                    },
                    {
                        "id": "activity:activity_steps_tier",
                        "title": "Steps & Tier",
                        "domain": "activity",
                        "plainSubtitle": "Daily steps on the Tudor-Locke scale.",
                        "whatItMeans": "Requires step motion decoder over paired 0x7e/0x7f gait vectors.",
                        "whatMovesIt": "Walking and running bouts.",
                        "trustLevel": "estimate",
                        "citationKeys": [],
                        "opencloudPapers": []
                    }
                ]
            }))
            .unwrap(),
        )
        .unwrap();

        // 3. Seed papers-cache/index.json + a minimal valid PDF with uncompressed literal text
        let papers_dir = dir.join("papers-cache");
        std::fs::create_dir_all(&papers_dir).unwrap();
        std::fs::write(
            papers_dir.join("index.json"),
            serde_json::to_vec(&json!({
                "papers": [
                    {
                        "citation_key": "Ohayon 2017",
                        "title": "National Sleep Foundation sleep quality recommendations",
                        "year": 2017,
                        "oa_status": "PDF",
                        "filename": "Ohayon_2017.pdf"
                    }
                ]
            }))
            .unwrap(),
        )
        .unwrap();
        // Minimal valid 1-page PDF readable by both `pdftotext` and pure-Rust fallback!
        let stream = b"BT /F1 12 Tf 72 720 Td (Sleep efficiency at or above 85 percent is appropriate for healthy adults.) Tj ET";
        let mut pdf = Vec::new();
        pdf.extend_from_slice(b"%PDF-1.4\n");
        let off1 = pdf.len();
        pdf.extend_from_slice(b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        let off2 = pdf.len();
        pdf.extend_from_slice(b"2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
        let off3 = pdf.len();
        pdf.extend_from_slice(b"3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n");
        let off4 = pdf.len();
        pdf.extend_from_slice(
            format!("4 0 obj\n<< /Length {} >>\nstream\n", stream.len()).as_bytes(),
        );
        pdf.extend_from_slice(stream);
        pdf.extend_from_slice(b"\nendstream\nendobj\n");
        let off5 = pdf.len();
        pdf.extend_from_slice(b"5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n");
        let xref_off = pdf.len();
        pdf.extend_from_slice(b"xref\n0 6\n0000000000 65535 f \n");
        for off in [off1, off2, off3, off4, off5] {
            pdf.extend_from_slice(format!("{off:010} 00000 n \n").as_bytes());
        }
        pdf.extend_from_slice(
            format!("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n{xref_off}\n%%EOF\n")
                .as_bytes(),
        );
        std::fs::write(papers_dir.join("Ohayon_2017.pdf"), &pdf).unwrap();

        // 4. Seed DNA .vcf.gz
        let dna_dir = dir.join("dna");
        std::fs::create_dir_all(&dna_dir).unwrap();
        let vcf_body = "##fileformat=VCFv4.2\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\tFORMAT\tSAMPLE\n\
4\t55435202\trs1801260\tA\tG\t.\tPASS\t.\tGT\t0/1\n\
19\t44908684\trs429358\tT\tC\t.\tPASS\t.\tGT\t0/0\n";
        std::fs::write(
            dna_dir.join("sample.snp-indel.vcf.gz"),
            gzip_stored(vcf_body.as_bytes()),
        )
        .unwrap();

        let cfg = McpConfig {
            db,
            tz: TimeZoneSpec::utc(),
            widgets_catalog: widgets_path,
            papers_dir,
            dna_files_dir: Some(dna_dir),
            dna_catalog_path: None,
            bearer_token: Some("unit-test-token-placeholder".to_string()),
            insecure_no_auth: false,
        };
        (dir, cfg)
    }

    #[test]
    fn mcp_handshake_tools_list_and_all_nine_tools_execute_read_only() {
        let (dir, cfg) = build_fixture_workspace();
        let server = McpServer::new(cfg.clone());

        // 1. initialize (2024-11-05 & 2025-03-26)
        let init = handle_jsonrpc_value(
            &server,
            &json!({
                "jsonrpc": "2.0",
                "id": 1,
                "method": "initialize",
                "params": { "protocolVersion": "2024-11-05", "capabilities": {}, "clientInfo": { "name": "hermes", "version": "0.23.6" } }
            }),
        )
        .unwrap();
        assert_eq!(init["result"]["protocolVersion"], "2024-11-05");
        assert_eq!(init["result"]["serverInfo"]["name"], "openhealth-mcp");

        // 2. notifications/initialized returns None (no response on stdio, 202 on HTTP)
        assert!(handle_jsonrpc_value(
            &server,
            &json!({ "jsonrpc": "2.0", "method": "notifications/initialized" })
        )
        .is_none());

        // 3. tools/list returns all 9 read-only tools
        let list = handle_jsonrpc_value(
            &server,
            &json!({ "jsonrpc": "2.0", "id": 2, "method": "tools/list" }),
        )
        .unwrap();
        let tools = list["result"]["tools"].as_array().unwrap();
        assert_eq!(tools.len(), 10);

        let call = |name: &str, arguments: Value| -> Value {
            let resp = handle_jsonrpc_value(
                &server,
                &json!({
                    "jsonrpc": "2.0",
                    "id": 99,
                    "method": "tools/call",
                    "params": { "name": name, "arguments": arguments }
                }),
            )
            .unwrap();
            assert_eq!(resp["result"]["isError"], false, "tool {name} errored: {resp}");
            resp["result"]["structuredContent"].clone()
        };

        // Tool 1: list_widgets
        let wlist = call("list_widgets", json!({ "domain": "body" }));
        assert_eq!(wlist["count"], 1);
        assert_eq!(wlist["widgets"][0]["id"], "body:body_spo2_summary");

        // Tool 2: get_widget_snapshot
        let wsnap = call(
            "get_widget_snapshot",
            json!({ "widget_id": "body:body_spo2_summary", "days": 30 }),
        );
        assert_eq!(wsnap["trustLevel"], "uncalibrated");
        assert_eq!(wsnap["opencloud_papers"][0]["local_available"], true);
        assert_eq!(
            wsnap["opencloud_papers"][0]["opencloud_path"],
            "Documents/OpenHealth-Papers/Ohayon_2017.pdf"
        );
        assert!(wsnap["live_data"]["latest"].as_f64().is_some());

        // Tool 3: get_sleep_nights
        let nights = call("get_sleep_nights", json!({ "days": 14 }));
        assert_eq!(nights["episode_count"], 1);
        assert!(nights["spo2_calibration_warning"].as_str().is_some());

        // Tool 4: get_activity_daily
        let act = call("get_activity_daily", json!({ "days": 14, "include_profile": true }));
        assert_eq!(act["recorded_days"], 1);
        assert_eq!(act["daily"][0]["steps_verified"], false);
        assert!(act["daily"][0]["steps"].is_null());
        assert_eq!(act["daily"][0]["real_step_packets"], 1);

        // Tool 5: get_vitals_series
        for m in ["hrv", "rhr", "spo2", "temp", "hourly_hr", "battery"] {
            let vs = call("get_vitals_series", json!({ "metric": m, "days": 14 }));
            assert_eq!(vs["metric"], m);
        }

        // Tool 6: get_dna_panels (including raw rsID lookup)
        let dna = call(
            "get_dna_panels",
            json!({ "rsid": "rs1801260", "include_genotypes": true }),
        );
        assert_eq!(dna["rsid_lookup"]["found_in_vcf"], true);
        assert_eq!(dna["traits"][0]["genotype"], "AG");
        let dna_redacted = call(
            "get_dna_panels",
            json!({ "rsid": "rs1801260", "include_genotypes": false }),
        );
        assert!(dna_redacted["traits"][0]["genotype"].is_null());

        // Tool 7: list_papers
        let papers = call("list_papers", json!({ "only_downloaded": true }));
        assert_eq!(papers["count"], 1);
        assert_eq!(
            papers["papers"][0]["cited_by_widgets"],
            json!(["body:body_spo2_summary"])
        );

        // Tool 8: read_paper_excerpt (first uncached, second from text-cache!)
        let ex1 = call(
            "read_paper_excerpt",
            json!({ "filename_or_key": "Ohayon 2017", "query": "efficiency" }),
        );
        assert_eq!(ex1["cached"], false);
        assert!(ex1["excerpts"][0]["text"]
            .as_str()
            .unwrap()
            .contains("85 percent"));
        let ex2 = call(
            "read_paper_excerpt",
            json!({ "filename_or_key": "Ohayon_2017.pdf", "query": "efficiency" }),
        );
        assert_eq!(ex2["cached"], true, "repeat query must hit in-memory LRU cache");
        assert!(!server.cfg.papers_dir.join("text-cache").exists(), "MCP must not write text-cache/ to disk");
        assert!(!verify_bearer_header(None, None), "missing token must fail closed");
        assert!(!verify_bearer_header(Some(""), Some("Bearer ")), "blank token must fail closed");
        let bio = call("get_intraday_biometrics", json!({ "metrics": ["hr", "met"], "resolution": "auto" }));
        assert!(bio.get("series").is_some(), "get_intraday_biometrics must return series: {bio}");

        // Tool 9: get_device_and_accuracy_status
        let dev = call("get_device_and_accuracy_status", json!({}));
        assert_eq!(dev["serial"], "RING5TEST");
        assert_eq!(dev["battery_pct"], 85);
        assert!(!dev["active_warnings"].as_array().unwrap().is_empty());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn mcp_streamable_http_enforces_bearer_token_and_serves_200_and_202() {
        let (dir, cfg) = build_fixture_workspace();
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server_task = tokio::spawn(async move {
            let _ = serve_http_on_listener(listener, cfg).await;
        });

        let base = format!("http://{addr}");
        let res = tokio::task::spawn_blocking(move || {
            // 1. GET /healthz -> 200 OK without auth
            let hz = ureq::get(&format!("{base}/healthz")).call().unwrap();
            assert_eq!(hz.status(), 200);

            // 2. POST /mcp without token -> 401 Unauthorized
            let unauth = ureq::post(&format!("{base}/mcp"))
                .set("Content-Type", "application/json")
                .send_string(r#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#);
            match unauth {
                Err(ureq::Error::Status(401, _)) => {}
                other => panic!("expected 401 Unauthorized, got {other:?}"),
            }

            // 3. POST /mcp with wrong token -> 401 Unauthorized
            let wrong = ureq::post(&format!("{base}/mcp"))
                .set("Authorization", "Bearer wrong-token")
                .set("Content-Type", "application/json")
                .send_string(r#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#);
            assert!(matches!(wrong, Err(ureq::Error::Status(401, _))));

            // 4. POST /mcp notification with valid token -> 202 Accepted
            let notif = ureq::post(&format!("{base}/mcp"))
                .set("Authorization", "Bearer unit-test-token-placeholder")
                .set("Content-Type", "application/json")
                .send_string(r#"{"jsonrpc":"2.0","method":"notifications/initialized"}"#)
                .unwrap();
            assert_eq!(notif.status(), 202);

            // 5. POST /mcp tools/list with valid token -> 200 OK JSON-RPC
            let ok = ureq::post(&format!("{base}/mcp"))
                .set("Authorization", "Bearer unit-test-token-placeholder")
                .set("Content-Type", "application/json")
                .send_string(r#"{"jsonrpc":"2.0","id":7,"method":"tools/list"}"#)
                .unwrap();
            assert_eq!(ok.status(), 200);
            let body: Value = serde_json::from_reader(ok.into_reader()).unwrap();
            assert_eq!(body["id"], 7);
            assert_eq!(body["result"]["tools"].as_array().unwrap().len(), 10);
        })
        .await;

        server_task.abort();
        let _ = std::fs::remove_dir_all(&dir);
        res.unwrap();
    }

    #[test]
    fn validate_mcp_host_origin_blocks_prefix_spoofs() {
        let bound: std::net::SocketAddr = "127.0.0.1:8091".parse().unwrap();
        let req = |origin: Option<&str>| match origin {
            Some(o) => format!("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:8091\r\nOrigin: {o}\r\n\r\n"),
            None => "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:8091\r\n\r\n".to_string(),
        };

        assert!(validate_mcp_host_origin(&req(None), bound));
        assert!(validate_mcp_host_origin(&req(Some("https://oura.pakbania.nyc")), bound));
        assert!(validate_mcp_host_origin(&req(Some("http://127.0.0.1:8090")), bound));
        assert!(validate_mcp_host_origin(&req(Some("http://localhost:3000")), bound));

        assert!(!validate_mcp_host_origin(&req(Some("https://oura.pakbania.nyc.evil.com")), bound));
        assert!(!validate_mcp_host_origin(&req(Some("https://oura.pakbania.nyc@evil.com")), bound));
        assert!(!validate_mcp_host_origin(&req(Some("http://localhost.evil.com")), bound));
        assert!(!validate_mcp_host_origin(&req(Some("http://127.0.0.1.evil.com")), bound));
        assert!(!validate_mcp_host_origin(&req(Some("http://127.0.0.1:8090/evil")), bound));
    }
}
