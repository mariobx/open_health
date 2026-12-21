//! `oura dashboard` — a local web health dashboard following
//! `notes/dashboard-v2-brainstorm.md`.
//!
//! Rust owns the DB + every non-model calculation (per-night HRV/RHR/skin-temp,
//! SpO2 % via Oura's calibration, device/data-health, baselines + deltas, the
//! digest) and the HTTP server. The torch models (sleep hypnogram, activity, CVA)
//! run through the Python runners, shelled out exactly like `oura sessions`. All
//! data stays on this machine.

use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, SystemTime};

use anyhow::{anyhow, Context, Result};
use serde_json::{json, Value};
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

use oura_summary::{
    bedtime_overrides_path, feature_modes_path, profile_path, write_bedtime_override, ModelInputs,
    ModelOutputs, ModelRunner,
};
// Re-exported so `dashboard::Demographics` (main.rs) and the profile/feature
// handlers keep working after the summary logic moved into `oura-summary`.
pub use oura_summary::{read_profile, write_feature_mode, write_profile, Demographics};

const INDEX_HTML: &str = include_str!("../../../dashboard/web/index.html");
const STYLES_CSS: &str = include_str!("../../../dashboard/web/styles.css");
const APP_JS: &str = include_str!("../../../dashboard/web/app.js");
const DNA_HTML: &str = include_str!("../../../dashboard/web/dna.html");
const DNA_JS: &str = include_str!("../../../dashboard/web/dna.js");
const DNA_CSS: &str = include_str!("../../../dashboard/web/dna.css");
const BLOOD_HTML: &str = include_str!("../../../dashboard/web/blood.html");
const BLOOD_JS: &str = include_str!("../../../dashboard/web/blood.js");
const BLOOD_CSS: &str = include_str!("../../../dashboard/web/blood.css");

fn read_ring_key(path: Option<&Path>) -> Result<String> {
    let path = path.ok_or_else(|| anyhow!("dashboard was started without --key-file"))?;
    let key = std::fs::read_to_string(path)
        .with_context(|| format!("reading key file {}", path.display()))?;
    validate_ring_key(&key)
}

fn write_ring_key(path: Option<&Path>, key: &str) -> Result<String> {
    let path = path.ok_or_else(|| anyhow!("dashboard was started without --key-file"))?;
    let key = validate_ring_key(key)?;
    std::fs::write(path, format!("{key}\n"))
        .with_context(|| format!("writing key file {}", path.display()))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o600));
    }
    Ok(key)
}

fn validate_ring_key(key: &str) -> Result<String> {
    let key = key.trim();
    if key.len() != 32 || !key.as_bytes().iter().all(u8::is_ascii_hexdigit) {
        return Err(anyhow!("auth key must be exactly 16 bytes of hex"));
    }
    Ok(key.to_ascii_lowercase())
}

// ── python model orchestration (shared with `oura sessions` via `pyrunner`) ────
fn repo_root() -> Option<PathBuf> {
    crate::pyrunner::repo_root(Path::new("tools/run_activity_model.py"))
}

fn python_bin(root: &Path) -> PathBuf {
    crate::pyrunner::venv_python(root)
}

/// Bound model subprocesses and drain stdout concurrently (large results must not
/// fill the pipe while the parent waits). A stalled runner is killed and reaped.
fn model_output(
    mut command: Command,
    input: Option<&[u8]>,
    timeout: std::time::Duration,
) -> Option<Value> {
    use std::io::{Read, Write};
    command
        .stdin(if input.is_some() {
            Stdio::piped()
        } else {
            Stdio::null()
        })
        .stdout(Stdio::piped())
        .stderr(Stdio::null());
    let mut child = command.spawn().ok()?;
    let stdout = child.stdout.take()?;
    let reader = std::thread::spawn(move || {
        let mut bytes = Vec::new();
        stdout
            .take(32 * 1024 * 1024)
            .read_to_end(&mut bytes)
            .map(|_| bytes)
    });
    if let Some(input) = input {
        if child
            .stdin
            .take()
            .and_then(|mut pipe| pipe.write_all(input).ok())
            .is_none()
        {
            let _ = child.kill();
            let _ = child.wait();
            let _ = reader.join();
            return None;
        }
    }
    let started = std::time::Instant::now();
    let status = loop {
        match child.try_wait() {
            Ok(Some(status)) => break Some(status),
            Ok(None) if started.elapsed() < timeout => {
                std::thread::sleep(std::time::Duration::from_millis(20))
            }
            _ => {
                tracing::warn!("model runner timed out or could not be monitored");
                let _ = child.kill();
                let _ = child.wait();
                break None;
            }
        }
    };
    let bytes = reader.join().ok()?.ok()?;
    if !status?.success() {
        return None;
    }
    serde_json::from_slice(&bytes).ok()
}

fn run_py_json(root: &Path, py: &Path, script: &str, args: &[String]) -> Option<Value> {
    run_py_json_stdin_optional(root, py, script, args, None)
}

fn run_py_json_stdin(
    root: &Path,
    py: &Path,
    script: &str,
    args: &[String],
    input: &[u8],
) -> Option<Value> {
    run_py_json_stdin_optional(root, py, script, args, Some(input))
}

fn run_py_json_stdin_optional(
    root: &Path,
    py: &Path,
    script: &str,
    args: &[String],
    input: Option<&[u8]>,
) -> Option<Value> {
    let mut command = Command::new(py);
    command.current_dir(root).arg(root.join(script)).args(args);
    model_output(command, input, std::time::Duration::from_secs(180))
}

/// The web dashboard's [`ModelRunner`]: shells out to the Python torch runners,
/// exactly as before, and falls back to Rust signal-based sleep staging when the
/// Python environment or private `.pt` model file is unavailable on a user's PC.
struct PythonRunner;
impl ModelRunner for PythonRunner {
    fn run(&self, input: ModelInputs) -> ModelOutputs {
        let ModelInputs {
            db,
            tz,
            demo,
            sleep_ranges,
        } = input;
        let root = repo_root();
        let py = root.as_deref().map(python_bin);
        let sleep_stdin = serde_json::to_vec(sleep_ranges).unwrap_or_default();
        let sleep_args = vec![
            db.display().to_string(),
            tz.to_string(),
            "--json".into(),
            "--batch".into(),
        ];
        let cva_args = vec![
            db.display().to_string(),
            "--json".into(),
            "--sex".into(),
            demo.sex.to_string(),
            "--age".into(),
            demo.age.to_string(),
            "--height".into(),
            demo.height_m.to_string(),
            "--weight".into(),
            demo.weight_kg.to_string(),
            "--ring".into(),
            demo.ring_size.to_string(),
        ];
        let act_args = vec![
            db.display().to_string(),
            "--tz".into(),
            tz.to_string(),
            "--json".into(),
        ];
        let illness_args = vec![db.display().to_string(), tz.to_string(), "--json".into()];

        let (mut sleep_batch, cva, activity, illness) = match (root.as_deref(), py.as_deref()) {
            (Some(r), Some(p)) => std::thread::scope(|s| {
                let sh = s.spawn(|| {
                    run_py_json_stdin(r, p, "tools/run_sleep_model.py", &sleep_args, &sleep_stdin)
                });
                let ch = s.spawn(|| run_py_json(r, p, "tools/run_cva_model.py", &cva_args));
                let ah = s.spawn(|| run_py_json(r, p, "tools/run_activity_model.py", &act_args));
                let ih = s.spawn(|| run_py_json(r, p, "tools/run_illness_model.py", &illness_args));
                (
                    sh.join().ok().flatten(),
                    ch.join().ok().flatten(),
                    ah.join().ok().flatten(),
                    ih.join().ok().flatten(),
                )
            }),
            _ => (None, None, None, None),
        };
        if sleep_batch_needs_fallback(sleep_batch.as_ref(), sleep_ranges.len())
            && !sleep_ranges.is_empty()
        {
            let signals = oura_summary::stage_nights_from_signals(db, sleep_ranges);
            sleep_batch = merge_sleep_fallback(sleep_batch, signals);
        }
        ModelOutputs {
            sleep_batch,
            cva,
            activity,
            illness,
        }
    }
}

/// Whether the Python sleep batch must be topped up from the signal estimator.
///
/// `run_sleep_model.py --batch` returns one entry per sleep range, in order: a staged
/// dict, or `null` for a window it couldn't stage (no torch/models, or NSSA inputs
/// missing), still exiting 0. A top-up is needed when the batch is missing, the wrong
/// length (the per-range contract was broken), or carries any null night. Kept beside
/// [`merge_sleep_fallback`] so the "when to fall back" and the "what to replace" stay
/// in agreement — this predicate is the line whose all-or-nothing form was the bug.
fn sleep_batch_needs_fallback(batch: Option<&Value>, range_count: usize) -> bool {
    match batch.and_then(|v| v.as_array()) {
        None => true,
        Some(a) => a.len() != range_count || a.iter().any(Value::is_null),
    }
}

/// Fill the Python sleep batch's missing per-night entries with the signal-derived
/// fallback. `signals` is authoritative on night count and order (exactly one entry
/// per sleep range), so the merged result has one entry per range: the Python staging
/// where present, otherwise the signal estimate.
///
/// A Python `null` (window the model couldn't stage) is replaced by its signal
/// estimate — otherwise the night keeps its physiology but shows no sleep at all.
/// Nights Python staged are preserved. A Python entry with no signal counterpart
/// (length mismatch — not expected from the current producer) is dropped, since
/// without a range it cannot be mapped onto a night anyway; a missing Python entry is
/// simply the signal estimate. If signals are unavailable, the Python batch is
/// returned untouched.
fn merge_sleep_fallback(python: Option<Value>, signals: Option<Value>) -> Option<Value> {
    let Some(Value::Array(sig)) = signals else {
        return python;
    };
    let py = match python {
        Some(Value::Array(py)) => py,
        _ => Vec::new(),
    };
    let merged = sig
        .into_iter()
        .enumerate()
        .map(|(i, s)| match py.get(i) {
            Some(p) if !p.is_null() => p.clone(),
            _ => s,
        })
        .collect();
    Some(Value::Array(merged))
}

/// `build_summary` for the web dashboard — runs the models via Python.
fn build_summary(db: &Path, tz: f64) -> Result<Value> {
    oura_summary::build_summary(db, tz, &PythonRunner)
}

