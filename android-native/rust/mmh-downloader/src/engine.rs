use crate::rate_limiter::SharedRateLimiter;
use crate::types::{DownloadError, DownloadListener, JobSpec, ProbeInfo, SegmentSpec};
use reqwest::header::{
    HeaderMap, HeaderName, HeaderValue, ACCEPT_ENCODING, CONTENT_LENGTH, CONTENT_RANGE,
    CONTENT_TYPE, ETAG, IF_RANGE, LAST_MODIFIED, LOCATION, RANGE, RETRY_AFTER, USER_AGENT,
};
use reqwest::{Client, Method, Response};
use std::collections::HashMap;
use std::fs::{self, File, OpenOptions};
use std::io::{Seek, SeekFrom, Write};
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::{Mutex, RwLock};
use tokio::time::Instant;
use url::Url;

const DEFAULT_USER_AGENT: &str = "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0";
const MIN_WORK_STEAL_BYTES: u64 = 1_048_576; // 1 MiB

#[derive(Clone)]
pub struct JobHandle {
    pub paused: Arc<AtomicBool>,
    pub cancelled: Arc<AtomicBool>,
}

impl JobHandle {
    pub fn new() -> Self {
        Self {
            paused: Arc::new(AtomicBool::new(false)),
            cancelled: Arc::new(AtomicBool::new(false)),
        }
    }

    pub fn is_stopped(&self) -> bool {
        self.paused.load(Ordering::SeqCst) || self.cancelled.load(Ordering::SeqCst)
    }
}

#[derive(Clone, Debug)]
pub struct SegmentState {
    pub segment_index: u32,
    pub orig_start: u64,
    pub current_start: u64,
    pub end_byte: u64,
    pub downloaded_bytes: u64,
    pub is_completed: bool,
}

impl SegmentState {
    pub fn to_spec(&self) -> SegmentSpec {
        SegmentSpec {
            segment_index: self.segment_index,
            start_byte: self.orig_start,
            end_byte: self.end_byte,
            downloaded_bytes: self.downloaded_bytes,
            is_completed: self.is_completed,
        }
    }
}

/// Masks a URL to `scheme://host[:port]`, stripping credentials, path, query string, and tokens.
pub fn mask_host(raw_url: &str) -> String {
    let trimmed = raw_url.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if let Ok(parsed) = Url::parse(trimmed) {
        if let Some(host) = parsed.host_str() {
            return match parsed.port() {
                Some(port) => format!("{}://{}:{}", parsed.scheme(), host, port),
                None => format!("{}://{}", parsed.scheme(), host),
            };
        }
    }
    "<masked-host>".to_string()
}

