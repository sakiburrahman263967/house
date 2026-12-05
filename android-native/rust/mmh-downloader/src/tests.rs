use crate::engine::{execute_job, mask_host, JobHandle};
use crate::types::{DownloadListener, JobSpec, ProbeInfo, SegmentSpec};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::Notify;

struct RecordedListener {
    probes: Mutex<Vec<ProbeInfo>>,
    progress_calls: AtomicUsize,
    last_segments: Mutex<Vec<SegmentSpec>>,
    done_path: Mutex<Option<String>>,
    errors: Mutex<Vec<(String, String)>>,
    need_new_url_reasons: Mutex<Vec<String>>,
    new_url_reply: Mutex<Option<String>>,
    notify: Notify,
}

impl RecordedListener {
    fn new(new_url: Option<String>) -> Arc<Self> {
        Arc::new(Self {
            probes: Mutex::new(Vec::new()),
            progress_calls: AtomicUsize::new(0),
            last_segments: Mutex::new(Vec::new()),
            done_path: Mutex::new(None),
            errors: Mutex::new(Vec::new()),
            need_new_url_reasons: Mutex::new(Vec::new()),
            new_url_reply: Mutex::new(new_url),
            notify: Notify::new(),
        })
    }

    async fn wait_finished(&self) {
        loop {
            if self.done_path.lock().unwrap().is_some() || !self.errors.lock().unwrap().is_empty() {
                return;
            }
            self.notify.notified().await;
        }
    }
}

impl DownloadListener for RecordedListener {
    fn on_probe(&self, info: ProbeInfo) {
        self.probes.lock().unwrap().push(info);
    }

    fn on_progress(
        &self,
        _downloaded_bytes: u64,
        _total_bytes: Option<u64>,
        _speed_bps: u64,
        segments: Vec<SegmentSpec>,
    ) {
        self.progress_calls.fetch_add(1, Ordering::SeqCst);
        if !segments.is_empty() {
            *self.last_segments.lock().unwrap() = segments;
        }
    }

    fn on_need_new_url(&self, reason: String) -> Option<String> {
        self.need_new_url_reasons.lock().unwrap().push(reason);
        self.new_url_reply.lock().unwrap().clone()
    }

    fn on_error(&self, code: String, message: String) {
        self.errors.lock().unwrap().push((code, message));
        self.notify.notify_waiters();
    }

    fn on_done(&self, path: String) {
        *self.done_path.lock().unwrap() = Some(path);
        self.notify.notify_waiters();
    }
}

#[derive(Clone, Debug)]
struct HttpReq {
    method: String,
    path: String,
    headers: HashMap<String, String>,
}

async fn start_mock_server<F, Fut>(handler: F) -> String
where
    F: Fn(HttpReq, tokio::net::TcpStream) -> Fut + Send + Sync + 'static,
    Fut: std::future::Future<Output = ()> + Send + 'static,
{
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let handler = Arc::new(handler);

    tokio::spawn(async move {
        loop {
            let Ok((mut stream, _)) = listener.accept().await else {
                break;
            };
            let h = Arc::clone(&handler);
            tokio::spawn(async move {
                let mut buf = Vec::new();
                let mut tmp = [0u8; 2048];
                loop {
                    let Ok(n) = stream.read(&mut tmp).await else {
                        return;
                    };
                    if n == 0 {
                        return;
                    }
                    buf.extend_from_slice(&tmp[..n]);
                    if buf.windows(4).any(|w| w == b"\r\n\r\n") {
                        break;
                    }
                }
                let raw = String::from_utf8_lossy(&buf);
                let mut lines = raw.split("\r\n");
                let first = lines.next().unwrap_or("");
                let mut parts = first.split_whitespace();
                let method = parts.next().unwrap_or("GET").to_string();
                let path = parts.next().unwrap_or("/").to_string();
                let mut headers = HashMap::new();
                for line in lines {
                    if line.is_empty() {
                        break;
                    }
                    if let Some((k, v)) = line.split_once(':') {
                        headers.insert(k.trim().to_ascii_lowercase(), v.trim().to_string());
                    }
                }
                h(
                    HttpReq {
                        method,
                        path,
                        headers,
                    },
                    stream,
                )
                .await;
            });
        }
    });

    format!("http://{}", addr)
}

fn temp_paths(name: &str) -> (PathBuf, PathBuf, PathBuf) {
    let dir = std::env::temp_dir().join(format!(
        "mmh_dl_test_{}_{}",
        name,
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
    ));
    let _ = fs::create_dir_all(&dir);
    let dest = dir.join("out.bin");
    let part = dir.join("out.bin.part");
    (dir, dest, part)
}

