import 'dotenv/config';
import express from 'express';
import cors from 'cors';
import fs from 'fs';
import path from 'path';
import crypto from 'crypto';
import { fileURLToPath } from 'url';
import { Readable } from 'stream';
import { spawn, execFileSync } from 'child_process';
import { createRequire } from 'module';
import { AddonManager } from './addon-manager.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

// Bundled ffmpeg/ffprobe (do NOT rely on system PATH; works on Render).
// Backend is ESM ("type": "module"); use createRequire for the CJS packages.
const require = createRequire(import.meta.url);
const ffmpegStatic = require('ffmpeg-static'); // string | null
const ffprobeStatic = require('ffprobe-static'); // { path, ... }
const FFMPEG_PATH = process.env.FFMPEG_PATH || ffmpegStatic || 'ffmpeg';
const FFPROBE_PATH = process.env.FFPROBE_PATH || ffprobeStatic?.path || 'ffprobe';
import { fetchPlatformContent, resolveImdbId, validateTmdbKey, fetchTmdbSeasonEpisodes, searchTmdbId, fetchTmdbSimilar, fetchPersonCredits } from './tmdb.js';
import { cloudstreamManager } from './cloudstream-manager.js';
import { iptvManager } from './iptv-manager.js';
import { isSupabaseConfigured } from './supabase.js';
import { searchProviders } from './providers/index.js';
import { isStreamToken, resolveStreamToken } from './providers/stream-tokens.js';
import { ensureFreshMovieBoxUrl } from './providers/moviebox.js';
import { rewriteHlsManifest } from './hls-rewriter.js';

// Global crash protection
process.on('uncaughtException', (err) => {
  console.error('[SERVER CAUGHT EXCEPTION]:', err.message);
});
process.on('unhandledRejection', (reason) => {
  console.error('[SERVER UNHANDLED REJECTION]:', reason?.message || reason);
});

const app = express();
const port = Number(process.env.DEFAULT_APP_PORT) || (process.env.PORT === '8080' ? 3000 : Number(process.env.PORT)) || 3000;
const addonManager = new AddonManager();

app.use(cors());
app.use(express.json());

app.get('/api/health', (_req, res) => res.json({ status: 'ok', supabase: isSupabaseConfigured }));
app.get('/api/config', (_req, res) => { res.setHeader('Cache-Control', 'no-store'); res.json(addonManager.getConfig()); });
app.post('/api/config', async (req, res, next) => {
  try {
    res.setHeader('Cache-Control', 'no-store');
    const { tmdbApiKey, homeCatalogSections } = req.body || {};
    if (tmdbApiKey) {
      const isValid = await validateTmdbKey(tmdbApiKey);
      if (!isValid) {
        return res.status(400).json({ error: 'Invalid TMDB API key. Please check the key from themoviedb.org.' });
      }
    }
    const updated = addonManager.updateConfig({ tmdbApiKey, homeCatalogSections });
    return res.json({ success: true, config: updated });
  } catch (err) {
    next(err);
  }
});
app.get('/api/validate-tmdb', async (req, res) => {
  const key = typeof req.query.key === 'string' ? req.query.key.trim() : '';
  const valid = await validateTmdbKey(key);
  res.json({ valid });
});

app.get('/api/addons', (_req, res) => { res.setHeader('Cache-Control', 'no-store'); res.json(addonManager.list()); });

app.post('/api/addons', async (req, res, next) => {
  const { url, name } = req.body || {};
  if (typeof url !== 'string' || !url.trim()) {
    return res.status(400).json({ error: 'Please provide a valid addon URL.' });
  }

  try {
    const parsedUrl = new URL(url.trim());
    if (!['http:', 'https:'].includes(parsedUrl.protocol)) {
      return res.status(400).json({ error: 'Only HTTP or HTTPS addon URLs are allowed.' });
    }
    if (!parsedUrl.pathname.endsWith('/manifest.json')) {
      parsedUrl.pathname = `${parsedUrl.pathname.replace(/\/+$/, '')}/manifest.json`;
    }
    const candidate = { id: `validation-${Date.now()}`, url: parsedUrl.toString() };
    const manifest = await addonManager.getManifest(candidate);
    return res.status(201).json(addonManager.add({ url: candidate.url, name, manifest }));
  } catch (error) {
    if (error instanceof TypeError) return res.status(400).json({ error: 'The addon URL is invalid.' });
    if (error.message === 'Invalid Stremio addon manifest') {
      return res.status(400).json({ error: 'No valid Stremio addon manifest found at URL.' });
    }
    return res.status(400).json({ error: `Could not verify addon: ${error.message}` });
  }
});

app.delete('/api/addons/:id', (req, res) => {
  if (!addonManager.remove(req.params.id)) {
    return res.status(404).json({ error: 'Addon not found or cannot be removed.' });
  }
  return res.json({ success: true });
});

app.patch('/api/addons/:id/toggle', (req, res) => {
  const addon = addonManager.toggle(req.params.id);
  if (!addon) return res.status(404).json({ error: 'Addon not found.' });
  return res.json(addon);
});


// Task 3C-3: single-response home bootstrap. First few catalogs + first items in one call. Cached.
const HOME_CATALOG_CACHE = 'public, s-maxage=300, stale-while-revalidate=3600';
app.get('/api/home', async (_req, res, next) => {
  try {
    const HOME_ROWS = 12;     // first few catalogs
    const HOME_ITEMS = 20;    // first set of items per row
    const all = await addonManager.getAllCatalogs();
    const browseable = (all || []).filter((cat) => !(cat.extraRequired && cat.extraRequired.includes('search')));
    // TMDB first
    browseable.sort((a, b) => (String(b.addonId || '').startsWith('tmdb') ? 1 : 0) - (String(a.addonId || '').startsWith('tmdb') ? 1 : 0));
    const catalogs = browseable.slice(0, HOME_ROWS);
    const rows = await Promise.allSettled(catalogs.map(async (cat) => {
      try {
        const items = await addonManager.getCatalog(cat.addonId, cat.type, cat.id);
        return { ...cat, items: (Array.isArray(items) ? items : []).slice(0, HOME_ITEMS) };
      } catch {
        return { ...cat, items: [] };   // stale/empty fallback; row still rendered
      }
    }));
    const rowsOut = rows.map((r, i) => (r.status === 'fulfilled' ? r.value : { ...catalogs[i], items: [] }));
    res.setHeader('Cache-Control', HOME_CATALOG_CACHE);
    res.json({ catalogs, rows: rowsOut });
  } catch (error) {
    next(error);
  }
});

app.get('/api/catalogs', async (_req, res, next) => {
  try {
    res.setHeader('Cache-Control', 'public, s-maxage=300, stale-while-revalidate=3600');
    res.json(await addonManager.getAllCatalogs());
  } catch (error) {
    next(error);
  }
});

app.get('/api/catalog/:addonId/:type/:catalogId', async (req, res, next) => {
  try {
    const { genre, skip, search, page, country, classic, year, category, section, letter } = req.query;
    res.setHeader('Cache-Control', 'public, s-maxage=300, stale-while-revalidate=3600');
    res.json(await addonManager.getCatalog(req.params.addonId, req.params.type, req.params.catalogId, {
      ...(genre ? { genre } : {}),
      ...(skip ? { skip } : {}),
      ...(search ? { search } : {}),
      ...(page ? { page } : {}),
      ...(country ? { country } : {}),
      ...(classic ? { classic } : {}),
      ...(year ? { year } : {}),
      ...(category ? { category } : {}),
      ...(section ? { section } : {}),
      ...(letter ? { letter } : {})
    }));
  } catch (error) {
    next(error);
  }
});

app.get('/api/meta/:type/:id', async (req, res, next) => {
  try {
    const meta = await addonManager.getMeta(req.params.type, req.params.id);
    if (!meta) return res.status(404).json({ error: 'Details not found for this title.' });
    return res.json(meta);
  } catch (error) {
    next(error);
  }
});

app.get('/api/addons/health', async (_req, res, next) => {
  try {
    const health = await addonManager.getHealth();
    res.json({ health });
  } catch (error) {
    next(error);
  }
});

app.get('/api/subtitles/:type/:id', async (req, res, next) => {
  try {
    const subs = await addonManager.getSubtitles(req.params.type, req.params.id);
    // Player fetches subtitle URLs as-is (no base prefix), so provider proxy
    // paths must come back absolute. Respect x-forwarded-proto behind proxies.
    const forwardedProto = String(req.get('x-forwarded-proto') || '').split(',')[0].trim();
    const base = `${forwardedProto || req.protocol}://${req.get('host')}`;
    const normalized = (subs || []).map((sub) => (
      sub?.url && typeof sub.url === 'string' && sub.url.startsWith('/api/')
        ? { ...sub, url: `${base}${sub.url}` }
        : sub
    ));
    res.json({ subtitles: normalized });
  } catch (error) {
    next(error);
  }
});

app.post('/api/addons/refresh', async (_req, res, next) => {
  try {
    const list = await addonManager.refreshAddons();
    res.json(list);
  } catch (error) {
    next(error);
  }
});

app.get('/api/streams/:type/:id', async (req, res, next) => {
  try {
    res.setHeader('Cache-Control', 'no-store');
    res.json(await addonManager.getStreams(req.params.type, req.params.id));
  } catch (error) {
    next(error);
  }
});

app.get('/api/streams/:type/:id/live', async (req, res) => {
  res.setHeader('Content-Type', 'text/event-stream');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('Cache-Control', 'no-cache, no-transform');
  res.setHeader('Connection', 'keep-alive');
  res.flushHeaders?.();

  let closed = false;
  req.on('close', () => {
    closed = true;
  });

  try {
    await addonManager.getStreamsLive(req.params.type, req.params.id, (chunk) => {
      if (closed) return;
      if (chunk.event === 'done') {
        res.write(`event: done\ndata: ${JSON.stringify(chunk)}\n\n`);
      } else {
        res.write(`event: addon_streams\ndata: ${JSON.stringify(chunk)}\n\n`);
      }
    });
  } catch (error) {
    if (!closed) {
      res.write(`event: error\ndata: ${JSON.stringify({ error: error.message })}\n\n`);
    }
  } finally {
    if (!closed) {
      res.end();
    }
  }
});

