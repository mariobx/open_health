use std::io::{BufRead, BufReader, Write};
use std::process::{Command, Stdio};
use std::time::SystemTime;

use oura_store::storage::Store;
use serde_json::{json, Value};

#[test]
fn oura_mcp_stdio_subcommand_completes_handshake_and_tool_calls_without_stdout_pollution() {
    let nonce = SystemTime::now()
        .duration_since(SystemTime::UNIX_EPOCH)
        .unwrap()
        .as_nanos();
    let dir = std::env::temp_dir().join(format!("oura-mcp-cli-e2e-{}-{nonce}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();

    let db = dir.join("oura.db");
    {
        let _ = Store::open(&db).unwrap();
    }
    let conn = rusqlite::Connection::open(&db).unwrap();
    let anchor_unix = 1_785_000_000_i64;
    conn.execute(
        "INSERT INTO device (serial, hardware_id, firmware, api_version, mac, updated_unix)
         VALUES ('E2ESERIAL', 'gen5', '2.1.25', '2.1.0', '11:22:33:44:55:66', ?1)",
        rusqlite::params![anchor_unix + 100],
    )
    .unwrap();
    conn.execute(
        "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
         VALUES ('E2ESERIAL', 66, 'time_sync', 0, X'00000000', ?1, ?2)",
        rusqlite::params![format!("{{\"unix_time\":{anchor_unix}}}"), anchor_unix],
    )
    .unwrap();
    conn.execute(
        "INSERT INTO events (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix)
         VALUES ('E2ESERIAL', 80, 'activity_information', 600, X'000B28',
                 '{\"state\":0,\"met\":[1.1,4.0]}', ?1)",
        rusqlite::params![anchor_unix + 120],
    )
    .unwrap();
    drop(conn);

    // Mark oura.db read-only at the filesystem level (0444) to prove `oura mcp` never
    // opens SQLite for writing!
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&db, std::fs::Permissions::from_mode(0o444)).unwrap();
    }

    let widgets_path = dir.join("widgets_catalog.json");
    std::fs::write(
        &widgets_path,
        serde_json::to_vec(&json!({
            "widgets": [
                {
                    "id": "activity:activity_energy_pal",
                    "title": "Energy & PAL",
                    "domain": "activity",
                    "plainSubtitle": "Active vs resting calories.",
                    "whatItMeans": "Integrates movement intensity above rest.",
                    "whatMovesIt": "Brisk walks and workouts.",
                    "trustLevel": "estimate",
                    "citationKeys": ["Ainsworth 2011"],
                    "opencloudPapers": []
                }
            ]
        }))
        .unwrap(),
    )
    .unwrap();

    let papers_dir = dir.join("papers-cache");
    std::fs::create_dir_all(&papers_dir).unwrap();

    let bin = env!("CARGO_BIN_EXE_oura");
    let mut child = Command::new(bin)
        .arg("--db")
        .arg(&db)
        .arg("mcp")
        .arg("--tz-offset")
        .arg("0")
        .arg("--widgets-catalog")
        .arg(&widgets_path)
        .arg("--papers-dir")
        .arg(&papers_dir)
        .env("RUST_LOG", "info")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawning `oura mcp`");

    let mut stdin = child.stdin.take().unwrap();
    let mut stdout = BufReader::new(child.stdout.take().unwrap());

    fn send_and_recv(
        stdin: &mut std::process::ChildStdin,
        stdout: &mut BufReader<std::process::ChildStdout>,
        req: Value,
    ) -> Value {
        writeln!(stdin, "{req}").unwrap();
        stdin.flush().unwrap();
        let mut line = String::new();
        let n = stdout.read_line(&mut line).unwrap();
        assert!(n > 0, "unexpected EOF on `oura mcp` stdout");
        serde_json::from_str::<Value>(line.trim())
            .unwrap_or_else(|e| panic!("non-JSON output on stdout: {line:?} ({e})"))
    }

    // 1. initialize
    let init_resp = send_and_recv(
        &mut stdin,
        &mut stdout,
        json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": "initialize",
            "params": {
                "protocolVersion": "2025-03-26",
                "capabilities": {},
                "clientInfo": { "name": "e2e-test", "version": "1.0" }
            }
        }),
    );
    assert_eq!(init_resp["id"], 1);
    assert_eq!(init_resp["result"]["protocolVersion"], "2025-03-26");

    // 2. notifications/initialized (must NOT emit a response line)
    writeln!(
        stdin,
        "{}",
        json!({ "jsonrpc": "2.0", "method": "notifications/initialized" })
    )
    .unwrap();
    stdin.flush().unwrap();

    // 3. tools/list (response id must be 2, proving notifications/initialized emitted nothing)
    let list_resp = send_and_recv(
        &mut stdin,
        &mut stdout,
        json!({
            "jsonrpc": "2.0",
            "id": 2,
            "method": "tools/list"
        }),
    );
    assert_eq!(list_resp["id"], 2);
    assert_eq!(list_resp["result"]["tools"].as_array().unwrap().len(), 10);
    assert!(
        list_resp["result"]["tools"]
            .as_array()
            .unwrap()
            .iter()
            .any(|t| t["name"] == "get_intraday_biometrics"),
        "expected get_intraday_biometrics tool"
    );

    // 4. tools/call on read-only 0444 database
    let call_resp = send_and_recv(
        &mut stdin,
        &mut stdout,
        json!({
            "jsonrpc": "2.0",
            "id": 3,
            "method": "tools/call",
            "params": {
                "name": "get_widget_snapshot",
                "arguments": { "widget_id": "activity:activity_energy_pal", "days": 7 }
            }
        }),
    );
    assert_eq!(call_resp["id"], 3);
    assert_eq!(call_resp["result"]["isError"], false);
    assert_eq!(
        call_resp["result"]["structuredContent"]["widget_id"],
        "activity:activity_energy_pal"
    );
    assert_eq!(
        call_resp["result"]["structuredContent"]["live_data"]["available"],
        true
    );

    drop(stdin);
    let status = child.wait().unwrap();
    assert!(status.success());

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(&db, std::fs::Permissions::from_mode(0o644));
    }
    let _ = std::fs::remove_dir_all(&dir);
}
