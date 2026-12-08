// Client for YouTubio Stremio Addon:
// Manifest: https://youtubio.elfhosted.com/{}/manifest.json
// Catalog: yt_id::ytsearch
// Stream: /{config}/stream/YouTube/<id>.json

const YOUTUBIO_BASE = 'https://youtubio.elfhosted.com/%7B%7D';
const CACHE_KEY = 'mmh_youtubio_trailer_cache_v1';
const CACHE_TTL_MS = 24 * 60 * 60 * 1000;

function readCache() {
  try {
    return JSON.parse(localStorage.getItem(CACHE_KEY) || '{}');
  } catch {
    return {};
  }
}

function writeCache(cache) {
  try {
    const entries = Object.entries(cache).slice(-80);
    localStorage.setItem(CACHE_KEY, JSON.stringify(Object.fromEntries(entries)));
  } catch {}
}

function buildCacheKey(title, year, seasonNumber) {
  return `${String(title || '').trim().toLowerCase()}|${year || ''}|${seasonNumber || ''}`;
}

export function buildTrailerQuery(title, year, seasonNumber) {
  const clean = String(title || '').trim();
  if (seasonNumber && Number(seasonNumber) > 0) {
    return `${clean} season ${seasonNumber} official trailer`;
  }
  if (year && String(year).length >= 4) {
    return `${clean} ${String(year).slice(0, 4)} official trailer`;
  }
  return `${clean} official trailer`;
}

function parseDurationSeconds(meta) {
  const text = `${meta?.description || ''} ${meta?.releaseInfo || ''}`;
  const mmss = text.match(/\b(\d{1,2}):(\d{2})\b/);
  if (mmss) return Number(mmss[1]) * 60 + Number(mmss[2]);
  return null;
}

export function pickBestTrailerMatch(metas, title, year) {
  if (!Array.isArray(metas) || metas.length === 0) return null;
  const titleWords = String(title || '')
    .toLowerCase()
    .replace(/[^a-z0-9 ]/g, ' ')
    .split(/\s+/)
    .filter((w) => w.length >= 2);
  const cleanYear = year ? String(year).slice(0, 4) : '';

  const scored = metas
    .filter((m) => m && m.id)
    .map((m) => {
      const name = String(m.name || '').toLowerCase();
      const desc = String(m.description || '').toLowerCase();
      const combined = `${name} ${desc}`;

      let score = 0;
      const matchedWords = titleWords.filter((w) => name.includes(w)).length;
      if (titleWords.length > 0 && matchedWords === titleWords.length) score += 45;
      else if (matchedWords > 0) score += matchedWords * 12;
      else score -= 30;

      if (name.includes('trailer')) score += 35;
      if (name.includes('official')) score += 25;
      if (cleanYear && combined.includes(cleanYear)) score += 12;

      if (/\b(reaction|review|explained|breakdown|fan made|fan-made|parody|spoilers)\b/.test(name)) {
        score -= 80;
      }
      if (name.includes('teaser') && !name.includes('trailer')) {
        score -= 14;
      }
      const dur = parseDurationSeconds(m);
      if (dur && dur > 360) score -= 70;

      return { meta: m, score };
    })
    .sort((a, b) => b.score - a.score);

  const best = scored[0];
  return best && best.score > 10 ? best.meta : null;
}

async function fetchJsonWithTimeout(url, timeoutMs = 8000, externalSignal) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  const onExternalAbort = () => controller.abort();
  if (externalSignal) {
    if (externalSignal.aborted) controller.abort();
    else externalSignal.addEventListener('abort', onExternalAbort, { once: true });
  }
  try {
    const res = await fetch(url, { signal: controller.signal });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
    if (externalSignal) externalSignal.removeEventListener('abort', onExternalAbort);
  }
}

export async function resolveYouTubioTrailer({ title, year, seasonNumber, fallbackYoutubeId, signal } = {}) {
  const cleanTitle = String(title || '').trim();
  if (!cleanTitle) return null;

  const key = buildCacheKey(cleanTitle, year, seasonNumber);
  const cache = readCache();
  const cached = cache[key];
  if (cached && Date.now() - cached.ts < CACHE_TTL_MS) {
    if (cached.none) {
      return fallbackYoutubeId
        ? { ytId: fallbackYoutubeId, title: `${cleanTitle} Trailer`, source: 'metadata' }
        : null;
    }
    if (cached.ytId) return { ...cached, cached: true };
  }

  const query = buildTrailerQuery(cleanTitle, year, seasonNumber);
  const catalogUrl = `${YOUTUBIO_BASE}/catalog/YouTube/yt_id::ytsearch/search=${encodeURIComponent(query)}.json`;
  const catalogResp = await fetchJsonWithTimeout(catalogUrl, 8000, signal);
  if (signal?.aborted) return null;

  const metas = catalogResp?.metas || [];
  const bestMeta = pickBestTrailerMatch(metas, cleanTitle, year);
  if (!bestMeta?.id) {
    writeCache({ ...readCache(), [key]: { none: true, ts: Date.now() } });
    return fallbackYoutubeId
      ? { ytId: fallbackYoutubeId, title: `${cleanTitle} Trailer`, source: 'metadata' }
      : null;
  }

  const streamUrl = `${YOUTUBIO_BASE}/stream/YouTube/${encodeURIComponent(bestMeta.id)}.json`;
  const streamResp = await fetchJsonWithTimeout(streamUrl, 8000, signal);
  if (signal?.aborted) return null;

  const streams = streamResp?.streams || [];
  let ytId = streams.find((s) => s?.ytId)?.ytId || '';
  if (!ytId) {
    const ext = streams.find((s) => s?.externalUrl && s.externalUrl.includes('v='))?.externalUrl || '';
    if (ext) ytId = ext.split('v=')[1]?.split('&')[0] || '';
  }
  if (!ytId && String(bestMeta.id).startsWith('yt_id:')) {
    ytId = String(bestMeta.id).slice('yt_id:'.length).trim();
  }

  if (!ytId) {
    writeCache({ ...readCache(), [key]: { none: true, ts: Date.now() } });
    return fallbackYoutubeId
      ? { ytId: fallbackYoutubeId, title: `${cleanTitle} Trailer`, source: 'metadata' }
      : null;
  }

  const resolved = {
    ytId,
    title: bestMeta.name || `${cleanTitle} Official Trailer`,
    streamUrl: streams.find((s) => s?.url && s.url.startsWith('http'))?.url || null,
    source: 'youtubio',
    ts: Date.now(),
  };
  writeCache({ ...readCache(), [key]: resolved });
  return resolved;
}
