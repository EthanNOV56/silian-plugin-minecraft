//! Lightweight surface roaming, in-memory safe breadcrumb checkpoints, and landmark memory.
//!
//! Coordinates live strictly inside L1 memory & `mc_state.db` (`mc_landmarks`).
//! L0 responses NEVER expose coordinates or internal stack/breadcrumb terminology.

use crate::{
    l2_protocol::{BodyView, extract_stand_coords},
    lease::LeaseGuard,
    state_db::McStateDb,
    ws_client::{L2Error, L2WsClient},
};
use serde_json::{Value, json};
use std::{sync::Mutex, time::Duration};

pub const MAX_BREADCRUMBS: usize = 32;
pub const BREADCRUMB_STRIDE_BLOCKS: f64 = 12.0;

#[derive(Clone, Debug, PartialEq)]
pub struct BreadcrumbPoint {
    pub x: f64,
    pub y: f64,
    pub z: f64,
    pub dimension: String,
    pub label: String,
}

impl BreadcrumbPoint {
    pub fn dist_sq(&self, other: &Self) -> f64 {
        let dx = self.x - other.x;
        let dy = self.y - other.y;
        let dz = self.z - other.z;
        dx * dx + dy * dy + dz * dz
    }
}

/// In-memory safe return trail (never serialized with coordinates to L0).
pub struct BreadcrumbTrail {
    points: Mutex<Vec<BreadcrumbPoint>>,
}

impl Default for BreadcrumbTrail {
    fn default() -> Self {
        Self::new()
    }
}

impl BreadcrumbTrail {
    pub fn new() -> Self {
        Self {
            points: Mutex::new(Vec::new()),
        }
    }