pub fn is_lan_or_bdix_host(raw_url: &str) -> bool {
    let Ok(parsed) = Url::parse(raw_url.trim()) else {
        return false;
    };
    if parsed.scheme().eq_ignore_ascii_case("ftp") {
        return true;
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    let h = host.trim_matches(|c| c == '[' || c == ']').to_ascii_lowercase();
    if h == "localhost"
        || h.ends_with(".local")
        || h.ends_with(".lan")
        || h.ends_with(".internal")
        || h.ends_with(".bdix")
        || !h.contains('.')
    {
        return true;
    }
    if let Ok(ip) = h.parse::<std::net::Ipv4Addr>() {
        let oct = ip.octets();
        return oct[0] == 10
            || oct[0] == 127
            || (oct[0] == 169 && oct[1] == 254)
            || (oct[0] == 172 && (16..=31).contains(&oct[1]))
            || (oct[0] == 192 && oct[1] == 168)
            || (oct[0] == 100 && (64..=127).contains(&oct[1]));
    }
    false
}

pub fn compute_segments(total_size: u64, connections: u32) -> Vec<SegmentState> {
    if total_size == 0 {
        return vec![];
    }
    let conns = connections.max(1) as u64;
    if conns <= 1 || total_size < conns {
        return vec![SegmentState {
            segment_index: 0,
            orig_start: 0,
            current_start: 0,
            end_byte: total_size - 1,
            downloaded_bytes: 0,
            is_completed: false,
        }];
    }
    let chunk_size = total_size / conns;
    let mut segments = Vec::with_capacity(conns as usize);
    for i in 0..conns {
        let start = i * chunk_size;
        let end = if i == conns - 1 {
            total_size - 1
        } else {
            start + chunk_size - 1
        };
        segments.push(SegmentState {
            segment_index: i as u32,
            orig_start: start,
            current_start: start,
            end_byte: end,
            downloaded_bytes: 0,
            is_completed: false,
        });
    }
    segments
}

pub fn work_stealing_split(segments: &mut Vec<SegmentState>) -> Option<usize> {
    let mut best_idx: Option<usize> = None;
    let mut best_rem: u64 = 0;

    for (idx, seg) in segments.iter().enumerate() {
        if !seg.is_completed && seg.end_byte > seg.current_start.saturating_add(MIN_WORK_STEAL_BYTES)
        {
            let rem = seg.end_byte - seg.current_start;
            if rem > best_rem {
                best_rem = rem;
                best_idx = Some(idx);
            }
        }
    }

    let idx = best_idx?;
    let seg = &mut segments[idx];
    let mid = seg.current_start + (seg.end_byte - seg.current_start) / 2;
    let old_end = seg.end_byte;
    seg.end_byte = mid;

    let new_idx = segments.len();
    segments.push(SegmentState {
        segment_index: new_idx as u32,
        orig_start: mid + 1,
        current_start: mid + 1,
        end_byte: old_end,
        downloaded_bytes: 0,
        is_completed: false,
    });
    Some(new_idx)
}

fn build_headers(custom: &HashMap<String, String>) -> HeaderMap {
    let mut map = HeaderMap::new();
    let mut has_ua = false;
    let mut has_ae = false;
    for (k, v) in custom {
        let key_trim = k.trim();
        let val_trim = v.trim();
        if key_trim.is_empty() || val_trim.is_empty() {
            continue;
        }
        if key_trim.eq_ignore_ascii_case("user-agent") {
            has_ua = true;
        }
        if key_trim.eq_ignore_ascii_case("accept-encoding") {
            has_ae = true;
        }
        if let (Ok(name), Ok(val)) = (
            HeaderName::from_bytes(key_trim.as_bytes()),
            HeaderValue::from_str(val_trim),
        ) {
            map.insert(name, val);
        }
    }
    if !has_ua {
        map.insert(USER_AGENT, HeaderValue::from_static(DEFAULT_USER_AGENT));
    }
    if !has_ae {
        // Ensure no transparent gzip/br decoding interferes with byte-range offsets
        map.insert(ACCEPT_ENCODING, HeaderValue::from_static("identity"));
    }
    map
}

pub fn build_http_client(stall_timeout_sec: u32) -> Result<Client, DownloadError> {
    let read_sec = stall_timeout_sec.clamp(2, 120) as u64;
    Client::builder()
        .http1_only()
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(Duration::from_secs(read_sec))
        .pool_max_idle_per_host(16)
        .redirect(reqwest::redirect::Policy::none())
        .build()
        .map_err(|e| DownloadError::Internal {
            msg: format!("Failed to construct rustls HTTP/1.1 client: {}", e),
        })
}

async fn send_with_redirects(
    client: &Client,
    start_url: &str,
    method: Method,
    base_headers: &HeaderMap,
    range_header: Option<&str>,
    if_range: Option<&str>,
    max_redirects: usize,
) -> Result<(Response, String), String> {
    let mut current = start_url.trim().to_string();
    let mut redirects = 0usize;
    let mut cur_method = method;

    loop {
        let mut req = client.request(cur_method.clone(), &current);
        let mut headers = base_headers.clone();
        if let Some(r) = range_header {
            if let Ok(hv) = HeaderValue::from_str(r) {
                headers.insert(RANGE, hv);
            }
        }
        if let Some(ir) = if_range {
            if let Ok(hv) = HeaderValue::from_str(ir) {
                headers.insert(IF_RANGE, hv);
            }
        }
        req = req.headers(headers);

        let resp = req
            .send()
            .await
            .map_err(|e| format!("HTTP request failed ({}): {}", mask_host(&current), e))?;

        let status = resp.status().as_u16();
        if (300..400).contains(&status) && redirects < max_redirects {
            if let Some(loc) = resp.headers().get(LOCATION).and_then(|v| v.to_str().ok()) {
                let resolved = Url::parse(&current)
                    .and_then(|base| base.join(loc.trim()))
                    .map(|u| u.to_string())
                    .map_err(|e| format!("Invalid redirect target: {}", e))?;
                if status == 303 {
                    cur_method = Method::GET;
                }
                current = resolved;
                redirects += 1;
                continue;
            }
        }

        return Ok((resp, current));
    }
}

fn header_str(headers: &HeaderMap, name: &HeaderName) -> Option<String> {
    headers
        .get(name)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

fn parse_content_length_from_range(content_range: Option<&str>) -> Option<u64> {
    let cr = content_range?;
    let total = cr.rsplit('/').next()?.trim();
    if total == "*" {
        return None;
    }
    total.parse::<u64>().ok().filter(|&n| n > 0)
}

fn parse_content_length_header(headers: &HeaderMap) -> Option<u64> {
    header_str(headers, &CONTENT_LENGTH)
        .and_then(|v| v.parse::<u64>().ok())
        .filter(|&n| n > 0)
}

fn parse_retry_after_secs(headers: &HeaderMap, attempt: u32) -> u64 {
    if let Some(val) = header_str(headers, &RETRY_AFTER) {
        if let Ok(secs) = val.parse::<u64>() {
            return secs.clamp(1, 60);
        }
    }
    1u64 << attempt.min(4)
}

pub async fn probe_url(
    client: &Client,
    url: &str,
    headers: &HeaderMap,
) -> ProbeInfo {
    let mut head_len: Option<u64> = None;
    let mut head_accept_ranges = false;
    let mut head_etag: Option<String> = None;
    let mut head_last_mod: Option<String> = None;
    let mut head_content_type: Option<String> = None;
    let mut head_resolved = url.trim().to_string();
    let mut head_code: u16 = 0;

    if let Ok((resp, final_url)) =
        send_with_redirects(client, url, Method::HEAD, headers, None, None, 5).await
    {
        head_resolved = final_url.clone();
        head_code = resp.status().as_u16();
        let h = resp.headers();
        head_content_type = header_str(h, &CONTENT_TYPE);
        head_etag = header_str(h, &ETAG);
        head_last_mod = header_str(h, &LAST_MODIFIED);
        if head_code == 200 || head_code == 206 {
            head_len = parse_content_length_header(h);
            head_accept_ranges = header_str(h, &reqwest::header::ACCEPT_RANGES)
                .map(|v| v.to_ascii_lowercase().contains("bytes"))
                .unwrap_or(false)
                || header_str(h, &CONTENT_RANGE).is_some();

            if head_len.is_some() && head_accept_ranges {
                return ProbeInfo {
                    content_length: head_len,
                    accept_ranges: true,
                    etag: head_etag,
                    last_modified: head_last_mod,
                    content_type: head_content_type,
                    resolved_host: mask_host(&final_url),
                    final_url: Some(final_url),
                    response_code: head_code,
                };
            }
        }
    }

    // Fallback to GET Range: bytes=0-0
    match send_with_redirects(
        client,
        &head_resolved,
        Method::GET,
        headers,
        Some("bytes=0-0"),
        None,
        5,
    )
    .await
    {
        Ok((resp, final_url)) => {
            let code = resp.status().as_u16();
            let h = resp.headers();
            let content_type = header_str(h, &CONTENT_TYPE).or(head_content_type);
            let etag = header_str(h, &ETAG).or(head_etag);
            let last_mod = header_str(h, &LAST_MODIFIED).or(head_last_mod);

            if code == 206 || code == 200 {
                let cr = header_str(h, &CONTENT_RANGE);
                let range_len = parse_content_length_from_range(cr.as_deref());
                let total_len = range_len
                    .or_else(|| {
                        if code == 200 {
                            parse_content_length_header(h)
                        } else {
                            None
                        }
                    })
                    .or(head_len);
                let accept_ranges = code == 206
                    || header_str(h, &reqwest::header::ACCEPT_RANGES)
                        .map(|v| v.to_ascii_lowercase().contains("bytes"))
                        .unwrap_or(false)
                    || head_accept_ranges;

                drop(resp);
                return ProbeInfo {
                    content_length: total_len,
                    accept_ranges,
                    etag,
                    last_modified: last_mod,
                    content_type,
                    resolved_host: mask_host(&final_url),
                    final_url: Some(final_url),
                    response_code: code,
                };
            }

            if code == 416 {
                let cr = header_str(h, &CONTENT_RANGE);
                if let Some(total_len) = parse_content_length_from_range(cr.as_deref()) {
                    drop(resp);
                    return ProbeInfo {
                        content_length: Some(total_len),
                        accept_ranges: false,
                        etag,
                        last_modified: last_mod,
                        content_type,
                        resolved_host: mask_host(&final_url),
                        final_url: Some(final_url),
                        response_code: 200,
                    };
                }
            }

            ProbeInfo {
                content_length: head_len,
                accept_ranges: false,
                etag,
                last_modified: last_mod,
                content_type,
                resolved_host: mask_host(&final_url),
                final_url: Some(final_url),
                response_code: code,
            }
        }
        Err(_) => ProbeInfo {
            content_length: head_len,
            accept_ranges: head_accept_ranges,
            etag: head_etag,
            last_modified: head_last_mod,
            content_type: head_content_type,
            resolved_host: mask_host(&head_resolved),
            final_url: Some(head_resolved),
            response_code: head_code,
        },
    }
}

async fn ask_new_url(listener: &Arc<dyn DownloadListener>, reason: String) -> Option<String> {
    let l = Arc::clone(listener);
    tokio::task::spawn_blocking(move || l.on_need_new_url(reason))
        .await
        .ok()
        .flatten()
        .map(|u| u.trim().to_string())
        .filter(|u| u.starts_with("http://") || u.starts_with("https://"))
}

fn is_bad_content_type(ct: Option<&str>) -> Option<&'static str> {
    let lower = ct?.to_ascii_lowercase();
    if lower.contains("text/html") {
        Some("Source returned an HTML webpage instead of a media file.")
    } else if lower.contains("mpegurl") {
        Some("HLS playlist stream cannot be downloaded directly.")
    } else {
        None
    }
}

fn finalize_part_file(part_path: &Path, dest_path: &Path, expected_len: Option<u64>) -> Result<u64, String> {
    if let Some(parent) = dest_path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Create destination dir failed: {}", e))?;
    }
    if let Some(len) = expected_len.filter(|&n| n > 0) {
        if let Ok(meta) = fs::metadata(part_path) {
            if meta.len() > len {
                if let Ok(f) = OpenOptions::new().write(true).open(part_path) {
                    let _ = f.set_len(len);
                }
            }
        }
    }
    let final_size = fs::metadata(part_path)
        .map(|m| m.len())
        .map_err(|e| format!("Part file missing: {}", e))?;

    if let Some(len) = expected_len.filter(|&n| n > 0) {
        if final_size != len {
            return Err(format!(
                "Incomplete download ({} / {} bytes)",
                final_size, len
            ));
        }
    }

    if dest_path.exists() {
        let _ = fs::remove_file(dest_path);
    }
    if fs::rename(part_path, dest_path).is_err() {
        fs::copy(part_path, dest_path).map_err(|e| format!("Failed saving output file: {}", e))?;
        let _ = fs::remove_file(part_path);
    }
    Ok(final_size)
}

