pub mod engine;
pub mod rate_limiter;
pub mod types;

#[cfg(test)]
mod tests;

use crate::engine::{execute_job, JobHandle};
use crate::types::{DownloadError, DownloadListener, JobSpec};
use once_cell::sync::Lazy;
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use tokio::runtime::{Builder, Runtime};

uniffi::setup_scaffolding!();

static RUNTIME: Lazy<Result<Runtime, String>> = Lazy::new(|| {
    Builder::new_multi_thread()
        .worker_threads(4)
        .thread_name("mmh-rust-dl")
        .enable_all()
        .build()
        .map_err(|e| e.to_string())
});

static ACTIVE_JOBS: Lazy<Mutex<HashMap<String, JobHandle>>> =
    Lazy::new(|| Mutex::new(HashMap::new()));

struct JobGuard {
    id: String,
}

impl Drop for JobGuard {
    fn drop(&mut self) {
        if let Ok(mut map) = ACTIVE_JOBS.lock() {
            map.remove(&self.id);
        }
    }
}

fn spawn_job_internal(job: JobSpec, listener: Box<dyn DownloadListener>) -> Result<(), DownloadError> {
    if job.id.trim().is_empty() || job.url.trim().is_empty() || job.dest_path.trim().is_empty() {
        return Err(DownloadError::InvalidInput {
            msg: "JobSpec requires non-empty id, url, and dest_path".to_string(),
        });
    }

    let rt = match &*RUNTIME {
        Ok(rt) => rt,
        Err(err) => {
            return Err(DownloadError::Internal {
                msg: format!("Tokio runtime init failed: {}", err),
            })
        }
    };

    let handle = JobHandle::new();
    {
        let mut map = ACTIVE_JOBS.lock().map_err(|_| DownloadError::Internal {
            msg: "Active job map poisoned".to_string(),
        })?;
        if let Some(prev) = map.remove(&job.id) {
            prev.cancelled.store(true, Ordering::SeqCst);
        }
        map.insert(job.id.clone(), handle.clone());
    }

    let listener_arc: Arc<dyn DownloadListener> = Arc::from(listener);
    let job_id = job.id.clone();

    rt.spawn(async move {
        let _guard = JobGuard { id: job_id };
        let res = std::panic::catch_unwind(AssertUnwindSafe(|| execute_job(job, Arc::clone(&listener_arc), handle)));
        match res {
            Ok(fut) => fut.await,
            Err(_) => {
                listener_arc.on_error(
                    "INTERNAL".to_string(),
                    "Unexpected internal panic during Rust download".to_string(),
                );
            }
        }
    });

    Ok(())
}

#[uniffi::export]
pub fn start(job: JobSpec, listener: Box<dyn DownloadListener>) -> Result<(), DownloadError> {
    match catch_unwind(AssertUnwindSafe(|| spawn_job_internal(job, listener))) {
        Ok(res) => res,
        Err(_) => Err(DownloadError::Internal {
            msg: "FFI panic prevented in start()".to_string(),
        }),
    }
}

#[uniffi::export]
pub fn resume(job: JobSpec, listener: Box<dyn DownloadListener>) -> Result<(), DownloadError> {
    match catch_unwind(AssertUnwindSafe(|| spawn_job_internal(job, listener))) {
        Ok(res) => res,
        Err(_) => Err(DownloadError::Internal {
            msg: "FFI panic prevented in resume()".to_string(),
        }),
    }
}

#[uniffi::export]
pub fn pause(id: String) -> Result<bool, DownloadError> {
    match catch_unwind(AssertUnwindSafe(|| {
        let map = ACTIVE_JOBS.lock().map_err(|_| DownloadError::Internal {
            msg: "Active job map poisoned".to_string(),
        })?;
        if let Some(h) = map.get(&id) {
            h.paused.store(true, Ordering::SeqCst);
            Ok(true)
        } else {
            Ok(false)
        }
    })) {
        Ok(res) => res,
        Err(_) => Err(DownloadError::Internal {
            msg: "FFI panic prevented in pause()".to_string(),
        }),
    }
}

#[uniffi::export]
pub fn cancel(id: String) -> Result<bool, DownloadError> {
    match catch_unwind(AssertUnwindSafe(|| {
        let map = ACTIVE_JOBS.lock().map_err(|_| DownloadError::Internal {
            msg: "Active job map poisoned".to_string(),
        })?;
        if let Some(h) = map.get(&id) {
            h.cancelled.store(true, Ordering::SeqCst);
            Ok(true)
        } else {
            Ok(false)
        }
    })) {
        Ok(res) => res,
        Err(_) => Err(DownloadError::Internal {
            msg: "FFI panic prevented in cancel()".to_string(),
        }),
    }
}

#[uniffi::export]
pub fn engine_version() -> String {
    "mmh-downloader/0.1.0 (rustls-webpki-roots)".to_string()
}
