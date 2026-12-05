use std::time::Duration;
use tokio::sync::Mutex;
use tokio::time::Instant;

struct WindowState {
    window_start: Instant,
    bytes_in_window: u64,
}

/// Shared async sliding-window bandwidth pacer across all concurrent segment workers.
/// Zero overhead when `limit_kbps == 0`.
pub struct SharedRateLimiter {
    limit_bytes_per_sec: u64,
    state: Mutex<WindowState>,
}

impl SharedRateLimiter {
    pub fn new(limit_kbps: u64) -> Self {
        Self {
            limit_bytes_per_sec: limit_kbps.saturating_mul(1024),
            state: Mutex::new(WindowState {
                window_start: Instant::now(),
                bytes_in_window: 0,
            }),
        }
    }

    pub async fn throttle(&self, bytes_read: u64) {
        if self.limit_bytes_per_sec == 0 || bytes_read == 0 {
            return;
        }
        let sleep_dur = {
            let mut guard = self.state.lock().await;
            let now = Instant::now();
            let elapsed = now.saturating_duration_since(guard.window_start);
            if elapsed >= Duration::from_secs(1) {
                guard.window_start = now;
                guard.bytes_in_window = bytes_read;
                None
            } else {
                guard.bytes_in_window = guard.bytes_in_window.saturating_add(bytes_read);
                if guard.bytes_in_window > self.limit_bytes_per_sec {
                    let rem = Duration::from_secs(1).saturating_sub(elapsed);
                    let clamped = rem.clamp(Duration::from_millis(10), Duration::from_secs(1));
                    Some(clamped)
                } else {
                    None
                }
            }
        };
        if let Some(dur) = sleep_dur {
            tokio::time::sleep(dur).await;
        }
    }
}