pub async fn execute_job(
    job: JobSpec,
    listener: Arc<dyn DownloadListener>,
    handle: JobHandle,
) {
    let initial_url = job.url.trim().to_string();
    if !initial_url.starts_with("http://") && !initial_url.starts_with("https://") {
        listener.on_error(
            "INVALID_URL".to_string(),
            "Source URL is not a direct HTTP/HTTPS media link.".to_string(),
        );
        return;
    }
    if initial_url.to_ascii_lowercase().contains(".m3u8") {
        listener.on_error(
            "HLS_UNSUPPORTED".to_string(),
            "HLS (.m3u8) playlists cannot be directly downloaded as MP4 yet.".to_string(),
        );
        return;
    }

    let stall_sec = job.stall_timeout_sec.clamp(2, 120);
    let client = match build_http_client(stall_sec) {
        Ok(c) => c,
        Err(e) => {
            listener.on_error("INTERNAL".to_string(), e.to_string());
            return;
        }
    };

    let headers = build_headers(&job.headers);
    let mut current_url = initial_url;
    let mut probe = probe_url(&client, &current_url, &headers).await;
    if let Some(ref resolved) = probe.final_url {
        current_url = resolved.clone();
    }

    // Re-resolve if probe failed or returned HTML/HLS/401/403/410
    for _ in 0..2 {
        let bad_ct = is_bad_content_type(probe.content_type.as_deref()).is_some();
        let bad_status = probe.response_code == 0 || probe.response_code >= 400;
        if !bad_ct && !bad_status {
            break;
        }
        let reason = format!("probe_http_{}", probe.response_code);
        if let Some(new_url) = ask_new_url(&listener, reason).await {
            if !new_url.to_ascii_lowercase().contains(".m3u8") {
                current_url = new_url;
                probe = probe_url(&client, &current_url, &headers).await;
                if let Some(ref resolved) = probe.final_url {
                    current_url = resolved.clone();
                }
                continue;
            }
        }
        break;
    }

    listener.on_probe(probe.clone());

    if let Some(ct_err) = is_bad_content_type(probe.content_type.as_deref()) {
        listener.on_error("BAD_CONTENT_TYPE".to_string(), ct_err.to_string());
        return;
    }

    if probe.response_code == 404 || probe.response_code == 410 {
        listener.on_error(
            format!("HTTP_{}", probe.response_code),
            format!("Server returned HTTP {}", probe.response_code),
        );
        return;
    }

    let total_size_opt = probe.content_length.or(job.total_bytes.filter(|&n| n > 0));
    let accept_ranges = !job.use_legacy_single_engine
        && (200..300).contains(&probe.response_code)
        && probe.accept_ranges
        && total_size_opt.map(|n| n > 0).unwrap_or(false);

    let part_path = Path::new(&job.part_path);
    let dest_path = Path::new(&job.dest_path);
    if let Some(parent) = part_path.parent() {
        if let Err(e) = fs::create_dir_all(parent) {
            listener.on_error("IO_ERROR".to_string(), format!("Create dir failed: {}", e));
            return;
        }
    }

    // Determine connections honoring per_host_cap and FTP/LAN limits
    let base_cap = if job.per_host_cap > 0 {
        job.connections.min(job.per_host_cap)
    } else {
        job.connections
    };
    let effective_conns = if is_lan_or_bdix_host(&current_url) {
        base_cap.clamp(1, 4)
    } else {
        base_cap.clamp(1, 16)
    };
    let max_retries = job.retry_count.clamp(1, 20);
    let rate_limiter = Arc::new(SharedRateLimiter::new(job.speed_limit_kbps));

    // Verify resume integrity (ETag / Last-Modified / Content-Length mismatch resets .part & segments)
    let etag_changed = match (&job.etag, &probe.etag) {
        (Some(old), Some(new)) if !old.is_empty() && !new.is_empty() => old != new,
        _ => false,
    };
    let last_mod_changed = match (&job.last_modified, &probe.last_modified) {
        (Some(old), Some(new)) if !old.is_empty() && !new.is_empty() => old != new,
        _ => false,
    };
    let length_changed = match (job.total_bytes.filter(|&n| n > 0), probe.content_length.filter(|&n| n > 0)) {
        (Some(old), Some(new)) => old != new,
        _ => false,
    };

    let mut saved_segments = if etag_changed || last_mod_changed || length_changed {
        if part_path.exists() {
            if let Ok(f) = OpenOptions::new().write(true).open(part_path) {
                let _ = f.set_len(0);
            }
        }
        Vec::new()
    } else {
        job.saved_segments.clone()
    };

    if !accept_ranges || total_size_opt.is_none() {
        run_single_connection(
            &job,
            &client,
            &headers,
            current_url,
            part_path,
            dest_path,
            total_size_opt,
            max_retries,
            stall_sec,
            rate_limiter,
            listener,
            handle,
        )
        .await;
        return;
    }

    let total_size = total_size_opt.unwrap_or(0);
    // Pre-allocate .part file
    match OpenOptions::new()
        .create(true)
        .read(true)
        .write(true)
        .open(part_path)
    {
        Ok(f) => {
            if f.metadata().map(|m| m.len()).unwrap_or(0) != total_size {
                if let Err(e) = f.set_len(total_size) {
                    listener.on_error("IO_ERROR".to_string(), format!("Pre-allocate failed: {}", e));
                    return;
                }
            }
        }
        Err(e) => {
            listener.on_error("IO_ERROR".to_string(), format!("Open .part failed: {}", e));
            return;
        }
    }

    let initial_segments: Vec<SegmentState> = if saved_segments.is_empty() {
        compute_segments(total_size, effective_conns)
    } else {
        saved_segments
            .drain(..)
            .map(|s| SegmentState {
                segment_index: s.segment_index,
                orig_start: s.start_byte,
                current_start: s.start_byte.saturating_add(s.downloaded_bytes),
                end_byte: s.end_byte,
                downloaded_bytes: s.downloaded_bytes,
                is_completed: s.is_completed,
            })
            .collect()
    };

    let initial_downloaded: u64 = initial_segments.iter().map(|s| s.downloaded_bytes).sum();
    let segments_arc = Arc::new(Mutex::new(initial_segments));
    let total_downloaded = Arc::new(AtomicU64::new(initial_downloaded));
    let bytes_since_tick = Arc::new(AtomicU64::new(0));
    let range_ignored = Arc::new(AtomicBool::new(false));
    let fatal_html = Arc::new(AtomicBool::new(false));
    let last_err = Arc::new(Mutex::new(String::from("Download failed")));
    let shared_url = Arc::new(RwLock::new(current_url.clone()));
    let reresolve_lock = Arc::new(Mutex::new(()));

    let active_etag = probe.etag.clone().or_else(|| job.etag.clone());
    let active_last_mod = probe.last_modified.clone().or_else(|| job.last_modified.clone());
    let if_range_val = active_etag.clone().or(active_last_mod.clone());

    // Progress ticker (~1s)
    let stop_ticker = Arc::new(AtomicBool::new(false));
    let ticker_handle = {
        let stop_flag = Arc::clone(&stop_ticker);
        let handle_c = handle.clone();
        let segs_c = Arc::clone(&segments_arc);
        let tot_dl = Arc::clone(&total_downloaded);
        let tick_bytes = Arc::clone(&bytes_since_tick);
        let listener_c = Arc::clone(&listener);
        tokio::spawn(async move {
            let mut interval = tokio::time::interval(Duration::from_millis(1000));
            interval.tick().await;
            let mut last_ts = Instant::now();
            while !stop_flag.load(Ordering::SeqCst) && !handle_c.is_stopped() {
                interval.tick().await;
                if stop_flag.load(Ordering::SeqCst) || handle_c.is_stopped() {
                    break;
                }
                let now = Instant::now();
                let elapsed_ms = now.duration_since(last_ts).as_millis().max(1) as u64;
                last_ts = now;
                let delta = tick_bytes.swap(0, Ordering::SeqCst);
                let speed_bps = delta.saturating_mul(1000) / elapsed_ms;
                let dl = tot_dl.load(Ordering::SeqCst).min(total_size);
                let snap: Vec<SegmentSpec> = {
                    let g = segs_c.lock().await;
                    g.iter().map(|s| s.to_spec()).collect()
                };
                listener_c.on_progress(dl, Some(total_size), speed_bps, snap);
            }
        })
    };

    let mut worker_handles = Vec::with_capacity(effective_conns as usize);
    for _worker_idx in 0..effective_conns {
        let client_c = client.clone();
        let headers_c = headers.clone();
        let part_path_buf = part_path.to_path_buf();
        let segs_c = Arc::clone(&segments_arc);
        let tot_dl = Arc::clone(&total_downloaded);
        let tick_bytes = Arc::clone(&bytes_since_tick);
        let range_ignored_c = Arc::clone(&range_ignored);
        let fatal_html_c = Arc::clone(&fatal_html);
        let last_err_c = Arc::clone(&last_err);
        let shared_url_c = Arc::clone(&shared_url);
        let reresolve_lock_c = Arc::clone(&reresolve_lock);
        let listener_c = Arc::clone(&listener);
        let rate_limiter_c = Arc::clone(&rate_limiter);
        let handle_c = handle.clone();
        let if_range_c = if_range_val.clone();

        worker_handles.push(tokio::spawn(async move {
            let mut file_handle: Option<File> = None;

            while !handle_c.is_stopped()
                && !range_ignored_c.load(Ordering::SeqCst)
                && !fatal_html_c.load(Ordering::SeqCst)
            {
                let seg_idx = {
                    let mut guard = segs_c.lock().await;
                    let existing = guard
                        .iter()
                        .position(|s| !s.is_completed && s.current_start <= s.end_byte);
                    match existing {
                        Some(idx) => idx,
                        None => match work_stealing_split(&mut guard) {
                            Some(new_idx) => new_idx,
                            None => break,
                        },
                    }
                };

                let mut retry = 0u32;
                let mut completed_seg = false;

                while retry < max_retries
                    && !handle_c.is_stopped()
                    && !range_ignored_c.load(Ordering::SeqCst)
                    && !fatal_html_c.load(Ordering::SeqCst)
                {
                    let (cur_start, cur_end) = {
                        let guard = segs_c.lock().await;
                        let s = &guard[seg_idx];
                        if s.is_completed || s.current_start > s.end_byte {
                            completed_seg = true;
                            break;
                        }
                        (s.current_start, s.end_byte)
                    };

                    let req_url = shared_url_c.read().await.clone();
                    let range_hdr = format!("bytes={}-{}", cur_start, cur_end);
                    let resp_res = send_with_redirects(
                        &client_c,
                        &req_url,
                        Method::GET,
                        &headers_c,
                        Some(&range_hdr),
                        if_range_c.as_deref(),
                        5,
                    )
                    .await;

                    let (mut resp, _) = match resp_res {
                        Ok(pair) => pair,
                        Err(err_msg) => {
                            *last_err_c.lock().await = err_msg;
                            retry += 1;
                            tokio::time::sleep(Duration::from_millis(300u64 << retry.min(4))).await;
                            continue;
                        }
                    };

                    let status = resp.status().as_u16();
                    if status == 429 || status == 503 {
                        let wait_secs = parse_retry_after_secs(resp.headers(), retry);
                        *last_err_c.lock().await = format!("Server busy (HTTP {})", status);
                        drop(resp);
                        retry += 1;
                        tokio::time::sleep(Duration::from_secs(wait_secs)).await;
                        continue;
                    }

                    if status == 401 || status == 403 || status == 410 {
                        *last_err_c.lock().await = format!("Expired/denied link (HTTP {})", status);
                        drop(resp);
                        let _guard = reresolve_lock_c.lock().await;
                        let latest_now = shared_url_c.read().await.clone();
                        if latest_now == req_url {
                            if let Some(new_u) =
                                ask_new_url(&listener_c, format!("HTTP_{}", status)).await
                            {
                                *shared_url_c.write().await = new_u;
                            }
                        }
                        retry += 1;
                        continue;
                    }

                    if status == 412 {
                        // If-Range precondition failed -> server content changed; signal fallback/restart
                        *last_err_c.lock().await = "Remote entity changed (HTTP 412)".to_string();
                        range_ignored_c.store(true, Ordering::SeqCst);
                        drop(resp);
                        break;
                    }

                    if status == 200 && cur_start > 0 {
                        *last_err_c.lock().await =
                            format!("Server ignored Range header (HTTP 200 on offset {})", cur_start);
                        range_ignored_c.store(true, Ordering::SeqCst);
                        drop(resp);
                        break;
                    }

                    if status != 206 && status != 200 {
                        *last_err_c.lock().await = format!("Server returned HTTP {}", status);
                        drop(resp);
                        retry += 1;
                        tokio::time::sleep(Duration::from_millis(400u64 << retry.min(4))).await;
                        continue;
                    }

                    if let Some(ct_err) = is_bad_content_type(header_str(resp.headers(), &CONTENT_TYPE).as_deref()) {
                        *last_err_c.lock().await = ct_err.to_string();
                        fatal_html_c.store(true, Ordering::SeqCst);
                        drop(resp);
                        break;
                    }

                    if file_handle.is_none() {
                        match OpenOptions::new().read(true).write(true).open(&part_path_buf) {
                            Ok(f) => file_handle = Some(f),
                            Err(e) => {
                                *last_err_c.lock().await = format!("Open part file failed: {}", e);
                                retry += 1;
                                continue;
                            }
                        }
                    }

                    let stall_dur = Duration::from_secs(stall_sec as u64);
                    let mut stream_err: Option<String> = None;

                    loop {
                        if handle_c.is_stopped() || range_ignored_c.load(Ordering::SeqCst) {
                            break;
                        }
                        let chunk_res = tokio::time::timeout(stall_dur, resp.chunk()).await;
                        let chunk = match chunk_res {
                            Err(_) => {
                                stream_err = Some(format!("Stall timeout ({}s)", stall_sec));
                                break;
                            }
                            Ok(Err(e)) => {
                                stream_err = Some(format!("Stream read error: {}", e));
                                break;
                            }
                            Ok(Ok(None)) => break,
                            Ok(Ok(Some(c))) => c,
                        };

                        if chunk.is_empty() {
                            continue;
                        }

                        let (write_pos, to_write, seg_done_after) = {
                            let mut guard = segs_c.lock().await;
                            let s = &mut guard[seg_idx];
                            if s.current_start > s.end_byte {
                                s.is_completed = true;
                                (s.current_start, 0usize, true)
                            } else {
                                let rem = (s.end_byte - s.current_start) + 1;
                                let n = (chunk.len() as u64).min(rem) as usize;
                                let pos = s.current_start;
                                s.current_start += n as u64;
                                s.downloaded_bytes += n as u64;
                                let done = s.current_start > s.end_byte;
                                if done {
                                    s.is_completed = true;
                                }
                                (pos, n, done)
                            }
                        };

                        if to_write > 0 {
                            if let Some(ref mut f) = file_handle {
                                if let Err(e) = f
                                    .seek(SeekFrom::Start(write_pos))
                                    .and_then(|_| f.write_all(&chunk[..to_write]))
                                {
                                    stream_err = Some(format!("Disk write error: {}", e));
                                    break;
                                }
                            }
                            tot_dl.fetch_add(to_write as u64, Ordering::SeqCst);
                            tick_bytes.fetch_add(to_write as u64, Ordering::SeqCst);
                            rate_limiter_c.throttle(to_write as u64).await;
                        }

                        if seg_done_after {
                            completed_seg = true;
                            break;
                        }
                    }

                    if completed_seg {
                        break;
                    }
                    if let Some(err) = stream_err {
                        *last_err_c.lock().await = err;
                    }
                    retry += 1;
                    if retry < max_retries && !handle_c.is_stopped() {
                        tokio::time::sleep(Duration::from_millis(300u64 << retry.min(4))).await;
                    }
                }

                if !completed_seg {
                    break;
                }
            }

            if let Some(ref mut f) = file_handle {
                let _ = f.flush();
            }
        }));
    }

    for wh in worker_handles {
        let _ = wh.await;
    }
    stop_ticker.store(true, Ordering::SeqCst);
    let _ = ticker_handle.await;

    let final_snap: Vec<SegmentSpec> = {
        let g = segments_arc.lock().await;
        g.iter().map(|s| s.to_spec()).collect()
    };
    let dl_now = total_downloaded.load(Ordering::SeqCst).min(total_size);
    listener.on_progress(dl_now, Some(total_size), 0, final_snap);

    if handle.paused.load(Ordering::SeqCst) {
        listener.on_error("PAUSED".to_string(), "Paused by user".to_string());
        return;
    }
    if handle.cancelled.load(Ordering::SeqCst) {
        listener.on_error("CANCELLED".to_string(), "Cancelled by user".to_string());
        return;
    }

    let all_done = {
        let g = segments_arc.lock().await;
        !g.is_empty() && g.iter().all(|s| s.is_completed || s.current_start > s.end_byte)
    };

    if all_done {
        match finalize_part_file(part_path, dest_path, Some(total_size)) {
            Ok(final_bytes) => {
                listener.on_progress(final_bytes, Some(total_size), 0, Vec::new());
                listener.on_done(job.dest_path.clone());
                return;
            }
            Err(e) => {
                listener.on_error("IO_ERROR".to_string(), e);
                return;
            }
        }
    }

    // Automatic single-connection fallback if server ignored Range or multi-connection stalled/failed
    if !fatal_html.load(Ordering::SeqCst) && (range_ignored.load(Ordering::SeqCst) || !all_done) {
        if let Ok(f) = OpenOptions::new().write(true).open(part_path) {
            let _ = f.set_len(0);
        }
        let latest_url = shared_url.read().await.clone();
        run_single_connection(
            &job,
            &client,
            &headers,
            latest_url,
            part_path,
            dest_path,
            Some(total_size),
            max_retries,
            stall_sec,
            rate_limiter,
            listener,
            handle,
        )
        .await;
        return;
    }

    let reason = last_err.lock().await.clone();
    listener.on_error("DOWNLOAD_FAILED".to_string(), reason);
}