// ── summary cache ─────────────────────────────────────────────────────────────
// build_summary spawns torch subprocesses (~seconds); without a cache every page
// load re-pays that. We memoise the last result and reuse it until the inputs
// change — the DB (a sync appends events) or profile.json (an edit changes the CVA
// inputs / weight-based kcal). Both are cheap mtime stats, so a sync or profile
// edit transparently invalidates the cache with no explicit wiring.
struct SummaryCache {
    db: PathBuf,
    tz: f64,
    token: CacheToken, // (db, profile.json, feature_modes.json, bedtime_overrides.json) mtimes
    value: Arc<Value>,
}

type CacheToken = (
    Option<SystemTime>,
    Option<SystemTime>,
    Option<SystemTime>,
    Option<SystemTime>,
    i64,
);

/// mtimes of every input the summary depends on plus the store decoder version — any
/// change rebuilds it. Covers a sync (oura.db), a profile edit (profile.json), a
/// feature toggle (feature_modes.json), a manual bedtime adjustment
/// (bedtime_overrides.json), and historical decode migrations.
fn summary_token(db: &Path) -> CacheToken {
    (
        mtime(db),
        mtime(&profile_path(db)),
        mtime(&feature_modes_path(db)),
        mtime(&bedtime_overrides_path(db)),
        oura_store::storage::DECODER_VERSION,
    )
}

fn summary_cache() -> &'static Mutex<Option<SummaryCache>> {
    static C: OnceLock<Mutex<Option<SummaryCache>>> = OnceLock::new();
    C.get_or_init(|| Mutex::new(None))
}

fn mtime(p: &Path) -> Option<SystemTime> {
    std::fs::metadata(p).and_then(|m| m.modified()).ok()
}

/// Cached `build_summary`: recompute only when oura.db, profile.json, or
/// feature_modes.json changes.
fn cached_summary(db: &Path, tz: f64) -> Result<Arc<Value>> {
    let _ = oura_store::storage::Store::migrate_if_writable(db);
    let token = summary_token(db);
    if let Some(c) = summary_cache().lock().unwrap().as_ref() {
        if c.db == db && c.tz == tz && c.token == token {
            return Ok(c.value.clone());
        }
    }
    // build outside the lock so concurrent first-loads don't serialise on it
    let value = Arc::new(build_summary(db, tz)?);
    // re-stat the inputs: if any changed while we were building (e.g. a sync landed),
    // the result may predate that change — don't cache it, so the next request
    // rebuilds against the new state instead of serving stale data.
    let token_after = summary_token(db);
    if token_after == token {
        let mut guard = summary_cache().lock().unwrap();
        // don't clobber a fresher entry a concurrent build already stored (compare
        // the DB mtime, which a sync advances)
        let newer_exists = guard
            .as_ref()
            .is_some_and(|c| c.db == db && c.tz == tz && c.token.0 > token.0);
        if !newer_exists {
            *guard = Some(SummaryCache {
                db: db.to_path_buf(),
                tz,
                token,
                value: value.clone(),
            });
        }
    }
    Ok(value)
}

pub async fn serve(
    bind: String,
    port: u16,
    allowed_hosts: Vec<String>,
    db: PathBuf,
    tz: f64,
    name: String,
    key_file: Option<PathBuf>,
    seed: Demographics,
) -> Result<()> {
    // seed profile.json from the CLI demographics on first run; afterwards the
    // file is the editable source of truth.
    if !profile_path(&db).exists() {
        let _ = write_profile(&db, &seed.to_json());
    }
    let allowed = Arc::new(allowed_hosts);
    let mut addrs: Vec<String> = bind
        .split(',')
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();
    if addrs.is_empty() {
        addrs.push("127.0.0.1".to_string());
    }
    let primary = addrs.remove(0);

    // Spawn resilient listeners for secondary interfaces (e.g. Tailscale IP after boot)
    for extra_ip in addrs {
        let (db, name, key_file, allowed) = (db.clone(), name.clone(), key_file.clone(), allowed.clone());
        tokio::spawn(async move {
            loop {
                match TcpListener::bind((extra_ip.as_str(), port)).await {
                    Ok(listener) => {
                        println!("open_oura dashboard listening on http://{extra_ip}:{port}");
                        loop {
                            match listener.accept().await {
                                Ok((sock, _)) => {
                                    let (db, name, key_file, allowed) =
                                        (db.clone(), name.clone(), key_file.clone(), allowed.clone());
                                    tokio::spawn(async move {
                                        let _ = handle(sock, port, allowed, db, tz, name, key_file).await;
                                    });
                                }
                                Err(e) => {
                                    eprintln!("accept error on {extra_ip}:{port}: {e}");
                                    tokio::time::sleep(std::time::Duration::from_millis(200)).await;
                                }
                            }
                        }
                    }
                    Err(e) => {
                        eprintln!("waiting to bind {extra_ip}:{port}: {e}");
                        tokio::time::sleep(std::time::Duration::from_secs(2)).await;
                    }
                }
            }
        });
    }

    let listener = TcpListener::bind((primary.as_str(), port))
        .await
        .context("binding port")?;
    println!("open_oura dashboard running — open http://{primary}:{port} in your browser");
    loop {
        let (sock, _) = listener.accept().await?;
        let (db, name, key_file, allowed) = (db.clone(), name.clone(), key_file.clone(), allowed.clone());
        tokio::spawn(async move {
            let _ = handle(sock, port, allowed, db, tz, name, key_file).await;
        });
    }
}

/// Serve a web asset: prefer the on-disk file under `dashboard/web/` (so the UI
/// can be edited and refreshed without recompiling) and fall back to the copy
/// embedded at build time.
fn asset(name: &str, embedded: &'static str) -> Vec<u8> {
    if let Some(root) = repo_root() {
        if let Ok(bytes) = std::fs::read(root.join("dashboard/web").join(name)) {
            return bytes;
        }
    }
    embedded.as_bytes().to_vec()
}

/// Look up a `key` in a `a=b&c=d` query string, percent-decoding the value.
fn query_param(query: &str, key: &str) -> Option<String> {
    query.split('&').find_map(|pair| {
        let (k, v) = pair.split_once('=')?;
        (k == key).then(|| percent_decode(v))
    })
}

/// Minimal application/x-www-form-urlencoded decode: `%XX` escapes and `+` → space.
fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b'%' if i + 2 < bytes.len() => {
                let hex = |c: u8| (c as char).to_digit(16);
                match (hex(bytes[i + 1]), hex(bytes[i + 2])) {
                    (Some(h), Some(l)) => {
                        out.push((h * 16 + l) as u8);
                        i += 3;
                    }
                    _ => {
                        out.push(b'%');
                        i += 1;
                    }
                }
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn header<'a>(req: &'a str, name: &str) -> Option<&'a str> {
    req.lines().find_map(|l| {
        let (k, v) = l.split_once(':')?;
        k.trim().eq_ignore_ascii_case(name).then(|| v.trim())
    })
}

async fn write_resp(sock: &mut TcpStream, status: &str, ctype: &str, body: &[u8]) -> Result<()> {
    let head = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {ctype}\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
        body.len()
    );
    sock.write_all(head.as_bytes()).await?;
    sock.write_all(body).await?;
    Ok(())
}

async fn json_resp(sock: &mut TcpStream, v: &Value) -> Result<()> {
    write_resp(
        sock,
        "200 OK",
        "application/json",
        serde_json::to_vec(v)?.as_slice(),
    )
    .await
}

/// Largest request (headers + body) the dashboard accepts.
const MAX_REQUEST: usize = 1 << 20;
const MAX_DB_UPLOAD: usize = 128 << 20;
const READ_TIMEOUT: Duration = Duration::from_secs(15);
const DB_UPLOAD_TIMEOUT: Duration = Duration::from_secs(60);

