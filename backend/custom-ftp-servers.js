import fetch from 'node-fetch';
import * as cheerio from 'cheerio';

// Custom user media servers (mostly FTP directory listings, e.g. Apache/Nginx "Index of /").
// Treated as a first-class source, prioritized above other sources.
export const CUSTOM_FTP_SERVERS = [
  'http://10.100.100.12/',
  'http://10.16.100.202/ftps10/',
  'http://146.196.48.10/',
  'http://172.16.50.7/',
  'http://146.196.48.9/',
  'https://media.ctgfun.com/',
];

const MEDIA_EXT_RE = /\.(mp4|mkv|avi)(\?[^"'<>\s]*)?$/i;          // link ends in .mp4 / .mkv / .avi
const ADDON_ID = 'custom-ftp';
const ADDON_NAME = 'Custom FTP Servers';

const fetchWithTimeout = async (url, timeoutMs = 4500) => {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, {
      headers: { accept: 'text/html,application/xhtml+xml,*/*', 'User-Agent': 'Mozilla/5.0 (compatible; MyMovieHouse/1.0)' },
      signal: controller.signal,
      redirect: 'follow',
    });
  } finally { clearTimeout(timer); }
};

// Basic HTML parser for directory listings: find <a> tags whose href ends in .mp4/.mkv/.avi.
export function parseDirectoryListing(html, baseUrl) {
  const streams = [];
  if (!html || typeof html !== 'string') return streams;
  let $;
  try { $ = cheerio.load(html); } catch { return streams; }
  $('a').each((_i, el) => {
    const href = $(el).attr('href');
    if (!href) return;
    let clean = href.trim();
    // strip query/fragment for extension test, then re-add nothing (keep original for URL building)
    const pathOnly = clean.split('#')[0];
    const noQuery = pathOnly.split('?')[0];
    if (!MEDIA_EXT_RE.test(noQuery) && !MEDIA_EXT_RE.test(clean)) return;   // only media files
    let abs;
    try { abs = new URL(clean, baseUrl).toString(); } catch { return; }
    if (!/^https?:\/\//i.test(abs)) return;                                // only http(s) targets
    const label = ($(el).text() || '').trim() || decodeURIComponent(noQuery.split('/').filter(Boolean).pop() || abs);
    const proxied = '/api/proxy/stream?url=' + encodeURIComponent(abs);     // route through proxy (custom headers/SSRF-safe handling)
    streams.push({
      addonId: ADDON_ID,
      addonName: ADDON_NAME,
      name: '[CustomFTP] ' + label,
      title: label,
      url: proxied,                 // play via /api/proxy/stream
      rawUrl: abs,
      externalUrl: abs,
      quality: 'HD',
      behaviorHints: { notWebReady: false },
    });
  });
  // de-dup by absolute url
  const seen = new Set();
  return streams.filter((s) => { if (seen.has(s.rawUrl)) return false; seen.add(s.rawUrl); return true; });
}

// Fetch one base directory listing and return discovered media streams.
export async function scanCustomFtpServer(baseUrl) {
  try {
    const res = await fetchWithTimeout(baseUrl, 4500);
    if (!res.ok) return [];
    const html = await res.text();
    return parseDirectoryListing(html, baseUrl);
  } catch { return []; }
}

// Scan all custom servers in parallel.
export async function getCustomFtpStreams() {
  const results = await Promise.allSettled(CUSTOM_FTP_SERVERS.map((b) => scanCustomFtpServer(b)));
  const all = results.flatMap((r) => (r.status === 'fulfilled' ? r.value : []));
  // de-dup across servers
  const seen = new Set();
  return all.filter((s) => { const k = s.rawUrl || s.url; if (seen.has(k)) return false; seen.add(k); return true; });
}
