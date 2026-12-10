//! Exclusive body Lease & priority preemption manager.
//!
//! Priority ladder:
//! `BackgroundTask(10) < UserAction(20) < SurvivalReflex(30) < EmergencyStop(40)`.
//! Never holds any `std::sync::Mutex` across `.await`.

use crate::ws_client::L2WsClient;
use std::{
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, AtomicU64, Ordering},
    },
    time::Duration,
};
use tokio::sync::Notify;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
#[repr(u8)]
pub enum LeasePriority {
    BackgroundTask = 10,
    UserAction = 20,
    SurvivalReflex = 30,
    EmergencyStop = 40,
}

impl LeasePriority {
    pub fn label_zh(&self) -> &'static str {
        match self {
            Self::BackgroundTask => "后台任务",
            Self::UserAction => "即时动作",
            Self::SurvivalReflex => "安全自保",
            Self::EmergencyStop => "紧急停止",
        }
    }
}

#[derive(Clone, Debug)]
pub struct ActiveLeaseInfo {
    pub lease_id: u64,
    pub label: String,
    pub priority: LeasePriority,
}

struct ActiveLeaseSlot {
    lease_id: u64,
    label: String,
    priority: LeasePriority,
    cancel_flag: Arc<AtomicBool>,
    cancel_notify: Arc<Notify>,
    done_notify: Arc<Notify>,
    cancel_reason: Arc<Mutex<Option<String>>>,
}

/// Exclusive ownership token for the Minecraft avatar body.
/// Automatically releases the lease and notifies waiters when dropped.
pub struct LeaseGuard {
    lease_id: u64,
    label: String,
    priority: LeasePriority,
    cancel_flag: Arc<AtomicBool>,
    cancel_notify: Arc<Notify>,
    done_notify: Arc<Notify>,
    cancel_reason: Arc<Mutex<Option<String>>>,
    manager: Arc<BodyLeaseManager>,
}

impl LeaseGuard {
    pub fn lease_id(&self) -> u64 {
        self.lease_id
    }

    pub fn label(&self) -> &str {
        &self.label
    }

    pub fn priority(&self) -> LeasePriority {
        self.priority
    }

    pub fn cancel_flag(&self) -> &Arc<AtomicBool> {
        &self.cancel_flag
    }

    pub fn cancel_notify(&self) -> &Arc<Notify> {
        &self.cancel_notify
    }

    pub fn is_cancelled(&self) -> bool {
        self.cancel_flag.load(Ordering::Acquire)
    }

    pub fn cancel_reason(&self) -> Option<String> {
        self.cancel_reason
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
    }
}