/// Read one HTTP request: keep reading until the header block ends, then until
/// `Content-Length` body bytes have arrived. A browser `fetch` POST often sends the
/// headers and the JSON body in separate TCP segments, so a single `read` can miss
/// the body entirely (→ "EOF while parsing a value").
async fn read_request(sock: &mut TcpStream) -> Result<Vec<u8>> {
    let mut buf = Vec::with_capacity(8192);
    let mut chunk = [0u8; 32768];
    let mut want: Option<usize> = None; // total bytes = header end + Content-Length
    let mut limit: usize = MAX_REQUEST;
    let mut timeout = READ_TIMEOUT;
    loop {
        if let Some(total) = want {
            if buf.len() >= total {
                buf.truncate(total);
                return Ok(buf);
            }
        }
        let n = tokio::time::timeout(timeout, sock.read(&mut chunk))
            .await
            .map_err(|_| anyhow!("request read timed out"))??;
        if n == 0 {
            if let Some(total) = want {
                if buf.len() < total {
                    return Err(anyhow!("truncated request body"));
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
                let first_line = head.lines().next().unwrap_or("");
                let mut parts = first_line.split_whitespace();
                let m = parts.next().unwrap_or("");
                let t = parts.next().unwrap_or("");
                let p_only = t.split('?').next().unwrap_or(t);
                if m == "POST" && p_only == "/api/db/import" {
                    limit = MAX_DB_UPLOAD;
                    timeout = DB_UPLOAD_TIMEOUT;
                }
                let len = header(&head, "content-length")
                    .and_then(|v| v.parse::<usize>().ok())
                    .unwrap_or(0);
                let total = pos
                    .checked_add(4)
                    .and_then(|h| h.checked_add(len))
                    .ok_or_else(|| anyhow!("request too large"))?;
                if total > limit {
                    return Err(anyhow!("request too large"));
                }
                want = Some(total);
            } else if buf.len() > MAX_REQUEST {
                return Err(anyhow!("request headers too large"));
            }
        } else if buf.len() > limit {
            return Err(anyhow!("request too large"));
        }
    }
}

async fn handle(
    mut sock: TcpStream,
    port: u16,
    allowed_hosts: Arc<Vec<String>>,
    db: PathBuf,
    tz: f64,
    name: String,
    key_file: Option<PathBuf>,
) -> Result<()> {
    let raw = read_request(&mut sock).await?;
    let head_end = raw.windows(4).position(|w| w == b"\r\n\r\n");
    let head_bytes = head_end.map(|p| &raw[..p]).unwrap_or(&raw[..]);
    let raw_body: &[u8] = head_end.map(|p| &raw[p + 4..]).unwrap_or(&[]);
    let req = String::from_utf8_lossy(head_bytes);
    let method = req.split_whitespace().next().unwrap_or("GET");
    let target = req.split_whitespace().nth(1).unwrap_or("/");
    // route on the path only — a query string (e.g. cache-buster) must not 404 the API
    let path = target.split('?').next().unwrap_or(target);
    let query = target.split_once('?').map(|(_, q)| q).unwrap_or("");
    let body_owned = if method == "POST" && path == "/api/db/import" {
        String::new()
    } else {
        String::from_utf8_lossy(raw_body).into_owned()
    };
    let body = body_owned.as_str();

    // DNS-rebind guard: loopback + explicitly allowlisted reverse-proxy hosts only.
    let host_ok = header(&req, "host").is_some_and(|h| {
        let h_low = h.to_ascii_lowercase();
        h_low == format!("127.0.0.1:{port}")
            || h_low == format!("localhost:{port}")
            || allowed_hosts.iter().any(|a| a == &h_low)
    });
    if !host_ok {
        return write_resp(&mut sock, "403 Forbidden", "text/plain", b"forbidden").await;
    }
    // vendored SVG icons (Phosphor), served from disk
    if path.starts_with("/icons/") && path.ends_with(".svg") && !path.contains("..") {
        if let Some(root) = repo_root() {
            if let Ok(bytes) = std::fs::read(
                root.join("dashboard/web")
                    .join(path.trim_start_matches('/')),
            ) {
                return write_resp(&mut sock, "200 OK", "image/svg+xml", &bytes).await;
            }
        }
        return write_resp(&mut sock, "404 Not Found", "text/plain", b"not found").await;
    }

    // CSRF guard for mutating/action endpoints: a same-origin fetch can set this
    // header; an <img>/<form> or cross-origin fetch cannot (CORS preflight we never approve).
    // GET /api/ring-key is guarded too — it discloses the ring auth key, so only the
    // dashboard's own same-origin page (which sets the header) may read it.
    let csrf_ok = header(&req, "x-oura-dash").is_some();
    let forbid = matches!(
        (method, path),
        ("POST", "/api/profile")
            | ("POST", "/api/research-marker")
            | ("POST", "/api/bedtime")
            | ("POST", "/api/sync")
            | ("POST", "/api/live-hr")
            | ("POST", "/api/feature")
            | ("POST", "/api/ring-key")
            | ("GET", "/api/ring-key")
            | ("POST", "/api/dna/fetch")
            | ("POST", "/api/blood/import-dir")
            | ("POST", "/api/blood/import")
            | ("GET", "/api/db/export")
            | ("POST", "/api/db/import")
    ) && !csrf_ok;
    if forbid {
        return write_resp(&mut sock, "403 Forbidden", "text/plain", b"forbidden").await;
    }

    // A dashboard can own only one BLE operation at a time.
    static BLE_GATE: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());
    let _ble_guard = if (method == "POST"
        && matches!(path, "/api/sync" | "/api/live-hr" | "/api/feature" | "/api/db/import"))
        || (method == "GET" && path == "/api/db/export")
    {
        match BLE_GATE.try_lock() {
            Ok(guard) => Some(guard),
            Err(_) => {
                let busy = json!({"ok": false, "error": "Ring is busy; wait for the current operation to finish.", "message": "Ring is busy; wait for the current operation to finish."});
                if path == "/api/live-hr" {
                    // The live client consumes newline-delimited records.
                    return write_resp(&mut sock, "200 OK", "application/x-ndjson", format!("{busy}\n").as_bytes()).await;
                }
                return json_resp(&mut sock, &busy).await;
            }
        }
    } else {
        None
    };
    let effective_tz = if tz == 0.0 {
        query_param(query, "tz")
            .and_then(|v| v.parse::<f64>().ok())
            .filter(|h| h.is_finite() && (-24.0..=24.0).contains(h))
            .unwrap_or(tz)
    } else {
        tz
    };
    match (method, path) {
        (_, "/") | (_, "/index.html") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/html; charset=utf-8",
                &asset("index.html", INDEX_HTML),
            )
            .await
        }
        (_, "/styles.css") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/css; charset=utf-8",
                &asset("styles.css", STYLES_CSS),
            )
            .await
        }
        (_, "/app.js") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/javascript; charset=utf-8",
                &asset("app.js", APP_JS),
            )
            .await
        }
        (_, "/dna") | (_, "/dna.html") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/html; charset=utf-8",
                &asset("dna.html", DNA_HTML),
            )
            .await
        }
        (_, "/dna.js") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/javascript; charset=utf-8",
                &asset("dna.js", DNA_JS),
            )
            .await
        }
        (_, "/dna.css") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/css; charset=utf-8",
                &asset("dna.css", DNA_CSS),
            )
            .await
        }
        (_, "/blood") | (_, "/blood.html") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/html; charset=utf-8",
                &asset("blood.html", BLOOD_HTML),
            )
            .await
        }
        (_, "/blood.js") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/javascript; charset=utf-8",
                &asset("blood.js", BLOOD_JS),
            )
            .await
        }
        (_, "/blood.css") => {
            write_resp(
                &mut sock,
                "200 OK",
                "text/css; charset=utf-8",
                &asset("blood.css", BLOOD_CSS),
            )
            .await
        }
        ("GET", "/api/papers") => {
            let dir = resolve_papers_dir();
            let v = tokio::task::spawn_blocking(move || read_papers_index_response(&dir))
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("GET", p) if p.starts_with("/api/papers/") => {
            let raw_name = &p["/api/papers/".len()..];
            let dir = resolve_papers_dir();
            let cfg = OpenCloudPapersConfig::from_env();
            let raw_owned = raw_name.to_string();
            let outcome = tokio::task::spawn_blocking(move || {
                fetch_or_read_paper(&dir, &raw_owned, cfg.as_ref())
            })
            .await
            .map_err(|e| anyhow!(e))?;
            match outcome {
                PaperOutcome::Pdf(bytes) => {
                    let head = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/pdf\r\nCache-Control: private, max-age=86400\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        bytes.len()
                    );
                    sock.write_all(head.as_bytes()).await?;
                    sock.write_all(&bytes).await?;
                    Ok(())
                }
                PaperOutcome::BadRequest(msg) => {
                    write_resp(
                        &mut sock,
                        "400 Bad Request",
                        "application/json",
                        serde_json::to_vec(&json!({"error": msg}))?.as_slice(),
                    )
                    .await
                }
                PaperOutcome::Forbidden(msg) => {
                    write_resp(
                        &mut sock,
                        "403 Forbidden",
                        "application/json",
                        serde_json::to_vec(&json!({"error": msg}))?.as_slice(),
                    )
                    .await
                }
                PaperOutcome::NotFound(msg) => {
                    write_resp(
                        &mut sock,
                        "404 Not Found",
                        "application/json",
                        serde_json::to_vec(&json!({"error": msg}))?.as_slice(),
                    )
                    .await
                }
                PaperOutcome::UpstreamError(msg) => {
                    write_resp(
                        &mut sock,
                        "502 Bad Gateway",
                        "application/json",
                        serde_json::to_vec(&json!({"error": msg}))?.as_slice(),
                    )
                    .await
                }
            }
        }
        ("GET", "/api/blood/report") => {
            let v = tokio::task::spawn_blocking(crate::blood::report)
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("POST", "/api/blood/import-dir") => {
            let v = tokio::task::spawn_blocking(crate::blood::import_dir)
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("POST", "/api/blood/import") => {
            let req =
                serde_json::from_str::<Value>(body.trim_end_matches('\0')).unwrap_or(Value::Null);
            let path = req["path"].as_str().unwrap_or("").to_string();
            let v = tokio::task::spawn_blocking(move || crate::blood::import_path(&path))
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("GET", "/api/dna/files") => {
            let v = tokio::task::spawn_blocking(crate::dna::list_files)
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("GET", "/api/dna/report") => {
            // parsing a genome is CPU/IO-heavy → off the async executor; cached per
            // (genome, selected scores).
            let file = query_param(query, "file").unwrap_or_default();
            let scores = query_param(query, "scores").unwrap_or_default();
            let v = tokio::task::spawn_blocking(move || crate::dna::report(&file, &scores))
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("POST", "/api/dna/fetch") => {
            // downloads a PUBLIC PGS Catalog score definition from EBI (no genome
            // data leaves). CSRF-gated like the other action endpoints.
            let req =
                serde_json::from_str::<Value>(body.trim_end_matches('\0')).unwrap_or(Value::Null);
            let id = req["pgs_id"].as_str().unwrap_or("").to_string();
            let v = tokio::task::spawn_blocking(move || crate::dna::fetch(&id))
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("GET", "/api/dna/lookup") => {
            let file = query_param(query, "file").unwrap_or_default();
            let q = query_param(query, "q").unwrap_or_default();
            let v = tokio::task::spawn_blocking(move || crate::dna::lookup(&file, &q))
                .await
                .map_err(|e| anyhow!(e))?;
            json_resp(&mut sock, &v).await
        }
        ("GET", "/api/summary") => {
            // building the summary shells out to torch models → off the async
            // executor; cached so only the first load (or post-sync/edit) pays for it.
            let body = tokio::task::spawn_blocking(move || cached_summary(&db, effective_tz))
                .await
                .map_err(|e| anyhow!(e))?;
            match body {
                Ok(v) => json_resp(&mut sock, &v).await,
                Err(e) => json_resp(&mut sock, &json!({ "error": e.to_string() })).await,
            }
        }
        ("GET", "/api/hourly-hr") => {
            // HR bars per `minutes` slot (default hourly, the iOS HeartRate screen's
            // data); `days` = 0 → all of them, the day page picks out the day it shows
            let days = query_param(query, "days")
                .and_then(|v| v.parse().ok())
                .unwrap_or(0);
            let minutes = query_param(query, "minutes")
                .and_then(|v| v.parse().ok())
                .unwrap_or(60);
            let body = tokio::task::spawn_blocking(move || {
                oura_summary::hourly_hr::hr_bins(&db, effective_tz, days, minutes)
            })
            .await
            .map_err(|e| anyhow!(e))?;
            match body {
                Ok(v) => json_resp(&mut sock, &v).await,
                Err(e) => json_resp(&mut sock, &json!({ "error": e.to_string() })).await,
            }
        }
        ("GET", "/api/research-export") => {
            // ZIP of raw per-beat / per-window CSVs for [start, end) — the same
            // `research_export` the iOS app and `oura research-export` use.
            let num = |k: &str| query_param(query, k).and_then(|v| v.parse::<f64>().ok());
            let (Some(start), Some(end)) = (num("start"), num("end")) else {
                return write_resp(&mut sock, "400 Bad Request", "text/plain", b"start and end (unix seconds) are required").await;
            };
            let streams: Vec<_> = query_param(query, "streams")
                .unwrap_or_default()
                .split(',')
                .filter_map(oura_summary::research_export::Stream::from_id)
                .collect();
            let tz = num("tz").unwrap_or(effective_tz);
            let built = tokio::task::spawn_blocking(move || {
                use oura_summary::research_export as rx;
                let export = rx::build(&db, &rx::Request { start_unix: start, end_unix: end, streams, tz_offset_hours: tz })?;
                let name = rx::bundle_name(start, tz);
                Ok::<_, anyhow::Error>((rx::to_zip(&export, &name)?, name))
            })
            .await
            .map_err(|e| anyhow!(e))?;
            match built {
                Ok((zip, name)) => {
                    let head = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename=\"{name}.zip\"\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
                        zip.len()
                    );
                    sock.write_all(head.as_bytes()).await?;
                    sock.write_all(&zip).await?;
                    Ok(())
                }
                Err(e) => write_resp(&mut sock, "400 Bad Request", "text/plain", e.to_string().as_bytes()).await,
            }
        }
        ("POST", "/api/research-marker") => {
            let label = serde_json::from_str::<Value>(body)
                .ok()
                .and_then(|v| v["label"].as_str().map(str::to_owned))
                .unwrap_or_default();
            let now = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_millis() as f64 / 1000.0)
                .unwrap_or(0.0);
            match oura_summary::research_export::add_marker(&db, now, &label) {
                Ok(()) => json_resp(&mut sock, &json!({ "ok": true, "unix": now })).await,
                Err(e) => json_resp(&mut sock, &json!({ "error": e.to_string() })).await,
            }
        }
        ("GET", "/api/profile") => json_resp(&mut sock, &read_profile(&db).to_json()).await,
        ("POST", "/api/profile") => {
            match serde_json::from_str::<Value>(body.trim_end_matches('\0')) {
                Ok(v) => match write_profile(&db, &v) {
                    Ok(d) => json_resp(&mut sock, &d.to_json()).await,
                    Err(e) => json_resp(&mut sock, &json!({ "error": e.to_string() })).await,
                },
                Err(e) => json_resp(&mut sock, &json!({ "error": e.to_string() })).await,
            }
        }
        ("POST", "/api/bedtime") => {
            let req =
                serde_json::from_str::<Value>(body.trim_end_matches('\0')).unwrap_or(Value::Null);
            let raw_start_ds = req["raw_start_ds"].as_i64();
            let captured_unix = req["captured_unix"].as_i64();
            let reset = req["reset"].as_bool().unwrap_or(false);
            let (start_ds, end_ds) = if reset {
                (None, None)
            } else {
                match (req["start_ds"].as_i64(), req["end_ds"].as_i64()) {
                    (Some(s), Some(e)) => (Some(s), Some(e)),
                    _ => {
                        return json_resp(
                            &mut sock,
                            &json!({ "ok": false, "error": "start_ds and end_ds are required" }),
                        )
                        .await;
                    }
                }
            };
            let Some(raw_start_ds) = raw_start_ds else {
                return json_resp(
                    &mut sock,
                    &json!({ "ok": false, "error": "raw_start_ds is required" }),
                )
                .await;
            };
            match write_bedtime_override(&db, raw_start_ds, captured_unix, start_ds, end_ds) {
                Ok(v) => json_resp(&mut sock, &v).await,
                Err(e) => {
                    json_resp(&mut sock, &json!({ "ok": false, "error": e.to_string() })).await
                }
            }
        }
        ("GET", "/api/ring-key") => match read_ring_key(key_file.as_deref()) {
            Ok(key) => json_resp(&mut sock, &json!({ "ok": true, "key": key })).await,
            Err(e) => json_resp(&mut sock, &json!({ "ok": false, "message": e.to_string() })).await,
        },
        ("POST", "/api/ring-key") => {
            let req =
                serde_json::from_str::<Value>(body.trim_end_matches('\0')).unwrap_or(Value::Null);
            match write_ring_key(key_file.as_deref(), req["key"].as_str().unwrap_or("")) {
                Ok(_) => json_resp(&mut sock, &json!({ "ok": true })).await,
                Err(e) => {
                    json_resp(&mut sock, &json!({ "ok": false, "message": e.to_string() })).await
                }
            }
        }
        ("POST", "/api/sync") => {
            if ble_disabled_by_env() {
                let v = json!({
                    "ok": true,
                    "hub_only": true,
                    "message": "Refreshed latest phone-synced data."
                });
                return json_resp(&mut sock, &v).await;
            }
            let res =
                tokio::task::spawn_blocking(move || run_sync(&db, &name, key_file.as_deref()))
                    .await
                    .map_err(|e| anyhow!(e))?;
            let v = match res {
                Ok(msg) => json!({ "ok": true, "message": msg }),
                Err(e) => json!({ "ok": false, "message": e.to_string() }),
            };
            json_resp(&mut sock, &v).await
        }
        ("POST", "/api/live-hr") => live_hr(&mut sock, &db, &name, key_file.as_deref()).await,
        ("POST", "/api/feature") => {
            if ble_disabled_by_env() {
                let v = json!({
                    "ok": false,
                    "hub_only": true,
                    "message": "This hub has no local Bluetooth adapter. Use your phone app to change ring features."
                });
                return json_resp(&mut sock, &v).await;
            }
            let req =
                serde_json::from_str::<Value>(body.trim_end_matches('\0')).unwrap_or(Value::Null);
            let feature = req["feature"].as_str().unwrap_or("").to_string();
            let mode = req["mode"].as_str().unwrap_or("").to_string();
            let res = tokio::task::spawn_blocking(move || {
                run_feature(&db, &name, key_file.as_deref(), &feature, &mode)
            })
            .await
            .map_err(|e| anyhow!(e))?;
            let v = match res {
                Ok(msg) => json!({ "ok": true, "message": msg }),
                Err(e) => json!({ "ok": false, "message": e.to_string() }),
            };
            json_resp(&mut sock, &v).await
        }
        ("GET", "/api/db/export") => {
            let db_clone = db.clone();
            let res = tokio::task::spawn_blocking(move || export_db_snapshot(&db_clone))
                .await
                .map_err(|e| anyhow!(e))?;
            match res {
                Ok(bytes) => {
                    let head = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/x-sqlite3\r\nContent-Disposition: attachment; filename=\"oura.db\"\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
                        bytes.len()
                    );
                    sock.write_all(head.as_bytes()).await?;
                    sock.write_all(&bytes).await?;
                    Ok(())
                }
                Err(e) => {
                    write_resp(
                        &mut sock,
                        "500 Internal Server Error",
                        "application/json",
                        serde_json::to_vec(&json!({"ok": false, "error": e.to_string()}))?.as_slice(),
                    )
                    .await
                }
            }
        }
        ("POST", "/api/db/import") => {
            let payload = raw_body.to_vec();
            let force = query_param(query, "force").as_deref() == Some("1");
            let db_clone = db.clone();
            let res = tokio::task::spawn_blocking(move || import_db_bytes(&db_clone, &payload, force))
                .await
                .map_err(|e| anyhow!(e))?;
            match res {
                Ok((bytes, events)) => {
                    json_resp(
                        &mut sock,
                        &json!({"ok": true, "bytes": bytes, "events": events}),
                    )
                    .await
                }
                Err(e) => {
                    write_resp(
                        &mut sock,
                        "400 Bad Request",
                        "application/json",
                        serde_json::to_vec(&json!({"ok": false, "error": e.to_string()}))?.as_slice(),
                    )
                    .await
                }
            }
        }
        ("GET", "/app/OpenHealth.apk") => {
            let apk_path = db.parent().unwrap_or(Path::new(".")).join("OpenHealth.apk");
            match tokio::fs::read(&apk_path).await {
                Ok(bytes) => {
                    let head = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Disposition: attachment; filename=\"OpenHealth.apk\"\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
                        bytes.len()
                    );
                    sock.write_all(head.as_bytes()).await?;
                    sock.write_all(&bytes).await?;
                    Ok(())
                }
                Err(_) => write_resp(&mut sock, "404 Not Found", "text/plain", b"APK not published yet").await,
            }
        }
        ("GET", "/app/version.json") => {
            let ver_path = db.parent().unwrap_or(Path::new(".")).join("version.json");
            match tokio::fs::read(&ver_path).await {
                Ok(bytes) => write_resp(&mut sock, "200 OK", "application/json", &bytes).await,
                Err(_) => write_resp(&mut sock, "404 Not Found", "text/plain", b"not found").await,
            }
        }
        _ => write_resp(&mut sock, "404 Not Found", "text/plain", b"not found").await,
    }
}