fn base_job(id: &str, url: String, dest: &PathBuf, part: &PathBuf) -> JobSpec {
    JobSpec {
        id: id.to_string(),
        url,
        headers: HashMap::new(),
        dest_path: dest.to_string_lossy().to_string(),
        part_path: part.to_string_lossy().to_string(),
        connections: 4,
        speed_limit_kbps: 0,
        retry_count: 4,
        stall_timeout_sec: 5,
        saved_segments: Vec::new(),
        etag: None,
        last_modified: None,
        total_bytes: None,
        per_host_cap: 8,
        use_legacy_single_engine: false,
    }
}

fn parse_range(hdr: Option<&String>, total: usize) -> Option<(usize, usize)> {
    let val = hdr?.strip_prefix("bytes=")?;
    let (s, e) = val.split_once('-')?;
    let start: usize = s.parse().ok()?;
    let end: usize = if e.is_empty() {
        total - 1
    } else {
        e.parse::<usize>().ok()?.min(total - 1)
    };
    if start <= end && end < total {
        Some((start, end))
    } else {
        None
    }
}

#[test]
fn test_mask_host_strips_tokens() {
    assert_eq!(
        mask_host("https://cdn.example.com:8443/video/file.mp4?token=secret123&exp=999"),
        "https://cdn.example.com:8443"
    );
    assert_eq!(
        mask_host("http://user:pass@media.host.org/stream?auth=abc"),
        "http://media.host.org"
    );
}

