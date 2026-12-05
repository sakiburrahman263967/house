use std::collections::HashMap;

#[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
pub struct SegmentSpec {
    pub segment_index: u32,
    pub start_byte: u64,
    pub end_byte: u64,
    pub downloaded_bytes: u64,
    pub is_completed: bool,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct JobSpec {
    pub id: String,
    pub url: String,
    pub headers: HashMap<String, String>,
    pub dest_path: String,
    pub part_path: String,
    pub connections: u32,
    pub speed_limit_kbps: u64,
    pub retry_count: u32,
    pub stall_timeout_sec: u32,
    pub saved_segments: Vec<SegmentSpec>,
    pub etag: Option<String>,
    pub last_modified: Option<String>,
    pub total_bytes: Option<u64>,
    pub per_host_cap: u32,
    pub use_legacy_single_engine: bool,
}

#[derive(uniffi::Record, Clone, Debug)]
pub struct ProbeInfo {
    pub content_length: Option<u64>,
    pub accept_ranges: bool,
    pub etag: Option<String>,
    pub last_modified: Option<String>,
    pub content_type: Option<String>,
    pub resolved_host: String,
    pub final_url: Option<String>,
    pub response_code: u16,
}

#[derive(uniffi::Error, Debug, thiserror::Error)]
pub enum DownloadError {
    #[error("Invalid input: {msg}")]
    InvalidInput { msg: String },
    #[error("Internal engine error: {msg}")]
    Internal { msg: String },
}

#[uniffi::export(callback_interface)]
pub trait DownloadListener: Send + Sync {
    fn on_probe(&self, info: ProbeInfo);
    fn on_progress(
        &self,
        downloaded_bytes: u64,
        total_bytes: Option<u64>,
        speed_bps: u64,
        segments: Vec<SegmentSpec>,
    );
    fn on_need_new_url(&self, reason: String) -> Option<String>;
    fn on_error(&self, code: String, message: String);
    fn on_done(&self, path: String);
}