/// Produce a clean self-contained SQLite snapshot of `db` (folding any WAL frames via VACUUM INTO).
fn export_db_snapshot(db: &Path) -> Result<Vec<u8>> {
    if !db.exists() {
        return Err(anyhow!("database does not exist yet"));
    }
    let parent = db.parent().unwrap_or(Path::new("."));
    let nanos = SystemTime::now()
        .duration_since(SystemTime::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let tmp = parent.join(format!("oura-export-{nanos}.db.tmp"));
    let _ = std::fs::remove_file(&tmp);
    let conn = rusqlite::Connection::open_with_flags(
        db,
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
    )
    .with_context(|| format!("opening {}", db.display()))?;
    let tmp_str = tmp
        .to_str()
        .ok_or_else(|| anyhow!("non-utf8 export path"))?;
    let res = conn.execute("VACUUM INTO ?1", rusqlite::params![tmp_str]);
    drop(conn);
    if let Err(e) = res {
        let _ = std::fs::remove_file(&tmp);
        return Err(anyhow!("sqlite vacuum export failed: {e}"));
    }
    let bytes = std::fs::read(&tmp).with_context(|| format!("reading {}", tmp.display()))?;
    let _ = std::fs::remove_file(&tmp);
    Ok(bytes)
}

/// Validate and atomically install an uploaded SQLite database snapshot from the Android companion app.
fn import_db_bytes(db: &Path, payload: &[u8], force: bool) -> Result<(usize, i64)> {
    const MAGIC: &[u8; 16] = b"SQLite format 3\0";
    if payload.len() < 100 || &payload[..16] != MAGIC {
        return Err(anyhow!("invalid SQLite database header"));
    }
    let parent = db.parent().unwrap_or(Path::new("."));
    let nanos = SystemTime::now()
        .duration_since(SystemTime::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let tmp = parent.join(format!("oura-import-{nanos}.db.tmp"));
    std::fs::write(&tmp, payload).with_context(|| format!("writing {}", tmp.display()))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600));
    }

    let validate = (|| -> Result<i64> {
        let conn = rusqlite::Connection::open_with_flags(
            &tmp,
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
        )
        .context("opening uploaded SQLite database")?;
        let check: String = conn
            .query_row("PRAGMA integrity_check", [], |r| r.get(0))
            .context("running PRAGMA integrity_check")?;
        if check != "ok" {
            return Err(anyhow!("SQLite integrity check failed: {check}"));
        }
        let events: i64 = conn
            .query_row("SELECT COUNT(*) FROM events", [], |r| r.get(0))
            .context("counting events table in uploaded database")?;
        Ok(events)
    })();

    let incoming_events = match validate {
        Ok(n) => n,
        Err(e) => {
            let _ = std::fs::remove_file(&tmp);
            return Err(e);
        }
    };

    if !force && incoming_events == 0 && db.exists() {
        if let Ok(existing) = rusqlite::Connection::open_with_flags(
            db,
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
        ) {
            let existing_events: i64 = existing
                .query_row("SELECT COUNT(*) FROM events", [], |r| r.get(0))
                .unwrap_or(0);
            if existing_events > 0 {
                let _ = std::fs::remove_file(&tmp);
                return Err(anyhow!(
                    "refusing to overwrite {existing_events} events with an empty database (pass ?force=1 to override)"
                ));
            }
        }
    }

    // Keep one previous-generation rollback copy beside the DB before atomic replace.
    if db.exists() {
        let backup = parent.join("oura.db.pre-import");
        let _ = std::fs::copy(db, &backup);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = std::fs::set_permissions(&backup, std::fs::Permissions::from_mode(0o600));
        }
    }

    // Remove WAL/SHM/journal sidecars from the old DB before replacing the main file.
    if let Some(name) = db.file_name().and_then(|s| s.to_str()) {
        for suffix in ["-wal", "-shm", "-journal"] {
            let _ = std::fs::remove_file(parent.join(format!("{name}{suffix}")));
        }
    }
    std::fs::rename(&tmp, db).with_context(|| format!("installing {}", db.display()))?;
    Ok((payload.len(), incoming_events))
}