impl Drop for LeaseGuard {
    fn drop(&mut self) {
        self.manager.release(self.lease_id);
        self.done_notify.notify_waiters();
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LeaseError {
    Busy { active_label: String },
    PreemptTimeout { active_label: String },
}

impl LeaseError {
    pub fn message_zh(&self) -> String {
        match self {
            Self::Busy { active_label } => {
                format!("当前正在执行「{active_label}」，请等它结束或先停止后再试。")
            }
            Self::PreemptTimeout { active_label } => {
                format!("等待「{active_label}」停下超时，请稍后再试或执行急停。")
            }
        }
    }
}

pub struct BodyLeaseManager {
    next_id: AtomicU64,
    active: Mutex<Option<ActiveLeaseSlot>>,
    last_cancelled_reason: Mutex<Option<String>>,
}

impl BodyLeaseManager {
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            next_id: AtomicU64::new(1),
            active: Mutex::new(None),
            last_cancelled_reason: Mutex::new(None),
        })
    }

    pub fn active_info(&self) -> Option<ActiveLeaseInfo> {
        let g = self.active.lock().unwrap_or_else(|e| e.into_inner());
        g.as_ref().map(|slot| ActiveLeaseInfo {
            lease_id: slot.lease_id,
            label: slot.label.clone(),
            priority: slot.priority,
        })
    }

    pub fn last_cancelled_reason(&self) -> Option<String> {
        self.last_cancelled_reason
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
    }

    fn release(&self, lease_id: u64) {
        let mut g = self.active.lock().unwrap_or_else(|e| e.into_inner());
        if g.as_ref().is_some_and(|slot| slot.lease_id == lease_id) {
            *g = None;
        }
    }

    /// Acquire the exclusive body Lease, preempting a lower-priority holder if permitted.
    pub async fn acquire(
        self: &Arc<Self>,
        label: impl Into<String>,
        priority: LeasePriority,
        l2: Option<&L2WsClient>,
        trace_id: Option<&str>,
    ) -> Result<LeaseGuard, LeaseError> {
        let label = label.into();
        let preempt_target = {
            let mut g = self.active.lock().unwrap_or_else(|e| e.into_inner());
            if let Some(ref current) = *g {
                if priority > current.priority {
                    current.cancel_flag.store(true, Ordering::Release);
                    {
                        let mut r = current
                            .cancel_reason
                            .lock()
                            .unwrap_or_else(|e| e.into_inner());
                        *r = Some(format!("preempted_by:{label}"));
                    }
                    current.cancel_notify.notify_waiters();
                    Some((
                        current.lease_id,
                        current.label.clone(),
                        Arc::clone(&current.done_notify),
                    ))
                } else {
                    return Err(LeaseError::Busy {
                        active_label: current.label.clone(),
                    });
                }
            } else {
                let guard = self.install_slot(&mut g, label, priority);
                return Ok(guard);
            }
        };

        // Preempt path: notify L2 to cancel active body action and wait up to 1.5s for release.
        if let Some((old_id, old_label, done_notify)) = preempt_target {
            if let Some(client) = l2
                && client.is_connected()
            {
                let _ = client.action_cancel_all(true, trace_id).await;
            }

            let wait_deadline = tokio::time::Instant::now() + Duration::from_millis(1_500);
            loop {
                {
                    let mut g = self.active.lock().unwrap_or_else(|e| e.into_inner());
                    match g.as_ref() {
                        None => {
                            let guard = self.install_slot(&mut g, label, priority);
                            return Ok(guard);
                        }
                        Some(slot) if slot.lease_id != old_id => {
                            if priority > slot.priority {
                                slot.cancel_flag.store(true, Ordering::Release);
                                slot.cancel_notify.notify_waiters();
                            } else {
                                return Err(LeaseError::Busy {
                                    active_label: slot.label.clone(),
                                });
                            }
                        }
                        Some(_) => {}
                    }
                }
                let now = tokio::time::Instant::now();
                if now >= wait_deadline {
                    return Err(LeaseError::PreemptTimeout {
                        active_label: old_label,
                    });
                }
                let slice = (wait_deadline - now).min(Duration::from_millis(50));
                let _ = tokio::time::timeout(slice, done_notify.notified()).await;
            }
        }

        // Unreachable via control flow above, handled safely without `unreachable!`.
        let mut g = self.active.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(ref current) = *g {
            return Err(LeaseError::Busy {
                active_label: current.label.clone(),
            });
        }
        Ok(self.install_slot(&mut g, label, priority))
    }

    fn install_slot(
        self: &Arc<Self>,
        slot_opt: &mut Option<ActiveLeaseSlot>,
        label: String,
        priority: LeasePriority,
    ) -> LeaseGuard {
        let lease_id = self.next_id.fetch_add(1, Ordering::Relaxed);
        let cancel_flag = Arc::new(AtomicBool::new(false));
        let cancel_notify = Arc::new(Notify::new());
        let done_notify = Arc::new(Notify::new());
        let cancel_reason = Arc::new(Mutex::new(None));
        *slot_opt = Some(ActiveLeaseSlot {
            lease_id,
            label: label.clone(),
            priority,
            cancel_flag: Arc::clone(&cancel_flag),
            cancel_notify: Arc::clone(&cancel_notify),
            done_notify: Arc::clone(&done_notify),
            cancel_reason: Arc::clone(&cancel_reason),
        });
        LeaseGuard {
            lease_id,
            label,
            priority,
            cancel_flag,
            cancel_notify,
            done_notify,
            cancel_reason,
            manager: Arc::clone(self),
        }
    }

    /// EmergencyStop (highest priority): immediately cancels any active Lease and sends
    /// `action.cancel(all=true, preserve_local_autonomy)` to L2.
    pub async fn emergency_stop(
        &self,
        preserve_local_autonomy: bool,
        l2: Option<&L2WsClient>,
        trace_id: Option<&str>,
    ) -> bool {
        let cancelled = self.cancel_active_sync("emergency_stop");
        if let Some(client) = l2
            && client.is_connected()
        {
            let _ = client
                .action_cancel_all(preserve_local_autonomy, trace_id)
                .await;
        }
        cancelled
    }

    /// Synchronous cancellation used on L2 disconnect self-healing (`cancelled(l2_disconnected)`).
    /// Immediately cancels active task AND clears ghost slot if task is detached/dropped.
    pub fn cancel_for_disconnect(&self) -> bool {
        self.cancel_active_sync("cancelled(l2_disconnected)")
    }

    fn cancel_active_sync(&self, reason: &str) -> bool {
        let mut g = self.active.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(ref current) = *g {
            current.cancel_flag.store(true, Ordering::Release);
            {
                let mut r = current
                    .cancel_reason
                    .lock()
                    .unwrap_or_else(|e| e.into_inner());
                *r = Some(reason.to_owned());
            }
            current.cancel_notify.notify_waiters();
            current.done_notify.notify_waiters();
            {
                let mut last = self
                    .last_cancelled_reason
                    .lock()
                    .unwrap_or_else(|e| e.into_inner());
                *last = Some(reason.to_owned());
            }
            // Clear active slot on hard disconnect/emergency so no ghost lock can ever linger.
            if reason == "cancelled(l2_disconnected)" {
                *g = None;
            }
            true
        } else {
            false
        }
    }
}
