import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { api, library } from '../api.js';
import { resolveYouTubioTrailer } from './youtubio.js';
import { sortStreamsForResourceBox } from './androidPrefs.js';
import AndroidResourceStreamsBox from './AndroidResourceStreamsBox.jsx';
import {
  IconArrowBack,
  IconPlay,
  IconVolumeOff,
  IconVolumeUp,
} from './AndroidIcons.jsx';

export default function AndroidDetailScreen({
  item,
  trailerPrefs,
  onToggleTrailerMute,
  onBack,
  onPlayVideo,
}) {
  const type = item?.type || 'movie';
  const id = item?.id || '';

  const [meta, setMeta] = useState(item || null);
  const [metaLoading, setMetaLoading] = useState(true);
  const [selectedSeason, setSelectedSeason] = useState(1);
  const [episodes, setEpisodes] = useState([]);
  const [activeEpisode, setActiveEpisode] = useState(null);
  const [saved, setSaved] = useState(() => library.has(id));

  // ResourceStreamsBox state
  const [streams, setStreams] = useState([]);
  const [addonStatuses, setAddonStatuses] = useState([]);
  const [streamsLoading, setStreamsLoading] = useState(false);
  const [selectedStreamKey, setSelectedStreamKey] = useState(null);
  const [hasManualChoice, setHasManualChoice] = useState(false);
  const [resourcesExpanded, setResourcesExpanded] = useState(true);
  const [streamScanNonce, setStreamScanNonce] = useState(0);

  // YouTubio Auto-Trailer state
  const [trailer, setTrailer] = useState(null);
  const [trailerPlaying, setTrailerPlaying] = useState(false);
  const [trailerEnded, setTrailerEnded] = useState(false);
  const iframeRef = useRef(null);

  useEffect(() => {
    let active = true;
    setMeta(item || null);
    setMetaLoading(true);
    setActiveEpisode(null);
    setSaved(library.has(id));
    api.getMeta(type, id)
      .then((res) => {
        if (!active || !res) return;
        setMeta(res);
        if (Array.isArray(res.seasons) && res.seasons.length > 0) {
          const first = res.seasons.find((s) => s.seasonNumber > 0)?.seasonNumber ?? res.seasons[0].seasonNumber;
          setSelectedSeason(first || 1);
        }
      })
      .catch(() => {})
      .finally(() => {
        if (active) setMetaLoading(false);
      });
    return () => {
      active = false;
    };
  }, [type, id, item]);

  // Series episodes fetch
  useEffect(() => {
    if (!meta || (meta.type !== 'series' && type !== 'series') || !selectedSeason) return;
    let active = true;
    api.getSeasonEpisodes(id, selectedSeason)
      .then((res) => {
        if (!active) return;
        const eps = Array.isArray(res?.episodes) ? res.episodes : [];
        setEpisodes(eps);
        if (eps.length > 0 && !activeEpisode) {
          setActiveEpisode(eps[0]);
        }
      })
      .catch(() => {
        if (active) setEpisodes([]);
      });
    return () => {
      active = false;
    };
  }, [id, type, meta, selectedSeason]);

  // YouTubio Auto-Trailer (~800ms debounce, silent fail, no loop, respects autoplay & dataSaver)
  useEffect(() => {
    setTrailer(null);
    setTrailerPlaying(false);
    setTrailerEnded(false);

    if (!trailerPrefs?.autoplay || trailerPrefs?.dataSaver) return () => {};
    const title = meta?.name || item?.name;
    if (!title) return () => {};

    const controller = new AbortController();
    const timer = setTimeout(async () => {
      const year = meta?.year || meta?.releaseInfo || item?.year || item?.releaseInfo;
      const fallbackYt = meta?.trailers?.[0]?.source || null;
      const resolved = await resolveYouTubioTrailer({
        title,
        year,
        seasonNumber: (meta?.type === 'series' || type === 'series') ? selectedSeason : null,
        fallbackYoutubeId: fallbackYt,
        signal: controller.signal,
      });
      if (!controller.signal.aborted && resolved?.ytId) {
        setTrailer(resolved);
        setTrailerPlaying(true);
        setTrailerEnded(false);
      }
    }, 800);

    return () => {
      clearTimeout(timer);
      controller.abort();
      setTrailerPlaying(false);
    };
  }, [meta?.name, item?.name, meta?.year, type, selectedSeason, trailerPrefs?.autoplay, trailerPrefs?.dataSaver]);

  // Listen for YouTube embed ended event so trailer stops & returns to backdrop (no loop)
  useEffect(() => {
    const onMessage = (event) => {
      if (!String(event.origin || '').includes('youtube')) return;
      try {
        const data = typeof event.data === 'string' ? JSON.parse(event.data) : event.data;
        if (data?.event === 'infoDelivery' && data?.info?.playerState === 0) {
          setTrailerPlaying(false);
          setTrailerEnded(true);
        }
      } catch {}
    };
    window.addEventListener('message', onMessage);
    return () => window.removeEventListener('message', onMessage);
  }, []);

  // Sync mute state cleanly via postMessage without reloading the iframe
  useEffect(() => {
    const win = iframeRef.current?.contentWindow;
    if (!win || !trailerPlaying) return;
    try {
      win.postMessage(
        JSON.stringify({
          event: 'command',
          func: trailerPrefs.muted ? 'mute' : 'unMute',
          args: [],
        }),
        '*'
      );
    } catch {}
  }, [trailerPrefs.muted, trailerPlaying]);

  // Live parallel streams scan for ResourceStreamsBox
  const streamTargetId = useMemo(() => {
    if (type !== 'series' && meta?.type !== 'series') return id;
    if (!activeEpisode) return null;
    if (activeEpisode.id) return activeEpisode.id;
    const str = String(id || '');
    if (str.startsWith('tt') || str.startsWith('tmdb:')) {
      return `${id}:${activeEpisode.season || selectedSeason}:${activeEpisode.episode}`;
    }
    return id;
  }, [type, meta?.type, id, activeEpisode, selectedSeason]);

  useEffect(() => {
    if (!streamTargetId) {
      setStreams([]);
      setAddonStatuses([]);
      setStreamsLoading(false);
      return () => {};
    }

    let active = true;
    setStreamsLoading(true);
    setStreams([]);
    setAddonStatuses([]);
    setSelectedStreamKey(null);
    setHasManualChoice(false);

    const cleanup = api.getStreamsLive(type, streamTargetId, {
      onAddonStreams: (chunk) => {
        if (!active) return;
        setAddonStatuses((prev) => {
          const rest = prev.filter((a) => a.addonId !== chunk.addonId);
          return [
            ...rest,
            {
              addonId: chunk.addonId,
              addonName: chunk.addonName,
              status: chunk.status || (chunk.error ? 'error' : 'ok'),
              count: chunk.count || (Array.isArray(chunk.streams) ? chunk.streams.length : 0),
            },
          ];
        });
        if (Array.isArray(chunk.streams) && chunk.streams.length > 0) {
          setStreams((prev) => {
            const map = new Map();
            for (const s of prev) {
              const k = s.url || s.externalUrl || `${s.addonId}:${s.name}`;
              map.set(k, s);
            }
            for (const st of chunk.streams) {
              const enriched = {
                ...st,
                addonId: st.addonId || chunk.addonId,
                addonName: st.addonName || chunk.addonName,
              };
              const k = enriched.url || enriched.externalUrl || `${enriched.addonId}:${enriched.name}`;
              map.set(k, enriched);
            }
            return Array.from(map.values());
          });
        }
      },
      onDone: () => {
        if (active) setStreamsLoading(false);
      },
      onError: () => {
        if (active) setStreamsLoading(false);
      },
    });

    const timeoutGuard = setTimeout(() => {
      if (active) setStreamsLoading(false);
    }, 10000);

    return () => {
      active = false;
      clearTimeout(timeoutGuard);
      cleanup?.();
    };
  }, [type, streamTargetId, streamScanNonce]);

  // Auto-pick best stream if user hasn't manually selected one
  useEffect(() => {
    if (hasManualChoice || selectedStreamKey || streams.length === 0) return;
    const sorted = sortStreamsForResourceBox(streams, null);
    const best = sorted[0];
    if (best) {
      const k = best.url || best.externalUrl || `${best.addonId}:${best.name}`;
      setSelectedStreamKey(k);
    }
  }, [streams, hasManualChoice, selectedStreamKey]);

  const launchPlayer = useCallback(
    (streamObj, streamKey) => {
      // Stop trailer immediately when starting main movie player
      setTrailerPlaying(false);
      if (streamKey) {
        setSelectedStreamKey(streamKey);
        setHasManualChoice(true);
      }
      setResourcesExpanded(false);
      onPlayVideo?.({
        stream: streamObj,
        streamKey,
        allStreams: streams,
        addonStatuses,
        meta: meta || item,
        streamTargetId,
        episodeLabel: activeEpisode
          ? `S${activeEpisode.season || selectedSeason}E${activeEpisode.episode}`
          : '',
      });
    },
    [streams, addonStatuses, meta, item, streamTargetId, activeEpisode, selectedSeason, onPlayVideo]
  );

  const handleWatchlistToggle = () => {
    if (saved) {
      library.remove(id);
      setSaved(false);
    } else {
      library.add({
        id,
        type,
        name: meta?.name || item?.name,
        poster: meta?.poster || item?.poster,
        year: meta?.year || meta?.releaseInfo,
      });
      setSaved(true);
    }
  };

  const backdropUrl = meta?.background || meta?.backdrop || meta?.poster || item?.poster;
  const displayTitle = meta?.name || item?.name || 'Title Details';
  const displayYear = meta?.year || meta?.releaseInfo || item?.year || '';
  const selectedStreamObj =
    streams.find((s) => (s.url || s.externalUrl || `${s.addonId}:${s.name}`) === selectedStreamKey) ||
    sortStreamsForResourceBox(streams, null)[0] ||
    null;

  return (
    <div className="flex flex-col pb-24">
      {/* Hero Backdrop + Auto-Trailer Container */}
      <div className="relative h-56 w-full overflow-hidden bg-[#091020]">
        {backdropUrl ? (
          <img
            src={backdropUrl}
            alt={displayTitle}
            referrerPolicy="no-referrer"
            className="h-full w-full object-cover"
          />
        ) : (
          <div className="h-full w-full bg-gradient-to-br from-slate-800 to-slate-950" />
        )}

        {/* Inline YouTubio Auto-Trailer Player */}
        {trailerPlaying && !trailerEnded && trailer?.ytId && (
          <iframe
            ref={iframeRef}
            title={`${displayTitle} Trailer`}
            src={`https://www.youtube.com/embed/${encodeURIComponent(
              trailer.ytId
            )}?autoplay=1&mute=${trailerPrefs.muted ? 1 : 0}&controls=0&modestbranding=1&rel=0&playsinline=1&enablejsapi=1`}
            allow="autoplay; encrypted-media"
            className="absolute inset-0 h-full w-full border-0"
          />
        )}

        {/* Measured Gradient Scrim for 4.5:1 Contrast */}
        <div className="pointer-events-none absolute inset-0 bg-gradient-to-t from-[#070A12] via-[#070A12]/35 to-black/55" />

        {/* Top Bar Over Hero */}
        <div className="absolute left-3 right-3 top-3 flex items-center justify-between gap-2">
          <button
            type="button"
            onClick={onBack}
            aria-label="Back"
            className="flex h-9 w-9 items-center justify-center rounded-full border border-white/20 bg-black/55 text-white backdrop-blur-md hover:bg-black/75"
          >
            <IconArrowBack className="h-4 w-4" />
          </button>

          {trailerPlaying && !trailerEnded && trailer?.ytId && (
            <div className="flex items-center gap-2">
              <span className="rounded-full border border-white/15 bg-black/55 px-2.5 py-1 text-[10px] font-semibold text-white/90 backdrop-blur-md">
                YouTubio Trailer
              </span>
              <button
                type="button"
                onClick={onToggleTrailerMute}
                aria-label={trailerPrefs.muted ? 'Unmute trailer' : 'Mute trailer'}
                className="flex h-9 w-9 items-center justify-center rounded-full border border-white/20 bg-black/60 text-white backdrop-blur-md hover:bg-black/80"
              >
                {trailerPrefs.muted ? (
                  <IconVolumeOff className="h-4 w-4 text-rose-300" />
                ) : (
                  <IconVolumeUp className="h-4 w-4 text-blue-300" />
                )}
              </button>
            </div>
          )}
        </div>
      </div>

      {/* Title Info + Primary Actions */}
      <div className="-mt-8 relative z-10 px-4 space-y-3">
        <div className="flex items-end gap-3">
          {meta?.poster && (
            <img
              src={meta.poster}
              alt={displayTitle}
              referrerPolicy="no-referrer"
              className="h-24 w-16 shrink-0 rounded-xl border border-white/20 object-cover shadow-xl"
            />
          )}
          <div className="min-w-0 flex-1 pb-0.5">
            <h1 className="line-clamp-2 text-lg font-black leading-tight text-white">
              {displayTitle}
            </h1>
            <div className="mt-1 flex flex-wrap items-center gap-1.5 text-[11px] text-white/65 tabular-nums">
              {displayYear && <span>{displayYear}</span>}
              {meta?.runtime && (
                <>
                  <span>·</span>
                  <span>{meta.runtime}</span>
                </>
              )}
              {meta?.imdbRating && (
                <>
                  <span>·</span>
                  <span className="text-amber-300 font-bold">IMDb {meta.imdbRating}</span>
                </>
              )}
            </div>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => launchPlayer(selectedStreamObj, selectedStreamKey)}
            className="flex flex-1 items-center justify-center gap-2 rounded-2xl bg-blue-600 py-2.5 text-xs font-extrabold text-white shadow-lg shadow-blue-600/30 hover:bg-blue-500"
          >
            <IconPlay className="h-4 w-4" />
            <span>{selectedStreamObj ? 'Play Best Stream' : 'Open Player'}</span>
          </button>
          <button
            type="button"
            onClick={handleWatchlistToggle}
            className="rounded-2xl border border-white/15 bg-white/10 px-4 py-2.5 text-xs font-bold text-white hover:bg-white/15"
          >
            {saved ? 'Saved' : '+ Watchlist'}
          </button>
        </div>

        {meta?.description && (
          <p className="line-clamp-3 text-[11px] leading-relaxed text-white/70">
            {meta.description}
          </p>
        )}

        {/* Series Season & Episode Picker */}
        {(meta?.type === 'series' || type === 'series') && (
          <div className="space-y-2">
            {Array.isArray(meta?.seasons) && meta.seasons.length > 0 && (
              <div className="flex gap-1.5 overflow-x-auto no-scrollbar">
                {meta.seasons
                  .filter((s) => s.seasonNumber > 0)
                  .map((s) => (
                    <button
                      key={s.seasonNumber}
                      type="button"
                      onClick={() => setSelectedSeason(s.seasonNumber)}
                      className={`shrink-0 rounded-full px-3 py-1 text-[11px] font-bold ${
                        selectedSeason === s.seasonNumber
                          ? 'bg-blue-600 text-white'
                          : 'border border-white/15 bg-white/5 text-white/70'
                      }`}
                    >
                      Season {s.seasonNumber}
                    </button>
                  ))}
              </div>
            )}
            {episodes.length > 0 && (
              <div className="flex gap-2 overflow-x-auto no-scrollbar pb-1">
                {episodes.map((ep) => {
                  const isAct = activeEpisode?.episode === ep.episode;
                  return (
                    <button
                      key={ep.id || ep.episode}
                      type="button"
                      onClick={() => setActiveEpisode(ep)}
                      className={`w-36 shrink-0 rounded-xl border p-2 text-left ${
                        isAct
                          ? 'border-blue-400 bg-blue-600/25'
                          : 'border-white/10 bg-white/[0.04]'
                      }`}
                    >
                      <div className="text-[10px] font-bold text-blue-300 tabular-nums">
                        Episode {ep.episode}
                      </div>
                      <div className="mt-0.5 truncate text-[11px] font-semibold text-white">
                        {ep.name || ep.title || `Episode ${ep.episode}`}
                      </div>
                    </button>
                  );
                })}
              </div>
            )}
          </div>
        )}

        {/* Feature 2: Self-Scrolling ResourceStreamsBox */}
        <AndroidResourceStreamsBox
          streams={streams}
          selectedStreamKey={selectedStreamKey}
          addonStatuses={addonStatuses}
          isLoading={streamsLoading || metaLoading}
          isExpanded={resourcesExpanded}
          onToggleExpand={() => setResourcesExpanded((v) => !v)}
          onSelectStream={(st, key) => launchPlayer(st, key)}
          onRetrySource={() => setStreamScanNonce((n) => n + 1)}
          onRefreshAll={() => setStreamScanNonce((n) => n + 1)}
        />
      </div>
    </div>
  );
}