/// Drain the ring by invoking our own binary's `sync` subcommand (reuses all the
/// BLE + cursor logic). Returns the last stdout line on success.
///
// BLE scanning on macOS is flaky: the ring advertises only periodically (and not at
// all for a few seconds after a disconnect), so a single short scan often misses a
// ring that is right there. We use a longer scan window and retry the transient
// "no matching ring" miss a couple of times before giving up.
//
// The child is bounded by `SYNC_ATTEMPT_TIMEOUT_SECS`: oura-link's scan loop makes
// unbounded CoreBluetooth calls that can hang forever when the OS Bluetooth session
// is wedged, so the child must never be trusted to exit on its own.

/// Hard per-attempt bound for the `sync` child, in seconds. The child's own worst
/// case is 40 s × 3 internal retries + 30 s GATT = 150 s, so 180 s gives healthy
/// scans room to finish while still catching a wedged OS Bluetooth session.
const SYNC_ATTEMPT_TIMEOUT_SECS: u64 = 180;
/// How often to poll the sync child while waiting for it to exit.
const SYNC_POLL_INTERVAL: Duration = Duration::from_millis(500);
/// Total sync attempts per run_sync call (ScanMiss path).
const SYNC_MAX_ATTEMPTS: usize = 3;
/// Consecutive wedged syncs after which we exit(75) (opt-in via OURA_DASH_SELF_RESTART)
/// so the supervisor launchd restarts us with a fresh Bluetooth session.
const WEDGED_RESTART_THRESHOLD: usize = 3;

/// Consecutive wedged sync outcomes, used to trigger the opt-in self-restart.
static CONSECUTIVE_WEDGED: AtomicUsize = AtomicUsize::new(0);

/// Outcome of a single `sync` child attempt.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum SyncFailure {
    /// Child exited 0.
    Success,
    /// Transient scan miss ("no matching" / "not found" / "no device").
    ScanMiss,
    /// Child blew the 120 s hard bound: OS Bluetooth session is wedged.
    Wedged,
    /// Any other non-zero exit.
    Failed,
}

/// Classify a sync child's stderr into an outcome.
fn classify_sync_failure(stderr: &str) -> SyncFailure {
    let last_line = stderr.lines().rev().find(|l| !l.trim().is_empty()).unwrap_or(stderr);
    let l = last_line.to_lowercase();
    if l.contains("no matching")
        || l.contains("not found")
        || l.contains("no device")
        || l.contains("scan timeout")
        || l.contains("scan timed out")
    {
        return SyncFailure::ScanMiss;
    }
    if l.contains("timed out") || l.contains("timeout") {
        return SyncFailure::Wedged;
    }
    SyncFailure::Failed
}

/// Retry policy per outcome: ScanMiss gets the full 3 attempts, Wedged is retried at
/// most once (a wedged OS session will not un-wedge by re-scanning), Failed never.
/// `attempt` is 0-based.
fn should_retry(outcome: SyncFailure, attempt: usize) -> bool {
    match outcome {
        SyncFailure::ScanMiss => attempt < 2,
        SyncFailure::Wedged => attempt < 1,
        SyncFailure::Failed | SyncFailure::Success => false,
    }
}

/// One-line diagnostic on stderr so /tmp/oura-dashboard.log carries sync telemetry.
fn log_sync_diagnostic(attempt: usize, outcome: SyncFailure, elapsed: Duration, stderr: &str) {
    let ts = SystemTime::now()
        .duration_since(SystemTime::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let snippet: String = stderr.chars().take(80).collect();
    eprintln!(
        "sync diagnostic: ts={ts} attempt={} outcome={outcome:?} duration={:.1}s stderr={snippet:?}",
        attempt + 1,
        elapsed.as_secs_f64()
    );
}

/// Drain a child pipe to a String on its own thread so a chatty child cannot
/// deadlock on a full pipe while we poll try_wait().
fn drain_pipe<R: std::io::Read + Send + 'static>(pipe: R) -> std::thread::JoinHandle<String> {
    std::thread::spawn(move || {
        let mut pipe = pipe;
        let mut buf = Vec::new();
        let _ = pipe.read_to_end(&mut buf);
        String::from_utf8_lossy(&buf).into_owned()
    })
}

fn run_sync(db: &Path, name: &str, key_file: Option<&Path>) -> Result<String> {
    let exe = std::env::current_exe().context("locating oura binary")?;
    let mut last = String::from("sync failed");
    let mut last_outcome = SyncFailure::Failed;
    for attempt in 0..SYNC_MAX_ATTEMPTS {
        let started = std::time::Instant::now();
        let mut c = Command::new(&exe);
        c.arg("--db")
            .arg(db)
            .arg("--name")
            .arg(name)
            .arg("--scan-timeout")
            .arg("40"); // global flag; wider than the 25 s default
        if let Some(k) = key_file {
            c.arg("--key-file").arg(k);
        }
        c.arg("sync");
        // Pipes are drained by threads so a chatty child cannot deadlock on a full
        // pipe while we poll try_wait().
        c.stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        let mut child = c.spawn().context("running `oura sync`")?;
        let stdout_pipe = child.stdout.take().context("sync child stdout")?;
        let stderr_pipe = child.stderr.take().context("sync child stderr")?;
        let stdout_handle = drain_pipe(stdout_pipe);
        let stderr_handle = drain_pipe(stderr_pipe);

        let mut timed_out = false;
        let mut poll_error: Option<std::io::Error> = None;
        let status = loop {
            match child.try_wait() {
                Ok(Some(st)) => break Some(st),
                Ok(None) => {
                    if started.elapsed() >= Duration::from_secs(SYNC_ATTEMPT_TIMEOUT_SECS) {
                        timed_out = true;
                        break None;
                    }
                    std::thread::sleep(SYNC_POLL_INTERVAL);
                }
                Err(e) => {
                    poll_error = Some(e);
                    break None;
                }
            }
        };
        if timed_out || poll_error.is_some() {
            // Kill then reap so no zombie lingers holding the BLE session or pipes.
            let _ = child.kill();
            let _ = child.wait();
        }
        let stdout_text = stdout_handle.join().unwrap_or_default();
        let mut stderr_text = stderr_handle.join().unwrap_or_default();
        if let Some(e) = poll_error {
            stderr_text = format!("sync child poll error: {e}");
        }

        let outcome = if timed_out {
            SyncFailure::Wedged
        } else if status.map(|s| s.success()).unwrap_or(false) {
            SyncFailure::Success
        } else {
            classify_sync_failure(&stderr_text)
        };
        last_outcome = outcome;
        let elapsed = started.elapsed();
        log_sync_diagnostic(attempt, outcome, elapsed, &stderr_text);

        if outcome == SyncFailure::Success {
            CONSECUTIVE_WEDGED.store(0, Ordering::Relaxed);
            return Ok(stdout_text.lines().last().unwrap_or("synced").trim().to_string());
        }

        last = if timed_out {
            format!(
                "sync child timed out ({SYNC_ATTEMPT_TIMEOUT_SECS}s): the OS Bluetooth session appears wedged"
            )
        } else {
            stderr_text
                .lines()
                .last()
                .unwrap_or("sync failed")
                .trim()
                .to_string()
        };

        if !should_retry(outcome, attempt) {
            break;
        }
        std::thread::sleep(Duration::from_secs(2));
    }

    if last_outcome == SyncFailure::Wedged {
        let n = CONSECUTIVE_WEDGED.fetch_add(1, Ordering::Relaxed) + 1;
        if n >= WEDGED_RESTART_THRESHOLD {
            if std::env::var("OURA_DASH_SELF_RESTART").as_deref() == Ok("1") {
                eprintln!(
                    "dashboard: {n} consecutive wedged syncs, exiting so the supervisor launchd restarts us with a fresh Bluetooth session"
                );
                std::process::exit(75);
            }
            eprintln!(
                "dashboard: warning: {n} consecutive wedged syncs (set OURA_DASH_SELF_RESTART=1 to enable automatic restart)"
            );
        }
    } else if last_outcome == SyncFailure::ScanMiss {
        // ScanMiss proves the BLE stack responded normally.
        CONSECUTIVE_WEDGED.store(0, Ordering::Relaxed);
    }
    Err(anyhow!("{last}"))
}