// More Like This / Similar Titles
app.get('/api/meta/:type/:id/similar', async (req, res, next) => {
  try {
    const items = await fetchTmdbSimilar(req.params.type, req.params.id);
    return res.json({ results: items });
  } catch (error) {
    next(error);
  }
});

// Actor Filmography & Credits
app.get('/api/person/:nameOrId/credits', async (req, res, next) => {
  try {
    const result = await fetchPersonCredits(req.params.nameOrId);
    return res.json(result);
  } catch (error) {
    next(error);
  }
});

// TV Series Season Episodes (e.g. CID, Game of Thrones, Anime)
app.get('/api/meta/series/:id/season/:seasonNumber', async (req, res, next) => {
  try {
    const targetSeason = parseInt(req.params.seasonNumber, 10) || 1;

    // 1. Check if addonManager already has metadata with videos for this series (e.g. Cinemeta / Stremio addons)
    const meta = await addonManager.getMeta('series', req.params.id);
    if (meta && Array.isArray(meta.videos) && meta.videos.length > 0) {
      const seasonVideos = meta.videos.filter((v) => (v.season === undefined ? 1 : v.season) === targetSeason);
      if (seasonVideos.length > 0) {
        const episodes = seasonVideos.map((v) => ({
          id: v.id || `${req.params.id}:${targetSeason}:${v.number || v.episode || 1}`,
          episodeNumber: v.number || v.episode || 1,
          seasonNumber: v.season || targetSeason,
          name: v.title || v.name || `Episode ${v.number || v.episode || 1}`,
          overview: v.overview || '',
          stillPath: v.thumbnail || null,
          airDate: v.released ? v.released.slice(0, 10) : '',
          runtime: null,
          voteAverage: null
        }));
        return res.json({ episodes });
      }
    }

    // 2. Query TMDB
    let episodes = await fetchTmdbSeasonEpisodes(req.params.id, targetSeason);

    // 3. Fallback: if id didn't return episodes but meta.name is known (e.g. "C.I.D."), search TMDB TV
    if ((!episodes || episodes.length === 0) && meta?.name) {
      const tmdbSearch = await searchTmdbId(meta.name, 'series');
      if (tmdbSearch?.tmdbId) {
        episodes = await fetchTmdbSeasonEpisodes(tmdbSearch.tmdbId, targetSeason);
      }
    }

    res.json({ episodes: episodes || [] });
  } catch (error) {
    next(error);
  }
});

// IPTV API endpoints (M3U / M3U8 / Xtream Codes Live TV)
app.get('/api/iptv/playlists', (_req, res) => {
  res.json({ playlists: iptvManager.getPlaylists() });
});

app.post('/api/iptv/playlists', async (req, res) => {
  try {
    const pl = await iptvManager.addPlaylist(req.body);
    res.json({ success: true, playlist: pl, playlists: iptvManager.getPlaylists() });
  } catch (err) {
    res.status(400).json({ error: err.message || 'Failed to add IPTV playlist.' });
  }
});

app.delete('/api/iptv/playlists/:id', async (req, res) => {
  try {
    const list = await iptvManager.removePlaylist(req.params.id);
    res.json({ success: true, playlists: list });
  } catch (err) {
    res.status(400).json({ error: err.message || 'Failed to remove IPTV playlist.' });
  }
});

app.patch('/api/iptv/playlists/:id/toggle', async (req, res) => {
  try {
    const list = await iptvManager.togglePlaylist(req.params.id);
    res.json({ success: true, playlists: list });
  } catch (err) {
    res.status(400).json({ error: err.message || 'Failed to toggle IPTV playlist.' });
  }
});

app.post('/api/iptv/refresh', async (_req, res) => {
  try {
    await iptvManager._refreshChannels();
    res.json({ success: true, count: iptvManager.channels.length, playlists: iptvManager.getPlaylists() });
  } catch (err) {
    res.status(500).json({ error: err.message || 'Failed to refresh channels' });
  }
});

app.get('/api/iptv/channels', (req, res) => {
  const { category, search, limit, offset } = req.query;
  const data = iptvManager.getChannels(
    category || '',
    search || '',
    parseInt(limit, 10) || 1000,
    parseInt(offset, 10) || 0
  );
  res.json(data);
});

app.get('/api/iptv/categories', (_req, res) => {
  res.json({ categories: iptvManager.categories });
});

app.get('/api/iptv/stream/:id', (req, res) => {
  const stream = iptvManager.getChannelStream(req.params.id);
  if (!stream) return res.status(404).json({ error: 'IPTV stream not found.' });
  res.json(stream);
});

// SSRF Protection: Block private, localhost, and link-local IP addresses (Except explicitly allowed user BDIX / local FTP servers)
const ALLOWED_BDIX_IPS = new Set([
  '172.19.178.179',
  '10.10.10.3',
  '103.96.104.6',
  '172.16.50.4',
  '103.203.93.2',
  '103.203.93.4'
]);

function isPrivateOrBlockedHost(hostname) {
  if (!hostname) return true;
  const h = hostname.toLowerCase().trim();

  // Only block loopback and cloud metadata - ALLOW all local/BDIX FTP subnets (10.x, 172.16-31.x, 192.168.x)
  if (h === 'localhost' || h.endsWith('.localhost') || h === '127.0.0.1' || h === '::1' || h === '0.0.0.0') {
    return true;
  }
  if (h === '169.254.169.254' || h.startsWith('169.254.')) {
    return true;
  }
  return false;
}

