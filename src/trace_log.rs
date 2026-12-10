//! Structured JSONL trace logger for `silian-plugin-minecraft`.
//!
//! Writes `<plugin_data_dir>/logs/mc-trace.jsonl` with `0600` permissions (on Unix),
//! size-based rotation, and strict secret scrubbing (never logs tokens or raw sensitive chat).

use serde_json::{Value, json};
use std::{
    fs::{self, OpenOptions},
    io::Write,
    path::{Path, PathBuf},
    sync::Mutex,
};
use uuid::Uuid;

const MAX_TRACE_FILE_BYTES: u64 = 2 * 1024 * 1024; // 2 MiB per rotated log segment
const MAX_ROTATED_FILES: usize = 3;

#[derive(Clone, Debug)]
pub struct TraceRecord<'a> {
    pub ts_ms: i64,
    pub trace_id: &'a str,
    pub event: &'a str,
    pub tool: Option<&'a str>,
    pub skill: Option<&'a str>,
    pub l2_op: Option<&'a str>,
    pub elapsed_ms: Option<u64>,
    pub status: &'a str,
    pub error_code: Option<&'a str>,
}

pub struct TraceLogger {
    log_path: PathBuf,
    secrets: Mutex<Vec<String>>,
    last_trace_id: Mutex<Option<String>>,
    write_lock: Mutex<()>,
}

impl TraceLogger {
    pub fn open(data_dir: &Path) -> Self {
        let logs_dir = data_dir.join("logs");
        let _ = fs::create_dir_all(&logs_dir);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&logs_dir, fs::Permissions::from_mode(0o700));
        }
        Self {
            log_path: logs_dir.join("mc-trace.jsonl"),
            secrets: Mutex::new(Vec::new()),
            last_trace_id: Mutex::new(None),
            write_lock: Mutex::new(()),
        }
    }

    pub fn register_secret(&self, token: &str) {
        let trimmed = token.trim();
        if trimmed.is_empty() {
            return;
        }
        let mut g = self.secrets.lock().unwrap_or_else(|e| e.into_inner());
        if !g.iter().any(|s| s == trimmed) {
            g.push(trimmed.to_owned());
        }
    }

    pub fn new_trace_id() -> String {
        let raw = Uuid::new_v4().simple().to_string();
        let short: String = raw.chars().take(12).collect();
        format!("tr-{short}")
    }

    pub fn last_trace_id(&self) -> Option<String> {
        self.last_trace_id
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
    }

    pub fn log_path(&self) -> &Path {
        &self.log_path
    }

    pub fn record(&self, rec: &TraceRecord<'_>) {
        {
            let mut last = self.last_trace_id.lock().unwrap_or_else(|e| e.into_inner());
            *last = Some(rec.trace_id.to_owned());
        }
        let secrets = self
            .secrets
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        let sanitize = |opt: Option<&str>| -> Value {
            match opt {
                Some(s) => {
                    let mut out = s.to_owned();
                    for sec in &secrets {
                        if !sec.is_empty() {
                            out = out.replace(sec, "[REDACTED]");
                        }
                    }
                    Value::String(out)
                }
                None => Value::Null,
            }
        };

        let entry = json!({
            "ts_ms": rec.ts_ms,
            "trace_id": rec.trace_id,
            "event": rec.event,
            "tool": sanitize(rec.tool),
            "skill": sanitize(rec.skill),
            "l2_op": sanitize(rec.l2_op),
            "elapsed_ms": rec.elapsed_ms,
            "status": rec.status,
            "error_code": sanitize(rec.error_code),
        });
        let Ok(mut line) = serde_json::to_string(&entry) else {
            return;
        };
        for sec in &secrets {
            if !sec.is_empty() {
                line = line.replace(sec, "[REDACTED]");
            }
        }
        line.push('\n');

        let _guard = self.write_lock.lock().unwrap_or_else(|e| e.into_inner());
        self.rotate_if_needed();
        if let Ok(mut file) = OpenOptions::new()
            .create(true)
            .append(true)
            .open(&self.log_path)
        {
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = file.set_permissions(fs::Permissions::from_mode(0o600));
            }
            let _ = file.write_all(line.as_bytes());
        }
    }

    fn rotate_if_needed(&self) {
        let Ok(meta) = fs::metadata(&self.log_path) else {
            return;
        };
        if meta.len() < MAX_TRACE_FILE_BYTES {
            return;
        }
        for idx in (1..MAX_ROTATED_FILES).rev() {
            let src = self.log_path.with_extension(format!("jsonl.{idx}"));
            let dst = self.log_path.with_extension(format!("jsonl.{}", idx + 1));
            if src.exists() {
                let _ = fs::rename(&src, &dst);
            }
        }
        let first = self.log_path.with_extension("jsonl.1");
        let _ = fs::rename(&self.log_path, &first);
    }
}