    pub fn len(&self) -> usize {
        self.points.lock().unwrap_or_else(|e| e.into_inner()).len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    pub fn clear(&self) {
        self.points
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clear();
    }

    /// Record starting origin or a new safe checkpoint if distance >= ~12 blocks (max 32).
    pub fn record_if_far(&self, pt: BreadcrumbPoint, force: bool) -> bool {
        let mut g = self.points.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(last) = g.last() {
            if last.dimension != pt.dimension {
                g.clear();
            } else if !force
                && last.dist_sq(&pt) < (BREADCRUMB_STRIDE_BLOCKS * BREADCRUMB_STRIDE_BLOCKS)
            {
                return false;
            }
        }
        if g.len() >= MAX_BREADCRUMBS {
            g.remove(0);
        }
        g.push(pt);
        true
    }

    pub fn peek_last(&self) -> Option<BreadcrumbPoint> {
        self.points
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .last()
            .cloned()
    }

    pub fn pop_last(&self) -> Option<BreadcrumbPoint> {
        self.points.lock().unwrap_or_else(|e| e.into_inner()).pop()
    }
}

#[derive(Clone, Debug)]
pub struct ExploreOutcome {
    pub steps_taken: usize,
    pub checkpoints_recorded: usize,
    pub landmark_saved: Option<String>,
    pub cancelled: bool,
    pub summary_zh: String,
}

#[derive(Clone, Debug)]
pub struct ReturnOutcome {
    pub returned_segments: usize,
    pub remaining_segments: usize,
    pub blocked: bool,
    pub cancelled: bool,
    pub summary_zh: String,
}

fn parse_body_view(query_data: &Value) -> BodyView {
    let views = query_data.get("views").unwrap_or(query_data);
    views
        .get("body")
        .cloned()
        .and_then(|v| serde_json::from_value(v).ok())
        .unwrap_or_default()
}

/// Perform lightweight bounded surface roaming:
/// - Records starting ground point
/// - Advances up to `max_steps` (1..=5, default 3) safe surface segments (~12 blocks each)
/// - Records safe ground checkpoints & optional landmark in `mc_landmarks`
#[allow(clippy::too_many_arguments)]
pub async fn run_surface_explore(
    l2: &L2WsClient,
    db: &McStateDb,
    trail: &BreadcrumbTrail,
    guard: &LeaseGuard,
    direction: &str,
    max_steps: usize,
    landmark_name: Option<&str>,
    now_ms: i64,
    trace_id: &str,
) -> Result<ExploreOutcome, L2Error> {
    let steps_limit = max_steps.clamp(1, 5);
    let init_q = l2
        .query(
            &["body", "landmark"],
            None,
            Some(trace_id),
            Duration::from_secs(5),
        )
        .await?;
    let mut body = parse_body_view(&init_q);

    let mut checkpoints_recorded = 0usize;
    let origin = BreadcrumbPoint {
        x: body.x,
        y: body.y,
        z: body.z,
        dimension: if body.dimension.is_empty() {
            "minecraft:overworld".to_owned()
        } else {
            body.dimension.clone()
        },
        label: "出发点".to_owned(),
    };
    if trail.record_if_far(origin, true) {
        checkpoints_recorded += 1;
    }

    let (dx, dz) = match direction.trim().to_ascii_lowercase().as_str() {
        "north" | "北" => (0.0, -BREADCRUMB_STRIDE_BLOCKS),
        "south" | "南" => (0.0, BREADCRUMB_STRIDE_BLOCKS),
        "west" | "西" => (-BREADCRUMB_STRIDE_BLOCKS, 0.0),
        _ => (BREADCRUMB_STRIDE_BLOCKS, 0.0), // east / forward / default
    };

    let mut steps_taken = 0usize;
    for step_idx in 0..steps_limit {
        if guard.is_cancelled() {
            return Ok(ExploreOutcome {
                steps_taken,
                checkpoints_recorded,
                landmark_saved: None,
                cancelled: true,
                summary_zh: format!(
                    "已中止地表探索，刚才往前走了 {steps_taken} 段并记下了回程路线。"
                ),
            });
        }

        let target_x = (body.x + dx).floor() as i64;
        let target_y = body.y.floor() as i64;
        let target_z = (body.z + dz).floor() as i64;
        let fin = l2
            .run_action_and_await(
                "navigate",
                json!({
                    "kind": "point",
                    "x": target_x,
                    "y": target_y,
                    "z": target_z
                }),
                Some(trace_id),
                Some(guard.cancel_flag()),
                Some(guard.cancel_notify()),
                Duration::from_secs(15),
            )
            .await?;

        if fin.status == "cancelled" {
            return Ok(ExploreOutcome {
                steps_taken,
                checkpoints_recorded,
                landmark_saved: None,
                cancelled: true,
                summary_zh: format!("探索已停下，已走完 {steps_taken} 段路并留好了回程参考。"),
            });
        }
        if fin.status != "ok" {
            break;
        }
        steps_taken += 1;

        let post_q = l2
            .query(
                &["body", "landmark"],
                None,
                Some(trace_id),
                Duration::from_secs(5),
            )
            .await?;
        body = parse_body_view(&post_q);
        let cp = BreadcrumbPoint {
            x: body.x,
            y: body.y,
            z: body.z,
            dimension: if body.dimension.is_empty() {
                "minecraft:overworld".to_owned()
            } else {
                body.dimension.clone()
            },
            label: format!("沿途安全点{}", step_idx + 1),
        };
        if trail.record_if_far(cp, false) {
            checkpoints_recorded += 1;
        }
    }

    let saved_lm = if let Some(name) = landmark_name.map(str::trim).filter(|s| !s.is_empty()) {
        let world_key = if body.mode.is_empty() {
            "default"
        } else {
            &body.mode
        };
        let dim = if body.dimension.is_empty() {
            "minecraft:overworld"
        } else {
            &body.dimension
        };
        let _ = db.upsert_landmark(
            world_key,
            name,
            "explore",
            body.x,
            body.y,
            body.z,
            dim,
            "地表探索自动记录",
            now_ms,
        );
        Some(name.to_owned())
    } else {
        None
    };

    let summary_zh = if let Some(ref lm) = saved_lm {
        format!(
            "沿着地表向前探索了 {steps_taken} 段安全路程，并记下了地标「{lm}」，随时可以沿原路返回。"
        )
    } else {
        format!("沿着地表向前探索了 {steps_taken} 段安全路程，沿途安全路径已记好，随时可以返回。")
    };

    Ok(ExploreOutcome {
        steps_taken,
        checkpoints_recorded,
        landmark_saved: saved_lm,
        cancelled: false,
        summary_zh,
    })
}

/// Reverse along recorded safe ground checkpoints via L2 `stand` + `navigate`.
/// Stops cleanly on obstacle while retaining all unvisited checkpoints for retry.
pub async fn run_safe_return(
    l2: &L2WsClient,
    trail: &BreadcrumbTrail,
    guard: &LeaseGuard,
    trace_id: &str,
) -> Result<ReturnOutcome, L2Error> {
    if trail.is_empty() {
        return Ok(ReturnOutcome {
            returned_segments: 0,
            remaining_segments: 0,
            blocked: false,
            cancelled: false,
            summary_zh: "目前还没有记录可回退的出发路线。".to_owned(),
        });
    }

    let mut returned_segments = 0usize;
    while let Some(next_pt) = trail.peek_last() {
        if guard.is_cancelled() {
            let rem = trail.len();
            return Ok(ReturnOutcome {
                returned_segments,
                remaining_segments: rem,
                blocked: false,
                cancelled: true,
                summary_zh: format!(
                    "回程已暂停，刚才往回走了 {returned_segments} 段，剩下的返程路线还保留着。"
                ),
            });
        }

        let bx = next_pt.x.floor() as i64;
        let by = next_pt.y.floor() as i64;
        let bz = next_pt.z.floor() as i64;

        // Ask L2 `stand` for safe standing spot around the checkpoint (strict Java QUERY_FIELDS!)
        let stand_q = l2
            .query(
                &["stand"],
                Some(json!({
                    "stand": {
                        "x": bx,
                        "y": by,
                        "z": bz,
                        "max_distance": 8,
                        "check_return": true
                    }
                })),
                Some(trace_id),
                Duration::from_secs(5),
            )
            .await;
        let (nav_x, nav_y, nav_z) = stand_q
            .ok()
            .and_then(|d| extract_stand_coords(&d))
            .unwrap_or((bx, by, bz));

        let fin = l2
            .run_action_and_await(
                "navigate",
                json!({
                    "kind": "point",
                    "x": nav_x,
                    "y": nav_y,
                    "z": nav_z,
                    "exact": true
                }),
                Some(trace_id),
                Some(guard.cancel_flag()),
                Some(guard.cancel_notify()),
                Duration::from_secs(15),
            )
            .await?;

        if fin.status == "cancelled" {
            let rem = trail.len();
            return Ok(ReturnOutcome {
                returned_segments,
                remaining_segments: rem,
                blocked: false,
                cancelled: true,
                summary_zh: format!(
                    "回程已停下，已往回走 {returned_segments} 段，剩余路线保留在原处。"
                ),
            });
        }

        if fin.status != "ok" {
            // Obstacle encountered: DO NOT pop this checkpoint, retain remaining route!
            let rem = trail.len();
            return Ok(ReturnOutcome {
                returned_segments,
                remaining_segments: rem,
                blocked: true,
                cancelled: false,
                summary_zh: format!(
                    "沿安全路线往回走了 {returned_segments} 段后前方受阻，已停在原地并保留了剩余返程路线。"
                ),
            });
        }

        let _ = trail.pop_last();
        returned_segments += 1;
    }

    Ok(ReturnOutcome {
        returned_segments,
        remaining_segments: 0,
        blocked: false,
        cancelled: false,
        summary_zh: format!("已经沿着原路安全返回出发点，共回退了 {returned_segments} 段路程。"),
    })
}