// Stream Proxy for streams requiring custom headers (Referer, Origin, Cookie) or cross-origin playback
// Opaque provider tokens (MovieBox-TUI port) are resolved server-side here:
// `?url=<uuid>` looks up the real signed upstream URL + headers from the
// in-memory store, so nothing sensitive reaches the browser or logs.
const streamProxyHandler = async (req, res) => {
  const reqOrigin = req.headers.origin;
  const allowOrigin = reqOrigin || '*';

  res.setHeader('Access-Control-Allow-Origin', allowOrigin);
  res.setHeader('Vary', 'Origin');
  res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, OPTIONS');
  res.setHeader('Access-Control-Allow-Headers', '*');

  if (req.method === 'OPTIONS') {
    return res.status(204).end();
  }

  const rawTargetUrl = req.query.url;
  if (!rawTargetUrl || typeof rawTargetUrl !== 'string') {
    return res.status(400).send('Missing url parameter');
  }

  let targetUrl = rawTargetUrl;
  let tokenHeaders = {};
  let tokenMeta = null;
  if (isStreamToken(rawTargetUrl)) {
    const resolved = resolveStreamToken(rawTargetUrl);
    if (!resolved) {
      return res.status(410).send('Stream token expired or invalid');
    }
    targetUrl = resolved.url;
    tokenHeaders = resolved.headers;
    tokenMeta = resolved.meta;
  }

  if (tokenMeta?.subjectId && tokenMeta?.resourceId) {
    // MovieBox detector links are signed and time-limited (?sign=&t=): refresh
    // them shortly before expiry so long playback sessions never hit a stale
    // URL (port of refresh_moviebox_source, debounced inside the provider).
    targetUrl = await ensureFreshMovieBoxUrl(targetUrl, tokenMeta, { deadline: Date.now() + 6000 });
  }

  let customHeaders = {};
  if (req.query.headers) {
    try {
      customHeaders = JSON.parse(req.query.headers);
    } catch {}
  }
  customHeaders = { ...customHeaders, ...tokenHeaders };

  // Auto-attach MovieLinkBD origin headers for fsldownload streams
  if (targetUrl.includes('fsldownload.com') || targetUrl.includes('movielinkbd')) {
    customHeaders['Referer'] = customHeaders['Referer'] || 'https://movielinkbd.com/';
    customHeaders['Origin'] = customHeaders['Origin'] || 'https://movielinkbd.com';
  }

  // --- Emby support: forward Emby auth headers; accept api_key + propagate as X-Emby-Token ---
  // Emby streams require X-Emby-Token (or api_key). Preserve any X-Emby-* / Authorization passed in headers=...
  const isEmby = /emby/i.test(targetUrl) || Object.keys(customHeaders).some((k) => /x-emby|emby/i.test(k));
  try {
    const tUrl = new URL(targetUrl);
    const apiKeyParam = tUrl.searchParams.get('api_key') || tUrl.searchParams.get('apikey') || tUrl.searchParams.get('X-Emby-Token') || tUrl.searchParams.get('X-Emby-Token'.toLowerCase());
    if (apiKeyParam) {
      customHeaders['X-Emby-Token'] = customHeaders['X-Emby-Token'] || apiKeyParam;
    }
  } catch {}
  if (customHeaders['X-Emby-Token'] && !customHeaders['X-Emby-Authorization']) {
    customHeaders['X-Emby-Authorization'] = customHeaders['X-Emby-Authorization'] || ('MediaBrowser Token="' + customHeaders['X-Emby-Token'] + '"');
  }
  // case-insensitive copy of Emby/Auth headers (some clients send lowercase)
  for (const [k, v] of Object.entries({ ...customHeaders })) {
    if (/^x-emby/i.test(k)) customHeaders[k] = v;
  }

  const reqHeaders = {
    ...customHeaders,
    'User-Agent': customHeaders['User-Agent'] || req.headers['user-agent'] || 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36'
  };
  if (req.headers.range) {
    reqHeaders['range'] = req.headers.range;
  }
  // forward any incoming Emby headers from the browser too
  for (const [k, v] of Object.entries(req.headers)) {
    if (/^x-emby/i.test(k) && v && !(k.toLowerCase() in reqHeaders)) reqHeaders[k] = v;
  }

  const abortController = new AbortController();
  req.on('close', () => {
    try {
      abortController.abort();
    } catch {}
  });

  try {
    let currentUrl = targetUrl.trim();
    let redirects = 0;
    const maxRedirects = 5;
    let upstreamRes = null;

    while (redirects <= maxRedirects) {
      let parsed;
      try {
        parsed = new URL(currentUrl);
      } catch {
        return res.status(400).json({ error: 'Invalid URL format' });
      }

      if (!['http:', 'https:'].includes(parsed.protocol)) {
        return res.status(400).json({ error: 'Invalid protocol. Only HTTP and HTTPS are allowed.' });
      }

      if (isPrivateOrBlockedHost(parsed.hostname)) {
        return res.status(403).json({ error: 'Access to private or link-local address is forbidden (SSRF protection).' });
      }

      upstreamRes = await fetch(currentUrl, {
        method: req.method === 'HEAD' ? 'HEAD' : 'GET',
        headers: reqHeaders,
        redirect: 'manual',
        signal: abortController.signal
      });

      if ([301, 302, 303, 307, 308].includes(upstreamRes.status)) {
        const location = upstreamRes.headers.get('location');
        if (!location) break;
        currentUrl = new URL(location, currentUrl).toString();
        redirects++;
        if (redirects > maxRedirects) {
          return res.status(502).json({ error: 'Too many redirects (limit 5 exceeded).' });
        }
        continue;
      }
      break;
    }

    if (!upstreamRes) {
      return res.status(502).json({ error: 'Failed to connect to upstream stream.' });
    }

    res.status(upstreamRes.status);
    const passHeaders = ['content-length', 'content-range', 'accept-ranges', 'cache-control'];
    for (const h of passHeaders) {
      const val = upstreamRes.headers.get(h);
      if (val) res.setHeader(h, val);
    }

    // Explicitly allow seeking in browser player
    res.setHeader('Accept-Ranges', 'bytes');

    // Clean & standardize Content-Type for HTML5 video players
    const rawCt = (upstreamRes.headers.get('content-type') || '').toLowerCase();
    const isM3u8 = rawCt.includes('mpegurl') || currentUrl.toLowerCase().split('?')[0].endsWith('.m3u8');
    if (rawCt.includes('video/mp4') || currentUrl.toLowerCase().includes('.mp4')) {
      res.setHeader('Content-Type', 'video/mp4');
    } else if (isM3u8) {
      res.setHeader('Content-Type', 'application/vnd.apple.mpegurl');
    } else if (rawCt.includes('video/webm') || currentUrl.toLowerCase().includes('.webm')) {
      res.setHeader('Content-Type', 'video/webm');
    } else if (rawCt) {
      res.setHeader('Content-Type', rawCt.split(',')[0].trim());
    }

    if (req.method === 'HEAD') {
      return res.end();
    }

    // Intercept and rewrite HLS playlists so all variant, audio, and segment URIs route through proxy
    if (isM3u8 && upstreamRes.body) {
      try {
        const manifestText = await upstreamRes.text();
        const rewritten = rewriteHlsManifest(manifestText, currentUrl, customHeaders);
        res.setHeader('Content-Length', Buffer.byteLength(rewritten, 'utf8'));
        return res.send(rewritten);
      } catch (manifestErr) {
        // Fallback to streaming if text read failed
      }
    }

    if (upstreamRes.body) {
      const bodyStream = typeof upstreamRes.body.pipe === 'function' ? upstreamRes.body : Readable.fromWeb(upstreamRes.body);
      // Without these handlers an aborted client request threw an uncaught "This operation was aborted"
      bodyStream.on('error', () => { try { res.destroy(); } catch {} });
      res.on('close', () => { try { bodyStream.destroy(); } catch {} });
      bodyStream.pipe(res);
    } else {
      res.end();
    }
  } catch (err) {
    if (!res.headersSent && err.name !== 'AbortError') {
      // Token-resolved targets are signed/credentialed — never echo their URLs.
      const detail = Object.keys(tokenHeaders).length > 0
        ? 'upstream fetch failed'
        : err.message;
      res.status(502).json({ error: 'Proxy error: ' + detail });
    }
  }
};

app.all('/api/proxy/stream', streamProxyHandler);
// Extension-suffixed variant so the player's extension/HLS detection
// (split('?')[0].endsWith('.m3u8')) works for proxied token URLs.
app.all('/api/proxy/stream.:ext', streamProxyHandler);
app.all('/proxy', streamProxyHandler);
app.all('/api/proxy', streamProxyHandler);

app.get('/api/search', async (req, res, next) => {
  const query = typeof req.query.q === 'string' ? req.query.q.trim() : '';
  if (!query) return res.json([]);
  try {
    // MovieBox-TUI providers (MovieBox + Dramachi) search in parallel with
    // addon catalogs; failures degrade to catalog-only results.
    const providerPromise = searchProviders(query).catch(() => []);

    const catalogs = await addonManager.getAllCatalogs();
    const matchingCatalogs = catalogs.filter((catalog) => (
      catalog.extra?.some((entry) => entry.name === 'search')
    )).slice(0, 10);
    const results = await Promise.allSettled(matchingCatalogs.map((catalog) => (
      addonManager.getCatalog(catalog.addonId, catalog.type, catalog.id, { search: query })
    )));
    const unique = new Map();
    for (const result of results) {
      if (result.status !== 'fulfilled') continue;
      for (const item of result.value) {
        if (item?.id && !unique.has(item.id)) unique.set(item.id, item);
      }
    }
    const providerItems = await providerPromise;
    for (const item of providerItems) {
      if (item?.id && !unique.has(item.id)) unique.set(item.id, item);
    }
    return res.json([...unique.values()]);
  } catch (error) {
    return next(error);
  }
});

// TMDB Platform Discovery & Content (Landscape movies & series)
app.get('/api/platforms/content', async (req, res, next) => {
  try {
    const platform = typeof req.query.platform === 'string' ? req.query.platform.trim() : 'Netflix';
    const category = typeof req.query.category === 'string' ? req.query.category.trim() : '';
    const id = typeof req.query.id === 'string' ? req.query.id.trim() : '';
    const items = await fetchPlatformContent(platform, { category, id });
    res.json(items);
  } catch (error) {
    next(error);
  }
});

// Resolve TMDB item to IMDB id for seamless streaming playback
app.get('/api/tmdb-to-imdb/:type/:id', async (req, res, next) => {
  try {
    const imdbId = await resolveImdbId(req.params.type, req.params.id);
    res.json({ imdbId });
  } catch (error) {
    next(error);
  }
});

// ─── Direct Stream Link Extractor (Extract .m3u8 / .mp4 from embed pages) ───
function unpackPacker(packedCode) {
  try {
    const match = packedCode.match(/}\s*\('(.*)',\s*(\d+),\s*(\d+),\s*'(.*)'\.split\('\|'\)/s);
    if (!match) return null;
    let [, p, a, c, k] = match;
    a = parseInt(a, 10);
    c = parseInt(c, 10);
    k = k.split('|');
    const e = (val) => (val < a ? '' : e(parseInt(val / a, 10))) + ((val = val % a) > 35 ? String.fromCharCode(val + 29) : val.toString(36));
    while (c--) {
      if (k[c]) {
        p = p.replace(new RegExp('\\b' + e(c) + '\\b', 'g'), k[c]);
      }
    }
    return p;
  } catch {
    return null;
  }
}