#[tokio::test]
async fn test_range_multi_segment_download() {
    let payload: Vec<u8> = (0..10_000).map(|i| (i % 251) as u8).collect();
    let payload_arc = Arc::new(payload.clone());
    let range_hits = Arc::new(AtomicUsize::new(0));
    let hits_c = Arc::clone(&range_hits);

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        let hits = Arc::clone(&hits_c);
        async move {
            let total = data.len();
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nETag: \"v1\"\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                hits.fetch_add(1, Ordering::SeqCst);
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nETag: \"v1\"\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(slice).await;
            } else {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(&data).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("range");
    let listener = RecordedListener::new(None);
    let job = base_job("j1", format!("{}/file.bin?token=xyz", base_url), &dest, &part);
    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert_eq!(listener.done_path.lock().unwrap().as_deref(), Some(dest.to_string_lossy().as_ref()));
    assert!(range_hits.load(Ordering::SeqCst) >= 4);
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_ignores_range_falls_back_to_single_connection() {
    let payload = b"SINGLE_CONNECTION_FALLBACK_PAYLOAD_DATA_1234567890".to_vec();
    let payload_arc = Arc::new(payload.clone());

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        async move {
            let total = data.len();
            if req.method == "HEAD" {
                // Advertise range support on HEAD, then ignore Range on actual GET
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            // Always return 200 full body ignoring Range
            let hdr = format!(
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                total
            );
            let _ = stream.write_all(hdr.as_bytes()).await;
            let _ = stream.write_all(&data).await;
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("ignore_range");
    let listener = RecordedListener::new(None);
    let job = base_job("j2", format!("{}/video.mp4", base_url), &dest, &part);
    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert!(listener.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_etag_change_resets_saved_segments() {
    let new_payload = b"BRAND_NEW_VERSION_AFTER_ETAG_CHANGED".to_vec();
    let payload_arc = Arc::new(new_payload.clone());

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        async move {
            let total = data.len();
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nETag: \"etag-new\"\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nETag: \"etag-new\"\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(slice).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("etag");
    fs::write(&part, b"STALE_BYTES_MUST_BE_DISCARDED_000000").unwrap();
    let listener = RecordedListener::new(None);
    let mut job = base_job("j3", format!("{}/etag.bin", base_url), &dest, &part);
    job.connections = 2;
    job.etag = Some("\"etag-old\"".to_string());
    job.total_bytes = Some(new_payload.len() as u64);
    job.saved_segments = vec![SegmentSpec {
        segment_index: 0,
        start_byte: 0,
        end_byte: new_payload.len() as u64 - 1,
        downloaded_bytes: 16,
        is_completed: false,
    }];

    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert!(listener.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), new_payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_429_respects_retry_after() {
    let payload = b"RETRY_AFTER_429_SUCCESS_BODY".to_vec();
    let payload_arc = Arc::new(payload.clone());
    let get_count = Arc::new(AtomicUsize::new(0));
    let count_c = Arc::clone(&get_count);

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        let cnt = Arc::clone(&count_c);
        async move {
            let total = data.len();
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if cnt.fetch_add(1, Ordering::SeqCst) == 0 {
                let _ = stream
                    .write_all(b"HTTP/1.1 429 Too Many Requests\r\nRetry-After: 1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .await;
                return;
            }
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(slice).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("429");
    let listener = RecordedListener::new(None);
    let mut job = base_job("j4", format!("{}/429.bin", base_url), &dest, &part);
    job.connections = 1;
    let started = Instant::now();
    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert!(started.elapsed() >= Duration::from_millis(900));
    assert!(listener.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_503_then_ok_retries_and_completes() {
    let payload = b"RECOVERED_AFTER_503_PAYLOAD".to_vec();
    let payload_arc = Arc::new(payload.clone());
    let get_count = Arc::new(AtomicUsize::new(0));
    let count_c = Arc::clone(&get_count);

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        let cnt = Arc::clone(&count_c);
        async move {
            let total = data.len();
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if cnt.fetch_add(1, Ordering::SeqCst) == 0 {
                let _ = stream
                    .write_all(b"HTTP/1.1 503 Service Unavailable\r\nRetry-After: 1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .await;
                return;
            }
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(slice).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("503");
    let listener = RecordedListener::new(None);
    let mut job = base_job("j5", format!("{}/503.bin", base_url), &dest, &part);
    job.connections = 1;
    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert!(listener.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_stall_detection_triggers_retry() {
    let payload = b"STALL_RECOVERED_CONTENT_OK".to_vec();
    let payload_arc = Arc::new(payload.clone());
    let get_count = Arc::new(AtomicUsize::new(0));
    let count_c = Arc::clone(&get_count);

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        let cnt = Arc::clone(&count_c);
        async move {
            let total = data.len();
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            let n = cnt.fetch_add(1, Ordering::SeqCst);
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                if n == 0 {
                    // Stall longer than stall_timeout_sec=2 before sending body
                    tokio::time::sleep(Duration::from_secs(3)).await;
                    return;
                }
                let _ = stream.write_all(slice).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("stall");
    let listener = RecordedListener::new(None);
    let mut job = base_job("j6", format!("{}/stall.bin", base_url), &dest, &part);
    job.connections = 1;
    job.stall_timeout_sec = 2;
    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert!(get_count.load(Ordering::SeqCst) >= 2);
    assert!(listener.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_redirect_follows_and_downloads() {
    let payload = b"REDIRECTED_TARGET_MEDIA_BYTES".to_vec();
    let payload_arc = Arc::new(payload.clone());

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        async move {
            let total = data.len();
            if req.path.starts_with("/old") {
                let hdr = "HTTP/1.1 302 Found\r\nLocation: /final.bin\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(slice).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("redirect");
    let listener = RecordedListener::new(None);
    let job = base_job("j7", format!("{}/old", base_url), &dest, &part);
    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert!(listener.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_expired_link_403_calls_on_need_new_url_and_succeeds() {
    let payload = b"FRESH_RERESOLVED_URL_DATA_OK".to_vec();
    let payload_arc = Arc::new(payload.clone());

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        async move {
            let total = data.len();
            if req.path.starts_with("/expired") {
                let _ = stream
                    .write_all(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .await;
                return;
            }
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(slice).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("403");
    let listener = RecordedListener::new(Some(format!("{}/fresh.bin", base_url)));
    let job = base_job("j8", format!("{}/expired", base_url), &dest, &part);
    execute_job(job, listener.clone(), JobHandle::new()).await;

    assert!(!listener.need_new_url_reasons.lock().unwrap().is_empty());
    assert!(listener.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}

#[tokio::test]
async fn test_pause_and_resume_with_saved_segments() {
    let payload: Vec<u8> = (0..4096).map(|i| (i % 199) as u8).collect();
    let payload_arc = Arc::new(payload.clone());

    let base_url = start_mock_server(move |req, mut stream| {
        let data = Arc::clone(&payload_arc);
        async move {
            let total = data.len();
            if req.method == "HEAD" {
                let hdr = format!(
                    "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nETag: \"p1\"\r\nConnection: close\r\n\r\n",
                    total
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                return;
            }
            if let Some((s, e)) = parse_range(req.headers.get("range"), total) {
                let slice = &data[s..=e];
                let hdr = format!(
                    "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {}-{}/{}\r\nContent-Length: {}\r\nETag: \"p1\"\r\nConnection: close\r\n\r\n",
                    s, e, total, slice.len()
                );
                let _ = stream.write_all(hdr.as_bytes()).await;
                let _ = stream.write_all(slice).await;
            }
        }
    })
    .await;

    let (dir, dest, part) = temp_paths("pause_resume");
    let listener1 = RecordedListener::new(None);
    let handle = JobHandle::new();
    handle.paused.store(true, Ordering::SeqCst);

    let mut job = base_job("j9", format!("{}/file.bin", base_url), &dest, &part);
    job.connections = 2;
    execute_job(job.clone(), listener1.clone(), handle).await;

    let errs = listener1.errors.lock().unwrap().clone();
    assert_eq!(errs.first().map(|e| e.0.as_str()), Some("PAUSED"));

    // Now resume with saved segments
    let saved = listener1.last_segments.lock().unwrap().clone();
    job.saved_segments = saved;
    let listener2 = RecordedListener::new(None);
    execute_job(job, listener2.clone(), JobHandle::new()).await;

    assert!(listener2.done_path.lock().unwrap().is_some());
    assert_eq!(fs::read(&dest).unwrap(), payload);
    let _ = fs::remove_dir_all(dir);
}
