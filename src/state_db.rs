//! Independent SQLite state store (`<plugin_data_dir>/mc_state.db`).
//!
//! Uses WAL mode, `synchronous=NORMAL`, `busy_timeout=3000`, `0700`/`0600` permissions.
//! Always resets `mc_enabled=false` and `session_active=false` on startup so stale sessions
//! never survive across process restarts.

use rusqlite::{Connection, OptionalExtension, params};
use serde::{Deserialize, Serialize};
use silian_plugin_api::PluginError;
use std::{
    fs,
    path::{Path, PathBuf},
    sync::Mutex,
};
use uuid::Uuid;

#[derive(Clone, Debug, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct RuntimeKvState {
    pub mc_enabled: bool,
    pub session_active: bool,
    pub session_started_ms: i64,
    pub session_expires_ms: i64,
    pub session_owner_conv: Option<String>,
    pub session_owner_peer_id: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct StoredSkill {
    pub name: String,
    pub version: i64,
    pub description: String,
    pub spec_json: String,
    pub success_count: i64,
    pub fail_count: i64,
    pub consecutive_success: i64,
    pub milestone_reported: bool,
    pub last_outcome: Option<String>,
    pub last_summary: Option<String>,
    pub updated_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct StoredSkillVersion {
    pub name: String,
    pub version: i64,
    pub description: String,
    pub spec_json: String,
    pub created_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct StoredSkillRun {
    pub run_id: String,
    pub trace_id: String,
    pub skill_name: String,
    pub version: i64,
    pub outcome: String,
    pub completed_steps: i64,
    pub total_steps: i64,
    pub failed_step: Option<i64>,
    pub failure_code: Option<String>,
    pub delta_summary: String,
    pub elapsed_ms: i64,
    pub created_at: i64,
}

/// Internal landmark record — coordinates live STRICTLY in L1 SQLite and NEVER reach L0.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct StoredLandmark {
    pub landmark_id: String,
    pub world_key: String,
    pub name: String,
    pub kind: String,
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub dimension: String,
    pub notes: String,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct StoredEpisode {
    pub episode_id: String,
    pub started_at: i64,
    pub ended_at: i64,
    pub duration_s: i64,
    pub summary: String,
    pub highlights_json: String,
    pub affect_tags_json: String,
    pub created_at: i64,
}

pub struct McStateDb {
    path: PathBuf,
    conn: Mutex<Connection>,
}

fn db_err(ctx: &str, err: rusqlite::Error) -> PluginError {
    PluginError::Execution(format!("mc_state.db {ctx}: {err}"))
}

impl McStateDb {
    pub fn open(data_dir: &Path) -> Result<Self, PluginError> {
        fs::create_dir_all(data_dir)
            .map_err(|e| PluginError::Execution(format!("create mc data dir failed: {e}")))?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(data_dir, fs::Permissions::from_mode(0o700));
        }

        let db_path = data_dir.join("mc_state.db");
        let conn = Connection::open(&db_path).map_err(|e| db_err("open", e))?;
        conn.execute_batch(
            "
            PRAGMA journal_mode = WAL;
            PRAGMA synchronous = NORMAL;
            PRAGMA busy_timeout = 3000;
            PRAGMA foreign_keys = ON;

            CREATE TABLE IF NOT EXISTS mc_kv (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS mc_skills (
                name TEXT PRIMARY KEY,
                version INTEGER NOT NULL DEFAULT 1,
                description TEXT NOT NULL DEFAULT '',
                spec_json TEXT NOT NULL,
                success_count INTEGER NOT NULL DEFAULT 0,
                fail_count INTEGER NOT NULL DEFAULT 0,
                consecutive_success INTEGER NOT NULL DEFAULT 0,
                milestone_reported INTEGER NOT NULL DEFAULT 0,
                last_outcome TEXT,
                last_summary TEXT,
                updated_at INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS mc_skill_versions (
                name TEXT NOT NULL,
                version INTEGER NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                spec_json TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                PRIMARY KEY (name, version)
            );

            CREATE TABLE IF NOT EXISTS mc_skill_runs (
                run_id TEXT PRIMARY KEY,
                trace_id TEXT NOT NULL,
                skill_name TEXT NOT NULL,
                version INTEGER NOT NULL,
                outcome TEXT NOT NULL,
                completed_steps INTEGER NOT NULL,
                total_steps INTEGER NOT NULL,
                failed_step INTEGER,
                failure_code TEXT,
                delta_summary TEXT NOT NULL DEFAULT '',
                elapsed_ms INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_mc_skill_runs_name_time
                ON mc_skill_runs(skill_name, created_at DESC);

            CREATE TABLE IF NOT EXISTS mc_landmarks (
                landmark_id TEXT PRIMARY KEY,
                world_key TEXT NOT NULL,
                name TEXT NOT NULL,
                kind TEXT NOT NULL,
                x REAL NOT NULL,
                y REAL NOT NULL,
                z REAL NOT NULL,
                dimension TEXT NOT NULL,
                notes TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE UNIQUE INDEX IF NOT EXISTS idx_mc_landmarks_world_name
                ON mc_landmarks(world_key, name);

            CREATE TABLE IF NOT EXISTS mc_episodes (
                episode_id TEXT PRIMARY KEY,
                started_at INTEGER NOT NULL,
                ended_at INTEGER NOT NULL,
                duration_s INTEGER NOT NULL,
                summary TEXT NOT NULL,
                highlights_json TEXT NOT NULL DEFAULT '[]',
                affect_tags_json TEXT NOT NULL DEFAULT '[]',
                created_at INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_mc_episodes_created
                ON mc_episodes(created_at DESC);
            ",
        )
        .map_err(|e| db_err("schema", e))?;

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&db_path, fs::Permissions::from_mode(0o600));
        }

        let db = Self {
            path: db_path,
            conn: Mutex::new(conn),
        };
        // Startup contract: ALWAYS reset mc_enabled=false & session_active=false.
        db.save_runtime_state(&RuntimeKvState::default())?;
        Ok(db)
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    pub fn save_runtime_state(&self, state: &RuntimeKvState) -> Result<(), PluginError> {
        let encoded = serde_json::to_string(state)
            .map_err(|e| PluginError::Execution(format!("encode kv state: {e}")))?;
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.execute(
            "INSERT INTO mc_kv(key, value) VALUES('state', ?1)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            params![encoded],
        )
        .map_err(|e| db_err("save_runtime_state", e))?;
        Ok(())
    }

    pub fn load_runtime_state(&self) -> Result<RuntimeKvState, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let raw: Option<String> = conn
            .query_row("SELECT value FROM mc_kv WHERE key = 'state'", [], |r| {
                r.get(0)
            })
            .optional()
            .map_err(|e| db_err("load_runtime_state", e))?;
        match raw {
            Some(s) => Ok(serde_json::from_str(&s).unwrap_or_default()),
            None => Ok(RuntimeKvState::default()),
        }
    }

    pub fn upsert_skill(
        &self,
        name: &str,
        description: &str,
        spec_json: &str,
        now_ms: i64,
    ) -> Result<StoredSkill, PluginError> {
        let mut conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let tx = conn.transaction().map_err(|e| db_err("tx", e))?;
        let existing_ver: Option<i64> = tx
            .query_row(
                "SELECT version FROM mc_skills WHERE name = ?1",
                params![name],
                |r| r.get(0),
            )
            .optional()
            .map_err(|e| db_err("select skill version", e))?;

        let new_ver = existing_ver.map_or(1, |v| v.saturating_add(1));
        if existing_ver.is_some() {
            tx.execute(
                "UPDATE mc_skills
                 SET version = ?2, description = ?3, spec_json = ?4, updated_at = ?5
                 WHERE name = ?1",
                params![name, new_ver, description, spec_json, now_ms],
            )
            .map_err(|e| db_err("update skill", e))?;
        } else {
            tx.execute(
                "INSERT INTO mc_skills(name, version, description, spec_json, updated_at)
                 VALUES(?1, ?2, ?3, ?4, ?5)",
                params![name, new_ver, description, spec_json, now_ms],
            )
            .map_err(|e| db_err("insert skill", e))?;
        }
        tx.execute(
            "INSERT INTO mc_skill_versions(name, version, description, spec_json, created_at)
             VALUES(?1, ?2, ?3, ?4, ?5)",
            params![name, new_ver, description, spec_json, now_ms],
        )
        .map_err(|e| db_err("insert skill version", e))?;
        tx.commit().map_err(|e| db_err("commit skill", e))?;

        drop(conn);
        self.get_skill(name)?
            .ok_or_else(|| PluginError::Execution("skill disappeared after upsert".into()))
    }

    pub fn get_skill(&self, name: &str) -> Result<Option<StoredSkill>, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row(
            "SELECT name, version, description, spec_json, success_count, fail_count,
                    consecutive_success, milestone_reported, last_outcome, last_summary, updated_at
             FROM mc_skills WHERE name = ?1",
            params![name],
            |r| {
                Ok(StoredSkill {
                    name: r.get(0)?,
                    version: r.get(1)?,
                    description: r.get(2)?,
                    spec_json: r.get(3)?,
                    success_count: r.get(4)?,
                    fail_count: r.get(5)?,
                    consecutive_success: r.get(6)?,
                    milestone_reported: r.get::<_, i64>(7)? != 0,
                    last_outcome: r.get(8)?,
                    last_summary: r.get(9)?,
                    updated_at: r.get(10)?,
                })
            },
        )
        .optional()
        .map_err(|e| db_err("get_skill", e))
    }

    pub fn list_skills(&self) -> Result<Vec<StoredSkill>, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let mut stmt = conn
            .prepare(
                "SELECT name, version, description, spec_json, success_count, fail_count,
                        consecutive_success, milestone_reported, last_outcome, last_summary, updated_at
                 FROM mc_skills
                 ORDER BY success_count DESC, updated_at DESC, name ASC",
            )
            .map_err(|e| db_err("prepare list_skills", e))?;
        let rows = stmt
            .query_map([], |r| {
                Ok(StoredSkill {
                    name: r.get(0)?,
                    version: r.get(1)?,
                    description: r.get(2)?,
                    spec_json: r.get(3)?,
                    success_count: r.get(4)?,
                    fail_count: r.get(5)?,
                    consecutive_success: r.get(6)?,
                    milestone_reported: r.get::<_, i64>(7)? != 0,
                    last_outcome: r.get(8)?,
                    last_summary: r.get(9)?,
                    updated_at: r.get(10)?,
                })
            })
            .map_err(|e| db_err("query list_skills", e))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row.map_err(|e| db_err("row list_skills", e))?);
        }
        Ok(out)
    }

    pub fn list_skill_versions(&self, name: &str) -> Result<Vec<StoredSkillVersion>, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let mut stmt = conn
            .prepare(
                "SELECT name, version, description, spec_json, created_at
                 FROM mc_skill_versions WHERE name = ?1
                 ORDER BY version DESC",
            )
            .map_err(|e| db_err("prepare list_skill_versions", e))?;
        let rows = stmt
            .query_map(params![name], |r| {
                Ok(StoredSkillVersion {
                    name: r.get(0)?,
                    version: r.get(1)?,
                    description: r.get(2)?,
                    spec_json: r.get(3)?,
                    created_at: r.get(4)?,
                })
            })
            .map_err(|e| db_err("query list_skill_versions", e))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row.map_err(|e| db_err("row list_skill_versions", e))?);
        }
        Ok(out)
    }

    pub fn rollback_skill(
        &self,
        name: &str,
        target_version: i64,
        now_ms: i64,
    ) -> Result<StoredSkill, PluginError> {
        let mut conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let tx = conn.transaction().map_err(|e| db_err("rollback tx", e))?;
        let target: Option<(String, String)> = tx
            .query_row(
                "SELECT description, spec_json FROM mc_skill_versions WHERE name = ?1 AND version = ?2",
                params![name, target_version],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()
            .map_err(|e| db_err("select target version", e))?;
        let Some((desc, spec_json)) = target else {
            return Err(PluginError::InvalidArgs(format!(
                "未找到技能「{name}」的第 {target_version} 版。"
            )));
        };
        let current_ver: i64 = tx
            .query_row(
                "SELECT version FROM mc_skills WHERE name = ?1",
                params![name],
                |r| r.get(0),
            )
            .map_err(|e| db_err("select current version", e))?;
        let next_ver = current_ver.saturating_add(1);
        tx.execute(
            "UPDATE mc_skills SET version = ?2, description = ?3, spec_json = ?4, updated_at = ?5 WHERE name = ?1",
            params![name, next_ver, desc, spec_json, now_ms],
        )
        .map_err(|e| db_err("rollback update", e))?;
        tx.execute(
            "INSERT INTO mc_skill_versions(name, version, description, spec_json, created_at)
             VALUES(?1, ?2, ?3, ?4, ?5)",
            params![name, next_ver, desc, spec_json, now_ms],
        )
        .map_err(|e| db_err("rollback insert version", e))?;
        tx.commit().map_err(|e| db_err("rollback commit", e))?;
        drop(conn);
        self.get_skill(name)?
            .ok_or_else(|| PluginError::Execution("skill disappeared after rollback".into()))
    }

    pub fn delete_skill(&self, name: &str) -> Result<bool, PluginError> {
        let mut conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let tx = conn.transaction().map_err(|e| db_err("delete tx", e))?;
        let affected = tx
            .execute("DELETE FROM mc_skills WHERE name = ?1", params![name])
            .map_err(|e| db_err("delete skill", e))?;
        tx.execute(
            "DELETE FROM mc_skill_versions WHERE name = ?1",
            params![name],
        )
        .map_err(|e| db_err("delete skill versions", e))?;
        tx.commit().map_err(|e| db_err("delete commit", e))?;
        Ok(affected > 0)
    }

    /// Record a skill run and update success/fail/milestone counters.
    /// Returns `true` if this run newly achieved the consecutive-success mastery milestone (3 in a row).
    pub fn record_skill_run(
        &self,
        run: &StoredSkillRun,
        summary_text: &str,
    ) -> Result<bool, PluginError> {
        let mut conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let tx = conn.transaction().map_err(|e| db_err("run tx", e))?;
        tx.execute(
            "INSERT INTO mc_skill_runs(
                run_id, trace_id, skill_name, version, outcome,
                completed_steps, total_steps, failed_step, failure_code,
                delta_summary, elapsed_ms, created_at
             ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
            params![
                run.run_id,
                run.trace_id,
                run.skill_name,
                run.version,
                run.outcome,
                run.completed_steps,
                run.total_steps,
                run.failed_step,
                run.failure_code,
                run.delta_summary,
                run.elapsed_ms,
                run.created_at
            ],
        )
        .map_err(|e| db_err("insert skill run", e))?;

        let mut reached_milestone = false;
        let current: Option<(i64, i64, i64, i64)> = tx
            .query_row(
                "SELECT success_count, fail_count, consecutive_success, milestone_reported
                 FROM mc_skills WHERE name = ?1",
                params![run.skill_name],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
            )
            .optional()
            .map_err(|e| db_err("select skill counters", e))?;

        if let Some((succ, fail, consec, reported)) = current {
            let is_ok = run.outcome == "ok";
            let new_succ = if is_ok { succ.saturating_add(1) } else { succ };
            let new_fail = if is_ok { fail } else { fail.saturating_add(1) };
            let new_consec = if is_ok { consec.saturating_add(1) } else { 0 };
            let mut new_reported = reported;
            if is_ok && new_consec >= 3 && reported == 0 {
                reached_milestone = true;
                new_reported = 1;
            }
            tx.execute(
                "UPDATE mc_skills
                 SET success_count = ?2, fail_count = ?3, consecutive_success = ?4,
                     milestone_reported = ?5, last_outcome = ?6, last_summary = ?7, updated_at = ?8
                 WHERE name = ?1",
                params![
                    run.skill_name,
                    new_succ,
                    new_fail,
                    new_consec,
                    new_reported,
                    run.outcome,
                    summary_text,
                    run.created_at
                ],
            )
            .map_err(|e| db_err("update skill counters", e))?;
        }
        tx.commit().map_err(|e| db_err("commit skill run", e))?;
        Ok(reached_milestone)
    }

    pub fn list_skill_runs(
        &self,
        skill_name: &str,
        limit: usize,
    ) -> Result<Vec<StoredSkillRun>, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let mut stmt = conn
            .prepare(
                "SELECT run_id, trace_id, skill_name, version, outcome,
                        completed_steps, total_steps, failed_step, failure_code,
                        delta_summary, elapsed_ms, created_at
                 FROM mc_skill_runs
                 WHERE skill_name = ?1
                 ORDER BY created_at DESC
                 LIMIT ?2",
            )
            .map_err(|e| db_err("prepare list_skill_runs", e))?;
        let rows = stmt
            .query_map(params![skill_name, limit as i64], |r| {
                Ok(StoredSkillRun {
                    run_id: r.get(0)?,
                    trace_id: r.get(1)?,
                    skill_name: r.get(2)?,
                    version: r.get(3)?,
                    outcome: r.get(4)?,
                    completed_steps: r.get(5)?,
                    total_steps: r.get(6)?,
                    failed_step: r.get(7)?,
                    failure_code: r.get(8)?,
                    delta_summary: r.get(9)?,
                    elapsed_ms: r.get(10)?,
                    created_at: r.get(11)?,
                })
            })
            .map_err(|e| db_err("query list_skill_runs", e))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row.map_err(|e| db_err("row list_skill_runs", e))?);
        }
        Ok(out)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn upsert_landmark(
        &self,
        world_key: &str,
        name: &str,
        kind: &str,
        x: f64,
        y: f64,
        z: f64,
        dimension: &str,
        notes: &str,
        now_ms: i64,
    ) -> Result<StoredLandmark, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let existing_id: Option<(String, i64)> = conn
            .query_row(
                "SELECT landmark_id, created_at FROM mc_landmarks WHERE world_key = ?1 AND name = ?2",
                params![world_key, name],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()
            .map_err(|e| db_err("select landmark", e))?;
        let (landmark_id, created_at) = match existing_id {
            Some((id, ts)) => {
                conn.execute(
                    "UPDATE mc_landmarks
                     SET kind = ?3, x = ?4, y = ?5, z = ?6, dimension = ?7, notes = ?8, updated_at = ?9
                     WHERE landmark_id = ?1 AND world_key = ?2",
                    params![id, world_key, kind, x, y, z, dimension, notes, now_ms],
                )
                .map_err(|e| db_err("update landmark", e))?;
                (id, ts)
            }
            None => {
                let id = format!("lm-{}", Uuid::new_v4().simple());
                conn.execute(
                    "INSERT INTO mc_landmarks(
                        landmark_id, world_key, name, kind, x, y, z, dimension, notes, created_at, updated_at
                     ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
                    params![id, world_key, name, kind, x, y, z, dimension, notes, now_ms, now_ms],
                )
                .map_err(|e| db_err("insert landmark", e))?;
                (id, now_ms)
            }
        };
        Ok(StoredLandmark {
            landmark_id,
            world_key: world_key.to_owned(),
            name: name.to_owned(),
            kind: kind.to_owned(),
            x,
            y,
            z,
            dimension: dimension.to_owned(),
            notes: notes.to_owned(),
            created_at,
            updated_at: now_ms,
        })
    }

    pub fn list_landmarks(
        &self,
        world_key: Option<&str>,
    ) -> Result<Vec<StoredLandmark>, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let mut out = Vec::new();
        if let Some(wk) = world_key {
            let mut stmt = conn
                .prepare(
                    "SELECT landmark_id, world_key, name, kind, x, y, z, dimension, notes, created_at, updated_at
                     FROM mc_landmarks WHERE world_key = ?1 ORDER BY updated_at DESC",
                )
                .map_err(|e| db_err("prepare list_landmarks", e))?;
            let rows = stmt
                .query_map(params![wk], |r| {
                    Ok(StoredLandmark {
                        landmark_id: r.get(0)?,
                        world_key: r.get(1)?,
                        name: r.get(2)?,
                        kind: r.get(3)?,
                        x: r.get(4)?,
                        y: r.get(5)?,
                        z: r.get(6)?,
                        dimension: r.get(7)?,
                        notes: r.get(8)?,
                        created_at: r.get(9)?,
                        updated_at: r.get(10)?,
                    })
                })
                .map_err(|e| db_err("query list_landmarks", e))?;
            for row in rows {
                out.push(row.map_err(|e| db_err("row list_landmarks", e))?);
            }
        } else {
            let mut stmt = conn
                .prepare(
                    "SELECT landmark_id, world_key, name, kind, x, y, z, dimension, notes, created_at, updated_at
                     FROM mc_landmarks ORDER BY updated_at DESC",
                )
                .map_err(|e| db_err("prepare list_landmarks_all", e))?;
            let rows = stmt
                .query_map([], |r| {
                    Ok(StoredLandmark {
                        landmark_id: r.get(0)?,
                        world_key: r.get(1)?,
                        name: r.get(2)?,
                        kind: r.get(3)?,
                        x: r.get(4)?,
                        y: r.get(5)?,
                        z: r.get(6)?,
                        dimension: r.get(7)?,
                        notes: r.get(8)?,
                        created_at: r.get(9)?,
                        updated_at: r.get(10)?,
                    })
                })
                .map_err(|e| db_err("query list_landmarks_all", e))?;
            for row in rows {
                out.push(row.map_err(|e| db_err("row list_landmarks_all", e))?);
            }
        }
        Ok(out)
    }

    pub fn find_landmark_by_name(
        &self,
        query: &str,
    ) -> Result<Option<StoredLandmark>, PluginError> {
        let q = query.trim().to_lowercase();
        if q.is_empty() {
            return Ok(None);
        }
        let all = self.list_landmarks(None)?;
        if let Some(exact) = all.iter().find(|l| l.name.to_lowercase() == q) {
            return Ok(Some(exact.clone()));
        }
        Ok(all
            .into_iter()
            .find(|l| l.name.to_lowercase().contains(&q) || l.kind.to_lowercase().contains(&q)))
    }

    pub fn insert_episode(
        &self,
        started_at: i64,
        ended_at: i64,
        summary: &str,
        highlights: &[String],
        affect_tags: &[String],
        now_ms: i64,
    ) -> Result<StoredEpisode, PluginError> {
        let episode_id = format!("ep-{}", Uuid::new_v4().simple());
        let duration_s = ((ended_at.saturating_sub(started_at)).max(0)) / 1_000;
        let highlights_json = serde_json::to_string(highlights).unwrap_or_else(|_| "[]".to_owned());
        let affect_tags_json =
            serde_json::to_string(affect_tags).unwrap_or_else(|_| "[]".to_owned());
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.execute(
            "INSERT INTO mc_episodes(
                episode_id, started_at, ended_at, duration_s, summary,
                highlights_json, affect_tags_json, created_at
             ) VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
            params![
                episode_id,
                started_at,
                ended_at,
                duration_s,
                summary,
                highlights_json,
                affect_tags_json,
                now_ms
            ],
        )
        .map_err(|e| db_err("insert_episode", e))?;
        Ok(StoredEpisode {
            episode_id,
            started_at,
            ended_at,
            duration_s,
            summary: summary.to_owned(),
            highlights_json,
            affect_tags_json,
            created_at: now_ms,
        })
    }

    pub fn latest_episode(&self) -> Result<Option<StoredEpisode>, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row(
            "SELECT episode_id, started_at, ended_at, duration_s, summary,
                    highlights_json, affect_tags_json, created_at
             FROM mc_episodes ORDER BY created_at DESC LIMIT 1",
            [],
            |r| {
                Ok(StoredEpisode {
                    episode_id: r.get(0)?,
                    started_at: r.get(1)?,
                    ended_at: r.get(2)?,
                    duration_s: r.get(3)?,
                    summary: r.get(4)?,
                    highlights_json: r.get(5)?,
                    affect_tags_json: r.get(6)?,
                    created_at: r.get(7)?,
                })
            },
        )
        .optional()
        .map_err(|e| db_err("latest_episode", e))
    }

    pub fn count_episodes(&self) -> Result<i64, PluginError> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row("SELECT COUNT(*) FROM mc_episodes", [], |r| r.get(0))
            .map_err(|e| db_err("count_episodes", e))
    }
}