function extractVideoUrls(html) {
  if (!html || typeof html !== 'string') return [];
  const urls = [];

  const m3u8Matches = html.matchAll(/(https?:\\?\/\\?\/[^"'`\s<>]+\.m3u8[^"'`\s<>]*)/gi);
  for (const m of m3u8Matches) {
    urls.push(m[1].replace(/\\\//g, '/'));
  }

  const mp4Matches = html.matchAll(/(https?:\\?\/\\?\/[^"'`\s<>]+\.mp4[^"'`\s<>]*)/gi);
  for (const m of mp4Matches) {
    urls.push(m[1].replace(/\\\//g, '/'));
  }

  const packedMatches = html.matchAll(/eval\(function\(p,a,c,k,e,d[\s\S]*?\.split\('\|'\)\)\)/gi);
  for (const pm of packedMatches) {
    const unpacked = unpackPacker(pm[0]);
    if (unpacked) {
      const subM3u8 = unpacked.matchAll(/(https?:\\?\/\\?\/[^"'`\s<>]+\.m3u8[^"'`\s<>]*)/gi);
      for (const sm of subM3u8) {
        urls.push(sm[1].replace(/\\\//g, '/'));
      }
      const subMp4 = unpacked.matchAll(/(https?:\\?\/\\?\/[^"'`\s<>]+\.mp4[^"'`\s<>]*)/gi);
      for (const smp of subMp4) {
        urls.push(smp[1].replace(/\\\//g, '/'));
      }
    }
  }

  return [...new Set(urls)].filter((u) => !u.includes('google-analytics') && !u.includes('doubleclick') && !u.includes('recaptcha'));
}

app.get('/api/resolve-direct-stream', async (req, res) => {
  let targetUrl = typeof req.query.url === 'string' ? req.query.url.trim() : '';
  if (!targetUrl) return res.json({ success: false, error: 'URL is required' });

  // Unpack Sootio resolver link if present
  if (targetUrl.includes('/httpstreaming/')) {
    try {
      const extracted = decodeURIComponent(targetUrl.split('/httpstreaming/')[1]);
      if (extracted && extracted.startsWith('http')) {
        targetUrl = extracted;
      }
    } catch {}
  }

  try {
    const fetchRes = await fetch(targetUrl, {
      headers: {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36',
        'Referer': targetUrl
      },
      redirect: 'follow',
      signal: AbortSignal.timeout(8000)
    });

    if (!fetchRes.ok) {
      return res.json({ success: false, error: `HTTP ${fetchRes.status}` });
    }

    const html = await fetchRes.text();
    let urls = extractVideoUrls(html);

    // Look for PlayDrive window.__PA_PLAY__ configuration
    const paMatch = html.match(/window\.__PA_PLAY__\s*=\s*(\{[\s\S]*?\});/);
    if (paMatch) {
      try {
        const paData = JSON.parse(paMatch[1]);
        if (Array.isArray(paData.streams) && paData.streams.length > 0) {
          for (const s of paData.streams) {
            if (s.m3u8_url) urls.push(s.m3u8_url);
            if (s.video_url) urls.push(s.video_url);
          }
          if (urls.length > 0) {
            const firstStream = paData.streams[0];
            return res.json({
              success: true,
              directUrl: urls[0],
              allUrls: urls,
              playerType: 'playdrive',
              title: paData.movie?.title,
              languages: firstStream.languages,
              qualities: firstStream.qualities,
              thumbsVtt: firstStream.thumbs_vtt_url
            });
          }
        }
      } catch (e) {
        console.error('[RESOLVE] Error parsing __PA_PLAY__:', e.message);
      }
    }

    // Look for PixelDrain or Direct download/stream links in page
    if (urls.length === 0) {
      const pdMatch = html.match(/https?:\/\/(?:www\.)?pixeldrain\.com\/u\/([a-zA-Z0-9_-]+)/i);
      if (pdMatch) {
        urls.push(`https://pixeldrain.com/api/file/${pdMatch[1]}`);
      }
      const hubMatch = html.match(/href="([^"]*(?:hubcloud|drive|download|fastdl|stream)[^"]*\.m3u8[^"]*)"/i);
      if (hubMatch) {
        urls.push(hubMatch[1]);
      }
    }

    if (urls.length > 0) {
      const best = urls.find((u) => u.includes('.m3u8')) || urls[0];
      return res.json({ success: true, directUrl: best, allUrls: urls });
    }

    return res.json({ success: false, message: 'No direct video stream could be extracted.' });
  } catch (err) {
    return res.json({ success: false, error: err.message });
  }
});

// ─── PlayDrive VIP Dedicated Web Player Endpoint ───
// Renders the exact PlayDrive player (Dialogue Boost, Loudness Normalization, Stats for Nerds, Multi-Audio Tracks)
app.get(['/api/player/playdrive', '/playdrive'], async (req, res) => {
  const embedUrl = typeof req.query.embed === 'string' ? req.query.embed.trim() : '';
  const rawStreamUrl = typeof req.query.url === 'string' ? req.query.url.trim() : '';
  const title = typeof req.query.title === 'string' ? req.query.title.trim() : 'Playing Video';
  const poster = typeof req.query.poster === 'string' ? req.query.poster.trim() : '';
  const lang = typeof req.query.lang === 'string' ? req.query.lang.trim() : 'Original Audio';

  try {
    let html = '';
    const templatePath = path.join(__dirname, 'playdrive-template.html');

    if (embedUrl) {
      let targetEmbed = embedUrl;
      if (!targetEmbed.startsWith('http')) {
        targetEmbed = `https://playdrive.vip/e/${targetEmbed}`;
      }
      const pRes = await fetch(targetEmbed, {
        headers: {
          'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36',
          'Referer': targetEmbed
        }
      });
      if (pRes.ok) {
        html = await pRes.text();
        // Rewrite asset paths
        html = html.replace(/href="\/assets\//g, 'href="https://playdrive.vip/assets/');
        html = html.replace(/src="\/assets\//g, 'src="https://playdrive.vip/assets/');
        html = html.replace(/src="\/uploads\//g, 'src="https://playdrive.vip/uploads/');
        html = html.replace(/href="\/uploads\//g, 'href="https://playdrive.vip/uploads/');
        // Disable embed-guard blocking
        html = html.replace(/window\.__PA_REQUIRE_REFERRER__\s*=\s*(true|false);/, 'window.__PA_REQUIRE_REFERRER__ = false;\nwindow.__PA_EMBED_GUARD_OK__ = true;');
        html = html.replace(/<script defer src="[^"]*embed-guard\.js[^"]*"><\/script>/, '<!-- embed-guard disabled -->');
      }
    }

    if (!html && fs.existsSync(templatePath)) {
      html = fs.readFileSync(templatePath, 'utf8');
      const targetStream = rawStreamUrl || 'https://uprising.best/range/UBBCMH2orAb_CkhSZ0949fU-J0fxxkGyj_04oeRbCC9IqoOFcaLmmNtPAiGe7T9oQe5lLEasuaNYPUZmflAhHcUxGc_lduO32W-1AFRAEP5ejwZDzrSJ2Q.js';

      const streamObj = {
        id: 1,
        m3u8_url: targetStream,
        video_url: targetStream,
        domain_name: 'local',
        languages: [
          { id: 1, code: 'und', name: lang }
        ],
        qualities: [
          { id: 1, slug: 'auto', label: 'Auto (HD)', height: 1080 },
          { id: 2, slug: '1080p', label: '1080p', height: 1080 },
          { id: 3, slug: '720p', label: '720p', height: 720 },
          { id: 4, slug: '480p', label: '480p', height: 480 }
        ]
      };

      const itemObj = {
        viewkey: 'local-1',
        id: 1,
        title: title,
        original_title: title,
        overview: title,
        poster: poster || 'https://image.tmdb.org/t/p/original/3icyRAqgakNcQn6aDVz9libFmBA.jpg',
        cover: poster || 'https://image.tmdb.org/t/p/original/3icyRAqgakNcQn6aDVz9libFmBA.jpg',
        thumbnail: poster || 'https://image.tmdb.org/t/p/w300/3icyRAqgakNcQn6aDVz9libFmBA.jpg',
        video_url: targetStream,
        domain_name: 'local',
        languages: [
          { id: 1, code: 'und', name: lang }
        ],
        qualities: [
          { id: 1, slug: 'auto', label: 'Auto (HD)', height: 1080 },
          { id: 2, slug: '1080p', label: '1080p', height: 1080 },
          { id: 3, slug: '720p', label: '720p', height: 720 },
          { id: 4, slug: '480p', label: '480p', height: 480 }
        ],
        is_custom: true
      };

      const customPlayConfig = {
        ok: true,
        movie: {
          title: title,
          overview: title,
          poster_url: poster,
          cover_url: poster,
          runtime_minutes: 120,
          type_slug: 'movie'
        },
        streams: [streamObj],
        item: itemObj
      };

      html = html.replace('/*__PA_PLAY_JSON__*/', JSON.stringify(customPlayConfig));
      html = html.replace(/<title>.*?<\/title>/, `<title>${title} — PlayDrive Player</title>`);
    }

    if (!html) {
      return res.status(404).send('<h3>PlayDrive Player template not found</h3>');
    }

    res.setHeader('Content-Type', 'text/html; charset=utf-8');
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.removeHeader('X-Frame-Options');
    return res.send(html);
  } catch (err) {
    console.error('[PLAYDRIVE ROUTE ERROR]:', err.message);
    return res.status(500).send(`<h3>Error initializing PlayDrive Player: ${err.message}</h3>`);
  }
});

// ─── CloudStream Repository & Extension Endpoints ───
app.get('/api/cloudstream/repos', (_req, res) => {
  res.json({
    repos: cloudstreamManager.getRepos(),
    masterEnabled: cloudstreamManager.getMasterStatus()
  });
});

app.patch('/api/cloudstream/toggle', (_req, res) => {
  const masterEnabled = cloudstreamManager.toggleMaster();
  addonManager.clearCaches();
  res.json({ success: true, masterEnabled });
});

app.post('/api/cloudstream/repos', async (req, res, next) => {
  try {
    const { url } = req.body || {};
    if (!url) return res.status(400).json({ error: 'CloudStream repository URL is required.' });
    const result = await cloudstreamManager.addRepo(url);
    addonManager.clearCaches();
    res.json({
      success: true,
      repo: result.repo,
      repos: result.repos,
      masterEnabled: result.masterEnabled
    });
  } catch (error) {
    res.status(400).json({ error: error.message || 'Failed to add CloudStream repository. Please check URL.' });
  }
});

app.delete('/api/cloudstream/repos/:id', async (req, res, next) => {
  try {
    const updated = await cloudstreamManager.removeRepo(req.params.id);
    addonManager.clearCaches();
    res.json({ success: true, repos: updated, masterEnabled: cloudstreamManager.getMasterStatus() });
  } catch (error) {
    next(error);
  }
});

app.patch('/api/cloudstream/repos/:id/toggle', (req, res) => {
  const result = cloudstreamManager.toggleRepo(req.params.id);
  addonManager.clearCaches();
  res.json({ success: true, enabled: result.enabled, repos: result.repos });
});

app.patch('/api/cloudstream/repos/:repoId/plugins/:pluginId/toggle', (req, res) => {
  const result = cloudstreamManager.togglePlugin(req.params.repoId, req.params.pluginId);
  addonManager.clearCaches();
  res.json({ success: true, enabled: result.enabled, repos: result.repos });
});

app.patch('/api/cloudstream/repos/:repoId/enable-all', (req, res) => {
  const updated = cloudstreamManager.setAllPlugins(req.params.repoId, true);
  addonManager.clearCaches();
  res.json({ success: true, repos: updated });
});

app.patch('/api/cloudstream/repos/:repoId/disable-all', (req, res) => {
  const updated = cloudstreamManager.setAllPlugins(req.params.repoId, false);
  addonManager.clearCaches();
  res.json({ success: true, repos: updated });
});

// In-memory telemetry log for playback errors
const playbackErrors = [];
const MAX_PLAYBACK_ERRORS = 200;

app.post('/api/playback-error', (req, res) => {
  const { movieId, sourceId, errorType, browser, os, canPlayType, audioTracksCount } = req.body || {};
  const record = {
    movieId: typeof movieId === 'string' ? movieId.slice(0, 100) : 'unknown',
    sourceId: typeof sourceId === 'string' ? sourceId.slice(0, 100) : 'unknown',
    errorType: typeof errorType === 'string' ? errorType.slice(0, 200) : 'unknown',
    browser: typeof browser === 'string' ? browser.slice(0, 100) : 'unknown',
    os: typeof os === 'string' ? os.slice(0, 100) : 'unknown',
    audioTracksCount: typeof audioTracksCount === 'number' ? audioTracksCount : 0,
    timestamp: new Date().toISOString()
  };
  playbackErrors.unshift(record);
  if (playbackErrors.length > MAX_PLAYBACK_ERRORS) playbackErrors.pop();
  res.json({ success: true });
});

app.get('/api/playback-errors', (_req, res) => {
  res.json(playbackErrors);
});

// Transcode and Probe Services

const MAX_CONCURRENT_TRANSCODES = 6;
let activeTranscodes = 0;
const ffprobeCache = new Map(); // url -> {data, ts}
const FFPROBE_TTL = 10 * 60 * 1000;

function isAllowedMediaSource(targetUrl) {
  try {
    const parsed = new URL(targetUrl);
    if (!['http:', 'https:'].includes(parsed.protocol)) return false;
    if (isPrivateOrBlockedHost(parsed.hostname)) return false;
    return true;
  } catch {
    return false;
  }
}

function isH264Codec(codec = '') {
  const c = codec.toLowerCase();
  return c.includes('h264') || c.includes('avc') || c.includes('avc1');
}

async function probeSource(url, customHeaders = {}) {
  const key = url;
  const cached = ffprobeCache.get(key);
  if (cached && Date.now() - cached.ts < FFPROBE_TTL) return cached.data;
  return new Promise((resolve) => {
    try {
      const otherHeaders = Object.entries(customHeaders)
        .filter(([k]) => k.toLowerCase() !== 'user-agent')
        .map(([k, v]) => `${k}: ${v}`)
        .join('\r\n');
      const userAgent = customHeaders['User-Agent'] || customHeaders['user-agent'];
      const args = ['-v', 'quiet', '-print_format', 'json', '-show_streams', '-show_format'];
      if (otherHeaders) {
        args.push('-headers', otherHeaders + '\r\n');
      }
      if (userAgent) {
        args.push('-user_agent', userAgent);
      }
      args.push(url);
      const proc = spawn(FFPROBE_PATH, args, { timeout: 6000 });
      let out = '';
      let err = '';
      proc.stdout.on('data', (d) => { out += d.toString(); });
      proc.stderr.on('data', (d) => { err += d.toString(); });
      const t = setTimeout(() => { try { proc.kill(); } catch {} }, 6000);
      proc.on('close', () => {
        clearTimeout(t);
        try {
          const json = JSON.parse(out || '{}');
          const streams = Array.isArray(json.streams) ? json.streams : [];
          const v = streams.find(s => s.codec_type === 'video') || {};
          const audioStreams = streams.filter(s => s.codec_type === 'audio').map((a, idx) => ({
            index: a.index,
            audioIdx: idx,
            codec: a.codec_name || a.codec_tag_string || '',
            channels: a.channels || 2,
            language: a.tags?.language || a.tags?.title || `Track ${idx + 1}`,
            title: a.tags?.title || a.tags?.language || `Audio ${idx + 1}`
          }));
          const data = {
            videoCodec: v.codec_name || v.codec_tag_string || '',
            audioCodec: audioStreams[0]?.codec || '',
            audioTracks: audioStreams,
            duration: Number(json.format?.duration || 0),
            container: json.format?.format_name || '',
            width: v.width || 0,
            height: v.height || 0
          };
          ffprobeCache.set(key, { data, ts: Date.now() });
          resolve(data);
        } catch {
          resolve({ videoCodec: '', audioCodec: '', audioTracks: [], container: '', width: 0, height: 0, duration: 0 });
        }
      });
      proc.on('error', () => { clearTimeout(t); resolve({ videoCodec: '', audioCodec: '', audioTracks: [], container: '', width: 0, height: 0, duration: 0 }); });
    } catch {
      resolve({ videoCodec: '', audioCodec: '', audioTracks: [], container: '', width: 0, height: 0, duration: 0 });
    }
  });
}

// GET /api/media/probe?url=... Probe video/audio tracks for web compatibility & audio selection
app.get('/api/media/probe', async (req, res) => {
  let rawUrl = typeof req.query.url === 'string' ? req.query.url.trim() : '';
  if (!rawUrl) return res.status(400).json({ error: 'Missing url parameter' });

  let tokenHeaders = {};
  let tokenMeta = null;
  let isFromToken = false;

  if (rawUrl.includes('/api/proxy/stream') || rawUrl.includes('/api/transcode/stream')) {
    try {
      const full = new URL(rawUrl, 'http://localhost');
      const innerUrl = full.searchParams.get('url');
      if (innerUrl) rawUrl = innerUrl;
      const innerHeaders = full.searchParams.get('headers');
      if (innerHeaders) {
        try {
          const parsed = typeof innerHeaders === 'string' ? JSON.parse(innerHeaders) : innerHeaders;
          tokenHeaders = { ...tokenHeaders, ...parsed };
        } catch {}
      }
    } catch {}
  }

  if (req.query.headers) {
    try {
      const parsed = typeof req.query.headers === 'string' ? JSON.parse(req.query.headers) : req.query.headers;
      tokenHeaders = { ...tokenHeaders, ...parsed };
    } catch {}
  }

  const explicitToken = typeof req.query.token === 'string' ? req.query.token.trim() : '';
  const tokenCandidate = (isStreamToken(explicitToken) ? explicitToken : (isStreamToken(rawUrl) ? rawUrl : null));
  if (tokenCandidate) {
    isFromToken = true;
    const resolved = resolveStreamToken(tokenCandidate);
    if (resolved) {
      rawUrl = resolved.url;
      tokenHeaders = { ...tokenHeaders, ...(resolved.headers || {}) };
      tokenMeta = resolved.meta || null;
    }
  }

  if (tokenMeta?.subjectId && tokenMeta?.resourceId) {
    try {
      rawUrl = await ensureFreshMovieBoxUrl(rawUrl, tokenMeta, { deadline: Date.now() + 6000 });
    } catch {}
  }

  let target;
  try {
    target = new URL(rawUrl);
  } catch {
    return res.status(400).json({ error: 'Invalid URL' });
  }

  if (!['http:', 'https:'].includes(target.protocol)) return res.status(400).json({ error: 'Only http/https allowed' });
  if (isPrivateOrBlockedHost(target.hostname)) return res.status(403).json({ error: 'SSRF protection: Private addresses forbidden' });

  const customHeaders = { ...tokenHeaders };
  if (rawUrl.includes('fsldownload') || rawUrl.includes('movielinkbd')) {
    customHeaders['Referer'] = 'https://movielinkbd.com/';
  }

  const probe = await probeSource(rawUrl, customHeaders);
  const configuredOrigin = process.env.FRONTEND_ORIGIN || process.env.ALLOWED_ORIGIN || '*';
  const reqOrigin = req.headers.origin;
  const allowOrigin = configuredOrigin === '*' ? (reqOrigin || '*') : (reqOrigin && reqOrigin === configuredOrigin ? reqOrigin : configuredOrigin);
  res.setHeader('Access-Control-Allow-Origin', allowOrigin);
  res.setHeader('Vary', 'Origin');

  const isHevc = Boolean(probe.videoCodec && (
    probe.videoCodec.toLowerCase().includes('hevc') ||
    probe.videoCodec.toLowerCase().includes('h265') ||
    probe.videoCodec.toLowerCase().includes('hev1') ||
    probe.videoCodec.toLowerCase().includes('hvc1')
  ));

  res.json({
    success: true,
    videoCodec: probe.videoCodec,
    isHevc,
    videoSafe: isHevc ? false : true,
    container: probe.container,
    isMkv: (probe.container || '').includes('matroska'),
    duration: probe.duration,
    audioTracks: probe.audioTracks.map((tr) => ({
      ...tr,
      safe: ['aac', 'mp3', 'opus', 'vorbis', 'flac'].includes((tr.codec || '').toLowerCase())
    }))
  });
});

// GET /api/transcode/stream?url=...&audioTrack=...&start=... Web-safe MP4 stream with AAC audio & seek support
app.get('/api/transcode/stream', async (req, res) => {
  let rawUrl = typeof req.query.url === 'string' ? req.query.url.trim() : '';
  if (!rawUrl) return res.status(400).json({ error: 'Missing url parameter' });

  let tokenHeaders = {};
  let tokenMeta = null;
  let isFromToken = false;

  if (rawUrl.includes('/api/proxy/stream') || rawUrl.includes('/api/transcode/stream')) {
    try {
      const full = new URL(rawUrl, 'http://localhost');
      const innerUrl = full.searchParams.get('url');
      if (innerUrl) rawUrl = innerUrl;
      const innerHeaders = full.searchParams.get('headers');
      if (innerHeaders) {
        try {
          const parsed = typeof innerHeaders === 'string' ? JSON.parse(innerHeaders) : innerHeaders;
          tokenHeaders = { ...tokenHeaders, ...parsed };
        } catch {}
      }
    } catch {}
  }

  if (req.query.headers) {
    try {
      const parsed = typeof req.query.headers === 'string' ? JSON.parse(req.query.headers) : req.query.headers;
      tokenHeaders = { ...tokenHeaders, ...parsed };
    } catch {}
  }

  const explicitToken = typeof req.query.token === 'string' ? req.query.token.trim() : '';
  const tokenCandidate = (isStreamToken(explicitToken) ? explicitToken : (isStreamToken(rawUrl) ? rawUrl : null));
  if (tokenCandidate) {
    isFromToken = true;
    const resolved = resolveStreamToken(tokenCandidate);
    if (resolved) {
      rawUrl = resolved.url;
      tokenHeaders = { ...tokenHeaders, ...(resolved.headers || {}) };
      tokenMeta = resolved.meta || null;
    }
  }

  if (tokenMeta?.subjectId && tokenMeta?.resourceId) {
    try {
      rawUrl = await ensureFreshMovieBoxUrl(rawUrl, tokenMeta, { deadline: Date.now() + 6000 });
    } catch {}
  }

  let target;
  try {
    target = new URL(rawUrl);
  } catch {
    return res.status(400).json({ error: 'Invalid URL' });
  }
  if (!['http:', 'https:'].includes(target.protocol)) return res.status(400).json({ error: 'Only http/https allowed' });
  if (isPrivateOrBlockedHost(target.hostname)) return res.status(403).json({ error: 'Access to private or link-local address forbidden' });

  const customHeaders = { ...tokenHeaders };
  if (rawUrl.includes('fsldownload') || rawUrl.includes('movielinkbd')) {
    customHeaders['Referer'] = 'https://movielinkbd.com/';
  }

  const probe = await probeSource(rawUrl, customHeaders);

  if (activeTranscodes >= MAX_CONCURRENT_TRANSCODES) {
    return res.status(503).json({ error: 'Server busy: maximum concurrent transcode tasks active. Please wait a moment.' });
  }

  activeTranscodes += 1;
  const configuredOrigin = process.env.FRONTEND_ORIGIN || process.env.ALLOWED_ORIGIN || '*';
  const reqOrigin = req.headers.origin;
  const allowOrigin = configuredOrigin === '*' ? (reqOrigin || '*') : (reqOrigin && reqOrigin === configuredOrigin ? reqOrigin : configuredOrigin);
  res.setHeader('Access-Control-Allow-Origin', allowOrigin);
  res.setHeader('Vary', 'Origin');
  res.setHeader('Content-Type', 'video/mp4');
  res.setHeader('Accept-Ranges', 'none');
  const videoIsH264 = isH264Codec(probe.videoCodec);
  const audioTrackIdx = Number.parseInt(req.query.audioTrack, 10);
  const startTime = Number.parseFloat(req.query.start || '0');

  const args = [
    '-hide_banner',
    '-loglevel', 'error'
  ];

  if (Number.isFinite(startTime) && startTime > 0) {
    args.push('-ss', startTime.toFixed(2));
  }

  const otherHeaders = Object.entries(customHeaders)
    .filter(([k]) => k.toLowerCase() !== 'user-agent')
    .map(([k, v]) => `${k}: ${v}`)
    .join('\r\n');
  const userAgent = customHeaders['User-Agent'] || customHeaders['user-agent'];
  if (otherHeaders) {
    args.push('-headers', otherHeaders + '\r\n');
  }
  if (userAgent) {
    args.push('-user_agent', userAgent);
  }

  args.push('-i', rawUrl);

  // Map video: first video stream
  args.push('-map', '0:v:0');

  // Map audio: selected audio track or default to first audio stream
  if (Number.isFinite(audioTrackIdx) && audioTrackIdx >= 0 && probe.audioTracks && probe.audioTracks[audioTrackIdx]) {
    args.push('-map', `0:${probe.audioTracks[audioTrackIdx].index}`);
  } else {
    args.push('-map', '0:a:0?');
  }

  // Video encoding: copy if H.264, else transcode to baseline H.264 for Chrome
  if (videoIsH264) {
    args.push('-c:v', 'copy');
  } else {
    args.push('-c:v', 'libx264', '-preset', 'ultrafast', '-tune', 'zerolatency', '-crf', '24', '-pix_fmt', 'yuv420p');
  }

  // Audio encoding: convert non-safe codecs (EAC3, AC3, DTS, TrueHD) to AAC for 100% Chrome compatibility
  const selectedAudioTrack = (Number.isFinite(audioTrackIdx) && probe.audioTracks && probe.audioTracks[audioTrackIdx]) 
    ? probe.audioTracks[audioTrackIdx] 
    : (probe.audioTracks?.[0] || null);

  const channels = selectedAudioTrack?.channels || 2;
  const isSurround = channels >= 6;
  args.push('-c:a', 'aac', '-b:a', isSurround ? '384k' : '192k', '-ac', isSurround ? '6' : '2');

  // Fragmented MP4 for live streaming
  args.push('-movflags', 'frag_keyframe+empty_moov+default_base_moof', '-f', 'mp4', 'pipe:1');

  let ffmpeg;
  try {
    ffmpeg = spawn(FFMPEG_PATH, args);
  } catch (err) {
    activeTranscodes = Math.max(0, activeTranscodes - 1);
    if (!res.headersSent) {
      return res.status(500).json({ error: 'ffmpeg spawn failed: ' + err.message });
    }
    return;
  }

  let cleanedUp = false;
  let safetyTimeout = null;

  const cleanup = () => {
    if (cleanedUp) return;
    cleanedUp = true;
    if (safetyTimeout) clearTimeout(safetyTimeout);
    activeTranscodes = Math.max(0, activeTranscodes - 1);
    if (ffmpeg && !ffmpeg.killed) {
      try { ffmpeg.kill(); } catch {}
    }
  };

  // Kill orphaned transcode process if stream goes over 4 hours
  safetyTimeout = setTimeout(cleanup, 4 * 60 * 60 * 1000);

  req.on('close', cleanup);
  ffmpeg.stdout.pipe(res);
  ffmpeg.stderr.on('data', () => {});

  ffmpeg.on('error', (err) => {
    cleanup();
    if (!res.headersSent) {
      res.status(500).json({ error: 'Transcode failed: ' + err.message });
    }
  });

  ffmpeg.on('close', () => {
    cleanup();
    req.removeListener('close', cleanup);
    if (!res.headersSent) res.end();
  });
});

// ===== BACKGROUND HLS TRANSCODER (RFC 8216 Compliant) =====
const HLS_OUT_DIR = path.join(__dirname, 'public', 'hls');
fs.mkdirSync(HLS_OUT_DIR, { recursive: true });

app.use(['/transcode/hls', '/api/transcode/hls', '/out'], express.static(HLS_OUT_DIR, {
  setHeaders: (res, filePath) => {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', '*');
    if (filePath && filePath.endsWith('.m3u8')) {
      res.setHeader('Content-Type', 'application/vnd.apple.mpegurl');
      res.setHeader('Cache-Control', 'no-cache, no-store, must-revalidate');
    } else if (filePath && filePath.endsWith('.ts')) {
      res.setHeader('Content-Type', 'video/mp2t');
      res.setHeader('Cache-Control', 'public, max-age=86400');
    }
  }
}));

const activeHlsJobs = new Map(); // jobId -> { child, startTime, url, stderrLines, cancelled, encoder }
const failedHlsJobs = new Map(); // jobId -> { error, ts }  (kept so the status endpoint can report WHY it failed)
const HLS_FAILED_TTL_MS = 2 * 60 * 1000;
const HLS_MAX_HEIGHT = Number(process.env.HLS_MAX_HEIGHT) || 720; // i3 friendly. Set 1080 on a stronger PC.
const HLS_ENCODER = (process.env.HLS_ENCODER || 'auto').toLowerCase(); // auto | qsv | x264

let qsvListed = null;
function hasQsvEncoder() {
  if (qsvListed !== null) return qsvListed;
  try {
    const out = execFileSync(FFMPEG_PATH, ['-hide_banner', '-encoders'], { encoding: 'utf8', timeout: 5000 });
    qsvListed = out.includes('h264_qsv');
  } catch {
    qsvListed = false;
  }
  return qsvListed;
}

function countHlsSegments(jobDir) {
  try {
    return fs.readdirSync(jobDir).filter((f) => f.endsWith('.ts')).length;
  } catch {
    return 0;
  }
}

// >= 2 real segments in the playlist
function isHlsJobReady(jobDir, playlistPath) {
  try {
    if (!fs.existsSync(playlistPath)) return false;
    const text = fs.readFileSync(playlistPath, 'utf8');
    if (!text.includes('#EXTINF')) return false;
    const segs = fs.readdirSync(jobDir).filter((f) => f.endsWith('.ts'));
    let valid = 0;
    for (const seg of segs) {
      if (fs.statSync(path.join(jobDir, seg)).size > 20000) valid++;
    }
    return valid >= 2;
  } catch {
    return false;
  }
}

// ffmpeg writes #EXT-X-ENDLIST only when the whole file was transcoded successfully
function isHlsComplete(playlistPath) {
  try {
    return fs.readFileSync(playlistPath, 'utf8').includes('#EXT-X-ENDLIST');
  } catch {
    return false;
  }
}

function removeJobDir(jobDir) {
  try {
    fs.rmSync(jobDir, { recursive: true, force: true });
  } catch {}
}

// Only ONE transcode at a time: on a weak CPU a second ffmpeg makes both crawl.
function cancelOtherHlsJobs(keepJobId) {
  for (const [id, job] of activeHlsJobs) {
    if (id === keepJobId) continue;
    job.cancelled = true;
    try { job.child.kill(); } catch {}
    console.log(`[HLS CANCEL ${id}] superseded by ${keepJobId}`);
  }
}

// Fail fast on dead links (expired token, 4xx, unreachable BDIX server) BEFORE spawning ffmpeg.
async function preflightSource(url, headers, ua) {
  try {
    const r = await fetch(url, {
      method: 'GET',
      headers: { ...headers, 'User-Agent': ua, Range: 'bytes=0-1' },
      redirect: 'follow',
      signal: AbortSignal.timeout(8000)
    });
    try { await r.body?.cancel(); } catch {}
    if (r.status >= 400 && r.status !== 416) {
      const why = r.status === 410 ? 'link expired' : r.status === 403 ? 'access blocked' : r.status === 404 ? 'file not found' : r.status === 429 ? 'rate limited' : 'rejected';
      return { ok: false, error: `Source ${why} (HTTP ${r.status}). Try another server.` };
    }
    return { ok: true, finalUrl: r.url || url };
  } catch (err) {
    const timedOut = err?.name === 'TimeoutError' || err?.name === 'AbortError';
    return { ok: false, error: timedOut ? 'Source server did not respond (timeout). It may be offline or not reachable from your network.' : `Source server unreachable: ${err?.cause?.code || err?.message}` };
  }
}

function buildHlsArgs({ inputUrl, ua, headers, probe, audioTrackIdx, jobDir, playlistPath, encoder }) {
  const args = [
    '-hide_banner', '-loglevel', 'warning',
    '-reconnect', '1', '-reconnect_at_eof', '1', '-reconnect_streamed', '1', '-reconnect_delay_max', '5',
    '-rw_timeout', '20000000',
    '-probesize', '10M', '-analyzeduration', '5M',
    '-user_agent', ua
  ];
  const headersStr = Object.entries(headers)
    .filter(([k]) => k.toLowerCase() !== 'user-agent')
    .map(([k, v]) => `${k}: ${v}`)
    .join('\r\n');
  if (headersStr) args.push('-headers', headersStr + '\r\n');

  args.push('-i', inputUrl, '-map', '0:v:0');
  args.push('-map', Number.isFinite(audioTrackIdx) && audioTrackIdx >= 0 ? `0:a:${audioTrackIdx}?` : '0:a:0?');

  const videoIsH264 = isH264Codec(probe.videoCodec);
  if (videoIsH264 && probe.height > 0 && probe.height <= 1080) {
    // Already browser-friendly: just re-package into HLS. Almost zero CPU.
    args.push('-c:v', 'copy');
  } else {
    const vf = `scale=-2:'min(${HLS_MAX_HEIGHT},ih)'`;
    if (encoder === 'qsv') {
      args.push('-vf', `${vf},format=nv12`, '-c:v', 'h264_qsv', '-preset', 'veryfast', '-global_quality', '26', '-look_ahead', '0');
    } else {
      args.push('-vf', vf, '-c:v', 'libx264', '-preset', 'ultrafast', '-tune', 'zerolatency', '-crf', '27', '-pix_fmt', 'yuv420p', '-threads', '0');
    }
    args.push('-force_key_frames', 'expr:gte(t,n_forced*2)');
  }

  args.push('-c:a', 'aac', '-b:a', '128k', '-ac', '2');
  args.push(
    '-f', 'hls', '-hls_time', '2', '-hls_list_size', '0',
    '-hls_playlist_type', 'event', '-hls_flags', 'independent_segments',
    '-hls_segment_filename', path.join(jobDir, 'seg_%05d.ts'),
    playlistPath
  );
  return args;
}

function spawnHlsJob(ctx, encoder) {
  const { jobId, jobDir } = ctx;
  const args = buildHlsArgs({ ...ctx, encoder });
  console.log(`[HLS TRANSCODE START ${jobId}] encoder=${encoder} src=${ctx.inputUrl.slice(0, 80)}...`);

  const child = spawn(FFMPEG_PATH, args, { stdio: ['ignore', 'pipe', 'pipe'] });
  const stderrLines = [];
  const job = { child, startTime: Date.now(), url: ctx.inputUrl, stderrLines, cancelled: false, encoder };
  activeHlsJobs.set(jobId, job);

  child.stdout.on('data', () => {});
  child.stderr.on('data', (chunk) => {
    for (const line of chunk.toString().split('\n').map((l) => l.trim()).filter(Boolean)) {
      stderrLines.push(line);
      if (stderrLines.length > 40) stderrLines.shift();
      if (/error|failed|invalid/i.test(line)) console.warn(`[FFMPEG HLS WARN ${jobId}]:`, line);
    }
  });

  child.on('error', (err) => {
    console.error(`[FFMPEG HLS ERROR ${jobId}]:`, err.message);
    activeHlsJobs.delete(jobId);
    failedHlsJobs.set(jobId, { error: err.code === 'ENOENT' ? 'ffmpeg is not installed or not in PATH' : err.message, ts: Date.now() });
    removeJobDir(jobDir);
  });

  child.on('close', (code) => {
    if (activeHlsJobs.get(jobId) === job) activeHlsJobs.delete(jobId);
    console.log(`[FFMPEG HLS FINISHED ${jobId}] exit code: ${code}${job.cancelled ? ' (cancelled)' : ''}`);
    if (job.cancelled) { removeJobDir(jobDir); return; }
    if (code === 0) return; // complete: playlist now has #EXT-X-ENDLIST
    // QSV failed before producing anything -> silently retry with software x264
    if (encoder === 'qsv' && HLS_ENCODER === 'auto' && countHlsSegments(jobDir) < 2) {
      console.warn(`[HLS ${jobId}] QSV failed, retrying with libx264`);
      removeJobDir(jobDir);
      fs.mkdirSync(jobDir, { recursive: true });
      try { spawnHlsJob(ctx, 'x264'); return; } catch {}
    }
    const lastLine = stderrLines.slice(-3).join('; ') || `exit code ${code}`;
    failedHlsJobs.set(jobId, { error: `ffmpeg failed: ${lastLine}`, ts: Date.now() });
    removeJobDir(jobDir); // never leave a half-finished "ready-looking" cache behind
  });
  return job;
}

const transcodeHlsHandler = async (req, res) => {
  let rawUrl = (req.body?.url || req.query?.url || '').trim();
  if (!rawUrl) return res.status(400).json({ error: 'Missing url parameter' });

  let customHeaders = { ...(req.body?.headers || {}) };
  let tokenMeta = null;

  // 1. If URL wraps an inner proxy url (/api/proxy/stream or /proxy), unpack the inner target
  if (rawUrl.includes('/api/proxy/stream') || rawUrl.includes('/proxy')) {
    try {
      const full = new URL(rawUrl, 'http://localhost');
      const innerUrl = full.searchParams.get('url');
      if (innerUrl) rawUrl = innerUrl;
      const innerHeaders = full.searchParams.get('headers');
      if (innerHeaders) {
        try {
          const parsed = typeof innerHeaders === 'string' ? JSON.parse(innerHeaders) : innerHeaders;
          customHeaders = { ...customHeaders, ...parsed };
        } catch {}
      }
    } catch {}
  }

  // 2. Resolve opaque token (MovieBox/Dramachi UUID)
  if (isStreamToken(rawUrl)) {
    const resolved = resolveStreamToken(rawUrl);
    if (resolved) {
      rawUrl = resolved.url;
      customHeaders = { ...customHeaders, ...(resolved.headers || {}) };
      tokenMeta = resolved.meta || null;
    }
  }

  if (tokenMeta?.subjectId && tokenMeta?.resourceId) {
    try {
      rawUrl = await ensureFreshMovieBoxUrl(rawUrl, tokenMeta, { deadline: Date.now() + 6000 });
    } catch {}
  }

  let target;
  try {
    target = new URL(rawUrl);
  } catch {
    return res.status(400).json({ error: 'Invalid URL' });
  }
  if (!['http:', 'https:'].includes(target.protocol)) {
    return res.status(400).json({ error: 'Only http/https allowed' });
  }
  if (isPrivateOrBlockedHost(target.hostname)) {
    return res.status(403).json({ error: 'Access to private host forbidden' });
  }

  const audioTrackIdx = Number.parseInt(req.body?.audioTrack ?? req.query?.audioTrack, 10);
  const cacheKey = `${rawUrl}_audio_${Number.isFinite(audioTrackIdx) ? audioTrackIdx : 'default'}`;
  const jobId = crypto.createHash('md5').update(cacheKey).digest('hex').slice(0, 16);
  const jobDir = path.join(HLS_OUT_DIR, jobId);
  const playlistPath = path.join(jobDir, 'index.m3u8');
  const hlsUrl = `/api/transcode/hls/${jobId}/index.m3u8`;

  if (req.body?.retry || req.query?.retry) failedHlsJobs.delete(jobId);

  const running = activeHlsJobs.has(jobId);
  const ready = isHlsJobReady(jobDir, playlistPath);

  // 1. Cache hit: ONLY if it is still running or was fully finished (#EXT-X-ENDLIST).
  //    A killed/aborted half-transcode used to be served as "ready" -> player froze after ~8s / stuck on 00:00.
  if (ready && (running || isHlsComplete(playlistPath))) {
    console.log(`[HLS ${running ? 'ALREADY RUNNING' : 'CACHE HIT'} ${jobId}] ${rawUrl.slice(0, 60)}...`);
    return res.json({ success: true, hlsUrl, jobId, status: 'ready', ready: true, cached: !running });
  }

  // 2. Still warming up
  if (running) {
    return res.json({ success: true, hlsUrl, jobId, status: 'transcoding', ready: false });
  }

  // 3. Recently failed: report the real reason instead of retrying forever
  const failed = failedHlsJobs.get(jobId);
  if (failed && Date.now() - failed.ts < HLS_FAILED_TTL_MS) {
    return res.status(502).json({ success: false, error: failed.error, jobId, status: 'error' });
  }

  // 4. Stale / partial leftovers: wipe
  if (fs.existsSync(jobDir)) removeJobDir(jobDir);

  const defaultUa = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36';
  const ua = customHeaders['User-Agent'] || customHeaders['user-agent'] || defaultUa;
  if (rawUrl.includes('fsldownload') || rawUrl.includes('movielinkbd')) {
    customHeaders['Referer'] = 'https://movielinkbd.com/';
  }

  // 5. Check the link is alive (fast) before burning CPU
  const pre = await preflightSource(rawUrl, customHeaders, ua);
  if (!pre.ok) {
    console.warn(`[HLS PREFLIGHT FAIL ${jobId}] ${pre.error}`);
    failedHlsJobs.set(jobId, { error: pre.error, ts: Date.now() });
    return res.status(502).json({ success: false, error: pre.error, jobId, status: 'error' });
  }
  const inputUrl = pre.finalUrl;

  // 6. Probe codec -> decide copy / QSV / x264
  const probe = await probeSource(inputUrl, customHeaders);

  cancelOtherHlsJobs(jobId);
  fs.mkdirSync(jobDir, { recursive: true });

  const encoder = HLS_ENCODER === 'x264' ? 'x264' : (HLS_ENCODER === 'qsv' || hasQsvEncoder() ? 'qsv' : 'x264');
  const ctx = { jobId, jobDir, playlistPath, inputUrl, ua, headers: customHeaders, probe, audioTrackIdx };

  let job;
  try {
    job = spawnHlsJob(ctx, encoder);
  } catch (err) {
    return res.status(500).json({ success: false, error: 'Failed to start ffmpeg: ' + err.message });
  }

  const startWait = Date.now();
  while (Date.now() - startWait < 15000) {
    const f = failedHlsJobs.get(jobId);
    if (f && !activeHlsJobs.has(jobId)) {
      return res.status(502).json({ success: false, error: f.error, jobId, status: 'error' });
    }
    if (isHlsJobReady(jobDir, playlistPath)) {
      console.log(`[HLS READY ${jobId}] 2+ segments in ${((Date.now() - startWait) / 1000).toFixed(1)}s (encoder=${activeHlsJobs.get(jobId)?.encoder || 'done'})`);
      return res.json({ success: true, hlsUrl, jobId, status: 'ready', ready: true });
    }
    await new Promise((r) => setTimeout(r, 300));
  }
  return res.json({ success: true, hlsUrl, jobId, status: 'transcoding', ready: false });
};

app.post('/transcode', transcodeHlsHandler);
app.post('/api/transcode', transcodeHlsHandler);
app.post('/api/transcode/hls', transcodeHlsHandler);

app.get('/api/transcode/status/:jobId', (req, res) => {
  const { jobId } = req.params;
  const jobDir = path.join(HLS_OUT_DIR, jobId);
  const playlistPath = path.join(jobDir, 'index.m3u8');
  const running = activeHlsJobs.has(jobId);
  const ready = isHlsJobReady(jobDir, playlistPath);
  const failed = failedHlsJobs.get(jobId);

  if (failed && !running && !ready) {
    return res.json({ success: false, jobId, error: failed.error, status: 'error', ready: false });
  }

  const usable = ready && (running || isHlsComplete(playlistPath));
  res.json({
    success: true,
    jobId,
    active: running,
    ready: usable,
    segmentsCount: countHlsSegments(jobDir),
    status: usable ? 'ready' : (running ? 'transcoding' : 'idle'),
    hlsUrl: `/api/transcode/hls/${jobId}/index.m3u8`
  });
});

app.delete('/api/transcode/job/:jobId', (req, res) => {
  const { jobId } = req.params;
  const job = activeHlsJobs.get(jobId);
  if (job?.child) {
    job.cancelled = true;
    try { job.child.kill(); } catch {}
  }
  activeHlsJobs.delete(jobId);
  const jobDir = path.join(HLS_OUT_DIR, jobId);
  try {
    fs.rmSync(jobDir, { recursive: true, force: true });
  } catch {}
  res.json({ success: true, jobId });
});

// Auto-delete expired transcode jobs after 3 hours
setInterval(() => {
  try {
    if (!fs.existsSync(HLS_OUT_DIR)) return;
    const items = fs.readdirSync(HLS_OUT_DIR);
    const now = Date.now();
    const maxAgeMs = (Number(process.env.TRANSCODE_CACHE_HOURS) || 3) * 60 * 60 * 1000;
    for (const item of items) {
      if (activeHlsJobs.has(item)) continue;
      const itemPath = path.join(HLS_OUT_DIR, item);
      const stat = fs.statSync(itemPath);
      if (now - stat.mtimeMs > maxAgeMs) {
        fs.rmSync(itemPath, { recursive: true, force: true });
        console.log(`[HLS CLEANUP] Deleted expired transcode job: ${item}`);
      }
    }
  } catch {}
}, 30 * 60 * 1000);

// ===== MEDIA PREP (Prepare for web) =====
import { createPrepareJob, getJob, listJobs } from './media-prep.js';

// Simple auth middleware - checks for session/token if present, else allows for local dev but can be enforced
function requireAuth(req, res, next) {
  // Allow if no auth configured or dev mode
  const authHeader = req.headers.authorization;
  const token = req.headers['x-auth-token'] || (authHeader && authHeader.replace('Bearer ', ''));
  // For now, allow all requests but could enforce here
  next();
}

// Rate limiting
const rateLimitMap = new Map();
function rateLimit(windowMs = 60000, max = 10) {
  return (req, res, next) => {
    const key = req.ip || 'unknown';
    const now = Date.now();
    const entry = rateLimitMap.get(key) || { count: 0, reset: now + windowMs };
    if (now > entry.reset) {
      entry.count = 0;
      entry.reset = now + windowMs;
    }
    entry.count++;
    rateLimitMap.set(key, entry);
    if (entry.count > max) {
      return res.status(429).json({ error: 'Too many requests' });
    }
    next();
  };
}

function isPathSafe(filePath) {
  // Block path traversal
  if (filePath.includes('..')) return false;
  return true;
}

function resolveMediaPath(input) {
  // Accept id or path, must resolve inside allowed source
  const cfg = addonManager.getConfig?.() || {};
  const allowed = Array.isArray(cfg.MEDIA_SOURCES) ? cfg.MEDIA_SOURCES : [];
  const normalized = path.normalize(input);
  
  // Check if it's under allowed directories
  for (const a of allowed) {
    try {
      if (a.startsWith('file://')) {
        const allowedDir = decodeURIComponent(a.replace('file://', ''));
        if (normalized.toLowerCase().startsWith(path.normalize(allowedDir).toLowerCase())) {
          return normalized;
        }
      } else if (a.match(/^[A-Za-z]:/) || a.startsWith('/')) {
        if (normalized.toLowerCase().startsWith(path.normalize(a).toLowerCase())) {
          return normalized;
        }
      }
    } catch {}
  }
  return null;
}

app.post('/api/media/prepare', requireAuth, rateLimit(60000, 5), async (req, res) => {
  try {
    const { path: inputPath, url } = req.body || {};
    let target = inputPath || url;
    if (!target) return res.status(400).json({ error: 'path or url required' });
    
    // Resolve and validate
    const resolved = resolveMediaPath(target);
    if (!resolved) {
      return res.status(403).json({ error: 'Path not in allowed MEDIA_SOURCES or blocked by security policy' });
    }
    if (!isPathSafe(resolved)) {
      return res.status(403).json({ error: 'Path traversal not allowed' });
    }
    if (!fs.existsSync(resolved)) {
      return res.status(404).json({ error: 'File not found' });
    }
    
    // Check if already prepared
    const base = resolved.replace(/\.[^/.]+$/, '');
    const outDir = base + '.webready';
    if (fs.existsSync(path.join(outDir, 'master.m3u8'))) {
      return res.json({ success: true, alreadyPrepared: true, output: { type: 'hls', master: path.join(outDir, 'master.m3u8'), dir: outDir } });
    }
    
    const job = createPrepareJob(resolved);
    res.json({ success: true, jobId: job.id, status: job.status });
  } catch (err) {
    res.status(500).json({ error: err.message });
  }
});

app.get('/api/media/prepare/status/:id', requireAuth, (req, res) => {
  const job = getJob(req.params.id);
  if (!job) return res.status(404).json({ error: 'Job not found' });
  res.json(job);
});

app.get('/api/media/prepare/list', requireAuth, (req, res) => {
  res.json(listJobs());
});

app.get('/webready/*', (req, res) => {
  // Serve web-ready files - check if path is under allowed source
  const filePath = decodeURIComponent(req.params[0]);
  const fullPath = path.resolve(filePath);
  const resolved = resolveMediaPath(fullPath);
  if (!resolved) {
    return res.status(403).send('Forbidden');
  }
  if (!fs.existsSync(resolved)) {
    return res.status(404).send('Not found');
  }
  res.sendFile(resolved);
});

// Serve built frontend SPA in single-process AI Studio / production mode
const frontendDist = path.resolve(__dirname, '../My-Movie-House-frontend/dist');
if (fs.existsSync(frontendDist)) {
  app.use(express.static(frontendDist));
  app.get('*', (req, res, next) => {
    if (
      req.path.startsWith('/api/') ||
      req.path.startsWith('/webready/') ||
      req.path.startsWith('/transcode') ||
      req.path.startsWith('/out/') ||
      req.path === '/playdrive'
    ) {
      return next();
    }
    return res.sendFile(path.join(frontendDist, 'index.html'));
  });
}

app.use((error, _req, res, _next) => {
  console.error(error);
  if (!res.headersSent) {
    res.status(502).json({ error: error.message || 'The request could not be processed.' });
  }
});

if (!process.env.VERCEL) {
  const server = app.listen(port, '0.0.0.0', () => console.log(`My-Movie-House API listening at http://0.0.0.0:${port}`));
  server.on('error', (err) => {
    if (err.code === 'EADDRINUSE') {
      console.log(`Port ${port} is already in use (managed by platform runtime).`);
    } else {
      console.error('Server error:', err);
    }
  });
}

export default app;