#[allow(clippy::too_many_arguments)]
async fn run_single_connection(
    job: &JobSpec,
    client: &Client,
    headers: &HeaderMap,
    mut current_url: String,
    part_path: &Path,
    dest_path: &Path,
    mut expected_total: Option<u64>,
    max_retries: u32,
    stall_sec: u32,
    rate_limiter: Arc<SharedRateLimiter>,
    listener: Arc<dyn DownloadListener>,
    handle: JobHandle,
) {
    let mut attempt = 0u32;
    let mut last_error = String::from("Download failed");

    while attempt < max_retries && !handle.is_stopped() {
        let existing_bytes = if !job.use_legacy_single_engine && part_path.exists() {
            fs::metadata(part_path).map(|m| m.len()).unwrap_or(0)
        } else {
            0
        };

        if let Some(total) = expected_total.filter(|&n| n > 0) {
            if existing_bytes >= total {
                match finalize_part_file(part_path, dest_path, Some(total)) {
                    Ok(sz) => {
                        listener.on_progress(sz, Some(total), 0, Vec::new());
                        listener.on_done(job.dest_path.clone());
                        return;
                    }
                    Err(e) => {
                        listener.on_error("IO_ERROR".to_string(), e);
                        return;
                    }
                }
            }
        }

        let range_hdr = if !job.use_legacy_single_engine && existing_bytes > 0 {
            Some(format!("bytes={}-", existing_bytes))
        } else {
            None
        };

        let resp_res = send_with_redirects(
            client,
            &current_url,
            Method::GET,
            headers,
            range_hdr.as_deref(),
            None,
            5,
        )
        .await;

        let (mut resp, final_url) = match resp_res {
            Ok(pair) => pair,
            Err(e) => {
                last_error = e;
                attempt += 1;
                tokio::time::sleep(Duration::from_millis(400u64 << attempt.min(4))).await;
                continue;
            }
        };
        current_url = final_url;
        let status = resp.status().as_u16();

        if status == 416 && existing_bytes > 0 {
            drop(resp);
            let _ = fs::remove_file(part_path);
            attempt += 1;
            continue;
        }

        if status == 429 || status == 503 {
            let wait_secs = parse_retry_after_secs(resp.headers(), attempt);
            last_error = format!("Server busy (HTTP {})", status);
            drop(resp);
            attempt += 1;
            tokio::time::sleep(Duration::from_secs(wait_secs)).await;
            continue;
        }

        if status == 401 || status == 403 || status == 410 {
            last_error = format!("Expired/denied link (HTTP {})", status);
            drop(resp);
            if let Some(new_u) = ask_new_url(&listener, format!("HTTP_{}", status)).await {
                current_url = new_u;
                attempt += 1;
                continue;
            }
            if status == 410 {
                listener.on_error("HTTP_410".to_string(), last_error);
                return;
            }
            attempt += 1;
            tokio::time::sleep(Duration::from_millis(400u64 << attempt.min(4))).await;
            continue;
        }

        if status == 404 {
            listener.on_error("HTTP_404".to_string(), "Server returned HTTP 404".to_string());
            return;
        }

        if !(200..300).contains(&status) {
            last_error = format!("Server returned HTTP {}", status);
            drop(resp);
            attempt += 1;
            tokio::time::sleep(Duration::from_millis(400u64 << attempt.min(4))).await;
            continue;
        }

        if let Some(ct_err) = is_bad_content_type(header_str(resp.headers(), &CONTENT_TYPE).as_deref()) {
            drop(resp);
            listener.on_error("BAD_CONTENT_TYPE".to_string(), ct_err.to_string());
            return;
        }

        let is_resuming_206 = status == 206 && existing_bytes > 0 && !job.use_legacy_single_engine;
        let body_len = parse_content_length_header(resp.headers());
        let response_total = match (is_resuming_206, body_len) {
            (true, Some(bl)) => Some(existing_bytes + bl),
            (_, Some(bl)) => Some(bl),
            _ => expected_total,
        };
        if response_total.is_some() {
            expected_total = response_total;
        }

        let mut file = match OpenOptions::new()
            .create(true)
            .read(true)
            .write(true)
            .open(part_path)
        {
            Ok(f) => f,
            Err(e) => {
                listener.on_error("IO_ERROR".to_string(), format!("Open part file failed: {}", e));
                return;
            }
        };

        let mut downloaded = if is_resuming_206 {
            if let Err(e) = file.seek(SeekFrom::Start(existing_bytes)) {
                listener.on_error("IO_ERROR".to_string(), format!("Seek failed: {}", e));
                return;
            }
            existing_bytes
        } else {
            let _ = file.set_len(0);
            let _ = file.seek(SeekFrom::Start(0));
            0
        };

        let stall_dur = Duration::from_secs(stall_sec as u64);
        let mut last_tick = Instant::now();
        let mut bytes_since_tick = 0u64;
        let mut stream_err: Option<String> = None;

        loop {
            if handle.is_stopped() {
                break;
            }
            match tokio::time::timeout(stall_dur, resp.chunk()).await {
                Err(_) => {
                    stream_err = Some(format!("Stall timeout ({}s)", stall_sec));
                    break;
                }
                Ok(Err(e)) => {
                    stream_err = Some(format!("Stream error: {}", e));
                    break;
                }
                Ok(Ok(None)) => break,
                Ok(Ok(Some(chunk))) => {
                    if chunk.is_empty() {
                        continue;
                    }
                    if let Err(e) = file.write_all(&chunk) {
                        stream_err = Some(format!("Write error: {}", e));
                        break;
                    }
                    let n = chunk.len() as u64;
                    downloaded += n;
                    bytes_since_tick += n;
                    rate_limiter.throttle(n).await;

                    let now = Instant::now();
                    if now.duration_since(last_tick) >= Duration::from_millis(900) {
                        let elapsed_ms = now.duration_since(last_tick).as_millis().max(1) as u64;
                        let speed = bytes_since_tick.saturating_mul(1000) / elapsed_ms;
                        last_tick = now;
                        bytes_since_tick = 0;
                        listener.on_progress(downloaded, response_total, speed, Vec::new());
                    }
                }
            }
        }
        let _ = file.flush();
        drop(resp);

        listener.on_progress(downloaded, response_total, 0, Vec::new());

        if handle.paused.load(Ordering::SeqCst) {
            listener.on_error("PAUSED".to_string(), "Paused by user".to_string());
            return;
        }
        if handle.cancelled.load(Ordering::SeqCst) {
            listener.on_error("CANCELLED".to_string(), "Cancelled by user".to_string());
            return;
        }

        if let Some(err) = stream_err {
            last_error = err;
            attempt += 1;
            tokio::time::sleep(Duration::from_millis(400u64 << attempt.min(4))).await;
            continue;
        }

        if downloaded == 0 {
            last_error = "Downloaded 0 bytes from server".to_string();
            attempt += 1;
            tokio::time::sleep(Duration::from_millis(400u64 << attempt.min(4))).await;
            continue;
        }

        if let Some(total) = response_total.filter(|&n| n > 0) {
            if downloaded < total && !job.use_legacy_single_engine {
                last_error = format!("Incomplete stream ({} / {} bytes)", downloaded, total);
                attempt += 1;
                tokio::time::sleep(Duration::from_millis(400u64 << attempt.min(4))).await;
                continue;
            }
        }

        match finalize_part_file(part_path, dest_path, response_total) {
            Ok(final_sz) => {
                listener.on_progress(final_sz, response_total, 0, Vec::new());
                listener.on_done(job.dest_path.clone());
                return;
            }
            Err(e) => {
                last_error = e;
                attempt += 1;
            }
        }
    }

    if handle.paused.load(Ordering::SeqCst) {
        listener.on_error("PAUSED".to_string(), "Paused by user".to_string());
    } else if handle.cancelled.load(Ordering::SeqCst) {
        listener.on_error("CANCELLED".to_string(), "Cancelled by user".to_string());
    } else {
        listener.on_error("DOWNLOAD_FAILED".to_string(), last_error);
    }
}