/// How long one dashboard live heart-rate session streams (the page can stop it early).
const LIVE_HR_SECONDS: u64 = 60;

fn ble_disabled_by_env() -> bool {
    matches!(
        std::env::var("OURA_NO_BLE").ok().as_deref(),
        Some("1" | "true" | "TRUE" | "yes" | "YES")
    )
}

/// Stream live heart rate as newline-delimited JSON while our own `live-hr`
/// subcommand runs (BLE stays in the CLI, as for sync). Lines: `{"status":"live"}`
/// once connected, `{"bpm":..,"ibi_ms":..}` per beat, then `{"done":true}` or
/// `{"error":".."}`; the body ends with the connection. If the page stops early the
/// child is killed, and the ring leaves live mode on its own within ~20 s.
async fn live_hr(
    sock: &mut TcpStream,
    db: &Path,
    name: &str,
    key_file: Option<&Path>,
) -> Result<()> {
    sock.write_all(
        b"HTTP/1.1 200 OK\r\nContent-Type: application/x-ndjson\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
    )
    .await?;
    if ble_disabled_by_env() {
        let line = serde_json::to_string(&json!({
            "error": "This hub has no local Bluetooth adapter. Use your phone app for live ring sync."
        }))? + "\n";
        let _ = sock.write_all(line.as_bytes()).await;
        return Ok(());
    }
    let (mut rd, mut wr) = sock.split();
    let Some(key_file) = key_file else {
        let msg = "live heart rate needs the ring's auth key: start the dashboard with --key-file";
        return send_line(&mut wr, &json!({ "error": msg })).await;
    };
    let exe = std::env::current_exe().context("locating oura binary")?;
    let mut child = tokio::process::Command::new(&exe)
        .arg("--db")
        .arg(db)
        .arg("--name")
        .arg(name)
        .arg("--scan-timeout")
        .arg("120") // a worn ring advertises only in sparse bursts
        .arg("--key-file")
        .arg(key_file)
        .arg("live-hr")
        .arg("--seconds")
        .arg(LIVE_HR_SECONDS.to_string())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true)
        .spawn()
        .context("running `oura live-hr`")?;
    let stderr = child.stderr.take().context("child stderr")?;
    let stderr_task = tokio::spawn(read_stderr_tail(stderr));
    let mut lines = tokio::io::BufReader::new(child.stdout.take().context("child stdout")?).lines();
    let mut probe = [0u8; 1];
    let session = tokio::time::timeout(std::time::Duration::from_secs(210), async {
        loop {
            tokio::select! {
                line = lines.next_line() => {
                    let Some(line) = line? else { break };
                    let msg = if line.starts_with("Streaming live heart rate") {
                        json!({ "status": "live" })
                    } else if let Some((bpm, ibi_ms)) = parse_beat_line(&line) {
                        json!({ "bpm": bpm, "ibi_ms": ibi_ms })
                    } else { continue };
                    send_line(&mut wr, &msg).await?;
                }
                n = rd.read(&mut probe) => if matches!(n, Ok(0) | Err(_)) {
                    return Err(anyhow!("client disconnected"));
                },
            }
        }
        Ok::<_, anyhow::Error>(child.wait().await?.success())
    })
    .await;
    let ok = match session {
        Ok(Ok(ok)) => ok,
        _ => {
            // Retain the BLE gate until the process is killed and reaped.
            let _ = child.kill().await;
            let _ = child.wait().await;
            stderr_task.abort();
            return send_line(
                &mut wr,
                &json!({"error": "Live heart rate stopped or timed out."}),
            )
            .await;
        }
    };
    let stderr = stderr_task.await.unwrap_or_default();
    let last = if ok {
        json!({ "done": true })
    } else {
        let msg = stderr
            .lines()
            .rfind(|l| !l.trim().is_empty())
            .unwrap_or("live heart rate failed");
        json!({ "error": msg.trim() })
    };
    send_line(&mut wr, &last).await
}

async fn read_stderr_tail(mut reader: impl tokio::io::AsyncRead + Unpin) -> String {
    let mut tail = Vec::new();
    let mut buf = [0u8; 4096];
    while let Ok(n) = reader.read(&mut buf).await {
        if n == 0 {
            break;
        }
        tail.extend_from_slice(&buf[..n]);
        if tail.len() > 8192 {
            tail.drain(..tail.len() - 8192);
        }
    }
    String::from_utf8_lossy(&tail).into_owned()
}

async fn send_line(wr: &mut (impl AsyncWriteExt + Unpin), v: &Value) -> Result<()> {
    wr.write_all(format!("{v}\n").as_bytes()).await?;
    Ok(())
}

/// Parse one `oura live-hr` beat line, e.g. `  81 bpm (IBI 733 ms)`.
fn parse_beat_line(line: &str) -> Option<(u16, u16)> {
    let (bpm, ibi) = line.trim().strip_suffix(" ms)")?.split_once(" bpm (IBI ")?;
    Some((bpm.parse().ok()?, ibi.parse().ok()?))
}

/// Toggle an on-ring feature via our `feature-mode` subcommand (BLE, auth-gated).
/// `feature` is whitelisted; `mode` is off|automatic. Writing a feature mode REQUIRES
/// the auth key, so we fail early (with a clear message) if the dashboard was launched
/// without `--key-file`. Scan misses retry; the ring's "already in that mode" rejection
/// (result `0x20`) is reported as a no-op success rather than an error.
fn run_feature(
    db: &Path,
    name: &str,
    key_file: Option<&Path>,
    feature: &str,
    mode: &str,
) -> Result<String> {
    const FEATS: &[&str] = &[
        "daytime_hr",
        "spo2",
        "exercise_hr",
        "real_steps",
        "cva_ppg",
        "ambient",
        "resting_hr",
    ];
    if !FEATS.contains(&feature) {
        return Err(anyhow!("unknown feature"));
    }
    if mode != "off" && mode != "automatic" {
        return Err(anyhow!("invalid mode"));
    }
    let key_file = key_file.ok_or_else(|| {
        anyhow!("can't change ring features: the dashboard was started without --key-file (auth key needed to write feature modes)")
    })?;
    let exe = std::env::current_exe().context("locating oura binary")?;
    let on = if mode == "off" { "off" } else { "on" };
    let mut last = String::from("toggle failed");
    for attempt in 0..3 {
        let mut c = Command::new(&exe);
        c.arg("--db")
            .arg(db)
            .arg("--name")
            .arg(name)
            .arg("--scan-timeout")
            .arg("40")
            .arg("--key-file")
            .arg(key_file)
            .arg("feature-mode")
            .arg(feature)
            .arg("--mode")
            .arg(mode);
        let out = c.output().context("running `oura feature-mode`")?;
        let stdout = String::from_utf8_lossy(&out.stdout);
        let stderr = String::from_utf8_lossy(&out.stderr);
        // 0 = off, 1 = automatic — keep feature_modes.json in step with the toggle so
        // the dashboard shows the new state on the next reload, not only after a sync.
        let mode_int = if mode == "off" { 0 } else { 1 };
        if stdout.contains("SUCCESS") {
            write_feature_mode(db, feature, mode_int);
            return Ok(format!("{feature} turned {on}"));
        }
        if stdout.contains("result 0x20") {
            // ring refuses to set a mode it's already in → it's already in that state
            write_feature_mode(db, feature, mode_int);
            return Ok(format!("{feature} is already {on} (no change needed)"));
        }
        last = stdout
            .lines()
            .chain(stderr.lines())
            .rfind(|l| !l.trim().is_empty())
            .unwrap_or("toggle failed")
            .trim()
            .to_string();
        let transient = {
            let l = last.to_lowercase();
            l.contains("no matching")
                || l.contains("not found")
                || l.contains("no device")
                || l.contains("timed out")
                || l.contains("timeout")
        };
        if !transient || attempt == 2 {
            break;
        }
        std::thread::sleep(std::time::Duration::from_secs(2));
    }
    Err(anyhow!("{last}"))
}

// ── read-only research papers cache & OpenCloud proxy (/api/papers) ──────────

pub(crate) const DEFAULT_PAPERS_DIR: &str = "/var/lib/openhealth/papers-cache";
const MAX_PAPER_PDF_BYTES: u64 = 64 * 1024 * 1024;

#[derive(Clone, Debug)]
pub(crate) struct OpenCloudPapersConfig {
    pub base_url: String,
    pub user: Option<String>,
    pub token: Option<String>,
}

impl OpenCloudPapersConfig {
    pub fn from_env() -> Option<Self> {
        let base_url = std::env::var("OPENCLOUD_PAPERS_BASE_URL").ok()?;
        let trimmed = base_url.trim().trim_end_matches('/').to_string();
        if trimmed.is_empty() {
            return None;
        }
        let user = std::env::var("OPENCLOUD_PAPERS_USER")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        let token = std::env::var("OPENCLOUD_PAPERS_TOKEN")
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        Some(Self {
            base_url: trimmed,
            user,
            token,
        })
    }
}

pub(crate) fn resolve_papers_dir_override(override_dir: Option<&Path>) -> PathBuf {
    if let Some(dir) = override_dir {
        if !dir.as_os_str().is_empty() {
            return dir.to_path_buf();
        }
    }
    if let Some(env_val) = std::env::var_os("OURA_PAPERS_DIR") {
        let s = env_val.to_string_lossy();
        if !s.trim().is_empty() {
            return PathBuf::from(s.trim());
        }
    }
    let default_sys = PathBuf::from(DEFAULT_PAPERS_DIR);
    if default_sys.exists() {
        return default_sys;
    }
    let rel = PathBuf::from("papers-cache");
    if rel.exists() {
        return rel;
    }
    if let Some(root) = repo_root() {
        let repo_rel = root.join("papers-cache");
        if repo_rel.exists() {
            return repo_rel;
        }
    }
    default_sys
}

pub(crate) fn resolve_papers_dir() -> PathBuf {
    resolve_papers_dir_override(None)
}

/// Strictly validate a paper filename against `[A-Za-z0-9._-]+.pdf` (no `/`, `\`,
/// `..`, `%`, leading `.`, or null bytes).
pub(crate) fn validate_paper_filename(raw: &str) -> std::result::Result<&str, &'static str> {
    if raw.is_empty() || raw.len() > 240 {
        return Err("invalid paper filename length");
    }
    if raw.starts_with('.')
        || raw.contains("..")
        || raw.contains('/')
        || raw.contains('\\')
        || raw.contains('%')
        || raw.contains('\0')
    {
        return Err("path traversal or special characters forbidden");
    }
    if !raw.ends_with(".pdf") || raw.len() <= 4 {
        return Err("paper filename must end with .pdf");
    }
    if !raw
        .as_bytes()
        .iter()
        .all(|b| matches!(b, b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'.' | b'_' | b'-'))
    {
        return Err("paper filename must match [A-Za-z0-9._-]+.pdf");
    }
    Ok(raw)
}

/// Extract all paper entries from an `index.json` document regardless of whether it
/// wraps them in `{"papers": [...]}` / `{"papers": {...}}` or is a top-level array.
pub(crate) fn extract_papers_from_index(index: &Value) -> Vec<Value> {
    if let Some(papers) = index.get("papers") {
        if let Some(arr) = papers.as_array() {
            return arr.clone();
        }
        if let Some(obj) = papers.as_object() {
            return obj
                .iter()
                .map(|(k, v)| {
                    if let Value::Object(mut m) = v.clone() {
                        m.entry("citation_key".to_string())
                            .or_insert_with(|| json!(k));
                        Value::Object(m)
                    } else {
                        v.clone()
                    }
                })
                .collect();
        }
    }
    if let Some(arr) = index.as_array() {
        return arr.clone();
    }
    Vec::new()
}

/// Extract the canonical PDF basename from a paper entry in `index.json`.
pub(crate) fn paper_entry_filename(entry: &Value) -> Option<String> {
    if let Some(s) = entry.as_str() {
        return validate_paper_filename(s).ok().map(str::to_string);
    }
    for key in ["filename", "file", "local_filename", "pdf_filename", "pdf"] {
        if let Some(s) = entry.get(key).and_then(Value::as_str) {
            let trimmed = s.trim();
            if validate_paper_filename(trimmed).is_ok() {
                return Some(trimmed.to_string());
            }
        }
    }
    for key in ["opencloud_path", "path", "local_path"] {
        if let Some(s) = entry.get(key).and_then(Value::as_str) {
            if let Some(base) = s.rsplit('/').next() {
                let trimmed = base.trim();
                if validate_paper_filename(trimmed).is_ok() {
                    return Some(trimmed.to_string());
                }
            }
        }
    }
    None
}

pub(crate) fn is_filename_in_papers_index(index: &Value, filename: &str) -> bool {
    extract_papers_from_index(index)
        .iter()
        .filter_map(paper_entry_filename)
        .any(|f| f == filename)
}

pub(crate) fn read_papers_index_response(papers_dir: &Path) -> Value {
    let index_path = papers_dir.join("index.json");
    let Ok(bytes) = std::fs::read(&index_path) else {
        return json!({ "papers": [], "available": false });
    };
    match serde_json::from_slice::<Value>(&bytes) {
        Ok(mut v) => {
            if let Some(obj) = v.as_object_mut() {
                obj.entry("available".to_string())
                    .or_insert_with(|| json!(true));
            }
            v
        }
        Err(_) => json!({ "papers": [], "available": false }),
    }
}

#[derive(Debug)]
pub(crate) enum PaperOutcome {
    Pdf(Vec<u8>),
    BadRequest(String),
    Forbidden(String),
    NotFound(String),
    UpstreamError(String),
}

fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    for chunk in input.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = chunk.get(1).copied().unwrap_or(0) as u32;
        let b2 = chunk.get(2).copied().unwrap_or(0) as u32;
        let triple = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((triple >> 18) & 0x3f) as usize] as char);
        out.push(TABLE[((triple >> 12) & 0x3f) as usize] as char);
        if chunk.len() > 1 {
            out.push(TABLE[((triple >> 6) & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
        if chunk.len() > 2 {
            out.push(TABLE[(triple & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
    }
    out
}

pub(crate) fn fetch_or_read_paper(
    papers_dir: &Path,
    raw_filename: &str,
    opencloud: Option<&OpenCloudPapersConfig>,
) -> PaperOutcome {
    let filename = match validate_paper_filename(raw_filename) {
        Ok(f) => f,
        Err(reason) => return PaperOutcome::BadRequest(reason.to_string()),
    };

    // Enforce strict index.json allowlist whenever index.json is present.
    let index_path = papers_dir.join("index.json");
    if index_path.exists() {
        let index_bytes = match std::fs::read(&index_path) {
            Ok(b) => b,
            Err(_) => {
                return PaperOutcome::Forbidden("papers index unreadable".to_string());
            }
        };
        let index_val = match serde_json::from_slice::<Value>(&index_bytes) {
            Ok(v) => v,
            Err(_) => {
                return PaperOutcome::Forbidden("papers index malformed".to_string());
            }
        };
        if !is_filename_in_papers_index(&index_val, filename) {
            return PaperOutcome::Forbidden(format!("{filename} is not listed in papers index"));
        }
    }

    let local_path = papers_dir.join(filename);
    if let Ok(meta) = std::fs::symlink_metadata(&local_path) {
        if meta.file_type().is_symlink() {
            return PaperOutcome::Forbidden("symlinks are not permitted in papers cache".to_string());
        }
        if meta.is_file() {
            if let Ok(bytes) = std::fs::read(&local_path) {
                if bytes.starts_with(b"%PDF-") {
                    return PaperOutcome::Pdf(bytes);
                }
            }
        }
    }

    let Some(cfg) = opencloud else {
        return PaperOutcome::NotFound(format!("{filename} is not cached locally"));
    };

    let url = format!("{}/{}", cfg.base_url.trim_end_matches('/'), filename);
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(60))
        .build();
    let mut req = agent.get(&url);
    if cfg.user.is_some() || cfg.token.is_some() {
        let u = cfg.user.as_deref().unwrap_or("");
        let t = cfg.token.as_deref().unwrap_or("");
        let encoded = base64_encode(format!("{u}:{t}").as_bytes());
        req = req.set("Authorization", &format!("Basic {encoded}"));
    }

    let resp = match req.call() {
        Ok(r) => r,
        Err(ureq::Error::Status(404, _)) => {
            return PaperOutcome::NotFound(format!("{filename} not found upstream"));
        }
        Err(ureq::Error::Status(code, _)) => {
            return PaperOutcome::UpstreamError(format!(
                "upstream papers storage returned HTTP {code}"
            ));
        }
        Err(_) => {
            return PaperOutcome::UpstreamError("could not reach upstream papers storage".to_string());
        }
    };

    let mut bytes = Vec::new();
    {
        use std::io::Read;
        let mut reader = resp.into_reader().take(MAX_PAPER_PDF_BYTES + 1);
        if reader.read_to_end(&mut bytes).is_err() {
            return PaperOutcome::UpstreamError("failed reading upstream PDF body".to_string());
        }
    }
    if bytes.len() as u64 > MAX_PAPER_PDF_BYTES {
        return PaperOutcome::UpstreamError("upstream PDF exceeds size limit".to_string());
    }
    if !bytes.starts_with(b"%PDF-") {
        return PaperOutcome::UpstreamError(
            "upstream response did not begin with %PDF- magic header".to_string(),
        );
    }

    // Best-effort atomic cache write into <papers_dir>/<filename>.
    if std::fs::create_dir_all(papers_dir).is_ok() {
        let nanos = SystemTime::now()
            .duration_since(SystemTime::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let tmp_path = papers_dir.join(format!(".tmp-{}-{nanos}.part", std::process::id()));
        if std::fs::write(&tmp_path, &bytes).is_ok()
            && std::fs::rename(&tmp_path, &local_path).is_err()
        {
            let _ = std::fs::remove_file(&tmp_path);
        }
    }

    PaperOutcome::Pdf(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fallback_fills_only_null_nights_and_keeps_python_stages() {
        // Python staged nights 0 and 2 but emitted null for night 1 (NSSA could not
        // stage it, or no torch). The fallback must fill exactly night 1 from signals
        // and leave the Python results untouched.
        let python = json!([{"source": "nssa", "stages": [1, 2]}, null, {"source": "nssa"}]);
        let signals = json!([{"source": "signals"}, {"source": "signals", "stages": [2, 3]}, {"source": "signals"}]);
        let out = merge_sleep_fallback(Some(python), Some(signals)).unwrap();
        assert_eq!(
            out,
            json!([
                {"source": "nssa", "stages": [1, 2]},
                {"source": "signals", "stages": [2, 3]},
                {"source": "nssa"},
            ])
        );
    }

    #[test]
    fn fallback_takes_whole_signal_array_when_python_absent_or_empty() {
        let signals = json!([{"source": "signals"}]);
        // Python crashed (no torch) → None.
        assert_eq!(
            merge_sleep_fallback(None, Some(signals.clone())),
            Some(signals.clone())
        );
        // Python returned an empty batch.
        assert_eq!(
            merge_sleep_fallback(Some(json!([])), Some(signals.clone())),
            Some(signals)
        );
    }

    #[test]
    fn fallback_length_follows_signals_one_per_range() {
        // Signals are authoritative on night count/order (one per range). A Python
        // batch shorter than signals must not drop the uncovered nights, and a Python
        // batch longer must not append orphans that map to no range.
        let signals = json!([{"n": 0}, {"n": 1}]);
        // Python shorter (only night 0 staged): night 1 comes from signals.
        assert_eq!(
            merge_sleep_fallback(Some(json!([{"py": 0}])), Some(signals.clone())),
            Some(json!([{"py": 0}, {"n": 1}]))
        );
        // Python longer: the orphan third entry is dropped.
        assert_eq!(
            merge_sleep_fallback(
                Some(json!([null, {"py": 1}, {"orphan": true}])),
                Some(signals)
            ),
            Some(json!([{"n": 0}, {"py": 1}]))
        );
    }

    #[test]
    fn fallback_is_a_noop_when_signals_unavailable() {
        // No events to stage from: keep whatever Python returned rather than blanking.
        let python = json!([null]);
        assert_eq!(
            merge_sleep_fallback(Some(python.clone()), None),
            Some(python)
        );
    }

    #[test]
    fn needs_fallback_fires_on_null_missing_or_wrong_length_only() {
        // The gate that was the bug: a fully-staged batch of the right length needs
        // nothing; a null night, a missing batch, or a per-range count mismatch do.
        assert!(!sleep_batch_needs_fallback(Some(&json!([{"s": 1}, {"s": 2}])), 2));
        assert!(sleep_batch_needs_fallback(Some(&json!([{"s": 1}, null])), 2));
        assert!(sleep_batch_needs_fallback(None, 2));
        assert!(sleep_batch_needs_fallback(Some(&json!([{"s": 1}])), 2)); // too short
        assert!(sleep_batch_needs_fallback(Some(&json!([])), 1)); // empty vs one range
        assert!(!sleep_batch_needs_fallback(Some(&json!([])), 0)); // no ranges, no work
    }


    #[tokio::test]
    async fn live_stderr_is_drained_without_unbounded_retention() {
        let (mut writer, reader) = tokio::io::duplex(1024);
        let task = tokio::spawn(async move {
            writer.write_all(&vec![b'x'; 200000]).await.unwrap();
            writer.write_all(b"\nlast error\n").await.unwrap();
        });
        let tail = tokio::time::timeout(std::time::Duration::from_secs(2), read_stderr_tail(reader)).await.unwrap();
        task.await.unwrap();
        assert_eq!(tail.len(), 8192);
        assert!(tail.ends_with("last error\n"));
    }

    #[test]
    fn stalled_runner_is_killed_and_reaped() {
        let mut command = Command::new("python3");
        command.args(["-c", "import time; time.sleep(30)"]);
        assert!(model_output(command, None, std::time::Duration::from_millis(60)).is_none());
    }
    #[test]
    fn large_runner_output_does_not_deadlock_and_input_reaches_eof() {
        let mut command = Command::new("python3");
        command.args([
            "-c",
            "import json,sys; print(json.dumps({'input':sys.stdin.read(),'data':'x'*200000}))",
        ]);
        let value =
            model_output(command, Some(b"window"), std::time::Duration::from_secs(5)).unwrap();
        assert_eq!(value["input"], "window");
        assert_eq!(value["data"].as_str().unwrap().len(), 200000);
    }
    #[test]
    fn parses_live_hr_beat_lines() {
        assert_eq!(parse_beat_line("  81 bpm (IBI 733 ms)"), Some((81, 733)));
        assert_eq!(
            parse_beat_line("No beats captured. Make sure the ring is worn."),
            None
        );
    }
    #[test]
    fn classifies_sync_failures() {
        assert_eq!(
            classify_sync_failure("Error: no matching Oura ring found"),
            SyncFailure::ScanMiss
        );
        assert_eq!(
            classify_sync_failure("Error: no device found"),
            SyncFailure::ScanMiss
        );
        assert_eq!(
            classify_sync_failure("Error: GATT operation timed out"),
            SyncFailure::Wedged
        );
        assert_eq!(
            classify_sync_failure("Error: scan timeout after 40s"),
            SyncFailure::ScanMiss
        );
        assert_eq!(
            classify_sync_failure("Error: authentication failed"),
            SyncFailure::Failed
        );
    }
    #[test]
    fn sync_retry_policy() {
        // ScanMiss retries for the full 3 attempts (0-based attempt < 2).
        assert!(should_retry(SyncFailure::ScanMiss, 0));
        assert!(should_retry(SyncFailure::ScanMiss, 1));
        assert!(!should_retry(SyncFailure::ScanMiss, 2));
        // Wedged is retried at most once.
        assert!(should_retry(SyncFailure::Wedged, 0));
        assert!(!should_retry(SyncFailure::Wedged, 1));
        // Failed and Success never retry.
        assert!(!should_retry(SyncFailure::Failed, 0));
        assert!(!should_retry(SyncFailure::Success, 0));
    }

    #[test]
    fn papers_route_blocks_traversal_non_pdf_and_unindexed_filenames() {
        let dir = std::env::temp_dir().join(format!("oura-papers-sec-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();

        // Missing index.json returns {"papers": [], "available": false}.
        assert_eq!(
            read_papers_index_response(&dir),
            json!({ "papers": [], "available": false })
        );

        // Write an index.json listing only Ohayon_2017.pdf, and put BOTH Ohayon_2017.pdf
        // and Unindexed_2020.pdf on disk (plus a fake sibling secret file).
        std::fs::write(
            dir.join("index.json"),
            serde_json::to_vec(&json!({
                "papers": [
                    {
                        "citation_key": "Ohayon 2017",
                        "filename": "Ohayon_2017.pdf",
                        "title": "National Sleep Foundation sleep quality recommendations"
                    }
                ]
            }))
            .unwrap(),
        )
        .unwrap();
        let valid_pdf = b"%PDF-1.4\n1 0 obj\n<<>>\nendobj\n%%EOF\n";
        std::fs::write(dir.join("Ohayon_2017.pdf"), valid_pdf).unwrap();
        std::fs::write(dir.join("Unindexed_2020.pdf"), valid_pdf).unwrap();
        std::fs::write(dir.parent().unwrap().join("oura.key"), b"00112233445566778899aabbccddeeff").ok();

        // Traversal, percent-encoded traversal, subdirectories, hidden files, and non-PDFs -> 400 BadRequest.
        for bad in [
            "../oura.key",
            "../oura.pdf",
            "%2e%2e%2foura.key",
            "%2e%2e%2fOhayon_2017.pdf",
            "sub/Ohayon_2017.pdf",
            "sub\\Ohayon_2017.pdf",
            ".hidden.pdf",
            "oura.key",
            "index.json",
            "Ohayon..2017.pdf",
            "Ohayon_2017.pdf%00.txt",
            "",
            ".pdf",
        ] {
            let res = fetch_or_read_paper(&dir, bad, None);
            assert!(
                matches!(res, PaperOutcome::BadRequest(_)),
                "expected 400 BadRequest for {bad:?}, got {res:?}"
            );
        }

        // Valid PDF basename that is NOT in index.json -> 403 Forbidden (even if file exists on disk!).
        let unindexed = fetch_or_read_paper(&dir, "Unindexed_2020.pdf", None);
        assert!(
            matches!(unindexed, PaperOutcome::Forbidden(_)),
            "expected 403 Forbidden for unindexed file, got {unindexed:?}"
        );

        // Indexed and cached valid PDF -> 200 Pdf.
        match fetch_or_read_paper(&dir, "Ohayon_2017.pdf", None) {
            PaperOutcome::Pdf(bytes) => assert_eq!(bytes, valid_pdf),
            other => panic!("expected Pdf bytes, got {other:?}"),
        }

        let idx_resp = read_papers_index_response(&dir);
        assert_eq!(idx_resp["available"], true);
        assert_eq!(idx_resp["papers"].as_array().unwrap().len(), 1);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn papers_route_fetches_from_opencloud_verifies_pdf_magic_and_caches_atomically() {
        use std::io::{Read, Write};
        use std::net::TcpListener;

        let dir = std::env::temp_dir().join(format!("oura-papers-oc-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();

        std::fs::write(
            dir.join("index.json"),
            serde_json::to_vec(&json!({
                "papers": [
                    { "citation_key": "Boulos 2019", "filename": "Boulos_2019.pdf" },
                    { "citation_key": "HtmlPaywall 2020", "filename": "HtmlPaywall_2020.pdf" }
                ]
            }))
            .unwrap(),
        )
        .unwrap();

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = listener.local_addr().unwrap();
        let expected_auth = format!("Basic {}", base64_encode(b"reader:test-token-value"));
        let server = std::thread::spawn(move || {
            for _ in 0..2 {
                let (mut stream, _) = listener.accept().unwrap();
                let mut buf = [0u8; 2048];
                let n = stream.read(&mut buf).unwrap();
                let req = String::from_utf8_lossy(&buf[..n]);
                assert!(
                    req.lines()
                        .any(|l| l.eq_ignore_ascii_case(&format!("Authorization: {expected_auth}"))),
                    "missing Basic Auth header in request"
                );
                if req.starts_with("GET /papers/Boulos_2019.pdf ") {
                    let body = b"%PDF-1.7\n%cached-from-opencloud\n%%EOF\n";
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/pdf\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        body.len()
                    );
                    stream.write_all(resp.as_bytes()).unwrap();
                    stream.write_all(body).unwrap();
                } else {
                    let body = b"<html><body>login wall</body></html>";
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        body.len()
                    );
                    stream.write_all(resp.as_bytes()).unwrap();
                    stream.write_all(body).unwrap();
                }
            }
        });

        let cfg = OpenCloudPapersConfig {
            base_url: format!("http://{addr}/papers"),
            user: Some("reader".to_string()),
            token: Some("test-token-value".to_string()),
        };

        // 1) Valid PDF upstream -> verified, atomically cached, and returned.
        match fetch_or_read_paper(&dir, "Boulos_2019.pdf", Some(&cfg)) {
            PaperOutcome::Pdf(bytes) => {
                assert!(bytes.starts_with(b"%PDF-1.7"));
                assert!(dir.join("Boulos_2019.pdf").is_file(), "must be cached on disk");
            }
            other => panic!("expected Pdf, got {other:?}"),
        }

        // 2) HTML body masquerading as 200 OK -> rejected by %PDF- check and NOT cached!
        match fetch_or_read_paper(&dir, "HtmlPaywall_2020.pdf", Some(&cfg)) {
            PaperOutcome::UpstreamError(_) => {
                assert!(
                    !dir.join("HtmlPaywall_2020.pdf").exists(),
                    "non-PDF payload must never be written to papers cache"
                );
            }
            other => panic!("expected UpstreamError for HTML response, got {other:?}"),
        }

        server.join().unwrap();
        let _ = std::fs::remove_dir_all(&dir);
    }
}
